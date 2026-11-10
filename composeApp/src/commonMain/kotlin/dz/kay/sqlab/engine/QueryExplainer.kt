package dz.kay.sqlab.engine

/**
 * Replays a SELECT the way Oracle evaluates it: FROM and each JOIN, WHERE, GROUP BY, HAVING,
 * SELECT, ORDER BY, FETCH. Each step runs a read-only query built from the user's own text,
 * so students see how many rows exist after every clause and why.
 */
class QueryExplainer(private val s: Session) {

    /** QUERY is one SELECT of a UNION / INTERSECT / MINUS; the set operators are steps of their own. */
    enum class Clause { FROM, JOIN, WHERE, GROUP_BY, HAVING, SELECT, ORDER_BY, FETCH, QUERY, UNION, UNION_ALL, INTERSECT, MINUS }

    data class Step(
        val clause: Clause,
        /** The clause as written, e.g. "NATURAL JOIN commande". */
        val code: String,
        /** What this step did, in words. */
        val note: String,
        val count: Int,
        val columns: List<String>,
        val preview: List<List<Any?>>,
        /** Something likely wrong at this step (a cartesian product, everything filtered out…). */
        val warning: String? = null,
        val error: String? = null,
    )

    class NotAQuery(message: String) : Exception(message)

    private val clauseWords = setOf("FROM", "WHERE", "GROUP", "HAVING", "ORDER", "FETCH", "OFFSET", "UNION", "INTERSECT", "MINUS", "EXCEPT", "CONNECT", "START")
    private val joinStarters = setOf("JOIN", "NATURAL", "INNER", "LEFT", "RIGHT", "FULL", "CROSS")

    fun explain(text: String): List<Step> {
        val sig = Lexer.significant(text)
        if (sig.isEmpty() || !sig[0].isWord("SELECT"))
            throw NotAQuery(Lang.m("Explain works on one SELECT statement. Put the cursor in a SELECT and try again.", "Expliquer fonctionne sur une instruction SELECT. Placez le curseur dans un SELECT et réessayez."))

        // top-level depth of every token
        val d = IntArray(sig.size)
        var depth = 0
        for (i in sig.indices) { if (sig[i].isOp(")")) depth--; d[i] = depth; if (sig[i].isOp("(")) depth++ }
        val clauses = LinkedHashMap<String, Int>()
        for (i in sig.indices) if (d[i] == 0 && sig[i].type == TokType.WORD && sig[i].upper in clauseWords && !clauses.containsKey(sig[i].upper)) clauses[sig[i].upper] = i
        if (listOf("UNION", "INTERSECT", "MINUS", "EXCEPT").any { it in clauses }) return explainSet(text, sig, d)
        val from = clauses["FROM"] ?: throw NotAQuery(Lang.m("This SELECT has no FROM clause, so there is nothing to explain.", "Ce SELECT n'a pas de clause FROM : il n'y a rien à expliquer."))

        fun pos(word: String) = clauses[word]
        val ends = clauses.values.sorted()
        fun endOf(start: Int) = ends.firstOrNull { it > start } ?: sig.size
        fun slice(a: Int, b: Int): String = if (a >= b) "" else text.substring(sig[a].start, sig[b - 1].end)

        val selectList = slice(1, from)
        val fromEnd = endOf(from)
        val where = pos("WHERE")?.let { slice(it, endOf(it)) } ?: ""
        val group = pos("GROUP")?.let { slice(it, endOf(it)) } ?: ""
        val having = pos("HAVING")?.let { slice(it, endOf(it)) } ?: ""
        val order = pos("ORDER")?.let { slice(it, endOf(it)) } ?: ""
        val fetch = (pos("OFFSET") ?: pos("FETCH"))?.let { slice(it, sig.size) } ?: ""

        val steps = ArrayList<Step>()
        fun run(sql: String): RowSet = s.executeStatement(Lexer.significant(sql), emptyList()).rows ?: RowSet.EMPTY
        fun step(clause: Clause, code: String, sql: String, note: (Int) -> String, warn: (Int) -> String? = { null }): Boolean =
            try {
                val rs = run(sql)
                steps += Step(clause, code.trim(), note(rs.rows.size), rs.rows.size, rs.columns, rs.rows.take(5), warn(rs.rows.size))
                true
            } catch (e: OraException) {
                steps += Step(clause, code.trim(), Lang.m("This step fails in Oracle.", "Cette étape échoue dans Oracle."), 0, emptyList(), emptyList(), error = e.oraMessage + if (e.hint.isNotEmpty()) "\n" + e.hint else "")
                false
            }

        // ---- FROM and each JOIN, one table at a time
        val parts = fromParts(text, sig, d, from + 1, fromEnd)
        var prevCount = -1
        val tablesSoFar = ArrayList<String>()
        for ((n, p) in parts.withIndex()) {
            val sqlSoFar = "SELECT * FROM " + slice(from + 1, p.end)
            val code = if (n == 0) "FROM " + slice(p.start, p.end) else slice(p.start, p.end)
            val tableRows = p.table?.let { t -> runCatching { run("SELECT COUNT(*) FROM $t").rows.firstOrNull()?.firstOrNull()?.toString()?.toIntOrNull() }.getOrNull() }
            val before = prevCount
            val ok = step(if (n == 0) Clause.FROM else Clause.JOIN, code, sqlSoFar,
                note = { c ->
                    when {
                        n == 0 -> Lang.m("Start with every row of ${p.label}: ${rows(c)}.", "On part de toutes les lignes de ${p.label} : ${rows(c)}.")
                        p.kind == JoinKind.NATURAL -> {
                            val common = commonColumns(tablesSoFar, p.table)
                            if (common.isEmpty()) Lang.m("Pair every row so far ($before) with every row of ${p.label} (${tableRows ?: "?"}): no shared column, so nothing is matched.", "Chaque ligne obtenue ($before) est associée à chaque ligne de ${p.label} (${tableRows ?: "?"}) : aucune colonne commune, donc rien n'est mis en correspondance.")
                            else Lang.m("Keep the pairs whose ${common.joinToString(", ") { it.lowercase() }} ${if (common.size == 1) "is" else "are"} equal on both sides: $before × ${tableRows ?: "?"} pairs → ${rows(c)}.", "On garde les paires où ${common.joinToString(", ") { it.lowercase() }} ${if (common.size == 1) "est égal" else "sont égaux"} des deux côtés : $before × ${tableRows ?: "?"} paires → ${rows(c)}.")
                        }
                        p.kind == JoinKind.CROSS || p.kind == JoinKind.COMMA ->
                            Lang.m("Pair every row so far ($before) with every row of ${p.label} (${tableRows ?: "?"}): ${rows(c)}.", "Chaque ligne obtenue ($before) est associée à chaque ligne de ${p.label} (${tableRows ?: "?"}) : ${rows(c)}.") +
                                if (p.kind == JoinKind.COMMA) Lang.m(" The WHERE clause should then keep only the matching pairs.", " La clause WHERE doit ensuite garder seulement les paires qui correspondent.") else ""
                        p.kind == JoinKind.OUTER -> Lang.m("Match rows using ${p.condition}; rows without a match are kept with NULLs: ${rows(c)}.", "Mise en correspondance avec ${p.condition} ; les lignes sans correspondance sont gardées avec des NULL : ${rows(c)}.")
                        else -> Lang.m("Keep the pairs where ${p.condition}: ${rows(c)}.", "On garde les paires où ${p.condition} : ${rows(c)}.")
                    }
                },
                warn = { c ->
                    if (n > 0 && p.kind == JoinKind.NATURAL && commonColumns(tablesSoFar, p.table).isEmpty())
                        Lang.m("Cartesian product: ${p.label} shares no column with the tables before it, so each row is paired with all ${tableRows ?: "the"} rows. Join through a table that links them.", "Produit cartésien : ${p.label} n'a aucune colonne commune avec les tables précédentes, donc chaque ligne est associée à ses ${tableRows ?: ""} lignes. Passez par une table qui les relie.")
                    else if (n > 0 && before > 0 && tableRows != null && tableRows > 1 && c == before * tableRows && p.kind != JoinKind.CROSS && p.kind != JoinKind.COMMA)
                        Lang.m("Every pair was kept ($before × $tableRows): check the join condition.", "Toutes les paires ont été gardées ($before × $tableRows) : vérifiez la condition de jointure.")
                    else null
                })
            if (!ok) return steps
            p.table?.let { tablesSoFar += it }
            prevCount = steps.last().count
        }
        val fromText = slice(from + 1, fromEnd)

        // ---- WHERE
        if (where.isNotEmpty()) {
            val before = prevCount
            if (!step(Clause.WHERE, where, "SELECT * FROM $fromText $where",
                    note = { c -> Lang.m("Keep only the rows where the condition is true: $before → ${rows(c)} (${before - c} removed).", "On garde seulement les lignes où la condition est vraie : $before → ${rows(c)} (${before - c} retirée${if (before - c > 1) "s" else ""}).") },
                    warn = { c -> if (c == 0 && before > 0) Lang.m("No row satisfies the condition. Check the values: text is case-sensitive in Oracle ('Souris' ≠ 'souris').", "Aucune ligne ne vérifie la condition. Vérifiez les valeurs : Oracle distingue majuscules et minuscules ('Souris' ≠ 'souris').") else null })) return steps
            prevCount = steps.last().count
        }

        // ---- GROUP BY / HAVING
        if (group.isNotEmpty()) {
            val keys = group.replace(Regex("^GROUP\\s+BY\\s+", RegexOption.IGNORE_CASE), "").trim()
            val before = prevCount
            if (!step(Clause.GROUP_BY, group, "SELECT $keys, COUNT(*) AS rows_in_group FROM $fromText $where $group",
                    note = { c -> Lang.m("Put rows with the same $keys together: ${rows(before)} → ${groups(c)}. Each group becomes one result row.", "On regroupe les lignes qui ont le même $keys : ${rows(before)} → ${groups(c)}. Chaque groupe devient une ligne du résultat.") })) return steps
            prevCount = steps.last().count
            if (having.isNotEmpty()) {
                val groups = prevCount
                if (!step(Clause.HAVING, having, "SELECT $keys, COUNT(*) AS rows_in_group FROM $fromText $where $group $having",
                        note = { c -> Lang.m("Keep only the groups where the condition is true: $groups → ${groups(c)}. HAVING filters groups, WHERE filters rows.", "On garde seulement les groupes où la condition est vraie : $groups → ${groups(c)}. HAVING filtre les groupes, WHERE filtre les lignes.") })) return steps
                prevCount = steps.last().count
            }
        } else if (having.isNotEmpty()) {
            steps += Step(Clause.HAVING, having, Lang.m("HAVING without GROUP BY treats all rows as one group.", "HAVING sans GROUP BY traite toutes les lignes comme un seul groupe."), 0, emptyList(), emptyList())
        }

        // ---- SELECT (projection), ORDER BY, FETCH
        val base = "SELECT $selectList FROM $fromText $where $group $having"
        val distinct = selectList.trimStart().startsWith("DISTINCT", ignoreCase = true)
        val aggregateOnly = group.isEmpty() && Regex("\\b(COUNT|SUM|AVG|MIN|MAX)\\s*\\(", RegexOption.IGNORE_CASE).containsMatchIn(selectList)
        val before = prevCount
        if (!step(Clause.SELECT, "SELECT $selectList", base,
                note = { c ->
                    when {
                        distinct -> Lang.m("Compute the columns, then DISTINCT removes duplicate rows: $before → ${rows(c)}.", "On calcule les colonnes, puis DISTINCT retire les doublons : $before → ${rows(c)}.")
                        aggregateOnly -> Lang.m("The aggregate turns all ${rows(before)} into a single result row.", "L'agrégat transforme les ${rows(before)} en une seule ligne de résultat.")
                        else -> Lang.m("Compute the columns you asked for. The row count stays $c.", "On calcule les colonnes demandées. Le nombre de lignes reste $c.")
                    }
                })) return steps
        if (order.isNotEmpty() && !step(Clause.ORDER_BY, order, "$base $order", note = { Lang.m("Sort the result. ORDER BY never changes how many rows there are.", "On trie le résultat. ORDER BY ne change jamais le nombre de lignes.") })) return steps
        if (fetch.isNotEmpty()) step(Clause.FETCH, fetch, "$base $order $fetch", note = { c -> Lang.m("Keep only the first rows of the sorted result: ${rows(c)}.", "On garde seulement les premières lignes du résultat trié : ${rows(c)}.") })
        return steps
    }

    /**
     * SELECT … UNION / UNION ALL / INTERSECT / MINUS SELECT …: each query on its own, then the results
     * combined one operator at a time from top to bottom (Oracle gives them all the same priority),
     * then the ORDER BY and FETCH that apply to the whole.
     */
    private fun explainSet(text: String, sig: List<Tok>, d: IntArray): List<Step> {
        fun slice(a: Int, b: Int): String = if (a >= b) "" else text.substring(sig[a].start, sig[b - 1].end)
        val ops = sig.indices.filter { d[it] == 0 && sig[it].isWord("UNION", "INTERSECT", "MINUS", "EXCEPT") }
        // what follows the last query belongs to the whole statement
        val tail = (ops.last() + 1 until sig.size).firstOrNull { d[it] == 0 && sig[it].isWord("ORDER", "FETCH", "OFFSET") } ?: sig.size
        val fetchAt = (tail until sig.size).firstOrNull { d[it] == 0 && sig[it].isWord("FETCH", "OFFSET") } ?: sig.size
        val order = if (tail < sig.size && sig[tail].isWord("ORDER")) slice(tail, fetchAt) else ""
        val fetch = slice(fetchAt, sig.size)
        // each query's tokens: from after the operator (and its ALL) to the next operator
        val starts = listOf(0) + ops.map { if (sig.getOrNull(it + 1)?.isWord("ALL") == true) it + 2 else it + 1 }
        val ends = ops + tail
        val steps = ArrayList<Step>()
        fun step(clause: Clause, code: String, sql: String, note: (Int) -> String, warn: (Int) -> String? = { null }): Int? =
            try {
                val rs = s.executeStatement(Lexer.significant(sql), emptyList()).rows ?: RowSet.EMPTY
                steps += Step(clause, code.trim(), note(rs.rows.size), rs.rows.size, rs.columns, rs.rows.take(5), warn(rs.rows.size))
                rs.rows.size
            } catch (e: OraException) {
                steps += Step(clause, code.trim(), Lang.m("This step fails in Oracle.", "Cette étape échoue dans Oracle."), 0, emptyList(), emptyList(), error = e.oraMessage + if (e.hint.isNotEmpty()) "\n" + e.hint else "")
                null
            }
        val counts = ArrayList<Int>()
        for (n in starts.indices) {
            val q = slice(starts[n], ends[n])
            counts += step(Clause.QUERY, q, q, note = { c -> Lang.m("Query ${n + 1} on its own: ${rows(c)}.", "La requête ${n + 1} seule : ${rows(c)}.") }) ?: return steps
        }
        var soFar = counts[0]
        for ((n, op) in ops.withIndex()) {
            val all = sig.getOrNull(op + 1)?.isWord("ALL") == true
            val clause = when { sig[op].isWord("UNION") -> if (all) Clause.UNION_ALL else Clause.UNION; sig[op].isWord("INTERSECT") -> Clause.INTERSECT; else -> Clause.MINUS }
            val before = soFar
            val other = counts[n + 1]
            val which = if (n == 0) Lang.m("query 1", "la requête 1") else Lang.m("the result so far", "le résultat obtenu")
            soFar = step(clause, slice(op, starts[n + 1]) + " " + Lang.m("query ${n + 2}", "requête ${n + 2}"), slice(0, ends[n + 1]),
                note = { c ->
                    when (clause) {
                        Clause.UNION -> Lang.m("Put $which and query ${n + 2} together, then remove the duplicate rows: $before + $other → ${rows(c)}.", "On réunit $which et la requête ${n + 2}, puis on retire les doublons : $before + $other → ${rows(c)}.")
                        Clause.UNION_ALL -> Lang.m("Put $which and query ${n + 2} together, duplicates included: $before + $other = ${rows(c)}.", "On réunit $which et la requête ${n + 2}, doublons compris : $before + $other = ${rows(c)}.")
                        Clause.INTERSECT -> Lang.m("Keep only the rows found in both $which and query ${n + 2}: ${rows(c)}.", "On garde seulement les lignes présentes à la fois dans $which et dans la requête ${n + 2} : ${rows(c)}.")
                        else -> Lang.m("Keep the rows of $which that query ${n + 2} doesn't return: $before → ${rows(c)}.", "On garde les lignes de $which que la requête ${n + 2} ne renvoie pas : $before → ${rows(c)}.")
                    }
                },
                warn = { c ->
                    when {
                        clause == Clause.UNION && c == before + other && c > 0 -> Lang.m("No duplicate was removed here, so UNION ALL gives the same result without the cost of comparing rows.", "Aucun doublon n'a été retiré : UNION ALL donne le même résultat sans le coût de la comparaison.")
                        clause == Clause.INTERSECT && c == 0 && before > 0 && other > 0 -> Lang.m("The two results have no row in common. Rows must be equal in every column to count.", "Les deux résultats n'ont aucune ligne commune. Deux lignes doivent être égales sur toutes les colonnes.")
                        else -> null
                    }
                }) ?: return steps
        }
        val whole = slice(0, tail)
        if (order.isNotEmpty() && step(Clause.ORDER_BY, order, "$whole $order", note = { Lang.m("Sort the combined result. ORDER BY comes once, at the end, and uses the first query's column names.", "On trie le résultat réuni. ORDER BY s'écrit une seule fois, à la fin, avec les noms de colonnes de la première requête.") }) == null) return steps
        if (fetch.isNotEmpty()) step(Clause.FETCH, fetch, "$whole $order $fetch", note = { c -> Lang.m("Keep only the first rows of the sorted result: ${rows(c)}.", "On garde seulement les premières lignes du résultat trié : ${rows(c)}.") })
        return steps
    }

    private fun rows(n: Int) = if (n == 1) Lang.m("1 row", "1 ligne") else Lang.m("$n rows", "$n lignes")
    private fun groups(n: Int) = if (n == 1) Lang.m("1 group", "1 groupe") else Lang.m("$n groups", "$n groupes")

    private fun commonColumns(left: List<String>, right: String?): List<String> {
        if (right == null) return emptyList()
        val l = left.flatMap { s.columnsOf(it)?.map { c -> c.uppercase() } ?: emptyList() }.toSet()
        return s.columnsOf(right)?.map { it.uppercase() }?.filter { it in l } ?: emptyList()
    }

    private enum class JoinKind { FIRST, NATURAL, INNER, OUTER, CROSS, COMMA }

    private class Part(val start: Int, val end: Int, val kind: JoinKind, val table: String?, val label: String, val condition: String)

    /** Splits the FROM clause into the first table and each JOIN (or comma) that follows. */
    private fun fromParts(text: String, sig: List<Tok>, d: IntArray, start: Int, end: Int): List<Part> {
        val cuts = ArrayList<Int>()
        cuts += start
        var k = start
        while (k < end) {
            val t = sig[k]
            if (d[k] == 0 && (t.isOp(",") || (t.type == TokType.WORD && t.upper in joinStarters))) {
                cuts += k
                // skip the rest of this join keyword run (NATURAL LEFT OUTER JOIN …)
                if (!t.isOp(",")) while (k + 1 < end && sig[k + 1].type == TokType.WORD && (sig[k + 1].upper in joinStarters || sig[k + 1].isWord("OUTER"))) k++
            }
            k++
        }
        val parts = ArrayList<Part>()
        for ((i, a) in cuts.withIndex()) {
            val b = cuts.getOrNull(i + 1) ?: end
            val words = (a until b).map { sig[it] }
            val kind = when {
                i == 0 -> JoinKind.FIRST
                words.first().isOp(",") -> JoinKind.COMMA
                words.any { it.isWord("NATURAL") } -> JoinKind.NATURAL
                words.any { it.isWord("CROSS") } -> JoinKind.CROSS
                words.any { it.isWord("LEFT", "RIGHT", "FULL") } -> JoinKind.OUTER
                else -> JoinKind.INNER
            }
            // the table is the first word after JOIN (or after the comma, or at the start)
            val afterKw = words.indexOfFirst { it.isWord("JOIN") }.let { if (it >= 0) it + 1 else if (kind == JoinKind.COMMA) 1 else 0 }
            val tableTok = words.getOrNull(afterKw)
            val table = tableTok?.takeIf { it.type == TokType.WORD || it.type == TokType.QIDENT }?.text?.trim('"')
            val label = table?.uppercase() ?: Lang.m("the subquery", "la sous-requête")
            val on = words.indexOfFirst { it.isWord("ON", "USING") }
            val condition = if (on >= 0) text.substring(words[on].start, words.last().end) else ""
            parts += Part(a, b, kind, table, label, condition)
        }
        return parts
    }
}
