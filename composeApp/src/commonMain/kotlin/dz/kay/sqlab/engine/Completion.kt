package dz.kay.sqlab.engine

/** One completion suggestion. [insert] replaces the word being typed; [detail] says where it comes from. */
data class Suggestion(val label: String, val insert: String, val kind: String, val detail: String = "")

/**
 * Autocomplete like SQL Developer: what is offered depends on where the cursor is. Tables after FROM,
 * the statement's columns in SELECT/WHERE/SET…, a record's fields after r., types where a type goes,
 * cursor attributes after %, statements at the start of a line.
 */
class Completion(private val session: Session?) {

    private enum class Ctx { TABLE, COLUMN, INSERT_COLUMNS, TYPE, STATEMENT, AFTER_TABLE, ANY }

    private val statementWords = listOf("SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "ALTER", "DROP", "MERGE",
        "COMMIT", "ROLLBACK", "SAVEPOINT", "TRUNCATE", "GRANT", "REVOKE", "DECLARE", "BEGIN", "WITH", "DESC", "EXEC")
    private val plsqlStatementWords = listOf("IF", "ELSIF", "ELSE", "END", "FOR", "WHILE", "LOOP", "EXIT", "CONTINUE",
        "RETURN", "RAISE", "OPEN", "FETCH", "CLOSE", "NULL", "CASE", "EXCEPTION", "WHEN", "DBMS_OUTPUT")
    private val afterTableWords = listOf("WHERE", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "CROSS", "NATURAL", "ON",
        "USING", "GROUP", "ORDER", "HAVING", "UNION", "MINUS", "INTERSECT", "SET", "VALUES", "FETCH", "FOR")
    private val createWords = listOf("TABLE", "VIEW", "SEQUENCE", "INDEX", "UNIQUE", "OR", "PROCEDURE", "FUNCTION", "TRIGGER", "USER", "ROLE", "SYNONYM")
    private val cursorAttributes = listOf("TYPE", "ROWTYPE", "FOUND", "NOTFOUND", "ROWCOUNT", "ISOPEN")

    fun suggest(text: String, cursor: Int, max: Int = 30): Pair<IntRange, List<Suggestion>> {
        val c = cursor.coerceIn(0, text.length)
        var start = c
        while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '_' || text[start - 1] == '$' || text[start - 1] == '#')) start--
        val prefix = text.substring(start, c)
        val range = start until c
        val unit = ScriptSplitter.unitAt(text, c)
        val unitText = unit?.text ?: text
        val unitStart = unit?.startOffset ?: 0
        val all = Lexer.significant(unitText)
        // tokens before the word being typed (offsets are relative to the unit)
        val before = all.filter { it.end <= start - unitStart }
        val out = Ranked(prefix, max)

        // ---- x.  → columns, fields, sequence values, package procedures
        if (start > 0 && text[start - 1] == '.') {
            var qs = start - 1
            while (qs > 0 && (text[qs - 1].isLetterOrDigit() || text[qs - 1] == '_' || text[qs - 1] == ':')) qs--
            val qualifier = text.substring(qs, start - 1)
            dotted(qualifier, all, out)
            return range to out.list()
        }
        // ---- x%  → TYPE, ROWTYPE, cursor attributes
        if (start > 0 && text[start - 1] == '%') {
            cursorAttributes.forEach { out.add(it, "attribute") }
            return range to out.list()
        }
        if (prefix.isEmpty()) return range to emptyList()

        val tables = statementTables(all)
        val ctx = context(before)
        when (ctx) {
            Ctx.TABLE -> {
                tableNames().forEach { (n, kind) -> out.add(n.lowercase(), kind) }
                out.add("DUAL", "table")
                // the data dictionary, for prefixes like USER_ or ALL_
                if (prefix.length >= 2) Dictionary.views.keys.forEach { out.add(it, "view") }
                // a subquery can start here too
                out.add("SELECT", "keyword")
            }
            Ctx.AFTER_TABLE -> afterTableWords.forEach { out.add(it, "keyword") }
            Ctx.INSERT_COLUMNS -> {
                val open = before.indexOfLast { it.isOp("(") }
                val t = before.getOrNull(open - 1)?.text
                // the columns not listed yet
                val listed = before.subList(open + 1, before.size).filter { it.type == TokType.WORD }.map { it.upper }.toSet()
                t?.let { session?.columnsOf(it)?.filter { c -> c.uppercase() !in listed }?.forEach { c -> out.add(c.lowercase(), "column", it.uppercase()) } }
            }
            Ctx.TYPE -> {
                Keywords.types.forEach { out.add(it, "type") }
                listOf("CONSTANT", "CURSOR", "EXCEPTION", "PRIMARY", "CONSTRAINT", "NOT", "DEFAULT", "REFERENCES").forEach { out.add(it, "keyword") }
            }
            Ctx.STATEMENT -> {
                statementWords.forEach { out.add(it, "keyword") }
                if (inPlsql(before)) {
                    plsqlStatementWords.forEach { out.add(it, "keyword") }
                    variablesIn(all).forEach { out.add(it.lowercase(), "variable") }
                    procedures().forEach { out.add(it.lowercase(), "procedure") }
                }
                if (before.lastOrNull()?.isWord("CREATE") == true || before.lastOrNull()?.isWord("REPLACE") == true) createWords.forEach { out.add(it, "keyword") }
            }
            Ctx.COLUMN -> {
                columns(tables, out)
                variablesIn(all).forEach { out.add(it.lowercase(), "variable") }
                // aliases and table names, for alias.column
                aliases(all).forEach { (a, t) -> out.add(a.lowercase(), "alias", t) }
                Keywords.functions.filter { it != "DBMS_OUTPUT" && it != "PUT_LINE" }.forEach { out.add(it, "function", insert = "$it(") }
                listOf("DISTINCT", "CASE", "WHEN", "THEN", "ELSE", "END", "AND", "OR", "NOT", "NULL", "IS", "IN", "LIKE", "BETWEEN",
                    "EXISTS", "AS", "FROM", "WHERE", "GROUP", "ORDER", "BY", "HAVING", "ASC", "DESC", "SYSDATE", "ROWNUM", "USER",
                    "UNION", "MINUS", "INTERSECT", "ALL", "ANY", "SELECT", "INTO", "NULLS", "FETCH").forEach { out.add(it, "keyword") }
                sequences().forEach { out.add(it.lowercase(), "sequence") }
            }
            Ctx.ANY -> {
                variablesIn(all).forEach { out.add(it.lowercase(), "variable") }
                columns(tables, out)
                tableNames().forEach { (n, kind) -> out.add(n.lowercase(), kind) }
                Keywords.functions.forEach { out.add(it, "function") }
                (Keywords.sql + Keywords.plsql).forEach { out.add(it, "keyword") }
                Keywords.types.forEach { out.add(it, "type") }
            }
        }
        // anything still missing, after the context's own suggestions (not where only a name fits)
        if (out.size < 3 && ctx != Ctx.TABLE && ctx != Ctx.INSERT_COLUMNS) (Keywords.sql + Keywords.plsql).forEach { out.add(it, "keyword") }
        return range to out.list()
    }

    // ------------------------------------------------------------------ context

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

    private fun context(before: List<Tok>): Ctx {
        val prev = before.lastOrNull() ?: return Ctx.STATEMENT
        val prev2 = before.getOrNull(before.size - 2)
        if (prev.isOp(";", "/") || prev.isWord("BEGIN", "THEN", "ELSE", "LOOP", "DECLARE", "EXCEPTION", "CREATE", "REPLACE")) {
            // in a DECLARE section a new line starts a variable: no suggestions for its name
            return Ctx.STATEMENT
        }
        if (prev.isWord("FROM", "JOIN", "INTO", "UPDATE", "TABLE", "REFERENCES", "DESC", "DESCRIBE", "TRUNCATE", "USING")) {
            // DELETE FROM t, INSERT INTO t, MERGE INTO t … USING t
            return Ctx.TABLE
        }
        if (prev.isWord("ON") && before.firstOrNull()?.isWord("CREATE") == true && before.none { it.isWord("SELECT") }) return Ctx.TABLE
        val d = depths(before)
        val last = before.lastIndex
        // the clause keyword that governs the cursor, at the cursor's depth
        val myDepth = if (prev.isOp("(")) d[last] + 1 else d[last]
        var clause: Tok? = null
        var clauseAt = -1
        for (i in last downTo 0) {
            if (d[i] < myDepth) {
                // INSERT INTO t ( … ): its column list
                if (before[i].isOp("(") && before.getOrNull(i - 2)?.isWord("INTO") == true) return Ctx.INSERT_COLUMNS
                // CREATE TABLE t ( col <type> … )
                if (before[i].isOp("(") && before.getOrNull(i - 2)?.isWord("TABLE") == true && before.firstOrNull()?.isWord("CREATE") == true) {
                    return if (prev.type == TokType.WORD && (prev2?.isOp("(", ",") == true)) Ctx.TYPE else Ctx.ANY
                }
                break
            }
            if (d[i] == myDepth && before[i].type == TokType.WORD && before[i].upper in clauseWords) { clause = before[i]; clauseAt = i; break }
        }
        // a variable being declared: v_name <type>
        if (inDeclare(before) && prev.type == TokType.WORD && (prev2 == null || prev2.isOp(";") || prev2.isWord("DECLARE", "IS", "AS"))) return Ctx.TYPE
        // FROM client c, … : after a table (and its alias) come the clause words; after a comma, another table
        if (clause?.isWord("FROM") == true) {
            if (prev.isOp(",")) return Ctx.TABLE
            if (prev.type == TokType.WORD) return Ctx.AFTER_TABLE
        }
        if (clause?.isWord("UPDATE", "INTO") == true && prev.type == TokType.WORD && clauseAt == last - 1) return Ctx.AFTER_TABLE
        if (clause != null && clause.upper in columnClauses) return Ctx.COLUMN
        if (prev.isOp("=", "<", ">", "<=", ">=", "<>", "!=", "+", "-", "*", "||", ",", "(") ) return Ctx.COLUMN
        if (inPlsql(before) && prev.isOp(":=")) return Ctx.COLUMN
        return Ctx.ANY
    }

    private val clauseWords = setOf("SELECT", "FROM", "WHERE", "ON", "GROUP", "ORDER", "HAVING", "SET", "VALUES", "UPDATE",
        "INTO", "AND", "OR", "WHEN", "THEN", "ELSE", "BY", "CASE", "RETURN", "IF", "ELSIF", "WHILE", "BEGIN", "DECLARE", "LOOP")
    private val columnClauses = setOf("SELECT", "WHERE", "ON", "HAVING", "SET", "AND", "OR", "WHEN", "THEN", "ELSE", "BY",
        "CASE", "VALUES", "RETURN", "IF", "ELSIF", "WHILE")

    private fun inPlsql(before: List<Tok>) = before.any { it.isWord("BEGIN", "DECLARE") } ||
        (before.firstOrNull()?.isWord("CREATE") == true && before.any { it.isWord("PROCEDURE", "FUNCTION", "TRIGGER") })

    private fun inDeclare(before: List<Tok>): Boolean {
        val decl = before.indexOfLast { it.isWord("DECLARE") || (it.isWord("IS", "AS") && before.any { t -> t.isWord("PROCEDURE", "FUNCTION") }) }
        return decl >= 0 && before.subList(decl, before.size).none { it.isWord("BEGIN") }
    }

    // ------------------------------------------------------------------ what the database knows

    private fun tableNames(): List<Pair<String, String>> {
        val s = session ?: return emptyList()
        val t = try { s.userTables().map { it to "table" } } catch (_: Exception) { emptyList() }
        val v = try { s.views().map { it to "view" } } catch (_: Exception) { emptyList() }
        return t + v
    }

    private fun sequences(): List<String> = try { session?.sequences() ?: emptyList() } catch (_: Exception) { emptyList() }

    private fun procedures(): List<String> = try {
        session?.objects()?.filter { it.type == "PROCEDURE" || it.type == "FUNCTION" }?.map { it.name } ?: emptyList()
    } catch (_: Exception) { emptyList() }

    /** Tables and views named anywhere in the statement (FROM may come after the SELECT list). */
    private fun statementTables(toks: List<Tok>): List<String> {
        val known = tableNames().map { it.first.uppercase() }.toSet()
        return toks.filter { it.type == TokType.WORD && it.upper in known }.map { it.text }.distinctBy { it.uppercase() }
    }

    /** alias → table, from "FROM client c, commande o" and "JOIN article a". */
    private fun aliases(toks: List<Tok>): List<Pair<String, String>> {
        val known = tableNames().map { it.first.uppercase() }.toSet()
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until toks.size - 1) {
            val t = toks[i]; val n = toks[i + 1]
            if (t.type == TokType.WORD && t.upper in known && n.type == TokType.WORD && n.upper !in Keywords.all) out += n.text to t.text.uppercase()
        }
        return out
    }

    private fun columns(tables: List<String>, out: Ranked) {
        val s = session ?: return
        // nothing named yet (SELECT before FROM): every table's columns, labelled with their table
        val from = tables.ifEmpty { tableNames().map { it.first } }
        for (t in from) s.columnsOf(t)?.forEach { out.add(it.lowercase(), "column", t.uppercase()) }
    }

    private fun dotted(qualifier: String, toks: List<Tok>, out: Ranked) {
        val q = qualifier.uppercase()
        val s = session
        when {
            q == "DBMS_OUTPUT" -> listOf("PUT_LINE", "PUT", "NEW_LINE").forEach { out.add(it, "procedure", insert = "$it(") }
            q == ":NEW" || q == ":OLD" || q == "NEW" || q == "OLD" -> {
                // the trigger's table: CREATE TRIGGER … ON table
                val on = toks.indexOfFirst { it.isWord("ON") }
                toks.getOrNull(on + 1)?.text?.let { t -> s?.columnsOf(t)?.forEach { out.add(it.lowercase(), "column", t.uppercase()) } }
            }
            sequences().any { it.equals(q, true) } -> { out.add("NEXTVAL", "sequence"); out.add("CURRVAL", "sequence") }
            else -> {
                val table = aliases(toks).firstOrNull { it.first.equals(q, true) }?.second
                    ?: tableNames().firstOrNull { it.first.equals(q, true) }?.first
                if (table != null) { s?.columnsOf(table)?.forEach { out.add(it.lowercase(), "column", table.uppercase()) }; return }
                // a record: FOR r IN cursor / (SELECT …), or v table%ROWTYPE / cursor%ROWTYPE
                recordFields(q, toks).forEach { (f, from) -> out.add(f.lowercase(), "field", from) }
            }
        }
    }

    private fun recordFields(name: String, toks: List<Tok>): List<Pair<String, String>> {
        val s = session ?: return emptyList()
        for (i in toks.indices) {
            if (!toks[i].isWord(name)) continue
            // v emp%ROWTYPE  /  v c%ROWTYPE
            if (toks.getOrNull(i + 2)?.isOp("%") == true && toks.getOrNull(i + 3)?.isWord("ROWTYPE") == true) {
                val src = toks[i + 1].text
                return s.columnsOf(src)?.map { it to src.uppercase() } ?: cursorColumns(src, toks)
            }
            // FOR r IN c LOOP  /  FOR r IN (SELECT …) LOOP
            if (toks.getOrNull(i - 1)?.isWord("FOR") == true && toks.getOrNull(i + 1)?.isWord("IN") == true) {
                val after = toks.getOrNull(i + 2) ?: return emptyList()
                return if (after.isOp("(") && toks.getOrNull(i + 3)?.isWord("SELECT") == true) selectColumns(toks.subList(i + 4, toks.size))
                else cursorColumns(after.text, toks)
            }
        }
        return emptyList()
    }

    private fun cursorColumns(cursor: String, toks: List<Tok>): List<Pair<String, String>> {
        val at = toks.indices.firstOrNull { toks[it].isWord("CURSOR") && toks.getOrNull(it + 1)?.isWord(cursor.uppercase()) == true } ?: return emptyList()
        val sel = (at until toks.size).firstOrNull { toks[it].isWord("SELECT") } ?: return emptyList()
        return selectColumns(toks.subList(sel + 1, toks.size))
    }

    /** The column names a SELECT list produces (alias, or the column itself; * expands to the table's columns). */
    private fun selectColumns(afterSelect: List<Tok>): List<Pair<String, String>> {
        val d = depths(afterSelect)
        val from = afterSelect.indices.firstOrNull { d[it] == 0 && afterSelect[it].isWord("FROM") } ?: return emptyList()
        val table = afterSelect.getOrNull(from + 1)?.text ?: ""
        val items = ArrayList<List<Tok>>()
        var s = 0
        for (i in 0 until from) if (d[i] == 0 && afterSelect[i].isOp(",")) { items += afterSelect.subList(s, i); s = i + 1 }
        items += afterSelect.subList(s, from)
        return items.flatMap { item ->
            if (item.size == 1 && item[0].isOp("*")) session?.columnsOf(table)?.map { it to table.uppercase() } ?: emptyList()
            else listOfNotNull(item.lastOrNull { it.type == TokType.WORD || it.type == TokType.QIDENT }?.let { it.text to "" })
        }
    }

    private fun variablesIn(toks: List<Tok>): List<String> {
        val out = ArrayList<String>()
        var inDeclare = false
        for (i in toks.indices) {
            val t = toks[i]
            if (t.isWord("DECLARE") || t.isWord("IS", "AS") && toks.getOrNull(i - 1)?.isOp(")") == true) inDeclare = true
            if (t.isWord("BEGIN")) inDeclare = false
            val prev = toks.getOrNull(i - 1)
            if (inDeclare && t.type == TokType.WORD && (prev == null || prev.isOp(";") || prev.isWord("DECLARE", "IS", "AS")) &&
                t.upper !in Keywords.all) out += t.text
            // loop records and indexes: FOR x IN
            if (t.isWord("FOR") && toks.getOrNull(i + 2)?.isWord("IN") == true) toks.getOrNull(i + 1)?.let { out += it.text }
            // parameters: ( p_x IN …
            if ((prev?.isOp("(") == true || prev?.isOp(",") == true) && toks.getOrNull(i + 1)?.isWord("IN", "OUT", "NUMBER", "VARCHAR2", "DATE") == true &&
                t.type == TokType.WORD) out += t.text
        }
        return out.distinct()
    }

    /** Matches in the order they were added (context order), names starting with the prefix first. */
    private class Ranked(val prefix: String, val max: Int) {
        private val starts = LinkedHashMap<String, Suggestion>()
        private val contains = LinkedHashMap<String, Suggestion>()
        val size get() = starts.size + contains.size
        // keywords follow the case being typed; names keep theirs
        private val upper = prefix.isNotEmpty() && prefix == prefix.uppercase() && prefix.any { it.isLetter() }

        fun add(label: String, kind: String, detail: String = "", insert: String = label) {
            val key = label.uppercase()
            // the word is already typed in full: nothing to complete (and Enter stays a new line)
            if (key == prefix.uppercase()) return
            val ins = when {
                kind == "keyword" || kind == "function" || kind == "type" || kind == "attribute" || kind == "procedure" && insert.endsWith("(") ->
                    if (prefix.isNotEmpty() && prefix == prefix.lowercase() && prefix.any { it.isLetter() }) insert.lowercase() else insert
                upper -> insert.uppercase()
                else -> insert
            }
            when {
                key.startsWith(prefix.uppercase()) -> starts.getOrPut(key) { Suggestion(label, ins, kind, detail) }
                // typing part of a long name: nom_client for "cli"
                prefix.length >= 3 && kind in setOf("column", "table", "view", "field", "variable") && prefix.uppercase() in key ->
                    contains.getOrPut(key) { Suggestion(label, ins, kind, detail) }
            }
        }

        fun list() = (starts.values + contains.values.filter { it.label.uppercase() !in starts }).take(max)
    }
}
