@file:OptIn(ExperimentalJsExport::class)

package dz.kay.sqlab.vscode

import dz.kay.sqlab.app.Samples
import dz.kay.sqlab.engine.Completion
import dz.kay.sqlab.engine.Lang
import dz.kay.sqlab.engine.Level
import dz.kay.sqlab.engine.Merise
import dz.kay.sqlab.engine.Lexer
import dz.kay.sqlab.engine.OraException
import dz.kay.sqlab.engine.OraValues
import dz.kay.sqlab.engine.RowSet
import dz.kay.sqlab.engine.RunResult
import dz.kay.sqlab.engine.ScriptSplitter
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.engine.SqlConnection
import dz.kay.sqlab.engine.SqliteError
import dz.kay.sqlab.engine.UnitKind
import dz.kay.sqlab.plsql.AnonymousUnit
import dz.kay.sqlab.plsql.Checker
import dz.kay.sqlab.plsql.CreateSubprogramUnit
import dz.kay.sqlab.plsql.CreateTriggerUnit
import dz.kay.sqlab.plsql.Parser

/** SQLite through sql.js (SQLite compiled to WebAssembly). [db] is a sql.js Database. */
class SqlJsConnection(private val db: dynamic) : SqlConnection {
    private val dml = setOf("INSERT", "UPDATE", "DELETE", "REPLACE")

    private fun jsValue(v: Any?): Any? = when (v) {
        null -> null
        is Long -> v.toDouble()
        is Int -> v.toDouble()
        is Double -> v
        is Float -> v.toDouble()
        is Boolean -> if (v) 1 else 0
        is ByteArray -> js("new Uint8Array(v.buffer, v.byteOffset, v.length)")
        else -> v.toString()
    }

    private fun kotlinValue(v: dynamic): Any? = when (jsTypeOf(v)) {
        "bigint" -> v.toString().unsafeCast<String>().toLong()   // INTEGER
        "number" -> v.unsafeCast<Double>()                       // REAL
        "string" -> v.unsafeCast<String>()
        "object" -> if (v == null) null else js("new Int8Array(v.buffer, v.byteOffset, v.length)").unsafeCast<ByteArray>()
        else -> null
    }

    private fun prepare(sql: String, args: List<Any?>): dynamic {
        val st = try { db.prepare(sql) } catch (e: Throwable) { throw SqliteError(e.message ?: e.toString()) }
        // like the bundled driver: values beyond the placeholders are ignored
        var values = args.map { jsValue(it) }
        while (true) {
            try {
                if (values.isNotEmpty()) st.bind(values.toTypedArray())
                return st
            } catch (e: Throwable) {
                val m = e.message ?: ""
                if (values.isEmpty() || !m.contains("range", ignoreCase = true)) { st.free(); throw SqliteError(m) }
                values = values.dropLast(1)
            }
        }
    }

    override fun query(sql: String, args: List<Any?>): RowSet {
        val st = prepare(sql, args)
        try {
            val cols = (st.getColumnNames().unsafeCast<Array<String>>()).toList()
            val rows = ArrayList<List<Any?>>()
            val opts: dynamic = js("({useBigInt: true})")
            while (step(st)) {
                val r = st.get(null, opts).unsafeCast<Array<dynamic>>()
                rows += r.map { kotlinValue(it) }
            }
            return RowSet(cols, rows)
        } finally {
            st.free()
        }
    }

    private fun step(st: dynamic): Boolean = try { st.step().unsafeCast<Boolean>() } catch (e: Throwable) { throw SqliteError(e.message ?: e.toString()) }

    override fun execute(sql: String, args: List<Any?>): Int {
        val st = prepare(sql, args)
        try {
            while (step(st)) { /* drain */ }
        } finally {
            st.free()
        }
        val first = sql.trimStart().takeWhile { it.isLetter() }.uppercase()
        if (first !in dml) return 0
        return (query("SELECT changes()").single() as? Long)?.toInt() ?: 0
    }

    override fun close() { db.close() }
}

/**
 * What the VS Code extension calls. Results are plain JavaScript objects so TypeScript can use them
 * directly; values are already formatted the way the app shows them.
 */
@JsExport
class SqlabEngine(db: dynamic) {
    private val session = Session(SqlJsConnection(db))

    /** sql.js reopens the database when it saves it: SQLite settings must be applied again. */
    fun reopened() = session.applyPragmas()

    fun setFrench(on: Boolean) { Lang.french = on }
    fun setStrict(on: Boolean) { session.strict = on }

    /** True while INSERT/UPDATE/DELETE wait for COMMIT: the file isn't saved then, like Oracle. */
    fun inTransaction(): Boolean = session.inTransaction

    fun runScript(text: String): dynamic = result(session.run(text))
    fun runSelection(text: String, start: Int, end: Int): dynamic = result(session.run(text, start until end))
    fun runStatement(text: String, offset: Int): dynamic = result(session.runAt(text, offset))

    /** The live Oracle checks, as the app's Problems tab shows them. */
    fun check(text: String): Array<dynamic> {
        val out = ArrayList<dynamic>()
        fun add(line: Int, error: Boolean, message: String, hint: String) {
            val o: dynamic = js("({})")
            o.line = line; o.error = error; o.message = message; o.hint = hint
            out.add(o)
        }
        for (m in ScriptSplitter.missingTerminators(text))
            add(m.line, false, Lang.m("Missing ; at the end of this statement", "Il manque ; à la fin de cette instruction"),
                Lang.m("Without it, this statement runs on into the one on line ${m.nextLine}.", "Sans lui, cette instruction se poursuit dans celle de la ligne ${m.nextLine}."))
        for (u in ScriptSplitter.split(text)) {
            try {
                when (u.kind) {
                    UnitKind.SQL -> session.checks.check(Lexer.significant(u.text)).forEach { f ->
                        add(u.startLine + f.line - 1, f.level == Level.ERROR, f.message, f.error?.hint ?: "")
                    }
                    UnitKind.PLSQL -> {
                        val unit = try { Parser(u.text).parseUnit() } catch (e: OraException) {
                            add(u.startLine + (e.line ?: 1) - 1, true, e.oraMessage, e.hint); null
                        }
                        val checker = Checker(session, session.plsql)
                        val problem = when (unit) {
                            is AnonymousUnit -> checker.checkBlock(unit.block)
                            is CreateSubprogramUnit -> checker.checkSubprogram(unit.sub)
                            is CreateTriggerUnit -> if (session.columnsOf(unit.header.table) != null) checker.checkTrigger(unit.header, unit.block) else null
                            // a package or a type body is checked when it is run
                            else -> null
                        }
                        problem?.let { add(u.startLine + (it.line ?: 1) - 1, true, it.oraMessage, it.hint) }
                    }
                    UnitKind.COMMAND -> {}
                }
            } catch (_: Throwable) {}
        }
        return out.toTypedArray()
    }

    /** Autocomplete at [offset]: the replaced range and the suggestions, best first. */
    fun complete(text: String, offset: Int): dynamic {
        val (range, list) = Completion(session).suggest(text, offset, 50)
        val o: dynamic = js("({})")
        o.start = range.first
        o.end = range.last + 1
        o.items = list.map { s ->
            val i: dynamic = js("({})")
            i.label = s.label; i.insert = s.insert; i.kind = s.kind; i.detail = s.detail
            i
        }.toTypedArray()
        return o
    }

    fun tables(): Array<String> = session.userTables().toTypedArray()

    /** The MCD read back from keys and foreign keys, as the app's Models tab shows it. */
    fun mcd(): dynamic {
        val m = Merise.mcd(session.schema())
        val o: dynamic = js("({})")
        o.entities = m.entities.map { e ->
            val j: dynamic = js("({})")
            j.name = e.name
            j.attributes = e.attributes.map { a -> val k: dynamic = js("({})"); k.name = a.name; k.identifier = a.identifier; k }.toTypedArray()
            j
        }.toTypedArray()
        o.associations = m.associations.map { a ->
            val j: dynamic = js("({})")
            j.id = a.id; j.name = a.defaultName; j.isa = a.isa; j.constraint = a.constraint
            j.legs = a.legs.map { l -> val k: dynamic = js("({})"); k.entity = l.entity; k.cardinality = l.cardinality; k }.toTypedArray()
            j.attributes = a.attributes.toTypedArray()
            j
        }.toTypedArray()
        return o
    }

    /** The MLD: TABLE (_key_, column, #foreign_key), as structure and as text to copy. */
    fun mld(): dynamic {
        val tables = Merise.mld(session.schema())
        val o: dynamic = js("({})")
        o.text = Merise.mldText(tables)
        o.tables = tables.map { t ->
            val j: dynamic = js("({})")
            j.name = t.name
            j.columns = t.columns.map { c ->
                val k: dynamic = js("({})"); k.name = c.name; k.primaryKey = c.primaryKey; k.references = c.references; k
            }.toTypedArray()
            j
        }.toTypedArray()
        return o
    }

    fun close() = session.conn.close()

    private fun result(r: RunResult): dynamic {
        val o: dynamic = js("({})")
        o.hasErrors = r.hasErrors
        o.grids = r.grids.map { g ->
            val j: dynamic = js("({})")
            j.title = g.title; j.line = g.line; j.totalRows = g.totalRows; j.millis = g.millis.toDouble()
            j.columns = g.columns.toTypedArray()
            j.rows = g.rows.map { row -> row.map { v -> if (v == null) null else OraValues.display(v) }.toTypedArray() }.toTypedArray()
            j
        }.toTypedArray()
        o.log = r.log.map { l ->
            val j: dynamic = js("({})")
            j.kind = l.kind.name; j.text = l.text; j.line = l.line; j.hint = l.hint
            j
        }.toTypedArray()
        return o
    }
}

/** The course's sample database (commandes: client, article, commande, ligne_cmd). */
@JsExport
fun sampleDatabaseScript(): String = Samples.sampleDatabase
