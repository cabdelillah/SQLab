package dz.kay.sqlab.engine

import dz.kay.sqlab.plsql.TriggerDef

/**
 * Runs INSERT / UPDATE / DELETE. When the table has triggers, rows are processed one by
 * one so BEFORE/AFTER, FOR EACH ROW, :NEW and :OLD behave like Oracle. The whole
 * statement is atomic: if a trigger raises an error, every change is undone.
 */
class TriggerDml(private val s: Session) {
    private val conn = s.conn

    fun run(sig: List<Tok>, binds: List<Any?>): Int {
        val kind = sig[0].upper
        val tableIdx = when (kind) {
            "INSERT" -> sig.indexOfFirst { it.isWord("INTO") } + 1
            "UPDATE" -> 1
            else -> if (sig.getOrNull(1)?.isWord("FROM") == true) 2 else 1
        }
        val table = sig.getOrNull(tableIdx)?.text?.trim('"') ?: throw OraException(903, "invalid table name")
        ViewDml(s).let { v -> if (v.isView(table)) return v.run(sig, kind, tableIdx, table) { run(it, binds) } }
        s.plsql.checkMutating(table)
        val triggers = s.plsql.triggersFor(table).filter { kind in it.events }
        if (triggers.isEmpty()) {
            // Oracle's UPDATE emp e SET … / DELETE FROM emp e …: SQLite wants AS before the alias
            val aliased = if (kind != "INSERT" && alias(sig, tableIdx + 1) != null)
                sig.subList(0, tableIdx + 1) + Tok(TokType.WORD, "AS", 0, 0, sig[tableIdx].line) + sig.subList(tableIdx + 1, sig.size)
            else sig
            val plain = if (kind == "UPDATE") unqualifySet(aliased) else aliased
            return conn.execute(s.translate(plain), binds)
        }

        val cols = s.columnsOf(table) ?: throw OraException(942, "table or view does not exist")
        return atomic {
            fire(triggers, "BEFORE", false, kind, null, null, emptySet())
            val n = when (kind) {
                "INSERT" -> insert(sig, tableIdx, table, cols, binds, triggers)
                "UPDATE" -> update(sig, tableIdx, table, cols, binds, triggers)
                else -> delete(sig, tableIdx, table, cols, binds, triggers)
            }
            fire(triggers, "AFTER", false, kind, null, null, emptySet())
            n
        }
    }

    private var depth = 0

    private fun <T> atomic(block: () -> T): T {
        val name = "sqlab_sp_${depth++}"
        conn.execute("SAVEPOINT $name")
        try {
            val r = block()
            conn.execute("RELEASE $name")
            return r
        } catch (e: Throwable) {
            try { conn.execute("ROLLBACK TO $name"); conn.execute("RELEASE $name") } catch (_: Exception) {}
            throw e
        } finally {
            depth--
        }
    }

    private fun fire(
        triggers: List<TriggerDef>, timing: String, row: Boolean, event: String,
        old: Map<String, Any?>?, new: MutableMap<String, Any?>?, setCols: Set<String>,
        singleRowInsert: Boolean = false,
    ) {
        for (t in triggers) {
            if (t.timing != timing || t.forEachRow != row || !t.enabled) continue
            if (event == "UPDATE" && t.ofColumns.isNotEmpty() && setCols.none { it in t.ofColumns }) continue
            s.plsql.fireTrigger(t, event, old, new, singleRowInsert)
        }
    }

    private fun alias(sig: List<Tok>, afterTable: Int): String? {
        val t = sig.getOrNull(afterTable) ?: return null
        return if (t.type == TokType.WORD && !t.isWord("SET", "WHERE", "VALUES", "SELECT", "RETURNING")) t.text else null
    }

    /** The statement's own WHERE, not one inside a subquery of SET or VALUES. */
    private fun whereClause(sig: List<Tok>, from: Int): List<Tok> {
        var depth = 0
        for (k in from until sig.size) {
            if (sig[k].isOp("(")) depth++
            if (sig[k].isOp(")")) depth--
            if (depth == 0 && sig[k].isWord("WHERE")) return sig.subList(k, sig.size)
        }
        return emptyList()
    }

    /** SET e.sal = … → SET sal = …: Oracle allows the alias there, SQLite doesn't. */
    private fun unqualifySet(sig: List<Tok>): List<Tok> {
        val setIdx = sig.indexOfFirst { it.isWord("SET") }
        if (setIdx < 0) return sig
        val out = ArrayList<Tok>(sig.subList(0, setIdx + 1))
        var depth = 0
        var k = setIdx + 1
        var atStart = true
        while (k < sig.size) {
            val t = sig[k]
            if (depth == 0 && t.isWord("WHERE")) { out += sig.subList(k, sig.size); break }
            if (atStart && t.type == TokType.WORD && sig.getOrNull(k + 1)?.isOp(".") == true && sig.getOrNull(k + 3)?.isOp("=") == true) {
                k += 2; atStart = false; continue
            }
            if (t.isOp("(")) depth++
            if (t.isOp(")")) depth--
            atStart = depth == 0 && t.isOp(",")
            out += t; k++
        }
        return out
    }

    // ---------------------------------------------------------------- INSERT

    private fun insert(sig: List<Tok>, tableIdx: Int, table: String, cols: List<String>, binds: List<Any?>, trg: List<TriggerDef>): Int {
        var k = tableIdx + 1
        alias(sig, k)?.let { if (!sig[k].isOp("(")) k++ }
        var targetCols = cols
        if (sig.getOrNull(k)?.isOp("(") == true) {
            val (els, close) = Ddl.splitElements(sig, k)
            targetCols = els.map { it.first().text.trim('"') }
            k = close + 1
        }
        // Oracle lets a row trigger read its own table during a single-row INSERT … VALUES
        val single = sig.getOrNull(k)?.isWord("VALUES") == true
        val rows: List<List<Any?>> = if (single) {
            val (els, _) = Ddl.splitElements(sig, k + 1)
            val select = els.joinToString(", ") { s.translate(it) }
            conn.query("SELECT $select", binds).rows
        } else {
            conn.query(s.translate(sig.subList(k, sig.size)), binds).rows
        }
        val upperCols = cols.map { it.uppercase() }
        for (r in rows) {
            if (r.size != targetCols.size) throw OraException(if (r.size > targetCols.size) 913 else 947, if (r.size > targetCols.size) "too many values" else "not enough values")
            val newRec = LinkedHashMap<String, Any?>()
            upperCols.forEach { newRec[it] = null }
            val specified = HashSet<String>()
            targetCols.forEachIndexed { i, c -> newRec[c.uppercase()] = r[i]; specified += c.uppercase() }
            fire(trg, "BEFORE", true, "INSERT", null, newRec, specified, single)
            val insertCols = upperCols.filter { it in specified || newRec[it] != null }
            val colList = insertCols.joinToString(", ") { s.quoteIdent(cols[upperCols.indexOf(it)]) }
            val params = insertCols.indices.joinToString(", ") { "?${it + 1}" }
            conn.execute("INSERT INTO ${s.quoteIdent(table)} ($colList) VALUES ($params)", insertCols.map { newRec[it] })
            fire(trg, "AFTER", true, "INSERT", null, newRec, specified, single)
        }
        return rows.size
    }

    // ---------------------------------------------------------------- UPDATE

    private fun update(sig: List<Tok>, tableIdx: Int, table: String, cols: List<String>, binds: List<Any?>, trg: List<TriggerDef>): Int {
        val al = alias(sig, tableIdx + 1)
        val setIdx = sig.indexOfFirst { it.isWord("SET") }
        val where = whereClause(sig, setIdx)
        val setEnd = if (where.isEmpty()) sig.size else sig.size - where.size
        // split assignments at top level
        val assigns = ArrayList<List<Tok>>()
        var cur = ArrayList<Tok>(); var depth = 0
        for (t in sig.subList(setIdx + 1, setEnd)) {
            if (t.isOp("(")) depth++
            if (t.isOp(")")) depth--
            if (t.isOp(",") && depth == 0) { assigns += cur; cur = ArrayList() } else cur += t
        }
        if (cur.isNotEmpty()) assigns += cur
        val setCols = ArrayList<String>()
        val exprs = ArrayList<String>()
        for (a in assigns) {
            val eq = a.indexOfFirst { it.isOp("=") }
            if (eq <= 0 || a[0].isOp("(")) throw OraException(0, "SQLab supports UPDATE … SET col = value on tables with triggers")
            setCols += a[eq - 1].text.trim('"').uppercase()
            exprs += s.translate(a.subList(eq + 1, a.size))
        }
        val fromPart = s.quoteIdent(table) + (if (al != null) " $al" else "")
        val whereSql = if (where.isEmpty()) "" else s.translate(where)
        val rs = conn.query("SELECT rowid, * FROM $fromPart $whereSql", binds)
        val upperCols = cols.map { it.uppercase() }
        val ridParam = "?${binds.size + 1}"
        for (r in rs.rows) {
            val rowid = r[0]
            val old = LinkedHashMap<String, Any?>()
            upperCols.forEachIndexed { i, c -> old[c] = r[i + 1] }
            val values = conn.query("SELECT ${exprs.joinToString(", ")} FROM $fromPart WHERE rowid = $ridParam", binds + listOf(rowid)).rows.first()
            val newRec = LinkedHashMap(old)
            setCols.forEachIndexed { i, c -> newRec[c] = values[i] }
            fire(trg, "BEFORE", true, "UPDATE", old, newRec, setCols.toSet())
            val changed = upperCols.filter { it in setCols || newRec[it] != old[it] }
            if (changed.isNotEmpty()) {
                val assign = changed.mapIndexed { i, c -> "${s.quoteIdent(cols[upperCols.indexOf(c)])} = ?${i + 1}" }.joinToString(", ")
                conn.execute("UPDATE ${s.quoteIdent(table)} SET $assign WHERE rowid = ?${changed.size + 1}", changed.map { newRec[it] } + listOf(rowid))
            }
            fire(trg, "AFTER", true, "UPDATE", old, newRec, setCols.toSet())
        }
        return rs.rows.size
    }

    // ---------------------------------------------------------------- DELETE

    private fun delete(sig: List<Tok>, tableIdx: Int, table: String, cols: List<String>, binds: List<Any?>, trg: List<TriggerDef>): Int {
        val al = alias(sig, tableIdx + 1)
        val where = whereClause(sig, tableIdx)
        val fromPart = s.quoteIdent(table) + (if (al != null) " $al" else "")
        val rs = conn.query("SELECT rowid, * FROM $fromPart ${if (where.isEmpty()) "" else s.translate(where)}", binds)
        val upperCols = cols.map { it.uppercase() }
        for (r in rs.rows) {
            val old = LinkedHashMap<String, Any?>()
            upperCols.forEachIndexed { i, c -> old[c] = r[i + 1] }
            fire(trg, "BEFORE", true, "DELETE", old, null, emptySet())
            conn.execute("DELETE FROM ${s.quoteIdent(table)} WHERE rowid = ?1", listOf(r[0]))
            fire(trg, "AFTER", true, "DELETE", old, null, emptySet())
        }
        return rs.rows.size
    }
}
