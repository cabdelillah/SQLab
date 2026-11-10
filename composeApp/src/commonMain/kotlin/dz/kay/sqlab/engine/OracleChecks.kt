package dz.kay.sqlab.engine

enum class Level { ERROR, WARNING, INFO }

/**
 * A problem found before running. ERROR findings are things real Oracle rejects;
 * in strict mode they stop the statement with [error], exactly as Oracle would.
 */
data class Finding(val level: Level, val line: Int, val message: String, val error: OraException? = null)

/**
 * Checks Oracle rules that SQLite doesn't enforce, so code that works in SQLab
 * also works on the exam's Oracle.
 */
class OracleChecks(
    private val columnsOf: (String) -> List<String>?,
    /** The user's tables, to suggest a table to join through. */
    private val tables: () -> List<String> = { emptyList() },
    /** Types made with CREATE TYPE, which columns may use. */
    private val userTypes: () -> Set<String> = { emptySet() },
) {

    private val sqliteOnlyFunctions = mapOf(
        "IFNULL" to "NVL", "GROUP_CONCAT" to "LISTAGG", "STRFTIME" to "TO_CHAR", "DATETIME" to "SYSDATE or TO_DATE",
        "JULIANDAY" to "date arithmetic (date1 - date2)", "PRINTF" to "TO_CHAR", "IIF" to "CASE WHEN", "TOTAL" to "SUM",
        "RANDOM" to "DBMS_RANDOM.VALUE", "CHARINDEX" to "INSTR", "LEN" to "LENGTH", "ISNULL" to "NVL",
        "NOW" to "SYSDATE", "GETDATE" to "SYSDATE", "SUBSTRING" to "SUBSTR", "UCASE" to "UPPER", "LCASE" to "LOWER",
    )
    companion object {
        /** GRANT, REVOKE, CREATE/ALTER/DROP USER or ROLE. */
        fun isDcl(sig: List<Tok>): Boolean {
            val w0 = sig.firstOrNull() ?: return false
            return w0.isWord("GRANT", "REVOKE") || (w0.isWord("CREATE", "ALTER", "DROP") && sig.getOrNull(1)?.isWord("USER", "ROLE") == true)
        }
    }

    private val aggregates = setOf("COUNT", "SUM", "AVG", "MIN", "MAX", "STDDEV", "VARIANCE", "LISTAGG", "MEDIAN")
    private val nonColumnWords = setOf(
        "CASE", "WHEN", "THEN", "ELSE", "END", "AND", "OR", "NOT", "NULL", "IS", "IN", "LIKE", "BETWEEN", "DISTINCT",
        "AS", "SYSDATE", "USER", "ROWNUM", "TRUE", "FALSE", "DATE", "NEXTVAL", "CURRVAL", "ALL", "ANY", "SOME",
        "ESCAPE", "INTERVAL", "DAY", "MONTH", "YEAR", "FROM", "SYSTIMESTAMP", "CURRENT_DATE", "ROWID", "LEVEL",
    )
    private val clauseWords = setOf("FROM", "WHERE", "GROUP", "HAVING", "ORDER", "UNION", "INTERSECT", "MINUS", "EXCEPT",
        "FETCH", "OFFSET", "LIMIT", "CONNECT", "START", "INTO", "FOR", "WINDOW")
    private val expressionEnders = setOf(TokType.NUMBER, TokType.STRING, TokType.QIDENT)
    private val keywordsBeforeValues = setOf("SELECT", "WHERE", "AND", "OR", "NOT", "LIKE", "IN", "VALUES", "SET", "ON",
        "THEN", "ELSE", "WHEN", "BY", "IS", "BETWEEN", "CASE", "RETURN", "HAVING", "DEFAULT", "DISTINCT")

    fun check(unit: String): List<Finding> = check(Lexer.significant(unit))

    fun check(sig: List<Tok>): List<Finding> {
        if (sig.isEmpty()) return emptyList()
        val out = ArrayList<Finding>()
        val first = sig[0]
        fun err(t: Tok, e: OraException) { out += Finding(Level.ERROR, t.line, e.oraMessage, e.also { it.line = t.line }) }
        fun warn(t: Tok, msg: String) { out += Finding(Level.WARNING, t.line, msg) }
        fun info(t: Tok, msg: String) { out += Finding(Level.INFO, t.line, msg) }

        if (first.isWord("PRAGMA")) {
            err(first, OraException(900, "invalid SQL statement",
                "PRAGMA is SQLite only. Oracle (and SQLab) always check foreign keys, so just remove this line."))
            return out
        }

        // users, roles and privileges: accepted, but SQLab has a single user
        if (isDcl(sig)) {
            info(first, Lang.m("SQLab has a single user, so users, roles and privileges are accepted but not enforced.",
                "SQLab n'a qu'un seul utilisateur : les utilisateurs, rôles et privilèges sont acceptés mais pas appliqués."))
            return out
        }

        val known = HashSet<String>()
        sig.forEach { t -> if (t.type == TokType.WORD) columnsOf(t.text)?.let { cols -> known += t.upper; cols.forEach { known += it.uppercase() } } }

        for ((i, t) in sig.withIndex()) {
            val prev = if (i > 0) sig[i - 1] else null
            val next = sig.getOrNull(i + 1)
            when {
                t.type == TokType.QIDENT -> {
                    val isAlias = prev != null && (prev.isWord("AS") || prev.isOp(")") || prev.type in expressionEnders ||
                        (prev.type == TokType.WORD && prev.upper !in keywordsBeforeValues))
                    val name = t.text.trim('"')
                    if (!isAlias && name.uppercase() !in known) {
                        err(t, OraException(904, "\"$name\": invalid identifier",
                            "Double quotes are for names of columns and tables. Write text values in single quotes: '$name'."))
                    }
                }
                t.isWord("LIMIT") && prev?.isOp(".") != true ->
                    err(t, OraException(933, "SQL command not properly ended",
                        "Oracle has no LIMIT. Write FETCH FIRST n ROWS ONLY at the end, or use ROWNUM."))
                t.type == TokType.WORD && next?.isOp("(") == true && t.upper in sqliteOnlyFunctions && prev?.isOp(".") != true ->
                    err(t, OraException(904, "\"${t.upper}\": invalid identifier",
                        "${t.upper} doesn't exist in Oracle. Use ${sqliteOnlyFunctions[t.upper]} instead."))
                t.isWord("AUTOINCREMENT") ->
                    err(t, OraException(907, "missing right parenthesis",
                        "Oracle has no AUTOINCREMENT. Use a SEQUENCE with .NEXTVAL, or GENERATED AS IDENTITY."))
                t.isOp("==") || (t.isOp("=") && next?.isOp("=") == true) ->
                    err(t, OraException(936, "missing expression", "Oracle compares with a single = sign."))
                t.isWord("IF") && (next?.isWord("EXISTS") == true || (next?.isWord("NOT") == true && sig.getOrNull(i + 2)?.isWord("EXISTS") == true)) && (first.isWord("CREATE") || first.isWord("DROP")) ->
                    warn(t, "IF [NOT] EXISTS only works from Oracle 23ai. Older Oracle versions (like most labs) reject it.")
                t.isWord("VARCHAR") && next?.isOp("(") == true ->
                    info(t, "Oracle accepts VARCHAR, but recommends VARCHAR2.")
                t.isWord("BOOLEAN") && Ddl.isCreateTable(sig) ->
                    warn(t, "BOOLEAN columns only exist from Oracle 23ai. Older versions use NUMBER(1) or CHAR(1).")
            }
        }

        // multi-row VALUES (..), (..)
        if (first.isWord("INSERT")) {
            val v = sig.indexOfFirst { it.isWord("VALUES") }
            if (v >= 0 && sig.getOrNull(v + 1)?.isOp("(") == true) {
                val (_, close) = Ddl.splitElements(sig, v + 1)
                if (sig.getOrNull(close + 1)?.isOp(",") == true)
                    err(sig[close + 1], OraException(933, "SQL command not properly ended",
                        "Oracle inserts one row per INSERT … VALUES. Write one INSERT per row (or use INSERT ALL)."))
            }
        }

        // data types in CREATE TABLE
        Ddl.parseCreateTable(sig)?.let { info ->
            for (c in info.columns) {
                Ddl.checkType(c, userTypes())?.let { e -> err(c.allTokens.first(), e) }
            }
            // a comma with no column after it: SQLite would let it pass
            sig.getOrNull(info.closeIdx - 1)?.takeIf { info.closeIdx > 0 && it.isOp(",") }?.let { comma ->
                err(comma, OraException(904, ": invalid identifier",
                    Lang.m("There's a comma with no column after it. Remove the comma before the closing parenthesis.",
                        "Il y a une virgule sans colonne après elle. Supprimez la virgule avant la parenthèse fermante.")))
            }
        }

        checkSelects(sig, out)
        checkJoins(sig, { t, e -> err(t, e) }, { t, m -> warn(t, m) })
        return out
    }

    // ------------------------------------------------------------ JOIN rules

    private val joinStarters = setOf("JOIN", "NATURAL", "INNER", "LEFT", "RIGHT", "FULL", "CROSS")
    private val notAnAlias = joinStarters + clauseWords + setOf("OUTER", "ON", "USING", "AS")

    /** Edit distance, to recognise a mistyped keyword read as an alias (naural -> NATURAL). */
    private fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length)
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        return d[a.length][b.length]
    }

    /**
     * Oracle rejects INNER/LEFT/RIGHT/FULL JOIN without ON or USING (ORA-00905). It accepts a NATURAL JOIN
     * between tables with no column in common, but that silently pairs every row with every row, so warn.
     */
    private fun checkJoins(sig: List<Tok>, err: (Tok, OraException) -> Unit, warn: (Tok, String) -> Unit) {
        val d = depths(sig)
        for (f in sig.indices) {
            if (!sig[f].isWord("FROM")) continue
            val depth = d[f]
            // the FROM clause runs until the next clause word (or a closing parenthesis) at the same depth
            var end = f + 1
            while (end < sig.size && d[end] >= depth &&
                !(d[end] == depth && sig[end].type == TokType.WORD && sig[end].upper in clauseWords)) end++

            val leftCols = LinkedHashSet<String>()
            val leftTables = ArrayList<String>()
            var lastAlias: Tok? = null
            var lastTable: String? = null

            // reads "table [alias]" or "(subquery) [alias]"; returns the index after it
            fun readRef(start: Int): Int {
                var k = start
                lastAlias = null; lastTable = null
                if (k >= end) return k
                if (sig[k].isOp("(")) {
                    k++
                    while (k < end && !(d[k] == depth && sig[k].isOp(")"))) k++
                    k++
                } else if (sig[k].type == TokType.WORD || sig[k].type == TokType.QIDENT) {
                    var name = sig[k].text.trim('"'); k++
                    while (k + 1 < end && sig[k].isOp(".")) { name = sig[k + 1].text.trim('"'); k += 2 }
                    lastTable = name
                }
                if (k < end && sig[k].isWord("AS")) k++
                if (k < end && d[k] == depth && (sig[k].type == TokType.WORD || sig[k].type == TokType.QIDENT) && sig[k].upper !in notAnAlias) {
                    lastAlias = sig[k]; k++
                }
                return k
            }
            fun addLeft() { lastTable?.let { t -> leftTables += t; columnsOf(t)?.forEach { leftCols += it.uppercase() } } }

            var k = readRef(f + 1)
            addLeft()
            while (k < end) {
                val t = sig[k]
                when {
                    d[k] != depth -> k++
                    t.isOp(",") -> { k = readRef(k + 1); addLeft() }
                    t.type == TokType.WORD && t.upper in joinStarters -> {
                        var natural = false; var cross = false
                        while (k < end && sig[k].type == TokType.WORD && (sig[k].upper in joinStarters || sig[k].upper == "OUTER") && !sig[k].isWord("JOIN")) {
                            if (sig[k].isWord("NATURAL")) natural = true
                            if (sig[k].isWord("CROSS")) cross = true
                            k++
                        }
                        if (k >= end || !sig[k].isWord("JOIN")) { k++; continue }
                        val joinTok = sig[k]
                        val aliasBefore = lastAlias; val tableBefore = leftTables.lastOrNull()
                        k = readRef(k + 1)
                        val right = lastTable
                        val hasCondition = k < end && sig[k].type == TokType.WORD && sig[k].upper in setOf("ON", "USING")

                        if (!natural && !cross && !hasCondition) {
                            val typo = aliasBefore?.let { a -> listOf("NATURAL", "INNER", "LEFT", "RIGHT", "CROSS")
                                .firstOrNull { kw -> distance(a.upper, kw) in 1..2 } }
                            val hint = if (typo != null)
                                Lang.m("\"${aliasBefore.text}\" was read as an alias for ${tableBefore?.uppercase() ?: "the table"}, so this is a plain JOIN with no ON. Did you mean $typo JOIN?",
                                    "\"${aliasBefore.text}\" a été lu comme un alias de ${tableBefore?.uppercase() ?: "la table"} : c'est donc un JOIN simple sans ON. Vouliez-vous écrire $typo JOIN ?")
                            else Lang.m("A JOIN needs a condition: add ON table1.col = table2.col (or USING (col)), or write NATURAL JOIN to match the columns with the same name.",
                                "Un JOIN a besoin d'une condition : ajoutez ON table1.col = table2.col (ou USING (col)), ou écrivez NATURAL JOIN pour relier les colonnes de même nom.")
                            err(joinTok, OraException(905, "missing keyword", hint))
                        }
                        if (natural && right != null && leftTables.isNotEmpty()) {
                            val rightCols = columnsOf(right)?.map { it.uppercase() }?.toSet()
                            if (rightCols != null && leftCols.isNotEmpty() && leftCols.none { it in rightCols }) {
                                val used = (leftTables + right).map { it.uppercase() }.toSet()
                                val bridge = tables().firstOrNull { b ->
                                    b.uppercase() !in used && columnsOf(b)?.map { it.uppercase() }?.let { bc ->
                                        bc.any { it in leftCols } && bc.any { it in rightCols } } == true
                                }
                                val left = leftTables.joinToString(" + ") { it.uppercase() }
                                warn(joinTok, Lang.m(
                                    "$left and ${right.uppercase()} have no column in common, so this NATURAL JOIN pairs every row with every row (a cartesian product) instead of matching them." +
                                        (bridge?.let { b -> " Join through ${b.uppercase()} first: NATURAL JOIN ${b.lowercase()} NATURAL JOIN ${right.lowercase()}." } ?: ""),
                                    "$left et ${right.uppercase()} n'ont aucune colonne commune : ce NATURAL JOIN associe chaque ligne à chaque ligne (produit cartésien) au lieu de les relier." +
                                        (bridge?.let { b -> " Passez d'abord par ${b.uppercase()} : NATURAL JOIN ${b.lowercase()} NATURAL JOIN ${right.lowercase()}." } ?: "")))
                            }
                        }
                        lastTable = right; addLeft()
                        if (hasCondition) {
                            k++
                            while (k < end && !(d[k] == depth && (sig[k].isOp(",") || (sig[k].type == TokType.WORD && sig[k].upper in joinStarters)))) k++
                        }
                    }
                    else -> k++
                }
            }
        }
    }

    // ------------------------------------------------------------ SELECT rules

    private class Scope(val start: Int, val end: Int, val depth: Int, val clauses: Map<String, Int>)

    private fun depths(sig: List<Tok>): IntArray {
        val d = IntArray(sig.size)
        var depth = 0
        for (i in sig.indices) {
            if (sig[i].isOp(")")) depth--
            d[i] = depth
            if (sig[i].isOp("(")) depth++
        }
        return d
    }

    private fun scopes(sig: List<Tok>): List<Scope> {
        val d = depths(sig)
        val out = ArrayList<Scope>()
        for (i in sig.indices) {
            if (!sig[i].isWord("SELECT")) continue
            val depth = d[i]
            var j = i + 1
            val clauses = HashMap<String, Int>()
            while (j < sig.size) {
                if (d[j] < depth) break
                val t = sig[j]
                // LISTAGG(…) WITHIN GROUP (…) is not a GROUP BY
                if (d[j] == depth && t.type == TokType.WORD && t.upper in clauseWords && !(t.upper == "GROUP" && sig[j - 1].isWord("WITHIN"))) {
                    if (t.upper in setOf("UNION", "INTERSECT", "MINUS", "EXCEPT")) break
                    if (!clauses.containsKey(t.upper)) clauses[t.upper] = j
                }
                j++
            }
            out += Scope(i, j, depth, clauses)
        }
        return out
    }

    private fun clauseEnd(s: Scope, from: Int): Int {
        return s.clauses.values.filter { it > from }.minOrNull() ?: s.end
    }

    private fun splitTop(sig: List<Tok>, from: Int, to: Int, depth: Int, d: IntArray): List<List<Tok>> {
        val items = ArrayList<List<Tok>>()
        var cur = ArrayList<Tok>()
        for (k in from until to) {
            if (sig[k].isOp(",") && d[k] == depth) { items += cur; cur = ArrayList() } else cur += sig[k]
        }
        if (cur.isNotEmpty()) items += cur
        return items
    }

    private fun stripAlias(item: List<Tok>): List<Tok> {
        if (item.size >= 2) {
            val last = item.last()
            val before = item[item.size - 2]
            if (before.isWord("AS")) return item.subList(0, item.size - 2)
            if ((last.type == TokType.WORD || last.type == TokType.QIDENT) && !before.isOp(".") &&
                (before.type == TokType.WORD || before.type == TokType.QIDENT || before.isOp(")") || before.type == TokType.NUMBER || before.type == TokType.STRING) &&
                !last.isWord("END") && !before.isWord("DISTINCT")
            ) return item.subList(0, item.size - 1)
        }
        return item
    }

    private fun normalize(toks: List<Tok>): String {
        val sb = StringBuilder()
        var k = 0
        while (k < toks.size) {
            val t = toks[k]
            if ((t.type == TokType.WORD || t.type == TokType.QIDENT) && toks.getOrNull(k + 1)?.isOp(".") == true &&
                toks.getOrNull(k + 2)?.let { it.type == TokType.WORD || it.type == TokType.QIDENT } == true
            ) { k += 2; continue }
            sb.append(if (t.type == TokType.QIDENT) t.text.trim('"').uppercase() else t.upper).append(' ')
            k++
        }
        return sb.toString().trim()
    }

    /** Column references outside aggregate calls, normalized. */
    private fun columnRefs(item: List<Tok>): List<Pair<String, Tok>> {
        val refs = ArrayList<Pair<String, Tok>>()
        var k = 0
        while (k < item.size) {
            val t = item[k]
            val next = item.getOrNull(k + 1)
            if (t.type == TokType.WORD && next?.isOp("(") == true && t.upper in aggregates) {
                // skip the whole aggregate call
                var depth = 0
                var j = k + 1
                while (j < item.size) {
                    if (item[j].isOp("(")) depth++
                    if (item[j].isOp(")")) { depth--; if (depth == 0) break }
                    j++
                }
                k = j + 1
                // LISTAGG(…) WITHIN GROUP (ORDER BY …) belongs to the aggregate too
                if (item.getOrNull(k)?.isWord("WITHIN") == true && item.getOrNull(k + 1)?.isWord("GROUP") == true && item.getOrNull(k + 2)?.isOp("(") == true) {
                    var depth = 0
                    var e = k + 2
                    while (e < item.size) {
                        if (item[e].isOp("(")) depth++
                        if (item[e].isOp(")")) { depth--; if (depth == 0) break }
                        e++
                    }
                    k = e + 1
                }
                continue
            }
            if ((t.type == TokType.WORD || t.type == TokType.QIDENT) && next?.isOp("(") != true && t.upper !in nonColumnWords) {
                if (next?.isOp(".") == true) { k++; continue } // qualifier; the column comes next
                refs += (if (t.type == TokType.QIDENT) t.text.trim('"').uppercase() else t.upper) to t
            }
            k++
        }
        return refs
    }

    /** The item without its subqueries: COUNT(*) inside (SELECT COUNT(*) …) belongs to the subquery, not to this SELECT. */
    private fun withoutSubqueries(item: List<Tok>): List<Tok> {
        val out = ArrayList<Tok>()
        var k = 0
        while (k < item.size) {
            if (item[k].isOp("(") && item.getOrNull(k + 1)?.isWord("SELECT", "WITH") == true) {
                var depth = 0
                while (k < item.size) {
                    if (item[k].isOp("(")) depth++
                    if (item[k].isOp(")")) { depth--; if (depth == 0) break }
                    k++
                }
                k++
                continue
            }
            out += item[k]; k++
        }
        return out
    }

    private fun hasAggregate(item: List<Tok>) = item.withIndex().any { (k, t) ->
        t.type == TokType.WORD && t.upper in aggregates && item.getOrNull(k + 1)?.isOp("(") == true
    }

    private fun checkSelects(sig: List<Tok>, out: MutableList<Finding>) {
        val d = depths(sig)
        for (s in scopes(sig)) {
            val selTok = sig[s.start]
            val fromIdx = s.clauses["FROM"]
            if (fromIdx == null) {
                val e = OraException(923, "FROM keyword not found where expected",
                    "In Oracle every SELECT needs FROM. To compute a single value, use FROM DUAL.")
                out += Finding(Level.ERROR, selTok.line, e.oraMessage, e.also { it.line = selTok.line })
                continue
            }
            // AS before a table alias
            val fromEnd = clauseEnd(s, fromIdx)
            for (k in fromIdx + 1 until fromEnd) {
                if (d[k] == s.depth && sig[k].isWord("AS")) {
                    val e = OraException(933, "SQL command not properly ended",
                        "Oracle doesn't accept AS before a table alias. Write FROM client c, not FROM client AS c.")
                    out += Finding(Level.ERROR, sig[k].line, e.oraMessage, e.also { it.line = sig[k].line })
                }
            }
            // select list
            var listStart = s.start + 1
            while (listStart < sig.size && sig[listStart].isWord("DISTINCT", "ALL", "UNIQUE")) listStart++
            val listEnd = s.clauses["INTO"]?.takeIf { it < fromIdx } ?: fromIdx
            val items = splitTop(sig, listStart, listEnd, s.depth, d).map { withoutSubqueries(stripAlias(it)) }
            if (items.any { item -> item.any { it.isWord("OVER") } }) continue
            val groupIdx = s.clauses["GROUP"]
            val anyAgg = items.any { hasAggregate(it) }
            if (groupIdx != null) {
                val gStart = groupIdx + 2
                val gEnd = clauseEnd(s, groupIdx)
                val groupItems = splitTop(sig, gStart, gEnd, s.depth, d)
                val groupSet = groupItems.map { normalize(it) }.toSet()
                for (item in items) {
                    if (item.size == 1 && item[0].isOp("*")) {
                        val e = OraException(979, "not a GROUP BY expression",
                            "SELECT * can't be used with GROUP BY. List the grouped columns and aggregates.")
                        out += Finding(Level.ERROR, item[0].line, e.oraMessage, e.also { it.line = item[0].line }); break
                    }
                    if (normalize(item) in groupSet) continue
                    val bad = columnRefs(item).firstOrNull { it.first !in groupSet }
                    if (bad != null) {
                        val e = OraException(979, "not a GROUP BY expression",
                            "${bad.first} is in the SELECT list but not in GROUP BY. Add it to GROUP BY, or put it inside an aggregate like COUNT or MAX.")
                        out += Finding(Level.ERROR, bad.second.line, e.oraMessage, e.also { it.line = bad.second.line }); break
                    }
                }
            } else if (anyAgg) {
                for (item in items) {
                    val bad = columnRefs(item).firstOrNull()
                    if (bad != null) {
                        val e = OraException(937, "not a single-group group function",
                            "${bad.first} is selected next to an aggregate without GROUP BY. Add GROUP BY ${bad.first}.")
                        out += Finding(Level.ERROR, bad.second.line, e.oraMessage, e.also { it.line = bad.second.line }); break
                    }
                }
            }
            // ROWNUM with ORDER BY in the same query
            if (s.clauses.containsKey("ORDER") && (s.start until s.end).any { sig[it].isWord("ROWNUM") && d[it] == s.depth }) {
                out += Finding(Level.WARNING, selTok.line,
                    "In Oracle, ROWNUM is applied before ORDER BY. To get the top rows after sorting, sort in a subquery or use FETCH FIRST.")
            }
        }
    }
}
