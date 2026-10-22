package dz.kay.sqlab.engine

/**
 * Oracle's MERGE, run as the plain statements it stands for, so triggers and checks still apply:
 *
 *     MERGE INTO target t USING source s ON (t.id = s.id)
 *     WHEN MATCHED THEN UPDATE SET t.x = s.x [WHERE …] [DELETE WHERE …]
 *     WHEN NOT MATCHED THEN INSERT (id, x) VALUES (s.id, s.x) [WHERE …]
 *
 * becomes an UPDATE of the matched rows, an INSERT … SELECT of the unmatched source rows, and the
 * optional DELETE of updated rows, with Oracle's errors for an unstable source (ORA-30926) and for
 * updating a column of the ON condition (ORA-38104).
 */
class Merge(private val session: Session) {

    // pieces stay tokens: PL/SQL variables arrive as ?N placeholders, which must not be re-lexed
    private class Parts(
        val target: String, val tAlias: String, val source: List<Tok>, val sAlias: String, val on: List<Tok>,
        val set: List<Pair<String, List<Tok>>>?, val updateWhere: List<Tok>?, val deleteWhere: List<Tok>?,
        val insertCols: List<String>?, val insertValues: List<List<Tok>>?, val insertWhere: List<Tok>?,
    )

    /** A statement from SQL text pieces and token pieces. */
    @Suppress("UNCHECKED_CAST")
    private fun q(vararg parts: Any): List<Tok> = parts.flatMap { if (it is String) Lexer.significant(it) else it as List<Tok> }

    private fun depths(t: List<Tok>): IntArray {
        val d = IntArray(t.size)
        var depth = 0
        for (i in t.indices) {
            if (t[i].isOp(")")) depth--
            d[i] = depth
            if (t[i].isOp("(")) depth++
        }
        return d
    }

    private fun closing(t: List<Tok>, open: Int): Int {
        var depth = 0
        for (i in open until t.size) {
            if (t[i].isOp("(")) depth++
            if (t[i].isOp(")")) { depth--; if (depth == 0) return i }
        }
        throw OraException(907, "missing right parenthesis", "A '(' was opened but never closed.")
    }


    private fun splitTop(t: List<Tok>): List<List<Tok>> {
        val d = depths(t)
        val out = ArrayList<List<Tok>>()
        var s = 0
        for (i in t.indices) if (d[i] == 0 && t[i].isOp(",")) { out += t.subList(s, i); s = i + 1 }
        out += t.subList(s, t.size)
        return out
    }

    private fun parse(sig: List<Tok>): Parts {
        fun expect(k: Int, word: String, hint: String) {
            if (sig.getOrNull(k)?.isWord(word) != true) throw OraException(905, "missing keyword", hint)
        }
        expect(1, "INTO", "Write MERGE INTO table USING source ON (condition) WHEN …")
        var k = 2
        val target = sig.getOrNull(k)?.text ?: throw OraException(903, "invalid table name")
        if (session.columnsOf(target) == null) throw OraException(942, "table or view does not exist", "There's no table called ${target.uppercase()}.")
        k++
        val tAlias = if (sig.getOrNull(k)?.isWord("USING") == false) sig[k++].text else target
        expect(k, "USING", "After MERGE INTO table [alias], write USING and the source table or (SELECT …).")
        k++
        val source: List<Tok>
        if (sig.getOrNull(k)?.isOp("(") == true) {
            val c = closing(sig, k); source = sig.subList(k, c + 1); k = c + 1
        } else {
            source = listOf(sig.getOrNull(k) ?: throw OraException(903, "invalid table name")); k++
        }
        val sAlias = if (sig.getOrNull(k)?.isWord("ON") == false) sig[k++].text
            else if (source.size == 1) source[0].text else "sqlab_src"
        expect(k, "ON", "Write the join condition in parentheses: ON (t.id = s.id).")
        k++
        if (sig.getOrNull(k)?.isOp("(") != true) throw OraException(969, "missing ON keyword", "Oracle wants the MERGE condition in parentheses: ON (t.id = s.id).")
        val onClose = closing(sig, k)
        val on = sig.subList(k + 1, onClose)
        k = onClose + 1

        var set: List<Pair<String, List<Tok>>>? = null
        var updateWhere: List<Tok>? = null
        var deleteWhere: List<Tok>? = null
        var insertCols: List<String>? = null
        var insertValues: List<List<Tok>>? = null
        var insertWhere: List<Tok>? = null
        val d = depths(sig)
        fun nextWhen(from: Int) = (from until sig.size).firstOrNull { d[it] == 0 && sig[it].isWord("WHEN") } ?: sig.size
        while (k < sig.size) {
            expect(k, "WHEN", "Each branch starts with WHEN MATCHED THEN or WHEN NOT MATCHED THEN.")
            val end = nextWhen(k + 1)
            val branch = sig.subList(k, end)
            if (branch.getOrNull(1)?.isWord("MATCHED") == true) {
                // WHEN MATCHED THEN UPDATE SET a = x, b = y [WHERE …] [DELETE WHERE …]
                if (branch.getOrNull(3)?.isWord("UPDATE") != true || branch.getOrNull(4)?.isWord("SET") != true)
                    throw OraException(905, "missing keyword", "Write WHEN MATCHED THEN UPDATE SET column = value.")
                val bd = depths(branch)
                val whereAt = (5 until branch.size).firstOrNull { bd[it] == 0 && branch[it].isWord("WHERE") && !branch[it - 1].isWord("DELETE") }
                val deleteAt = (5 until branch.size).firstOrNull { bd[it] == 0 && branch[it].isWord("DELETE") }
                val setEnd = listOfNotNull(whereAt, deleteAt).minOrNull() ?: branch.size
                set = splitTop(branch.subList(5, setEnd)).map { a ->
                    val eq = a.indexOfFirst { it.isOp("=") }
                    if (eq < 1) throw OraException(927, "missing equal sign", "Each SET item is column = value.")
                    a[eq - 1].text to a.subList(eq + 1, a.size)
                }
                if (whereAt != null) updateWhere = branch.subList(whereAt + 1, deleteAt ?: branch.size)
                if (deleteAt != null) {
                    if (branch.getOrNull(deleteAt + 1)?.isWord("WHERE") != true) throw OraException(905, "missing keyword", "Write DELETE WHERE condition.")
                    deleteWhere = branch.subList(deleteAt + 2, branch.size)
                }
            } else if (branch.getOrNull(1)?.isWord("NOT") == true && branch.getOrNull(2)?.isWord("MATCHED") == true) {
                // WHEN NOT MATCHED THEN INSERT [(cols)] VALUES (vals) [WHERE …]
                if (branch.getOrNull(4)?.isWord("INSERT") != true) throw OraException(905, "missing keyword", "Write WHEN NOT MATCHED THEN INSERT (columns) VALUES (values).")
                var j = 5
                if (branch.getOrNull(j)?.isOp("(") == true) {
                    val c = closing(branch, j)
                    insertCols = splitTop(branch.subList(j + 1, c)).map { it.last().text }
                    j = c + 1
                }
                if (branch.getOrNull(j)?.isWord("VALUES") != true || branch.getOrNull(j + 1)?.isOp("(") != true)
                    throw OraException(926, "missing VALUES keyword", "Write INSERT (columns) VALUES (values).")
                val c = closing(branch, j + 1)
                insertValues = splitTop(branch.subList(j + 2, c))
                if (branch.getOrNull(c + 1)?.isWord("WHERE") == true) insertWhere = branch.subList(c + 2, branch.size)
            } else throw OraException(905, "missing keyword", "Write WHEN MATCHED THEN … or WHEN NOT MATCHED THEN …")
            k = end
        }
        if (set == null && insertValues == null) throw OraException(905, "missing keyword", "MERGE needs at least one WHEN MATCHED or WHEN NOT MATCHED branch.")
        return Parts(target, tAlias, source, sAlias, on, set, updateWhere, deleteWhere, insertCols, insertValues, insertWhere)
    }

    fun run(sig: List<Tok>, binds: List<Any?>): SqlOutcome {
        val p = parse(sig)
        fun exec(stmt: List<Tok>) = session.executeStatement(stmt, binds)
        fun count(stmt: List<Tok>) = (exec(stmt).rows?.single() as? Number)?.toInt() ?: 0
        val src = q(p.source, p.sAlias)
        val tgt = "${p.target} ${p.tAlias}"
        fun and(c: List<Tok>?) = if (c == null) emptyList() else q("AND (", c, ")")
        var merged = 0

        var toDelete: List<Any?> = emptyList()
        p.set?.let { set ->
            // the ON condition's columns can't be updated
            val onCols = p.on.filter { it.type == TokType.WORD }.map { it.upper }.toSet()
            set.firstOrNull { (col, _) -> col.uppercase() in onCols }?.let { (col, _) ->
                throw OraException(38104, "Columns referenced in the ON Clause cannot be updated: \"${p.tAlias.uppercase()}\".\"${col.uppercase()}\"",
                    "Remove ${col.uppercase()} from SET: MERGE uses it to match the rows.")
            }
            // each target row may match only one source row
            if (count(q("SELECT COUNT(*) FROM $tgt WHERE (SELECT COUNT(*) FROM", src, "WHERE", p.on, ") > 1")) > 0)
                throw OraException(30926, "unable to get a stable set of rows in the source tables",
                    "A row of ${p.target.uppercase()} matches several source rows. Make the ON condition match one source row per target row.")
            val match = q("EXISTS (SELECT 1 FROM", src, "WHERE", p.on, and(p.updateWhere), ")")
            val assignments = set.flatMapIndexed { i, (col, expr) ->
                q(if (i > 0) ", " else "", "$col = (SELECT", expr, "FROM", src, "WHERE", p.on, ")")
            }
            merged += exec(q("UPDATE $tgt SET", assignments, "WHERE", match)).changed
            // DELETE WHERE applies to the rows just updated, judged on their new values
            p.deleteWhere?.let { dw ->
                toDelete = exec(q("SELECT ${p.tAlias}.rowid FROM $tgt WHERE", match, "AND EXISTS (SELECT 1 FROM", src, "WHERE", p.on, "AND (", dw, "))"))
                    .rows?.rows?.map { it[0] } ?: emptyList()
            }
        }
        p.insertValues?.let { values ->
            val cols = p.insertCols?.let { "(${it.joinToString(", ")})" } ?: ""
            val vals = values.flatMapIndexed { i, v -> q(if (i > 0) "," else "", v) }
            merged += exec(q("INSERT INTO ${p.target} $cols SELECT", vals, "FROM", src,
                "WHERE NOT EXISTS (SELECT 1 FROM $tgt WHERE", p.on, ")", and(p.insertWhere))).changed
        }
        if (toDelete.isNotEmpty()) exec(q("DELETE FROM ${p.target} WHERE rowid IN (${toDelete.joinToString(", ")})"))
        return SqlOutcome(changed = merged, message = if (merged == 1) "1 row merged." else "$merged rows merged.")
    }
}
