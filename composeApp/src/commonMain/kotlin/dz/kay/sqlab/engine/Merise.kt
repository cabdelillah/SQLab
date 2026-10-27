package dz.kay.sqlab.engine

/**
 * Merise models read back from a database: the MLD (relational schema, as on exercise sheets)
 * and the MCD (entities and associations) reverse-engineered from keys and foreign keys.
 */
object Merise {

    // ------------------------------------------------------------------ MLD

    data class MldColumn(val name: String, val primaryKey: Boolean, val references: String?)
    data class MldTable(val name: String, val columns: List<MldColumn>)

    /** One line per table: TABLE (key, column, #foreign_key). */
    fun mld(tables: List<Session.TableInfo>): List<MldTable> = tables.map { t ->
        MldTable(t.name, t.columns.map { MldColumn(it.name, it.pk, it.fkTarget) })
    }

    /** Plain-text MLD, with _key_ and #fk, for copying into notes. */
    fun mldText(tables: List<MldTable>): String = tables.joinToString("\n") { t ->
        t.name.uppercase() + " (" + t.columns.joinToString(", ") { c ->
            (if (c.references != null) "#" else "") + (if (c.primaryKey) "_${c.name.lowercase()}_" else c.name.lowercase())
        } + ")"
    }

    // ------------------------------------------------------------------ MCD

    data class Attribute(val name: String, val identifier: Boolean)
    data class Entity(val name: String, val attributes: List<Attribute>)

    /** One side of an association: the entity and its cardinality, e.g. "1,1" or "0,n" ("" in a specialisation). */
    data class Leg(val entity: String, val cardinality: String)

    /**
     * [id] is stable across runs so a name the user gives it can be remembered. A specialisation
     * ([isa]) has the parent as first leg and the sub-types after it; [constraint] is "P" (partition:
     * exactly one sub-type) or "X" (exclusion: at most one).
     */
    data class Association(
        val id: String, val defaultName: String, val legs: List<Leg>, val attributes: List<String>,
        val isa: Boolean = false, val constraint: String? = null,
    )

    data class Mcd(val entities: List<Entity>, val associations: List<Association>)

    private fun keys(t: Session.TableInfo) = t.columns.filter { it.pk }.map { it.name.uppercase() }.toSet()

    /** The table's foreign keys, whole; older callers that only know per-column targets still work. */
    private fun fks(t: Session.TableInfo): List<Session.ForeignKey> = t.fks.ifEmpty {
        t.columns.filter { it.fkTarget != null }.map { c ->
            Session.ForeignKey(c.fkTarget!!.substringBefore('('), listOf(c.name), listOf(c.fkTarget.substringAfter('(').removeSuffix(")")))
        }
    }

    private fun fkColumns(t: Session.TableInfo) = fks(t).flatMap { f -> f.columns.map { it.uppercase() } }.toSet()

    /**
     * A table whose key is made only of foreign-key columns, from two foreign keys or more, is an
     * association (LIGNE_CMD, BENEFICIAIRE), not an entity.
     */
    fun isJunction(t: Session.TableInfo): Boolean {
        val pk = keys(t)
        if (pk.size < 2 || !fkColumns(t).containsAll(pk)) return false
        return fks(t).count { f -> f.columns.any { it.uppercase() in pk } } >= 2
    }

    /**
     * Sub-type of a specialisation: its foreign key is its own key plus one type column fixed to a
     * value (SALARIE (num_ss, statut = 'SALARIE') → ASSURE (num_ss, statut)). Returns the parent and
     * that column. CAPITAL_DECES (num_contrat, num_ss) → CONTRAT is not one: num_ss is a plain column.
     */
    private fun specialisation(t: Session.TableInfo): Pair<Session.ForeignKey, String>? {
        val pk = keys(t)
        if (pk.isEmpty()) return null
        for (f in fks(t)) {
            val cols = f.columns.map { it.uppercase() }.toSet()
            val extra = cols - pk
            if (cols.containsAll(pk) && extra.size == 1 && extra.first() in t.fixedColumns) return f to extra.first()
        }
        return null
    }

    fun mcd(tables: List<Session.TableInfo>): Mcd {
        val junctions = tables.filter { isJunction(it) }.map { it.name.uppercase() }.toSet()
        val entityTables = tables.filter { it.name.uppercase() !in junctions }
        val entityNames = entityTables.map { it.name.uppercase() }.toSet()
        val byName = tables.associateBy { it.name.uppercase() }

        val entities = entityTables.map { t ->
            // foreign keys become associations; a key that is also a foreign key stays as an identifier
            val fkCols = fkColumns(t)
            val attrs = t.columns.filter { it.pk || it.name.uppercase() !in fkCols }.map { Attribute(it.name, it.pk) }
            Entity(t.name, attrs)
        }

        val associations = ArrayList<Association>()

        // specialisations: the sub-types of one parent sharing a type column are one link
        val subTypes = entityTables.mapNotNull { t -> specialisation(t)?.let { (f, col) -> Triple(t, f, col) } }
            .filter { (_, f, _) -> f.table.uppercase() in entityNames }
        val isaKeys = HashSet<Pair<String, Session.ForeignKey>>()
        for ((key, group) in subTypes.groupBy { (_, f, col) -> f.table.uppercase() to col }) {
            val parent = byName[key.first] ?: continue
            group.forEach { (t, f, _) -> isaKeys += t.name.uppercase() to f }
            // the parent's CHECK (statut IN (…)) lists every sub-type: a partition, else an exclusion
            val partition = parent.checkIn[key.second] == group.size
            val constraint = if (partition) "P" else "X"
            associations += Association(
                id = "isa:${parent.name}.${key.second}".lowercase(),
                defaultName = constraint,
                legs = listOf(Leg(parent.name, "")) + group.map { (t, _, _) -> Leg(t.name, "") },
                attributes = emptyList(),
                isa = true, constraint = constraint,
            )
        }

        var counter = 0
        for (t in entityTables) {
            val pk = keys(t)
            for (f in fks(t)) {
                if ((t.name.uppercase() to f) in isaKeys) continue
                if (f.table.uppercase() !in entityNames) continue
                counter++
                val cols = t.columns.filter { c -> f.columns.any { it.equals(c.name, true) } }
                val mandatory = cols.all { it.notNull || it.pk }
                // the key covers the whole primary key: one row per parent row
                val oneToOne = pk.isNotEmpty() && f.columns.map { it.uppercase() }.containsAll(pk)
                associations += Association(
                    // a one-column key keeps the id it always had, so names given to it stay
                    id = "fk:${t.name}.${f.columns.joinToString("+")}".lowercase(),
                    defaultName = "R$counter",
                    legs = listOf(Leg(t.name, if (mandatory) "1,1" else "0,1"), Leg(f.table, if (oneToOne) "0,1" else "0,n")),
                    attributes = emptyList(),
                )
            }
        }
        for (t in tables.filter { it.name.uppercase() in junctions }) {
            val pk = keys(t)
            val legs = fks(t).filter { f -> f.columns.any { it.uppercase() in pk } }
                .map { it.table }.filter { it.uppercase() in entityNames }
                .map { Leg(it, "0,n") }
            if (legs.size < 2) continue
            val fkCols = fkColumns(t)
            associations += Association(
                id = "jt:${t.name}".lowercase(),
                defaultName = t.name.lowercase(),
                legs = legs,
                attributes = t.columns.filter { !it.pk && it.name.uppercase() !in fkCols }.map { it.name },
            )
        }
        return Mcd(entities, associations)
    }
}
