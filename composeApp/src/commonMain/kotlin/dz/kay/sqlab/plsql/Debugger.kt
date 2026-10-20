package dz.kay.sqlab.plsql

import dz.kay.sqlab.engine.Lang
import dz.kay.sqlab.engine.OraDate
import dz.kay.sqlab.engine.OraValues
import dz.kay.sqlab.engine.RunResult
import dz.kay.sqlab.engine.ScriptUnit
import dz.kay.sqlab.engine.Session

/**
 * Runs PL/SQL for real while recording, before each statement, where it is and what every visible
 * variable and cursor holds. The student then replays the run forwards and backwards.
 */
class Debugger(private val session: Session) {

    /** A variable as shown: [changed] when the statement just before modified it. */
    data class Value(val name: String, val type: String, val text: String, val changed: Boolean)

    data class Step(
        /** Outermost first: anonymous block, then each procedure, function or trigger called. */
        val stack: List<String>,
        val source: String,
        /** Line in [source] of the statement about to run. */
        val line: Int,
        /** The same line in the editor, or null when the source is stored in the database. */
        val editorLine: Int?,
        val vars: List<Value>,
        val cursors: List<Value>,
        val output: List<String>,
    )

    class Trace(val steps: List<Step>, val result: RunResult, val truncated: Boolean)

    fun run(units: List<ScriptUnit>, maxSteps: Int = 2000): Trace {
        val rt = session.plsql
        val steps = ArrayList<Step>()
        var truncated = false
        // values last seen at the same call depth, to mark what each statement changed
        val last = HashMap<List<String>, Map<String, String>>()
        rt.tracer = Tracer { s, scope ->
            if (steps.size >= maxSteps) { truncated = true; return@Tracer }
            val f = rt.frames.lastOrNull() ?: return@Tracer
            val stack = rt.frames.map { it.name }
            val before = last[stack]
            val vars = visibleVars(scope).map { v ->
                val text = show(v.value)
                val name = if (v.name == "NEW" || v.name == "OLD") ":" + v.name else v.name.lowercase()
                Value(name, v.type.name.lowercase(), text, before != null && before[name] != text)
            }
            last[stack] = vars.associate { it.name to it.text }
            steps += Step(stack, f.source, s.line, f.editorStart?.let { it + s.line - 1 }, vars, cursors(scope, rt), session.dbmsSoFar())
        }
        val result = try {
            session.runUnits(units)
        } finally {
            rt.tracer = null
            rt.frames.clear()
        }
        return Trace(steps, result, truncated)
    }

    private fun visibleVars(scope: Scope): List<Var> {
        // inner declarations hide outer ones with the same name; list the outer block first
        val seen = HashSet<String>()
        val groups = generateSequence(scope) { it.parent }.map { sc -> sc.vars.values.filter { seen.add(it.name) } }.toList()
        return groups.asReversed().flatten()
    }

    private fun cursors(scope: Scope, rt: PlsqlRuntime): List<Value> {
        val seen = HashSet<String>()
        val out = ArrayList<Value>()
        for (sc in generateSequence(scope) { it.parent }) for (c in sc.cursors.values) {
            if (!seen.add(c.decl.name)) continue
            val st = c.state
            val text = if (!st.open) Lang.m("closed", "fermé")
            else Lang.m("open, ${st.index} of ${st.rows.size} rows fetched", "ouvert, ${st.index} ligne(s) lue(s) sur ${st.rows.size}") +
                (st.found?.let { ", %FOUND = " + if (it) "TRUE" else "FALSE" } ?: "")
            out += Value(c.decl.name.lowercase(), "cursor", text, false)
        }
        out += Value("SQL%ROWCOUNT", "", rt.sqlRowcountNow.toString(), false)
        return out
    }

    companion object {
        /** A value as Oracle would print it, quoted when it is text so blanks and NULL are visible. */
        fun show(v: Any?): String = when (v) {
            null -> "NULL"
            is String -> "'$v'"
            is Double -> OraValues.formatNumber(v, true)
            is Long, is Int -> v.toString()
            is Boolean -> if (v) "TRUE" else "FALSE"
            is OraDate -> OraValues.formatDate(v, PlValues.defaultDateFormat)
            is PlRecord -> v.fields.entries.joinToString(", ", "(", ")") { (k, x) -> "${k.lowercase()} = ${show(x)}" }
            else -> v.toString()
        }
    }
}
