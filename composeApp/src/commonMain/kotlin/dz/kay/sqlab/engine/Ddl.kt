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
        if (tn == "REF") {
            val target = col.typeTokens.getOrNull(1)?.upper
            return if (target != null && target in userTypes) null
            else OraException(902, "invalid datatype", Lang.m("REF must name an object type you created: REF matiere_ty.", "REF doit nommer un type objet que vous avez créé : REF matiere_ty."))
        }
        if (tn in userTypes && tn !in oracleTypes) return checkTypeShape(col.typeTokens, allowTail = true)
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
        return checkTypeShape(col.typeTokens, allowTail = true)
    }

    /** Oracle types that take no size: INTEGER(3) or DATE(10) are MySQL habits. */
    private val unsizedTypes = setOf("INTEGER", "INT", "SMALLINT", "DATE", "CLOB", "NCLOB", "BLOB", "BOOLEAN", "XMLTYPE", "ROWID",
        "REAL", "BINARY_FLOAT", "BINARY_DOUBLE", "LONG", "DOUBLE")

    /**
     * What may follow a type's name: nothing, or one size list like (20), (20 CHAR) or (7,2).
     * [allowTail] lets other words follow it (a column's options); a type used in CREATE TYPE ends there.
     */
    fun checkTypeShape(typeTokens: List<Tok>, allowTail: Boolean): OraException? {
        val tn = typeTokens.firstOrNull()?.upper ?: return null
        if (tn == "TIMESTAMP" || tn == "INTERVAL" || tn == "REF") return null
        var k = 1
        if ((tn == "DOUBLE" && typeTokens.getOrNull(1)?.isWord("PRECISION") == true) || (tn == "LONG" && typeTokens.getOrNull(1)?.isWord("RAW") == true)) k = 2
        val open = typeTokens.getOrNull(k) ?: return null
        fun at(t: Tok, e: OraException) = e.also { it.line = t.line }
        fun extra(t: Tok) = at(t, OraException(907, "missing right parenthesis",
            Lang.m("Oracle doesn't expect \"${t.text}\" after the type ${Ddl.join(typeTokens.subList(0, typeTokens.indexOf(t)))}. Remove it.",
                "Oracle n'attend pas « ${t.text} » après le type ${Ddl.join(typeTokens.subList(0, typeTokens.indexOf(t)))}. Supprimez-le.")))
        if (!open.isOp("(")) return if (allowTail) null else extra(open)
        if (tn !in oracleTypes) return at(open, OraException(907, "missing right parenthesis",
            Lang.m("A type you created is written by its name alone: ${tn.lowercase()}, with no parentheses.",
                "Un type que vous avez créé s'écrit par son nom seul : ${tn.lowercase()}, sans parenthèses.")))
        if (tn in unsizedTypes) return at(open, OraException(907, "missing right parenthesis",
            if (tn == "INTEGER" || tn == "INT" || tn == "SMALLINT")
                Lang.m("$tn takes no size in Oracle. Write $tn alone, or NUMBER(3) for 3 digits.", "$tn n'a pas de taille en Oracle. Écrivez $tn seul, ou NUMBER(3) pour 3 chiffres.")
            else Lang.m("$tn takes no size in Oracle. Write $tn alone.", "$tn n'a pas de taille en Oracle. Écrivez $tn seul.")))
        var close = k + 1
        var depth = 0
        while (close < typeTokens.size) {
            val t = typeTokens[close]
            if (t.isOp("(")) depth++
            if (t.isOp(")")) { if (depth == 0) break; depth-- }
            close++
        }
        if (close >= typeTokens.size) return at(open, OraException(907, "missing right parenthesis"))
        val inner = typeTokens.subList(k + 1, close)
        fun isSize(t: Tok?) = t != null && (t.type == TokType.NUMBER || t.isOp("*"))
        val ok = when {
            inner.size == 1 -> isSize(inner[0])
            inner.size == 2 -> isSize(inner[0]) && inner[1].isWord("BYTE", "CHAR")
            inner.size == 3 -> isSize(inner[0]) && inner[1].isOp(",") && inner[2].type == TokType.NUMBER
            inner.size == 4 -> isSize(inner[0]) && inner[1].isOp(",") && inner[2].isOp("-") && inner[3].type == TokType.NUMBER
            else -> false
        }
        if (!ok) return at(open, OraException(2017, "integer value required",
            when {
                inner.isEmpty() -> Lang.m("The parentheses after $tn are empty. Give a size, like $tn(20), or remove them.",
                    "Les parenthèses après $tn sont vides. Donnez une taille, comme $tn(20), ou supprimez-les.")
                inner.any { it.type == TokType.WORD && !it.isWord("BYTE", "CHAR") } && !allowTail ->
                    Lang.m("A collection holds one type, not a list of fields. Create an object type first (CREATE TYPE t AS OBJECT (…)), then write TABLE OF t.",
                        "Une collection contient un seul type, pas une liste de champs. Créez d'abord un type objet (CREATE TYPE t AS OBJECT (…)), puis écrivez TABLE OF t.")
                else -> Lang.m("Between the parentheses $tn takes a size: $tn(20), or NUMBER(7,2).", "Entre les parenthèses, $tn prend une taille : $tn(20), ou NUMBER(7,2).")
            }))
        val after = typeTokens.getOrNull(close + 1) ?: return null
        return if (after.isOp("(") || !allowTail) extra(after) else null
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
