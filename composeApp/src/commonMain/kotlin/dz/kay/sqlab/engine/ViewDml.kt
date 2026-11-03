package dz.kay.sqlab.engine

/**
 * INSERT / UPDATE / DELETE through a view, as Oracle allows on a view over one table.
 * SQLite views are read-only, so the statement is rewritten onto the base table and then runs like
 * any DML (row triggers included). UPDATE and DELETE find their rows through a temporary copy of the
 * view that also returns the base table's rowid. WITH CHECK OPTION is enforced by temporary triggers
 * for the statement; WITH READ ONLY, GROUP BY, DISTINCT, aggregates and joins raise Oracle's errors.
 */
class ViewDml(private val s: Session) {

    /** CREATE [OR REPLACE] [NO]FORCE VIEW name [(columns)] AS query [WITH CHECK OPTION | WITH READ ONLY]. */
    class Def(val name: String, val columns: List<String>?, val query: List<Tok>, val option: String?)

    /** The view's columns and where each comes from: [base] is null for an expression (a virtual column). */
    private class Shape(val table: String, val qual: String, val names: List<String>, val base: List<String?>, val query: List<Tok>, val from: Int)

    companion object {
        private var seq = 0

        fun parse(sig: List<Tok>): Def? {
            val v = sig.indexOfFirst { it.isWord("VIEW") }
            val name = sig.getOrNull(v + 1)?.takeIf { v >= 0 }?.text ?: return null
            var k = v + 2
            var columns: List<String>? = null
            if (sig.getOrNull(k)?.isOp("(") == true) {
                val (els, close) = Ddl.splitElements(sig, k)
                columns = els.map { it.first().text }
                k = close + 1
            }
            if (sig.getOrNull(k)?.isWord("AS") != true) return null
            var depth = 0
            for (j in k + 1 until sig.size) {
                val t = sig[j]
                if (t.isOp("(")) depth++
                if (t.isOp(")")) depth--
                if (depth == 0 && t.isWord("WITH") && sig.getOrNull(j + 1)?.isWord("CHECK", "READ") == true)
                    return Def(name, columns, sig.subList(k + 1, j), if (sig[j + 1].isWord("CHECK")) "CHECK OPTION" else "READ ONLY")
            }
            return Def(name, columns, sig.subList(k + 1, sig.size), null)
        }

        private val aggregates = setOf("COUNT", "SUM", "AVG", "MIN", "MAX", "STDDEV", "VARIANCE", "LISTAGG")

        private fun notLegal(why: String) = OraException(1732, "data manipulation operation not legal on this view",
            "$why, so Oracle can't tell which table rows to change. Change the table itself instead.")
    }

    fun isView(name: String): Boolean =
        s.conn.query("SELECT 1 FROM main.sqlite_master WHERE type = 'view' AND name = ? COLLATE NOCASE", listOf(name.trim('"'))).rows.isNotEmpty()

    /** Runs DML whose target [view] is a view: [run] executes the statement rewritten onto the base table. */
    fun run(sig: List<Tok>, kind: String, tableIdx: Int, view: String, run: (List<Tok>) -> Int): Int {
        val src = s.conn.query("SELECT coalesce(v.source, m.sql) FROM main.sqlite_master m LEFT JOIN sqlab_view_src v ON v.name = m.name " +
            "WHERE m.type = 'view' AND m.name = ? COLLATE NOCASE", listOf(view.trim('"'))).rows.firstOrNull()?.get(0)?.toString()
        val def = src?.let { parse(Lexer.significant(it).filterNot { t -> t.isOp(";") }) }
            ?: throw notLegal("SQLab can't read this view's definition")
        if (def.option == "READ ONLY")
            throw OraException(42399, "cannot perform a DML operation on a read-only view",
                "${view.uppercase()} was created WITH READ ONLY. Change the table it shows instead.")
        val shape = shape(def)

        val n = ++seq
        val helper = "sqlab_vk_$n"
        val cols = (shape.names + "sqlab_rid").joinToString(", ") { s.quoteIdent(it) }
        val withRid = shape.query.subList(0, shape.from) + Lexer.significant(", ${shape.qual}.rowid") + shape.query.subList(shape.from, shape.query.size)
        val temp = ArrayList<String>()
        try {
            s.conn.execute("CREATE TEMP VIEW $helper ($cols) AS " + s.translate(withRid))
            temp += "DROP VIEW IF EXISTS temp.$helper"
            if (def.option == "CHECK OPTION" && kind != "DELETE") {
                val trg = "sqlab_vchk_$n"
                s.conn.execute("CREATE TEMP TRIGGER $trg AFTER $kind ON ${s.quoteIdent(shape.table)} " +
                    "WHEN NOT EXISTS (SELECT 1 FROM temp.$helper WHERE sqlab_rid = NEW.rowid) " +
                    "BEGIN SELECT RAISE(ABORT, 'ORA-01402: view WITH CHECK OPTION where-clause violation'); END")
                temp.add(0, "DROP TRIGGER IF EXISTS temp.$trg")
            }
            val text = when (kind) {
                "INSERT" -> insert(sig, tableIdx, shape)
                "UPDATE" -> update(sig, tableIdx, view, shape, helper)
                else -> delete(sig, tableIdx, view, shape, helper)
            }
            return run(Lexer.significant(text))
        } finally {
            temp.forEach { try { s.conn.execute(it) } catch (_: Exception) {} }
            s.invalidateSchema()
        }
    }

    private fun shape(def: Def): Shape {
        val q = def.query
        if (q.firstOrNull()?.isWord("SELECT") != true) throw notLegal("This view isn't a simple SELECT")
        if (q.getOrNull(1)?.isWord("DISTINCT", "UNIQUE") == true) throw notLegal("This view uses DISTINCT")
        var depth = 0
        var from = -1
        var fromEnd = q.size
        for ((j, t) in q.withIndex()) {
            if (t.isOp("(")) depth++
            if (t.isOp(")")) depth--
            if (depth != 0) continue
            when {
                t.isWord("GROUP", "HAVING") -> throw notLegal("This view uses GROUP BY")
                t.isWord("UNION", "INTERSECT", "MINUS", "EXCEPT") -> throw notLegal("This view combines queries with ${t.upper}")
                t.isWord("CONNECT", "START") -> throw notLegal("This view uses CONNECT BY")
                t.isWord("FROM") && from < 0 -> from = j
                from >= 0 && fromEnd == q.size && t.isWord("WHERE", "ORDER") -> fromEnd = j
            }
        }
        if (from < 0) throw notLegal("This view has no FROM")
        val fromToks = q.subList(from + 1, fromEnd)
        if (fromToks.size !in 1..2 || fromToks.any { it.isOp(",", "(") || it.isWord("JOIN") })
            throw OraException(1779, "cannot modify a column which maps to a non key-preserved table",
                "This view joins several tables. SQLab changes rows only through a view on one table: change the tables themselves.")
        val table = fromToks[0].text.trim('"')
        val real = s.conn.query("SELECT name FROM main.sqlite_master WHERE type = 'table' AND name = ? COLLATE NOCASE", listOf(table)).rows
            .firstOrNull()?.get(0)?.toString() ?: throw notLegal("This view is built on another view")
        val qual = fromToks.getOrNull(1)?.text ?: real
        val baseCols = s.columnsOf(real) ?: emptyList()

        val names = ArrayList<String>()
        val base = ArrayList<String?>()
        val items = ArrayList<List<Tok>>()
        var cur = ArrayList<Tok>()
        depth = 0
        for (t in q.subList(1, from)) {
            if (t.isOp("(")) depth++
            if (t.isOp(")")) depth--
            if (t.isOp(",") && depth == 0) { items += cur; cur = ArrayList() } else cur += t
        }
        items += cur
        for (item in items) {
            item.forEachIndexed { j, t -> if (t.upper in aggregates && item.getOrNull(j + 1)?.isOp("(") == true) throw notLegal("This view uses ${t.upper}") }
            val star = item.size == 1 && item[0].isOp("*") || item.size == 3 && item[1].isOp(".") && item[2].isOp("*")
            if (star) { baseCols.forEach { names += it; base += it }; continue }
            // col | q.col, then [AS] alias
            var e = item
            var alias: String? = null
            if (e.size >= 2 && e.last().type in setOf(TokType.WORD, TokType.QIDENT) && !e[e.size - 2].isOp(".")) {
                alias = e.last().text.trim('"')
                e = e.dropLast(1)
                if (e.lastOrNull()?.isWord("AS") == true) e = e.dropLast(1)
            }
            val col = when {
                e.size == 1 && e[0].type in setOf(TokType.WORD, TokType.QIDENT) -> e[0].text.trim('"')
                e.size == 3 && e[1].isOp(".") && e[2].type in setOf(TokType.WORD, TokType.QIDENT) -> e[2].text.trim('"')
                else -> null
            }?.let { c -> baseCols.firstOrNull { it.equals(c, ignoreCase = true) } }
            names += alias ?: col ?: Ddl.join(e)
            base += col
        }
        val finalNames = def.columns?.map { it.trim('"') }?.takeIf { it.size == names.size } ?: names
        return Shape(real, qual, finalNames, base, q, from)
    }

    private fun baseOf(shape: Shape, column: String): String {
        val i = shape.names.indexOfFirst { it.equals(column.trim('"'), ignoreCase = true) }
        if (i < 0) throw OraException(904, "\"${column.trim('"').uppercase()}\": invalid identifier",
            "The view has no column called ${column.trim('"').uppercase()}.")
        return shape.base[i] ?: throw OraException(1733, "virtual column not allowed here",
            "${shape.names[i].uppercase()} is computed by the view, not stored in a table, so it can't be given a value.")
    }

    private fun aliasAfter(sig: List<Tok>, k: Int): String? {
        val t = sig.getOrNull(k) ?: return null
        return if (t.type == TokType.WORD && !t.isWord("SET", "WHERE", "VALUES", "SELECT", "RETURNING")) t.text else null
    }

    private fun whereFrom(sig: List<Tok>, from: Int): List<Tok> {
        var depth = 0
        for (k in from until sig.size) {
            if (sig[k].isOp("(")) depth++
            if (sig[k].isOp(")")) depth--
            if (depth == 0 && sig[k].isWord("WHERE")) return sig.subList(k, sig.size)
        }
        return emptyList()
    }

    private fun insert(sig: List<Tok>, tableIdx: Int, shape: Shape): String {
        var k = tableIdx + 1
        val viewCols = if (sig.getOrNull(k)?.isOp("(") == true) {
            val (els, close) = Ddl.splitElements(sig, k)
            k = close + 1
            els.map { it.last().text }
        } else shape.names
        val baseCols = viewCols.map { s.quoteIdent(baseOf(shape, it)) }
        return Ddl.join(sig.subList(0, tableIdx)) + " " + s.quoteIdent(shape.table) + " (" + baseCols.joinToString(", ") + ") " + Ddl.join(sig.subList(k, sig.size))
    }

    private fun rows(view: String, alias: String?, helper: String, where: List<Tok>) =
        "rowid IN (SELECT sqlab_rid FROM temp.$helper ${alias ?: view} ${Ddl.join(where)})"

    private fun delete(sig: List<Tok>, tableIdx: Int, view: String, shape: Shape, helper: String): String {
        val alias = aliasAfter(sig, tableIdx + 1)
        return "DELETE FROM ${s.quoteIdent(shape.table)} WHERE " + rows(view, alias, helper, whereFrom(sig, tableIdx + 1))
    }

    private fun update(sig: List<Tok>, tableIdx: Int, view: String, shape: Shape, helper: String): String {
        val alias = aliasAfter(sig, tableIdx + 1)
        val q = alias ?: view
        val setIdx = sig.indexOfFirst { it.isWord("SET") }
        val where = whereFrom(sig, setIdx)
        val assigns = ArrayList<List<Tok>>()
        var cur = ArrayList<Tok>()
        var depth = 0
        for (t in sig.subList(setIdx + 1, sig.size - where.size)) {
            if (t.isOp("(")) depth++
            if (t.isOp(")")) depth--
            if (t.isOp(",") && depth == 0) { assigns += cur; cur = ArrayList() } else cur += t
        }
        if (cur.isNotEmpty()) assigns += cur
        val table = s.quoteIdent(shape.table)
        val sets = assigns.map { a ->
            val eq = a.indexOfFirst { it.isOp("=") }
            if (eq <= 0 || a[0].isOp("(")) throw OraException(0, "SQLab supports UPDATE … SET col = value through a view, one column at a time.")
            val col = baseOf(shape, a[eq - 1].text)
            "${s.quoteIdent(col)} = (SELECT ${Ddl.join(a.subList(eq + 1, a.size))} FROM temp.$helper $q WHERE $q.sqlab_rid = $table.rowid)"
        }
        return "UPDATE $table SET ${sets.joinToString(", ")} WHERE " + rows(view, alias, helper, where)
    }
}
