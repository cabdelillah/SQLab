package dz.kay.sqlab.engine

/**
 * An error reported the way Oracle would report it.
 * [code] is the ORA number (942 for ORA-00942). PL/SQL compile errors use [prefix] "PLS".
 * [line] is a 1-based line within the unit being run, when known.
 * [hint] is a plain-language explanation for learners.
 */
open class OraException(
    val code: Int,
    val text: String,
    val hint: String = "",
    var line: Int? = null,
    val prefix: String = "ORA",
) : Exception(text) {
    val codeLabel: String get() = prefix + "-" + code.toString().padStart(5, '0')
    val oraMessage: String get() = "$codeLabel: $text"

    /** Value of SQLCODE in PL/SQL. NO_DATA_FOUND is +100, user errors keep their own number. */
    open val sqlcode: Int get() = if (code == 1403) 100 else -code
}

object OracleErrors {
    fun noDataFound() = OraException(1403, "no data found",
        "SELECT … INTO found no row. Check the WHERE condition, or handle NO_DATA_FOUND.")
    fun tooManyRows() = OraException(1422, "exact fetch returns more than requested number of rows",
        "SELECT … INTO must return exactly one row. Make the WHERE condition more precise, or use a cursor.")
    fun zeroDivide() = OraException(1476, "divisor is equal to zero")
    fun valueError(detail: String) = OraException(6502, "PL/SQL: numeric or value error: $detail")
    fun invalidNumber() = OraException(1722, "invalid number",
        "A text value could not be converted to a number.")
    fun notDeclared(name: String) = OraException(201, "identifier '${name.uppercase()}' must be declared",
        "Declare it in the DECLARE section, or check the spelling.", prefix = "PLS")

    /** Translates an SQLite error message into the Oracle error a student would see. */
    fun fromSqlite(message: String, statementKind: String = ""): OraException {
        val m = message.removePrefix("Error: ").trim()
        fun after(prefix: String) = m.substringAfter(prefix).trim()
        return when {
            // raised by SQLab's own triggers (a view's WITH CHECK OPTION)
            m.contains("ORA-01402") ->
                OraException(1402, "view WITH CHECK OPTION where-clause violation",
                    "The view was created WITH CHECK OPTION, and this row wouldn't be visible through it. Use values that match the view's WHERE.")
            m.startsWith("expected") && m.contains("columns for") ->
                OraException(1730, "invalid number of column names specified",
                    "The view's column list must name as many columns as its SELECT returns.")
            m.startsWith("no such table") || m.startsWith("no such view") ->
                OraException(942, "table or view does not exist",
                    "The table \"${after(":").uppercase()}\" doesn't exist. Check the name, or create it first.")
            m.startsWith("no such column") -> {
                val c = after(":").uppercase()
                OraException(904, "\"$c\": invalid identifier",
                    "There is no column called $c in the tables of this query. Check the spelling" +
                        (if (c.contains('.')) " and the table prefix." else ", or prefix it with its table if several tables are used."))
            }
            m.startsWith("ambiguous column name") ->
                OraException(918, "column ambiguously defined",
                    "The column ${after(":").uppercase()} exists in more than one table here. Prefix it with the table name or alias.")
            m.startsWith("UNIQUE constraint failed") -> {
                val c = after(":").uppercase()
                OraException(1, "unique constraint ($c) violated",
                    "A row with this key value already exists. Primary keys and UNIQUE columns can't repeat.")
            }
            m.startsWith("FOREIGN KEY constraint failed") ->
                if (statementKind == "DELETE" || statementKind == "DROP")
                    OraException(2292, "integrity constraint violated - child record found",
                        "Other rows still point to this row through a foreign key. Delete those first.")
                else
                    OraException(2291, "integrity constraint violated - parent key not found",
                        "The foreign key value doesn't exist in the referenced table. Insert the parent row first.")
            m.startsWith("NOT NULL constraint failed") -> {
                val parts = after(":").split('.')
                val col = parts.joinToString(".") { "\"${it.uppercase()}\"" }
                OraException(1400, "cannot insert NULL into ($col)",
                    "This column is NOT NULL, so it needs a value.")
            }
            m.startsWith("CHECK constraint failed") -> {
                val name = after(":")
                when {
                    name.startsWith("sqlab_len_") -> {
                        val rest = name.removePrefix("sqlab_len_")
                        val max = rest.substringAfterLast('_')
                        val col = rest.substringBeforeLast('_').uppercase()
                        OraException(12899, "value too large for column \"$col\" (maximum: $max)",
                            "The text is longer than the size declared for this column.")
                    }
                    name.startsWith("sqlab_num_") ->
                        OraException(1438, "value larger than specified precision allowed for this column",
                            "The number has more digits than NUMBER(p,s) allows for this column.")
                    else -> OraException(2290, "check constraint (${name.uppercase()}) violated",
                        "The value doesn't satisfy the CHECK condition of this table.")
                }
            }
            m.contains("already exists") ->
                OraException(955, "name is already used by an existing object",
                    "Drop the existing object first, or choose another name.")
            m.startsWith("no such function") ->
                OraException(904, "\"${after(":").uppercase()}\": invalid identifier",
                    "This function doesn't exist in Oracle SQL, or isn't supported by SQLab.")
            m.startsWith("wrong number of arguments") ->
                OraException(909, "invalid number of arguments")
            m.contains("values were supplied") || m.matches(Regex("\\d+ values for \\d+ columns")) -> {
                val supplied = Regex("has (\\d+) columns but (\\d+) values").find(m)
                val forCols = Regex("(\\d+) values for (\\d+) columns").find(m)
                val tooMany = when {
                    supplied != null -> supplied.groupValues[2].toInt() > supplied.groupValues[1].toInt()
                    forCols != null -> forCols.groupValues[1].toInt() > forCols.groupValues[2].toInt()
                    else -> false
                }
                if (tooMany) OraException(913, "too many values", "You supplied more values than there are columns.")
                else OraException(947, "not enough values", "You supplied fewer values than there are columns.")
            }
            m.contains("do not have the same number of result columns") ->
                OraException(1789, "query block has incorrect number of result columns",
                    "Both sides of UNION / INTERSECT / MINUS must select the same number of columns.")
            m.contains("misuse of aggregate") ->
                OraException(934, "group function is not allowed here",
                    "SUM, COUNT, AVG… can't be used in WHERE. Filter groups with HAVING after GROUP BY.")
            m.contains("ORDER BY term out of range") ->
                OraException(1785, "ORDER BY item must be the number of a SELECT-list expression")
            m.startsWith("incomplete input") ->
                OraException(921, "unexpected end of SQL command",
                    "The statement stops too early. Look for a missing parenthesis, value or keyword.")
            m.startsWith("unrecognized token") ->
                OraException(911, "invalid character",
                    "There's a character Oracle doesn't accept here (check quotes: use straight ' not curly ’).")
            m.contains("syntax error") -> {
                val near = Regex("near \"(.*)\"").find(m)?.groupValues?.get(1)
                OraException(933, "SQL command not properly ended" + (if (near != null) " (near \"$near\")" else ""),
                    "Oracle couldn't read the statement" + (if (near != null) " near \"$near\"" else "") +
                        ". Check for a missing comma, a misspelled keyword or a missing quote.")
            }
            m.startsWith("no such index") -> OraException(1418, "specified index does not exist")
            m.contains("cannot add a NOT NULL column") ->
                OraException(1758, "table must be empty to add mandatory (NOT NULL) column")
            m.contains("datatype mismatch") -> OraException(932, "inconsistent datatypes")
            m.contains("too many terms in compound SELECT") -> OraException(1789, "query block has incorrect number of result columns")
            else -> OraException(0, m, "")
        }
    }
}
