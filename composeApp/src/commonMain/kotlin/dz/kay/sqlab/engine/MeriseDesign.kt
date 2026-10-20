package dz.kay.sqlab.engine

import kotlinx.serialization.Serializable

/**
 * An MCD drawn by the student, and the Merise rules that turn it into an MLD and CREATE TABLE:
 * - every entity becomes a table, its identifier the primary key;
 * - a binary association with a (0,1) or (1,1) side: the foreign key goes into that side's table
 *   (NOT NULL for 1,1), together with the association's attributes;
 * - (x,1) on both sides: the key goes into the 1,1 side (or the first) and is UNIQUE;
 * - (x,n) on every side, or three entities or more: the association becomes a table whose key is
 *   made of the foreign keys, plus the association's attributes.
 */
object MeriseDesign {

    @Serializable
    data class Attr(val name: String = "", val type: String = "VARCHAR2", val size: String = "30", val identifier: Boolean = false)

    @Serializable
    data class Entity(val name: String = "", val attributes: List<Attr> = listOf(Attr("", "NUMBER", "5", true)))

    /** One side of an association: the entity, and its cardinality (min 0 or 1, max "1" or "n"). */
    @Serializable
    data class Leg(val entity: String = "", val min: Int = 0, val max: String = "n") {
        val text get() = "$min,$max"
    }

    @Serializable
    data class Association(val name: String = "", val legs: List<Leg> = listOf(Leg(), Leg()), val attributes: List<Attr> = emptyList())

    @Serializable
    data class Design(val name: String = "", val entities: List<Entity> = emptyList(), val associations: List<Association> = emptyList())

    // ------------------------------------------------------------------ MLD

    data class Column(val name: String, val type: String, val primaryKey: Boolean, val notNull: Boolean, val unique: Boolean, val references: Pair<String, String>?)
    data class Table(val name: String, val columns: List<Column>, val fromAssociation: Boolean)

    private fun clean(s: String) = s.trim().replace(' ', '_')
    private fun typeSql(a: Attr): String = when (a.type.uppercase()) {
        "DATE" -> "DATE"
        "NUMBER" -> if (a.size.isBlank()) "NUMBER" else "NUMBER(${a.size.trim()})"
        else -> "${a.type.uppercase()}(${a.size.trim().ifEmpty { "30" }})"
    }

    /** What is wrong with the design, in the student's words. Empty when it can be converted. */
    fun problems(d: Design): List<String> {
        val out = ArrayList<String>()
        if (d.entities.isEmpty()) out += Lang.m("Add at least one entity.", "Ajoutez au moins une entité.")
        val names = d.entities.map { clean(it.name).uppercase() }
        d.entities.forEachIndexed { i, e ->
            val n = clean(e.name).ifEmpty { Lang.m("Entity ${i + 1}", "Entité ${i + 1}") }
            if (clean(e.name).isEmpty()) out += Lang.m("Entity ${i + 1} has no name.", "L'entité ${i + 1} n'a pas de nom.")
            if (e.attributes.none { it.identifier && clean(it.name).isNotEmpty() })
                out += Lang.m("$n needs an identifier (tick Id on one attribute).", "$n a besoin d'un identifiant (cochez Id sur un attribut).")
            e.attributes.forEach { a -> if (clean(a.name).isEmpty()) out += Lang.m("$n has an attribute without a name.", "$n a un attribut sans nom.") }
            e.attributes.groupBy { clean(it.name).uppercase() }.filter { it.key.isNotEmpty() && it.value.size > 1 }.keys
                .forEach { out += Lang.m("$n has two attributes called ${it.lowercase()}.", "$n a deux attributs nommés ${it.lowercase()}.") }
        }
        names.groupBy { it }.filter { it.key.isNotEmpty() && it.value.size > 1 }.keys
            .forEach { out += Lang.m("Two entities are called $it.", "Deux entités s'appellent $it.") }
        d.associations.forEachIndexed { i, a ->
            val n = clean(a.name).ifEmpty { Lang.m("Association ${i + 1}", "Association ${i + 1}") }
            if (clean(a.name).isEmpty()) out += Lang.m("Association ${i + 1} has no name (usually a verb).", "L'association ${i + 1} n'a pas de nom (souvent un verbe).")
            if (a.legs.size < 2) out += Lang.m("$n must link at least two entities (or one entity twice).", "$n doit relier au moins deux entités (ou deux fois la même).")
            a.legs.forEach { l -> if (clean(l.entity).uppercase() !in names) out += Lang.m("$n: choose the entity for each side.", "$n : choisissez l'entité de chaque côté.") }
        }
        return out.distinct()
    }

    /** The MLD, following the Merise rules above. Call [problems] first. */
    fun mld(d: Design): List<Table> {
        val entities = d.entities.filter { clean(it.name).isNotEmpty() }
        fun ent(name: String) = entities.first { clean(it.name).equals(clean(name), ignoreCase = true) }
        fun ids(e: Entity) = e.attributes.filter { it.identifier && clean(it.name).isNotEmpty() }
        val cols = LinkedHashMap<String, MutableList<Column>>()
        for (e in entities) cols[clean(e.name)] = e.attributes.filter { clean(it.name).isNotEmpty() }.map { a ->
            Column(clean(a.name).lowercase(), typeSql(a), a.identifier, a.identifier, false, null)
        }.toMutableList()
        val extra = ArrayList<Table>()

        /** Foreign key columns pointing at [target]'s identifier; [role] distinguishes reflexive links. */
        fun fkColumns(target: Entity, role: String?, notNull: Boolean, unique: Boolean, primaryKey: Boolean, taken: Set<String>): List<Column> =
            ids(target).map { a ->
                var name = clean(a.name).lowercase()
                if (role != null || name.uppercase() in taken) name = "${name}_${(role ?: clean(target.name)).lowercase()}"
                Column(name, typeSql(a), primaryKey, notNull || primaryKey, unique, clean(target.name) to clean(a.name).lowercase())
            }

        for (a in d.associations) {
            val legs = a.legs.filter { l -> entities.any { clean(it.name).equals(clean(l.entity), true) } }
            if (legs.size < 2) continue
            val assocAttrs = a.attributes.filter { clean(it.name).isNotEmpty() }
            val reflexive = legs.map { clean(it.entity).uppercase() }.distinct().size < legs.size
            val ones = legs.filter { it.max == "1" }
            if (legs.size == 2 && ones.isNotEmpty()) {
                // the (x,1) side receives the key of the other side
                val holder = ones.firstOrNull { it.min == 1 } ?: ones.first()
                val other = legs.first { it !== holder }
                val table = cols.getValue(clean(ent(holder.entity).name))
                val taken = table.map { it.name.uppercase() }.toSet()
                table += fkColumns(ent(other.entity), if (reflexive) clean(a.name) else null,
                    notNull = holder.min == 1, unique = other.max == "1", primaryKey = false, taken = taken)
                table += assocAttrs.map { at -> Column(clean(at.name).lowercase(), typeSql(at), false, false, false, null) }
            } else {
                // (x,n) everywhere or more than two entities: the association becomes a table
                val tcols = ArrayList<Column>()
                legs.forEachIndexed { i, l ->
                    val role = if (reflexive) "${clean(a.name)}${i + 1}" else null
                    tcols += fkColumns(ent(l.entity), role, notNull = true, unique = false, primaryKey = true, taken = tcols.map { it.name.uppercase() }.toSet())
                }
                tcols += assocAttrs.map { at -> Column(clean(at.name).lowercase(), typeSql(at), false, false, false, null) }
                extra += Table(clean(a.name), tcols, true)
            }
        }
        return cols.map { (n, c) -> Table(n, c, false) } + extra
    }

    /** MLD in the usual notation: TABLE (_key_, column, #foreign_key). */
    fun mldText(tables: List<Table>): String = tables.joinToString("\n") { t ->
        t.name.uppercase() + " (" + t.columns.joinToString(", ") { c ->
            (if (c.references != null) "#" else "") + (if (c.primaryKey) "_${c.name}_" else c.name)
        } + ")"
    }

    /** CREATE TABLE statements in dependency order (referenced tables first). */
    fun sql(d: Design): String {
        val tables = mld(d)
        val byName = tables.associateBy { it.name.uppercase() }
        val done = LinkedHashSet<String>()
        fun visit(t: Table, path: Set<String>) {
            val key = t.name.uppercase()
            if (key in done || key in path) return
            t.columns.mapNotNull { it.references?.first?.uppercase() }.distinct()
                .forEach { r -> byName[r]?.let { if (r != key) visit(it, path + key) } }
            done += key
        }
        tables.forEach { visit(it, emptySet()) }
        val out = StringBuilder()
        out.appendLine("-- " + Lang.m("Generated from the MCD", "Généré depuis le MCD") + (if (d.name.isNotBlank()) " ${d.name.trim()}" else ""))
        out.appendLine("-- " + mldText(tables).replace("\n", "\n-- "))
        out.appendLine()
        for (key in done) {
            val t = byName.getValue(key)
            val tn = t.name.lowercase()
            val pks = t.columns.filter { it.primaryKey }
            val w = t.columns.maxOf { it.name.length }.coerceAtLeast(4)
            val lines = ArrayList<String>()
            for (c in t.columns) {
                val sb = StringBuilder("    ").append(c.name.padEnd(w)).append("  ").append(c.type)
                if (c.primaryKey && pks.size == 1) sb.append(" PRIMARY KEY")
                if (c.notNull && !(c.primaryKey && pks.size == 1)) sb.append(" NOT NULL")
                if (c.unique) sb.append(" UNIQUE")
                lines += sb.toString()
            }
            if (pks.size > 1) lines += "    CONSTRAINT pk_$tn PRIMARY KEY (${pks.joinToString(", ") { it.name }})"
            t.columns.filter { it.references != null }.forEach { c ->
                lines += "    CONSTRAINT fk_${tn}_${c.name} FOREIGN KEY (${c.name}) REFERENCES ${c.references!!.first.lowercase()}(${c.references.second})"
            }
            out.appendLine("CREATE TABLE $tn (")
            out.appendLine(lines.joinToString(",\n"))
            out.appendLine(");")
            out.appendLine()
        }
        return out.toString().trimEnd() + "\n"
    }

    /** The design as an [Merise.Mcd], to draw it with the same diagram as the Models tab. */
    fun toMcd(d: Design): Merise.Mcd {
        val names = d.entities.map { clean(it.name) }.filter { it.isNotEmpty() }
        return Merise.Mcd(
            entities = d.entities.filter { clean(it.name).isNotEmpty() }.map { e ->
                Merise.Entity(clean(e.name), e.attributes.filter { clean(it.name).isNotEmpty() }.map { Merise.Attribute(clean(it.name), it.identifier) })
            },
            associations = d.associations.mapIndexedNotNull { i, a ->
                val legs = a.legs.filter { l -> names.any { it.equals(clean(l.entity), true) } }.map { Merise.Leg(clean(it.entity), it.text) }
                if (legs.size < 2) null
                else Merise.Association("d$i", clean(a.name).ifEmpty { "?" }, legs, a.attributes.filter { clean(it.name).isNotEmpty() }.map { clean(it.name) })
            },
        )
    }

    /** The commandes exercise as an MCD, to show how the designer works. */
    val example = Design(
        name = "commandes",
        entities = listOf(
            Entity("CLIENT", listOf(Attr("num_cli", "NUMBER", "5", true), Attr("nom", "VARCHAR2", "30"), Attr("prenom", "VARCHAR2", "30"), Attr("ville", "VARCHAR2", "30"))),
            Entity("COMMANDE", listOf(Attr("num_cmd", "NUMBER", "5", true), Attr("date_cmd", "DATE", ""))),
            Entity("ARTICLE", listOf(Attr("num_art", "NUMBER", "5", true), Attr("designation", "VARCHAR2", "50"), Attr("prix", "NUMBER", "10"))),
        ),
        associations = listOf(
            Association("passer", listOf(Leg("CLIENT", 0, "n"), Leg("COMMANDE", 1, "1"))),
            Association("ligne_cmd", listOf(Leg("COMMANDE", 1, "n"), Leg("ARTICLE", 0, "n")), listOf(Attr("qte", "NUMBER", "5"))),
        ),
    )
}
