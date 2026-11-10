package dz.kay.sqlab.plsql

import dz.kay.sqlab.engine.Tok

// ------------------------------------------------------------------ types

sealed class TypeRef {
    /** VARCHAR2(20), NUMBER(10,2), DATE, BOOLEAN… */
    data class Named(val base: String, val args: List<Int> = emptyList()) : TypeRef()
    /** t.col%TYPE or v%TYPE */
    data class Anchored(val parts: List<String>) : TypeRef()
    /** t%ROWTYPE or c%ROWTYPE */
    data class RowType(val name: String) : TypeRef()
}

// ------------------------------------------------------------------ expressions

sealed class Expr { abstract val line: Int }

data class Lit(val value: Any?, override val line: Int) : Expr()
/** A name like v, rec.field, pkg.var; [bind] is true for :NEW.x / :OLD.x / :x. */
data class NameRef(val parts: List<String>, val bind: Boolean, override val line: Int) : Expr() {
    val full get() = (if (bind) ":" else "") + parts.joinToString(".")
}
data class Arg(val name: String?, val expr: Expr)
data class CallExpr(val parts: List<String>, val args: List<Arg>, override val line: Int) : Expr() {
    val full get() = parts.joinToString(".")
}
data class Unary(val op: String, val e: Expr, override val line: Int) : Expr()
data class Binary(val op: String, val l: Expr, val r: Expr, override val line: Int) : Expr()
data class IsNull(val e: Expr, val not: Boolean, override val line: Int) : Expr()
data class Between(val e: Expr, val lo: Expr, val hi: Expr, val not: Boolean, override val line: Int) : Expr()
data class InList(val e: Expr, val list: List<Expr>, val not: Boolean, override val line: Int) : Expr()
data class LikeExpr(val e: Expr, val pattern: Expr, val escape: Expr?, val not: Boolean, override val line: Int) : Expr()
data class CaseExpr(val subject: Expr?, val whens: List<Pair<Expr, Expr>>, val elseExpr: Expr?, override val line: Int) : Expr()
/** What follows a call: v(i).field, f(x).attribute, v(i).method(args). [args] is null for a field. */
data class Member(val base: Expr, val name: String, val args: List<Arg>?, override val line: Int) : Expr()
/** cursor%FOUND, SQL%ROWCOUNT… */
data class AttrExpr(val target: String, val attr: String, override val line: Int) : Expr()

// ------------------------------------------------------------------ statements

sealed class Stmt { abstract val line: Int }

data class AssignStmt(val target: NameRef, val value: Expr, override val line: Int) : Stmt()
data class IfStmt(val branches: List<Pair<Expr, List<Stmt>>>, val elseBody: List<Stmt>?, override val line: Int) : Stmt()
data class CaseStmt(val subject: Expr?, val whens: List<Pair<Expr, List<Stmt>>>, val elseBody: List<Stmt>?, override val line: Int) : Stmt()
data class LoopStmt(val label: String?, val body: List<Stmt>, override val line: Int) : Stmt()
data class WhileStmt(val label: String?, val cond: Expr, val body: List<Stmt>, override val line: Int) : Stmt()
data class ForNumStmt(val label: String?, val variable: String, val lo: Expr, val hi: Expr, val reverse: Boolean, val body: List<Stmt>, override val line: Int) : Stmt()
data class ForCursorStmt(
    val label: String?, val record: String, val cursor: String?, val args: List<Arg>, val sql: List<Tok>?,
    val body: List<Stmt>, override val line: Int,
) : Stmt()
data class ExitStmt(val label: String?, val cond: Expr?, val isContinue: Boolean, override val line: Int) : Stmt()
data class NullStmt(override val line: Int) : Stmt()
data class ReturnStmt(val value: Expr?, override val line: Int) : Stmt()
data class RaiseStmt(val name: String?, override val line: Int) : Stmt()
data class CallStmt(val call: CallExpr, override val line: Int) : Stmt()
data class OpenStmt(val cursor: String, val args: List<Arg>, val forSql: List<Tok>?, override val line: Int) : Stmt()
/** [bulk]: FETCH c BULK COLLECT INTO collections [LIMIT n]. */
data class FetchStmt(val cursor: String, val targets: List<NameRef>, override val line: Int, val bulk: Boolean = false, val limit: Expr? = null) : Stmt()
data class CloseStmt(val cursor: String, override val line: Int) : Stmt()
/** SQL inside PL/SQL. [into] holds SELECT … INTO targets. */
data class SqlStmt(val toks: List<Tok>, val into: List<NameRef>?, override val line: Int, val bulk: Boolean = false) : Stmt()
/** v(i) := x;  v(i).field := x; */
data class IndexAssignStmt(val target: NameRef, val index: Expr, val path: List<String>, val value: Expr, override val line: Int) : Stmt()
/** v(i).method(args); */
data class MemberCallStmt(val call: Member, override val line: Int) : Stmt()
/** FORALL i IN lo .. hi dml; */
data class ForAllStmt(val variable: String, val lo: Expr, val hi: Expr, val sql: List<Tok>, override val line: Int) : Stmt()
data class ExecImmediateStmt(val sql: Expr, val into: List<NameRef>?, val using: List<Expr>, override val line: Int) : Stmt()
data class BlockStmt(val block: Block, override val line: Int) : Stmt()

// ------------------------------------------------------------------ declarations

sealed class Decl { abstract val line: Int; abstract val name: String }

data class VarDecl(
    override val name: String, val type: TypeRef, val constant: Boolean, val notNull: Boolean,
    val init: Expr?, override val line: Int,
) : Decl()
data class Param(val name: String, val mode: String, val type: TypeRef, val default: Expr?)
data class CursorDecl(override val name: String, val params: List<Param>, val sql: List<Tok>, override val line: Int) : Decl()
data class ExceptionDecl(override val name: String, override val line: Int) : Decl()
data class ExceptionInit(override val name: String, val code: Int, override val line: Int) : Decl()
/** TYPE name IS RECORD (…) | TABLE OF … | VARRAY(n) OF …, or SUBTYPE name IS …. */
sealed class TypeDef
data class RecordField(val name: String, val type: TypeRef, val default: Expr?)
data class RecordDef(val fields: List<RecordField>) : TypeDef()
/** [kind] is TABLE (nested table), VARRAY, or ASSOC (TABLE OF … INDEX BY …). */
data class CollectionDef(val kind: String, val element: TypeRef, val limit: Int?, val stringKeys: Boolean) : TypeDef()
data class AliasDef(val type: TypeRef) : TypeDef()
data class TypeDecl(override val name: String, val def: TypeDef, override val line: Int) : Decl()
/** A subprogram announced without its code: in a package specification, or a forward declaration. */
data class SubprogramSpec(override val name: String, val isFunction: Boolean, override val line: Int) : Decl()
data class SubprogramDecl(val sub: Subprogram, override val line: Int) : Decl() { override val name get() = sub.name }

data class Handler(val names: List<String>, val body: List<Stmt>, val line: Int)

data class Block(
    val label: String?, val decls: List<Decl>, val body: List<Stmt>, val handlers: List<Handler>, val line: Int,
)

data class Subprogram(
    val name: String,
    val isFunction: Boolean,
    val params: List<Param>,
    val returnType: TypeRef?,
    val block: Block,
    val line: Int,
)

data class TriggerHeader(
    val name: String,
    val timing: String,            // BEFORE / AFTER
    val events: Set<String>,       // INSERT / UPDATE / DELETE
    val ofColumns: Set<String>,
    val table: String,
    val forEachRow: Boolean,
    val whenCond: Expr?,
)

sealed class PlsqlUnit
data class AnonymousUnit(val block: Block) : PlsqlUnit()
data class CreateSubprogramUnit(val sub: Subprogram, val orReplace: Boolean) : PlsqlUnit()
/** One method of CREATE TYPE BODY. */
data class MethodDef(val sub: Subprogram, val static: Boolean)
data class CreateTypeBodyUnit(val type: String, val methods: List<MethodDef>, val orReplace: Boolean) : PlsqlUnit()
/** CREATE PACKAGE name (the specification) or CREATE PACKAGE BODY name; [init] is the body's BEGIN … END part. */
data class CreatePackageUnit(val name: String, val body: Boolean, val decls: List<Decl>, val init: Block?, val orReplace: Boolean) : PlsqlUnit()
data class CreateTriggerUnit(val header: TriggerHeader, val block: Block, val orReplace: Boolean) : PlsqlUnit()

/** A trigger ready to fire. */
data class TriggerDef(
    val name: String,
    val table: String,
    val timing: String,
    val events: Set<String>,
    val ofColumns: Set<String>,
    val forEachRow: Boolean,
    val whenCond: Expr?,
    val block: Block,
    val enabled: Boolean,
)
