package dz.kay.sqlab.engine

/**
 * Oracle's old outer join syntax, still taught in courses:
 *
 *     SELECT c.nom, o.num_cmd FROM client c, commande o WHERE c.num_cli = o.num_cli(+)
 *
 * The (+) marks the optional table (the one that may have no matching row). SQLite only knows
 * ANSI joins, so the query is rewritten to
 *
 *     SELECT c.nom, o.num_cmd FROM client c LEFT JOIN commande o ON c.num_cli = o.num_cli
 *
 * Conditions marked (+) move into the ON of their table; the others stay in WHERE, which keeps
 * Oracle's meaning (a condition on the optional table without (+) filters the joined rows).
 * Misuse raises the error Oracle gives.
 */
object OuterJoins {

    fun hasOuterJoin(toks: List<Tok>) = toks.indices.any { isMark(toks, it) }

    private fun isMark(t: List<Tok>, k: Int) =
        t[k].isOp("(") && t.getOrNull(k + 1)?.isOp("+") == true && t.getOrNull(k + 2)?.isOp(")") == true

    /** [columnsOf] resolves an unqualified column marked (+) to its table. */
    fun rewrite(toks: List<Tok>, columnsOf: (String) -> List<String>?): List<Tok> =
        if (!hasOuterJoin(toks)) toks else rewriteLevel(toks, columnsOf)

    /** Rewrites subqueries first, then each SELECT of a UNION/MINUS chain at this level. */
    private fun rewriteLevel(toks: List<Tok>, columnsOf: (String) -> List<String>?): List<Tok> {
        // 1. parenthesised parts (subqueries, IN (…), FROM (…)) are rewritten on their own
        val flat = ArrayList<Tok>()
        var k = 0
        while (k < toks.size) {
            if (toks[k].isOp("(") && !isMark(toks, k)) {
                val close = closing(toks, k)
                val inner = toks.subList(k + 1, close)
                flat += toks[k]
                flat += if (hasOuterJoin(inner) && inner.any { it.isWord("SELECT") }) rewriteLevel(inner, columnsOf) else inner
                flat += toks[close]
                k = close + 1
            } else { flat += toks[k]; k++ }
        }
        // 2. this level: split at set operators, rewrite each SELECT
        val out = ArrayList<Tok>()
        var segStart = 0
        val d = depths(flat)
        for (i in flat.indices) {
            if (d[i] == 0 && flat[i].isWord("UNION", "INTERSECT", "MINUS", "EXCEPT")) {
                out += rewriteSelect(flat.subList(segStart, i), columnsOf)
                out += flat[i]
                segStart = i + 1
            }
        }
        out += rewriteSelect(flat.subList(segStart, flat.size), columnsOf)
        return out
    }

    private fun closing(t: List<Tok>, open: Int): Int {
        var depth = 0
        for (i in open until t.size) {
            if (t[i].isOp("(")) depth++
            if (t[i].isOp(")")) { depth--; if (depth == 0) return i }
        }
        return t.size - 1
    }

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

    private class Item(val toks: List<Tok>, val names: Set<String>, val table: String)

    private fun rewriteSelect(seg: List<Tok>, columnsOf: (String) -> List<String>?): List<Tok> {
        val d = depths(seg)
        fun top(word: String, from: Int = 0) = (from until seg.size).firstOrNull { d[it] == 0 && seg[it].isWord(word) }
        val fromIdx = top("FROM") ?: return seg
        val whereIdx = top("WHERE", fromIdx) ?: return seg
        val whereEnd = (whereIdx + 1 until seg.size).firstOrNull {
            d[it] == 0 && seg[it].isWord("GROUP", "ORDER", "HAVING", "CONNECT", "START", "FETCH", "OFFSET", "FOR")
        } ?: seg.size
        val where = seg.subList(whereIdx + 1, whereEnd)
        if (!hasOuterJoin(where)) return seg
        val wd = depths(where)
        val line = seg[whereIdx].line

        // FROM items: table [alias], separated by commas
        val fromToks = seg.subList(fromIdx + 1, whereIdx)
        val fd = depths(fromToks)
        if (fromToks.indices.any { fd[it] == 0 && fromToks[it].isWord("JOIN") })
            throw OraException(25156, "old style outer join (+) cannot be used with ANSI joins",
                "Use either the (+) syntax with commas, or LEFT JOIN … ON, not both in the same FROM.", line = line)
        val items = splitTop(fromToks, fd) { it.isOp(",") }.map { t ->
            val words = t.filter { it.type == TokType.WORD || it.type == TokType.QIDENT }
            val table = if (t.firstOrNull()?.isOp("(") == true) "" else words.firstOrNull()?.upper ?: ""
            val alias = if (t.size >= 2 && t.last().type == TokType.WORD && !t.last().isWord("DUAL")) t.last().upper else table
            Item(t, setOf(table, alias).filter { it.isNotEmpty() }.toSet(), table)
        }
        fun itemOf(name: String) = items.firstOrNull { name in it.names }

        // WHERE conditions joined by AND (BETWEEN x AND y stays whole)
        val conds = ArrayList<List<Tok>>()
        var start = 0
        var between = false
        for (i in where.indices) {
            if (wd[i] != 0) continue
            if (where[i].isWord("BETWEEN")) between = true
            else if (where[i].isWord("AND")) {
                if (between) between = false
                else { conds += where.subList(start, i); start = i + 1 }
            }
        }
        conds += where.subList(start, where.size)
        // (a.x = b.x(+)) is the same condition as without the parentheses
        for (i in conds.indices) {
            var c = conds[i]
            while (c.size > 2 && c.first().isOp("(") && closing(c, 0) == c.lastIndex) c = c.subList(1, c.lastIndex)
            conds[i] = c
        }

        val on = LinkedHashMap<Item, MutableList<List<Tok>>>()
        val keep = ArrayList<List<Tok>>()
        for (c in conds) {
            val cd = depths(c)
            val marks = c.indices.filter { cd[it] == 0 && isMark(c, it) }
            if (marks.isEmpty()) {
                // a (+) deeper inside, e.g. in (… OR …), isn't allowed
                if (hasOuterJoin(c) && c.none { it.isWord("SELECT") }) throw orOrIn(c.first().line)
                keep += c; continue
            }
            if (c.indices.any { cd[it] == 0 && c[it].isWord("OR", "IN") }) throw orOrIn(c.first().line)
            // the table of each column marked (+)
            val optional = marks.map { m ->
                val col = c.getOrNull(m - 1)
                val qualified = m >= 3 && c[m - 2].isOp(".")
                val item = if (qualified) itemOf(c[m - 3].upper)
                else items.firstOrNull { it.table.isNotEmpty() && columnsOf(it.table)?.any { n -> n.equals(col?.text, true) } == true }
                item ?: throw OraException(904, "\"${col?.text?.uppercase()}\": invalid identifier",
                    "The column marked (+) must belong to a table of the FROM list.", line = c.first().line)
            }.distinct()
            if (optional.size > 1) throw OraException(1468, "a predicate may reference only one outer-joined table",
                "Put (+) on the columns of a single table in each condition.", line = c.first().line)
            on.getOrPut(optional[0]) { ArrayList() } += c.filterIndexed { i, _ -> !marks.any { i in it..it + 2 } }
        }

        // the joined order: required tables first, then each optional one once the tables it uses are placed
        val required = items.filter { it !in on }
        if (required.isEmpty()) throw OraException(1416, "two tables cannot be outer-joined to each other",
            "Only one side of a join can be optional: remove (+) from one of the two tables.", line = line)
        val placed = required.toMutableList()
        val pending = on.keys.toMutableList()
        val order = ArrayList<Item>()
        while (pending.isNotEmpty()) {
            val next = pending.firstOrNull { opt ->
                on.getValue(opt).all { c -> qualifiers(c).all { q -> q in opt.names || placed.any { q in it.names } || itemOf(q) == null } }
            } ?: throw OraException(1416, "two tables cannot be outer-joined to each other",
                "Only one side of a join can be optional: remove (+) from one of the two tables.", line = line)
            pending -= next; placed += next; order += next
        }

        val out = ArrayList<Tok>()
        out += seg.subList(0, fromIdx + 1)
        required.forEachIndexed { i, it -> if (i > 0) out += tok(",", line, TokType.PUNCT); out += it.toks }
        for (opt in order) {
            out += word("LEFT", line); out += word("JOIN", line); out += opt.toks; out += word("ON", line)
            on.getValue(opt).forEachIndexed { i, c -> if (i > 0) out += word("AND", line); out += paren(c, line) }
        }
        if (keep.isNotEmpty()) {
            out += seg[whereIdx]
            // parentheses only where an OR needs them, so ROWNUM <= n and the like stay as written
            keep.forEachIndexed { i, c -> if (i > 0) out += word("AND", line); out += if (hasTopOr(c)) paren(c, line) else c }
        }
        out += seg.subList(whereEnd, seg.size)
        return out
    }

    private fun hasTopOr(c: List<Tok>): Boolean {
        val d = depths(c)
        return c.indices.any { d[it] == 0 && c[it].isWord("OR") }
    }

    private fun orOrIn(line: Int) = OraException(1719, "outer join operator (+) not allowed in operand of OR or IN",
        "A condition with (+) must be joined to the others with AND.", line = line)

    /** Table names or aliases used as qualifiers (x in x.col) at this level of a condition. */
    private fun qualifiers(c: List<Tok>): Set<String> {
        val d = depths(c)
        return c.indices.filter { d[it] == 0 && c[it].type == TokType.WORD && c.getOrNull(it + 1)?.isOp(".") == true }.map { c[it].upper }.toSet()
    }

    private fun splitTop(t: List<Tok>, d: IntArray, sep: (Tok) -> Boolean): List<List<Tok>> {
        val out = ArrayList<List<Tok>>()
        var s = 0
        for (i in t.indices) if (d[i] == 0 && sep(t[i])) { out += t.subList(s, i); s = i + 1 }
        out += t.subList(s, t.size)
        return out.filter { it.isNotEmpty() }
    }

    private fun tok(text: String, line: Int, type: TokType) = Tok(type, text, 0, 0, line)
    private fun word(text: String, line: Int) = tok(text, line, TokType.WORD)
    private fun paren(c: List<Tok>, line: Int) = listOf(tok("(", line, TokType.PUNCT)) + c + tok(")", line, TokType.PUNCT)
}
