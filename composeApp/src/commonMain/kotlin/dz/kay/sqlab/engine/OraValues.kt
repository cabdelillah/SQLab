package dz.kay.sqlab.engine

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

/** An Oracle DATE: a day number plus seconds within the day. */
data class OraDate(val epochDay: Long, val secondOfDay: Int = 0) : Comparable<OraDate> {
    val year get() = civil().first
    val month get() = civil().second
    val day get() = civil().third
    val hour get() = secondOfDay / 3600
    val minute get() = (secondOfDay / 60) % 60
    val second get() = secondOfDay % 60

    fun civil(): Triple<Int, Int, Int> = OraValues.civilFromDays(epochDay)

    /** Days as a fractional number, so that date - date gives days like Oracle. */
    fun asDays(): Double = epochDay + secondOfDay / 86400.0

    fun plusDays(d: Double): OraDate {
        val total = asDays() + d
        val dayPart = floor(total).toLong()
        val secs = round((total - dayPart) * 86400.0).toInt().coerceIn(0, 86399)
        return OraDate(dayPart, secs)
    }

    fun iso(): String {
        val (y, m, d) = civil()
        val datePart = "${y.toString().padStart(4, '0')}-${pad(m)}-${pad(d)}"
        return if (secondOfDay == 0) datePart else "$datePart ${pad(hour)}:${pad(minute)}:${pad(second)}"
    }

    override fun compareTo(other: OraDate) = compareValuesBy(this, other, { it.epochDay }, { it.secondOfDay })
    override fun toString() = iso()

    private fun pad(n: Int) = n.toString().padStart(2, '0')

    companion object {
        fun of(y: Int, m: Int, d: Int, hh: Int = 0, mi: Int = 0, ss: Int = 0) =
            OraDate(OraValues.daysFromCivil(y, m, d), hh * 3600 + mi * 60 + ss)

        /** Parses 'YYYY-MM-DD' or 'YYYY-MM-DD HH:MI:SS' (also with a 'T'). */
        fun parseIso(s: String): OraDate? {
            val m = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[ T](\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?").find(s.trim()) ?: return null
            val g = m.groupValues
            val y = g[1].toInt(); val mo = g[2].toInt(); val d = g[3].toInt()
            if (mo !in 1..12 || d !in 1..31) return null
            return of(y, mo, d, g[4].toIntOrNull() ?: 0, g[5].toIntOrNull() ?: 0, g[6].toIntOrNull() ?: 0)
        }
    }
}

object OraValues {
    val months = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
    val monthNames = listOf("JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY", "JUNE", "JULY", "AUGUST", "SEPTEMBER", "OCTOBER", "NOVEMBER", "DECEMBER")
    val dayNames = listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY")

    // Howard Hinnant's civil date algorithms
    fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
        val y = if (m <= 2) y0 - 1 else y0
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era.toLong() * 146097 + doe - 719468
    }

    fun civilFromDays(z0: Long): Triple<Int, Int, Int> {
        val z = z0 + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = (z - era * 146097).toInt()
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val y = yoe + era.toInt() * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        return Triple(if (m <= 2) y + 1 else y, m, d)
    }

    fun isLeap(y: Int) = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
    fun daysInMonth(y: Int, m: Int) = when (m) { 2 -> if (isLeap(y)) 29 else 28; 4, 6, 9, 11 -> 30; else -> 31 }

    /**
     * Formats a number the way Oracle prints it: no trailing zeros, no exponent,
     * and no leading zero before the decimal point (0.5 prints as .5).
     */
    fun formatNumber(d: Double, oracleStyle: Boolean = true): String {
        if (d.isNaN()) return "NaN"
        if (d.isInfinite()) return if (d > 0) "~" else "-~"
        val r = round(d * 1e10) / 1e10
        if (r == floor(r) && abs(r) < 9.0e15) return r.toLong().toString()
        var s = plainString(r)
        if (s.contains('.')) s = s.trimEnd('0').trimEnd('.')
        if (oracleStyle) {
            if (s.startsWith("0.")) s = s.substring(1)
            else if (s.startsWith("-0.")) s = "-" + s.substring(2)
        }
        return s
    }

    /** Double to plain decimal text without scientific notation. */
    private fun plainString(d: Double): String {
        val s = d.toString()
        val eIdx = s.indexOfFirst { it == 'E' || it == 'e' }
        if (eIdx < 0) return s
        val mantissa = s.substring(0, eIdx)
        val exp = s.substring(eIdx + 1).toInt()
        val neg = mantissa.startsWith("-")
        val digitsPart = mantissa.removePrefix("-")
        val intPart = digitsPart.substringBefore('.')
        val fracPart = digitsPart.substringAfter('.', "")
        val all = intPart + fracPart
        var point = intPart.length + exp
        val result = when {
            point <= 0 -> "0." + "0".repeat(-point) + all
            point >= all.length -> all + "0".repeat(point - all.length)
            else -> all.substring(0, point) + "." + all.substring(point)
        }
        return (if (neg) "-" else "") + result
    }

    /** Value as text the way it appears in a result grid. */
    fun display(v: Any?): String = when (v) {
        null -> ""
        is Double -> formatNumber(v, oracleStyle = false)
        is Float -> formatNumber(v.toDouble(), oracleStyle = false)
        is ByteArray -> "(BLOB ${v.size} bytes)"
        is Boolean -> if (v) "TRUE" else "FALSE"
        else -> v.toString()
    }

    fun parseNumber(s: String): Double? {
        val t = s.trim()
        if (t.isEmpty()) return null
        if (!Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$").matches(t)) return null
        return t.toDoubleOrNull()
    }

    // ---- Oracle date format models (TO_CHAR / TO_DATE) ----

    private val fmtTokens = listOf(
        "YYYY", "SYYYY", "YYY", "YY", "Y", "RRRR", "RR", "MONTH", "MON", "MM", "DDD", "DD", "DY", "DAY", "D",
        "HH24", "HH12", "HH", "MI", "SS", "AM", "PM", "A.M.", "P.M.", "Q", "WW", "IW", "FM",
    )

    private fun tokenizeFormat(fmt: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        val up = fmt.uppercase()
        while (i < fmt.length) {
            if (fmt[i] == '"') {
                val end = fmt.indexOf('"', i + 1).let { if (it < 0) fmt.length else it }
                out += "\u0000" + fmt.substring(i + 1, end)
                i = end + 1
                continue
            }
            val tok = fmtTokens.firstOrNull { up.startsWith(it, i) }
            if (tok != null) {
                out += fmt.substring(i, i + tok.length)
                i += tok.length
            } else {
                out += "\u0000" + fmt[i]
                i++
            }
        }
        return out
    }

    private fun applyCase(pattern: String, value: String): String = when {
        pattern.all { !it.isLetter() || it.isUpperCase() } -> value.uppercase()
        pattern.length > 1 && pattern[0].isUpperCase() && pattern[1].isLowerCase() ->
            value.lowercase().replaceFirstChar { it.uppercase() }
        else -> value.lowercase()
    }

    fun formatDate(d: OraDate, fmt: String): String {
        val (y, m, day) = d.civil()
        var fm = false
        val sb = StringBuilder()
        val dow = ((d.epochDay % 7 + 7 + 3) % 7).toInt() // 0 = Monday (1970-01-01 was a Thursday)
        fun p2(n: Int) = if (fm) n.toString() else n.toString().padStart(2, '0')
        for (t in tokenizeFormat(fmt)) {
            if (t.startsWith("\u0000")) { sb.append(t.substring(1)); continue }
            when (t.uppercase()) {
                "FM" -> fm = !fm
                "YYYY", "SYYYY", "RRRR" -> sb.append(y.toString().padStart(4, '0'))
                "YYY" -> sb.append((y % 1000).toString().padStart(3, '0'))
                "YY", "RR" -> sb.append((y % 100).toString().padStart(2, '0'))
                "Y" -> sb.append(y % 10)
                "MM" -> sb.append(p2(m))
                "MON" -> sb.append(applyCase(t, months[m - 1]))
                "MONTH" -> sb.append(applyCase(t, if (fm) monthNames[m - 1] else monthNames[m - 1].padEnd(9)))
                "DD" -> sb.append(p2(day))
                "DDD" -> sb.append((d.epochDay - daysFromCivil(y, 1, 1) + 1).toString().padStart(3, '0'))
                "D" -> sb.append((dow + 1) % 7 + 1)
                "DY" -> sb.append(applyCase(t, dayNames[dow].substring(0, 3)))
                "DAY" -> sb.append(applyCase(t, if (fm) dayNames[dow] else dayNames[dow].padEnd(9)))
                "HH24" -> sb.append(p2(d.hour))
                "HH", "HH12" -> sb.append(p2(((d.hour + 11) % 12) + 1))
                "MI" -> sb.append(p2(d.minute))
                "SS" -> sb.append(p2(d.second))
                "AM", "PM" -> sb.append(applyCase(t, if (d.hour < 12) "AM" else "PM"))
                "A.M.", "P.M." -> sb.append(applyCase(t, if (d.hour < 12) "A.M." else "P.M."))
                "Q" -> sb.append((m - 1) / 3 + 1)
                "WW", "IW" -> sb.append((((d.epochDay - daysFromCivil(y, 1, 1)) / 7) + 1).toString().padStart(2, '0'))
                else -> sb.append(t)
            }
        }
        return sb.toString()
    }

    /** Parses [s] with an Oracle format model. Returns null when it doesn't match. */
    fun parseDate(s: String, fmt: String): OraDate? {
        var y = 2000; var m = 1; var d = 1; var hh = 0; var mi = 0; var ss = 0
        var pm: Boolean? = null
        var i = 0
        val src = s.trim()
        fun readInt(maxLen: Int): Int? {
            var j = i
            while (j < src.length && j - i < maxLen && src[j].isDigit()) j++
            if (j == i) return null
            val v = src.substring(i, j).toInt()
            i = j
            return v
        }
        for (t in tokenizeFormat(fmt)) {
            if (t.startsWith("\u0000")) {
                // literal or separator: skip any separator characters in the input
                while (i < src.length && !src[i].isLetterOrDigit()) i++
                continue
            }
            when (t.uppercase()) {
                "FM" -> {}
                "YYYY", "SYYYY", "RRRR" -> y = readInt(4) ?: return null
                "YY" -> y = 2000 + (readInt(2) ?: return null)
                "RR" -> { val v = readInt(2) ?: return null; y = if (v < 50) 2000 + v else 1900 + v }
                "MM" -> m = readInt(2) ?: return null
                "MON", "MONTH" -> {
                    val rest = src.substring(i).uppercase()
                    val idx = monthNames.indexOfFirst { rest.startsWith(it) }.takeIf { it >= 0 }
                        ?: months.indexOfFirst { rest.startsWith(it) }.takeIf { it >= 0 } ?: return null
                    i += if (rest.startsWith(monthNames[idx])) monthNames[idx].length else 3
                    m = idx + 1
                }
                "DD" -> d = readInt(2) ?: return null
                "HH24" -> hh = readInt(2) ?: return null
                "HH", "HH12" -> hh = readInt(2) ?: return null
                "MI" -> mi = readInt(2) ?: return null
                "SS" -> ss = readInt(2) ?: return null
                "AM", "PM", "A.M.", "P.M." -> {
                    val rest = src.substring(i).uppercase()
                    pm = rest.startsWith("P")
                    i += if (rest.startsWith("A.M.") || rest.startsWith("P.M.")) 4 else 2
                }
                "DY", "DAY" -> while (i < src.length && src[i].isLetter()) i++
                else -> {}
            }
        }
        if (pm == true && hh < 12) hh += 12
        if (pm == false && hh == 12) hh = 0
        if (m !in 1..12 || d < 1 || d > daysInMonth(y, m) || hh > 23 || mi > 59 || ss > 59) return null
        return OraDate.of(y, m, d, hh, mi, ss)
    }

    fun looksLikeDateFormat(fmt: String): Boolean {
        val u = fmt.uppercase()
        return listOf("YY", "RR", "MM", "DD", "MON", "HH", "MI", "SS", "DAY", "DY").any { u.contains(it) }
    }
}
