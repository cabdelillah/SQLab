package dz.kay.sqlab.plsql

import dz.kay.sqlab.engine.LogKind
import dz.kay.sqlab.engine.LogLine
import dz.kay.sqlab.engine.Lexer
import dz.kay.sqlab.engine.OraDate
import dz.kay.sqlab.engine.OraException
import dz.kay.sqlab.engine.OracleErrors
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.engine.SqliteError
import dz.kay.sqlab.engine.Tok
import dz.kay.sqlab.engine.TokType
import kotlin.concurrent.Volatile
import kotlin.math.pow
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

// ------------------------------------------------------------------ runtime structures

class Var(val name: String, var type: PlType, var value: Any?, val constant: Boolean, val notNull: Boolean = false, val readOnlyReason: String? = null)

class ExcDef(val name: String, var code: Int? = null)

class CursorState {
    var open = false
    var rows: List<List<Any?>> = emptyList()
    var columns: List<String> = emptyList()
    var index = 0
    var rowcount = 0
    var found: Boolean? = null
    /** For a cursor declared FOR UPDATE: the rowid of each row, for WHERE CURRENT OF. */
    var rowids: List<Any?> = emptyList()
}

class CursorDef(val decl: CursorDecl, val scope: Scope) { val state = CursorState() }

class TriggerCtx(val event: String, val timing: String, val row: Boolean, val table: String)

class Scope(val parent: Scope?, val label: String? = null) {
    // declaration order, so the debugger lists them as they were declared
    val vars: MutableMap<String, Var> = LinkedHashMap()
    val cursors: MutableMap<String, CursorDef> = LinkedHashMap()
    val exceptions = HashMap<String, ExcDef>()
    val subs = HashMap<String, Pair<Subprogram, Scope>>()
    /** TYPE … IS RECORD / TABLE OF … declared here. */
    val types = HashMap<String, TypeDef>()
    var trigger: TriggerCtx? = null

    fun findType(n: String): TypeDef? = types[n] ?: parent?.findType(n)
    fun findVar(n: String): Var? = vars[n] ?: parent?.findVar(n)
    fun findCursor(n: String): CursorDef? = cursors[n] ?: parent?.findCursor(n)
    fun findException(n: String): ExcDef? = exceptions[n] ?: parent?.findException(n)
    fun findSub(n: String): Pair<Subprogram, Scope>? = subs[n] ?: parent?.findSub(n)
    fun findTrigger(): TriggerCtx? = trigger ?: parent?.findTrigger()
    fun findLabel(l: String): Scope? = if (label == l) this else parent?.findLabel(l)
}

/** What the debugger is in: an anonymous block, a procedure or function, or a trigger. [editorStart] is the
 *  editor line of the source's first line, or null when the source is stored in the database. */
class Frame(val name: String, val source: String, val editorStart: Int?)

/** Told about every statement just before it runs (the debugger). */
fun interface Tracer { fun statement(s: Stmt, scope: Scope) }

/** A raised PL/SQL exception travelling up to a handler. */
class PlsqlRaise(val error: OraException, val exc: ExcDef?, val line: Int) : Exception(error.text)

private class ExitSignal(val label: String?) : Exception()
private class ContinueSignal(val label: String?) : Exception()
private class ReturnSignal(val value: Any?) : Exception()

/**
 * Executes PL/SQL on top of a [Session]. Stored procedures, functions and triggers
 * live in the sqlab_objects table of the database.
 */
class PlsqlRuntime(private val session: Session) {
    private val conn get() = session.conn
    private val globals = Scope(null)

    @Volatile var cancelRequested = false
    var maxSteps = 3_000_000L
    var maxSeconds = 20
    private var steps = 0L
    private var started = TimeSource.Monotonic.markNow()
    private var callDepth = 0

    private val mutating = HashSet<String>()
    private var sqlRowcount = 0
    private var sqlFound: Boolean? = null
    private var currentError: OraException? = null
    private var log: MutableList<LogLine>? = null
    private var unitLineOffset = 0

    private val subCache = HashMap<String, Subprogram>()
    private var triggerCache: List<TriggerDef>? = null

    /** The methods of each type body, parsed once. */
    private val bodyCache = HashMap<String, List<MethodDef>>()

    /** A package in use: its variables keep their values for the session, like Oracle's package state. */
    private class PackageState(val scope: Scope, val public: Set<String>)
    private val packages = HashMap<String, PackageState>()
    private var packageSpecs: Map<String, CreatePackageUnit>? = null

    fun invalidate() { subCache.clear(); triggerCache = null; bodyCache.clear(); packages.clear(); packageSpecs = null }

    /** The specification of every valid package, by upper-case name. */
    private fun specs(): Map<String, CreatePackageUnit> = packageSpecs ?: conn.query("SELECT upper(name), source FROM sqlab_objects WHERE type = 'PACKAGE' AND status <> 'INVALID'").rows.mapNotNull { r ->
        (try { Parser(r[1].toString()).parseUnit() } catch (_: OraException) { null } as? CreatePackageUnit)?.let { r[0].toString() to it }
    }.toMap().also { packageSpecs = it }

    fun isPackage(name: String) = name in specs()

    /** What a package announces under [member]: FUNCTION, PROCEDURE, or OTHER (a variable, a type…); null when it has no such member. */
    fun packageMember(pkg: String, member: String): String? = specs()[pkg]?.decls?.firstOrNull { it.name == member }?.let { d ->
        when (d) { is SubprogramSpec -> if (d.isFunction) "FUNCTION" else "PROCEDURE"; is SubprogramDecl -> if (d.sub.isFunction) "FUNCTION" else "PROCEDURE"; else -> "OTHER" }
    }

    /** PKG.FUNC for every function a package announces: SQL may call them. */
    fun packageFunctionNames(): Set<String> = specs().flatMap { (p, u) -> u.decls.filterIsInstance<SubprogramSpec>().filter { it.isFunction }.map { "$p.${it.name}" } }.toSet()

    private fun packageState(name: String): PackageState? {
        packages[name]?.let { return it }
        val spec = specs()[name] ?: run {
            if (conn.query("SELECT 1 FROM sqlab_objects WHERE name = ? AND type = 'PACKAGE'", listOf(name)).rows.isNotEmpty())
                throw OraException(4063, "package \"SQLAB.$name\" has errors", "Fix the package and create it again (SHOW ERRORS lists its errors).")
            return null
        }
        val bodyRow = conn.query("SELECT source, status FROM sqlab_objects WHERE name = ? AND type = 'PACKAGE BODY'", listOf("$name BODY")).rows.firstOrNull()
        if (bodyRow?.get(1) == "INVALID") throw OraException(4063, "package body \"SQLAB.$name\" has errors", "Fix the package body and create it again (SHOW ERRORS lists its errors).")
        val body = bodyRow?.let { Parser(it[0].toString()).parseUnit() as? CreatePackageUnit }
        val scope = Scope(globals)
        val state = PackageState(scope, spec.decls.map { it.name }.toSet())
        packages[name] = state
        try {
            declare(spec.decls, scope)
            if (body != null) { declare(body.decls, scope); body.init?.let { execBlock(it, scope) } }
        } catch (e: Exception) { packages.remove(name); throw e }
        return state
    }

    private fun pkg(name: String): Scope? = if (name in specs() || name in packages) packageState(name)?.scope else null

    /** Set while debugging; null in normal runs, where frames are not kept. */
    var tracer: Tracer? = null
    val frames = ArrayList<Frame>()
    val sqlRowcountNow get() = sqlRowcount

    private inline fun <T> inFrame(name: String, source: () -> String, editorStart: Int?, body: () -> T): T {
        if (tracer == null) return body()
        frames += Frame(name, source(), editorStart)
        try {
            return body()
        } finally {
            frames.removeAt(frames.lastIndex)
        }
    }

    private fun storedSource(name: String): String =
        conn.query("SELECT source FROM sqlab_objects WHERE name = ?", listOf(name)).rows.firstOrNull()?.get(0)?.toString() ?: ""

    // ================================================================== units

    /**
     * Compiles and runs a PL/SQL unit. Returns the feedback message ("PL/SQL procedure
     * successfully completed.", "Procedure P compiled"…). Errors are thrown as OraException
     * with a unit-relative line.
     */
    fun runUnit(text: String, startLine: Int, log: MutableList<LogLine>?): String {
        this.log = log
        unitLineOffset = startLine - 1
        val unit = try {
            Parser(text).parseUnit()
        } catch (e: OraException) {
            if (Lexer.significant(text).firstOrNull()?.isWord("CREATE") == true) return storeInvalid(text, e)
            throw compileError(e)
        }
        return when (unit) {
            is AnonymousUnit -> {
                Checker(session, this).checkBlock(unit.block)?.let { throw compileError(it) }
                resetBudget()
                inFrame("anonymous block", { text }, startLine) { execTop { execBlock(unit.block, Scope(globals)) } }
                "PL/SQL procedure successfully completed."
            }
            is CreateSubprogramUnit -> {
                val sub = unit.sub
                val kind = if (sub.isFunction) "FUNCTION" else "PROCEDURE"
                val exists = conn.query("SELECT type FROM sqlab_objects WHERE name = ?", listOf(sub.name)).rows.firstOrNull()
                if (exists != null && !unit.orReplace) throw OraException(955, "name is already used by an existing object",
                    "Use CREATE OR REPLACE to change an existing ${kind.lowercase()}.")
                val problem = Checker(session, this).checkSubprogram(sub)
                save(sub.name, kind, null, text, problem)
                invalidate()
                compiledMessage(kind, sub.name, problem)
            }
            is CreatePackageUnit -> {
                val kind = if (unit.body) "PACKAGE BODY" else "PACKAGE"
                val key = if (unit.body) unit.name + " BODY" else unit.name
                val exists = conn.query("SELECT type FROM sqlab_objects WHERE name = ?", listOf(key)).rows.firstOrNull()
                if (exists != null && !unit.orReplace) throw OraException(955, "name is already used by an existing object",
                    "Use CREATE OR REPLACE ${kind} to change it.")
                var problem: OraException? = null
                var decls = unit.decls
                if (unit.body) {
                    val spec = specs()[unit.name] ?: throw OraException(304, "cannot compile body of '${unit.name}' without its specification",
                        "Create the package first: CREATE PACKAGE ${unit.name.lowercase()} AS … END; It lists what the package offers; the body holds the code.", prefix = "PLS")
                    problem = spec.decls.filterIsInstance<SubprogramSpec>().firstOrNull { sp -> unit.decls.none { it is SubprogramDecl && it.name == sp.name } }?.let { sp ->
                        OraException(323, "subprogram or cursor '${sp.name}' is declared in a package specification and must be defined in the package body",
                            "The package announces ${sp.name}; write its code in the body.", 1, "PLS")
                    }
                    decls = spec.decls.filter { d -> d !is SubprogramSpec } + unit.decls
                }
                if (problem == null) problem = Checker(session, this).checkPackage(unit.name, decls, unit.init,
                    if (unit.body) specs()[unit.name]!!.decls.filterIsInstance<SubprogramSpec>() else emptyList())
                save(key, kind, null, text, problem)
                invalidate()
                compiledMessage(kind, unit.name, problem)
            }
            is CreateTypeBodyUnit -> {
                val type = session.types.get(unit.type)?.takeIf { it.kind == "OBJECT" }
                    ?: throw OraException(201, "identifier '${unit.type}' must be declared",
                        "A type body gives the code of a type's methods: create the type ${unit.type} first, with its MEMBER FUNCTION / MEMBER PROCEDURE lines.", prefix = "PLS")
                if (type.body != null && !unit.orReplace) throw OraException(955, "name is already used by an existing object",
                    "Use CREATE OR REPLACE TYPE BODY to change it.")
                var problem: OraException? = unit.methods.firstOrNull { m -> type.methods.none { it.name == m.sub.name } }?.let { m ->
                    OraException(539, "subprogram '${m.sub.name}' is declared in an object type body and must be defined in the object type specification",
                        "Announce it in CREATE TYPE ${type.name.lowercase()} first: MEMBER ${if (m.sub.isFunction) "FUNCTION" else "PROCEDURE"} ${m.sub.name.lowercase()}…", m.sub.line, "PLS")
                }
                if (problem == null) problem = type.methods.firstOrNull { sm -> unit.methods.none { it.sub.name == sm.name } }?.let { sm ->
                    OraException(538, "subprogram or cursor '${sm.name}' is declared in an object type specification and must be defined in the object type body",
                        "The type announces ${sm.name}; write its code in this body too.", 1, "PLS")
                }
                if (problem == null) problem = Checker(session, this).checkTypeBody(
                    type.attributes.map { it.first }, session.types.lineage(type.name).flatMap { t -> t.methods.map { it.name } }.toSet(), unit.methods)
                if (problem == null) session.types.setBody(type.name, text)
                compiledMessage("TYPE BODY", type.name, problem)
            }
            is CreateTriggerUnit -> {
                val h = unit.header
                if (session.columnsOf(h.table) == null) throw OraException(942, "table or view does not exist",
                    "The trigger is on ${h.table}, which doesn't exist yet. Create the table first.")
                val exists = conn.query("SELECT type FROM sqlab_objects WHERE name = ?", listOf(h.name)).rows.firstOrNull()
                if (exists != null && !unit.orReplace) throw OraException(4081, "trigger '${h.name}' already exists",
                    "Use CREATE OR REPLACE TRIGGER to change it.")
                val problem = Checker(session, this).checkTrigger(h, unit.block)
                save(h.name, "TRIGGER", h.table, text, problem)
                invalidate()
                compiledMessage("TRIGGER", h.name, problem)
            }
        }
    }

    private fun compiledMessage(kind: String, name: String, problem: OraException?): String {
        val label = kind.lowercase().replaceFirstChar { it.uppercase() }
        val name = name.removeSuffix(" BODY")
        if (problem == null) return "$label ${name.uppercase()} compiled"
        val line = (problem.line ?: 1) + unitLineOffset
        log?.add(LogLine(LogKind.ERROR, "LINE/COL  ERROR\n$line/1     ${problem.oraMessage}", line, problem.hint))
        return "$label ${name.uppercase()} compiled\nErrors: check compiler log"
    }

    private fun storeInvalid(text: String, e: OraException): String {
        val sig = Lexer.significant(text)
        var i = 1
        if (sig.getOrNull(1)?.isWord("OR") == true) i = 3
        while (sig.getOrNull(i)?.isWord("EDITIONABLE", "NONEDITIONABLE") == true) i++
        var kind = sig.getOrNull(i)?.upper ?: "PROCEDURE"
        var name = sig.getOrNull(i + 1)?.text?.uppercase() ?: "UNKNOWN"
        // a type body isn't kept when it has errors; a package body is kept under its own name
        if (kind == "TYPE") throw compileError(e)
        if (kind == "PACKAGE" && name == "BODY") { kind = "PACKAGE BODY"; name = (sig.getOrNull(i + 2)?.text?.uppercase() ?: "UNKNOWN") + " BODY" }
        var table: String? = null
        if (kind == "TRIGGER") table = sig.indexOfFirst { it.isWord("ON") }.let { if (it >= 0) sig.getOrNull(it + 1)?.text else null }
        save(name, kind, table, text, e)
        invalidate()
        return compiledMessage(kind, name, e)
    }

    private fun save(name: String, kind: String, table: String?, source: String, problem: OraException?) {
        val status = if (problem == null) (if (kind == "TRIGGER") "ENABLED" else "VALID") else "INVALID"
        conn.execute("DELETE FROM sqlab_objects WHERE name = ?", listOf(name))
        conn.execute("INSERT INTO sqlab_objects (name, type, table_name, source, status, errors) VALUES (?, ?, ?, ?, ?, ?)",
            listOf(name.uppercase(), kind, table, source, status, problem?.let { "${(it.line ?: 1) + unitLineOffset}: ${it.oraMessage}" }))
    }

    private fun compileError(e: OraException): OraException {
        val line = e.line ?: 1
        return OraException(6550, "line $line, column 1:\n${e.oraMessage}", e.hint, line)
    }

    private fun resetBudget() {
        steps = 0
        started = TimeSource.Monotonic.markNow()
        cancelRequested = false
    }

    private fun <T> execTop(block: () -> T): T {
        try {
            return block()
        } catch (r: PlsqlRaise) {
            val e = r.error
            val text = if (r.exc != null && e.code == 1 && r.exc.code == null)
                "unhandled user-defined exception" else e.text
            val code = if (r.exc != null && e.code == 1 && r.exc.code == null) 6510 else e.code
            val prefix = if (code == 6510) "ORA-06510: PL/SQL: $text" else "${e.codeLabel}: $text"
            throw OraException(code, prefix.substringAfter(": ") + "\nORA-06512: at line ${r.line}", e.hint, r.line, e.prefix)
        } catch (s: ReturnSignal) {
            @Suppress("UNCHECKED_CAST")
            return Unit as T
        } catch (s: ExitSignal) {
            throw OraException(0, "EXIT must appear inside a loop", line = null, prefix = "PLS")
        }
    }

    // ================================================================== budget

    private fun step(line: Int) {
        steps++
        if (cancelRequested) throw PlsqlRaise(OraException(1013, "user requested cancel of current operation"), null, line)
        if (steps % 4096L == 0L || steps > maxSteps) {
            if (steps > maxSteps || started.elapsedNow() > maxSeconds.seconds)
                throw PlsqlRaise(OraException(0, "Execution stopped: the code ran for too long (possible infinite loop)",
                    "Check that your loop's EXIT condition can become true, or that WHILE's condition becomes false."), null, line)
        }
    }

    // ================================================================== blocks

    fun execBlock(block: Block, parent: Scope) {
        val scope = Scope(parent, block.label)
        try {
            declare(block.decls, scope)
            execStmts(block.body, scope)
        } catch (r: PlsqlRaise) {
            handle(block, scope, r)
        } catch (e: OraException) {
            handle(block, scope, PlsqlRaise(e, null, e.line ?: block.line))
        }
    }

    private fun handle(block: Block, scope: Scope, r: PlsqlRaise) {
        val h = block.handlers.firstOrNull { h -> h.names.any { matches(it, r, scope) } } ?: throw r
        val saved = currentError
        currentError = r.error
        try {
            execStmts(h.body, scope)
        } finally {
            currentError = saved
        }
    }

    private val predefined = mapOf(
        "NO_DATA_FOUND" to 1403, "TOO_MANY_ROWS" to 1422, "ZERO_DIVIDE" to 1476, "VALUE_ERROR" to 6502,
        "INVALID_NUMBER" to 1722, "DUP_VAL_ON_INDEX" to 1, "INVALID_CURSOR" to 1001, "CURSOR_ALREADY_OPEN" to 6511,
        "CASE_NOT_FOUND" to 6592, "PROGRAM_ERROR" to 6501, "ROWTYPE_MISMATCH" to 6504, "STORAGE_ERROR" to 6500,
        "LOGIN_DENIED" to 1017, "NOT_LOGGED_ON" to 1012, "TIMEOUT_ON_RESOURCE" to 51, "SUBSCRIPT_BEYOND_COUNT" to 6533,
        "SUBSCRIPT_OUTSIDE_LIMIT" to 6532, "COLLECTION_IS_NULL" to 6531, "ACCESS_INTO_NULL" to 6530, "SELF_IS_NULL" to 30625,
    )

    private fun matches(name: String, r: PlsqlRaise, scope: Scope): Boolean {
        if (name == "OTHERS") return true
        val simple = name.substringAfterLast('.')
        val user = scope.findException(simple) ?: if ('.' in name) pkg(name.substringBefore('.'))?.findException(simple) else null
        if (user != null) {
            if (r.exc === user) return true
            val code = user.code
            return code != null && r.exc == null && (code == -r.error.code || (code == 100 && r.error.code == 1403) || code == r.error.code)
        }
        val code = predefined[simple] ?: return false
        if (r.exc != null && r.exc.code == null) return false
        return r.error.code == code
    }

    private fun declare(decls: List<Decl>, scope: Scope) {
        for (d in decls) {
            when (d) {
                is VarDecl -> {
                    val type = resolveType(d.type, scope, d.line)
                    val coll = type.def as? CollectionDef
                    // an associative array is ready to use; a nested table or a VARRAY is NULL until it is built
                    var v: Any? = if (type.kind == Kind.RECORD) newRecord(type, scope)
                        else if (coll?.kind == "ASSOC") PlCollection(null, assoc = true, stringKeys = coll.stringKeys) else null
                    if (d.init != null) v = PlValues.coerce(eval(d.init, scope), type, d.name)
                    if (d.notNull && v == null) throw PlsqlRaise(OracleErrors.valueError("NULL value assigned to NOT NULL variable"), null, d.line)
                    scope.vars[d.name] = Var(d.name, type, v, d.constant, d.notNull)
                }
                is CursorDecl -> scope.cursors[d.name] = CursorDef(d, scope)
                is ExceptionDecl -> scope.exceptions[d.name] = ExcDef(d.name)
                is ExceptionInit -> {
                    val e = scope.findException(d.name) ?: throw PlsqlRaise(OracleErrors.notDeclared(d.name), null, d.line)
                    e.code = d.code
                }
                is SubprogramDecl -> scope.subs[d.sub.name] = d.sub to scope
                is TypeDecl -> scope.types[d.name] = d.def
                is SubprogramSpec -> {}
            }
        }
    }

    fun resolveType(t: TypeRef, scope: Scope, line: Int): PlType = when (t) {
        is TypeRef.Named -> when (val def = typeDef(t.base, scope)) {
            is RecordDef -> PlType(Kind.RECORD, t.base, fields = def.fields.map { it.name }, def = def)
            is CollectionDef -> PlType(Kind.ANY, t.base, def = def)
            is AliasDef -> resolveType(def.type, scope, line)
            null -> PlType.named(t.base, t.args)
        }
        is TypeRef.Anchored -> {
            val packaged = if (t.parts.size == 2 && scope.findVar(t.parts[0]) == null) pkg(t.parts[0])?.vars?.get(t.parts[1]) else null
            if (packaged != null) packaged.type
            else if (t.parts.size == 1) {
                scope.findVar(t.parts[0])?.type ?: throw PlsqlRaise(OracleErrors.notDeclared(t.parts[0]), null, line)
            } else {
                val table = t.parts[t.parts.size - 2]
                val col = t.parts.last()
                val v = scope.findVar(table)
                if (v != null && v.value is PlRecord) PlType.ANY
                else {
                    val rs = conn.query("SELECT type FROM pragma_table_info(?) WHERE upper(name) = ?", listOf(table, col))
                    if (rs.rows.isEmpty()) {
                        if (session.columnsOf(table) == null) throw PlsqlRaise(OraException(201, "identifier '${t.parts.joinToString(".")}' must be declared",
                            "Table $table doesn't exist.", prefix = "PLS"), null, line)
                        throw PlsqlRaise(OraException(201, "identifier '${t.parts.joinToString(".")}' must be declared",
                            "Table $table has no column $col.", prefix = "PLS"), null, line)
                    }
                    PlType.fromDeclared(rs.rows[0][0]?.toString() ?: "")
                }
            }
        }
        is TypeRef.RowType -> {
            val c = scope.findCursor(t.name)
            val fields = if (c != null) cursorColumns(c, scope) else session.columnsOf(t.name)?.map { it.uppercase() }
                ?: throw PlsqlRaise(OraException(201, "identifier '${t.name}' must be declared", "There's no table or cursor called ${t.name}.", prefix = "PLS"), null, line)
            PlType(Kind.RECORD, "${t.name}%ROWTYPE", fields = fields)
        }
    }

    /** A type declared in the block, or package.type. */
    private fun typeDef(name: String, scope: Scope): TypeDef? =
        if ('.' in name) pkg(name.substringBefore('.'))?.types?.get(name.substringAfter('.')) else scope.findType(name)

    private fun newRecord(type: PlType, scope: Scope): PlRecord {
        val def = type.def as? RecordDef
        return PlRecord(LinkedHashMap<String, Any?>().also { m ->
            if (def == null) type.fields?.forEach { m[it] = null }
            else def.fields.forEach { f ->
                val ft = resolveType(f.type, scope, 0)
                m[f.name] = when {
                    f.default != null -> PlValues.coerce(eval(f.default, scope), ft, f.name)
                    ft.kind == Kind.RECORD -> newRecord(ft, scope)
                    (ft.def as? CollectionDef)?.kind == "ASSOC" -> PlCollection(null, assoc = true, stringKeys = (ft.def as CollectionDef).stringKeys)
                    else -> null
                }
            }
        })
    }

    private fun isCollectionType(t: PlType) = t.def is CollectionDef || session.types.get(t.name)?.isCollection == true

    private fun cursorColumns(c: CursorDef, scope: Scope): List<String> {
        // run with NULL parameters just to learn the column names
        val tmp = Scope(c.scope)
        c.decl.params.forEach { tmp.vars[it.name] = Var(it.name, PlType.ANY, null, false) }
        val (sql, binds) = prepareSql(c.decl.sql, tmp, c.decl.line)
        val rs = session.executeStatement(sql, binds)
        return rs.rows?.columns?.map { it.uppercase() } ?: emptyList()
    }

    // ================================================================== statements

    private fun execStmts(stmts: List<Stmt>, scope: Scope) {
        for (s in stmts) exec(s, scope)
    }

    private fun exec(s: Stmt, scope: Scope) {
        step(s.line)
        tracer?.statement(s, scope)
        try {
            execInner(s, scope)
        } catch (e: OraException) {
            throw PlsqlRaise(e, null, e.line?.takeIf { it > 0 } ?: s.line)
        } catch (e: SqliteError) {
            throw PlsqlRaise(OracleErrors.fromSqlite(e.message ?: ""), null, s.line)
        }
    }

    private fun execInner(s: Stmt, scope: Scope) {
        when (s) {
            is NullStmt -> {}
            is AssignStmt -> assign(s.target, eval(s.value, scope), scope, s.line)
            is IfStmt -> {
                for ((cond, body) in s.branches) {
                    if (PlValues.toBool(eval(cond, scope)) == true) { execStmts(body, scope); return }
                }
                s.elseBody?.let { execStmts(it, scope) }
            }
            is CaseStmt -> {
                val subj = s.subject?.let { eval(it, scope) }
                for ((w, body) in s.whens) {
                    val hit = if (s.subject != null) {
                        val v = eval(w, scope)
                        subj != null && v != null && PlValues.compare(subj, v) == 0
                    } else PlValues.toBool(eval(w, scope)) == true
                    if (hit) { execStmts(body, scope); return }
                }
                val e = s.elseBody ?: throw PlsqlRaise(OraException(6592, "CASE not found while executing CASE statement",
                    "No WHEN matched and there's no ELSE. Add an ELSE branch."), null, s.line)
                execStmts(e, scope)
            }
            is LoopStmt -> loop(s.label) { execStmts(s.body, scope); true }
            is WhileStmt -> loop(s.label) {
                if (PlValues.toBool(eval(s.cond, scope)) != true) false
                else { execStmts(s.body, scope); true }
            }
            is ForNumStmt -> {
                val lo = PlValues.toNumber(eval(s.lo, scope)) ?: throw PlsqlRaise(OracleErrors.valueError("FOR loop bound is NULL"), null, s.line)
                val hi = PlValues.toNumber(eval(s.hi, scope)) ?: throw PlsqlRaise(OracleErrors.valueError("FOR loop bound is NULL"), null, s.line)
                val a = PlValues.roundTo(lo, 0).toLong()
                val b = PlValues.roundTo(hi, 0).toLong()
                val inner = Scope(scope, s.label)
                val v = Var(s.variable, PlType.INTEGER, null, false, readOnlyReason = "loop index")
                inner.vars[s.variable] = v
                val range = if (s.reverse) (b downTo a) else (a..b)
                loopOver(range.asSequence(), s.label) { i -> v.value = i.toDouble(); execStmts(s.body, inner) }
            }
            is ForCursorStmt -> forCursor(s, scope)
            is ExitStmt -> {
                if (s.cond == null || PlValues.toBool(eval(s.cond, scope)) == true) {
                    if (s.isContinue) throw ContinueSignal(s.label) else throw ExitSignal(s.label)
                }
            }
            is ReturnStmt -> throw ReturnSignal(s.value?.let { eval(it, scope) })
            is RaiseStmt -> raise(s, scope)
            is CallStmt -> callProcedure(s.call, scope)
            is OpenStmt -> openCursor(s, scope)
            is FetchStmt -> fetch(s, scope)
            is CloseStmt -> {
                val c = scope.findCursor(s.cursor) ?: throw PlsqlRaise(OracleErrors.notDeclared(s.cursor), null, s.line)
                if (!c.state.open) throw PlsqlRaise(OraException(1001, "invalid cursor", "The cursor isn't open, so it can't be closed."), null, s.line)
                c.state.open = false
            }
            is SqlStmt -> execSql(s, scope)
            is IndexAssignStmt -> assignElement(s, scope)
            is MemberCallStmt -> eval(s.call, scope)
            is ForAllStmt -> {
                val lo = PlValues.toNumber(eval(s.lo, scope)) ?: throw PlsqlRaise(OracleErrors.valueError("FORALL bound is NULL"), null, s.line)
                val hi = PlValues.toNumber(eval(s.hi, scope)) ?: throw PlsqlRaise(OracleErrors.valueError("FORALL bound is NULL"), null, s.line)
                val inner = Scope(scope)
                val v = Var(s.variable, PlType.INTEGER, null, false, readOnlyReason = "FORALL index")
                inner.vars[s.variable] = v
                var total = 0
                for (k in PlValues.roundTo(lo, 0).toLong()..PlValues.roundTo(hi, 0).toLong()) {
                    v.value = k.toDouble()
                    execSql(SqlStmt(s.sql, null, s.line), inner)
                    total += sqlRowcount
                }
                sqlRowcount = total; sqlFound = total > 0
            }
            is ExecImmediateStmt -> execImmediate(s, scope)
            is BlockStmt -> execBlock(s.block, scope)
        }
    }

    private inline fun loop(label: String?, body: () -> Boolean) {
        while (true) {
            try {
                if (!body()) return
            } catch (e: ExitSignal) {
                if (e.label == null || e.label == label) return
                throw e
            } catch (e: ContinueSignal) {
                if (e.label == null || e.label == label) continue
                throw e
            }
        }
    }

    private inline fun <T> loopOver(items: Sequence<T>, label: String?, body: (T) -> Unit) {
        for (it in items) {
            try {
                body(it)
            } catch (e: ExitSignal) {
                if (e.label == null || e.label == label) return
                throw e
            } catch (e: ContinueSignal) {
                if (e.label == null || e.label == label) continue
                throw e
            }
        }
    }

    private fun raise(s: RaiseStmt, scope: Scope) {
        if (s.name == null) {
            val e = currentError ?: throw PlsqlRaise(OraException(0, "RAISE without a name is only allowed inside an exception handler", prefix = "PLS"), null, s.line)
            throw PlsqlRaise(e, null, s.line)
        }
        val simple = s.name.substringAfterLast('.')
        val user = scope.findException(simple) ?: if ('.' in s.name) pkg(s.name.substringBefore('.'))?.findException(simple) else null
        if (user != null) {
            val code = user.code
            val err = if (code != null) OraException(if (code < 0) -code else code, "User-Defined Exception")
            else OraException(1, "User-Defined Exception")
            throw PlsqlRaise(err, user, s.line)
        }
        val code = predefined[simple] ?: throw PlsqlRaise(OracleErrors.notDeclared(s.name), null, s.line)
        val err = when (simple) {
            "NO_DATA_FOUND" -> OracleErrors.noDataFound()
            "TOO_MANY_ROWS" -> OracleErrors.tooManyRows()
            "ZERO_DIVIDE" -> OracleErrors.zeroDivide()
            "VALUE_ERROR" -> OracleErrors.valueError("")
            "INVALID_NUMBER" -> OracleErrors.invalidNumber()
            "DUP_VAL_ON_INDEX" -> OraException(1, "unique constraint violated")
            "INVALID_CURSOR" -> OraException(1001, "invalid cursor")
            "CURSOR_ALREADY_OPEN" -> OraException(6511, "PL/SQL: cursor already open")
            else -> OraException(code, simple)
        }
        throw PlsqlRaise(err, null, s.line)
    }

    // ================================================================== assignment

    private fun assign(target: NameRef, value: Any?, scope: Scope, line: Int) {
        val parts = target.parts
        if (target.bind) {
            val trg = scope.findTrigger()
            val which = parts[0]
            if (trg == null || (which != "NEW" && which != "OLD")) throw PlsqlRaise(OraException(49, "bad bind variable '${target.full}'",
                "Bind variables like :${parts[0]} only exist inside triggers as :NEW and :OLD.", prefix = "PLS"), null, line)
            if (which == "OLD") throw PlsqlRaise(OraException(4085, "cannot change the value of an OLD reference variable"), null, line)
            if (trg.timing == "AFTER") throw PlsqlRaise(OraException(4084, "cannot change NEW values for this trigger type",
                "Only BEFORE … FOR EACH ROW triggers can change :NEW values."), null, line)
            if (trg.event == "DELETE") throw PlsqlRaise(OraException(4084, "cannot change NEW values for this trigger type"), null, line)
            val rec = scope.findVar("NEW")?.value as? PlRecord ?: return
            val field = parts.getOrNull(1) ?: throw PlsqlRaise(OraException(49, "bad bind variable ':NEW'", prefix = "PLS"), null, line)
            if (!rec.fields.containsKey(field)) throw PlsqlRaise(OraException(49, "bad bind variable 'NEW.$field'",
                "The table has no column $field.", prefix = "PLS"), null, line)
            val colType = session.conn.query("SELECT type FROM pragma_table_info(?) WHERE upper(name) = ?", listOf(trg.table, field)).single()
            rec.fields[field] = PlValues.toSql(PlValues.coerce(value, PlType.fromDeclared(colType?.toString() ?: ""), ":NEW.$field"))
            return
        }
        val (variable, path) = assignTarget(parts, scope, line)
        if (path.isEmpty()) {
            if (variable.constant) throw PlsqlRaise(OraException(363, "expression '${variable.name}' cannot be used as an assignment target",
                "${variable.name} is a CONSTANT.", prefix = "PLS"), null, line)
            if (variable.readOnlyReason != null) throw PlsqlRaise(OraException(363, "expression '${variable.name}' cannot be used as an assignment target",
                "${variable.name} is a ${variable.readOnlyReason} and can't be changed.", prefix = "PLS"), null, line)
            val nv = PlValues.coerce(value, variable.type, variable.name)
            if (variable.notNull && nv == null) throw PlsqlRaise(OracleErrors.valueError("NULL value assigned to NOT NULL variable"), null, line)
            variable.value = nv
            return
        }
        // rec.field := x, obj.adr.ville := x
        if (variable.readOnlyReason != null) throw PlsqlRaise(OraException(363, "expression '${parts.joinToString(".")}' cannot be used as an assignment target", prefix = "PLS"), null, line)
        if (variable.value == null && session.types.get(variable.type.name) != null) throw PlsqlRaise(OraException(6530, "Reference to uninitialized composite",
            "${variable.name} is still NULL. Give it a value first: ${variable.name.lowercase()} := ${variable.type.name.lowercase()}(…);"), null, line)
        var rec = variable.value as? PlRecord ?: throw PlsqlRaise(OracleErrors.notDeclared(parts.joinToString(".")), null, line)
        for (f in path.dropLast(1)) rec = PlValues.fromSql(rec.fields[f]) as? PlRecord
            ?: throw PlsqlRaise(OraException(302, "component '$f' must be declared", prefix = "PLS"), null, line)
        val f = path.last()
        if (!rec.fields.containsKey(f)) throw PlsqlRaise(OraException(302, "component '$f' must be declared",
            "${variable.name} has no field $f. Fields: ${rec.fields.keys.joinToString(", ")}.", prefix = "PLS"), null, line)
        rec.fields[f] = storable(value)
    }

    /** A value kept in a record field or a collection element: its own copy when it is a record, an object or a collection. */
    private fun storable(v: Any?): Any? = when (v) { is Long -> v.toDouble(); is PlRecord -> v.copy(); is PlCollection -> v.copy(); else -> v }

    /** The variable an assignment changes and, for rec.field or obj.a.b, the fields below it. */
    private fun assignTarget(parts: List<String>, scope: Scope, line: Int): Pair<Var, List<String>> {
        if (parts.size == 1) return (scope.findVar(parts[0]) ?: throw PlsqlRaise(OracleErrors.notDeclared(parts[0]), null, line)) to emptyList()
        // label.var, rec.field, or package.variable
        scope.findLabel(parts[0])?.let { ls -> ls.vars[parts[1]]?.let { return it to parts.drop(2) } }
        scope.findVar(parts[0])?.let { return it to parts.drop(1) }
        pkg(parts[0])?.vars?.get(parts[1])?.let { return it to parts.drop(2) }
        throw PlsqlRaise(OracleErrors.notDeclared(parts.joinToString(".")), null, line)
    }

    // ================================================================== collections

    private val notAnAttribute = Any()
    private val notAVariable = Any()
    private val collectionMethods = setOf("COUNT", "FIRST", "LAST", "LIMIT", "EXISTS", "NEXT", "PRIOR", "EXTEND", "TRIM", "DELETE")

    private fun uninitialized(line: Int): Nothing = throw PlsqlRaise(OraException(6531, "Reference to uninitialized collection",
        "The collection is still NULL. Build it first with its type's name: v := my_type(); then EXTEND it, or give the values: my_type(1, 2, 3)."), null, line)

    private fun keyOf(c: PlCollection, v: Any?, line: Int): Any {
        if (v == null) throw PlsqlRaise(OraException(6502, "PL/SQL: numeric or value error: NULL index table key value"), null, line)
        return if (c.stringKeys) PlValues.toText(v)!! else PlValues.roundTo(PlValues.toNumber(v)!!, 0).toLong()
    }

    private fun out(k: Any?): Any? = if (k is Long) k.toDouble() else k

    /** Why v(k) can't be read or written: beyond the last element, outside the limits, or deleted. */
    private fun missing(c: PlCollection, k: Any, line: Int): Nothing {
        if (c.assoc) throw PlsqlRaise(OraException(1403, "no data found", "The associative array has no element at index $k. Check it with v.EXISTS($k) first."), null, line)
        val n = k as? Long ?: 0L
        if (n < 1 || (c.limit != null && n > c.limit)) throw PlsqlRaise(OraException(6532, "Subscript outside of limit",
            "Index $n is outside the collection's limits" + (c.limit?.let { " (1 to $it)." } ?: " (it starts at 1).")), null, line)
        if (n > c.last()) throw PlsqlRaise(OraException(6533, "Subscript beyond count",
            "The collection has ${c.last()} element(s), and index $n was used. Call v.EXTEND; to add an element before filling it."), null, line)
        throw PlsqlRaise(OraException(1403, "no data found", "The element at index $n was deleted."), null, line)
    }

    private fun collectionAttr(c: PlCollection, attr: String): Any? = when (attr) {
        "COUNT" -> c.items.size.toDouble()
        "FIRST" -> out(c.keys().firstOrNull())
        "LAST" -> out(c.keys().lastOrNull())
        "LIMIT" -> c.limit?.toDouble()
        else -> notAnAttribute
    }

    /** v.EXISTS(i), v.NEXT(i), v.PRIOR(i), and COUNT / FIRST / LAST written with parentheses. */
    private fun collectionFunction(c: PlCollection, name: String, args: List<Any?>, line: Int): Any? {
        when (name) {
            "EXISTS" -> return args.firstOrNull()?.let { c.items.containsKey(keyOf(c, it, line)) } ?: false
            "NEXT", "PRIOR" -> {
                val k = keyOf(c, args.firstOrNull(), line)
                val keys = c.keys()
                fun cmp(a: Any, b: Any) = if (a is Long && b is Long) a.compareTo(b) else a.toString().compareTo(b.toString())
                return out(if (name == "NEXT") keys.firstOrNull { cmp(it, k) > 0 } else keys.lastOrNull { cmp(it, k) < 0 })
            }
        }
        val v = collectionAttr(c, name)
        if (v === notAnAttribute) throw PlsqlRaise(OraException(302, "component '$name' must be declared",
            "A collection has COUNT, FIRST, LAST, LIMIT, EXISTS(i), NEXT(i), PRIOR(i), and the procedures EXTEND, TRIM and DELETE.", prefix = "PLS"), null, line)
        return v
    }

    /** v.EXTEND, v.TRIM, v.DELETE. */
    private fun collectionProcedure(c: PlCollection, name: String, args: List<Any?>, line: Int) {
        fun count(k: Int, default: Long) = args.getOrNull(k)?.let { PlValues.roundTo(PlValues.toNumber(it)!!, 0).toLong() } ?: default
        when (name) {
            "EXTEND" -> {
                if (c.assoc) throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to 'EXTEND'",
                    "An associative array (INDEX BY) grows by itself: just assign v(i) := value.", prefix = "PLS"), null, line)
                val n = count(0, 1)
                val model = args.getOrNull(1)?.let { c.items[keyOf(c, it, line)] }
                if (c.limit != null && c.last() + n > c.limit) throw PlsqlRaise(OraException(6532, "Subscript outside of limit",
                    "This VARRAY holds at most ${c.limit} elements."), null, line)
                repeat(n.toInt()) { c.append(storable(model)) }
            }
            "TRIM" -> {
                val n = count(0, 1)
                if (n > c.items.size) throw PlsqlRaise(OraException(6533, "Subscript beyond count", "TRIM($n) removes more elements than the collection has (${c.items.size})."), null, line)
                repeat(n.toInt()) { c.items.remove(c.keys().last()) }
            }
            "DELETE" -> when (args.size) {
                0 -> c.items.clear()
                1 -> c.items.remove(keyOf(c, args[0], line))
                else -> { val lo = keyOf(c, args[0], line); val hi = keyOf(c, args[1], line)
                    c.keys().filter { k -> if (k is Long && lo is Long && hi is Long) k in lo..hi else k.toString() >= lo.toString() && k.toString() <= hi.toString() }.forEach { c.items.remove(it) } }
            }
            else -> throw PlsqlRaise(OraException(302, "component '$name' must be declared", "As statements, a collection has EXTEND, TRIM and DELETE.", prefix = "PLS"), null, line)
        }
    }

    /** The variable behind a dotted name (v, rec.field, package.variable), or null. */
    private fun variableOf(parts: List<String>, scope: Scope): Pair<Var, List<String>>? {
        scope.findVar(parts[0])?.let { return it to parts.drop(1) }
        if (parts.size >= 2 && scope.findLabel(parts[0]) == null) pkg(parts[0])?.vars?.get(parts[1])?.let { return it to parts.drop(2) }
        return null
    }

    /** The value a dotted name stands for when it starts with a variable; [notAVariable] otherwise. */
    private fun valueOf(parts: List<String>, scope: Scope): Any? {
        val (v, path) = variableOf(parts, scope) ?: return notAVariable
        var cur: Any? = v.value
        for (f in path) {
            val rec = cur as? PlRecord ?: return notAVariable
            if (!rec.fields.containsKey(f)) return notAVariable
            cur = PlValues.fromSql(rec.fields[f])
        }
        return cur
    }

    /** v(i) := x  and  v(i).field := x */
    private fun assignElement(s: IndexAssignStmt, scope: Scope) {
        val target = variableOf(s.target.parts, scope) ?: throw PlsqlRaise(OracleErrors.notDeclared(s.target.full), null, s.line)
        val c = when (val whole = valueOf(s.target.parts, scope)) {
            is PlCollection -> whole
            null -> uninitialized(s.line)
            else -> throw PlsqlRaise(OraException(308, "this construct is not allowed as the origin of an assignment",
                "${s.target.full} isn't a collection, so it has no elements.", prefix = "PLS"), null, s.line)
        }
        val k = keyOf(c, eval(s.index, scope), s.line)
        val elemType = (target.first.type.def as? CollectionDef)?.takeIf { target.second.isEmpty() }?.let { resolveType(it.element, scope, s.line) }
        val value = eval(s.value, scope)
        if (s.path.isEmpty()) {
            if (!c.assoc && !c.items.containsKey(k)) missing(c, k, s.line)
            c.items[k] = storable(if (elemType != null && elemType.kind != Kind.RECORD) PlValues.coerce(value, elemType, s.target.full) else value)
            return
        }
        var rec = c.items[k] as? PlRecord
        if (rec == null) {
            if (!c.assoc && !c.items.containsKey(k)) missing(c, k, s.line)
            // the first field written creates the record
            rec = if (elemType?.kind == Kind.RECORD) newRecord(elemType, scope) else throw PlsqlRaise(OraException(6530, "Reference to uninitialized composite",
                "Element $k is NULL. Assign it a whole value first."), null, s.line)
            c.items[k] = rec
        }
        for (f in s.path.dropLast(1)) rec = PlValues.fromSql(rec!!.fields[f]) as? PlRecord
            ?: throw PlsqlRaise(OraException(302, "component '$f' must be declared", prefix = "PLS"), null, s.line)
        val f = s.path.last()
        if (!rec!!.fields.containsKey(f)) throw PlsqlRaise(OraException(302, "component '$f' must be declared",
            "The element has no field $f. Fields: ${rec.fields.keys.joinToString(", ")}.", prefix = "PLS"), null, s.line)
        rec.fields[f] = storable(value)
    }

    /** An empty collection of the kind [v] holds, for BULK COLLECT. */
    private fun newCollectionFor(v: Var, line: Int): PlCollection {
        (v.type.def as? CollectionDef)?.let { return PlCollection(null, it.kind == "ASSOC", it.limit, it.stringKeys) }
        session.types.get(v.type.name)?.takeIf { it.isCollection }?.let { return PlCollection(it.name, limit = it.limit) }
        throw PlsqlRaise(OraException(497, "cannot mix between single row and multi-row (BULK) in INTO list",
            "BULK COLLECT INTO fills collections: declare ${v.name} with a type made by TYPE … IS TABLE OF ….", prefix = "PLS"), null, line)
    }

    /** BULK COLLECT INTO: one collection per column, or one collection of rows. */
    private fun bulkInto(targets: List<NameRef>, columns: List<String>, rows: List<List<Any?>>, scope: Scope, line: Int) {
        val vars = targets.map { t -> (variableOf(t.parts, scope)?.takeIf { it.second.isEmpty() }?.first ?: throw PlsqlRaise(OracleErrors.notDeclared(t.full), null, line)) }
        if (vars.size != 1 && vars.size != columns.size) throw PlsqlRaise(OraException(if (vars.size < columns.size) 913 else 947,
            if (vars.size < columns.size) "too many values" else "not enough values",
            "The query returns ${columns.size} column(s) but INTO lists ${vars.size} collection(s)."), null, line)
        val asRows = vars.size == 1 && columns.size > 1
        vars.forEachIndexed { n, v ->
            val c = newCollectionFor(v, line)
            for (row in rows) c.append(if (asRows) PlRecord(LinkedHashMap<String, Any?>().also { m -> columns.forEachIndexed { i, col -> m[col] = PlValues.fromSql(row[i]) } })
                else PlValues.fromSql(row[n]))
            v.value = c
        }
    }

    // ================================================================== expressions

    fun eval(e: Expr, scope: Scope): Any? = when (e) {
        is Lit -> e.value
        is NameRef -> evalName(e, scope)
        is CallExpr -> callFunction(e, scope)
        is Unary -> {
            val v = eval(e.e, scope)
            when (e.op) {
                "NOT" -> PlValues.toBool(v)?.not()
                "-" -> PlValues.toNumber(v)?.let { -it }
                else -> PlValues.toNumber(v)
            }
        }
        is Binary -> evalBinary(e, scope)
        is IsNull -> (eval(e.e, scope) == null) != e.not
        is Between -> {
            val v = eval(e.e, scope); val lo = eval(e.lo, scope); val hi = eval(e.hi, scope)
            val r = and3(cmp3(v, lo) { it >= 0 }, cmp3(v, hi) { it <= 0 })
            if (e.not) r?.not() else r
        }
        is InList -> {
            val v = eval(e.e, scope)
            var r: Boolean? = false
            if (v == null) r = null
            else for (x in e.list) {
                val xv = eval(x, scope)
                if (xv == null) { if (r == false) r = null; continue }
                if (PlValues.compare(v, xv) == 0) { r = true; break }
            }
            if (e.not) r?.not() else r
        }
        is LikeExpr -> {
            val v = PlValues.toText(eval(e.e, scope))
            val pat = PlValues.toText(eval(e.pattern, scope))
            val esc = e.escape?.let { PlValues.toText(eval(it, scope))?.firstOrNull() }
            val r = if (v == null || pat == null) null else PlValues.like(v, pat, esc)
            if (e.not) r?.not() else r
        }
        is CaseExpr -> {
            var result: Any? = null
            var matched = false
            val subj = e.subject?.let { eval(it, scope) }
            for ((w, then) in e.whens) {
                val hit = if (e.subject != null) { val wv = eval(w, scope); subj != null && wv != null && PlValues.compare(subj, wv) == 0 }
                else PlValues.toBool(eval(w, scope)) == true
                if (hit) { result = eval(then, scope); matched = true; break }
            }
            if (!matched) result = e.elseExpr?.let { eval(it, scope) }
            result
        }
        is AttrExpr -> evalAttr(e, scope)
        is Member -> {
            val args = e.args?.map { eval(it.expr, scope) }
            when (val base = eval(e.base, scope)) {
                null -> null
                is PlCollection -> collectionFunction(base, e.name, args ?: emptyList(), e.line)
                is PlRecord -> when {
                    args == null && base.fields.containsKey(e.name) -> PlValues.fromSql(base.fields[e.name])
                    base.typeName != null && session.types.findMethod(base.typeName, e.name) != null ->
                        invokeMethod(base.typeName, e.name, base, CallExpr(listOf(e.name), e.args ?: emptyList(), e.line), scope)
                    else -> throw PlsqlRaise(OraException(302, "component '${e.name}' must be declared",
                        "Fields: ${base.fields.keys.joinToString(", ")}.", prefix = "PLS"), null, e.line)
                }
                else -> throw PlsqlRaise(OraException(302, "component '${e.name}' must be declared", prefix = "PLS"), null, e.line)
            }
        }
    }

    private fun cmp3(a: Any?, b: Any?, test: (Int) -> Boolean): Boolean? =
        if (a == null || b == null) null else test(PlValues.compare(a, b))

    private fun and3(a: Boolean?, b: Boolean?): Boolean? = when {
        a == false || b == false -> false
        a == null || b == null -> null
        else -> true
    }

    private fun or3(a: Boolean?, b: Boolean?): Boolean? = when {
        a == true || b == true -> true
        a == null || b == null -> null
        else -> false
    }

    private fun evalBinary(e: Binary, scope: Scope): Any? {
        when (e.op) {
            "AND" -> {
                val a = PlValues.toBool(eval(e.l, scope))
                if (a == false) return false
                return and3(a, PlValues.toBool(eval(e.r, scope)))
            }
            "OR" -> {
                val a = PlValues.toBool(eval(e.l, scope))
                if (a == true) return true
                return or3(a, PlValues.toBool(eval(e.r, scope)))
            }
        }
        val l = eval(e.l, scope)
        val r = eval(e.r, scope)
        return when (e.op) {
            "||" -> {
                val a = PlValues.toText(l) ?: ""
                val b = PlValues.toText(r) ?: ""
                (a + b).ifEmpty { null }
            }
            "=", "!=", "<", ">", "<=", ">=" -> {
                if (l == null || r == null) null
                else {
                    val c = PlValues.compare(l, r)
                    when (e.op) { "=" -> c == 0; "!=" -> c != 0; "<" -> c < 0; ">" -> c > 0; "<=" -> c <= 0; else -> c >= 0 }
                }
            }
            "+", "-" -> {
                if (l == null || r == null) return null
                if (l is OraDate && r !is OraDate) {
                    val n = PlValues.toNumber(r)!!
                    return l.plusDays(if (e.op == "+") n else -n)
                }
                if (r is OraDate && e.op == "+") return r.plusDays(PlValues.toNumber(l)!!)
                if (l is OraDate && r is OraDate && e.op == "-") return l.asDays() - r.asDays()
                val a = PlValues.toNumber(l)!!; val b = PlValues.toNumber(r)!!
                if (e.op == "+") a + b else a - b
            }
            "*" -> if (l == null || r == null) null else PlValues.toNumber(l)!! * PlValues.toNumber(r)!!
            "/" -> {
                if (l == null || r == null) return null
                val b = PlValues.toNumber(r)!!
                if (b == 0.0) throw PlsqlRaise(OracleErrors.zeroDivide(), null, e.line)
                PlValues.toNumber(l)!! / b
            }
            "MOD" -> if (l == null || r == null) null else Builtins.mod(PlValues.toNumber(l)!!, PlValues.toNumber(r)!!)
            "**" -> if (l == null || r == null) null else PlValues.toNumber(l)!!.pow(PlValues.toNumber(r)!!)
            else -> throw PlsqlRaise(OraException(0, "Unknown operator ${e.op}"), null, e.line)
        }
    }

    private fun evalName(e: NameRef, scope: Scope): Any? {
        val parts = e.parts
        if (e.bind || ((parts[0] == "NEW" || parts[0] == "OLD") && scope.findTrigger() != null && parts.size == 2 && scope.findVar(parts[0]) != null)) {
            val trg = scope.findTrigger()
            if (trg == null || (parts[0] != "NEW" && parts[0] != "OLD"))
                throw PlsqlRaise(OraException(49, "bad bind variable '${e.full}'", "Bind variables only exist inside triggers as :NEW and :OLD.", prefix = "PLS"), null, e.line)
            val rec = scope.findVar(parts[0])?.value as? PlRecord ?: return null
            val f = parts.getOrNull(1) ?: throw PlsqlRaise(OraException(49, "bad bind variable '${e.full}'", prefix = "PLS"), null, e.line)
            if (!rec.fields.containsKey(f)) throw PlsqlRaise(OraException(49, "bad bind variable '${parts[0]}.$f'", "The table has no column $f.", prefix = "PLS"), null, e.line)
            return PlValues.fromSql(rec.fields[f])
        }
        if (parts.size == 1) {
            scope.findVar(parts[0])?.let { return it.value }
            return evalBareWord(parts[0], scope, e.line)
        }
        // label.var
        scope.findLabel(parts[0])?.let { ls -> ls.vars[parts[1]]?.let { v -> return fieldOf(v.value, parts.drop(2), e) } }
        val v = scope.findVar(parts[0])
        if (v != null) {
            // v.attribute, or a method called without parentheses
            try { return fieldOf(v.value, parts.drop(1), e) }
            catch (r: PlsqlRaise) {
                val m = methodTarget(parts, scope) ?: throw r
                return invokeMethod(m.first, m.second, m.third, CallExpr(parts, emptyList(), e.line), scope)
            }
        }
        methodTarget(parts, scope)?.let { m -> return invokeMethod(m.first, m.second, m.third, CallExpr(parts, emptyList(), e.line), scope) }
        // package.variable, package.constant, or a package function without arguments
        pkg(parts[0])?.let { ps ->
            ps.vars[parts[1]]?.let { pv -> return fieldOf(pv.value, parts.drop(2), e) }
            if (parts.size == 2 && ps.subs[parts[1]] != null) return callFunction(CallExpr(parts, emptyList(), e.line), scope)
            throw PlsqlRaise(OraException(302, "component '${parts[1]}' must be declared", "The package ${parts[0]} has no ${parts[1]}.", prefix = "PLS"), null, e.line)
        }
        throw PlsqlRaise(OracleErrors.notDeclared(parts.joinToString(".")), null, e.line)
    }

    private fun fieldOf(value: Any?, path: List<String>, e: NameRef): Any? {
        var cur = value
        for (f in path) {
            if (cur is PlCollection) {
                val a = collectionAttr(cur, f)
                if (a !== notAnAttribute) { cur = a; continue }
            }
            // an attribute of a NULL object is NULL; COUNT of a collection that was never built is an error
            if (cur == null) { if (f in collectionMethods) uninitialized(e.line); return null }
            val rec = cur as? PlRecord ?: throw PlsqlRaise(OraException(302, "component '$f' must be declared", prefix = "PLS"), null, e.line)
            if (!rec.fields.containsKey(f)) throw PlsqlRaise(OraException(302, "component '$f' must be declared",
                "This record has no field $f. Fields: ${rec.fields.keys.joinToString(", ")}.", prefix = "PLS"), null, e.line)
            cur = PlValues.fromSql(rec.fields[f])
        }
        return cur
    }

    private fun evalBareWord(w: String, scope: Scope, line: Int): Any? {
        when (w) {
            "SYSDATE", "SYSTIMESTAMP", "CURRENT_DATE", "LOCALTIMESTAMP", "CURRENT_TIMESTAMP" -> return now()
            "USER" -> return "SQLAB"
            "SQLCODE" -> return (currentError?.sqlcode ?: 0).toDouble()
            "SQLERRM" -> return currentError?.let { sqlerrm(it) } ?: "ORA-0000: normal, successful completion"
            "INSERTING", "UPDATING", "DELETING" -> {
                val trg = scope.findTrigger() ?: throw PlsqlRaise(OracleErrors.notDeclared(w), null, line)
                return trg.event == w.removeSuffix("ING").let { if (it == "INSERT") "INSERT" else if (it == "UPDAT") "UPDATE" else "DELETE" }
            }
        }
        // function without arguments
        if (scope.findSub(w) != null || storedSub(w) != null) return callFunction(CallExpr(listOf(w), emptyList(), line), scope)
        methodTarget(listOf(w), scope)?.let { m -> return invokeMethod(m.first, m.second, m.third, CallExpr(listOf(w), emptyList(), line), scope) }
        throw PlsqlRaise(OracleErrors.notDeclared(w), null, line)
    }

    fun sqlerrm(e: OraException): String = if (e.code == 1 && e.text == "User-Defined Exception") "User-Defined Exception" else e.oraMessage

    fun now(): OraDate = OraDate.parseIso(conn.query("SELECT datetime('now','localtime')").single().toString())!!

    private fun evalAttr(e: AttrExpr, scope: Scope): Any? {
        if (e.target == "SQL") return when (e.attr) {
            "ROWCOUNT" -> sqlRowcount.toDouble()
            "FOUND" -> sqlFound
            "NOTFOUND" -> sqlFound?.not()
            "ISOPEN" -> false
            else -> throw PlsqlRaise(OraException(0, "SQL%${e.attr} isn't supported"), null, e.line)
        }
        val c = scope.findCursor(e.target) ?: throw PlsqlRaise(OracleErrors.notDeclared(e.target), null, e.line)
        val st = c.state
        if (!st.open && e.attr != "ISOPEN") {
            if (e.attr == "ROWCOUNT" || e.attr == "FOUND" || e.attr == "NOTFOUND")
                throw PlsqlRaise(OraException(1001, "invalid cursor", "The cursor ${e.target} isn't open."), null, e.line)
        }
        return when (e.attr) {
            "FOUND" -> st.found
            "NOTFOUND" -> st.found?.not()
            "ROWCOUNT" -> st.rowcount.toDouble()
            "ISOPEN" -> st.open
            else -> throw PlsqlRaise(OraException(0, "${e.target}%${e.attr} isn't supported"), null, e.line)
        }
    }

    // ================================================================== calls

    fun storedSub(name: String): Subprogram? {
        subCache[name]?.let { return it }
        val row = conn.query("SELECT type, source, status FROM sqlab_objects WHERE name = ? AND type IN ('PROCEDURE', 'FUNCTION')", listOf(name)).rows.firstOrNull()
            ?: return null
        if (row[2] == "INVALID") throw OraException(905, "object SQLAB.${name.uppercase()} is invalid",
            "${name.uppercase()} has compilation errors. Fix and re-create it (SHOW ERRORS lists them).", prefix = "PLS")
        val unit = Parser(row[1].toString()).parseUnit() as? CreateSubprogramUnit ?: return null
        subCache[name] = unit.sub
        return unit.sub
    }

    private fun findCallable(parts: List<String>, scope: Scope): Pair<Subprogram, Scope>? {
        // package.subprogram: only what the specification announces can be called from outside
        if (parts.size == 2 && scope.findVar(parts[0]) == null && isPackage(parts[0])) {
            val state = packageState(parts[0]) ?: return null
            val sub = state.scope.subs[parts[1]]
            // a type or a variable of the package isn't a subprogram
            if (sub == null && packageMember(parts[0], parts[1]) == "OTHER") return null
            if (parts[1] !in state.public) {
                if (sub != null) throw OraException(302, "component '${parts[1]}' must be declared",
                    "${parts[1]} is private: the body of ${parts[0]} has it, but the package specification doesn't announce it.", prefix = "PLS")
                return null
            }
            return sub ?: throw OraException(4067, "not executed, package body \"SQLAB.${parts[0]}\" does not exist",
                "The package announces ${parts[1]}, but its code is missing. Write it in CREATE PACKAGE BODY ${parts[0].lowercase()} AS … END;")
        }
        if (parts.size != 1) return null
        scope.findSub(parts[0])?.let { return it }
        return storedSub(parts[0])?.let { it to globals }
    }

    private fun callProcedure(c: CallExpr, scope: Scope) {
        val name = c.full.uppercase()
        when (name) {
            "DBMS_OUTPUT.PUT_LINE" -> { session.dbmsPutLine(outputText(c, scope)); return }
            "DBMS_OUTPUT.PUT" -> { session.dbmsPut(outputText(c, scope)); return }
            "DBMS_OUTPUT.NEW_LINE" -> { session.dbmsNewLine(); return }
            "DBMS_OUTPUT.ENABLE", "DBMS_OUTPUT.DISABLE", "DBMS_LOCK.SLEEP", "DBMS_SESSION.SLEEP" -> return
            "RAISE_APPLICATION_ERROR" -> {
                val code = PlValues.toNumber(eval(c.args.getOrNull(0)?.expr ?: Lit(null, c.line), scope))?.toInt()
                val msg = PlValues.toText(c.args.getOrNull(1)?.let { eval(it.expr, scope) }) ?: ""
                if (code == null || code > -20000 || code < -20999) throw PlsqlRaise(OraException(21000,
                    "error number argument to raise_application_error of $code is out of range",
                    "Use an error number between -20000 and -20999."), null, c.line)
                throw PlsqlRaise(OraException(-code, msg), null, c.line)
            }
        }
        val target = findCallable(c.parts, scope)
        if (target == null && c.parts.size >= 2) {
            // v.EXTEND; v.DELETE(i); v.TRIM;
            val recv = valueOf(c.parts.dropLast(1), scope)
            if (recv is PlCollection) { collectionProcedure(recv, c.parts.last(), c.args.map { eval(it.expr, scope) }, c.line); return }
            if (recv == null && c.parts.last() in collectionMethods) uninitialized(c.line)
        }
        if (target == null) {
            // v.afficher(): a method of an object
            methodTarget(c.parts, scope)?.let { m -> invokeMethod(m.first, m.second, m.third, c, scope); return }
            throw PlsqlRaise(OracleErrors.notDeclared(c.full), null, c.line)
        }
        if (target.first.isFunction) throw PlsqlRaise(OraException(221, "'${target.first.name}' is not a procedure or is undefined",
            "${target.first.name} is a function: use its result, e.g. v := ${target.first.name.lowercase()}(…);", prefix = "PLS"), null, c.line)
        invoke(target.first, target.second, c, scope)
    }

    private fun outputText(c: CallExpr, scope: Scope): String {
        if (c.args.size != 1) throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to '${c.parts.last()}'", prefix = "PLS"), null, c.line)
        val v = eval(c.args[0].expr, scope)
        if (v is Boolean) throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to 'PUT_LINE'",
            "PUT_LINE can't print a BOOLEAN. Use IF b THEN … or CASE WHEN b THEN 'TRUE' ELSE 'FALSE' END.", prefix = "PLS"), null, c.line)
        return PlValues.toText(v) ?: ""
    }

    fun callFunction(c: CallExpr, scope: Scope): Any? {
        // v(i): an element of a collection
        val whole = valueOf(c.parts, scope)
        if (whole is PlCollection) {
            if (c.args.size != 1) throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to '${c.full}'", "An element is written ${c.full.lowercase()}(i), with one index.", prefix = "PLS"), null, c.line)
            val k = keyOf(whole, eval(c.args[0].expr, scope), c.line)
            if (!whole.items.containsKey(k)) missing(whole, k, c.line)
            return PlValues.fromSql(whole.items[k])
        }
        if (whole == null && variableOf(c.parts, scope)?.let { it.second.isEmpty() && isCollectionType(it.first.type) } == true) uninitialized(c.line)
        if (c.parts.size >= 2) {
            // v.EXISTS(i), v.NEXT(i), v.COUNT()
            val recv = valueOf(c.parts.dropLast(1), scope)
            if (recv is PlCollection) return collectionFunction(recv, c.parts.last(), c.args.map { eval(it.expr, scope) }, c.line)
            if (recv == null && c.parts.last() in collectionMethods) { if (c.parts.last() == "EXISTS") return false; uninitialized(c.line) }
        }
        val user = findCallable(c.parts, scope)
        if (user != null) {
            if (!user.first.isFunction) throw PlsqlRaise(OraException(222, "no function with name '${user.first.name}' exists in this scope",
                "${user.first.name} is a procedure: call it as a statement.", prefix = "PLS"), null, c.line)
            return invoke(user.first, user.second, c, scope)
        }
        methodTarget(c.parts, scope)?.let { m -> return invokeMethod(m.first, m.second, m.third, c, scope) }
        // adresse_t('…', '…'): the constructor of a type made with CREATE TYPE
        if (c.parts.size == 1) session.types.get(c.parts[0])?.let { return construct(it, c, scope) }
        // my_list(1, 2, 3): the constructor of a collection type declared in the block or in a package
        (typeDef(c.full, scope) as? CollectionDef)?.let { def ->
            if (def.kind == "ASSOC") throw PlsqlRaise(OraException(222, "no function with name '${c.full}' exists in this scope",
                "An associative array (INDEX BY) has no constructor: assign its elements one by one, v(i) := value.", prefix = "PLS"), null, c.line)
            if (def.limit != null && c.args.size > def.limit) throw PlsqlRaise(OraException(6532, "Subscript outside of limit", "${c.full} holds at most ${def.limit} values."), null, c.line)
            return PlCollection(null, limit = def.limit).also { col -> c.args.forEach { col.append(storable(eval(it.expr, scope))) } }
        }
        val name = c.full.uppercase()
        if (name in Builtins.sqlOnly) throw PlsqlRaise(OraException(204, "function or pseudo-column '$name' may be used inside a SQL statement only",
            if (name == "DECODE") "Use a CASE expression in PL/SQL." else "Aggregates like $name work in a SELECT … INTO.", prefix = "PLS"), null, c.line)
        if (name == "SQLERRM") {
            val code = c.args.firstOrNull()?.let { PlValues.toNumber(eval(it.expr, scope))?.toInt() } ?: return evalBareWord("SQLERRM", scope, c.line)
            return if (code == 0) "ORA-0000: normal, successful completion" else "ORA-" + (-code).toString().padStart(5, '0') + ": "
        }
        if (name == "UPDATING" || name == "INSERTING" || name == "DELETING") {
            val trg = scope.findTrigger() ?: throw PlsqlRaise(OracleErrors.notDeclared(name), null, c.line)
            return trg.event == name.replace("ING", "").let { if (it == "UPDAT") "UPDATE" else if (it == "INSERT") "INSERT" else "DELETE" }
        }
        if (name == "DBMS_RANDOM.VALUE") {
            val lo = c.args.getOrNull(0)?.let { PlValues.toNumber(eval(it.expr, scope)) } ?: 0.0
            val hi = c.args.getOrNull(1)?.let { PlValues.toNumber(eval(it.expr, scope)) } ?: 1.0
            return lo + kotlin.random.Random.nextDouble() * (hi - lo)
        }
        val args = c.args.map { eval(it.expr, scope) }
        return Builtins.call(name, args, this, c.line)
            ?: if (Builtins.known(name)) null else throw PlsqlRaise(OracleErrors.notDeclared(c.full), null, c.line)
    }

    // ================================================================== objects

    private fun construct(type: dz.kay.sqlab.engine.ObjectTypes.UserType, c: CallExpr, scope: Scope): Any? {
        val args = c.args.map { eval(it.expr, scope) }
        if (type.isCollection) {
            if (type.limit != null && args.size > type.limit) throw PlsqlRaise(OraException(6532, "Subscript outside of limit",
                "${type.name} holds at most ${type.limit} values, and ${args.size} were given."), null, c.line)
            return PlCollection(type.name, limit = type.limit).also { col -> args.forEach { col.append(it) } }
        }
        if (type.isIncomplete) throw PlsqlRaise(OracleErrors.notDeclared(type.name), null, c.line)
        if (type.notInstantiable) throw PlsqlRaise(OraException(713, "attempting to instantiate a type that is NOT INSTANTIABLE",
            "${type.name} only serves as a model. Build an object of one of its subtypes.", prefix = "PLS"), null, c.line)
        if (args.size != type.attributes.size) throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to '${type.name}'",
            "${type.name} has ${type.attributes.size} attributes (${type.attributes.joinToString { it.first.lowercase() }}): give one value for each.", prefix = "PLS"), null, c.line)
        return PlRecord(LinkedHashMap<String, Any?>().also { m -> type.attributes.forEachIndexed { i, a -> m[a.first] = args[i] } }, null, type.name)
    }

    private fun typeBody(type: String): List<MethodDef> = bodyCache.getOrPut(type) {
        val src = session.types.get(type)?.body ?: return@getOrPut emptyList()
        (try { Parser(src).parseUnit() } catch (_: OraException) { null } as? CreateTypeBodyUnit)?.methods ?: emptyList()
    }

    /** The object a call like v.method(…) is made on: (its real type, the method, the object), or null when it isn't one. */
    private fun methodTarget(parts: List<String>, scope: Scope): Triple<String, String, PlRecord?>? {
        val types = session.types
        if (parts.size == 1) {
            // inside a method, another method of the same object is called by its name alone
            val self = scope.findVar("SELF")?.value as? PlRecord ?: return null
            val t = self.typeName ?: return null
            return if (types.findMethod(t, parts[0]) != null) Triple(t, parts[0], self) else null
        }
        val method = parts.last()
        val v = scope.findVar(parts[0])
        if (v != null) {
            var cur: Any? = v.value
            for (f in parts.subList(1, parts.size - 1)) cur = PlValues.fromSql((cur as? PlRecord)?.fields?.get(f) ?: return null)
            val rec = cur as? PlRecord
            val t = rec?.typeName ?: v.type.name.takeIf { rec == null && parts.size == 2 && types.get(it)?.kind == "OBJECT" } ?: return null
            return if (types.findMethod(t, method) != null) Triple(t, method, rec) else null
        }
        // type.method(…): a STATIC method
        if (parts.size == 2 && types.get(parts[0])?.kind == "OBJECT" && types.findMethod(parts[0], method) != null) return Triple(parts[0], method, null)
        return null
    }

    /** Runs a method on [self]. The code is the object's real type's, or the nearest one it inherits. */
    private fun invokeMethod(type: String, method: String, self: PlRecord?, c: CallExpr, caller: Scope): Any? {
        var found: Pair<MethodDef, String>? = null
        for (t in session.types.lineage(type)) {
            val same = typeBody(t.name).filter { it.sub.name == method }
            val m = same.firstOrNull { it.sub.params.size == c.args.size } ?: same.firstOrNull()
            if (m != null) { found = m to t.name; break }
        }
        if (found == null) {
            if (session.types.findMethod(type, method) != null) throw PlsqlRaise(OraException(4067, "not executed, type body \"SQLAB.$type\" does not exist",
                "The type announces the method $method, but its code is missing. Write it in CREATE TYPE BODY ${type.lowercase()} AS … END;"), null, c.line)
            throw PlsqlRaise(OraException(302, "component '$method' must be declared", "The type $type has no method $method.", prefix = "PLS"), null, c.line)
        }
        val def = found.first
        val ms = Scope(globals)
        val before = HashMap<String, Any?>()
        if (!def.static) {
            if (self == null) throw PlsqlRaise(OraException(30625, "method dispatch on NULL SELF argument is disallowed",
                "The object is NULL. Give it a value, with its constructor for example, before calling its methods."), null, c.line)
            session.types.get(type)?.attributes?.forEach { (a, _) -> if (!self.fields.containsKey(a)) self.fields[a] = null }
            ms.vars["SELF"] = Var("SELF", PlType.ANY, self, false)
            // the attributes can be read and changed by their name alone
            for ((k, x) in self.fields) { val value = PlValues.fromSql(x); before[k] = value; ms.vars[k] = Var(k, PlType.ANY, value, false) }
        }
        val result = invoke(def.sub, ms, CallExpr(listOf(def.sub.name), c.args, c.line), caller)
        if (self != null && !def.static) for (k in self.fields.keys.toList()) { val x = ms.vars[k]?.value; if (x != before[k]) self.fields[k] = x }
        return result
    }

    /** obj.method(args) found in SQL: [args] are the method's name, the object, then the call's arguments. */
    private fun callMethodFromSql(args: List<Any?>): Any? {
        val method = args.getOrNull(0)?.toString() ?: return null
        val self = PlValues.fromSql(args.getOrNull(1)) as? PlRecord ?: return null
        val type = self.typeName ?: return null
        if (callDepth == 0) resetBudget()
        val call = CallExpr(listOf(method), args.drop(2).map { Arg(null, Lit(PlValues.fromSql(it), 0)) }, 1)
        val static = session.types.findMethod(type, method)?.static == true
        return try {
            PlValues.toSql(invokeMethod(type, method, if (static) null else self, call, Scope(globals)))
        } catch (r: PlsqlRaise) {
            throw OraException(r.error.code, r.error.text + "\nORA-06512: at \"SQLAB.$type\"", r.error.hint, null, r.error.prefix)
        }
    }

    private fun invoke(sub: Subprogram, defScope: Scope, c: CallExpr, caller: Scope): Any? {
        if (callDepth > 200) throw PlsqlRaise(OraException(36, "maximum number of recursive SQL levels (200) exceeded",
            "The subprogram calls itself too many times. Check its stop condition."), null, c.line)
        val scope = Scope(defScope)
        // match arguments
        val byName = c.args.filter { it.name != null }.associateBy { it.name!! }
        val positional = c.args.filter { it.name == null }
        if (positional.size + byName.size > sub.params.size || byName.keys.any { k -> sub.params.none { it.name == k } })
            throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to '${sub.name}'",
                "${sub.name} takes ${sub.params.size} parameter(s): ${sub.params.joinToString { it.name }}.", prefix = "PLS"), null, c.line)
        val outs = ArrayList<Pair<Param, NameRef>>()
        sub.params.forEachIndexed { i, p ->
            val arg = if (i < positional.size) positional[i] else byName[p.name]
            val type = resolveType(p.type, scope, c.line)
            val value: Any? = when {
                p.mode == "OUT" -> null
                arg != null -> PlValues.coerce(eval(arg.expr, caller), type, p.name)
                p.default != null -> PlValues.coerce(eval(p.default, scope), type, p.name)
                else -> throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to '${sub.name}'",
                    "Parameter ${p.name} has no value and no default.", prefix = "PLS"), null, c.line)
            }
            if (p.mode != "IN") {
                val target = arg?.expr as? NameRef ?: throw PlsqlRaise(OraException(363, "expression cannot be used as an assignment target",
                    "${p.name} is an ${p.mode} parameter: pass a variable, not a value.", prefix = "PLS"), null, c.line)
                outs += p to target
            }
            scope.vars[p.name] = Var(p.name, type, value, constant = false, readOnlyReason = if (p.mode == "IN") "IN parameter" else null)
        }
        callDepth++
        var result: Any? = null
        var returned = false
        try {
            // a stored subprogram shows its own source; a nested one is part of the enclosing source
            if (defScope === globals) inFrame(sub.name, { storedSource(sub.name) }, null) { execBlock(sub.block, scope) }
            else inFrame(sub.name, { frames.lastOrNull()?.source ?: "" }, frames.lastOrNull()?.editorStart) { execBlock(sub.block, scope) }
        } catch (r: ReturnSignal) {
            result = r.value; returned = true
        } finally {
            callDepth--
        }
        if (sub.isFunction && !returned) throw PlsqlRaise(OraException(6503, "PL/SQL: Function returned without value",
            "Every path through ${sub.name} must end with RETURN value;"), null, c.line)
        for ((p, target) in outs) assign(target, scope.vars[p.name]?.value, caller, c.line)
        return if (sub.isFunction) PlValues.coerce(result, resolveType(sub.returnType!!, scope, c.line), sub.name) else null
    }

    // ================================================================== cursors

    private fun openCursor(s: OpenStmt, scope: Scope) {
        val c = scope.findCursor(s.cursor) ?: throw PlsqlRaise(OracleErrors.notDeclared(s.cursor), null, s.line)
        if (c.state.open) throw PlsqlRaise(OraException(6511, "PL/SQL: cursor already open", "Close it before opening it again."), null, s.line)
        val rs = runCursorQuery(c, s.args, scope, s.line)
        c.state.apply { open = true; rows = rs.rows; columns = rs.columns.map { it.uppercase() }; index = 0; rowcount = 0; found = null }
    }

    private fun runCursorQuery(c: CursorDef, args: List<Arg>, scope: Scope, line: Int): dz.kay.sqlab.engine.RowSet {
        val inner = Scope(c.scope)
        val params = c.decl.params
        if (args.size > params.size) throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to '${c.decl.name}'", prefix = "PLS"), null, line)
        params.forEachIndexed { i, p ->
            val a = args.getOrNull(i)
            val v = when {
                a != null -> eval(a.expr, scope)
                p.default != null -> eval(p.default, inner)
                else -> throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to '${c.decl.name}'",
                    "The cursor needs a value for ${p.name}.", prefix = "PLS"), null, line)
            }
            inner.vars[p.name] = Var(p.name, resolveType(p.type, inner, line), v, false)
        }
        strictCheck(c.decl.sql)
        val forUpdate = dz.kay.sqlab.engine.ForUpdate.has(c.decl.sql)
        val (sql, binds) = prepareSql(if (forUpdate) dz.kay.sqlab.engine.ForUpdate.withRowid(c.decl.sql) else c.decl.sql, inner, line)
        val rs = session.executeStatement(sql, binds).rows ?: dz.kay.sqlab.engine.RowSet.EMPTY
        if (!forUpdate) { c.state.rowids = emptyList(); return rs }
        // the rowid travels beside the rows, not in them: %ROWTYPE and FETCH see the query's own columns
        c.state.rowids = rs.rows.map { it.last() }
        return dz.kay.sqlab.engine.RowSet(rs.columns.dropLast(1), rs.rows.map { it.dropLast(1) })
    }

    private fun fetch(s: FetchStmt, scope: Scope) {
        val c = scope.findCursor(s.cursor) ?: throw PlsqlRaise(OracleErrors.notDeclared(s.cursor), null, s.line)
        val st = c.state
        if (!st.open) throw PlsqlRaise(OraException(1001, "invalid cursor", "OPEN the cursor before FETCH."), null, s.line)
        if (s.bulk) {
            // every remaining row, or the next LIMIT rows
            val n = s.limit?.let { PlValues.toNumber(eval(it, scope))?.toInt() }
            if (n != null && n < 1) throw PlsqlRaise(OraException(6502, "PL/SQL: numeric or value error", "LIMIT must be at least 1."), null, s.line)
            val to = if (n == null) st.rows.size else minOf(st.rows.size, st.index + n)
            val batch = st.rows.subList(st.index, to)
            st.index = to
            st.rowcount += batch.size
            // %NOTFOUND turns true when the batch isn't full: the usual EXIT test after a LIMIT fetch
            st.found = if (n == null) batch.isNotEmpty() else batch.size == n
            bulkInto(s.targets, st.columns, batch, scope, s.line)
            return
        }
        if (st.index >= st.rows.size) { st.found = false; return }
        val row = st.rows[st.index++]
        st.rowcount++
        st.found = true
        assignRow(s.targets, st.columns, row, scope, s.line)
    }

    private fun assignRow(targets: List<NameRef>, columns: List<String>, row: List<Any?>, scope: Scope, line: Int) {
        if (targets.size == 1) {
            val t = targets[0]
            val v = if (!t.bind && t.parts.size == 1) scope.findVar(t.parts[0]) else null
            if (v != null && v.type.kind == Kind.RECORD) {
                val rec = PlRecord(LinkedHashMap<String, Any?>().also { m -> columns.forEachIndexed { i, col -> m[col] = PlValues.fromSql(row[i]) } })
                v.value = PlValues.coerce(rec, v.type, v.name)
                return
            }
        }
        if (targets.size != row.size) throw PlsqlRaise(OraException(if (targets.size < row.size) 913 else 947,
            if (targets.size < row.size) "too many values" else "not enough values",
            "The query returns ${row.size} column(s) but INTO lists ${targets.size} variable(s)."), null, line)
        targets.forEachIndexed { i, t -> assign(t, PlValues.fromSql(row[i]), scope, line) }
    }

    private fun forCursor(s: ForCursorStmt, scope: Scope) {
        val rs: dz.kay.sqlab.engine.RowSet
        var cdef: CursorDef? = null
        if (s.cursor != null) {
            cdef = scope.findCursor(s.cursor) ?: throw PlsqlRaise(OracleErrors.notDeclared(s.cursor), null, s.line)
            if (cdef.state.open) throw PlsqlRaise(OraException(6511, "PL/SQL: cursor already open"), null, s.line)
            rs = runCursorQuery(cdef, s.args, scope, s.line)
            cdef.state.apply { open = true; rows = rs.rows; columns = rs.columns.map { it.uppercase() }; index = 0; rowcount = 0; found = null }
        } else {
            val (sql, binds) = prepareSql(s.sql!!, scope, s.line)
            rs = session.executeStatement(sql, binds).rows ?: dz.kay.sqlab.engine.RowSet.EMPTY
        }
        val cols = rs.columns.map { it.uppercase() }
        val inner = Scope(scope, s.label)
        val recVar = Var(s.record, PlType(Kind.RECORD, "RECORD", fields = cols), null, false, readOnlyReason = null)
        inner.vars[s.record] = recVar
        try {
            loopOver(rs.rows.asSequence(), s.label) { row ->
                recVar.value = PlRecord(LinkedHashMap<String, Any?>().also { m -> cols.forEachIndexed { i, c -> m[c] = PlValues.fromSql(row[i]) } })
                cdef?.state?.apply { index++; rowcount++; found = true }
                execStmts(s.body, inner)
            }
        } finally {
            cdef?.state?.open = false
        }
    }

    // ================================================================== SQL

    private val sqlKeywords = setOf(
        "SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "NULL", "IS", "IN", "LIKE", "BETWEEN", "AS", "ON", "JOIN",
        "INNER", "LEFT", "RIGHT", "FULL", "OUTER", "CROSS", "GROUP", "BY", "ORDER", "HAVING", "DISTINCT", "UNION",
        "ALL", "INTERSECT", "MINUS", "EXCEPT", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE", "CASE", "WHEN",
        "THEN", "ELSE", "END", "ASC", "DESC", "EXISTS", "ANY", "SOME", "ROWNUM", "SYSDATE", "USER", "DUAL", "COMMIT",
        "ROLLBACK", "FETCH", "FIRST", "NEXT", "ROWS", "ONLY", "OFFSET", "WITH", "NULLS", "LAST", "ESCAPE", "TRUE", "FALSE",
    )

    /**
     * Replaces PL/SQL variables inside SQL with ?N placeholders (columns win over variables,
     * like Oracle). Calls to your own functions are evaluated first.
     */
    fun prepareSql(toks: List<Tok>, scope: Scope, line: Int): Pair<List<Tok>, List<Any?>> {
        val tables = toks.filter { it.type == TokType.WORD && session.columnsOf(it.text) != null }.map { it.upper }.toSet()
        for (t in tables) if (t in mutating) throw OraException(4091, "table SQLAB.$t is mutating, trigger/function may not see it",
            "A FOR EACH ROW trigger can't query or change the table it's defined on. Use :NEW / :OLD instead, or a statement-level trigger.")
        val columns = HashSet<String>()
        tables.forEach { t -> session.columnsOf(t)?.forEach { columns += it.uppercase() } }
        val out = ArrayList<Tok>()
        val binds = ArrayList<Any?>()
        fun bind(v: Any?, like: Tok) {
            binds += PlValues.toSql(v)
            out += Tok(TokType.BIND, "?${binds.size}", like.start, like.end, like.line)
        }
        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            val prev = toks.getOrNull(i - 1)
            val next = toks.getOrNull(i + 1)
            if (t.type == TokType.BIND) {
                val parts = arrayListOf(t.text.substring(1).uppercase())
                var j = i + 1
                while (j + 1 < toks.size && toks[j].isOp(".")) { parts += toks[j + 1].upper; j += 2 }
                bind(evalName(NameRef(parts, true, t.line), scope), t)
                i = j; continue
            }
            if (t.type != TokType.WORD || prev?.isOp(".") == true || prev?.isWord("AS") == true) { out += t; i++; continue }
            // v(i), v(i).field: an element of a collection, evaluated here
            if (next?.isOp("(") == true && t.upper !in tables && scope.findVar(t.upper)?.value is PlCollection) {
                var j = closing(toks, i + 1)
                while (toks.getOrNull(j + 1)?.isOp(".") == true && toks.getOrNull(j + 2)?.type == TokType.WORD) j += 2
                bind(eval(Parser.expression(toks.subList(i, minOf(j + 1, toks.size))), scope), t)
                i = j + 1; continue
            }
            // record.field, object.attribute, collection.COUNT, package.variable, package.function(…)
            if (next?.isOp(".") == true && toks.getOrNull(i + 2)?.type == TokType.WORD) {
                val chain = arrayListOf(t.upper)
                var j = i + 1
                while (toks.getOrNull(j)?.isOp(".") == true && toks.getOrNull(j + 1)?.type == TokType.WORD) { chain += toks[j + 1].upper; j += 2 }
                val isCall = toks.getOrNull(j)?.isOp("(") == true
                val v = scope.findVar(t.upper)
                val mine = t.upper !in tables && ((v != null && (v.value is PlRecord || v.value is PlCollection)) || (v == null && isPackage(t.upper)))
                if (mine && !isCall) { bind(evalName(NameRef(chain, false, t.line), scope), t); i = j; continue }
                if (mine) {
                    val end = closing(toks, j)
                    val callToks = toks.subList(i, minOf(end + 1, toks.size))
                    // with a column among its arguments it is left for the SQL engine, which calls it row by row
                    if (callToks.none { it.type == TokType.WORD && it.upper in columns }) { bind(eval(Parser.expression(callToks), scope), t); i = end + 1; continue }
                }
                out += t; i++; continue
            }
            // your own function called inside SQL: evaluate it here
            if (next?.isOp("(") == true && t.upper !in Builtins.sqlNative && findCallable(listOf(t.upper), scope)?.first?.isFunction == true) {
                var depth = 0
                var j = i + 1
                while (j < toks.size) {
                    if (toks[j].isOp("(")) depth++
                    if (toks[j].isOp(")")) { depth--; if (depth == 0) break }
                    j++
                }
                val callToks = toks.subList(i, minOf(j + 1, toks.size))
                if (callToks.none { it.type == TokType.WORD && it.upper in columns }) {
                    bind(eval(Parser.expression(callToks), scope), t)
                    i = j + 1; continue
                }
                // uses table columns: leave it for the SQL engine, which calls it row by row
                out += t; i++; continue
            }
            if (t.upper !in columns && t.upper !in sqlKeywords && t.upper !in tables && next?.isOp("(") != true) {
                val v = scope.findVar(t.upper)
                if (v != null) {
                    if ((v.value as? PlRecord)?.isObject == false) throw OraException(382, "expression is of wrong type",
                        "Use a field of ${t.upper}, like ${t.upper}.column.", prefix = "PLS")
                    bind(v.value, t); i++; continue
                }
                if (t.upper == "SQLCODE" || t.upper == "SQLERRM") { bind(evalBareWord(t.upper, scope, line), t); i++; continue }
            } else if (t.upper in columns && scope.findVar(t.upper) != null && !warnedShadow.contains(t.upper)) {
                warnedShadow += t.upper
                log?.add(LogLine(LogKind.WARNING, "Variable ${t.upper} has the same name as a column. Inside SQL, Oracle uses the column, not the variable. Prefix variables (v_${t.text.lowercase()}) to avoid surprises.", line + unitLineOffset))
            }
            out += t; i++
        }
        return out to binds
    }

    private val warnedShadow = HashSet<String>()

    /** The index of the ')' that closes the '(' at [open]. */
    private fun closing(toks: List<Tok>, open: Int): Int {
        var depth = 0
        var j = open
        while (j < toks.size) {
            if (toks[j].isOp("(")) depth++
            if (toks[j].isOp(")")) { depth--; if (depth == 0) return j }
            j++
        }
        return toks.size - 1
    }

    private fun strictCheck(toks: List<Tok>) {
        if (!session.strict) return
        session.checks.check(toks).firstOrNull { it.level == dz.kay.sqlab.engine.Level.ERROR && it.error != null }?.let { throw it.error!!.also { e -> e.line = null } }
    }

    private fun execSql(s: SqlStmt, scope: Scope) {
        strictCheck(s.toks)
        val (sql, binds) = prepareSql(currentOf(s.toks, scope, s.line), scope, s.line)
        val outcome = session.executeStatement(sql, binds)
        if (s.into != null && s.bulk) {
            // BULK COLLECT never raises NO_DATA_FOUND: no row gives empty collections
            val rows = outcome.rows ?: dz.kay.sqlab.engine.RowSet.EMPTY
            bulkInto(s.into, rows.columns.map { it.uppercase() }, rows.rows, scope, s.line)
            sqlRowcount = rows.rows.size; sqlFound = rows.rows.isNotEmpty()
            return
        }
        if (s.into != null) {
            val rows = outcome.rows ?: dz.kay.sqlab.engine.RowSet.EMPTY
            if (rows.rows.isEmpty()) { sqlRowcount = 0; sqlFound = false; throw PlsqlRaise(OracleErrors.noDataFound(), null, s.line) }
            if (rows.rows.size > 1) { sqlRowcount = rows.rows.size; sqlFound = true; throw PlsqlRaise(OracleErrors.tooManyRows(), null, s.line) }
            sqlRowcount = 1; sqlFound = true
            assignRow(s.into, rows.columns.map { it.uppercase() }, rows.rows[0], scope, s.line)
        } else {
            sqlRowcount = outcome.changed
            sqlFound = outcome.changed > 0
        }
    }

    /** UPDATE/DELETE … WHERE CURRENT OF c: the row the cursor fetched last, found by its rowid. */
    private fun currentOf(toks: List<Tok>, scope: Scope, line: Int): List<Tok> {
        val at = toks.indices.firstOrNull { toks[it].isWord("CURRENT") && toks.getOrNull(it + 1)?.isWord("OF") == true } ?: return toks
        val name = toks.getOrNull(at + 2)?.upper ?: throw PlsqlRaise(OraException(103, "Encountered the symbol \"end-of-statement\"", prefix = "PLS"), null, line)
        val c = scope.findCursor(name) ?: throw PlsqlRaise(OracleErrors.notDeclared(name), null, line)
        if (!dz.kay.sqlab.engine.ForUpdate.has(c.decl.sql)) throw PlsqlRaise(OraException(404,
            "cursor '$name' must be declared with FOR UPDATE to use with CURRENT OF",
            "Add FOR UPDATE at the end of the cursor's SELECT.", prefix = "PLS"), null, line)
        val st = c.state
        if (!st.open) throw PlsqlRaise(OraException(1001, "invalid cursor", "CURRENT OF needs the cursor open."), null, line)
        if (st.index == 0 || st.index > st.rowids.size) throw PlsqlRaise(OraException(1002, "fetch out of sequence",
            "FETCH a row from the cursor before using CURRENT OF."), null, line)
        val rowid = st.rowids[st.index - 1]
        val t = toks[at]
        return toks.subList(0, at) + listOf(Tok(TokType.WORD, "rowid", t.start, t.end, t.line), Tok(TokType.OP, "=", t.start, t.end, t.line),
            Tok(TokType.NUMBER, rowid.toString(), t.start, t.end, t.line)) + toks.subList(at + 3, toks.size)
    }

    private fun execImmediate(s: ExecImmediateStmt, scope: Scope) {
        val text = PlValues.toText(eval(s.sql, scope))?.trim()?.removeSuffix(";")
            ?: throw PlsqlRaise(OraException(900, "invalid SQL statement"), null, s.line)
        val usingVals = s.using.map { PlValues.toSql(eval(it, scope)) }
        val toks = Lexer.significant(text)
        var n = 0
        val replaced = toks.map { t -> if (t.type == TokType.BIND) { n++; Tok(TokType.BIND, "?$n", t.start, t.end, t.line) } else t }
        if (n != usingVals.size) throw PlsqlRaise(OraException(1008, "not all variables bound"), null, s.line)
        if (toks.firstOrNull()?.isWord("BEGIN", "DECLARE") == true) {
            runUnit(text.let { if (it.endsWith("END")) "$it;" else it }, 1, log)
            return
        }
        val outcome = session.executeStatement(replaced, usingVals)
        session.invalidateSchema()
        if (s.into != null) {
            val rows = outcome.rows ?: dz.kay.sqlab.engine.RowSet.EMPTY
            if (rows.rows.isEmpty()) throw PlsqlRaise(OracleErrors.noDataFound(), null, s.line)
            if (rows.rows.size > 1) throw PlsqlRaise(OracleErrors.tooManyRows(), null, s.line)
            assignRow(s.into, rows.columns.map { it.uppercase() }, rows.rows[0], scope, s.line)
        } else {
            sqlRowcount = outcome.changed; sqlFound = outcome.changed > 0
        }
    }

    /** Calls a stored function from SQL with already-evaluated arguments. */
    fun callStoredFunction(name: String, args: List<Any?>): Any? {
        if (name == "SQLAB_METHOD") return callMethodFromSql(args)
        // regular expressions, which SQLite doesn't have
        if (name in Builtins.regexFunctions) return try {
            PlValues.toSql(Builtins.call(name, args.map { PlValues.fromSql(it) }, this, 1))
        } catch (r: PlsqlRaise) { throw r.error }
        // PKG.FUNC is a package's function
        val sub = (if ('.' in name) findCallable(name.split('.'), globals)?.first else storedSub(name)) ?: throw OraException(904, "\"$name\": invalid identifier")
        if (!sub.isFunction) throw OraException(904, "\"$name\": invalid identifier", "$name is a procedure; only functions can be used in SQL.")
        val top = callDepth == 0
        if (top) resetBudget()
        val call = CallExpr(name.split('.'), args.map { Arg(null, Lit(PlValues.fromSql(it), 0)) }, 1)
        return try {
            PlValues.toSql(callFunction(call, Scope(globals)))
        } catch (r: PlsqlRaise) {
            throw OraException(r.error.code, r.error.text + "\nORA-06512: at \"SQLAB.$name\"", r.error.hint, null, r.error.prefix)
        }
    }

    fun storedFunctionNames(): Set<String> =
        conn.query("SELECT upper(name) FROM sqlab_objects WHERE type = 'FUNCTION' AND status <> 'INVALID'").rows.map { it[0].toString() }.toSet()

    // ================================================================== triggers

    fun triggersFor(table: String): List<TriggerDef> {
        val all = triggerCache ?: loadTriggers().also { triggerCache = it }
        return all.filter { it.table.equals(table, ignoreCase = true) }
    }

    private fun loadTriggers(): List<TriggerDef> {
        val rows = conn.query("SELECT name, source, status FROM sqlab_objects WHERE type = 'TRIGGER'").rows
        return rows.mapNotNull { r ->
            if (r[2] == "INVALID") return@mapNotNull null
            val unit = try { Parser(r[1].toString()).parseUnit() } catch (_: Exception) { null } as? CreateTriggerUnit ?: return@mapNotNull null
            val h = unit.header
            TriggerDef(h.name, h.table, h.timing, h.events, h.ofColumns, h.forEachRow, h.whenCond, unit.block, r[2] != "DISABLED")
        }
    }

    fun checkMutating(table: String) {
        if (table.uppercase() in mutating) throw OraException(4091, "table SQLAB.${table.uppercase()} is mutating, trigger/function may not see it",
            "A FOR EACH ROW trigger can't change the table it's defined on.")
    }

    /** [singleRowInsert]: INSERT … VALUES, where Oracle doesn't treat the table as mutating. */
    fun fireTrigger(t: TriggerDef, event: String, old: Map<String, Any?>?, new: MutableMap<String, Any?>?, singleRowInsert: Boolean = false) {
        val cols = session.columnsOf(t.table)?.map { it.uppercase() } ?: emptyList()
        val scope = Scope(globals)
        scope.trigger = TriggerCtx(event, t.timing, t.forEachRow, t.table)
        if (t.forEachRow) {
            val oldMap: MutableMap<String, Any?> = old?.let { LinkedHashMap(it) } ?: LinkedHashMap<String, Any?>().also { m -> cols.forEach { m[it] = null } }
            val newMap: MutableMap<String, Any?> = new ?: LinkedHashMap<String, Any?>().also { m -> cols.forEach { m[it] = null } }
            scope.vars["OLD"] = Var("OLD", PlType(Kind.RECORD, "OLD", fields = cols), PlRecord(oldMap), false, readOnlyReason = "OLD record")
            scope.vars["NEW"] = Var("NEW", PlType(Kind.RECORD, "NEW", fields = cols), PlRecord(newMap), false)
        }
        if (t.whenCond != null && PlValues.toBool(eval(t.whenCond, scope)) != true) return
        val wasMutating = t.table.uppercase() in mutating
        if (t.forEachRow && !singleRowInsert) mutating += t.table.uppercase()
        val savedOffset = unitLineOffset
        try {
            inFrame("TRIGGER ${t.name}", { storedSource(t.name) }, null) { execTop { execBlock(t.block, scope) } }
        } catch (e: OraException) {
            val msg = e.text.substringBefore("\nORA-06512")
            throw OraException(e.code, msg + "\nORA-06512: at \"SQLAB.${t.name}\", line ${e.line ?: 1}\nORA-04088: error during execution of trigger 'SQLAB.${t.name}'", e.hint, null, e.prefix)
        } finally {
            if (t.forEachRow && !singleRowInsert && !wasMutating) mutating -= t.table.uppercase()
            unitLineOffset = savedOffset
        }
    }
}
