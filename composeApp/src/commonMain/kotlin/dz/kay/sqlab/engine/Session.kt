package dz.kay.sqlab.engine

import dz.kay.sqlab.plsql.PlsqlRuntime
import kotlin.time.TimeSource

enum class LogKind { MESSAGE, OUTPUT, ERROR, WARNING, INFO }

/** One line of the Script Output panel. [line] is the line in the whole script (1-based). */
data class LogLine(val kind: LogKind, val text: String, val line: Int? = null, val hint: String = "")

/** A result grid. */
data class Grid(
    val title: String,
    val line: Int,
    val columns: List<String>,
    val rows: List<List<Any?>>,
    val totalRows: Int,
    val millis: Long,
)

data class RunResult(val grids: List<Grid>, val log: List<LogLine>, val errorLines: List<Int>) {
    val hasErrors get() = errorLines.isNotEmpty()
}

/** Result of one SQL statement executed by the engine (also used by PL/SQL). */
data class SqlOutcome(val rows: RowSet? = null, val changed: Int = 0, val message: String = "")

/**
 * A working session on one database. Runs scripts (SQL, SQL*Plus commands, PL/SQL)
 * with Oracle behavior emulated on SQLite.
 */
class Session(val conn: SqlConnection) : SqlContext {
    var strict = true
    var maxGridRows = 5000
    var serverOutput = false
        private set
    /** SQL*Plus BREAK ON: columns whose repeated values are left blank, and the blank lines after each change. */
    private var breaks: List<Pair<String, Int>> = emptyList()

    private val columnCache = HashMap<String, List<String>?>()
    private val translator = SqlTranslator(this)
    val types = ObjectTypes(this)
    val dictionary = Dictionary(this)
    val checks = OracleChecks(columnsOf = { columnsOf(it) }, tables = { userTables() }, userTypes = { types.all().keys })
    val plsql = PlsqlRuntime(this)

    /** Lines added by DBMS_OUTPUT during the current run. */
    internal val dbmsBuffer = ArrayList<String>()
    private var dbmsLine = StringBuilder()

    init {
        setup()
    }

    // ------------------------------------------------------------------ setup

    /** SQLite settings Oracle behaviour relies on; a connection that reopens the file (sql.js) applies them again. */
    fun applyPragmas() {
        tryExec("PRAGMA foreign_keys = ON")
        tryExec("PRAGMA case_sensitive_like = ON")
        tryExec("PRAGMA legacy_alter_table = OFF")
    }

    private fun setup() {
        applyPragmas()
        conn.execute("CREATE TABLE IF NOT EXISTS sqlab_sequences (name TEXT PRIMARY KEY COLLATE NOCASE, next_value INTEGER, increment INTEGER, curr INTEGER)")
        conn.execute("CREATE TABLE IF NOT EXISTS sqlab_objects (name TEXT PRIMARY KEY COLLATE NOCASE, type TEXT, table_name TEXT, source TEXT, status TEXT, errors TEXT)")
        // views as the user wrote them (SQLite only keeps the translated version)
        conn.execute("CREATE TABLE IF NOT EXISTS sqlab_view_src (name TEXT PRIMARY KEY COLLATE NOCASE, source TEXT)")
        // CREATE TYPE: object types and collections (see ObjectTypes)
        conn.execute("CREATE TABLE IF NOT EXISTS sqlab_types (name TEXT PRIMARY KEY COLLATE NOCASE, kind TEXT, attrs TEXT, elem TEXT, lim INTEGER, source TEXT)")
        // a subtype (UNDER), NOT FINAL / NOT INSTANTIABLE, and the type body with the methods' code
        for (c in listOf("super", "opts", "body")) tryExec("ALTER TABLE sqlab_types ADD COLUMN $c TEXT")
        // an object table's row that holds a subtype: its real type and the attributes the table has no column for
        conn.execute("CREATE TABLE IF NOT EXISTS sqlab_row_types (tbl TEXT COLLATE NOCASE, row_id INTEGER, extra TEXT, PRIMARY KEY (tbl, row_id))")
        // CREATE TABLE t OF type: object tables, whose rows a REF can point to
        conn.execute("CREATE TABLE IF NOT EXISTS sqlab_object_tables (name TEXT PRIMARY KEY COLLATE NOCASE, type TEXT)")
        // before 1.3 a CREATE TYPE was stored as a broken PL/SQL object
        tryExec("DELETE FROM sqlab_objects WHERE type = 'TYPE'")
        conn.execute("CREATE TABLE IF NOT EXISTS dual (dummy VARCHAR2(1))")
        if (conn.query("SELECT COUNT(*) FROM dual").single().toLongOrZero() == 0L) conn.execute("INSERT INTO dual VALUES ('X')")
        // CURRVAL is per session in Oracle
        conn.execute("UPDATE sqlab_sequences SET curr = NULL")
        createDictionaryViews()
    }

    private fun tryExec(sql: String) = try { conn.execute(sql) } catch (_: Exception) { 0 }

    private val hiddenFilter get() = "substr(name, 1, 6) <> 'sqlab_' AND name NOT IN ('dual', 'sqlite_sequence') AND substr(name, 1, 7) <> 'sqlite_'"

    /** USER_TABLES, USER_CONSTRAINTS, ALL_…, DICTIONARY (see Dictionary). */
    private fun createDictionaryViews() = dictionary.create()

    // ------------------------------------------------------------------ SqlContext

    override fun columnsOf(table: String): List<String>? {
        val key = table.trim('"').uppercase()
        return columnCache.getOrPut(key) {
            try {
                val rs = conn.query("SELECT name FROM pragma_table_info(?)", listOf(table.trim('"')))
                if (rs.rows.isEmpty()) null else rs.rows.map { it[0].toString() }
            } catch (_: Exception) { null }
        }
    }

    fun invalidateSchema() = columnCache.clear()

    private var dateColumnsVersion = -1L
    private var dateColumnsCache: Set<String> = emptySet()

    /** DATE/TIMESTAMP columns of every table, cached until the schema changes (PRAGMA schema_version). */
    override fun dateColumns(): Set<String> {
        val version = (try { conn.query("PRAGMA schema_version").single() } catch (_: Exception) { null }).toLongOrZero()
        if (version != dateColumnsVersion) {
            dateColumnsCache = try {
                conn.query("SELECT DISTINCT upper(p.name) FROM (SELECT name, type FROM main.sqlite_master UNION ALL SELECT name, type FROM temp.sqlite_master) m JOIN pragma_table_info(m.name) p " +
                    "WHERE m.type IN ('table', 'view') AND (upper(p.type) LIKE 'DATE%' OR upper(p.type) LIKE 'TIMESTAMP%')")
                    .rows.map { it[0].toString() }.toSet()
            } catch (_: Exception) { emptySet() }
            dateColumnsVersion = version
        }
        return dateColumnsCache
    }

    override fun nextval(sequence: String): Long {
        val rs = conn.query("SELECT next_value, increment FROM sqlab_sequences WHERE name = ?", listOf(sequence))
        if (rs.rows.isEmpty()) throw OraException(2289, "sequence does not exist", "Create it first: CREATE SEQUENCE ${sequence.lowercase()};")
        val v = rs.rows[0][0].toLongOrZero()
        val inc = rs.rows[0][1].toLongOrZero()
        conn.execute("UPDATE sqlab_sequences SET next_value = ?, curr = ? WHERE name = ?", listOf(v + inc, v, sequence))
        return v
    }

    override fun currval(sequence: String): Long {
        val rs = conn.query("SELECT curr FROM sqlab_sequences WHERE name = ?", listOf(sequence))
        if (rs.rows.isEmpty()) throw OraException(2289, "sequence does not exist")
        return rs.rows[0][0]?.toLongOrZero()
            ?: throw OraException(8002, "sequence ${sequence.uppercase()}.CURRVAL is not yet defined in this session",
                "Call ${sequence.uppercase()}.NEXTVAL at least once before CURRVAL.")
    }

    // ------------------------------------------------------------------ DBMS_OUTPUT

    internal fun dbmsPut(text: String) { dbmsLine.append(text) }
    internal fun dbmsNewLine() { dbmsBuffer += dbmsLine.toString(); dbmsLine = StringBuilder() }
    internal fun dbmsPutLine(text: String) { dbmsLine.append(text); dbmsNewLine() }
    /** DBMS_OUTPUT lines printed so far by the running unit (the debugger shows them as it steps). */
    fun dbmsSoFar(): List<String> = if (dbmsLine.isEmpty()) dbmsBuffer.toList() else dbmsBuffer + dbmsLine.toString()

    // ------------------------------------------------------------------ running

    /** Runs the whole script, or only the units overlapping [range] (a selection). */
    fun run(script: String, range: IntRange? = null): RunResult {
        val units = ScriptSplitter.split(script).filter { u ->
            range == null || (u.endOffset >= range.first && u.startOffset <= range.last)
        }
        return runUnits(units)
    }

    /** Runs the single statement under the cursor, like SQL Developer's "Run Statement". */
    fun runAt(script: String, offset: Int): RunResult {
        val unit = ScriptSplitter.unitAt(script, offset) ?: return RunResult(emptyList(), emptyList(), emptyList())
        return runUnits(listOf(unit))
    }

    fun runUnits(units: List<ScriptUnit>): RunResult {
        val grids = ArrayList<Grid>()
        val log = ArrayList<LogLine>()
        val errorLines = ArrayList<Int>()
        for (u in units) {
            val mark = TimeSource.Monotonic.markNow()
            dbmsBuffer.clear()
            dbmsLine = StringBuilder()
            try {
                when (u.kind) {
                    UnitKind.COMMAND -> runCommand(u, grids, log)
                    UnitKind.PLSQL -> {
                        // CREATE PROCEDURE/FUNCTION/TRIGGER is DDL: Oracle commits first
                        if (Lexer.significant(u.text).firstOrNull()?.isWord("CREATE") == true) commit()
                        val msg = plsql.runUnit(u.text, u.startLine, log)
                        Lexer.significant(u.text).takeIf { it.firstOrNull()?.isWord("CREATE") == true }?.let { dictionary.recordDdl(it) }
                        flushDbms(log, u)
                        if (msg.isNotEmpty()) log += LogLine(LogKind.MESSAGE, msg, u.startLine)
                    }
                    UnitKind.SQL -> {
                        val sig = Lexer.significant(u.text)
                        for (f in checks.check(sig)) {
                            if (f.level == Level.ERROR && strict && f.error != null) throw f.error
                            val kind = if (f.level == Level.ERROR || f.level == Level.WARNING) LogKind.WARNING else LogKind.INFO
                            log += LogLine(kind, f.message, u.startLine + f.line - 1)
                        }
                        val outcome = executeStatement(sig, emptyList(), topLevel = true)
                        val rows = outcome.rows
                        if (rows != null) {
                            val ms = mark.elapsedNow().inWholeMilliseconds
                            var shown = if (rows.rows.size > maxGridRows) rows.rows.subList(0, maxGridRows) else rows.rows
                            // object and collection values, as SQL*Plus prints them
                            if (types.all().isNotEmpty()) shown = shown.map { r -> r.map { types.display(it) } }
                            if (breaks.isNotEmpty()) shown = applyBreaks(rows.columns, shown)
                            grids += Grid(firstLine(u.text), u.startLine, rows.columns, shown, rows.rows.size, ms)
                            log += LogLine(LogKind.MESSAGE, rowsSelected(rows.rows.size), u.startLine)
                        } else if (outcome.message.isNotEmpty()) {
                            log += LogLine(LogKind.MESSAGE, outcome.message, u.startLine)
                        }
                        flushDbms(log, u)
                    }
                }
            } catch (e: OraException) {
                flushDbms(log, u)
                val line = u.startLine + (e.line ?: 1) - 1
                errorLines += line
                log += LogLine(LogKind.ERROR, describeFailure(u, line) + "\n" + e.oraMessage, line, e.hint)
            } catch (e: SqliteError) {
                flushDbms(log, u)
                val ora = OracleErrors.fromSqlite(e.message ?: "", firstWord(u.text))
                errorLines += u.startLine
                log += LogLine(LogKind.ERROR, describeFailure(u, u.startLine) + "\n" + ora.oraMessage, u.startLine, ora.hint)
            } catch (e: Exception) {
                flushDbms(log, u)
                errorLines += u.startLine
                log += LogLine(LogKind.ERROR, describeFailure(u, u.startLine) + "\n" + (e.message ?: e.toString()), u.startLine)
            }
        }
        return RunResult(grids, log, errorLines)
    }

    private fun flushDbms(log: MutableList<LogLine>, u: ScriptUnit) {
        if (dbmsLine.isNotEmpty()) dbmsNewLine()
        if (dbmsBuffer.isEmpty()) return
        for (l in dbmsBuffer) log += LogLine(LogKind.OUTPUT, l, u.startLine)
        if (!serverOutput && !dbmsHintShown) {
            dbmsHintShown = true
            log += LogLine(LogKind.INFO, "Tip: in SQL*Plus and SQL Developer, run SET SERVEROUTPUT ON first, or DBMS_OUTPUT lines won't appear.", u.startLine)
        }
        dbmsBuffer.clear()
    }
    private var dbmsHintShown = false

    private fun describeFailure(u: ScriptUnit, line: Int): String {
        val head = firstLine(u.text)
        return "Error starting at line $line:\n$head"
    }

    private fun firstLine(text: String): String {
        val l = text.lineSequence().first().trim()
        return if (l.length > 80) l.substring(0, 77) + "…" else l
    }

    private fun firstWord(text: String) = Lexer.significant(text).firstOrNull()?.upper ?: ""

    private fun rowsSelected(n: Int) = when (n) { 0 -> "no rows selected"; 1 -> "1 row selected."; else -> "$n rows selected." }

    private fun rowsMsg(n: Int, verb: String) = if (n == 1) "1 row $verb." else "$n rows $verb."

    // ------------------------------------------------------------------ SQL*Plus commands

    private fun runCommand(u: ScriptUnit, grids: MutableList<Grid>, log: MutableList<LogLine>) {
        val sig = Lexer.significant(u.text)
        val first = sig.firstOrNull() ?: return
        when (first.upper) {
            "SET" -> {
                val words = sig.drop(1).map { it.upper }
                if (words.firstOrNull() == "SERVEROUTPUT") serverOutput = words.getOrNull(1) == "ON"
                // other SET options (LINESIZE, PAGESIZE, ECHO, FEEDBACK…) don't matter here
            }
            "DESC", "DESCRIBE" -> {
                val name = sig.getOrNull(1)?.text ?: throw OraException(0, "Usage: DESC table_name")
                val rs = conn.query("SELECT name, \"notnull\" OR pk > 0, type FROM pragma_table_info(?)", listOf(name.trim('"')))
                if (rs.rows.isEmpty()) {
                    types.describe(name)?.let { grids += it.copy(line = u.startLine); return }
                    val obj = conn.query("SELECT type, source FROM sqlab_objects WHERE name = ?", listOf(name))
                    if (obj.rows.isNotEmpty()) {
                        log += LogLine(LogKind.MESSAGE, obj.rows[0][1].toString(), u.startLine); return
                    }
                    throw OraException(4043, "object ${name.uppercase()} does not exist")
                }
                val rows = rs.rows.map { listOf(it[0].toString().uppercase(), if (it[1].toLongOrZero() == 1L) "NOT NULL" else "", describeType(it[2]?.toString() ?: "")) }
                grids += Grid("DESC ${name.uppercase()}", u.startLine, listOf("Name", "Null?", "Type"), rows, rows.size, 0)
            }
            "EXEC", "EXECUTE" -> {
                var body = u.text.trim().substringAfter(' ').trim()
                if (!body.endsWith(";")) body += ";"
                val msg = plsql.runUnit("BEGIN $body END;", u.startLine, log)
                flushDbms(log, u)
                log += LogLine(LogKind.MESSAGE, msg.ifEmpty { "PL/SQL procedure successfully completed." }, u.startLine)
            }
            "PROMPT" -> log += LogLine(LogKind.OUTPUT, u.text.trim().substringAfter(' ', ""), u.startLine)
            "HELP" -> {
                val word = sig.drop(1).joinToString(" ") { it.text }.ifBlank { null }
                val grid = Help.answer(word, u.startLine)
                if (grid == null) {
                    // SQL*Plus's own message (its SP2 codes have 4 digits)
                    log += LogLine(LogKind.WARNING, "SP2-0172: No HELP matching this topic was found.", u.startLine,
                        Lang.m("Type HELP alone to see every topic.", "Tapez HELP seul pour voir tous les thèmes."))
                    return
                }
                if (word == null) log += LogLine(LogKind.INFO, Help.intro(), u.startLine)
                grids += grid
            }
            "SHOW" -> {
                if (sig.getOrNull(1)?.isWord("ERRORS", "ERR") == true) {
                    val rs = conn.query("SELECT name, type, errors FROM sqlab_objects WHERE errors IS NOT NULL AND errors <> ''")
                    if (rs.rows.isEmpty()) log += LogLine(LogKind.MESSAGE, "No errors.", u.startLine)
                    else rs.rows.forEach { log += LogLine(LogKind.ERROR, "Errors for ${it[1]} ${it[0].toString().uppercase()}:\n${it[2]}", u.startLine) }
                } else if (sig.getOrNull(1)?.isWord("USER") == true) log += LogLine(LogKind.MESSAGE, "USER is \"SQLAB\"", u.startLine)
                else if (sig.getOrNull(1)?.isWord("SERVEROUTPUT") == true)
                    log += LogLine(LogKind.MESSAGE, if (serverOutput) "serveroutput ON SIZE UNLIMITED FORMAT WORD_WRAPPED" else "serveroutput OFF", u.startLine)
                else {
                    // SQL*Plus's answer to SHOW TABLES, SHOW DATABASES… (MySQL), with what Oracle does instead
                    val opt = sig.drop(1).joinToString(" ") { it.text }
                    val hint = when (sig.getOrNull(1)?.upper) {
                        "TABLES" -> Lang.m("That's MySQL. In Oracle: SELECT table_name FROM user_tables; (or SELECT * FROM tab;). For the columns: DESC table, or SELECT * FROM user_tab_columns;",
                            "C'est du MySQL. En Oracle : SELECT table_name FROM user_tables; (ou SELECT * FROM tab;). Pour les colonnes : DESC table, ou SELECT * FROM user_tab_columns;")
                        "DATABASES", "SCHEMAS" -> Lang.m("That's MySQL. In Oracle you work in your own schema: SELECT username FROM all_users; lists the users (schemas).",
                            "C'est du MySQL. En Oracle on travaille dans son schéma : SELECT username FROM all_users; liste les utilisateurs (schémas).")
                        "COLUMNS" -> Lang.m("That's MySQL. In Oracle: DESC table, or SELECT column_name, data_type FROM user_tab_columns WHERE table_name = 'CLIENT';",
                            "C'est du MySQL. En Oracle : DESC table, ou SELECT column_name, data_type FROM user_tab_columns WHERE table_name = 'CLIENT';")
                        else -> Lang.m("SHOW knows USER, ERRORS and SERVEROUTPUT here. Type HELP for the rest.", "Ici SHOW connaît USER, ERRORS et SERVEROUTPUT. Tapez HELP pour le reste.")
                    }
                    log += LogLine(LogKind.WARNING, "SP2-0158: unknown SHOW option \"$opt\"", u.startLine, hint)
                }
            }
            "BREAK" -> {
                // BREAK ON col [SKIP n | SKIP PAGE] [ON col …]; BREAK alone lists them
                if (sig.size == 1) {
                    log += LogLine(LogKind.MESSAGE, if (breaks.isEmpty()) "SP2-0045: * no break defined"
                        else "break on " + breaks.joinToString(" on ") { (c, n) -> c.lowercase() + (if (n > 0) " skip $n" else "") + " nodup" }, u.startLine)
                    return
                }
                val out = ArrayList<Pair<String, Int>>()
                var k = 1
                while (k < sig.size) {
                    if (!sig[k].isWord("ON")) { k++; continue }
                    val col = sig.getOrNull(k + 1)?.text?.trim('"')?.uppercase() ?: break
                    k += 2
                    var skip = 0
                    while (k < sig.size && !sig[k].isWord("ON")) {
                        if (sig[k].isWord("SKIP")) skip = if (sig.getOrNull(k + 1)?.isWord("PAGE") == true) 1 else sig.getOrNull(k + 1)?.text?.toIntOrNull() ?: 1
                        k++
                    }
                    out += col to skip
                }
                breaks = out
            }
            "CLEAR" -> if (sig.getOrNull(1)?.isWord("BREAKS", "BREAK", "BRE") == true) {
                breaks = emptyList()
                log += LogLine(LogKind.MESSAGE, "breaks cleared", u.startLine)
            }
            "SPOOL", "REM", "REMARK", "CONNECT", "CONN" -> {}
            else -> if (first.isOp("@")) log += LogLine(LogKind.INFO, "Scripts can't call other files here. Open the file and run it instead.", u.startLine)
        }
    }

    /**
     * BREAK ON, as SQL*Plus prints it: a break column shows its value only when it changes (a change also
     * shows the break columns after it), and SKIP n leaves n blank lines before each new value.
     */
    private fun applyBreaks(columns: List<String>, rows: List<List<Any?>>): List<List<Any?>> {
        val at = breaks.mapNotNull { (c, skip) -> columns.indexOfFirst { it.equals(c, true) || it.substringAfterLast('.').equals(c, true) }.takeIf { it >= 0 }?.let { it to skip } }
        if (at.isEmpty()) return rows
        val out = ArrayList<List<Any?>>()
        var prev: List<Any?>? = null
        for (r in rows) {
            // the first break column whose value changed: it and the ones after it are shown
            val changed = if (prev == null) 0 else at.indexOfFirst { (i, _) -> r[i]?.toString() != prev!![i]?.toString() }.let { if (it < 0) at.size else it }
            if (prev != null && changed < at.size) repeat(at.subList(changed, at.size).maxOf { it.second }) { out += List(columns.size) { "" } }
            out += r.mapIndexed { i, v -> val b = at.indexOfFirst { it.first == i }; if (b in 0 until changed) "" else v }
            prev = r
        }
        return out
    }

    /** A column type as SQL*Plus's DESC prints it: NUMBER(4), VARCHAR2(30), NUMBER(38) for INTEGER. */
    private fun describeType(declared: String): String {
        val t = declared.uppercase().replace(Regex("\\s+\\("), "(").replace(Regex("\\(\\s+"), "(").replace(Regex("\\s+\\)"), ")").replace(Regex(",\\s+"), ",").trim()
        val base = t.substringBefore('(')
        val args = if ('(' in t) "(" + t.substringAfter('(') else ""
        return when (base) {
            "INTEGER", "INT", "SMALLINT" -> "NUMBER(38)"
            "NUMERIC", "DECIMAL", "DEC" -> "NUMBER$args"
            "VARCHAR" -> "VARCHAR2$args"
            "REAL" -> "FLOAT(63)"
            "DOUBLE PRECISION" -> "FLOAT(126)"
            "TIMESTAMP" -> if (args.isEmpty()) "TIMESTAMP(6)" else t
            else -> t
        }
    }

    // ------------------------------------------------------------------ statements

    /**
     * Executes one SQL statement. [binds] fill ?1, ?2… placeholders (used by PL/SQL).
     * Returns rows for queries, or a feedback message.
     */
    fun executeStatement(sigIn: List<Tok>, binds0: List<Any?>, topLevel: Boolean = false): SqlOutcome {
        if (sigIn.isEmpty()) return SqlOutcome()
        // INSERT INTO TABLE (SELECT col FROM t WHERE …) …: rows added to one row's nested table
        if (sigIn.size > 4 && sigIn[0].isWord("INSERT") && sigIn[1].isWord("INTO") && sigIn[2].isWord("TABLE") && sigIn[3].isOp("(")) {
            beginIfNeeded()
            return types.insertIntoCollection(sigIn, binds0)
        }
        // Oracle's a.x = b.x(+) becomes LEFT JOIN … ON, which SQLite understands
        val w0 = sigIn[0].upper
        dictionary.refresh(sigIn)
        // object types: constructors, c.adr.ville, TABLE(c.tels)
        val typed = if (w0 == "SELECT" || w0 == "WITH" || w0 == "INSERT" || w0 == "UPDATE" || w0 == "DELETE" || w0 == "(" ||
            (w0 == "CREATE" && sigIn.any { it.isWord("VIEW") } && sigIn.none { it.isWord("TYPE") })) types.rewrite(sigIn) else sigIn
        // START WITH … CONNECT BY becomes a recursive query
        val hierarchical = ConnectBy.has(typed)
        val sig0 = ForUpdate.strip(OuterJoins.rewrite(if (hierarchical) ConnectBy.rewrite(typed, this) else typed) { columnsOf(it) })
        val w = sig0[0].upper
        if (hierarchical) try {
            return executeRewritten(sig0, binds0, w)
        } catch (e: OraException) {
            if (!e.text.contains("integer overflow")) throw e
            throw OraException(1436, "CONNECT BY loop in user data",
                Lang.m("A row is its own ancestor, so the tree never ends. Fix the data, or write CONNECT BY NOCYCLE PRIOR … to stop at the loop.",
                    "Une ligne est son propre ancêtre : l'arbre ne finit jamais. Corrigez les données, ou écrivez CONNECT BY NOCYCLE PRIOR … pour s'arrêter à la boucle."))
        }
        return executeRewritten(sig0, binds0, w)
    }

    private fun executeRewritten(sig0: List<Tok>, binds0: List<Any?>, w: String): SqlOutcome {
        if (w == "SELECT" || w == "WITH" || w == "INSERT" || w == "UPDATE" || w == "DELETE" || w == "(") {
            val m = FunctionMaterializer(this)
            try {
                val (sig, binds) = m.rewrite(sig0, binds0)
                val out = executeStatementInner(sig, binds)
                if (w == "INSERT") types.finishInsert(binds0)
                return out
            } finally {
                m.cleanup()
            }
        }
        val out = executeStatementInner(sig0, binds0)
        // CREATED / LAST_DDL_TIME in USER_OBJECTS
        if (w in setOf("CREATE", "ALTER", "DROP", "RENAME", "TRUNCATE")) dictionary.recordDdl(sig0)
        return out
    }

    /** Users, roles and privileges: checked like Oracle, answered like Oracle, but there is only one user. */
    private fun dcl(sig: List<Tok>): SqlOutcome {
        val w0 = sig[0].upper
        val name = sig.getOrNull(2)?.text?.uppercase() ?: throw OraException(922, "missing or invalid option")
        if (w0 == "GRANT" || w0 == "REVOKE") {
            val to = sig.indexOfFirst { it.isWord(if (w0 == "GRANT") "TO" else "FROM") }
            if (to < 0) throw OraException(905, "missing keyword",
                if (w0 == "GRANT") "Write GRANT privilege ON table TO user." else "Write REVOKE privilege ON table FROM user.")
            // an object privilege names a table or view that must exist
            val on = sig.indexOfFirst { it.isWord("ON") }
            if (on in 0 until to) {
                val obj = sig.getOrNull(on + 1)?.text ?: ""
                if (columnsOf(obj) == null) throw OraException(942, "table or view does not exist", "There's no table or view called ${obj.uppercase()}.")
            }
            return SqlOutcome(message = if (w0 == "GRANT") "Grant succeeded." else "Revoke succeeded.")
        }
        val kind = if (sig[1].isWord("USER")) "User" else "Role"
        val verb = when (w0) { "CREATE" -> "created"; "ALTER" -> "altered"; else -> "dropped" }
        if (kind == "User" && w0 == "CREATE" && sig.none { it.isWord("IDENTIFIED") })
            throw OraException(922, "missing or invalid option", "Write CREATE USER $name IDENTIFIED BY password.")
        return SqlOutcome(message = "$kind $name $verb.")
    }

    // ------------------------------------------------------------------ transactions

    /**
     * Like Oracle: the first INSERT/UPDATE/DELETE opens a transaction, COMMIT keeps it and ROLLBACK
     * undoes it, and DDL (CREATE, ALTER, DROP…) commits whatever is pending first.
     */
    var inTransaction = false
        private set
    private val savepoints = ArrayList<String>()

    internal fun beginIfNeeded() {
        if (!inTransaction) { conn.execute("BEGIN"); inTransaction = true }
    }

    fun commit() {
        if (inTransaction) { conn.execute("COMMIT"); inTransaction = false; savepoints.clear() }
    }

    private fun rollback() {
        if (inTransaction) { conn.execute("ROLLBACK"); inTransaction = false; savepoints.clear() }
    }

    private fun savepointName(t: Tok?): String =
        t?.text?.trim('"')?.uppercase()?.takeIf { t.type == TokType.WORD || t.type == TokType.QIDENT }
            ?: throw OraException(905, "missing keyword", "Give the savepoint a name: SAVEPOINT avant_suppression;")

    private fun transactionStatement(sig: List<Tok>): SqlOutcome {
        val w0 = sig[0].upper
        return when (w0) {
            "COMMIT" -> { commit(); SqlOutcome(message = "Commit complete.") }
            "SAVEPOINT" -> {
                val name = savepointName(sig.getOrNull(1))
                beginIfNeeded()
                savepoints.remove(name); savepoints += name
                conn.execute("SAVEPOINT \"sp_$name\"")
                SqlOutcome(message = "Savepoint created.")
            }
            else -> {  // ROLLBACK [WORK] [TO [SAVEPOINT] name]
                var i = 1
                if (sig.getOrNull(i)?.isWord("WORK") == true) i++
                if (sig.getOrNull(i)?.isWord("TO") == true) {
                    i++
                    if (sig.getOrNull(i)?.isWord("SAVEPOINT") == true) i++
                    val name = savepointName(sig.getOrNull(i))
                    if (!inTransaction || name !in savepoints)
                        throw OraException(1086, "savepoint '$name' never established in this session or is invalid",
                            "Create it first with SAVEPOINT $name; after your last COMMIT. A COMMIT, ROLLBACK or any DDL (CREATE, ALTER, DROP) removes all savepoints.")
                    conn.execute("ROLLBACK TO \"sp_$name\"")
                    // later savepoints are gone; this one stays, and the transaction stays open
                    while (savepoints.last() != name) savepoints.removeAt(savepoints.size - 1)
                    SqlOutcome(message = "Rollback complete.")
                } else {
                    rollback(); SqlOutcome(message = "Rollback complete.")
                }
            }
        }
    }

    private fun executeStatementInner(sig: List<Tok>, binds: List<Any?>): SqlOutcome {
        val w0 = sig[0].upper
        val w1 = sig.getOrNull(1)?.upper ?: ""
        val isQuery = w0 == "SELECT" || w0 == "WITH" || (w0 == "(" && sig.any { it.isWord("SELECT") })
        val isDml = w0 == "INSERT" || w0 == "UPDATE" || w0 == "DELETE"
        val isTransaction = w0 == "COMMIT" || w0 == "ROLLBACK" || w0 == "SAVEPOINT" || (w0 == "SET" && w1 == "TRANSACTION")
        if (isDml) beginIfNeeded()
        // everything else is DDL or a command: Oracle commits the open transaction first
        else if (!isQuery && !isTransaction && w0 !in setOf("CALL", "EXPLAIN", "MERGE", "LOCK")) commit()
        try {
            return when {
                isQuery -> SqlOutcome(rows = conn.query(translator.translate(sig), binds))
                isDml -> {
                    val n = TriggerDml(this).run(sig, binds)
                    SqlOutcome(changed = n, message = rowsMsg(n, when (w0) { "INSERT" -> "inserted"; "UPDATE" -> "updated"; else -> "deleted" }))
                }
                w0 == "MERGE" -> Merge(this).run(sig, binds)
                OracleChecks.isDcl(sig) -> dcl(sig)
                w0 == "CREATE" -> create(sig, binds)
                w0 == "DROP" -> drop(sig)
                w0 == "ALTER" && w1 == "TABLE" -> { AlterTable(this).run(sig); invalidateSchema(); SqlOutcome(message = "Table ${sig[2].text.uppercase()} altered.") }
                w0 == "ALTER" && w1 == "SEQUENCE" -> alterSequence(sig)
                w0 == "ALTER" && (w1 == "TRIGGER") -> alterTrigger(sig)
                w0 == "TRUNCATE" -> {
                    val name = sig.getOrNull(2)?.text ?: throw OraException(903, "invalid table name")
                    conn.execute("DELETE FROM ${quoteIdent(name)}")
                    SqlOutcome(message = "Table ${name.uppercase()} truncated.")
                }
                w0 == "RENAME" -> {
                    conn.execute("ALTER TABLE ${quoteIdent(sig[1].text)} RENAME TO ${quoteIdent(sig[3].text)}")
                    conn.execute("UPDATE sqlab_object_tables SET name = ? WHERE name = ?", listOf(sig[3].text.trim('"'), sig[1].text.trim('"')))
                    invalidateSchema(); SqlOutcome(message = "Table renamed.")
                }
                w0 == "SET" && w1 == "TRANSACTION" -> SqlOutcome(message = "Transaction set.")
                isTransaction -> transactionStatement(sig)
                w0 == "COMMENT" -> dictionary.comment(sig)
                w0 == "GRANT" || w0 == "REVOKE" -> SqlOutcome(message = "${w0.lowercase().replaceFirstChar { it.uppercase() }} succeeded. (SQLab has a single user, so privileges have no effect.)")
                w0 == "CALL" -> {
                    val call = Ddl.join(sig.drop(1))
                    plsql.runUnit("BEGIN $call; END;", 1, null)
                    SqlOutcome(message = "Call completed.")
                }
                w0 == "EXPLAIN" -> throw OraException(0, "EXPLAIN PLAN isn't available in SQLab.")
                else -> {
                    conn.execute(translator.translate(sig), binds)
                    invalidateSchema()
                    SqlOutcome(message = "Statement executed.")
                }
            }
        } catch (e: SqliteError) {
            throw OracleErrors.fromSqlite(e.message ?: "", w0)
        }
    }

    fun translate(sig: List<Tok>) = translator.translate(sig)

    fun quoteIdent(name: String) = "\"" + name.trim('"').replace("\"", "\"\"") + "\""

    private fun create(sig: List<Tok>, binds: List<Any?>): SqlOutcome {
        var i = 1
        var orReplace = false
        if (sig.getOrNull(1)?.isWord("OR") == true) { orReplace = true; i = 3 }
        while (sig.getOrNull(i)?.isWord("FORCE", "NOFORCE", "GLOBAL", "TEMPORARY", "PRIVATE") == true) i++
        val what = sig.getOrNull(i)?.upper ?: ""
        return when (what) {
            "TYPE" -> types.create(sig)
            "TABLE" -> {
                // CREATE TABLE t OF type: one column per attribute
                types.objectTableElements(sig)?.let { (name, elements) ->
                    if (strict) types.checkNestedStorage(sig, elements)
                    conn.execute(buildCreateTable(name, elements))
                    types.objectTableType(sig)?.let { conn.execute("INSERT OR REPLACE INTO sqlab_object_tables (name, type) VALUES (?, ?)", listOf(name, it)) }
                    installRounding(name)
                    invalidateSchema()
                    return SqlOutcome(message = "Table ${name.uppercase()} created.")
                }
                val info = Ddl.parseCreateTable(sig) ?: throw OraException(903, "invalid table name")
                if (info.asSelect) {
                    conn.execute(translator.translate(sig), binds)
                } else {
                    if (strict) types.checkNestedStorage(sig, info.elements)
                    conn.execute(buildCreateTable(info.name, info.elements))
                    installRounding(info.name)
                }
                invalidateSchema()
                SqlOutcome(message = "Table ${info.name.uppercase()} created.")
            }
            "VIEW" -> {
                val def = ViewDml.parse(sig) ?: throw OraException(905, "missing keyword", "Write CREATE VIEW name AS SELECT …")
                val name = def.name
                if (orReplace) conn.execute("DROP VIEW IF EXISTS ${quoteIdent(name)}")
                val query = translator.translate(def.query)
                // SQLite checks the column list only when the view is read; Oracle refuses the CREATE
                def.columns?.let { names ->
                    val n = try { conn.query("SELECT * FROM ($query) LIMIT 0").columns.size } catch (_: Exception) { names.size }
                    if (n != names.size) throw OraException(1730, "invalid number of column names specified",
                        "The view's column list names ${names.size} columns, but its SELECT returns $n.")
                }
                val cols = def.columns?.joinToString(", ", " (", ")") { quoteIdent(it) } ?: ""
                conn.execute("CREATE VIEW ${quoteIdent(name)}$cols AS $query")
                conn.execute("INSERT OR REPLACE INTO sqlab_view_src (name, source) VALUES (?, ?)", listOf(name.trim('"'), Ddl.join(sig)))
                invalidateSchema()
                SqlOutcome(message = "View ${name.uppercase()} created.")
            }
            "SEQUENCE" -> createSequence(sig, i + 1)
            "UNIQUE", "INDEX", "BITMAP" -> {
                conn.execute(translator.translate(sig).replace("BITMAP ", ""))
                SqlOutcome(message = "Index ${sig.getOrNull(sig.indexOfFirst { it.isWord("INDEX") } + 1)?.text?.uppercase() ?: ""} created.")
            }
            "SYNONYM" -> SqlOutcome(message = "Synonym created. (Synonyms have no effect in SQLab.)")
            else -> { conn.execute(translator.translate(sig), binds); invalidateSchema(); SqlOutcome(message = "Statement executed.") }
        }
    }

    /** Builds SQLite DDL for an Oracle CREATE TABLE, adding checks for VARCHAR2(n) and NUMBER(p,s). */
    fun buildCreateTable(name: String, elements: List<List<Tok>>): String {
        val parts = ArrayList<String>()
        val extra = ArrayList<String>()
        for (el in elements) {
            if (el.size >= 2 && el[0].isWord("CONSTRAINT") && el[1].text.lowercase().startsWith("sqlab_")) continue
            // NUMBER(*,2): the * is Oracle's full precision, 38 digits
            val col = Ddl.columnOf(el)?.let { c ->
                if (c.typeTokens.none { it.isOp("*") }) c else c.copy(typeTokens = c.typeTokens.map { if (it.isOp("*")) it.copy(type = TokType.NUMBER, text = "38") else it })
            }
            if (col == null) { parts += translator.translate(el); continue }
            var typeText = Ddl.join(col.typeTokens.filter { !it.isWord("BYTE", "CHAR") || it === col.typeTokens.first() })
            var rest = col.restTokens
            // GENERATED … AS IDENTITY: an INTEGER PRIMARY KEY numbers itself in SQLite
            val genIdx = rest.indexOfFirst { it.isWord("GENERATED") }
            if (genIdx >= 0) {
                var end = rest.indexOfFirst { it.isWord("IDENTITY") }.let { if (it < 0) genIdx else it }
                end++
                if (rest.getOrNull(end)?.isOp("(") == true) { var dpt = 0; while (end < rest.size) { if (rest[end].isOp("(")) dpt++; if (rest[end].isOp(")")) { dpt--; if (dpt == 0) { end++; break } }; end++ } }
                rest = rest.subList(0, genIdx) + rest.subList(minOf(end, rest.size), rest.size)
                if (rest.any { it.isWord("PRIMARY") }) typeText = "INTEGER"
            }
            parts += (quoteIdent(col.name) + " " + typeText + " " + translator.translate(rest)).trim()
            val args = col.typeArgs
            when (col.typeName) {
                "VARCHAR2", "VARCHAR", "NVARCHAR2", "CHAR", "NCHAR" -> if (args.isNotEmpty()) {
                    extra += "CONSTRAINT sqlab_len_${col.name}_${args[0]} CHECK (length(${quoteIdent(col.name)}) <= ${args[0]})"
                }
                "NUMBER", "NUMERIC", "DECIMAL", "DEC" -> if (args.isNotEmpty()) {
                    val p = args[0]; val s = args.getOrElse(1) { 0 }
                    val limit = OraValues.formatNumber(kotlin.math.round(10.0.pow(p - s)), false)
                    extra += "CONSTRAINT sqlab_num_${col.name}_${p}_$s CHECK (${quoteIdent(col.name)} IS NULL OR abs(${quoteIdent(col.name)}) < $limit)"
                }
            }
        }
        return "CREATE TABLE ${quoteIdent(name)} (\n  " + (parts + extra).joinToString(",\n  ") + "\n)"
    }

    /**
     * Oracle rounds NUMBER(p,s) values to s decimals when they are stored. SQLite doesn't,
     * so hidden SQLite triggers do it.
     */
    fun installRounding(table: String) {
        val real = conn.query("SELECT name FROM main.sqlite_master WHERE type = 'table' AND name = ? COLLATE NOCASE", listOf(table)).single()?.toString() ?: return
        val safe = real.replace(Regex("[^A-Za-z0-9_]"), "_")
        tryExec("DROP TRIGGER IF EXISTS sqlab_round_ins_$safe")
        tryExec("DROP TRIGGER IF EXISTS sqlab_round_upd_$safe")
        val numeric = conn.query("SELECT name, type FROM pragma_table_info(?)", listOf(real)).rows.mapNotNull { r ->
            val m = Regex("^\\s*(NUMBER|NUMERIC|DECIMAL|DEC)\\s*\\(\\s*(\\d+)\\s*(?:,\\s*(-?\\d+))?\\s*\\)", RegexOption.IGNORE_CASE).find(r[1]?.toString() ?: "")
                ?: return@mapNotNull null
            r[0].toString() to (m.groupValues[3].toIntOrNull() ?: 0)
        }
        if (numeric.isEmpty()) return
        val sets = numeric.joinToString(", ") { (c, sc) -> "${quoteIdent(c)} = round(${quoteIdent(c)}, $sc)" }
        val cols = numeric.joinToString(", ") { quoteIdent(it.first) }
        conn.execute("CREATE TRIGGER sqlab_round_ins_$safe AFTER INSERT ON ${quoteIdent(real)} FOR EACH ROW BEGIN UPDATE ${quoteIdent(real)} SET $sets WHERE rowid = NEW.rowid; END")
        conn.execute("CREATE TRIGGER sqlab_round_upd_$safe AFTER UPDATE OF $cols ON ${quoteIdent(real)} FOR EACH ROW BEGIN UPDATE ${quoteIdent(real)} SET $sets WHERE rowid = NEW.rowid; END")
    }

    private fun Double.pow(e: Int): Double { var r = 1.0; repeat(maxOf(0, e)) { r *= this }; return r }

    private fun createSequence(sig: List<Tok>, nameIdx: Int): SqlOutcome {
        val name = sig[nameIdx].text
        var start: Long? = null
        var inc = 1L
        var minv: Long? = null
        var k = nameIdx + 1
        fun num(at: Int): Long {
            var j = at; var neg = false
            if (sig.getOrNull(j)?.isOp("-") == true) { neg = true; j++ }
            val v = sig.getOrNull(j)?.text?.toDoubleOrNull()?.toLong() ?: throw OraException(933, "SQL command not properly ended")
            return if (neg) -v else v
        }
        while (k < sig.size) {
            val t = sig[k]
            when {
                t.isWord("START") -> { start = num(k + 2); k += if (sig[k + 2].isOp("-")) 4 else 3 }
                t.isWord("INCREMENT") -> { inc = num(k + 2); k += if (sig[k + 2].isOp("-")) 4 else 3 }
                t.isWord("MINVALUE") -> { minv = num(k + 1); k += if (sig[k + 1].isOp("-")) 3 else 2 }
                else -> k++
            }
        }
        val exists = conn.query("SELECT 1 FROM sqlab_sequences WHERE name = ?", listOf(name)).rows.isNotEmpty()
        if (exists) throw OraException(955, "name is already used by an existing object", "DROP SEQUENCE ${name.lowercase()} first.")
        conn.execute("INSERT INTO sqlab_sequences (name, next_value, increment, curr) VALUES (?, ?, ?, NULL)",
            listOf(name, start ?: minv ?: 1L, inc))
        return SqlOutcome(message = "Sequence ${name.uppercase()} created.")
    }

    private fun alterSequence(sig: List<Tok>): SqlOutcome {
        val name = sig[2].text
        val incIdx = sig.indexOfFirst { it.isWord("INCREMENT") }
        if (incIdx >= 0) {
            val neg = sig.getOrNull(incIdx + 2)?.isOp("-") == true
            val v = sig[incIdx + if (neg) 3 else 2].text.toDouble().toLong() * (if (neg) -1 else 1)
            conn.execute("UPDATE sqlab_sequences SET increment = ? WHERE name = ?", listOf(v, name))
        }
        return SqlOutcome(message = "Sequence ${name.uppercase()} altered.")
    }

    private fun alterTrigger(sig: List<Tok>): SqlOutcome {
        val name = sig[2].text
        val enable = sig.getOrNull(3)?.isWord("ENABLE") == true
        val n = conn.execute("UPDATE sqlab_objects SET status = ? WHERE name = ? AND type = 'TRIGGER'", listOf(if (enable) "ENABLED" else "DISABLED", name))
        if (n == 0) throw OraException(4080, "trigger '${name.uppercase()}' does not exist")
        plsql.invalidate()
        return SqlOutcome(message = "Trigger ${name.uppercase()} altered.")
    }

    private fun drop(sig: List<Tok>): SqlOutcome {
        val what = sig.getOrNull(1)?.upper ?: ""
        var nameIdx = 2
        var ifExists = false
        if (sig.getOrNull(2)?.isWord("IF") == true) { ifExists = true; nameIdx = 4 }
        val name = sig.getOrNull(nameIdx)?.text?.trim('"') ?: throw OraException(903, "invalid table name")
        when (what) {
            "TABLE" -> {
                if (columnsOf(name) == null || conn.query("SELECT 1 FROM main.sqlite_master WHERE type = 'table' AND name = ? COLLATE NOCASE", listOf(name)).isEmpty) {
                    if (ifExists) return SqlOutcome(message = "Table ${name.uppercase()} dropped.")
                    throw OraException(942, "table or view does not exist", "There is no table called ${name.uppercase()}.")
                }
                val cascade = sig.any { it.isWord("CASCADE") }
                val children = childTables(name)
                if (children.isNotEmpty() && !cascade)
                    throw OraException(2449, "unique/primary keys in table referenced by foreign keys",
                        "${children.joinToString { it.uppercase() }} point to this table. Drop those tables first, or use DROP TABLE ${name.lowercase()} CASCADE CONSTRAINTS.")
                withForeignKeysOff {
                    for (child in children) AlterTable(this).removeReferencesTo(child, name)
                    conn.execute("DROP TABLE ${quoteIdent(name)}")
                }
                // triggers on the table go with it
                conn.execute("DELETE FROM sqlab_objects WHERE type = 'TRIGGER' AND table_name = ?", listOf(name))
                conn.execute("DELETE FROM sqlab_object_tables WHERE name = ?", listOf(name))
                conn.execute("DELETE FROM sqlab_row_types WHERE tbl = ?", listOf(name))
                plsql.invalidate()
                invalidateSchema()
                return SqlOutcome(message = "Table ${name.uppercase()} dropped.")
            }
            "VIEW" -> { conn.execute("DROP VIEW ${if (ifExists) "IF EXISTS " else ""}${quoteIdent(name)}"); conn.execute("DELETE FROM sqlab_view_src WHERE name = ?", listOf(name.trim('"'))); invalidateSchema(); return SqlOutcome(message = "View ${name.uppercase()} dropped.") }
            "INDEX" -> { conn.execute("DROP INDEX ${if (ifExists) "IF EXISTS " else ""}${quoteIdent(name)}"); return SqlOutcome(message = "Index ${name.uppercase()} dropped.") }
            "SEQUENCE" -> {
                val n = conn.execute("DELETE FROM sqlab_sequences WHERE name = ?", listOf(name))
                if (n == 0 && !ifExists) throw OraException(2289, "sequence does not exist")
                return SqlOutcome(message = "Sequence ${name.uppercase()} dropped.")
            }
            "PROCEDURE", "FUNCTION", "TRIGGER" -> {
                val n = conn.execute("DELETE FROM sqlab_objects WHERE name = ? AND type = ?", listOf(name, what))
                if (n == 0 && !ifExists) throw OraException(4043, "object ${name.uppercase()} does not exist")
                plsql.invalidate()
                return SqlOutcome(message = "${what.lowercase().replaceFirstChar { it.uppercase() }} ${name.uppercase()} dropped.")
            }
            "PACKAGE" -> {
                // DROP PACKAGE p removes the body too; DROP PACKAGE BODY p keeps the specification
                val bodyOnly = sig.getOrNull(2)?.isWord("BODY") == true
                val pkg = if (bodyOnly) sig.getOrNull(3)?.text?.trim('"') ?: throw OraException(4043, "object does not exist") else name
                val n = conn.execute("DELETE FROM sqlab_objects WHERE name = ? AND type = 'PACKAGE BODY'", listOf("$pkg BODY")) +
                    (if (bodyOnly) 0 else conn.execute("DELETE FROM sqlab_objects WHERE name = ? AND type = 'PACKAGE'", listOf(pkg)))
                if (n == 0 && !ifExists) throw OraException(4043, "object ${pkg.uppercase()} does not exist")
                plsql.invalidate()
                return SqlOutcome(message = "Package ${if (bodyOnly) "body " else ""}${pkg.uppercase()} dropped.")
            }
            "SYNONYM" -> return SqlOutcome(message = "Synonym dropped.")
            "TYPE" -> return if (sig.getOrNull(2)?.isWord("BODY") == true)
                types.dropBody(sig.getOrNull(3)?.text?.trim('"') ?: throw OraException(4043, "object does not exist"), false)
            else types.drop(name, sig.any { it.isWord("FORCE") }, ifExists)
            else -> { conn.execute(translator.translate(sig)); invalidateSchema(); return SqlOutcome(message = "Statement executed.") }
        }
    }

    fun childTables(parent: String): List<String> {
        val tables = userTables()
        return tables.filter { t ->
            !t.equals(parent, ignoreCase = true) &&
                conn.query("SELECT \"table\" FROM pragma_foreign_key_list(?)", listOf(t)).rows.any { it[0].toString().equals(parent, ignoreCase = true) }
        }
    }

    fun userTables(): List<String> =
        conn.query("SELECT name FROM main.sqlite_master WHERE type = 'table' AND $hiddenFilter ORDER BY name").rows.map { it[0].toString() }

    fun <T> withForeignKeysOff(block: () -> T): T {
        conn.execute("PRAGMA foreign_keys = OFF")
        try {
            conn.execute("BEGIN")
            try {
                val r = block()
                conn.execute("COMMIT")
                return r
            } catch (e: Throwable) {
                try { conn.execute("ROLLBACK") } catch (_: Exception) {}
                throw e
            }
        } finally {
            conn.execute("PRAGMA foreign_keys = ON")
        }
    }

    // ------------------------------------------------------------------ schema info for the UI

    /** One foreign key, however many columns it has: (num_contrat, num_ss) → CONTRAT(num_contrat, num_ss). */
    data class ForeignKey(val table: String, val columns: List<String>, val refColumns: List<String>)

    /**
     * [fks] keeps composite foreign keys whole; [checkIn] is, per column, how many values its
     * CHECK (col IN (…)) allows (it tells a partition of sub-types from a mere exclusion);
     * [fixedColumns] hold one value only, CHECK (col = 'X') or DEFAULT 'X': the type column of a sub-type.
     */
    data class TableInfo(
        val name: String, val columns: List<ColumnInfo>, val rowCount: Long, val foreignKeys: List<Pair<String, String>>,
        val fks: List<ForeignKey> = emptyList(), val checkIn: Map<String, Int> = emptyMap(),
        val fixedColumns: Set<String> = emptySet(),
    )
    data class ColumnInfo(val name: String, val type: String, val notNull: Boolean, val pk: Boolean, val fkTarget: String?)
    data class ObjectInfo(val name: String, val type: String, val tableName: String?, val status: String, val source: String)

    fun schema(): List<TableInfo> = userTables().map { t ->
        val fks = conn.query("SELECT \"from\", \"table\", \"to\", id, seq FROM pragma_foreign_key_list(?) ORDER BY id, seq", listOf(t)).rows
        // a column in two foreign keys keeps the first; the whole keys are in grouped
        val fkMap = LinkedHashMap<String, String>()
        fks.forEach { fkMap.getOrPut(it[0].toString().uppercase()) { "${it[1]}(${it[2] ?: it[0]})" } }
        val grouped = fks.groupBy { it[3].toLongOrZero() }.values.map { rows ->
            ForeignKey(rows[0][1].toString(), rows.map { it[0].toString() }, rows.map { (it[2] ?: it[0]).toString() })
        }
        val sql = conn.query("SELECT sql FROM main.sqlite_master WHERE name = ? COLLATE NOCASE", listOf(t)).single()?.toString() ?: ""
        val checkIn = Regex("""CHECK\s*\(\s*"?(\w+)"?\s+IN\s*\(([^)]*)\)\s*\)""", RegexOption.IGNORE_CASE).findAll(sql)
            .associate { m -> m.groupValues[1].uppercase() to Regex("'[^']*'").findAll(m.groupValues[2]).count() }
        val cols = conn.query("SELECT name, type, \"notnull\", pk FROM pragma_table_info(?)", listOf(t)).rows.map {
            ColumnInfo(it[0].toString(), oracleTypeText(it[1].toString()), it[2].toLongOrZero() == 1L, it[3].toLongOrZero() > 0, fkMap[it[0].toString().uppercase()])
        }
        val count = conn.query("SELECT COUNT(*) FROM ${quoteIdent(t)}").single().toLongOrZero()
        val fixed = Regex("""CHECK\s*\(\s*"?(\w+)"?\s*=\s*'[^']*'\s*\)""", RegexOption.IGNORE_CASE).findAll(sql).map { it.groupValues[1].uppercase() }.toSet() +
            conn.query("SELECT name FROM pragma_table_info(?) WHERE substr(dflt_value, 1, 1) = char(39)", listOf(t)).rows.map { it[0].toString().uppercase() }
        TableInfo(t, cols, count, fks.map { it[0].toString() to it[1].toString() }, grouped, checkIn, fixed)
    }

    /** SQLite keeps the declared type as typed ("NUMBER (5)"); show it the way Oracle writes it ("NUMBER(5)"). */
    private fun oracleTypeText(t: String) = t.trim().replace(Regex("\\s*\\(\\s*"), "(").replace(Regex("\\s*,\\s*"), ",").replace(Regex("\\s*\\)"), ")")

    fun views(): List<String> = conn.query("SELECT name FROM main.sqlite_master WHERE type = 'view' ORDER BY name").rows.map { it[0].toString() }
    fun sequences(): List<String> = conn.query("SELECT name FROM sqlab_sequences ORDER BY name").rows.map { it[0].toString() }
    fun objects(): List<ObjectInfo> = conn.query("SELECT name, type, table_name, status, source FROM sqlab_objects ORDER BY type, name").rows.map {
        ObjectInfo(it[0].toString(), it[1].toString(), it[2]?.toString(), it[3]?.toString() ?: "VALID", it[4]?.toString() ?: "")
    }

    /** Oracle-style DDL for a table, without SQLab's internal checks. */
    fun ddlOf(table: String): String {
        val sql = conn.query("SELECT sql FROM main.sqlite_master WHERE name = ? COLLATE NOCASE", listOf(table)).single()?.toString() ?: return ""
        val sig = Lexer.significant(sql)
        val info = Ddl.parseCreateTable(sig) ?: return sql
        val kept = info.elements.filter { !(it.size >= 2 && it[0].isWord("CONSTRAINT") && it[1].text.lowercase().startsWith("sqlab_")) }
        // show Oracle again where the stored SQLite differs: DEFAULT SYSDATE was saved as datetime('now','localtime')
        val sysdate = Regex("""\(?\s*datetime\s*\(\s*'now'\s*,\s*'localtime'\s*\)\s*\)?""", RegexOption.IGNORE_CASE)
        // nested-table columns need their storage clause to run again in Oracle
        val nested = info.columns.filter { types.get(it.typeName)?.kind == "TABLE" }
            .joinToString("") { "\nNESTED TABLE ${it.name.lowercase()} STORE AS ${info.name.lowercase()}_${it.name.lowercase()}_nt" }
        // an object table is written CREATE TABLE t OF type again, with the constraints it added
        types.objectTables()[info.name.uppercase()]?.let { type ->
            val extras = kept.mapNotNull { el ->
                val col = Ddl.columnOf(el) ?: return@mapNotNull Ddl.join(el).replace("\"", "")
                if (col.restTokens.isEmpty()) null else (col.name + " " + Ddl.join(col.restTokens)).replace("\"", "")
            }
            return "CREATE TABLE ${info.name.uppercase()} OF $type" + (if (extras.isEmpty()) "" else " (\n  " + extras.joinToString(",\n  ") + "\n)") + nested + ";"
        }
        return "CREATE TABLE ${info.name.uppercase()} (\n  " + kept.joinToString(",\n  ") { Ddl.join(it).replace("\"", "").replace(sysdate, "SYSDATE").replace(Regex("\\b(NUMBER|VARCHAR2|VARCHAR|CHAR|NCHAR|NVARCHAR2|DECIMAL|NUMERIC|FLOAT|TIMESTAMP)\\s+\\(", RegexOption.IGNORE_CASE)) { m -> m.groupValues[1] + "(" } } + "\n)" + nested + ";"
    }
}

fun Any?.toLongOrZero(): Long = when (this) {
    is Long -> this
    is Int -> this.toLong()
    is Double -> this.toLong()
    is String -> this.toDoubleOrNull()?.toLong() ?: 0L
    else -> 0L
}
