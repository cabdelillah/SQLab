package dz.kay.sqlab.engine

/**
 * The only thing the engine needs from SQLite. Values are Kotlin types:
 * null, Long, Double, String or ByteArray.
 */
interface SqlConnection {
    /** Runs a statement that returns rows. */
    fun query(sql: String, args: List<Any?> = emptyList()): RowSet

    /** Runs a statement that changes data or structure; returns the number of changed rows. */
    fun execute(sql: String, args: List<Any?> = emptyList()): Int

    fun close()
}

data class RowSet(val columns: List<String>, val rows: List<List<Any?>>) {
    val isEmpty get() = rows.isEmpty()
    fun single(): Any? = rows.firstOrNull()?.firstOrNull()

    companion object {
        val EMPTY = RowSet(emptyList(), emptyList())
    }
}

/** Raised by connections when SQLite reports an error. The message is SQLite's own text. */
class SqliteError(message: String) : Exception(message)
