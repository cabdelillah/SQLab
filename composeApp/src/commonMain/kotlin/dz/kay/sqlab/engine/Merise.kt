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

    /** One side of an association: the entity and its cardinality, e.g. "1,1" or "0,n". */
    data class Leg(val entity: String, val cardinality: String)

    /** [id] is stable across runs so a name the user gives it can be remembered. */
    data class Association(val id: String, val defaultName: String, val legs: List<Leg>, val attributes: List<String>)

    data class Mcd(val entities: List<Entity>, val associations: List<Association>)

    private fun targetTable(fk: String) = fk.substringBefore('(')

    /** A table whose key is made only of foreign keys to two or more tables is an association, not an entity. */
    fun isJunction(t: Session.TableInfo): Boolean {
        val keys = t.columns.filter { it.pk }
        return keys.size >= 2 && keys.all { it.fkTarget != null }
    }

    fun mcd(tables: List<Session.TableInfo>): Mcd {
        val junctions = tables.filter { isJunction(it) }.map { it.name.uppercase() }.toSet()
        val entityTables = tables.filter { it.name.uppercase() !in junctions }
        val entityNames = entityTables.map { it.name.uppercase() }.toSet()

        val entities = entityTables.map { t ->
            // foreign keys become associations; a key that is also a foreign key stays as an identifier
            val attrs = t.columns.filter { it.fkTarget == null || it.pk }.map { Attribute(it.name, it.pk) }
            Entity(t.name, attrs)
        }

        val associations = ArrayList<Association>()
        var counter = 0
        for (t in entityTables) {
            val singleKey = t.columns.count { it.pk } == 1
            for (c in t.columns.filter { it.fkTarget != null }) {
                val target = targetTable(c.fkTarget!!)
                if (target.uppercase() !in entityNames) continue
                counter++
                val oneToOne = c.pk && singleKey
                val child = when {
                    oneToOne -> "1,1"
                    c.notNull || c.pk -> "1,1"
                    else -> "0,1"
                }
                val parent = if (oneToOne) "0,1" else "0,n"
                associations += Association(
                    id = "fk:${t.name}.${c.name}".lowercase(),
                    defaultName = "R$counter",
                    legs = listOf(Leg(t.name, child), Leg(target, parent)),
                    attributes = emptyList(),
                )
            }
        }
        for (t in tables.filter { it.name.uppercase() in junctions }) {
            val legs = t.columns.filter { it.pk }.map { targetTable(it.fkTarget!!) }
                .filter { it.uppercase() in entityNames }
                .map { Leg(it, "0,n") }
            if (legs.size < 2) continue
            associations += Association(
                id = "jt:${t.name}".lowercase(),
                defaultName = t.name.lowercase(),
                legs = legs,
                attributes = t.columns.filter { !it.pk }.map { it.name },
            )
        }
        return Mcd(entities, associations)
    }
}
