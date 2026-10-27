package dz.kay.sqlab.engine

/**
 * Oracle's data dictionary: USER_TABLES, USER_TAB_COLUMNS, USER_CONSTRAINTS, TAB, ALL_…, DICTIONARY…
 *
 * The open database is the schema of the one user, SQLAB (what USER returns). The ALL_ and DBA_
 * views show the same objects with OWNER = 'SQLAB': other databases are other files, not schemas.
 * Most views are SQL views over SQLite's catalog; constraints, type attributes and source lines
 * need parsing, so they are filled into temp tables just before a statement reads them.
 */
class Dictionary(private val s: Session) {

    companion object {
        const val OWNER = "SQLAB"

        /** Every view, with what it lists (DICTIONARY shows this). */
        val views = linkedMapOf(
            "USER_TABLES" to "Your tables", "ALL_TABLES" to "Tables you can see", "DBA_TABLES" to "All tables",
            "TABS" to "Synonym for USER_TABLES", "TAB" to "Your tables and views", "CAT" to "Your tables, views and sequences",
            "USER_CATALOG" to "Your tables, views and sequences",
            "USER_TAB_COLUMNS" to "Columns of your tables and views", "ALL_TAB_COLUMNS" to "Columns of the tables you can see",
            "DBA_TAB_COLUMNS" to "Columns of all tables", "COLS" to "Synonym for USER_TAB_COLUMNS",
            "USER_VIEWS" to "Your views", "ALL_VIEWS" to "Views you can see",
            "USER_CONSTRAINTS" to "Constraints on your tables", "ALL_CONSTRAINTS" to "Constraints you can see",
            "USER_CONS_COLUMNS" to "Columns in your constraints", "ALL_CONS_COLUMNS" to "Columns in the constraints you can see",
            "USER_INDEXES" to "Your indexes", "ALL_INDEXES" to "Indexes you can see", "USER_IND_COLUMNS" to "Columns in your indexes",
            "USER_SEQUENCES" to "Your sequences", "ALL_SEQUENCES" to "Sequences you can see", "SEQ" to "Synonym for USER_SEQUENCES",
            "USER_OBJECTS" to "Your objects", "ALL_OBJECTS" to "Objects you can see", "OBJ" to "Synonym for USER_OBJECTS",
            "USER_TRIGGERS" to "Your triggers", "ALL_TRIGGERS" to "Triggers you can see",
            "USER_PROCEDURES" to "Your procedures and functions", "USER_SOURCE" to "Source of your PL/SQL, one row per line",
            "ALL_SOURCE" to "Source of the PL/SQL you can see", "USER_ERRORS" to "Compilation errors of your PL/SQL",
            "USER_TYPES" to "Your object types and collections", "ALL_TYPES" to "Types you can see",
            "USER_TYPE_ATTRS" to "Attributes of your object types", "USER_COLL_TYPES" to "Your VARRAY and nested table types",
            "USER_USERS" to "The current user", "ALL_USERS" to "Users of the database",
            "DICTIONARY" to "The dictionary views", "DICT" to "Synonym for DICTIONARY",
        )

        /** Views filled from Kotlin, by the words in a statement that need them. */
        private val parsed = setOf(
            "USER_CONSTRAINTS", "ALL_CONSTRAINTS", "DBA_CONSTRAINTS", "USER_CONS_COLUMNS", "ALL_CONS_COLUMNS",
            "USER_TYPE_ATTRS", "ALL_TYPE_ATTRS", "USER_SOURCE", "ALL_SOURCE",
        )
    }

    private val hidden = "substr(%1\$s, 1, 6) <> 'sqlab_' AND %1\$s NOT IN ('dual', 'sqlite_sequence') AND substr(%1\$s, 1, 7) <> 'sqlite_'"
    private fun visible(col: String) = hidden.replace("%1\$s", col)

    // VARCHAR2(30) → VARCHAR2, 30; NUMBER(8,2) → NUMBER, 8, 2
    private val baseType = "upper(trim(CASE WHEN instr(p.type, '(') > 0 THEN substr(p.type, 1, instr(p.type, '(') - 1) ELSE p.type END))"
    private val typeArgs = "CASE WHEN instr(p.type, '(') > 0 THEN substr(p.type, instr(p.type, '(') + 1, instr(p.type, ')') - instr(p.type, '(') - 1) END"
    private val arg1 = "CAST(trim(CASE WHEN instr($typeArgs, ',') > 0 THEN substr($typeArgs, 1, instr($typeArgs, ',') - 1) ELSE $typeArgs END) AS INTEGER)"
    private val arg2 = "CAST(trim(CASE WHEN instr($typeArgs, ',') > 0 THEN substr($typeArgs, instr($typeArgs, ',') + 1) END) AS INTEGER)"

    fun create() {
        val tables = "SELECT upper(name) AS TABLE_NAME, 'USERS' AS TABLESPACE_NAME, 'VALID' AS STATUS, NULL AS NUM_ROWS, 'NO' AS TEMPORARY " +
            "FROM main.sqlite_master WHERE type = 'table' AND ${visible("name")}"
        val columns = "SELECT upper(m.name) AS TABLE_NAME, upper(p.name) AS COLUMN_NAME, $baseType AS DATA_TYPE, " +
            "CASE WHEN $baseType IN ('NUMBER', 'INTEGER', 'INT', 'NUMERIC', 'DECIMAL', 'FLOAT') THEN 22 WHEN $baseType = 'DATE' THEN 7 ELSE $arg1 END AS DATA_LENGTH, " +
            "CASE WHEN $baseType IN ('NUMBER', 'NUMERIC', 'DECIMAL') THEN $arg1 END AS DATA_PRECISION, " +
            "CASE WHEN $baseType IN ('NUMBER', 'NUMERIC', 'DECIMAL') AND $arg1 IS NOT NULL THEN coalesce($arg2, 0) " +
            "WHEN $baseType IN ('INTEGER', 'INT') THEN 0 END AS DATA_SCALE, " +
            "CASE WHEN p.\"notnull\" = 1 OR p.pk > 0 THEN 'N' ELSE 'Y' END AS NULLABLE, p.cid + 1 AS COLUMN_ID, p.dflt_value AS DATA_DEFAULT " +
            "FROM main.sqlite_master m JOIN pragma_table_info(m.name) p WHERE m.type IN ('table', 'view') AND ${visible("m.name")}"
        val viewsSql = "SELECT upper(m.name) AS VIEW_NAME, coalesce(v.source, m.sql) AS TEXT FROM main.sqlite_master m " +
            "LEFT JOIN sqlab_view_src v ON v.name = m.name WHERE m.type = 'view'"
        val sequences = "SELECT upper(name) AS SEQUENCE_NAME, 1 AS MIN_VALUE, 9999999999999999999999999999 AS MAX_VALUE, increment AS INCREMENT_BY, " +
            "'N' AS CYCLE_FLAG, 'N' AS ORDER_FLAG, 20 AS CACHE_SIZE, next_value AS LAST_NUMBER FROM sqlab_sequences"
        val objects = "SELECT upper(name) AS OBJECT_NAME, upper(type) AS OBJECT_TYPE, 'VALID' AS STATUS FROM main.sqlite_master " +
            "WHERE type IN ('table', 'view') AND ${visible("name")} " +
            "UNION ALL SELECT upper(name), 'INDEX', 'VALID' FROM main.sqlite_master WHERE type = 'index' AND sql IS NOT NULL AND ${visible("name")} " +
            "UNION ALL SELECT upper(name), 'SEQUENCE', 'VALID' FROM sqlab_sequences " +
            "UNION ALL SELECT upper(name), type, CASE WHEN status IN ('ENABLED', 'DISABLED') THEN 'VALID' ELSE status END FROM sqlab_objects " +
            "UNION ALL SELECT upper(name), 'TYPE', 'VALID' FROM sqlab_types"
        val indexes = "SELECT upper(m.name) AS INDEX_NAME, 'NORMAL' AS INDEX_TYPE, upper(m.tbl_name) AS TABLE_NAME, " +
            "CASE WHEN l.\"unique\" = 1 THEN 'UNIQUE' ELSE 'NONUNIQUE' END AS UNIQUENESS, 'VALID' AS STATUS " +
            "FROM main.sqlite_master m JOIN pragma_index_list(m.tbl_name) l ON l.name = m.name WHERE m.type = 'index' AND m.sql IS NOT NULL AND ${visible("m.name")}"
        val indColumns = "SELECT upper(m.name) AS INDEX_NAME, upper(m.tbl_name) AS TABLE_NAME, upper(i.name) AS COLUMN_NAME, i.seqno + 1 AS COLUMN_POSITION, 'ASC' AS DESCEND " +
            "FROM main.sqlite_master m JOIN pragma_index_info(m.name) i WHERE m.type = 'index' AND m.sql IS NOT NULL AND ${visible("m.name")}"
        val triggers = "SELECT upper(name) AS TRIGGER_NAME, upper(table_name) AS TABLE_NAME, 'TABLE' AS BASE_OBJECT_TYPE, status AS STATUS, source AS TRIGGER_BODY " +
            "FROM sqlab_objects WHERE type = 'TRIGGER'"
        val types = "SELECT upper(name) AS TYPE_NAME, CASE kind WHEN 'OBJECT' THEN 'OBJECT' ELSE 'COLLECTION' END AS TYPECODE, " +
            "CASE kind WHEN 'OBJECT' THEN length(attrs) - length(replace(attrs, char(10), '')) + 1 ELSE 0 END AS ATTRIBUTES, 0 AS METHODS, " +
            "'YES' AS FINAL, 'YES' AS INSTANTIABLE FROM sqlab_types"
        val catalog = "SELECT upper(name) AS TABLE_NAME, upper(type) AS TABLE_TYPE FROM main.sqlite_master WHERE type IN ('table', 'view') AND ${visible("name")} " +
            "UNION ALL SELECT upper(name), 'SEQUENCE' FROM sqlab_sequences"
        val owned = { body: String -> "SELECT '$OWNER' AS OWNER, x.* FROM ($body) x" }

        val dict = views.entries.joinToString(" UNION ALL ") { "SELECT '${it.key}' AS TABLE_NAME, '${it.value.replace("'", "''")}' AS COMMENTS" }
        val all = listOf(
            "USER_TABLES" to tables, "TABS" to tables, "ALL_TABLES" to owned(tables), "DBA_TABLES" to owned(tables),
            "TAB" to "SELECT upper(name) AS TNAME, upper(type) AS TABTYPE, NULL AS CLUSTERID FROM main.sqlite_master WHERE type IN ('table', 'view') AND ${visible("name")}",
            "CAT" to catalog, "USER_CATALOG" to catalog,
            "USER_TAB_COLUMNS" to columns, "COLS" to columns, "ALL_TAB_COLUMNS" to owned(columns), "DBA_TAB_COLUMNS" to owned(columns),
            "USER_VIEWS" to viewsSql, "ALL_VIEWS" to owned(viewsSql),
            "USER_SEQUENCES" to sequences, "SEQ" to sequences, "ALL_SEQUENCES" to "SELECT '$OWNER' AS SEQUENCE_OWNER, x.* FROM ($sequences) x",
            "USER_OBJECTS" to objects, "OBJ" to objects, "ALL_OBJECTS" to owned(objects),
            "USER_INDEXES" to indexes, "ALL_INDEXES" to owned(indexes), "USER_IND_COLUMNS" to indColumns,
            "USER_TRIGGERS" to triggers, "ALL_TRIGGERS" to owned(triggers),
            "USER_PROCEDURES" to "SELECT upper(name) AS OBJECT_NAME, NULL AS PROCEDURE_NAME, type AS OBJECT_TYPE FROM sqlab_objects WHERE type IN ('PROCEDURE', 'FUNCTION')",
            "USER_ERRORS" to "SELECT upper(name) AS NAME, type AS TYPE, errors AS TEXT FROM sqlab_objects WHERE errors IS NOT NULL AND errors <> ''",
            "USER_TYPES" to types, "ALL_TYPES" to owned(types),
            "USER_COLL_TYPES" to "SELECT upper(name) AS TYPE_NAME, CASE kind WHEN 'VARRAY' THEN 'VARYING ARRAY' ELSE 'TABLE' END AS COLL_TYPE, " +
                "lim AS UPPER_BOUND, elem AS ELEM_TYPE_NAME FROM sqlab_types WHERE kind <> 'OBJECT'",
            "USER_USERS" to "SELECT '$OWNER' AS USERNAME, 100 AS USER_ID, 'OPEN' AS ACCOUNT_STATUS, 'USERS' AS DEFAULT_TABLESPACE, 'TEMP' AS TEMPORARY_TABLESPACE",
            "ALL_USERS" to "SELECT 'SYS' AS USERNAME, 0 AS USER_ID UNION ALL SELECT 'SYSTEM', 9 UNION ALL SELECT '$OWNER', 100",
            "DICTIONARY" to dict, "DICT" to dict,
        )
        // replaced on each start, so an older definition never lingers
        for ((name, body) in all) {
            tryExec("DROP VIEW IF EXISTS temp.$name")
            tryExec("CREATE TEMP VIEW $name AS $body")
        }

        // filled before use by refresh()
        tryExec("DROP VIEW IF EXISTS temp.USER_CONSTRAINTS")
        tryExec("CREATE TEMP TABLE IF NOT EXISTS sqlab_dict_cons (OWNER, CONSTRAINT_NAME, CONSTRAINT_TYPE, TABLE_NAME, SEARCH_CONDITION, R_OWNER, R_CONSTRAINT_NAME, DELETE_RULE, STATUS, ord)")
        tryExec("CREATE TEMP TABLE IF NOT EXISTS sqlab_dict_cons_cols (OWNER, CONSTRAINT_NAME, TABLE_NAME, COLUMN_NAME, POSITION)")
        tryExec("CREATE TEMP TABLE IF NOT EXISTS sqlab_dict_type_attrs (TYPE_NAME, ATTR_NAME, ATTR_TYPE_NAME, LENGTH, PRECISION, SCALE, ATTR_NO)")
        tryExec("CREATE TEMP TABLE IF NOT EXISTS sqlab_dict_source (NAME, TYPE, LINE, TEXT)")
        val cons = "SELECT CONSTRAINT_NAME, CONSTRAINT_TYPE, TABLE_NAME, SEARCH_CONDITION, R_OWNER, R_CONSTRAINT_NAME, DELETE_RULE, STATUS FROM sqlab_dict_cons ORDER BY ord"
        val parsedViews = listOf(
            "USER_CONSTRAINTS" to cons, "ALL_CONSTRAINTS" to owned(cons), "DBA_CONSTRAINTS" to owned(cons),
            "USER_CONS_COLUMNS" to "SELECT * FROM sqlab_dict_cons_cols", "ALL_CONS_COLUMNS" to "SELECT * FROM sqlab_dict_cons_cols",
            "USER_TYPE_ATTRS" to "SELECT * FROM sqlab_dict_type_attrs", "ALL_TYPE_ATTRS" to owned("SELECT * FROM sqlab_dict_type_attrs"),
            "USER_SOURCE" to "SELECT * FROM sqlab_dict_source", "ALL_SOURCE" to owned("SELECT * FROM sqlab_dict_source"),
        )
        for ((name, body) in parsedViews) {
            tryExec("DROP VIEW IF EXISTS temp.$name")
            tryExec("CREATE TEMP VIEW $name AS $body")
        }
    }

    private fun tryExec(sql: String) = try { s.conn.execute(sql) } catch (_: Exception) { 0 }

    /** Fills the parsed views a statement reads (constraints, type attributes, source lines). */
    fun refresh(sig: List<Tok>) {
        val words = sig.filter { it.type == TokType.WORD }.map { it.upper }.toSet()
        if (words.none { it in parsed }) return
        if (words.any { it.contains("CONS") }) fillConstraints()
        if (words.any { it.endsWith("TYPE_ATTRS") }) fillTypeAttrs()
        if (words.any { it.endsWith("SOURCE") }) fillSource()
    }

    private fun fillSource() {
        s.conn.execute("DELETE FROM sqlab_dict_source")
        for (r in s.conn.query("SELECT upper(name), type, source FROM sqlab_objects ORDER BY name").rows +
            s.conn.query("SELECT upper(name), 'TYPE', source FROM sqlab_types ORDER BY name").rows) {
            // Oracle keeps the source from PROCEDURE / FUNCTION / TRIGGER / TYPE on, without CREATE OR REPLACE
            val src = r[2]?.toString().orEmpty().trimStart().replaceFirst(Regex("^CREATE\\s+(OR\\s+REPLACE\\s+)?((NON)?EDITIONABLE\\s+)?", RegexOption.IGNORE_CASE), "")
            src.lines().forEachIndexed { n, line ->
                s.conn.execute("INSERT INTO sqlab_dict_source VALUES (?, ?, ?, ?)", listOf(r[0], r[1], n + 1L, line))
            }
        }
    }

    private fun fillTypeAttrs() {
        s.conn.execute("DELETE FROM sqlab_dict_type_attrs")
        for (t in s.types.all().values) t.attributes.forEachIndexed { n, (attr, type) ->
            val base = type.substringBefore('(').trim()
            val args = type.substringAfter('(', "").substringBefore(')').split(',').mapNotNull { it.trim().toLongOrNull() }
            val isNum = base in setOf("NUMBER", "NUMERIC", "DECIMAL")
            s.conn.execute("INSERT INTO sqlab_dict_type_attrs VALUES (?, ?, ?, ?, ?, ?, ?)", listOf(
                t.name, attr, base, if (!isNum) args.getOrNull(0) else null, if (isNum) args.getOrNull(0) else null,
                if (isNum && args.isNotEmpty()) args.getOrElse(1) { 0L } else null, n + 1L,
            ))
        }
    }

    private class Cons(val name: String, val type: String, val table: String, val cols: List<String>, val condition: String?,
                       val refTable: String? = null, val refCols: List<String> = emptyList(), val deleteRule: String? = null)

    /** Reads each table's constraints back from its CREATE TABLE text; unnamed ones get SYS_C names, like Oracle. */
    private fun fillConstraints() {
        s.conn.execute("DELETE FROM sqlab_dict_cons")
        s.conn.execute("DELETE FROM sqlab_dict_cons_cols")
        val all = ArrayList<Cons>()
        var sys = 0
        fun sysName() = "SYS_C" + (8000 + ++sys).toString().padStart(6, '0')
        for (t in s.userTables()) {
            val ddl = s.conn.query("SELECT sql FROM main.sqlite_master WHERE type = 'table' AND name = ?", listOf(t)).single()?.toString() ?: continue
            val info = Ddl.parseCreateTable(Lexer.significant(ddl)) ?: continue
            val table = t.uppercase()
            for (el in info.elements) {
                val col = Ddl.columnOf(el)
                if (col != null) {
                    // column constraints: [CONSTRAINT name] NOT NULL | PRIMARY KEY | UNIQUE | CHECK (…) | REFERENCES t(c)
                    val r = col.restTokens
                    var k = 0
                    var name: String? = null
                    val c = col.name.uppercase()
                    while (k < r.size) {
                        val w = r[k]
                        when {
                            w.isWord("CONSTRAINT") -> { name = r.getOrNull(k + 1)?.text?.trim('"')?.uppercase(); k += 2; continue }
                            w.isWord("NOT") && r.getOrNull(k + 1)?.isWord("NULL") == true -> {
                                all += Cons(name ?: sysName(), "C", table, listOf(c), "\"$c\" IS NOT NULL"); k += 2
                            }
                            w.isWord("PRIMARY") -> { all += Cons(name ?: sysName(), "P", table, listOf(c), null); k += 2 }
                            w.isWord("UNIQUE") -> { all += Cons(name ?: sysName(), "U", table, listOf(c), null); k++ }
                            w.isWord("CHECK") && r.getOrNull(k + 1)?.isOp("(") == true -> {
                                val (_, close) = Ddl.splitElements(r, k + 1)
                                all += Cons(name ?: sysName(), "C", table, listOf(c), Ddl.join(r.subList(k + 2, close))); k = close + 1
                            }
                            w.isWord("REFERENCES") -> {
                                val ref = r.getOrNull(k + 1)?.text?.trim('"')?.uppercase() ?: ""
                                k += 2
                                var refCols = emptyList<String>()
                                if (r.getOrNull(k)?.isOp("(") == true) { val (els, close) = Ddl.splitElements(r, k); refCols = els.map { it.first().text.trim('"').uppercase() }; k = close + 1 }
                                val rule = onDelete(r, k)
                                all += Cons(name ?: sysName(), "R", table, listOf(c), null, ref, refCols, rule)
                            }
                            else -> { k++; continue }
                        }
                        name = null
                    }
                    continue
                }
                // table constraints
                var k = 0
                var name: String? = null
                if (el[0].isWord("CONSTRAINT")) { name = el.getOrNull(1)?.text?.trim('"')?.uppercase(); k = 2 }
                if (name?.startsWith("SQLAB_") == true) continue
                val head = el.getOrNull(k) ?: continue
                fun colsAt(at: Int): Pair<List<String>, Int> {
                    if (el.getOrNull(at)?.isOp("(") != true) return emptyList<String>() to at
                    val (els, close) = Ddl.splitElements(el, at)
                    return els.map { it.first().text.trim('"').uppercase() } to close + 1
                }
                when {
                    head.isWord("PRIMARY") -> all += Cons(name ?: sysName(), "P", table, colsAt(k + 2).first, null)
                    head.isWord("UNIQUE") -> all += Cons(name ?: sysName(), "U", table, colsAt(k + 1).first, null)
                    head.isWord("CHECK") -> {
                        val (_, close) = Ddl.splitElements(el, k + 1)
                        all += Cons(name ?: sysName(), "C", table, emptyList(), Ddl.join(el.subList(k + 2, close)))
                    }
                    head.isWord("FOREIGN") -> {
                        val (cols, after) = colsAt(k + 2)
                        val ref = el.getOrNull(after + 1)?.text?.trim('"')?.uppercase() ?: ""
                        val (refCols, after2) = colsAt(after + 2)
                        all += Cons(name ?: sysName(), "R", table, cols, null, ref, refCols, onDelete(el, after2))
                    }
                }
            }
        }
        all.forEachIndexed { n, c ->
            // R_CONSTRAINT_NAME: the referenced table's primary key (or the unique key on those columns)
            val target = c.refTable?.let { rt ->
                all.firstOrNull { it.table == rt && it.type == "U" && c.refCols.isNotEmpty() && it.cols == c.refCols }
                    ?: all.firstOrNull { it.table == rt && it.type == "P" }
            }
            s.conn.execute("INSERT INTO sqlab_dict_cons VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", listOf(
                OWNER, c.name, c.type, c.table, c.condition, if (c.refTable != null) OWNER else null, target?.name,
                if (c.type == "R") (c.deleteRule ?: "NO ACTION") else null, "ENABLED", n.toLong(),
            ))
            c.cols.forEachIndexed { p, col ->
                s.conn.execute("INSERT INTO sqlab_dict_cons_cols VALUES (?, ?, ?, ?, ?)",
                    listOf(OWNER, c.name, c.table, col, if (c.type == "C") null else p + 1L))
            }
        }
    }

    private fun onDelete(t: List<Tok>, at: Int): String? {
        if (t.getOrNull(at)?.isWord("ON") != true || t.getOrNull(at + 1)?.isWord("DELETE") != true) return null
        return when {
            t.getOrNull(at + 2)?.isWord("CASCADE") == true -> "CASCADE"
            t.getOrNull(at + 2)?.isWord("SET") == true -> "SET NULL"
            else -> null
        }
    }
}
