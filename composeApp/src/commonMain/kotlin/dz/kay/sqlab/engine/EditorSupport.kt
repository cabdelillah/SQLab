package dz.kay.sqlab.engine

/** Keyword lists shared by highlighting, completion and formatting. */
object Keywords {
    val sql = setOf(
        "SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "NULL", "IS", "IN", "LIKE", "BETWEEN", "AS", "ON", "JOIN",
        "INNER", "LEFT", "RIGHT", "FULL", "OUTER", "CROSS", "NATURAL", "USING", "GROUP", "BY", "ORDER", "HAVING",
        "DISTINCT", "UNION", "ALL", "INTERSECT", "MINUS", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE",
        "CREATE", "TABLE", "VIEW", "INDEX", "SEQUENCE", "DROP", "ALTER", "ADD", "MODIFY", "RENAME", "TO", "COLUMN",
        "CONSTRAINT", "PRIMARY", "KEY", "FOREIGN", "REFERENCES", "UNIQUE", "CHECK", "DEFAULT", "CASCADE",
        "CONSTRAINTS", "CASE", "WHEN", "THEN", "ELSE", "END", "ASC", "DESC", "EXISTS", "ANY", "SOME", "COMMIT",
        "ROLLBACK", "SAVEPOINT", "GRANT", "REVOKE", "TRUNCATE", "WITH", "FETCH", "FIRST", "NEXT", "ROWS", "ROW",
        "ONLY", "OFFSET", "NULLS", "LAST", "ESCAPE", "REPLACE", "START", "INCREMENT", "NEXTVAL", "CURRVAL", "DUAL",
        "ROWNUM", "SYSDATE", "USER", "COMMENT", "OF", "TRIGGER", "PROCEDURE", "FUNCTION", "OR", "FOR", "EACH",
        "BEFORE", "AFTER", "INSTEAD", "ENABLE", "DISABLE", "GENERATED", "ALWAYS", "IDENTITY", "PURGE",
    )
    val plsql = setOf(
        "DECLARE", "BEGIN", "EXCEPTION", "IF", "ELSIF", "LOOP", "WHILE", "EXIT", "CONTINUE", "RETURN", "RAISE",
        "CURSOR", "OPEN", "CLOSE", "TYPE", "ROWTYPE", "CONSTANT", "IMMEDIATE", "EXECUTE", "PRAGMA", "EXCEPTION_INIT",
        "REVERSE", "OUT", "NOCOPY", "IS", "RETURN", "OTHERS", "NO_DATA_FOUND", "TOO_MANY_ROWS", "ZERO_DIVIDE",
        "VALUE_ERROR", "DUP_VAL_ON_INDEX", "INVALID_NUMBER", "INVALID_CURSOR", "CURSOR_ALREADY_OPEN", "CASE_NOT_FOUND",
        "INSERTING", "UPDATING", "DELETING", "NEW", "OLD", "TRUE", "FALSE", "SQLCODE", "SQLERRM", "FOUND",
        "NOTFOUND", "ROWCOUNT", "ISOPEN", "SERVEROUTPUT",
    )
    val types = setOf(
        "VARCHAR2", "VARCHAR", "CHAR", "NCHAR", "NVARCHAR2", "NUMBER", "INTEGER", "INT", "PLS_INTEGER",
        "BINARY_INTEGER", "FLOAT", "DATE", "TIMESTAMP", "BOOLEAN", "CLOB", "BLOB", "DECIMAL", "NUMERIC", "SMALLINT",
    )
    val functions = setOf(
        "COUNT", "SUM", "AVG", "MIN", "MAX", "UPPER", "LOWER", "INITCAP", "LENGTH", "SUBSTR", "INSTR", "TRIM", "LTRIM",
        "RTRIM", "REPLACE", "LPAD", "RPAD", "CONCAT", "NVL", "NVL2", "COALESCE", "NULLIF", "DECODE", "ROUND",
        "TRUNC", "MOD", "ABS", "POWER", "SQRT", "FLOOR", "CEIL", "GREATEST", "LEAST", "TO_CHAR", "TO_DATE",
        "TO_NUMBER", "ADD_MONTHS", "MONTHS_BETWEEN", "LAST_DAY", "EXTRACT", "CAST", "DBMS_OUTPUT", "PUT_LINE",
        "RAISE_APPLICATION_ERROR",
    )
    val all = sql + plsql + types
}

/** One completion suggestion. [insert] replaces the word being typed. */
data class Suggestion(val label: String, val insert: String, val kind: String)

/** Autocomplete like DataGrip/SQL Developer, adapted to a suggestion strip. */
class Completion(private val session: Session?) {

    fun suggest(text: String, cursor: Int, max: Int = 30): Pair<IntRange, List<Suggestion>> {
        val c = cursor.coerceIn(0, text.length)
        var start = c
        while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '_' || text[start - 1] == '$')) start--
        val prefix = text.substring(start, c)
        val range = start until c
        val unit = ScriptSplitter.unitAt(text, c)?.text ?: text
        val toks = Lexer.significant(unit)

        // after "x." suggest columns of x (table or alias) or fields of a record
        if (start > 0 && text[start - 1] == '.') {
            var qs = start - 1
            while (qs > 0 && (text[qs - 1].isLetterOrDigit() || text[qs - 1] == '_')) qs--
            val qualifier = text.substring(qs, start - 1)
            val table = resolveAlias(toks, qualifier) ?: qualifier
            val cols = session?.columnsOf(table) ?: emptyList()
            val out = cols.filter { it.startsWith(prefix, ignoreCase = true) }
                .map { Suggestion(it.lowercase(), it.lowercase(), "column") }
            if (qualifier.equals("DBMS_OUTPUT", true)) return range to listOf("PUT_LINE", "PUT", "NEW_LINE")
                .filter { it.startsWith(prefix, true) }.map { Suggestion(it, it, "procedure") }
            return range to out.take(max)
        }
        if (prefix.isEmpty()) return range to emptyList()
        val p = prefix.uppercase()
        val out = LinkedHashMap<String, Suggestion>()
        fun add(label: String, kind: String, insert: String = label) {
            if (label.uppercase().startsWith(p) && !label.equals(prefix, ignoreCase = false)) out.getOrPut(label.uppercase()) { Suggestion(label, insert, kind) }
        }
        // variables declared in the current unit
        variablesIn(toks).forEach { add(it.lowercase(), "variable") }
        // columns of tables mentioned in this statement, then tables
        val s = session
        if (s != null) {
            val tables = try { s.userTables() } catch (_: Exception) { emptyList() }
            val mentioned = toks.filter { t -> t.type == TokType.WORD && tables.any { it.equals(t.text, true) } }.map { it.text }.distinct()
            mentioned.forEach { t -> s.columnsOf(t)?.forEach { add(it.lowercase(), "column") } }
            tables.forEach { add(it.lowercase(), "table") }
            try { s.objects().forEach { add(it.name.lowercase(), it.type.lowercase()) } } catch (_: Exception) {}
            try { s.sequences().forEach { add(it.lowercase(), "sequence") } } catch (_: Exception) {}
        }
        Keywords.sql.forEach { add(it, "keyword") }
        Keywords.plsql.forEach { add(it, "keyword") }
        Keywords.types.forEach { add(it, "type") }
        Keywords.functions.forEach { add(it, "function") }
        return range to out.values.take(max)
    }

    private fun resolveAlias(toks: List<Tok>, alias: String): String? {
        for (i in 1 until toks.size) {
            if (toks[i].text.equals(alias, true) && toks[i - 1].type == TokType.WORD &&
                session?.columnsOf(toks[i - 1].text) != null) return toks[i - 1].text
        }
        return null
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
}

/** Ready-made code, like live templates. `|` marks where the cursor goes. */
object Snippets {
    data class Snippet(val name: String, val description: String, val code: String)

    val all = listOf(
        Snippet("CREATE TABLE", "Table with primary and foreign key", """CREATE TABLE nom_table (
    id NUMBER(5) PRIMARY KEY,
    libelle VARCHAR2(50) NOT NULL,
    montant NUMBER(10,2),
    date_creation DATE DEFAULT SYSDATE,
    autre_id NUMBER(5),
    CONSTRAINT fk_nom FOREIGN KEY (autre_id) REFERENCES autre_table(id)
);|"""),
        Snippet("INSERT", "One row", "INSERT INTO table_name (col1, col2) VALUES (|, );"),
        Snippet("SELECT with JOIN", "Two tables joined", """SELECT a.col, b.col
FROM table_a a
JOIN table_b b ON a.id = b.a_id
WHERE |;"""),
        Snippet("GROUP BY", "Totals per group", """SELECT col, COUNT(*), SUM(montant)
FROM table_name
GROUP BY col
HAVING COUNT(*) > |;"""),
        Snippet("Anonymous block", "DECLARE … BEGIN … END", """SET SERVEROUTPUT ON
DECLARE
    v_x NUMBER := 0;
BEGIN
    |
    DBMS_OUTPUT.PUT_LINE('v_x = ' || v_x);
EXCEPTION
    WHEN OTHERS THEN
        DBMS_OUTPUT.PUT_LINE(SQLERRM);
END;
/"""),
        Snippet("SELECT INTO", "One row into variables", """SELECT col INTO v_col
FROM table_name
WHERE id = |;"""),
        Snippet("IF", "IF / ELSIF / ELSE", """IF | THEN
    NULL;
ELSIF  THEN
    NULL;
ELSE
    NULL;
END IF;"""),
        Snippet("Cursor FOR loop", "Loop over a query", """FOR r IN (SELECT | FROM table_name) LOOP
    DBMS_OUTPUT.PUT_LINE(r.col);
END LOOP;"""),
        Snippet("Explicit cursor", "OPEN / FETCH / CLOSE", """DECLARE
    CURSOR c_x IS SELECT col FROM table_name;
    v_col table_name.col%TYPE;
BEGIN
    OPEN c_x;
    LOOP
        FETCH c_x INTO v_col;
        EXIT WHEN c_x%NOTFOUND;
        DBMS_OUTPUT.PUT_LINE(v_col);|
    END LOOP;
    CLOSE c_x;
END;
/"""),
        Snippet("Procedure", "CREATE OR REPLACE PROCEDURE", """CREATE OR REPLACE PROCEDURE nom_proc (p_id IN NUMBER) IS
    v_x VARCHAR2(50);
BEGIN
    |
END nom_proc;
/"""),
        Snippet("Function", "CREATE OR REPLACE FUNCTION", """CREATE OR REPLACE FUNCTION nom_fonction (p_id IN NUMBER) RETURN NUMBER IS
    v_resultat NUMBER := 0;
BEGIN
    |
    RETURN v_resultat;
END nom_fonction;
/"""),
        Snippet("Row trigger", "BEFORE INSERT … FOR EACH ROW", """CREATE OR REPLACE TRIGGER trg_nom
BEFORE INSERT OR UPDATE ON table_name
FOR EACH ROW
BEGIN
    IF :NEW.col < 0 THEN
        RAISE_APPLICATION_ERROR(-20001, 'Valeur invalide');
    END IF;|
END;
/"""),
        Snippet("Exception handler", "Named and OTHERS", """EXCEPTION
    WHEN NO_DATA_FOUND THEN
        DBMS_OUTPUT.PUT_LINE('Aucune ligne');
    WHEN TOO_MANY_ROWS THEN
        DBMS_OUTPUT.PUT_LINE('Plusieurs lignes');
    WHEN OTHERS THEN
        DBMS_OUTPUT.PUT_LINE(SQLERRM);|"""),
        Snippet("Sequence", "CREATE SEQUENCE + use", """CREATE SEQUENCE seq_nom START WITH 1 INCREMENT BY 1;
INSERT INTO table_name (id, col) VALUES (seq_nom.NEXTVAL, |);"""),
    )
}

/** A careful formatter: uppercases keywords and re-indents by block, keeping your line breaks. */
object SqlFormatter {
    private enum class K { DECL, BODY, EXC, IF, LOOP, CASE }
    private class Frame(var kind: K, val level: Int, var whenSeen: Boolean = false)
    private val continuationEnders = setOf("THEN", "LOOP", "BEGIN", "IS", "AS", "DECLARE", "EXCEPTION", "ELSE")

    fun format(text: String): String {
        val toks = Lexer.lex(text)
        val sb = StringBuilder()
        for ((i, t) in toks.withIndex()) {
            val afterDot = i > 0 && toks[i - 1].isOp(".")
            sb.append(if (t.type == TokType.WORD && t.upper in Keywords.all && !afterDot) t.upper else t.text)
        }
        val lines = sb.toString().lines()
        val out = ArrayList<String>()
        val stack = ArrayList<Frame>()
        var continuation = false
        for (raw in lines) {
            val line = raw.trim()
            val words = Lexer.significant(line)
            if (words.isEmpty()) { out += if (line.isEmpty()) "" else line; continue }
            if (line == "/") { stack.clear(); out += "/"; continuation = false; continue }
            val first = words.first()
            val last = words.last()
            val top = stack.lastOrNull()
            var indent = if (top == null) 0 else top.level + 1 + (if ((top.kind == K.EXC || top.kind == K.CASE) && top.whenSeen) 1 else 0)
            var pop = false
            when {
                first.isWord("END") -> { indent = top?.level ?: 0; pop = true }
                first.isWord("ELSIF", "ELSE") && top?.kind == K.IF -> indent = top.level
                first.isWord("ELSE") && top?.kind == K.CASE -> { indent = top.level + 1; top.whenSeen = true }
                first.isWord("EXCEPTION") && top?.kind == K.BODY -> { indent = top.level; top.kind = K.EXC; top.whenSeen = false }
                first.isWord("WHEN") && (top?.kind == K.EXC || top?.kind == K.CASE) -> { indent = top.level + 1; top.whenSeen = true }
                first.isWord("BEGIN") && top?.kind == K.DECL -> { indent = top.level; top.kind = K.BODY }
                first.isWord("BEGIN") -> stack += Frame(K.BODY, indent)
                continuation -> indent += 1
            }
            out += "    ".repeat(indent) + line
            if (pop && stack.isNotEmpty()) stack.removeAt(stack.size - 1)
            if (!pop) {
                when {
                    first.isWord("DECLARE") -> stack += Frame(K.DECL, indent)
                    last.isWord("IS", "AS") && words.any { it.isWord("PROCEDURE", "FUNCTION") } -> stack += Frame(K.DECL, indent)
                    first.isWord("IF") && last.isWord("THEN") -> stack += Frame(K.IF, indent)
                    last.isWord("LOOP") -> stack += Frame(K.LOOP, indent)
                    first.isWord("CASE") -> stack += Frame(K.CASE, indent)
                }
            }
            continuation = !(last.isOp(";") || (last.type == TokType.WORD && last.upper in continuationEnders) ||
                first.isWord("WHEN") || first.isWord("ELSIF"))
        }
        return out.joinToString("\n")
    }
}
