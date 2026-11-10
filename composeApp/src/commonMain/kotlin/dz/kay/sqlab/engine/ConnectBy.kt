package dz.kay.sqlab.engine

/**
 * Hierarchical queries: SELECT … FROM t [WHERE …] START WITH … CONNECT BY [NOCYCLE] PRIOR a = b [ORDER SIBLINGS BY …].
 *
 * SQLite has no CONNECT BY, so the query block becomes a recursive query: the START WITH rows, then each level
 * joined to the one before it. Every row carries its LEVEL, the path that sorts the tree parent-first like Oracle,
 * and what CONNECT_BY_ROOT, SYS_CONNECT_BY_PATH, PRIOR (in the select list) and CONNECT_BY_ISLEAF need.
 * One table per hierarchical block; a loop in the data raises ORA-01436 unless NOCYCLE is written.
 */
object ConnectBy {
    /** SQLite raises "integer overflow" on this; Session turns it into ORA-01436. */
    const val LOOP_TRAP = "abs(-9223372036854775807 - 1)"

    private fun at(sig: List<Tok>, i: Int) = sig[i].isWord("CONNECT") && sig.getOrNull(i + 1)?.isWord("BY") == true

    fun has(sig: List<Tok>) = sig.indices.any { at(sig, it) }

    private fun unsupported(what: String, t: Tok?) = OraException(0, "SQLab can't run this CONNECT BY yet: $what",
        Lang.m("Hierarchical queries work on one table: SELECT … FROM emp START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr. Put joins or UNION around it, in a subquery or a view.",
            "Les requêtes hiérarchiques fonctionnent sur une table : SELECT … FROM emp START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr. Placez jointures ou UNION autour, dans une sous-requête ou une vue.")).also { it.line = t?.line }

    fun rewrite(sig: List<Tok>, s: Session): List<Tok> {
        var toks = sig
        var guard = 0
        while (guard++ < 20) {
            val c = toks.indices.firstOrNull { at(toks, it) } ?: break
            // the query block around it: back to its SELECT, forward to its closing parenthesis
            var start = -1
            var d = 0
            var k = c
            while (k >= 0) {
                val t = toks[k]
                if (t.isOp(")")) d++
                if (t.isOp("(")) { if (d == 0) break; d-- }
                if (d == 0 && t.isWord("SELECT")) start = k
                k--
            }
            if (start < 0) throw OraException(923, "FROM keyword not found where expected")
            if (k < 0 && toks[0].isWord("WITH")) throw unsupported("it follows a WITH clause", toks[c])
            var end = c
            d = 0
            while (end < toks.size) {
                val t = toks[end]
                if (t.isOp("(")) d++
                if (t.isOp(")")) { if (d == 0) break; d-- }
                end++
            }
            toks = toks.subList(0, start) + block(toks.subList(start, end), s) + toks.subList(end, toks.size)
        }
        return toks
    }

    private fun block(b: List<Tok>, s: Session): List<Tok> {
        // where each clause starts, outside any parentheses
        val pos = LinkedHashMap<String, Int>()
        var d = 0
        for ((i, t) in b.withIndex()) {
            if (t.isOp("(")) d++
            if (t.isOp(")")) d--
            if (d != 0 || t.type != TokType.WORD) continue
            val next = b.getOrNull(i + 1)
            when {
                t.isWord("FROM") && "FROM" !in pos -> pos["FROM"] = i
                t.isWord("WHERE") && "WHERE" !in pos -> pos["WHERE"] = i
                t.isWord("START") && next?.isWord("WITH") == true -> pos["START"] = i
                t.isWord("CONNECT") && next?.isWord("BY") == true -> pos["CONNECT"] = i
                t.isWord("GROUP") && next?.isWord("BY") == true -> pos["GROUP"] = i
                t.isWord("HAVING") -> pos["HAVING"] = i
                t.isWord("ORDER") -> pos["ORDER"] = i
                t.isWord("UNION", "MINUS", "INTERSECT", "EXCEPT") -> throw unsupported("it is combined with ${t.upper}", t)
            }
        }
        fun clause(name: String, skip: Int): List<Tok>? {
            val st = pos[name] ?: return null
            val en = pos.values.filter { it > st }.minOrNull() ?: b.size
            return b.subList(st + skip, en)
        }
        val fromAt = pos["FROM"] ?: throw OraException(923, "FROM keyword not found where expected")
        var select = b.subList(1, fromAt)
        val distinct = select.firstOrNull()?.isWord("DISTINCT", "UNIQUE") == true
        if (distinct) select = select.drop(1)
        val from = clause("FROM", 1)!!
        val where = clause("WHERE", 1)
        val startWith = clause("START", 2)
        var connect = clause("CONNECT", 2)!!
        val nocycle = connect.firstOrNull()?.isWord("NOCYCLE") == true
        if (nocycle) connect = connect.drop(1)
        val group = clause("GROUP", 0)
        val having = clause("HAVING", 0)
        val order = clause("ORDER", 0)
        val like = b[0]

        if (from.isEmpty() || from.size > 3 || from.any { it.isOp(",", "(", ")") || it.isWord("JOIN") })
            throw unsupported("its FROM names more than one table", from.firstOrNull())
        val table = from[0].text
        val alias = if (from.size > 1) from.last().text else table
        val cols = s.columnsOf(table) ?: throw OraException(942, "table or view does not exist", "There's no table or view called ${table.uppercase()}.").also { it.line = from[0].line }
        fun colIndex(t: Tok): Int = cols.indexOfFirst { it.equals(t.text.trim('"'), ignoreCase = true) }.takeIf { it >= 0 }
            ?: throw OraException(904, "\"${t.text.uppercase()}\": invalid identifier", "${table.uppercase()} has no column ${t.text.uppercase()}.").also { it.line = t.line }

        /** The column after PRIOR or CONNECT_BY_ROOT at [i] (alias.col or col): its index, and the last token read. */
        fun columnAfter(toks: List<Tok>, i: Int): Pair<Int, Int> {
            var j = i + 1
            if (toks.getOrNull(j + 1)?.isOp(".") == true) j += 2
            val c = toks.getOrNull(j)?.takeIf { it.type == TokType.WORD || it.type == TokType.QIDENT }
                ?: throw unsupported("${toks[i].upper} must be followed by a column", toks[i])
            return colIndex(c) to j
        }

        /** The CONNECT BY condition seen from a child row: PRIOR x is the parent's column, LEVEL the child's level. */
        fun condition(parent: String): String {
            val out = ArrayList<String>()
            var i = 0
            while (i < connect.size) {
                val t = connect[i]
                when {
                    t.isWord("PRIOR") -> { val (c, j) = columnAfter(connect, i); out += "$parent.sqlab_c$c"; i = j }
                    t.isWord("LEVEL") && connect.getOrNull(i - 1)?.isOp(".") != true -> out += "($parent.sqlab_level + 1)"
                    else -> out += t.text
                }
                i++
            }
            return SqlTranslator.Emitter().also { e -> out.forEach { e.add(it) } }.toString()
        }
        val hasPrior = connect.any { it.isWord("PRIOR") }

        val roots = ArrayList<Int>()      // CONNECT_BY_ROOT col
        val priors = ArrayList<Int>()     // PRIOR col, outside CONNECT BY
        val paths = ArrayList<Pair<String, String>>()   // SYS_CONNECT_BY_PATH(expr, separator)
        var leaf = false

        /** A part of the outer query, with the hierarchy's pseudo-columns replaced by the columns that carry them. */
        fun outer(toks: List<Tok>, selectList: Boolean): String {
            val e = SqlTranslator.Emitter()
            // a select item made only of a pseudo-column keeps Oracle's heading
            var itemStart = 0
            var depth = 0
            fun heading(i: Int) {
                if (!selectList) return
                var end = i + 1
                var dd = 0
                while (end < toks.size) { val x = toks[end]; if (x.isOp("(")) dd++; if (x.isOp(")")) dd--; if (dd == 0 && x.isOp(",")) break; end++ }
                val item = toks.subList(itemStart, end)
                val whole = item.first().isWord("LEVEL", "CONNECT_BY_ISLEAF", "CONNECT_BY_ROOT", "PRIOR", "SYS_CONNECT_BY_PATH") && itemStart == i &&
                    item.none { it.isWord("AS") } && (item.size == 1 || item.first().isWord("CONNECT_BY_ROOT", "PRIOR") || item.last().isOp(")"))
                if (whole) pendingHeading = item.joinToString("") { it.upper } to end
            }
            var i = 0
            while (i < toks.size) {
                val t = toks[i]
                val prev = toks.getOrNull(i - 1)
                val next = toks.getOrNull(i + 1)
                if (t.isOp("(")) depth++
                if (t.isOp(")")) depth--
                when {
                    t.isWord("LEVEL") && prev?.isOp(".") != true -> { heading(i); e.add("$alias.sqlab_level") }
                    t.isWord("CONNECT_BY_ISLEAF") -> { heading(i); leaf = true; e.add("$alias.sqlab_leaf") }
                    t.isWord("CONNECT_BY_ROOT") -> {
                        heading(i)
                        val (c, j) = columnAfter(toks, i)
                        if (c !in roots) roots += c
                        e.add("$alias.sqlab_root${roots.indexOf(c)}"); i = j
                    }
                    t.isWord("PRIOR") -> {
                        heading(i)
                        val (c, j) = columnAfter(toks, i)
                        if (c !in priors) priors += c
                        e.add("$alias.sqlab_prior${priors.indexOf(c)}"); i = j
                    }
                    t.isWord("SYS_CONNECT_BY_PATH") && next?.isOp("(") == true -> {
                        heading(i)
                        val (args, close) = Ddl.splitElements(toks, i + 1)
                        if (args.size != 2) throw OraException(909, "invalid number of arguments", "Write SYS_CONNECT_BY_PATH(column, '/').").also { it.line = t.line }
                        val p = Ddl.join(args[0]) to Ddl.join(args[1])
                        if (p !in paths) paths += p
                        e.add("$alias.sqlab_path${paths.indexOf(p)}"); i = close
                    }
                    // SELECT * and alias.*: the table's own columns, not the ones added for the hierarchy
                    t.isOp("*") && selectList && depth == 0 && (prev == null || prev.isOp(",")) && (next == null || next.isOp(",")) ->
                        e.add(cols.joinToString(", ") { "$alias.${s.quoteIdent(it)}" })
                    t.type == TokType.WORD && next?.isOp(".") == true && toks.getOrNull(i + 2)?.isOp("*") == true && selectList && depth == 0 -> {
                        e.add(cols.joinToString(", ") { "$alias.${s.quoteIdent(it)}" }); i += 2
                    }
                    else -> e.add(t.text)
                }
                pendingHeading?.let { (text, end) -> if (i + 1 >= end) { e.add("AS"); e.add("\"$text\""); pendingHeading = null } }
                if (depth == 0 && t.isOp(",")) itemStart = i + 1
                i++
            }
            return e.toString()
        }

        val selectSql = outer(select, true)
        val whereSql = where?.let { outer(it, false) }
        val groupSql = group?.let { outer(it, false) }
        val havingSql = having?.let { outer(it, false) }
        // ORDER SIBLINGS BY sorts the children of each parent; a plain ORDER BY sorts the whole result
        val siblings = order?.getOrNull(1)?.isWord("SIBLINGS") == true
        val orderSql = if (order != null && !siblings) outer(order, false) else null

        val rowKey = "printf('%012d', $alias.rowid)"
        val sortKey = if (!siblings) rowKey else {
            val items = Ddl.splitElements(listOf(like.copy(type = TokType.PUNCT, text = "(")) + order!!.drop(3) + like.copy(type = TokType.PUNCT, text = ")"), 0).first
            items.filter { it.isNotEmpty() }.joinToString(" || '~' || ") { item ->
                val desc = item.last().isWord("DESC")
                val expr = Ddl.join(if (item.last().isWord("ASC", "DESC")) item.dropLast(1) else item)
                if (desc) {
                    val type = item.firstOrNull { it.type == TokType.WORD && cols.any { c -> c.equals(it.text, true) } }
                        ?.let { c -> s.conn.query("SELECT type FROM pragma_table_info(?) WHERE name = ? COLLATE NOCASE", listOf(table, c.text)).single()?.toString()?.uppercase() }.orEmpty()
                    if (!Regex("^(NUMBER|INT|INTEGER|SMALLINT|FLOAT|REAL|DEC|DECIMAL|NUMERIC|DOUBLE)").containsMatchIn(type))
                        throw unsupported("ORDER SIBLINGS BY … DESC only works on a number column here", item.first())
                    "COALESCE(printf('%020.4f', 100000000000 - ($expr)), '~')"
                } else "COALESCE(CASE WHEN typeof($expr) IN ('integer', 'real') THEN printf('%020.4f', ($expr) + 100000000000) ELSE $expr END, '~')"
            } + " || '#' || $rowKey"
        }

        val tbl = "${s.quoteIdent(table)} $alias"
        val seen = "instr(sqlab_p.sqlab_ids, '/' || $alias.rowid || '/')"
        val names = listOf("sqlab_id") + cols.indices.map { "sqlab_c$it" } + listOf("sqlab_level", "sqlab_ord", "sqlab_ids", "sqlab_cyc") +
            roots.indices.map { "sqlab_root$it" } + priors.indices.map { "sqlab_prior$it" } + paths.indices.map { "sqlab_path$it" }
        val own = listOf("$alias.rowid") + cols.map { "$alias.${s.quoteIdent(it)}" }
        val seed = "SELECT " + (own + listOf("1", "'/' || $sortKey", "'/' || $alias.rowid || '/'", "0") +
            roots.map { "$alias.${s.quoteIdent(cols[it])}" } + priors.map { "NULL" } + paths.map { (x, sep) -> "$sep || $x" }).joinToString(", ") +
            " FROM $tbl" + (startWith?.let { " WHERE " + Ddl.join(it) } ?: "")
        val guardSql = when {
            nocycle -> " AND $seen = 0"
            hasPrior -> " AND sqlab_p.sqlab_cyc = 0"
            else -> " AND sqlab_p.sqlab_level < 100000"
        }
        val step = "SELECT " + (own + listOf("sqlab_p.sqlab_level + 1", "sqlab_p.sqlab_ord || '/' || $sortKey", "sqlab_p.sqlab_ids || $alias.rowid || '/'",
            if (!nocycle && hasPrior) "$seen > 0" else "0") +
            roots.indices.map { "sqlab_p.sqlab_root$it" } + priors.map { "sqlab_p.sqlab_c$it" } +
            paths.indices.map { n -> "sqlab_p.sqlab_path$n || ${paths[n].second} || ${paths[n].first}" }).joinToString(", ") +
            " FROM $tbl, sqlab_h sqlab_p WHERE (${condition("sqlab_p")})$guardSql"
        val leafSql = if (!leaf) "" else ", CASE WHEN EXISTS (SELECT 1 FROM $tbl WHERE (${condition("sqlab_r")})" +
            (if (nocycle) " AND instr(sqlab_r.sqlab_ids, '/' || $alias.rowid || '/') = 0" else "") + ") THEN 0 ELSE 1 END AS sqlab_leaf"
        val rows = "(SELECT " + (cols.indices.map { "sqlab_r.sqlab_c$it AS ${s.quoteIdent(cols[it])}" } + names.drop(cols.size + 1).map { "sqlab_r.$it" }).joinToString(", ") +
            "$leafSql FROM sqlab_h sqlab_r) $alias"
        // a row met twice on its own branch is a loop in the data: Oracle stops with ORA-01436
        val trap = if (!nocycle && hasPrior) "(CASE WHEN $alias.sqlab_cyc = 1 THEN $LOOP_TRAP ELSE 1 END) = 1" else null
        val conditions = listOfNotNull(trap, whereSql?.let { "($it)" })
        val sql = "WITH RECURSIVE sqlab_h (${names.joinToString(", ")}) AS ($seed UNION ALL $step) SELECT " + (if (distinct) "DISTINCT " else "") + selectSql + " FROM " + rows +
            (if (conditions.isEmpty()) "" else " WHERE " + conditions.joinToString(" AND ")) +
            (groupSql?.let { " $it" } ?: "") + (havingSql?.let { " $it" } ?: "") +
            (orderSql?.let { " $it" } ?: if (group == null && !distinct) " ORDER BY $alias.sqlab_ord" else "")
        return Lexer.significant(sql).map { it.copy(start = like.start, end = like.end, line = like.line) }
    }

    private var pendingHeading: Pair<String, Int>? = null
}
