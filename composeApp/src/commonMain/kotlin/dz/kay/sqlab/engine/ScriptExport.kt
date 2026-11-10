package dz.kay.sqlab.engine

/**
 * A database as an Oracle script: sequences, tables (parents before children), the data as INSERTs,
 * views, procedures and functions, then triggers last so re-running the script doesn't fire them on
 * the INSERTs. Running it in an empty database rebuilds the same database.
 */
object ScriptExport {

    fun export(s: Session, dbName: String): String {
        val out = StringBuilder()
        val tables = orderByForeignKeys(s)
        out.appendLine("-- Database $dbName, exported by SQLab")
        out.appendLine("-- ${tables.size} table${if (tables.size == 1) "" else "s"}. Run it with Run all in an empty database to rebuild it.")
        out.appendLine()

        val seqs = s.conn.query("SELECT name, next_value, increment FROM sqlab_sequences ORDER BY name").rows
        if (seqs.isNotEmpty()) {
            out.appendLine("-- Sequences")
            for (r in seqs) out.appendLine("CREATE SEQUENCE ${r[0].toString().lowercase()} START WITH ${r[1]} INCREMENT BY ${r[2]};")
            out.appendLine()
        }

        val types = typesInOrder(s)
        if (types.isNotEmpty()) {
            out.appendLine("-- Types")
            // a type that others point to with REF is announced first, so the order below always works
            val announced = types.flatMap { t -> (t.attributes.map { it.second } + listOfNotNull(t.element)).mapNotNull { s.types.refTarget(it) } }.distinct().sorted()
            for (name in announced) out.appendLine("CREATE TYPE ${name.lowercase()};")
            for (t in types) { out.appendLine(t.source.trim().trimEnd(';') + ";"); out.appendLine("/") }
            // the methods' code, once every type exists
            for (t in types) t.body?.let { out.appendLine(it.trim()); out.appendLine("/") }
            out.appendLine()
        }

        for (t in tables) {
            out.appendLine(s.ddlOf(t).trim())
            out.appendLine()
        }

        for (t in tables) {
            val info = s.conn.query("SELECT name, type FROM pragma_table_info(?)", listOf(t)).rows
            val cols = info.map { it[0].toString() }
            val isDate = info.map { it[1].toString().uppercase().let { ty -> ty.startsWith("DATE") || ty.startsWith("TIMESTAMP") } }
            val rows = s.conn.query("SELECT ${cols.joinToString(", ") { s.quoteIdent(it) }} FROM ${s.quoteIdent(t)}").rows
            if (rows.isEmpty()) continue
            out.appendLine("-- ${t.uppercase()}: ${rows.size} row${if (rows.size == 1) "" else "s"}")
            val colList = cols.joinToString(", ") { it.lowercase() }
            for (r in rows) {
                // an object or a collection is written as its constructor: ADRESSE_T('1 rue A', 'Alger')
                val values = r.mapIndexed { i, v -> if (v is String && (v.startsWith("{\"_t\":") || v.startsWith("{\"_ref\":"))) s.types.literal(v) else literal(v, isDate[i]) }
                out.appendLine("INSERT INTO ${t.lowercase()} ($colList) VALUES (${values.joinToString(", ")});")
            }
            out.appendLine()
        }

        val views = s.conn.query("SELECT name, sql FROM main.sqlite_master WHERE type = 'view' ORDER BY name").rows
        if (views.isNotEmpty()) {
            out.appendLine("-- Views")
            for (v in views) {
                val src = s.conn.query("SELECT source FROM sqlab_view_src WHERE name = ?", listOf(v[0].toString())).single()?.toString()
                if (src != null) out.appendLine(src.trim().trimEnd(';') + ";")
                else out.appendLine("-- ${v[0].toString().uppercase()} was created before SQLab kept view sources; SQLite's version:\n-- ${v[1].toString().replace("\n", "\n-- ")}")
            }
            out.appendLine()
        }

        val objects = s.conn.query("SELECT name, type, source FROM sqlab_objects ORDER BY CASE type WHEN 'TRIGGER' THEN 2 ELSE 1 END, name").rows
        if (objects.isNotEmpty()) {
            out.appendLine("-- Procedures, functions and triggers")
            for (o in objects) {
                val src = o[2]?.toString()?.trim() ?: continue
                out.appendLine(if (src.startsWith("CREATE", ignoreCase = true)) src else "CREATE OR REPLACE $src")
                out.appendLine("/")
                out.appendLine()
            }
        }

        out.appendLine("COMMIT;")
        return out.toString()
    }

    /** An Oracle literal for a stored value. */
    private fun literal(v: Any?, date: Boolean): String = when {
        v == null -> "NULL"
        date && v is String -> OraDate.parseIso(v)?.let { d ->
            val iso = d.iso()
            if (iso.length == 10) "DATE '$iso'" else "TO_DATE('$iso', 'YYYY-MM-DD HH24:MI:SS')"
        } ?: quote(v)
        v is Long || v is Int -> v.toString()
        v is Double -> OraValues.display(v)
        v is ByteArray -> "NULL /* binary value not exported */"
        else -> quote(v.toString())
    }

    private fun quote(s: String) = "'" + s.replace("'", "''") + "'"

    /** Types ordered so each one comes after the types it uses. */
    private fun typesInOrder(s: Session): List<ObjectTypes.UserType> {
        val all = s.types.all()
        val done = LinkedHashMap<String, ObjectTypes.UserType>()
        fun visit(t: ObjectTypes.UserType, path: Set<String>) {
            if (t.name in done || t.name in path) return
            t.supertype?.let { all[it] }?.let { visit(it, path + t.name) }
            (t.attributes.map { it.second } + listOfNotNull(t.element)).forEach { used -> all[used.substringBefore('(').trim()]?.let { visit(it, path + t.name) } }
            done[t.name] = t
        }
        all.values.forEach { visit(it, emptySet()) }
        return done.values.filter { !it.isIncomplete }
    }

    /** Tables ordered so every table comes after the tables its foreign keys point to. */
    private fun orderByForeignKeys(s: Session): List<String> {
        val tables = s.userTables()
        val parents = tables.associateWith { t ->
            s.conn.query("SELECT \"table\" FROM pragma_foreign_key_list(?)", listOf(t)).rows
                .map { it[0].toString() }.filter { p -> !p.equals(t, ignoreCase = true) }.toSet() + s.types.referencedTables(t)
        }
        val done = LinkedHashSet<String>()
        fun visit(t: String, path: Set<String>) {
            if (t in done || t in path) return
            parents[t].orEmpty().forEach { p -> tables.firstOrNull { it.equals(p, ignoreCase = true) }?.let { visit(it, path + t) } }
            done += t
        }
        tables.forEach { visit(it, emptySet()) }
        return done.toList()
    }
}
