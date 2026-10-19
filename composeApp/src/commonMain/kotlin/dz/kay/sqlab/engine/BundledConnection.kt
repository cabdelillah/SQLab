package dz.kay.sqlab.engine

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

/**
 * SQLite bundled inside the app (same version on Android and iPhone), through androidx.sqlite.
 */
class BundledConnection(path: String) : SqlConnection {
    private val conn: SQLiteConnection = BundledSQLiteDriver().open(path)

    private companion object {
        const val TYPE_INTEGER = 1
        const val TYPE_FLOAT = 2
        const val TYPE_TEXT = 3
        const val TYPE_BLOB = 4
        const val TYPE_NULL = 5
        val dml = setOf("INSERT", "UPDATE", "DELETE", "REPLACE")
    }

    private fun clean(e: Throwable): SqliteError {
        val msg = e.message ?: e.toString()
        val m = Regex("message: (.*)$", RegexOption.MULTILINE).find(msg)?.groupValues?.get(1) ?: msg
        return SqliteError(m.trim())
    }

    private fun bindAll(st: SQLiteStatement, args: List<Any?>) {
        args.forEachIndexed { i, v ->
            val idx = i + 1
            try {
                when (v) {
                    null -> st.bindNull(idx)
                    is Long -> st.bindLong(idx, v)
                    is Int -> st.bindLong(idx, v.toLong())
                    is Double -> st.bindDouble(idx, v)
                    is Float -> st.bindDouble(idx, v.toDouble())
                    is Boolean -> st.bindLong(idx, if (v) 1 else 0)
                    is ByteArray -> st.bindBlob(idx, v)
                    else -> st.bindText(idx, v.toString())
                }
            } catch (e: Exception) {
                // more values than placeholders: SQLite reports "column index out of range"; ignore extras
                if (e.message?.contains("range", ignoreCase = true) != true) throw clean(e)
            }
        }
    }

    override fun query(sql: String, args: List<Any?>): RowSet {
        val st = try { conn.prepare(sql) } catch (e: Exception) { throw clean(e) }
        try {
            bindAll(st, args)
            val n = st.getColumnCount()
            val cols = (0 until n).map { st.getColumnName(it) }
            val rows = ArrayList<List<Any?>>()
            while (step(st)) {
                val row = ArrayList<Any?>(n)
                for (c in 0 until n) {
                    row += when (st.getColumnType(c)) {
                        TYPE_NULL -> null
                        TYPE_INTEGER -> st.getLong(c)
                        TYPE_FLOAT -> st.getDouble(c)
                        TYPE_BLOB -> st.getBlob(c)
                        else -> st.getText(c)
                    }
                }
                rows += row
            }
            return RowSet(cols, rows)
        } finally {
            st.close()
        }
    }

    private fun step(st: SQLiteStatement): Boolean = try { st.step() } catch (e: Exception) { throw clean(e) }

    override fun execute(sql: String, args: List<Any?>): Int {
        val st = try { conn.prepare(sql) } catch (e: Exception) { throw clean(e) }
        try {
            bindAll(st, args)
            while (step(st)) { /* drain */ }
        } finally {
            st.close()
        }
        val first = sql.trimStart().takeWhile { it.isLetter() }.uppercase()
        if (first !in dml) return 0
        return query("SELECT changes()").single().toLongOrZero().toInt()
    }

    override fun close() = conn.close()
}
