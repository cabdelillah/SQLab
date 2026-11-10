package dz.kay.sqlab.engine

/**
 * Lets SQL call your own PL/SQL functions, e.g. SELECT num_cmd, total_commande(num_cmd) FROM commande.
 * SQLite can't call back into PL/SQL, so for each call we compute the function for every
 * argument combination the query can see, store the results in a temporary table, and
 * replace the call with a lookup in that table.
 */
class FunctionMaterializer(private val s: Session) {
    private val conn = s.conn
    private val tempTables = ArrayList<String>()

    companion object { private var counter = 0 }

    private val clauseEnders = setOf("WHERE", "GROUP", "HAVING", "ORDER", "UNION", "INTERSECT", "MINUS", "EXCEPT", "FETCH", "OFFSET", "CONNECT", "START")

    fun rewrite(sig: List<Tok>, binds: List<Any?>): Pair<List<Tok>, List<Any?>> {
        // SQLAB_METHOD is what ObjectTypes leaves for obj.method(…)
        val own = s.plsql.storedFunctionNames() + "SQLAB_METHOD" + dz.kay.sqlab.plsql.Builtins.regexFunctions
        // package.function(…) is read as one name
        val packaged = s.plsql.packageFunctionNames()
        var toks = if (packaged.isEmpty()) sig else merge(sig, packaged)
        val names = own + packaged
        if (toks.none { it.type == TokType.WORD && it.upper in names }) return sig to binds
        val allBinds = ArrayList(binds)
        var guard = 0
        while (guard++ < 50) {
            val k = toks.indices.firstOrNull { i ->
                toks[i].type == TokType.WORD && toks[i].upper in names && toks.getOrNull(i + 1)?.isOp("(") == true &&
                    !(i > 0 && toks[i - 1].isOp("."))
            } ?: break
            toks = replaceCall(toks, k, allBinds)
        }
        return toks to allBinds
    }

    private fun merge(sig: List<Tok>, packaged: Set<String>): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        while (i < sig.size) {
            val t = sig[i]
            if (t.type == TokType.WORD && sig.getOrNull(i + 1)?.isOp(".") == true && sig.getOrNull(i + 2)?.type == TokType.WORD && sig.getOrNull(i + 3)?.isOp("(") == true &&
                sig.getOrNull(i - 1)?.isOp(".") != true && (t.upper + "." + sig[i + 2].upper) in packaged) {
                out += Tok(TokType.WORD, t.text + "." + sig[i + 2].text, t.start, sig[i + 2].end, t.line)
                i += 3
            } else { out += t; i++ }
        }
        return out
    }

    private fun closeOf(toks: List<Tok>, open: Int): Int {
        var depth = 0
        for (j in open until toks.size) {
            if (toks[j].isOp("(")) depth++
            if (toks[j].isOp(")")) { depth--; if (depth == 0) return j }
        }
        throw OraException(907, "missing right parenthesis")
    }

    private fun replaceCall(toks: List<Tok>, k: Int, binds: MutableList<Any?>): List<Tok> {
        val name = toks[k].upper
        val close = closeOf(toks, k + 1)
        val (args, _) = SqlTranslator(s).readArgs(toks, k + 1)
        val tables = toks.filter { it.type == TokType.WORD && s.columnsOf(it.text) != null }.map { it.upper }.toSet()
        val columns = tables.flatMap { s.columnsOf(it) ?: emptyList() }.map { it.uppercase() }.toSet()
        val usesColumns = args.flatten().any { it.type == TokType.WORD && it.upper in columns }

        val replacement: List<Tok>
        if (!usesColumns) {
            val values = if (args.isEmpty()) emptyList()
            else conn.query("SELECT " + args.joinToString(", ") { s.translate(it) }, binds).rows.firstOrNull() ?: emptyList()
            binds += s.plsql.callStoredFunction(name, values)
            replacement = listOf(Tok(TokType.BIND, "?${binds.size}", toks[k].start, toks[k].end, toks[k].line))
        } else {
            val from = fromClause(toks, k) ?: throw OraException(0,
                "SQLab can't use $name() with columns here", "Use it in the SELECT list or WHERE clause of a query with a FROM.")
            val argSql = args.mapIndexed { i, a -> s.translate(a) + " AS a$i" }.joinToString(", ")
            val rows = conn.query("SELECT DISTINCT $argSql FROM " + s.translate(from), binds).rows
            val table = "sqlab_fn_${++counter}"
            tempTables += table
            conn.execute("CREATE TEMP TABLE $table (" + (args.indices.map { "a$it" } + "r").joinToString(", ") + ")")
            val ph = (0..args.size).joinToString(", ") { "?${it + 1}" }
            for (r in rows) conn.execute("INSERT INTO temp.$table VALUES ($ph)", r + listOf(s.plsql.callStoredFunction(name, r)))
            val cond = args.indices.joinToString(" AND ") { i -> "a$i IS (__ARG$i)" }
            val template = Lexer.significant("(SELECT r FROM temp.$table WHERE $cond)")
            val out = ArrayList<Tok>()
            for (t in template) {
                val m = Regex("^__ARG(\\d+)$").find(t.text)
                if (m != null) out += args[m.groupValues[1].toInt()] else out += t
            }
            replacement = out
        }
        // REGEXP_LIKE is a condition, not a value: true when the stored result is 1
        val at = toks[k]
        val value = if (name != "REGEXP_LIKE") replacement else
            listOf(Tok(TokType.PUNCT, "(", at.start, at.end, at.line)) + replacement +
                listOf(Tok(TokType.OP, "=", at.start, at.end, at.line), Tok(TokType.NUMBER, "1", at.start, at.end, at.line), Tok(TokType.PUNCT, ")", at.start, at.end, at.line))
        return toks.subList(0, k) + value + toks.subList(close + 1, toks.size)
    }

    /** The FROM part (tables and joins) of the query block containing token [k]. */
    private fun fromClause(toks: List<Tok>, k: Int): List<Tok>? {
        val depth = IntArray(toks.size)
        var d = 0
        for (i in toks.indices) {
            if (toks[i].isOp(")")) d--
            depth[i] = d
            if (toks[i].isOp("(")) d++
        }
        if (toks[0].isWord("UPDATE")) {
            val set = toks.indexOfFirst { it.isWord("SET") }
            return toks.subList(1, set)
        }
        if (toks[0].isWord("DELETE")) {
            val start = if (toks.getOrNull(1)?.isWord("FROM") == true) 2 else 1
            val where = toks.indexOfFirst { it.isWord("WHERE") }.let { if (it < 0) toks.size else it }
            return toks.subList(start, where)
        }
        // enclosing SELECT: last SELECT before k whose block is still open at k
        var sel = -1
        for (i in k downTo 0) {
            if (toks[i].isWord("SELECT") && depth[i] <= depth[k] && (i..k).all { depth[it] >= depth[i] }) { sel = i; break }
        }
        if (sel < 0) return null
        val dd = depth[sel]
        var from = -1
        var j = sel + 1
        while (j < toks.size && depth[j] >= dd) {
            if (depth[j] == dd && toks[j].isWord("FROM")) { from = j; break }
            j++
        }
        if (from < 0) return null
        var end = from + 1
        while (end < toks.size && depth[end] >= dd && !(depth[end] == dd && toks[end].type == TokType.WORD && toks[end].upper in clauseEnders)) end++
        return toks.subList(from + 1, end)
    }

    fun cleanup() {
        for (t in tempTables) try { conn.execute("DROP TABLE IF EXISTS temp.$t") } catch (_: Exception) {}
        tempTables.clear()
    }
}
