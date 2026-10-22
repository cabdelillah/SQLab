package dz.kay.sqlab.engine

/**
 * SELECT … FOR UPDATE [OF col] [NOWAIT | WAIT n | SKIP LOCKED]. SQLab has one user, so there is
 * nothing to lock: the clause is dropped. A PL/SQL cursor declared FOR UPDATE also fetches the rowid
 * of the locked table, so that UPDATE/DELETE … WHERE CURRENT OF can find the cursor's current row.
 */
object ForUpdate {

    const val ROWID_COLUMN = "SQLAB_ROWID"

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

    /** Where the top-level FOR UPDATE clause starts, or -1. */
    private fun clauseStart(sig: List<Tok>): Int {
        val d = depths(sig)
        return sig.indices.firstOrNull { d[it] == 0 && sig[it].isWord("FOR") && sig.getOrNull(it + 1)?.isWord("UPDATE") == true } ?: -1
    }

    fun has(sig: List<Tok>) = sig.firstOrNull()?.isWord("SELECT", "WITH") == true && clauseStart(sig) >= 0

    fun strip(sig: List<Tok>): List<Tok> {
        if (!has(sig)) return sig
        return sig.subList(0, clauseStart(sig))
    }

    /** The query without FOR UPDATE, with the locked table's rowid added as the last column [ROWID_COLUMN]. */
    fun withRowid(sig: List<Tok>): List<Tok> {
        val at = clauseStart(sig)
        val clause = sig.subList(at, sig.size)
        val query = sig.subList(0, at)
        val d = depths(query)
        val from = query.indices.firstOrNull { d[it] == 0 && query[it].isWord("FROM") }
            ?: throw OraException(923, "FROM keyword not found where expected")
        if ((0 until from).any { d[it] == 0 && query[it].isWord("DISTINCT", "UNIQUE") } ||
            query.indices.any { d[it] == 0 && query[it].isWord("GROUP", "UNION", "INTERSECT", "MINUS") })
            throw OraException(1786, "FOR UPDATE of this query expression is not allowed",
                "FOR UPDATE needs a query whose rows come straight from a table: no DISTINCT, GROUP BY or UNION.")
        // FOR UPDATE OF x.col locks x; otherwise the first table of FROM
        val of = clause.indexOfFirst { it.isWord("OF") }
        val qualifier = if (of >= 0 && clause.getOrNull(of + 2)?.isOp(".") == true) clause[of + 1].text else {
            var end = from + 1
            while (end < query.size && !(d[end] == 0 && (query[end].isOp(",") || query[end].isWord("WHERE", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "ORDER", "NATURAL")))) end++
            query.subList(from + 1, end).lastOrNull { it.type == TokType.WORD || it.type == TokType.QIDENT }?.text ?: ""
        }
        val line = query[from].line
        val extra = listOf(Tok(TokType.PUNCT, ",", 0, 0, line), Tok(TokType.WORD, qualifier, 0, 0, line), Tok(TokType.OP, ".", 0, 0, line),
            Tok(TokType.WORD, "rowid", 0, 0, line), Tok(TokType.WORD, "AS", 0, 0, line), Tok(TokType.WORD, ROWID_COLUMN, 0, 0, line))
        return query.subList(0, from) + extra + query.subList(from, query.size)
    }
}
