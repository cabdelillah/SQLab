package dz.kay.sqlab.plsql

import dz.kay.sqlab.engine.OraException
import dz.kay.sqlab.engine.Session

/**
 * Compile-time checks, like Oracle does before running a block: undeclared identifiers,
 * assignments to constants, EXIT outside loops, bad :NEW/:OLD references…
 * Returns the first problem found (with a unit-relative line), or null.
 */
class Checker(private val session: Session, private val rt: PlsqlRuntime) {

    private class SVar(val constant: Boolean, val readOnly: String?, val fields: Set<String>?)
    private class SScope(val parent: SScope?, val label: String? = null) {
        val vars = HashMap<String, SVar>()
        val cursors = HashSet<String>()
        val exceptions = HashSet<String>()
        val subs = HashMap<String, Subprogram>()
        /** Announced subprograms (a package's, or forward declarations): true for a function. */
        val specs = HashMap<String, Boolean>()
        /** Types declared here: a record's fields, or null for a collection. */
        val types = HashMap<String, Set<String>?>()
        fun spec(n: String): Boolean? = specs[n] ?: parent?.spec(n)
        fun hasType(n: String): Boolean = n in types || parent?.hasType(n) == true
        fun typeFields(n: String): Set<String>? = if (n in types) types[n] else parent?.typeFields(n)
        fun v(n: String): SVar? = vars[n] ?: parent?.v(n)
        fun c(n: String): Boolean = n in cursors || parent?.c(n) == true
        fun e(n: String): Boolean = n in exceptions || parent?.e(n) == true
        fun s(n: String): Subprogram? = subs[n] ?: parent?.s(n)
        fun hasLabel(l: String): SScope? = if (label == l) this else parent?.hasLabel(l)
    }

    private class Problem(val ex: OraException) : Exception()

    private var trigger: TriggerHeader? = null
    private var triggerColumns: Set<String> = emptySet()
    private var inFunction: Boolean? = null
    private var loopDepth = 0
    /** Inside a type body: the type's methods, which are called by their name alone. */
    private var selfMethods: Set<String> = emptySet()
    /** The package being compiled: its own members may be written package.member before it is stored. */
    private var currentPackage: String? = null

    private fun isPackage(n: String) = n == currentPackage || rt.isPackage(n)

    private val predefined = setOf(
        "NO_DATA_FOUND", "TOO_MANY_ROWS", "ZERO_DIVIDE", "VALUE_ERROR", "INVALID_NUMBER", "DUP_VAL_ON_INDEX",
        "INVALID_CURSOR", "CURSOR_ALREADY_OPEN", "CASE_NOT_FOUND", "PROGRAM_ERROR", "ROWTYPE_MISMATCH", "STORAGE_ERROR",
        "LOGIN_DENIED", "NOT_LOGGED_ON", "TIMEOUT_ON_RESOURCE", "SUBSCRIPT_BEYOND_COUNT", "SUBSCRIPT_OUTSIDE_LIMIT",
        "COLLECTION_IS_NULL", "ACCESS_INTO_NULL", "OTHERS",
    )
    private val bareWords = setOf("SYSDATE", "SYSTIMESTAMP", "CURRENT_DATE", "LOCALTIMESTAMP", "CURRENT_TIMESTAMP", "USER", "SQLCODE", "SQLERRM")
    private val builtinProcs = setOf("DBMS_OUTPUT.PUT_LINE", "DBMS_OUTPUT.PUT", "DBMS_OUTPUT.NEW_LINE", "DBMS_OUTPUT.ENABLE",
        "DBMS_OUTPUT.DISABLE", "RAISE_APPLICATION_ERROR", "DBMS_LOCK.SLEEP", "DBMS_SESSION.SLEEP")

    private fun fail(line: Int, code: Int, text: String, hint: String = ""): Nothing =
        throw Problem(OraException(code, text, hint, line, "PLS"))

    fun checkBlock(b: Block): OraException? = guard { block(b, SScope(null, b.label)) }

    fun checkSubprogram(sub: Subprogram): OraException? = guard {
        val sc = SScope(null)
        sc.subs[sub.name] = sub // recursion
        subprogram(sub, sc)
    }

    fun checkTrigger(h: TriggerHeader, b: Block): OraException? = guard {
        trigger = h
        triggerColumns = session.columnsOf(h.table)?.map { it.uppercase() }?.toSet() ?: emptySet()
        val sc = SScope(null)
        if (h.forEachRow) {
            sc.vars["NEW"] = SVar(false, null, triggerColumns)
            sc.vars["OLD"] = SVar(false, "OLD", triggerColumns)
        }
        h.whenCond?.let { expr(it, sc) }
        block(b, SScope(sc, b.label))
    }

    /** [decls] are the specification's and the body's; [announced] the subprograms the specification promises. */
    fun checkPackage(name: String, decls: List<Decl>, init: Block?, announced: List<SubprogramSpec>): OraException? = guard {
        currentPackage = name
        val sc = SScope(null)
        // a package's subprograms may call each other in any order
        for (d in decls) {
            if (d is SubprogramDecl) sc.subs[d.sub.name] = d.sub
            if (d is SubprogramSpec) sc.specs[d.name] = d.isFunction
        }
        announced.forEach { sc.specs[it.name] = it.isFunction }
        block(Block(null, decls, init?.body ?: emptyList(), init?.handlers ?: emptyList(), init?.line ?: 1), sc)
    }

    fun checkTypeBody(attributes: List<String>, methodNames: Set<String>, methods: List<MethodDef>): OraException? = guard {
        selfMethods = methodNames
        for (m in methods) {
            val sc = SScope(null)
            if (!m.static) {
                sc.vars["SELF"] = SVar(false, null, null)
                attributes.forEach { sc.vars[it] = SVar(false, null, null) }
            }
            subprogram(m.sub, sc)
        }
    }

    private inline fun guard(f: () -> Unit): OraException? = try { f(); null } catch (p: Problem) { p.ex } catch (e: OraException) { e }

    private fun subprogram(sub: Subprogram, parent: SScope) {
        val sc = SScope(parent)
        for (p in sub.params) {
            type(p.type, sc, sub.line)
            p.default?.let { expr(it, sc) }
            sc.vars[p.name] = SVar(false, if (p.mode == "IN") "IN parameter" else null, null)
        }
        val saved = inFunction
        val savedLoops = loopDepth
        inFunction = sub.isFunction
        loopDepth = 0
        block(sub.block, SScope(sc, sub.block.label))
        inFunction = saved
        loopDepth = savedLoops
    }

    private fun type(t: TypeRef, sc: SScope, line: Int): Set<String>? {
        when (t) {
            is TypeRef.Anchored -> if (t.parts.size == 1 && sc.v(t.parts[0]) == null)
                fail(line, 201, "identifier '${t.parts[0]}' must be declared")
            else if (t.parts.size == 2 && sc.v(t.parts[0]) == null) {
                val cols = session.columnsOf(t.parts[0]) ?: fail(line, 201, "identifier '${t.parts.joinToString(".")}' must be declared", "Table ${t.parts[0]} doesn't exist.")
                if (cols.none { it.equals(t.parts[1], ignoreCase = true) })
                    fail(line, 201, "identifier '${t.parts.joinToString(".")}' must be declared", "Table ${t.parts[0]} has no column ${t.parts[1]}.")
            }
            is TypeRef.RowType -> {
                if (sc.c(t.name)) return null
                val cols = session.columnsOf(t.name) ?: fail(line, 201, "identifier '${t.name}' must be declared", "There's no table or cursor called ${t.name}.")
                return cols.map { it.uppercase() }.toSet()
            }
            is TypeRef.Named -> return sc.typeFields(t.base)
        }
        return null
    }

    private fun block(b: Block, sc: SScope) {
        for (d in b.decls) {
            when (d) {
                is VarDecl -> {
                    val fields = type(d.type, sc, d.line)
                    d.init?.let { expr(it, sc) }
                    sc.vars[d.name] = SVar(d.constant, null, fields)
                }
                is CursorDecl -> {
                    sc.cursors += d.name
                    val inner = SScope(sc)
                    d.params.forEach { inner.vars[it.name] = SVar(false, "IN parameter", null) }
                }
                is ExceptionDecl -> sc.exceptions += d.name
                is ExceptionInit -> if (!sc.e(d.name)) fail(d.line, 201, "identifier '${d.name}' must be declared")
                is SubprogramDecl -> { sc.subs[d.sub.name] = d.sub; subprogram(d.sub, sc) }
                is SubprogramSpec -> sc.specs[d.name] = d.isFunction
                is TypeDecl -> sc.types[d.name] = (d.def as? RecordDef)?.fields?.map { it.name }?.toSet()
            }
        }
        stmts(b.body, sc)
        for (h in b.handlers) {
            for (n in h.names) {
                val simple = n.substringAfterLast('.')
                if (simple !in predefined && !sc.e(simple) && !('.' in n && isPackage(n.substringBefore('.'))))
                    fail(h.line, 201, "identifier '$n' must be declared", "Declare it with: $n EXCEPTION; in the DECLARE section.")
            }
            stmts(h.body, sc)
        }
    }

    private fun stmts(list: List<Stmt>, sc: SScope) = list.forEach { stmt(it, sc) }

    private fun loopBody(body: List<Stmt>, sc: SScope) {
        loopDepth++
        stmts(body, sc)
        loopDepth--
    }

    private fun stmt(s: Stmt, sc: SScope) {
        when (s) {
            is NullStmt -> {}
            is AssignStmt -> { target(s.target, sc, s.line); expr(s.value, sc) }
            is IfStmt -> { s.branches.forEach { (c, b) -> expr(c, sc); stmts(b, sc) }; s.elseBody?.let { stmts(it, sc) } }
            is CaseStmt -> { s.subject?.let { expr(it, sc) }; s.whens.forEach { (c, b) -> expr(c, sc); stmts(b, sc) }; s.elseBody?.let { stmts(it, sc) } }
            is LoopStmt -> loopBody(s.body, SScope(sc, s.label))
            is WhileStmt -> { expr(s.cond, sc); loopBody(s.body, SScope(sc, s.label)) }
            is ForNumStmt -> {
                expr(s.lo, sc); expr(s.hi, sc)
                val inner = SScope(sc, s.label)
                inner.vars[s.variable] = SVar(false, "loop index", null)
                loopBody(s.body, inner)
            }
            is ForCursorStmt -> {
                if (s.cursor != null && !sc.c(s.cursor)) fail(s.line, 201, "identifier '${s.cursor}' must be declared", "Declare the cursor first: CURSOR ${s.cursor.lowercase()} IS SELECT …;")
                s.args.forEach { expr(it.expr, sc) }
                val inner = SScope(sc, s.label)
                inner.vars[s.record] = SVar(false, null, null)
                loopBody(s.body, inner)
            }
            is ExitStmt -> {
                if (loopDepth == 0) fail(s.line, 376, "illegal EXIT/CONTINUE statement; it must appear inside a loop")
                s.cond?.let { expr(it, sc) }
            }
            is ReturnStmt -> {
                if (inFunction == true && s.value == null) fail(s.line, 503, "RETURN <value> statement required for this return from function")
                if (inFunction != true && s.value != null) fail(s.line, 372, "In a procedure, RETURN statement cannot contain an expression",
                    "Procedures don't return values. Use an OUT parameter, or make it a FUNCTION.")
                s.value?.let { expr(it, sc) }
            }
            is RaiseStmt -> s.name?.let { n ->
                val simple = n.substringAfterLast('.')
                if (simple !in predefined && !sc.e(simple) && !('.' in n && isPackage(n.substringBefore('.')))) fail(s.line, 201, "identifier '$n' must be declared")
            }
            is CallStmt -> call(s.call, sc, asProcedure = true)
            is OpenStmt -> { if (!sc.c(s.cursor)) fail(s.line, 201, "identifier '${s.cursor}' must be declared"); s.args.forEach { expr(it.expr, sc) } }
            is FetchStmt -> { if (!sc.c(s.cursor)) fail(s.line, 201, "identifier '${s.cursor}' must be declared"); s.targets.forEach { target(it, sc, s.line) } }
            is CloseStmt -> if (!sc.c(s.cursor)) fail(s.line, 201, "identifier '${s.cursor}' must be declared")
            is SqlStmt -> s.into?.forEach { target(it, sc, s.line) }
            is IndexAssignStmt -> {
                val p = s.target.parts
                if (sc.v(p[0]) == null && !(p.size >= 2 && isPackage(p[0])))
                    fail(s.line, 201, "identifier '${s.target.full}' must be declared", "Declare the collection in the DECLARE section, or check the spelling.")
                expr(s.index, sc); expr(s.value, sc)
            }
            is MemberCallStmt -> expr(s.call, sc)
            is ForAllStmt -> { expr(s.lo, sc); expr(s.hi, sc) }
            is ExecImmediateStmt -> { expr(s.sql, sc); s.into?.forEach { target(it, sc, s.line) }; s.using.forEach { expr(it, sc) } }
            is BlockStmt -> block(s.block, SScope(sc, s.block.label))
        }
    }

    private fun target(t: NameRef, sc: SScope, line: Int) {
        if (t.bind) { bindRef(t, line, assigning = true); return }
        val p = t.parts
        if (p.size >= 2 && sc.v(p[0]) == null && sc.hasLabel(p[0]) == null && isPackage(p[0])) return
        val v = sc.v(p[0]) ?: sc.hasLabel(p[0])?.let { ls -> p.getOrNull(1)?.let { ls.vars[it] } }
            ?: fail(line, 201, "identifier '${p.joinToString(".")}' must be declared", "Declare it in the DECLARE section, or check the spelling.")
        if (v.constant) fail(line, 363, "expression '${p.joinToString(".")}' cannot be used as an assignment target", "${p[0]} is a CONSTANT.")
        if (v.readOnly != null) fail(line, 363, "expression '${p.joinToString(".")}' cannot be used as an assignment target", "${p[0]} is a ${v.readOnly} and can't be changed.")
        if (p.size == 2 && v.fields != null && p[1] !in v.fields && sc.hasLabel(p[0]) == null)
            fail(line, 302, "component '${p[1]}' must be declared", "Fields of ${p[0]}: ${v.fields.joinToString(", ")}.")
    }

    private fun bindRef(t: NameRef, line: Int, assigning: Boolean) {
        val h = trigger ?: fail(line, 49, "bad bind variable '${t.full}'", "Bind variables (:x) only exist in triggers, as :NEW.column and :OLD.column.")
        val which = t.parts[0]
        if (which != "NEW" && which != "OLD") fail(line, 49, "bad bind variable '${t.full}'", "Inside triggers use :NEW.column or :OLD.column.")
        if (!h.forEachRow) throw Problem(OraException(4082, "NEW or OLD references not allowed in table level triggers",
            "Add FOR EACH ROW to use :NEW and :OLD.", line))
        val col = t.parts.getOrNull(1) ?: fail(line, 49, "bad bind variable '${t.full}'")
        if (col !in triggerColumns) fail(line, 49, "bad bind variable '$which.$col'", "Table ${h.table} has no column $col.")
        if (assigning) {
            if (which == "OLD") throw Problem(OraException(4085, "cannot change the value of an OLD reference variable", "", line))
            if (h.timing == "AFTER") throw Problem(OraException(4084, "cannot change NEW values for this trigger type",
                "Only BEFORE … FOR EACH ROW triggers can change :NEW values.", line))
        }
    }

    private fun call(c: CallExpr, sc: SScope, asProcedure: Boolean) {
        c.args.forEach { expr(it.expr, sc) }
        val full = c.full.uppercase()
        if (asProcedure && full in builtinProcs) return
        // a method of an object variable (or of a collection), a static method, or a sibling method
        if (c.parts.size >= 2 && sc.v(c.parts[0]) != null) return
        if (c.parts.size == 2 && session.types.get(c.parts[0])?.kind == "OBJECT") return
        if (c.parts.size == 1 && c.parts[0] in selfMethods) return
        // package.subprogram, package.collection(i), package.type(…)
        if (c.parts.size >= 2 && isPackage(c.parts[0])) {
            val p = c.parts[0]
            val kind = if (p == currentPackage) "OTHER" else rt.packageMember(p, c.parts[1])
                ?: fail(c.line, 302, "component '${c.parts[1]}' must be declared", "The package $p doesn't announce ${c.parts[1]}. Only what its specification lists can be used from outside.")
            if (asProcedure && kind == "FUNCTION") fail(c.line, 221, "'${c.full}' is not a procedure or is undefined", "${c.full} is a function: use its value, e.g. v := ${c.full.lowercase()}(…);")
            if (!asProcedure && kind == "PROCEDURE") fail(c.line, 222, "no function with name '${c.parts[1]}' exists in this scope", "${c.full} is a procedure: call it on its own line.")
            return
        }
        if (c.parts.size == 1) sc.spec(c.parts[0])?.let { isFunction ->
            if (asProcedure && isFunction) fail(c.line, 221, "'${c.parts[0]}' is not a procedure or is undefined")
            if (!asProcedure && !isFunction) fail(c.line, 222, "no function with name '${c.parts[0]}' exists in this scope")
            return
        }
        if (c.parts.size == 1 && !asProcedure && sc.hasType(c.parts[0])) return // a local collection type's constructor
        if (c.parts.size == 1) {
            val n = c.parts[0]
            val local = sc.s(n)
            val stored = local ?: try { rt.storedSub(n) } catch (e: OraException) { throw Problem(e.also { it.line = c.line }) }
            if (local != null || stored != null) {
                val sub = local ?: stored!!
                if (asProcedure && sub.isFunction) fail(c.line, 221, "'$n' is not a procedure or is undefined", "$n is a function: use its value, e.g. v := ${n.lowercase()}(…);")
                if (!asProcedure && !sub.isFunction) fail(c.line, 222, "no function with name '$n' exists in this scope", "$n is a procedure: call it on its own line.")
                return
            }
            if (!asProcedure && (Builtins.known(n) || n in Builtins.sqlOnly || n in setOf("SQLERRM", "UPDATING", "INSERTING", "DELETING"))) return
            if (sc.c(n)) return // cursor with arguments used in FOR
            if (sc.v(n) != null) return // an element of a collection: v(i)
            if (!asProcedure && session.types.get(n) != null) return // a type's constructor
        }
        if (!asProcedure && full == "DBMS_RANDOM.VALUE") return
        fail(c.line, 201, "identifier '${c.full}' must be declared",
            if (asProcedure) "There's no procedure called ${c.full}. Create it first, or check the spelling." else "There's no function called ${c.full}.")
    }

    private fun expr(e: Expr, sc: SScope) {
        when (e) {
            is Lit -> {}
            is NameRef -> {
                if (e.bind) { bindRef(e, e.line, false); return }
                val p = e.parts
                if (p.size == 1) {
                    if (sc.v(p[0]) != null || p[0] in bareWords) return
                    if (trigger != null && p[0] in setOf("INSERTING", "UPDATING", "DELETING")) return
                    if (sc.s(p[0])?.isFunction == true || p[0] in selfMethods || sc.spec(p[0]) == true) return
                    val stored = try { rt.storedSub(p[0]) } catch (_: OraException) { null }
                    if (stored?.isFunction == true) return
                    fail(e.line, 201, "identifier '${p[0]}' must be declared", "Declare it in the DECLARE section, or check the spelling. Text values need single quotes: '${p[0].lowercase()}'.")
                }
                val v = sc.v(p[0])
                if (v != null) {
                    if (v.fields != null && p[1] !in v.fields) fail(e.line, 302, "component '${p[1]}' must be declared", "Fields of ${p[0]}: ${v.fields.joinToString(", ")}.")
                    return
                }
                if (sc.hasLabel(p[0]) != null) return
                if (trigger != null && (p[0] == "NEW" || p[0] == "OLD")) return
                if (session.types.get(p[0])?.kind == "OBJECT") return // a static method without arguments
                if (isPackage(p[0])) {
                    if (p[0] != currentPackage && rt.packageMember(p[0], p[1]) == null)
                        fail(e.line, 302, "component '${p[1]}' must be declared", "The package ${p[0]} doesn't announce ${p[1]}.")
                    return
                }
                fail(e.line, 201, "identifier '${p.joinToString(".")}' must be declared")
            }
            is CallExpr -> call(e, sc, asProcedure = false)
            is Unary -> expr(e.e, sc)
            is Binary -> { expr(e.l, sc); expr(e.r, sc) }
            is IsNull -> expr(e.e, sc)
            is Between -> { expr(e.e, sc); expr(e.lo, sc); expr(e.hi, sc) }
            is InList -> { expr(e.e, sc); e.list.forEach { expr(it, sc) } }
            is LikeExpr -> { expr(e.e, sc); expr(e.pattern, sc); e.escape?.let { expr(it, sc) } }
            is CaseExpr -> { e.subject?.let { expr(it, sc) }; e.whens.forEach { (a, b) -> expr(a, sc); expr(b, sc) }; e.elseExpr?.let { expr(it, sc) } }
            is AttrExpr -> if (e.target != "SQL" && !sc.c(e.target)) fail(e.line, 201, "identifier '${e.target}' must be declared")
            is Member -> { expr(e.base, sc); e.args?.forEach { expr(it.expr, sc) } }
        }
    }
}
