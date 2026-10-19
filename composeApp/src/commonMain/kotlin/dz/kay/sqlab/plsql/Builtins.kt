package dz.kay.sqlab.plsql

import dz.kay.sqlab.engine.OraDate
import dz.kay.sqlab.engine.OraException
import dz.kay.sqlab.engine.OraValues
import dz.kay.sqlab.engine.OracleErrors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/** Oracle built-in functions usable in PL/SQL expressions. */
object Builtins {
    /** Functions Oracle only allows inside SQL statements. */
    val sqlOnly = setOf("DECODE", "COUNT", "SUM", "AVG", "MIN", "MAX", "STDDEV", "VARIANCE", "LISTAGG", "MEDIAN")

    private val names = setOf(
        "UPPER", "LOWER", "INITCAP", "LENGTH", "SUBSTR", "INSTR", "TRIM", "LTRIM", "RTRIM", "REPLACE", "LPAD", "RPAD",
        "CONCAT", "CHR", "ASCII", "NVL", "NVL2", "COALESCE", "NULLIF", "ROUND", "TRUNC", "MOD", "ABS", "POWER", "SQRT",
        "FLOOR", "CEIL", "SIGN", "EXP", "LN", "LOG", "GREATEST", "LEAST", "TO_CHAR", "TO_NUMBER", "TO_DATE", "SYSDATE",
        "ADD_MONTHS", "MONTHS_BETWEEN", "LAST_DAY", "NEXT_DAY", "REMAINDER", "TRANSLATE", "REGEXP_LIKE", "USER",
    )

    /** Every function name SQL itself understands (used to decide what PL/SQL must evaluate). */
    val sqlNative = names + sqlOnly + setOf("CAST", "EXISTS", "IN", "VALUES", "EXTRACT", "ROWNUM", "LENGTHB", "SOUNDEX", "TO_TIMESTAMP")

    fun known(name: String) = name in names

    fun mod(a: Double, b: Double): Double = if (b == 0.0) a else a - b * truncate(a / b)

    private fun truncate(d: Double) = if (d < 0) ceil(d) else floor(d)

    private fun n(v: Any?) = PlValues.toNumber(v)
    private fun s(v: Any?) = PlValues.toText(v)

    fun call(name: String, a: List<Any?>, rt: PlsqlRuntime, line: Int): Any? {
        fun need(k: Int) {
            if (a.size < k) throw PlsqlRaise(OraException(306, "wrong number or types of arguments in call to '$name'", prefix = "PLS"), null, line)
        }
        return when (name) {
            "UPPER" -> { need(1); s(a[0])?.uppercase() }
            "LOWER" -> { need(1); s(a[0])?.lowercase() }
            "INITCAP" -> {
                need(1)
                val str = s(a[0]) ?: return null
                val sb = StringBuilder()
                var startOfWord = true
                for (c in str) {
                    sb.append(if (startOfWord) c.uppercaseChar() else c.lowercaseChar())
                    startOfWord = !c.isLetterOrDigit()
                }
                sb.toString()
            }
            "LENGTH" -> { need(1); s(a[0])?.length?.toDouble() }
            "SUBSTR" -> {
                need(2)
                val str = s(a[0]) ?: return null
                var start = n(a[1])?.toInt() ?: return null
                val len = if (a.size > 2) (n(a[2])?.toInt() ?: return null) else Int.MAX_VALUE
                if (len < 1) return null
                if (start == 0) start = 1
                val from = if (start > 0) start - 1 else str.length + start
                if (from < 0 || from >= str.length) return null
                val to = if (len == Int.MAX_VALUE) str.length else minOf(str.length, from + len)
                str.substring(from, to).ifEmpty { null }
            }
            "INSTR" -> {
                need(2)
                val str = s(a[0]) ?: return null
                val sub = s(a[1]) ?: return null
                val start = if (a.size > 2) n(a[2])?.toInt() ?: 1 else 1
                val occ = if (a.size > 3) n(a[3])?.toInt() ?: 1 else 1
                var idx = start - 2
                var found = 0
                while (found < occ) {
                    idx = str.indexOf(sub, idx + 1)
                    if (idx < 0) return 0.0
                    found++
                }
                (idx + 1).toDouble()
            }
            "TRIM" -> { need(1); s(a[0])?.trim(' ')?.ifEmpty { null } }
            "LTRIM" -> { need(1); val set = if (a.size > 1) s(a[1]) ?: return null else " "; s(a[0])?.trimStart { it in set }?.ifEmpty { null } }
            "RTRIM" -> { need(1); val set = if (a.size > 1) s(a[1]) ?: return null else " "; s(a[0])?.trimEnd { it in set }?.ifEmpty { null } }
            "REPLACE" -> { need(2); val str = s(a[0]) ?: return null; val from = s(a[1]) ?: return str; str.replace(from, s(a.getOrNull(2)) ?: "").ifEmpty { null } }
            "TRANSLATE" -> {
                need(3)
                val str = s(a[0]) ?: return null; val from = s(a[1]) ?: return null; val to = s(a[2]) ?: return null
                str.map { c -> val i = from.indexOf(c); if (i < 0) c.toString() else to.getOrNull(i)?.toString() ?: "" }.joinToString("").ifEmpty { null }
            }
            "LPAD", "RPAD" -> {
                need(2)
                val str = s(a[0]) ?: return null
                val len = n(a[1])?.toInt() ?: return null
                val pad = if (a.size > 2) s(a[2]) ?: return null else " "
                if (len <= 0) return null
                if (str.length >= len) return str.substring(0, len)
                val fill = buildString { while (length < len - str.length) append(pad) }.substring(0, len - str.length)
                if (name == "LPAD") fill + str else str + fill
            }
            "CONCAT" -> { need(2); ((s(a[0]) ?: "") + (s(a[1]) ?: "")).ifEmpty { null } }
            "CHR" -> { need(1); n(a[0])?.toInt()?.toChar()?.toString() }
            "ASCII" -> { need(1); s(a[0])?.firstOrNull()?.code?.toDouble() }
            "NVL" -> { need(2); a[0] ?: a[1] }
            "NVL2" -> { need(3); if (a[0] != null) a[1] else a[2] }
            "COALESCE" -> a.firstOrNull { it != null }
            "NULLIF" -> { need(2); if (a[0] != null && a[1] != null && PlValues.compare(a[0]!!, a[1]!!) == 0) null else a[0] }
            "ROUND" -> {
                need(1)
                val v = a[0]
                if (v is OraDate) return OraDate(v.epochDay + if (v.secondOfDay >= 43200) 1 else 0)
                val d = n(v) ?: return null
                val places = if (a.size > 1) n(a[1])?.toInt() ?: return null else 0
                PlValues.roundTo(d, places)
            }
            "TRUNC" -> {
                need(1)
                val v = a[0]
                if (v is OraDate) return OraDate(v.epochDay)
                val d = n(v) ?: return null
                val places = if (a.size > 1) n(a[1])?.toInt() ?: return null else 0
                val f = 10.0.pow(places)
                truncate(d * f) / f
            }
            "MOD" -> { need(2); val x = n(a[0]) ?: return null; val y = n(a[1]) ?: return null; mod(x, y) }
            "REMAINDER" -> { need(2); val x = n(a[0]) ?: return null; val y = n(a[1]) ?: return null; if (y == 0.0) throw OracleErrors.zeroDivide(); x - y * kotlin.math.round(x / y) }
            "ABS" -> { need(1); n(a[0])?.let { abs(it) } }
            "POWER" -> { need(2); val x = n(a[0]) ?: return null; val y = n(a[1]) ?: return null; x.pow(y) }
            "SQRT" -> { need(1); val x = n(a[0]) ?: return null; if (x < 0) throw OraException(1428, "argument '$x' is out of range"); sqrt(x) }
            "FLOOR" -> { need(1); n(a[0])?.let { floor(it) } }
            "CEIL" -> { need(1); n(a[0])?.let { ceil(it) } }
            "SIGN" -> { need(1); n(a[0])?.let { sign(it) } }
            "EXP" -> { need(1); n(a[0])?.let { exp(it) } }
            "LN" -> { need(1); n(a[0])?.let { ln(it) } }
            "LOG" -> { need(2); val b = n(a[0]) ?: return null; val x = n(a[1]) ?: return null; log10(x) / log10(b) }
            "GREATEST", "LEAST" -> {
                need(1)
                if (a.any { it == null }) return null
                var best = a[0]!!
                for (x in a.drop(1)) {
                    val c = PlValues.compare(x!!, best)
                    if ((name == "GREATEST" && c > 0) || (name == "LEAST" && c < 0)) best = x
                }
                best
            }
            "TO_CHAR" -> {
                need(1)
                val v = a[0] ?: return null
                val fmt = if (a.size > 1) s(a[1]) else null
                when {
                    v is OraDate -> OraValues.formatDate(v, fmt ?: PlValues.defaultDateFormat)
                    fmt != null && v is Double -> numberFormat(v, fmt)
                    else -> s(v)
                }
            }
            "TO_NUMBER" -> { need(1); n(a[0]) }
            "TO_DATE" -> {
                need(1)
                val v = a[0] ?: return null
                if (v is OraDate) return v
                val str = s(v)!!
                if (a.size > 1) {
                    val fmt = s(a[1]) ?: return null
                    OraValues.parseDate(str, fmt) ?: throw OraException(1861, "literal does not match format string",
                        "'$str' doesn't match the format '$fmt'.")
                } else PlValues.toDate(str)
            }
            "SYSDATE" -> rt.now()
            "USER" -> "SQLAB"
            "ADD_MONTHS" -> {
                need(2)
                val d = PlValues.toDate(a[0]) ?: return null
                val k = n(a[1])?.toInt() ?: return null
                val (y, m, day) = d.civil()
                val total = y * 12 + (m - 1) + k
                val ny = total / 12; val nm = total % 12 + 1
                val lastOld = day == OraValues.daysInMonth(y, m)
                val nd = if (lastOld) OraValues.daysInMonth(ny, nm) else minOf(day, OraValues.daysInMonth(ny, nm))
                OraDate.of(ny, nm, nd, d.hour, d.minute, d.second)
            }
            "MONTHS_BETWEEN" -> {
                need(2)
                val d1 = PlValues.toDate(a[0]) ?: return null
                val d2 = PlValues.toDate(a[1]) ?: return null
                val (y1, m1, dd1) = d1.civil(); val (y2, m2, dd2) = d2.civil()
                val months = (y1 - y2) * 12 + (m1 - m2)
                if (dd1 == dd2 || (dd1 == OraValues.daysInMonth(y1, m1) && dd2 == OraValues.daysInMonth(y2, m2))) months.toDouble()
                else months + (dd1 - dd2) / 31.0 + (d1.secondOfDay - d2.secondOfDay) / 86400.0 / 31.0
            }
            "LAST_DAY" -> {
                need(1)
                val d = PlValues.toDate(a[0]) ?: return null
                val (y, m, _) = d.civil()
                OraDate.of(y, m, OraValues.daysInMonth(y, m), d.hour, d.minute, d.second)
            }
            "NEXT_DAY" -> {
                need(2)
                val d = PlValues.toDate(a[0]) ?: return null
                val want = s(a[1])?.uppercase() ?: return null
                val idx = OraValues.dayNames.indexOfFirst { it.startsWith(want.take(3)) }
                if (idx < 0) throw OraException(1846, "not a valid day of the week")
                var x = d.plusDays(1.0)
                while (((x.epochDay % 7 + 7 + 3) % 7).toInt() != idx) x = x.plusDays(1.0)
                x
            }
            "REGEXP_LIKE" -> { need(2); val str = s(a[0]) ?: return null; val p = s(a[1]) ?: return null; Regex(p).containsMatchIn(str) }
            else -> null
        }
    }

    /** A practical subset of Oracle number formats: 9, 0, '.', ',', and a leading '$' or 'FM'. */
    private fun numberFormat(v: Double, fmt0: String): String {
        var fmt = fmt0.uppercase()
        val fm = fmt.startsWith("FM")
        if (fm) fmt = fmt.substring(2)
        val dollar = fmt.contains('$')
        fmt = fmt.replace("$", "")
        val decimals = if (fmt.contains('.')) fmt.substringAfter('.').count { it == '9' || it == '0' } else 0
        val intPart = fmt.substringBefore('.')
        val intDigits = intPart.count { it == '9' || it == '0' }
        val rounded = PlValues.roundTo(abs(v), decimals)
        val whole = floor(rounded).toLong().toString()
        if (whole.length > intDigits && !(whole == "0" && intDigits == 0)) return "#".repeat(fmt.length + 1)
        var frac = ""
        if (decimals > 0) {
            val f = PlValues.roundTo(rounded - floor(rounded), decimals)
            frac = "." + (kotlin.math.round(f * 10.0.pow(decimals)).toLong()).toString().padStart(decimals, '0')
        }
        val grouped = if (intPart.contains(',')) whole.reversed().chunked(3).joinToString(",").reversed() else whole
        val body = (if (dollar) "$" else "") + (if (whole == "0" && !intPart.contains('0') && decimals > 0) "" else grouped) + frac
        val sign = if (v < 0) "-" else if (fm) "" else " "
        val out = sign + body
        return if (fm) out else out.padStart(fmt.length + 1)
    }
}
