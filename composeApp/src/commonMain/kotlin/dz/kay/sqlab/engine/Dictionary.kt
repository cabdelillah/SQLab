package dz.kay.sqlab.engine

/**
 * Oracle's data dictionary: USER_TABLES, USER_TAB_COLUMNS, USER_CONSTRAINTS, TAB, ALL_…, DICTIONARY, V$VERSION…
 *
 * Each view has Oracle's columns, in Oracle's order, so SELECT * and the usual exercise queries look as they do
 * in SQL*Plus. The open database is the schema of the one user, SQLAB (what USER returns); the ALL_ and DBA_
 * views show the same objects with OWNER = 'SQLAB': other databases are other files, not schemas.
 *
 * The USER_ views are temp tables, filled from SQLite's catalog (and SQLab's own tables) just before a
 * statement that names one of them runs; ALL_, DBA_ and the short names (TABS, COLS, SEQ…) are views over them.
 * Creation dates and comments, which SQLite doesn't keep, are kept in sqlab_ddl_times and sqlab_comments.
 */
class Dictionary(private val s: Session) {

    companion object {
        const val OWNER = "SQLAB"

        /** Every view, with what it lists (DICTIONARY shows this). */
        val views = linkedMapOf(
            "USER_TABLES" to "Description of the user's own relational tables", "ALL_TABLES" to "Description of relational tables accessible to the user",
            "DBA_TABLES" to "Description of all relational tables in the database", "TABS" to "Synonym for USER_TABLES",
            "TAB" to "Tables and views of the user", "CAT" to "Synonym for USER_CATALOG", "USER_CATALOG" to "Tables, Views, Synonyms and Sequences owned by the user",
            "USER_TAB_COLUMNS" to "Columns of user's tables, views and clusters", "ALL_TAB_COLUMNS" to "Columns of user's tables, views and clusters",
            "DBA_TAB_COLUMNS" to "Columns of user's tables, views and clusters", "COLS" to "Synonym for USER_TAB_COLUMNS",
            "USER_TAB_COMMENTS" to "Comments on the tables and views owned by the user", "ALL_TAB_COMMENTS" to "Comments on tables and views accessible to the user",
            "USER_COL_COMMENTS" to "Comments on columns of user's tables and views", "ALL_COL_COMMENTS" to "Comments on columns of accessible tables and views",
            "USER_VIEWS" to "Description of the user's own views", "ALL_VIEWS" to "Description of views accessible to the user",
            "USER_CONSTRAINTS" to "Constraint definitions on user's own tables", "ALL_CONSTRAINTS" to "Constraint definitions on accessible tables",
            "DBA_CONSTRAINTS" to "Constraint definitions on all tables",
            "USER_CONS_COLUMNS" to "Information about accessible columns in constraint definitions", "ALL_CONS_COLUMNS" to "Information about accessible columns in constraint definitions",
            "USER_INDEXES" to "Description of the user's own indexes", "ALL_INDEXES" to "Descriptions of indexes on tables accessible to the user",
            "IND" to "Synonym for USER_INDEXES", "USER_IND_COLUMNS" to "COLUMNs comprising user's INDEXes and INDEXes on user's TABLES",
            "ALL_IND_COLUMNS" to "COLUMNs comprising INDEXes on accessible TABLES",
            "USER_SEQUENCES" to "Description of the user's own SEQUENCEs", "ALL_SEQUENCES" to "Description of SEQUENCEs accessible to the user",
            "SEQ" to "Synonym for USER_SEQUENCES",
            "USER_OBJECTS" to "Objects owned by the user", "ALL_OBJECTS" to "Objects accessible to the user", "DBA_OBJECTS" to "All objects in the database",
            "OBJ" to "Synonym for USER_OBJECTS",
            "USER_TRIGGERS" to "Triggers having FOLLOWS or PRECEDES ordering owned by the user", "ALL_TRIGGERS" to "Triggers accessible to the current user",
            "USER_PROCEDURES" to "Functions/procedures/packages/types/triggers", "ALL_PROCEDURES" to "Functions/procedures/packages/types/triggers available to the user",
            "USER_SOURCE" to "Source of stored objects accessible to the user", "ALL_SOURCE" to "Current source on stored objects that user is allowed to create",
            "USER_ERRORS" to "Current errors on stored objects owned by the user", "ALL_ERRORS" to "Current errors on stored objects that user is allowed to create",
            "USER_TYPES" to "Description of the user's own types", "ALL_TYPES" to "Description of types accessible to the user",
            "USER_TYPE_ATTRS" to "Description of attributes of the user's own types", "ALL_TYPE_ATTRS" to "Description of attributes of types accessible to the user",
            "USER_COLL_TYPES" to "Description of the user's own named collection types", "ALL_COLL_TYPES" to "Description of named collection types accessible to the user",
            "USER_USERS" to "Information about the current user", "ALL_USERS" to "Information about all users of the database",
            "USER_ROLE_PRIVS" to "Roles granted to current user", "USER_SYS_PRIVS" to "System privileges granted to current user",
            "SESSION_PRIVS" to "Privileges which the user currently has set",
            "DICTIONARY" to "Description of data dictionary tables and views", "DICT" to "Synonym for DICTIONARY",
            "V\$VERSION" to "Synonym for V_\$VERSION",
        )
    }

    // ------------------------------------------------------------------ the views and their columns

    private class View(val name: String, val columns: List<String>, val fill: () -> List<List<Any?>>) {
        val columnNames get() = columns.map { it.substringBefore(' ') }
    }

    private val v = "VARCHAR2(128)"
    private fun v(n: Int) = "VARCHAR2($n)"
    private val n = "NUMBER"
    private val d = "DATE"

    private val base: List<View> by lazy { listOf(
        View("USER_TABLES", cols("TABLE_NAME $v", "TABLESPACE_NAME ${v(30)}", "CLUSTER_NAME $v", "IOT_NAME $v", "STATUS ${v(8)}",
            "PCT_FREE $n", "PCT_USED $n", "INI_TRANS $n", "MAX_TRANS $n", "INITIAL_EXTENT $n", "NEXT_EXTENT $n", "MIN_EXTENTS $n", "MAX_EXTENTS $n",
            "PCT_INCREASE $n", "FREELISTS $n", "FREELIST_GROUPS $n", "LOGGING ${v(3)}", "BACKED_UP ${v(1)}", "NUM_ROWS $n", "BLOCKS $n",
            "EMPTY_BLOCKS $n", "AVG_SPACE $n", "CHAIN_CNT $n", "AVG_ROW_LEN $n", "AVG_SPACE_FREELIST_BLOCKS $n", "NUM_FREELIST_BLOCKS $n",
            "DEGREE ${v(10)}", "INSTANCES ${v(10)}", "CACHE ${v(5)}", "TABLE_LOCK ${v(8)}", "SAMPLE_SIZE $n", "LAST_ANALYZED $d",
            "PARTITIONED ${v(3)}", "IOT_TYPE ${v(12)}", "TEMPORARY ${v(1)}", "SECONDARY ${v(1)}", "NESTED ${v(3)}", "BUFFER_POOL ${v(7)}",
            "FLASH_CACHE ${v(7)}", "CELL_FLASH_CACHE ${v(7)}", "ROW_MOVEMENT ${v(8)}", "GLOBAL_STATS ${v(3)}", "USER_STATS ${v(3)}",
            "DURATION ${v(15)}", "SKIP_CORRUPT ${v(8)}", "MONITORING ${v(3)}", "CLUSTER_OWNER $v", "DEPENDENCIES ${v(8)}",
            "COMPRESSION ${v(8)}", "COMPRESS_FOR ${v(30)}", "DROPPED ${v(3)}", "READ_ONLY ${v(3)}", "SEGMENT_CREATED ${v(3)}", "RESULT_CACHE ${v(7)}"),
        ) { tables() },
        View("USER_TAB_COLUMNS", cols("TABLE_NAME $v", "COLUMN_NAME $v", "DATA_TYPE $v", "DATA_TYPE_MOD ${v(3)}", "DATA_TYPE_OWNER $v",
            "DATA_LENGTH $n", "DATA_PRECISION $n", "DATA_SCALE $n", "NULLABLE ${v(1)}", "COLUMN_ID $n", "DEFAULT_LENGTH $n", "DATA_DEFAULT ${v(4000)}",
            "NUM_DISTINCT $n", "LOW_VALUE ${v(1000)}", "HIGH_VALUE ${v(1000)}", "DENSITY $n", "NUM_NULLS $n", "NUM_BUCKETS $n", "LAST_ANALYZED $d",
            "SAMPLE_SIZE $n", "CHARACTER_SET_NAME ${v(44)}", "CHAR_COL_DECL_LENGTH $n", "GLOBAL_STATS ${v(3)}", "USER_STATS ${v(3)}",
            "AVG_COL_LEN $n", "CHAR_LENGTH $n", "CHAR_USED ${v(1)}", "V80_FMT_IMAGE ${v(3)}", "DATA_UPGRADED ${v(3)}", "HISTOGRAM ${v(15)}"),
        ) { columns() },
        View("USER_TAB_COMMENTS", cols("TABLE_NAME $v", "TABLE_TYPE ${v(11)}", "COMMENTS ${v(4000)}", "ORIGIN_CON_ID $n")) {
            relations().map { (name, type) -> listOf(name, type, comment(name, ""), 0L) }
        },
        View("USER_COL_COMMENTS", cols("TABLE_NAME $v", "COLUMN_NAME $v", "COMMENTS ${v(4000)}", "ORIGIN_CON_ID $n")) {
            relations().flatMap { (name, _) -> columnsOf(name).map { c -> listOf(name, c.uppercase(), comment(name, c.uppercase()), 0L) } }
        },
        View("USER_VIEWS", cols("VIEW_NAME $v", "TEXT_LENGTH $n", "TEXT ${v(4000)}", "TEXT_VC ${v(4000)}", "TYPE_TEXT_LENGTH $n", "TYPE_TEXT ${v(4000)}",
            "OID_TEXT_LENGTH $n", "OID_TEXT ${v(4000)}", "VIEW_TYPE_OWNER $v", "VIEW_TYPE $v", "SUPERVIEW_NAME $v", "EDITIONING_VIEW ${v(1)}", "READ_ONLY ${v(1)}"),
        ) { viewsRows() },
        View("USER_CONSTRAINTS", cols("OWNER $v", "CONSTRAINT_NAME $v", "CONSTRAINT_TYPE ${v(1)}", "TABLE_NAME $v", "SEARCH_CONDITION ${v(4000)}",
            "SEARCH_CONDITION_VC ${v(4000)}", "R_OWNER $v", "R_CONSTRAINT_NAME $v", "DELETE_RULE ${v(9)}", "STATUS ${v(8)}", "DEFERRABLE ${v(14)}",
            "DEFERRED ${v(9)}", "VALIDATED ${v(13)}", "GENERATED ${v(14)}", "BAD ${v(3)}", "RELY ${v(4)}", "LAST_CHANGE $d", "INDEX_OWNER $v",
            "INDEX_NAME $v", "INVALID ${v(7)}", "VIEW_RELATED ${v(14)}"),
        ) { constraintRows() },
        View("USER_CONS_COLUMNS", cols("OWNER $v", "CONSTRAINT_NAME $v", "TABLE_NAME $v", "COLUMN_NAME ${v(4000)}", "POSITION $n")) {
            constraints().flatMap { c -> c.cols.mapIndexed { p, col -> listOf(OWNER, c.name, c.table, col, if (c.type == "C") null else p + 1L) } }
        },
        View("USER_INDEXES", cols("INDEX_NAME $v", "INDEX_TYPE ${v(27)}", "TABLE_OWNER $v", "TABLE_NAME $v", "TABLE_TYPE ${v(11)}", "UNIQUENESS ${v(9)}",
            "COMPRESSION ${v(13)}", "PREFIX_LENGTH $n", "TABLESPACE_NAME ${v(30)}", "INI_TRANS $n", "MAX_TRANS $n", "INITIAL_EXTENT $n", "NEXT_EXTENT $n",
            "MIN_EXTENTS $n", "MAX_EXTENTS $n", "PCT_INCREASE $n", "PCT_THRESHOLD $n", "INCLUDE_COLUMN $n", "FREELISTS $n", "FREELIST_GROUPS $n",
            "PCT_FREE $n", "LOGGING ${v(3)}", "BLEVEL $n", "LEAF_BLOCKS $n", "DISTINCT_KEYS $n", "AVG_LEAF_BLOCKS_PER_KEY $n", "AVG_DATA_BLOCKS_PER_KEY $n",
            "CLUSTERING_FACTOR $n", "STATUS ${v(8)}", "NUM_ROWS $n", "SAMPLE_SIZE $n", "LAST_ANALYZED $d", "DEGREE ${v(40)}", "INSTANCES ${v(40)}",
            "PARTITIONED ${v(3)}", "TEMPORARY ${v(1)}", "GENERATED ${v(1)}", "SECONDARY ${v(1)}", "BUFFER_POOL ${v(7)}", "VISIBILITY ${v(9)}"),
        ) { indexRows() },
        View("USER_IND_COLUMNS", cols("INDEX_NAME $v", "TABLE_NAME $v", "COLUMN_NAME ${v(4000)}", "COLUMN_POSITION $n", "COLUMN_LENGTH $n",
            "CHAR_LENGTH $n", "DESCEND ${v(4)}", "COLLATED_COLUMN_ID $n")) {
            indexes().flatMap { ix -> ix.cols.mapIndexed { p, c ->
                val t = oracleType(typeOf(ix.table, c))
                listOf(ix.name, ix.table, c, p + 1L, t.length ?: 22L, t.charLength ?: 0L, "ASC", null)
            } }
        },
        View("USER_SEQUENCES", cols("SEQUENCE_NAME $v", "MIN_VALUE $n", "MAX_VALUE $n", "INCREMENT_BY $n", "CYCLE_FLAG ${v(1)}", "ORDER_FLAG ${v(1)}",
            "CACHE_SIZE $n", "LAST_NUMBER $n", "SCALE_FLAG ${v(1)}", "EXTEND_FLAG ${v(1)}", "SHARDED_FLAG ${v(1)}", "SESSION_FLAG ${v(1)}", "KEEP_VALUE ${v(1)}"),
        ) {
            s.conn.query("SELECT upper(name), increment, next_value FROM sqlab_sequences ORDER BY name").rows.map { r ->
                val inc = r[1].toLongOrZero()
                listOf(r[0], if (inc < 0) "-9999999999999999999999999999" else 1L, if (inc < 0) -1L else "9999999999999999999999999999", inc,
                    "N", "N", 20L, r[2], "N", "N", "N", "N", "N")
            }
        },
        View("USER_OBJECTS", cols("OBJECT_NAME $v", "SUBOBJECT_NAME $v", "OBJECT_ID $n", "DATA_OBJECT_ID $n", "OBJECT_TYPE ${v(23)}", "CREATED $d",
            "LAST_DDL_TIME $d", "TIMESTAMP ${v(19)}", "STATUS ${v(7)}", "TEMPORARY ${v(1)}", "GENERATED ${v(1)}", "SECONDARY ${v(1)}", "NAMESPACE $n",
            "EDITION_NAME $v", "SHARING ${v(18)}", "EDITIONABLE ${v(1)}", "ORACLE_MAINTAINED ${v(1)}"),
        ) { objectRows() },
        View("USER_TRIGGERS", cols("TRIGGER_NAME $v", "TRIGGER_TYPE ${v(16)}", "TRIGGERING_EVENT ${v(246)}", "TABLE_OWNER $v", "BASE_OBJECT_TYPE ${v(18)}",
            "TABLE_NAME $v", "COLUMN_NAME ${v(4000)}", "REFERENCING_NAMES ${v(422)}", "WHEN_CLAUSE ${v(4000)}", "STATUS ${v(8)}", "DESCRIPTION ${v(4000)}",
            "ACTION_TYPE ${v(11)}", "TRIGGER_BODY ${v(4000)}", "CROSSEDITION ${v(7)}", "BEFORE_STATEMENT ${v(3)}", "BEFORE_ROW ${v(3)}",
            "AFTER_ROW ${v(3)}", "AFTER_STATEMENT ${v(3)}", "INSTEAD_OF_ROW ${v(3)}", "FIRE_ONCE ${v(3)}", "APPLY_SERVER_ONLY ${v(3)}"),
        ) { triggerRows() },
        View("USER_PROCEDURES", cols("OBJECT_NAME $v", "PROCEDURE_NAME $v", "OBJECT_ID $n", "SUBPROGRAM_ID $n", "OVERLOAD ${v(40)}", "OBJECT_TYPE ${v(13)}",
            "AGGREGATE ${v(3)}", "PIPELINED ${v(3)}", "IMPLTYPEOWNER $v", "IMPLTYPENAME $v", "PARALLEL ${v(3)}", "INTERFACE ${v(3)}",
            "DETERMINISTIC ${v(3)}", "AUTHID ${v(12)}"),
        ) {
            s.conn.query("SELECT upper(name), type FROM sqlab_objects WHERE type IN ('PROCEDURE', 'FUNCTION', 'TRIGGER') ORDER BY name").rows.map { r ->
                listOf(r[0], null, times(r[0].toString(), r[1].toString()).id, 1L, null, r[1], "NO", "NO", null, null, "NO", "NO", "NO", "DEFINER")
            }
        },
        View("USER_SOURCE", cols("NAME $v", "TYPE ${v(12)}", "LINE $n", "TEXT ${v(4000)}", "ORIGIN_CON_ID $n")) { sourceRows() },
        View("USER_ERRORS", cols("NAME $v", "TYPE ${v(12)}", "SEQUENCE $n", "LINE $n", "POSITION $n", "TEXT ${v(4000)}", "ATTRIBUTE ${v(9)}", "MESSAGE_NUMBER $n")) {
            s.conn.query("SELECT upper(name), type, errors FROM sqlab_objects WHERE errors IS NOT NULL AND errors <> '' ORDER BY name").rows.flatMap { r ->
                r[2].toString().lines().filter { it.isNotBlank() }.mapIndexed { k, e ->
                    val line = e.substringBefore(':').trim().toLongOrNull()
                    val text = if (line != null) e.substringAfter(':').trim() else e.trim()
                    val code = Regex("^[A-Z]+-0*(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    listOf(r[0], r[1], k + 1L, line ?: 1L, 1L, text, "ERROR", code)
                }
            }
        },
        View("USER_TYPES", cols("TYPE_NAME $v", "TYPE_OID ${v(32)}", "TYPECODE $v", "ATTRIBUTES $n", "METHODS $n", "PREDEFINED ${v(3)}", "INCOMPLETE ${v(3)}",
            "FINAL ${v(3)}", "INSTANTIABLE ${v(3)}", "PERSISTABLE ${v(3)}", "SUPERTYPE_OWNER $v", "SUPERTYPE_NAME $v", "LOCAL_ATTRIBUTES $n",
            "LOCAL_METHODS $n", "TYPEID ${v(256)}"),
        ) {
            s.types.all().values.map { t ->
                listOf(t.name, null, if (t.isCollection) "COLLECTION" else "OBJECT", t.attributes.size.toLong(), t.methods.size.toLong(), "NO", if (t.isIncomplete) "YES" else "NO",
                    if (t.notFinal) "NO" else "YES", if (t.notInstantiable) "NO" else "YES", "YES",
                    t.supertype?.let { OWNER }, t.supertype, null, null, null)
            }
        },
        View("USER_TYPE_ATTRS", cols("TYPE_NAME $v", "ATTR_NAME $v", "ATTR_TYPE_MOD ${v(7)}", "ATTR_TYPE_OWNER $v", "ATTR_TYPE_NAME $v", "LENGTH $n",
            "PRECISION $n", "SCALE $n", "CHARACTER_SET_NAME ${v(44)}", "ATTR_NO $n", "INHERITED ${v(3)}", "CHAR_USED ${v(1)}"),
        ) {
            s.types.all().values.flatMap { t -> t.attributes.mapIndexed { k, (attr, type) ->
                val ref = s.types.refTarget(type)
                val o = oracleType(ref ?: type)
                listOf(t.name, attr, if (ref != null) "REF" else null, if (o.userType) OWNER else null, o.dataType, if (o.isNumber || o.userType) null else o.length,
                    o.precision, o.scale, o.charset, k + 1L, "NO", o.charUsed)
            } }
        },
        View("USER_COLL_TYPES", cols("TYPE_NAME $v", "COLL_TYPE $v", "UPPER_BOUND $n", "ELEM_TYPE_MOD ${v(7)}", "ELEM_TYPE_OWNER $v", "ELEM_TYPE_NAME $v",
            "LENGTH $n", "PRECISION $n", "SCALE $n", "CHARACTER_SET_NAME ${v(44)}", "ELEM_STORAGE ${v(7)}", "NULLS_STORED ${v(3)}", "CHAR_USED ${v(1)}"),
        ) {
            s.types.all().values.filter { it.isCollection }.map { t ->
                val o = oracleType(t.element ?: "")
                listOf(t.name, if (t.kind == "VARRAY") "VARYING ARRAY" else "TABLE", t.limit?.toLong(), null, if (o.userType) OWNER else null,
                    o.dataType, if (o.isNumber || o.userType) null else o.length, o.precision, o.scale, o.charset, null, "YES", o.charUsed)
            }
        },
        View("USER_USERS", cols("USERNAME $v", "USER_ID $n", "ACCOUNT_STATUS ${v(32)}", "LOCK_DATE $d", "EXPIRY_DATE $d", "DEFAULT_TABLESPACE ${v(30)}",
            "TEMPORARY_TABLESPACE ${v(30)}", "LOCAL_TEMP_TABLESPACE ${v(30)}", "CREATED $d", "INITIAL_RSRC_CONSUMER_GROUP $v", "EXTERNAL_NAME ${v(4000)}",
            "PROXY_ONLY_CONNECT ${v(1)}", "COMMON ${v(3)}", "ORACLE_MAINTAINED ${v(1)}", "INHERITED ${v(3)}", "DEFAULT_COLLATION ${v(100)}", "IMPLICIT ${v(3)}", "ALL_SHARD ${v(3)}"),
        ) { listOf(listOf(OWNER, 106L, "OPEN", null, null, "USERS", "TEMP", "TEMP", firstCreated(), "DEFAULT_CONSUMER_GROUP", null, "N", "NO", "N", "NO", "USING_NLS_COMP", "NO", "NO")) },
        View("ALL_USERS", cols("USERNAME $v", "USER_ID $n", "CREATED $d", "COMMON ${v(3)}", "ORACLE_MAINTAINED ${v(1)}", "INHERITED ${v(3)}",
            "DEFAULT_COLLATION ${v(100)}", "IMPLICIT ${v(3)}", "ALL_SHARD ${v(3)}"),
        ) {
            listOf(listOf("SYS", 0L, null, "YES", "Y", "YES", "USING_NLS_COMP", "NO", "NO"), listOf("SYSTEM", 9L, null, "YES", "Y", "YES", "USING_NLS_COMP", "NO", "NO"),
                listOf(OWNER, 106L, firstCreated(), "NO", "N", "NO", "USING_NLS_COMP", "NO", "NO"))
        },
        View("USER_ROLE_PRIVS", cols("USERNAME $v", "GRANTED_ROLE $v", "ADMIN_OPTION ${v(3)}", "DELEGATE_OPTION ${v(3)}", "DEFAULT_ROLE ${v(3)}",
            "OS_GRANTED ${v(3)}", "COMMON ${v(3)}", "INHERITED ${v(3)}")) {
            listOf("CONNECT", "RESOURCE").map { listOf(OWNER, it, "NO", "NO", "YES", "NO", "NO", "NO") }
        },
        View("USER_SYS_PRIVS", cols("USERNAME $v", "PRIVILEGE ${v(40)}", "ADMIN_OPTION ${v(3)}", "COMMON ${v(3)}", "INHERITED ${v(3)}")) {
            listOf(listOf(OWNER, "UNLIMITED TABLESPACE", "NO", "NO", "NO"))
        },
        View("SESSION_PRIVS", cols("PRIVILEGE ${v(40)}")) {
            listOf("CREATE SESSION", "UNLIMITED TABLESPACE", "CREATE TABLE", "CREATE CLUSTER", "CREATE VIEW", "CREATE SEQUENCE", "CREATE PROCEDURE",
                "CREATE TRIGGER", "CREATE TYPE", "CREATE OPERATOR", "CREATE INDEXTYPE").map { listOf(it) }
        },
        View("TAB", cols("TNAME $v", "TABTYPE ${v(13)}", "CLUSTERID $n")) { relations().map { (name, type) -> listOf(name, type, null) } },
        View("USER_CATALOG", cols("TABLE_NAME $v", "TABLE_TYPE ${v(11)}")) {
            relations().map { listOf(it.first, it.second) } +
                s.conn.query("SELECT upper(name) FROM sqlab_sequences ORDER BY name").rows.map { listOf(it[0], "SEQUENCE") }
        },
        View("DICTIONARY", cols("TABLE_NAME $v", "COMMENTS ${v(4000)}")) { views.map { listOf(it.key, it.value) } },
        View("V\$VERSION", cols("BANNER ${v(80)}", "BANNER_FULL ${v(160)}", "BANNER_LEGACY ${v(80)}", "CON_ID $n")) {
            val sqlite = try { s.conn.query("SELECT sqlite_version()").single()?.toString() } catch (_: Exception) { null } ?: "?"
            val banner = "SQLab: Oracle SQL and PL/SQL emulated on SQLite $sqlite (not Oracle Database)"
            listOf(listOf(banner, banner, banner, 0L))
        },
    ) }

    private fun cols(vararg c: String) = c.toList()

    /** ALL_, DBA_ and the short names, as views over the USER_ tables. */
    private val derived: List<Pair<String, String>> by lazy {
        val owned = { t: String -> "SELECT '$OWNER' AS OWNER, t.* FROM $t t" }
        listOf(
            "ALL_TABLES" to owned("USER_TABLES"), "DBA_TABLES" to owned("USER_TABLES"), "TABS" to "SELECT * FROM USER_TABLES",
            "ALL_TAB_COLUMNS" to owned("USER_TAB_COLUMNS"), "DBA_TAB_COLUMNS" to owned("USER_TAB_COLUMNS"), "COLS" to "SELECT * FROM USER_TAB_COLUMNS",
            "ALL_TAB_COMMENTS" to owned("USER_TAB_COMMENTS"), "ALL_COL_COMMENTS" to owned("USER_COL_COMMENTS"),
            "ALL_VIEWS" to owned("USER_VIEWS"),
            "ALL_CONSTRAINTS" to "SELECT * FROM USER_CONSTRAINTS", "DBA_CONSTRAINTS" to "SELECT * FROM USER_CONSTRAINTS",
            "ALL_CONS_COLUMNS" to "SELECT * FROM USER_CONS_COLUMNS",
            "ALL_INDEXES" to owned("USER_INDEXES"), "IND" to "SELECT * FROM USER_INDEXES",
            "ALL_IND_COLUMNS" to "SELECT '$OWNER' AS INDEX_OWNER, INDEX_NAME, '$OWNER' AS TABLE_OWNER, TABLE_NAME, COLUMN_NAME, COLUMN_POSITION, " +
                "COLUMN_LENGTH, CHAR_LENGTH, DESCEND, COLLATED_COLUMN_ID FROM USER_IND_COLUMNS",
            "ALL_SEQUENCES" to "SELECT '$OWNER' AS SEQUENCE_OWNER, t.* FROM USER_SEQUENCES t", "SEQ" to "SELECT * FROM USER_SEQUENCES",
            "ALL_OBJECTS" to owned("USER_OBJECTS"), "DBA_OBJECTS" to owned("USER_OBJECTS"), "OBJ" to "SELECT * FROM USER_OBJECTS",
            "ALL_TRIGGERS" to owned("USER_TRIGGERS"), "ALL_PROCEDURES" to owned("USER_PROCEDURES"),
            "ALL_SOURCE" to owned("USER_SOURCE"), "ALL_ERRORS" to owned("USER_ERRORS"),
            "ALL_TYPES" to owned("USER_TYPES"), "ALL_TYPE_ATTRS" to owned("USER_TYPE_ATTRS"), "ALL_COLL_TYPES" to owned("USER_COLL_TYPES"),
            "CAT" to "SELECT * FROM USER_CATALOG", "DICT" to "SELECT * FROM DICTIONARY",
        )
    }

    /** The USER_ table a word reads (ALL_TABLES → USER_TABLES, COLS → USER_TAB_COLUMNS). */
    private fun baseOf(word: String): String? {
        if (base.any { it.name == word }) return word
        val body = derived.firstOrNull { it.first == word }?.second ?: return null
        return base.firstOrNull { b -> Regex("\\b" + Regex.escape(b.name) + "\\b").containsMatchIn(body) }?.name
    }

    private fun q(name: String) = "\"$name\""
    private fun tryExec(sql: String) = try { s.conn.execute(sql) } catch (_: Exception) { 0 }

    fun create() {
        // what SQLite doesn't keep: when each object was created, and COMMENT ON
        tryExec("CREATE TABLE IF NOT EXISTS sqlab_ddl_times (id INTEGER PRIMARY KEY, name TEXT COLLATE NOCASE, type TEXT, created TEXT, last_ddl TEXT, UNIQUE (name, type))")
        tryExec("CREATE TABLE IF NOT EXISTS sqlab_comments (table_name TEXT COLLATE NOCASE, column_name TEXT COLLATE NOCASE, comments TEXT, PRIMARY KEY (table_name, column_name))")
        for (b in base) {
            tryExec("DROP VIEW IF EXISTS temp.${q(b.name)}")
            tryExec("DROP TABLE IF EXISTS temp.${q(b.name)}")
            tryExec("CREATE TEMP TABLE ${q(b.name)} (${b.columns.joinToString { c -> q(c.substringBefore(' ')) + " " + c.substringAfter(' ') }})")
        }
        for ((name, body) in derived) {
            tryExec("DROP VIEW IF EXISTS temp.${q(name)}")
            tryExec("CREATE TEMP VIEW ${q(name)} AS $body")
        }
        unshadow()
    }

    /** A table of the user's named like a dictionary view (CAT, TAB, SEQ…) wins over the view, as in Oracle. */
    fun unshadow() {
        val mine = try {
            s.conn.query("SELECT upper(name) FROM main.sqlite_master WHERE type IN ('table', 'view')").rows.map { it[0].toString() }.toSet()
        } catch (_: Exception) { return }
        for (name in base.map { it.name } + derived.map { it.first }) if (name in mine) {
            tryExec("DROP VIEW IF EXISTS temp.${q(name)}")
            tryExec("DROP TABLE IF EXISTS temp.${q(name)}")
        }
    }

    /** Fills the dictionary tables a statement reads. */
    fun refresh(sig: List<Tok>) {
        val needed = sig.filter { it.type == TokType.WORD || it.type == TokType.QIDENT }
            .mapNotNull { baseOf(it.text.trim('"').uppercase()) }.toSet()
        if (needed.isEmpty()) return
        cache.clear()
        for (b in base) if (b.name in needed) {
            // a user's own table of that name may have replaced it
            val exists = try { s.conn.query("SELECT 1 FROM temp.sqlite_master WHERE name = ?", listOf(b.name)).rows.isNotEmpty() } catch (_: Exception) { false }
            if (!exists) continue
            s.conn.execute("DELETE FROM temp.${q(b.name)}")
            val sql = "INSERT INTO temp.${q(b.name)} VALUES (${b.columns.joinToString { "?" }})"
            for (row in b.fill()) s.conn.execute(sql, row)
        }
    }

    // ------------------------------------------------------------------ creation times

    private class Times(val id: Long, val created: String?, val lastDdl: String?)

    private val now = "strftime('%Y-%m-%d %H:%M:%S', 'now', 'localtime')"

    /** OBJECT_ID, CREATED and LAST_DDL_TIME of an object; objects made before SQLab kept times get an id only. */
    private fun times(name: String, type: String): Times {
        val key = name.uppercase() to type
        cache[key]?.let { return it }
        var r = s.conn.query("SELECT id, created, last_ddl FROM sqlab_ddl_times WHERE name = ? AND type = ?", listOf(name, type)).rows.firstOrNull()
        if (r == null) {
            tryExec("INSERT OR IGNORE INTO sqlab_ddl_times (name, type) VALUES ('${name.uppercase().replace("'", "''")}', '$type')")
            r = s.conn.query("SELECT id, created, last_ddl FROM sqlab_ddl_times WHERE name = ? AND type = ?", listOf(name, type)).rows.firstOrNull()
        }
        return Times(10000 + (r?.get(0)?.toLongOrZero() ?: 0L), r?.get(1)?.toString(), r?.get(2)?.toString()).also { cache[key] = it }
    }
    private val cache = HashMap<Pair<String, String>, Times>()

    private fun firstCreated(): String? = try {
        s.conn.query("SELECT min(created) FROM sqlab_ddl_times").single()?.toString()
    } catch (_: Exception) { null }

    /** After a successful CREATE, ALTER, DROP, RENAME or TRUNCATE: keeps CREATED and LAST_DDL_TIME up to date. */
    fun recordDdl(sig: List<Tok>) {
        val w0 = sig.firstOrNull()?.upper ?: return
        try {
            when (w0) {
                "CREATE" -> {
                    var i = 1
                    if (sig.getOrNull(i)?.isWord("OR") == true) i += 2
                    while (sig.getOrNull(i)?.isWord("EDITIONABLE", "NONEDITIONABLE", "FORCE", "NOFORCE", "GLOBAL", "PRIVATE", "TEMPORARY", "UNIQUE", "BITMAP", "PUBLIC") == true) i++
                    val kind = sig.getOrNull(i)?.upper ?: return
                    if (sig.getOrNull(i + 1)?.isWord("BODY") == true) return
                    var k = i + 1
                    if (sig.getOrNull(k)?.isWord("IF") == true) k += 3
                    var name = sig.getOrNull(k)?.text?.trim('"') ?: return
                    if (sig.getOrNull(k + 1)?.isOp(".") == true) name = sig.getOrNull(k + 2)?.text?.trim('"') ?: return
                    val type = objectType(kind) ?: return
                    s.conn.execute("INSERT INTO sqlab_ddl_times (name, type, created, last_ddl) VALUES (?, ?, $now, $now) " +
                        "ON CONFLICT (name, type) DO UPDATE SET last_ddl = $now, created = coalesce(created, $now)", listOf(name.uppercase(), type))
                }
                "ALTER", "TRUNCATE" -> {
                    val type = objectType(sig.getOrNull(1)?.upper ?: return) ?: return
                    val name = sig.getOrNull(2)?.text?.trim('"') ?: return
                    s.conn.execute("UPDATE sqlab_ddl_times SET last_ddl = $now WHERE name = ? AND type = ?", listOf(name, type))
                    if (w0 == "ALTER" && sig.getOrNull(3)?.isWord("RENAME") == true && sig.getOrNull(4)?.isWord("TO") == true)
                        rename(name, sig.getOrNull(5)?.text?.trim('"') ?: return)
                }
                "DROP" -> {
                    val type = objectType(sig.getOrNull(1)?.upper ?: return) ?: return
                    var k = 2
                    if (sig.getOrNull(k)?.isWord("IF") == true) k += 2
                    val name = sig.getOrNull(k)?.text?.trim('"') ?: return
                    s.conn.execute("DELETE FROM sqlab_ddl_times WHERE name = ? AND type = ?", listOf(name, type))
                    if (type == "TABLE" || type == "VIEW") s.conn.execute("DELETE FROM sqlab_comments WHERE table_name = ?", listOf(name))
                }
                "RENAME" -> rename(sig.getOrNull(1)?.text?.trim('"') ?: return, sig.getOrNull(3)?.text?.trim('"') ?: return)
            }
        } catch (_: Exception) {}
        unshadow()
    }

    private fun rename(from: String, to: String) {
        s.conn.execute("UPDATE sqlab_ddl_times SET name = ?, last_ddl = $now WHERE name = ? AND type IN ('TABLE', 'VIEW')", listOf(to.uppercase(), from))
        s.conn.execute("UPDATE sqlab_comments SET table_name = ? WHERE table_name = ?", listOf(to.uppercase(), from))
    }

    private fun objectType(kind: String) = when (kind) {
        "TABLE", "VIEW", "SEQUENCE", "INDEX", "TYPE", "PROCEDURE", "FUNCTION", "TRIGGER", "SYNONYM", "PACKAGE" -> kind
        else -> null
    }

    // ------------------------------------------------------------------ COMMENT ON

    /** COMMENT ON TABLE t IS '…' and COMMENT ON COLUMN t.c IS '…'; an empty comment removes it, as in Oracle. */
    fun comment(sig: List<Tok>): SqlOutcome {
        if (sig.getOrNull(1)?.isWord("ON") != true) throw OraException(905, "missing keyword", "COMMENT ON TABLE t IS 'text' or COMMENT ON COLUMN t.col IS 'text'")
        val what = sig.getOrNull(2)?.upper
        val isIdx = sig.indexOfFirst { it.isWord("IS") }
        val text = sig.getOrNull(isIdx + 1)?.takeIf { it.type == TokType.STRING }?.text?.let { it.substring(1, it.length - 1).replace("''", "'") }
            ?: throw OraException(905, "missing keyword", "The comment comes after IS, in single quotes: COMMENT ON TABLE client IS 'Les clients';")
        val target = sig.subList(3, isIdx).map { it.text.trim('"') }.filter { it != "." }
        val (table, column) = when (what) {
            "TABLE" -> (target.lastOrNull() ?: "") to ""
            "COLUMN" -> {
                if (target.size < 2) throw OraException(904, "invalid identifier", "Name the column with its table: COMMENT ON COLUMN client.nom IS '…';")
                target[target.size - 2] to target.last()
            }
            else -> throw OraException(905, "missing keyword", "COMMENT ON TABLE … or COMMENT ON COLUMN …")
        }
        val cols = s.columnsOf(table) ?: throw OraException(942, "table or view does not exist", "There's no table or view called ${table.uppercase()}.")
        if (column.isNotEmpty() && cols.none { it.equals(column, true) })
            throw OraException(904, "\"${column.uppercase()}\": invalid identifier", "${table.uppercase()} has no column ${column.uppercase()}.")
        if (text.isEmpty()) s.conn.execute("DELETE FROM sqlab_comments WHERE table_name = ? AND column_name = ?", listOf(table.uppercase(), column.uppercase()))
        else s.conn.execute("INSERT OR REPLACE INTO sqlab_comments (table_name, column_name, comments) VALUES (?, ?, ?)", listOf(table.uppercase(), column.uppercase(), text))
        return SqlOutcome(message = "Comment created.")
    }

    private fun comment(table: String, column: String): String? =
        s.conn.query("SELECT comments FROM sqlab_comments WHERE table_name = ? AND column_name = ?", listOf(table, column)).rows.firstOrNull()?.get(0)?.toString()

    // ------------------------------------------------------------------ rows

    /** The user's tables and views: (NAME, TABLE or VIEW). */
    private fun relations(): List<Pair<String, String>> =
        s.conn.query("SELECT upper(name), upper(type) FROM main.sqlite_master WHERE type IN ('table', 'view') AND substr(name, 1, 6) <> 'sqlab_' " +
            "AND name NOT IN ('dual', 'sqlite_sequence') AND substr(name, 1, 7) <> 'sqlite_' ORDER BY type, name").rows.map { it[0].toString() to it[1].toString() }

    private fun columnsOf(table: String): List<String> = s.conn.query("SELECT name FROM pragma_table_info(?)", listOf(table)).rows.map { it[0].toString() }
    private fun typeOf(table: String, column: String): String =
        s.conn.query("SELECT type FROM pragma_table_info(?) WHERE name = ? COLLATE NOCASE", listOf(table, column)).rows.firstOrNull()?.get(0)?.toString() ?: ""

    private fun lastAnalyzed() = s.conn.query("SELECT $now").single()?.toString()

    private fun tables(): List<List<Any?>> {
        val analyzed = lastAnalyzed()
        return relations().filter { it.second == "TABLE" }.map { (t, _) ->
            val cols = columnsOf(t)
            val stats = s.conn.query("SELECT COUNT(*), AVG(${cols.joinToString(" + ") { "coalesce(length(${s.quoteIdent(it)}), 0)" }.ifEmpty { "0" }}) FROM ${s.quoteIdent(t)}").rows[0]
            val rows = stats[0].toLongOrZero()
            val avg = if (rows == 0L) 0L else ((stats[1] as? Number)?.toDouble() ?: 0.0).toLong() + cols.size + 3
            val blocks = if (rows == 0L) 0L else maxOf(1L, (rows * avg + 8191) / 8192 + 4)
            listOf(t, "USERS", null, null, "VALID", 10L, null, 1L, 255L, 65536L, 1048576L, 1L, 2147483645L, null, null, null, "YES", "N",
                rows, blocks, 0L, 0L, 0L, avg, 0L, 0L, "         1", "         1", "    N", "ENABLED", rows, analyzed, "NO", null, "N", "N", "NO",
                "DEFAULT", "DEFAULT", "DEFAULT", "DISABLED", "YES", "NO", null, "DISABLED", "YES", null, "DISABLED", "DISABLED", null, "NO", "NO", "YES", "DEFAULT")
        }
    }

    /** Oracle's view of a declared type: DATA_TYPE, DATA_LENGTH, DATA_PRECISION, DATA_SCALE, CHAR_LENGTH, CHAR_USED. */
    private class OracleType(
        val dataType: String, val length: Long?, val precision: Long?, val scale: Long?,
        val charLength: Long?, val charUsed: String?, val charset: String?, val userType: Boolean = false,
    ) {
        val isNumber get() = dataType == "NUMBER" || dataType == "FLOAT"
    }

    private fun oracleType(declared: String): OracleType {
        val t = declared.trim().uppercase()
        val baseName = t.substringBefore('(').trim().replace(Regex("\\s+"), " ")
        val inner = t.substringAfter('(', "").substringBefore(')')
        val args = inner.split(',').mapNotNull { Regex("-?\\d+").find(it)?.value?.toLongOrNull() }
        val charSemantics = inner.contains("CHAR")
        fun text(type: String, size: Long, national: Boolean) = OracleType(type, if (national) size * 2 else size, null, null, size,
            if (national || charSemantics) "C" else "B", if (national) "NCHAR_CS" else "CHAR_CS")
        return when (baseName) {
            "VARCHAR2", "VARCHAR" -> text("VARCHAR2", args.firstOrNull() ?: 1, false)
            "NVARCHAR2" -> text("NVARCHAR2", args.firstOrNull() ?: 1, true)
            "CHAR" -> text("CHAR", args.firstOrNull() ?: 1, false)
            "NCHAR" -> text("NCHAR", args.firstOrNull() ?: 1, true)
            "NUMBER", "NUMERIC", "DECIMAL", "DEC" -> OracleType("NUMBER", 22, args.getOrNull(0), if (args.isNotEmpty()) args.getOrElse(1) { 0 } else null, 0, null, null)
            "INTEGER", "INT", "SMALLINT" -> OracleType("NUMBER", 22, null, 0, 0, null, null)
            "FLOAT" -> OracleType("FLOAT", 22, args.firstOrNull() ?: 126, null, 0, null, null)
            "REAL" -> OracleType("FLOAT", 22, 63, null, 0, null, null)
            "DOUBLE PRECISION", "DOUBLE" -> OracleType("FLOAT", 22, 126, null, 0, null, null)
            "BINARY_FLOAT" -> OracleType("BINARY_FLOAT", 4, null, null, 0, null, null)
            "BINARY_DOUBLE" -> OracleType("BINARY_DOUBLE", 8, null, null, 0, null, null)
            "DATE" -> OracleType("DATE", 7, null, null, 0, null, null)
            "CLOB" -> OracleType("CLOB", 4000, null, null, 0, null, "CHAR_CS")
            "NCLOB" -> OracleType("NCLOB", 4000, null, null, 0, null, "NCHAR_CS")
            "BLOB" -> OracleType("BLOB", 4000, null, null, 0, null, null)
            "RAW" -> OracleType("RAW", args.firstOrNull() ?: 1, null, null, 0, null, null)
            "LONG" -> OracleType("LONG", 0, null, null, 0, null, "CHAR_CS")
            "ROWID" -> OracleType("ROWID", 10, null, null, 0, null, null)
            "BOOLEAN" -> OracleType("BOOLEAN", 1, null, null, 0, null, null)
            "" -> OracleType("UNDEFINED", null, null, null, 0, null, null)
            else -> when {
                baseName.startsWith("TIMESTAMP") -> {
                    val p = args.firstOrNull() ?: 6
                    val zone = t.substringAfter(')', t.removePrefix("TIMESTAMP")).trim()
                    OracleType("TIMESTAMP($p)" + (if (zone.isNotEmpty()) " $zone" else ""), if (zone.contains("TIME ZONE") && !zone.contains("LOCAL")) 13 else 11, null, p, 0, null, null)
                }
                baseName.startsWith("INTERVAL") -> OracleType(t, 11, null, null, 0, null, null)
                s.types.get(baseName) != null -> OracleType(baseName, null, null, null, 0, null, null, userType = true)
                else -> OracleType(baseName, null, null, null, 0, null, null)
            }
        }
    }

    private fun columns(): List<List<Any?>> {
        val analyzed = lastAnalyzed()
        return relations().flatMap { (t, kind) ->
            val info = s.conn.query("SELECT name, type, \"notnull\", dflt_value, pk, cid FROM pragma_table_info(?)", listOf(t)).rows
            val isTable = kind == "TABLE"
            val count = if (isTable) s.conn.query("SELECT COUNT(*) FROM ${s.quoteIdent(t)}").single().toLongOrZero() else 0L
            info.map { c ->
                val name = c[0].toString()
                val o = oracleType(c[1]?.toString() ?: "")
                val nullable = if (c[2].toLongOrZero() == 1L || c[4].toLongOrZero() > 0) "N" else "Y"
                // the default as written in Oracle (SQLab stores SYSDATE as SQLite's datetime)
                val dflt = c[3]?.toString()?.replace(Regex("\\(?datetime\\('now',\\s*'localtime'\\)\\)?"), "SYSDATE")
                var distinct: Long? = null; var nulls: Long? = null; var avgLen: Long? = null
                if (isTable && !o.userType) {
                    val st = s.conn.query("SELECT COUNT(DISTINCT ${s.quoteIdent(name)}), SUM(${s.quoteIdent(name)} IS NULL), AVG(length(${s.quoteIdent(name)})) FROM ${s.quoteIdent(t)}").rows[0]
                    distinct = st[0].toLongOrZero(); nulls = st[1]?.toLongOrZero() ?: 0L
                    avgLen = if (count == 0L) 0L else ((st[2] as? Number)?.toDouble() ?: 0.0).toLong() + 1
                }
                listOf(t, name.uppercase(), o.dataType, null, if (o.userType) OWNER else null,
                    o.length ?: (if (o.userType) 1L else null), o.precision, o.scale, nullable, c[5].toLongOrZero() + 1, dflt?.length?.toLong(), dflt,
                    distinct, null, null, distinct?.let { if (it == 0L) 0L else 1.0 / it }, nulls, if (isTable) 1L else null, if (isTable) analyzed else null,
                    if (isTable) count else null, o.charset, if (o.charUsed != null) o.charLength else null, if (isTable) "YES" else null,
                    if (isTable) "NO" else null, avgLen, o.charLength ?: 0L, o.charUsed, "NO", "NO", if (isTable) "NONE" else null)
            }
        }
    }

    private fun viewsRows(): List<List<Any?>> =
        s.conn.query("SELECT upper(m.name), coalesce(v.source, m.sql) FROM main.sqlite_master m LEFT JOIN sqlab_view_src v ON v.name = m.name " +
            "WHERE m.type = 'view' ORDER BY m.name").rows.map { r ->
            // Oracle keeps the query, after AS
            val src = r[1]?.toString() ?: ""
            val toks = Lexer.significant(src)
            val asIdx = toks.indexOfFirst { it.isWord("AS") }
            val text = if (asIdx >= 0 && asIdx + 1 < toks.size) src.substring(toks[asIdx + 1].start).trim().removeSuffix(";").trim() else src
            listOf(r[0], text.length.toLong(), text, text, null, null, null, null, null, null, null, "N", "N")
        }

    // ---- constraints, read back from each table's CREATE TABLE text

    private class Cons(val name: String, val type: String, val table: String, val cols: List<String>, val condition: String?, val userNamed: Boolean,
                       val refTable: String? = null, val refCols: List<String> = emptyList(), val deleteRule: String? = null)

    /** Unnamed constraints get SYS_C names, like Oracle; the numbers stay the same from one query to the next. */
    private fun constraints(): List<Cons> {
        val all = ArrayList<Cons>()
        var sys = 0
        fun sysName() = "SYS_C" + (8000 + ++sys).toString().padStart(6, '0')
        for (t in s.userTables()) {
            val ddl = s.conn.query("SELECT sql FROM main.sqlite_master WHERE type = 'table' AND name = ?", listOf(t)).single()?.toString() ?: continue
            val info = Ddl.parseCreateTable(Lexer.significant(ddl)) ?: continue
            val table = t.uppercase()
            fun add(name: String?, type: String, cols: List<String>, cond: String?, ref: String? = null, refCols: List<String> = emptyList(), rule: String? = null) {
                all += Cons(name ?: sysName(), type, table, cols, cond, name != null, ref, refCols, rule)
            }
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
                            w.isWord("NOT") && r.getOrNull(k + 1)?.isWord("NULL") == true -> { add(name, "C", listOf(c), "\"$c\" IS NOT NULL"); k += 2 }
                            w.isWord("PRIMARY") -> { add(name, "P", listOf(c), null); k += 2 }
                            w.isWord("UNIQUE") -> { add(name, "U", listOf(c), null); k++ }
                            w.isWord("CHECK") && r.getOrNull(k + 1)?.isOp("(") == true -> {
                                val (_, close) = Ddl.splitElements(r, k + 1)
                                add(name, "C", listOf(c), Ddl.join(r.subList(k + 2, close))); k = close + 1
                            }
                            w.isWord("REFERENCES") -> {
                                val ref = r.getOrNull(k + 1)?.text?.trim('"')?.uppercase() ?: ""
                                k += 2
                                var refCols = emptyList<String>()
                                if (r.getOrNull(k)?.isOp("(") == true) { val (els, close) = Ddl.splitElements(r, k); refCols = els.map { it.first().text.trim('"').uppercase() }; k = close + 1 }
                                add(name, "R", listOf(c), null, ref, refCols, onDelete(r, k))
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
                    head.isWord("PRIMARY") -> add(name, "P", colsAt(k + 2).first, null)
                    head.isWord("UNIQUE") -> add(name, "U", colsAt(k + 1).first, null)
                    head.isWord("CHECK") -> {
                        val (_, close) = Ddl.splitElements(el, k + 1)
                        val cond = el.subList(k + 2, close)
                        add(name, "C", cond.filter { it.type == TokType.WORD && it.upper in columnsOf(t).map { c -> c.uppercase() } }.map { it.upper }.distinct(), Ddl.join(cond))
                    }
                    head.isWord("FOREIGN") -> {
                        val (cols, after) = colsAt(k + 2)
                        val ref = el.getOrNull(after + 1)?.text?.trim('"')?.uppercase() ?: ""
                        val (refCols, after2) = colsAt(after + 2)
                        add(name, "R", cols, null, ref, refCols, onDelete(el, after2))
                    }
                }
            }
        }
        return all
    }

    private fun onDelete(t: List<Tok>, at: Int): String? {
        if (t.getOrNull(at)?.isWord("ON") != true || t.getOrNull(at + 1)?.isWord("DELETE") != true) return null
        return when {
            t.getOrNull(at + 2)?.isWord("CASCADE") == true -> "CASCADE"
            t.getOrNull(at + 2)?.isWord("SET") == true -> "SET NULL"
            else -> null
        }
    }

    private fun constraintRows(): List<List<Any?>> {
        val all = constraints()
        return all.map { c ->
            // R_CONSTRAINT_NAME: the referenced table's primary key, or the unique key on those columns
            val target = c.refTable?.let { rt ->
                all.firstOrNull { it.table == rt && it.type == "U" && c.refCols.isNotEmpty() && it.cols == c.refCols }
                    ?: all.firstOrNull { it.table == rt && it.type == "P" }
            }
            val keyIndex = if (c.type == "P" || c.type == "U") c.name else null
            listOf(OWNER, c.name, c.type, c.table, c.condition, c.condition, if (c.refTable != null) OWNER else null, target?.name,
                if (c.type == "R") (c.deleteRule ?: "NO ACTION") else null, "ENABLED", "NOT DEFERRABLE", "IMMEDIATE", "VALIDATED",
                if (c.userNamed) "USER NAME" else "GENERATED NAME", null, null, times(c.table, "TABLE").lastDdl,
                if (keyIndex != null) OWNER else null, keyIndex, null, null)
        }
    }

    // ---- indexes: CREATE INDEX ones, and the ones Oracle makes for each PRIMARY KEY and UNIQUE constraint

    private class Index(val name: String, val table: String, val cols: List<String>, val unique: Boolean, val generated: Boolean)

    private fun indexes(): List<Index> {
        val made = s.conn.query("SELECT name, tbl_name FROM main.sqlite_master WHERE type = 'index' AND sql IS NOT NULL AND substr(name, 1, 6) <> 'sqlab_' ORDER BY name").rows.map { r ->
            val name = r[0].toString()
            val unique = s.conn.query("SELECT \"unique\" FROM pragma_index_list(?) WHERE name = ?", listOf(r[1].toString(), name)).single().toLongOrZero() == 1L
            val cols = s.conn.query("SELECT name FROM pragma_index_info(?) ORDER BY seqno", listOf(name)).rows.map { it[0]?.toString()?.uppercase() ?: "" }
            Index(name.uppercase(), r[1].toString().uppercase(), cols, unique, false)
        }
        val keys = constraints().filter { it.type == "P" || it.type == "U" }.map { Index(it.name, it.table, it.cols, true, !it.userNamed) }
        return keys + made
    }

    private fun indexRows(): List<List<Any?>> {
        val analyzed = lastAnalyzed()
        return indexes().map { ix ->
            val rows = try { s.conn.query("SELECT COUNT(*) FROM ${s.quoteIdent(ix.table)}").single().toLongOrZero() } catch (_: Exception) { 0L }
            val distinct = try {
                s.conn.query("SELECT COUNT(*) FROM (SELECT DISTINCT ${ix.cols.joinToString { s.quoteIdent(it) }} FROM ${s.quoteIdent(ix.table)})").single().toLongOrZero()
            } catch (_: Exception) { rows }
            listOf(ix.name, "NORMAL", OWNER, ix.table, "TABLE", if (ix.unique) "UNIQUE" else "NONUNIQUE", "DISABLED", null, "USERS", 2L, 255L,
                65536L, 1048576L, 1L, 2147483645L, null, null, null, null, null, 10L, "YES", 0L, if (rows == 0L) 0L else 1L, distinct,
                if (distinct == 0L) 0L else 1L, if (distinct == 0L) 0L else 1L, if (rows == 0L) 0L else 1L, "VALID", rows, rows, analyzed, "1", "1",
                "NO", "N", if (ix.generated) "Y" else "N", "N", "DEFAULT", "VISIBLE")
        }
    }

    // ---- objects

    private fun objectRows(): List<List<Any?>> {
        val out = ArrayList<List<Any?>>()
        fun add(name: String, type: String, status: String = "VALID", namespace: Long = 1L, editionable: String? = null, dataObject: Boolean = false,
                generated: String = "N", madeWith: String? = null) {
            // a key's index is made with its table
            val t = times(name, type).let { own -> madeWith?.let { tb -> times(tb, "TABLE").let { Times(own.id, it.created, it.lastDdl) } } ?: own }
            val ts = t.lastDdl?.replaceFirst(' ', ':')
            out += listOf(name, null, t.id, if (dataObject) t.id else null, type, t.created, t.lastDdl, ts, status, "N", generated, "N",
                namespace, null, "NONE", editionable, "N")
        }
        for ((name, kind) in relations()) add(name, kind, editionable = if (kind == "VIEW") "Y" else null, dataObject = kind == "TABLE")
        val keyIndexes = constraints().filter { it.type == "P" || it.type == "U" }.map { it.name }.toSet()
        for (ix in indexes()) add(ix.name, "INDEX", namespace = 4L, dataObject = true, generated = if (ix.generated) "Y" else "N",
            madeWith = if (ix.name in keyIndexes) ix.table else null)
        s.conn.query("SELECT upper(name) FROM sqlab_sequences ORDER BY name").rows.forEach { add(it[0].toString(), "SEQUENCE") }
        s.conn.query("SELECT upper(name), type, status FROM sqlab_objects ORDER BY type, name").rows.forEach { r ->
            val type = r[1].toString()
            val status = r[2]?.toString()?.let { if (it == "ENABLED" || it == "DISABLED") "VALID" else it } ?: "VALID"
            // a package body is kept under "NAME BODY"; Oracle lists it under the package's name
            add(r[0].toString().removeSuffix(" BODY"), type, status, namespace = if (type == "TRIGGER") 3L else if (type == "PACKAGE BODY") 2L else 1L, editionable = "Y")
        }
        s.types.all().values.forEach { add(it.name, "TYPE", editionable = "Y") }
        return out
    }

    // ---- triggers, read back from their source

    private fun triggerRows(): List<List<Any?>> =
        s.conn.query("SELECT upper(name), upper(table_name), status, source FROM sqlab_objects WHERE type = 'TRIGGER' ORDER BY name").rows.map { r ->
            val src = r[3]?.toString() ?: ""
            val toks = Lexer.significant(src)
            val body = toks.indexOfFirst { it.isWord("DECLARE", "BEGIN") }.let { if (it < 0) toks.size else it }
            val head = toks.subList(0, body)
            val timing = when {
                head.any { it.isWord("INSTEAD") } -> "INSTEAD OF"
                head.any { it.isWord("AFTER") } -> "AFTER"
                else -> "BEFORE"
            }
            val forEachRow = head.indices.any { head[it].isWord("FOR") && head.getOrNull(it + 1)?.isWord("EACH") == true }
            val on = head.indexOfFirst { it.isWord("ON") }
            // the events sit between BEFORE / AFTER / INSTEAD OF and ON
            val evStart = head.indexOfFirst { it.isWord("BEFORE", "AFTER", "INSTEAD") } + 1
            val evEnd = if (on >= evStart) on else head.size
            val events = head.subList(evStart, evEnd).filter { it.isWord("INSERT", "UPDATE", "DELETE") }.joinToString(" OR ") { it.upper }
            val ofIdx = (evStart until evEnd).firstOrNull { head[it].isWord("OF") && head.getOrNull(it - 1)?.isWord("UPDATE") == true } ?: -1
            val columnName = if (ofIdx in 0 until on) head.subList(ofIdx + 1, on).filter { it.type == TokType.WORD }.joinToString(", ") { it.upper } else null
            val whenIdx = head.indexOfFirst { it.isWord("WHEN") }
            val whenClause = if (whenIdx >= 0 && head.getOrNull(whenIdx + 1)?.isOp("(") == true) {
                val (_, close) = Ddl.splitElements(head, whenIdx + 1)
                Ddl.join(head.subList(whenIdx + 2, close))
            } else null
            val nameIdx = head.indexOfFirst { it.isWord("TRIGGER") } + 1
            val descEnd = if (whenIdx >= 0) whenIdx else head.size
            val description = if (nameIdx in 1 until descEnd) src.substring(head[nameIdx].start, head[descEnd - 1].end).trim() + "\n" else null
            val bodyText = if (body < toks.size) src.substring(toks[body].start).trim().removeSuffix("/").trim() else ""
            val type = if (timing == "INSTEAD OF") "INSTEAD OF" else "$timing ${if (forEachRow) "EACH ROW" else "STATEMENT"}"
            val status = if (r[2]?.toString() == "DISABLED") "DISABLED" else "ENABLED"
            listOf(r[0], type, events, OWNER, "TABLE", r[1], columnName, "REFERENCING NEW AS NEW OLD AS OLD", whenClause, status, description,
                "PL/SQL     ", bodyText, "NO",
                if (timing == "BEFORE" && !forEachRow) "YES" else "NO", if (timing == "BEFORE" && forEachRow) "YES" else "NO",
                if (timing == "AFTER" && forEachRow) "YES" else "NO", if (timing == "AFTER" && !forEachRow) "YES" else "NO",
                if (timing == "INSTEAD OF") "YES" else "NO", "YES", "NO")
        }

    private fun sourceRows(): List<List<Any?>> {
        val out = ArrayList<List<Any?>>()
        val stored = s.conn.query("SELECT upper(name), type, source FROM sqlab_objects ORDER BY name").rows.map { listOf(it[0].toString().removeSuffix(" BODY"), it[1], it[2]) } +
            s.types.all().values.map { listOf(it.name, "TYPE", it.source) } +
            s.types.all().values.filter { it.body != null }.map { listOf(it.name, "TYPE BODY", it.body) }
        for (r in stored) {
            // Oracle keeps the source from PROCEDURE / FUNCTION / TRIGGER / TYPE on, without CREATE OR REPLACE
            val src = r[2]?.toString().orEmpty().trimStart()
                .replaceFirst(Regex("^CREATE\\s+(OR\\s+REPLACE\\s+)?((NON)?EDITIONABLE\\s+)?", RegexOption.IGNORE_CASE), "")
                .trimEnd().removeSuffix("/").trimEnd()
            src.lines().forEachIndexed { k, line -> out += listOf(r[0], r[1], k + 1L, line, 0L) }
        }
        return out
    }
}
