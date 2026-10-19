package dz.kay.sqlab.engine

/** Compares a student's result with the expected one, the way a teacher would. */
object ResultCompare {
    data class Outcome(
        val correct: Boolean,
        val summary: String,
        val missing: List<List<String>> = emptyList(),
        val extra: List<List<String>> = emptyList(),
    )

    private fun norm(v: Any?): String = when (v) {
        null -> "∅"
        is Double -> OraValues.formatNumber(v, false)
        is Long -> v.toString()
        else -> OraValues.display(v)
    }

    fun compare(expected: RowSet, actual: RowSet, orderMatters: Boolean): Outcome {
        val e = expected.rows.map { r -> r.map(::norm) }
        val a = actual.rows.map { r -> r.map(::norm) }
        if (expected.columns.size != actual.columns.size) {
            return Outcome(false, "Your result has ${actual.columns.size} column(s); ${expected.columns.size} expected.")
        }
        if (orderMatters) {
            if (e == a) return Outcome(true, "Correct: ${a.size} row(s), in the right order.")
            if (e.sortedBy { it.joinToString("\u0001") } == a.sortedBy { it.joinToString("\u0001") })
                return Outcome(false, "The rows are right, but not in the expected order. Check ORDER BY.")
        }
        val remaining = e.groupingBy { it }.eachCount().toMutableMap()
        val extra = ArrayList<List<String>>()
        for (row in a) {
            val c = remaining[row] ?: 0
            if (c > 0) remaining[row] = c - 1 else extra += row
        }
        val missing = remaining.flatMap { (row, c) -> List(c) { row } }
        if (missing.isEmpty() && extra.isEmpty()) return Outcome(true, "Correct: ${a.size} row(s).")
        val parts = ArrayList<String>()
        if (a.size != e.size) parts += "You returned ${a.size} row(s); ${e.size} expected."
        if (missing.isNotEmpty()) parts += "${missing.size} expected row(s) are missing."
        if (extra.isNotEmpty()) parts += "${extra.size} row(s) shouldn't be there."
        if (a.size == e.size && a.toSet().size < a.size && e.toSet().size == e.size) parts += "Some rows repeat: maybe you need DISTINCT."
        return Outcome(false, parts.joinToString(" "), missing.take(5), extra.take(5))
    }
}
