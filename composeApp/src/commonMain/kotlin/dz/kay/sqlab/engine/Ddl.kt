package dz.kay.sqlab.engine

/** A column definition inside CREATE TABLE. Lines are relative to the unit. */
data class ColumnDef(
    val name: String,
    val typeTokens: List<Tok>,
    val restTokens: List<Tok>,
    val allTokens: List<Tok>,
) {
    val typeName: String get() = typeTokens.firstOrNull()?.upper ?: ""
    /** Numbers inside the type's parentheses, e.g. VARCHAR2(20) -> [20], NUMBER(10,2) -> [10, 2]. */
    val typeArgs: List<Int> get() = typeTokens.filter { it.type == TokType.NUMBER }.mapNotNull { it.text.toDoubleOrNull()?.toInt() }
    val fullType: String get() = typeTokens.joinToString(" ") { it.text }.replace(" (", "(").replace("( ", "(").replace(" )", ")").replace(" ,", ",")
}

data class CreateTableInfo(
    val name: String,
    val openIdx: Int,
    val closeIdx: Int,
    val elements: List<List<Tok>>,
    val asSelect: Boolean,
) {
    val columns: List<ColumnDef> get() = elements.mapNotNull { Ddl.columnOf(it) }
}

object Ddl {
    val constraintStarters = setOf("CONSTRAINT", "PRIMARY", "FOREIGN", "UNIQUE", "CHECK")
    private val colConstraintWords = setOf(
        "CONSTRAINT", "PRIMARY", "NOT", "NULL", "UNIQUE", "CHECK", "REFERENCES", "DEFAULT",
        "GENERATED", "COLLATE", "ENABLE", "DISABLE", "AUTOINCREMENT", "IDENTITY",
    )

    /** Oracle data types SQLab accepts in strict mode. */
    val oracleTypes = setOf(
        "VARCHAR2", "VARCHAR", "NVARCHAR2", "CHAR", "NCHAR", "NUMBER", "INTEGER", "INT", "SMALLINT",
        "DECIMAL", "DEC", "NUMERIC", "FLOAT", "REAL", "DOUBLE", "BINARY_FLOAT", "BINARY_DOUBLE",
        "DATE", "TIMESTAMP", "CLOB", "NCLOB", "BLOB", "RAW", "LONG", "BOOLEAN", "INTERVAL", "XMLTYPE", "ROWID",
    )

    fun isCreateTable(sig: List<Tok>): Boolean {
        if (sig.isEmpty() || !sig[0].isWord("CREATE")) return false
        var i = 1
        while (i < sig.size && sig[i].isWord("GLOBAL", "PRIVATE", "TEMPORARY")) i++
        return i < sig.size && sig[i].isWord("TABLE")
    }

    fun parseCreateTable(sig: List<Tok>): CreateTableInfo? {
        if (!isCreateTable(sig)) return null
        var i = 1
        while (!sig[i].isWord("TABLE")) i++
        i++
        if (i + 2 < sig.size && sig[i].isWord("IF") && sig[i + 1].isWord("NOT")) i += 3
        if (i >= sig.size) return null
        var name = sig[i].text
        i++
        if (i + 1 < sig.size && sig[i].isOp(".")) { name = sig[i + 1].text; i += 2 }
        name = name.trim('"')
        if (i >= sig.size) return CreateTableInfo(name, -1, -1, emptyList(), false)
        if (sig[i].isWord("AS")) return CreateTableInfo(name, -1, -1, emptyList(), true)
        if (!sig[i].isOp("(")) return CreateTableInfo(name, -1, -1, emptyList(), false)
        val open = i
        var depth = 0
        val elements = ArrayList<List<Tok>>()
        var cur = ArrayList<Tok>()
        var k = open + 1
        while (k < sig.size) {
            val t = sig[k]
            if (t.isOp("(")) depth++
            if (t.isOp(")")) {
                if (depth == 0) { if (cur.isNotEmpty()) elements += cur; break }
                depth--
            }
            if (t.isOp(",") && depth == 0) { elements += cur; cur = ArrayList() } else cur += t
            k++
        }
        val asSelect = (k + 1 < sig.size && sig[k + 1].isWord("AS"))
        return CreateTableInfo(name, open, k, elements, asSelect)
    }

    fun columnOf(el: List<Tok>): ColumnDef? {
        if (el.isEmpty() || (el[0].type == TokType.WORD && el[0].upper in constraintStarters)) return null
        val name = el[0].text.trim('"')
        var k = 1
        val type = ArrayList<Tok>()
        var depth = 0
        while (k < el.size) {
            val t = el[k]
            if (depth == 0 && t.type == TokType.WORD && t.upper in colConstraintWords && type.isNotEmpty()) break
            if (t.isOp("(")) depth++
            if (t.isOp(")")) depth--
            type += t
            k++
        }
        return ColumnDef(name, type, el.subList(k, el.size), el)
    }

    /** Validates column types against Oracle's; returns the first problem. */
    fun checkType(col: ColumnDef, userTypes: Set<String> = emptySet()): OraException? {
        val tn = col.typeName
        if (tn.isEmpty()) return OraException(902, "invalid datatype", "Column ${col.name.uppercase()} has no data type.")
        if (tn in userTypes) return null
        if (tn !in oracleTypes) {
            val suggestion = when (tn) {
                "TEXT", "STRING" -> "Use VARCHAR2(n) for text (or CLOB for very long text)."
                "DATETIME" -> "Use DATE (it holds a time too) or TIMESTAMP."
                "BOOL" -> "Use NUMBER(1) or CHAR(1)."
                "BIGINT", "TINYINT", "MEDIUMINT" -> "Use NUMBER or INTEGER."
                // PostgreSQL's auto-numbered types
                "SERIAL", "BIGSERIAL", "SMALLSERIAL" ->
                    "SERIAL is PostgreSQL. In Oracle: ${col.name.lowercase()} NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY (or a SEQUENCE)."
                else -> "Oracle has no type $tn. Common types: VARCHAR2(n), NUMBER(p,s), DATE."
            }
            return OraException(902, "invalid datatype", suggestion)
        }
        if (tn == "DOUBLE" && col.typeTokens.getOrNull(1)?.isWord("PRECISION") != true)
            return OraException(902, "invalid datatype", "Oracle writes DOUBLE PRECISION, or use NUMBER(p,s) for exact values like prices.")
        if ((tn == "VARCHAR2" || tn == "NVARCHAR2") && col.typeArgs.isEmpty())
            return OraException(906, "missing left parenthesis", "VARCHAR2 needs a size, like VARCHAR2(50).")
        return null
    }

    /** Splits top-level elements of a parenthesized list starting at [open]. */
    fun splitElements(sig: List<Tok>, open: Int): Pair<List<List<Tok>>, Int> {
        var depth = 0
        val elements = ArrayList<List<Tok>>()
        var cur = ArrayList<Tok>()
        var k = open + 1
        while (k < sig.size) {
            val t = sig[k]
            if (t.isOp("(")) depth++
            if (t.isOp(")")) {
                if (depth == 0) { if (cur.isNotEmpty()) elements += cur; return elements to k }
                depth--
            }
            if (t.isOp(",") && depth == 0) { elements += cur; cur = ArrayList() } else cur += t
            k++
        }
        return elements to k
    }

    fun join(toks: List<Tok>): String {
        val e = SqlTranslator.Emitter()
        toks.forEach { e.add(it.text) }
        return e.toString()
    }
}
