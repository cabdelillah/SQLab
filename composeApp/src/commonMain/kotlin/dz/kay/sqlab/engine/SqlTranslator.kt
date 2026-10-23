package dz.kay.sqlab.engine

import kotlin.math.pow

/** What the translator needs to know about the database. */
interface SqlContext {
    /** Column names of a table or view, or null if it doesn't exist. */
    fun columnsOf(table: String): List<String>?
    fun nextval(sequence: String): Long
    fun currval(sequence: String): Long
    /** Upper-case names of DATE / TIMESTAMP columns, for date arithmetic. */
    fun dateColumns(): Set<String> = emptySet()
}

/**
 * Rewrites one Oracle SQL statement (already split, without ';') into SQLite SQL,
 * keeping Oracle's behavior where practical.
 */
class SqlTranslator(private val ctx: SqlContext) {

    fun translate(sql: String): String = translate(Lexer.significant(sql))

    fun translate(sig0: List<Tok>): String {
        val out = Emitter()
        val sig = DateArithmetic.rewrite(sig0, ctx.dateColumns())
        emitRange(sig, 0, sig.size, out)
        return out.toString()
    }

    /** Output builder that joins tokens with readable spacing. */
    class Emitter {
        private val sb = StringBuilder()
        private var last = ""
        fun add(text: String) {
            if (text.isEmpty()) return
            val noSpaceBefore = text == "," || text == ")" || text == "." || last == "(" || last == "." || last.isEmpty()
            if (!noSpaceBefore) sb.append(' ')
            sb.append(text)
            last = text
        }
        fun raw(text: String) { add(text) }
        override fun toString() = sb.toString()
    }

    // ---------------------------------------------------------------- core walk

    private fun emitRange(s: List<Tok>, from: Int, to: Int, out: Emitter) {
        var k = from
        // FETCH/OFFSET handling per paren depth
        val pendingOffset = HashMap<Int, String>()
        val pendingRownumLimit = HashMap<Int, String>()
        // depth of each SELECT still open: WHERE (ROWNUM <= 3) limits the SELECT, not the parentheses
        val selects = ArrayList<Int>()
        var depth = 0
        while (k < to) {
            val t = s[k]
            when {
                t.isOp("(") -> { depth++; out.add("("); k++ }
                t.isOp(")") -> {
                    pendingRownumLimit.remove(depth)?.let { out.add("LIMIT"); out.add(it) }
                    pendingOffset.remove(depth)?.let { out.add("LIMIT -1 OFFSET"); out.add(it) }
                    depth--; out.add(")"); k++
                    selects.removeAll { it > depth }
                }
                t.type == TokType.STRING -> {
                    out.add(if (Lexer.unquote(t.text).isEmpty()) "NULL" else if (t.text.startsWith("N") || t.text.startsWith("n")) t.text.substring(1) else t.text)
                    k++
                }
                t.isOp("/") -> { out.add("* 1.0 /"); k++ }
                t.type == TokType.WORD -> {
                    if (t.isWord("SELECT")) selects += depth
                    val at = if (t.isWord("ROWNUM")) selects.lastOrNull { it <= depth } ?: depth else depth
                    k = emitWord(s, k, to, out, at, pendingOffset, pendingRownumLimit)
                }
                else -> { out.add(t.text); k++ }
            }
        }
        pendingRownumLimit.remove(depth)?.let { out.add("LIMIT"); out.add(it) }
        pendingOffset.remove(depth)?.let { out.add("LIMIT -1 OFFSET"); out.add(it) }
    }

    private fun peek(s: List<Tok>, k: Int, to: Int): Tok? = if (k < to) s[k] else null

    private fun emitWord(
        s: List<Tok>, k: Int, to: Int, out: Emitter, depth: Int,
        pendingOffset: HashMap<Int, String>, pendingRownum: HashMap<Int, String>,
    ): Int {
        val t = s[k]
        val next = peek(s, k + 1, to)
        val prevIsDot = k > 0 && s[k - 1].isOp(".")

        // sequence.NEXTVAL / sequence.CURRVAL
        if (next?.isOp(".") == true) {
            val third = peek(s, k + 2, to)
            if (third?.isWord("NEXTVAL") == true) { out.add(ctx.nextval(t.text).toString()); return k + 3 }
            if (third?.isWord("CURRVAL") == true) { out.add(ctx.currval(t.text).toString()); return k + 3 }
        }
        if (prevIsDot) { out.add(t.text); return k + 1 }

        when (t.upper) {
            "SYSDATE", "SYSTIMESTAMP", "CURRENT_DATE", "CURRENT_TIMESTAMP", "LOCALTIMESTAMP" -> {
                out.add("(datetime('now','localtime'))"); return k + 1
            }
            "USER" -> if (next?.isOp("(") != true) { out.add("'SQLAB'"); return k + 1 }
            "DATE" -> if (next?.type == TokType.STRING) {
                val d = OraDate.parseIso(Lexer.unquote(next.text))
                    ?: throw OraException(1861, "literal does not match format string",
                        "A DATE literal must be written DATE 'YYYY-MM-DD'.")
                out.add(Lexer.quote(d.iso())); return k + 2
            }
            "MINUS" -> { out.add("EXCEPT"); return k + 1 }
            "ROWNUM" -> {
                val op = next
                val num = peek(s, k + 2, to)
                if (op != null && num?.type == TokType.NUMBER && (op.isOp("<=") || op.isOp("<") || op.isOp("="))) {
                    val n = num.text.toDouble().toLong()
                    val limit = when { op.isOp("<") -> n - 1; op.isOp("=") -> if (n == 1L) 1 else 0; else -> n }
                    pendingRownum[depth] = limit.toString()
                    out.add("1 = 1")
                    return k + 3
                }
                out.add("rowid"); return k + 1
            }
            "OFFSET" -> {
                val n = peek(s, k + 1, to)
                if (n != null) {
                    var j = k + 2
                    if (peek(s, j, to)?.isWord("ROW", "ROWS") == true) j++
                    pendingOffset[depth] = n.text
                    return j
                }
            }
            "FETCH" -> if (next?.isWord("FIRST", "NEXT") == true) {
                var j = k + 2
                val n = peek(s, j, to)
                val count = if (n?.type == TokType.NUMBER) { j++; n.text } else "1"
                while (j < to && s[j].isWord("ROW", "ROWS", "ONLY", "WITH", "TIES")) j++
                out.add("LIMIT"); out.add(count)
                pendingOffset.remove(depth)?.let { out.add("OFFSET"); out.add(it) }
                return j
            }
        }

        // WHERE (…), AND (…), IN (…): keywords before a parenthesis aren't function calls
        if (next?.isOp("(") == true && t.upper !in Keywords.sql) return emitFunction(s, k, to, out)
        out.add(t.text)
        return k + 1
    }

    // ---------------------------------------------------------------- functions

    /** Splits the arguments of the call whose '(' is at [open]. Returns args and the index after ')'. */
    fun readArgs(s: List<Tok>, open: Int, to: Int = s.size): Pair<List<List<Tok>>, Int> {
        val args = ArrayList<List<Tok>>()
        var cur = ArrayList<Tok>()
        var depth = 0
        var k = open + 1
        while (k < to) {
            val t = s[k]
            if (t.isOp("(")) depth++
            if (t.isOp(")")) {
                if (depth == 0) {
                    if (cur.isNotEmpty() || args.isNotEmpty()) args += cur
                    return args to k + 1
                }
                depth--
            }
            if (t.isOp(",") && depth == 0) { args += cur; cur = ArrayList(); k++; continue }
            cur += t
            k++
        }
        throw OraException(907, "missing right parenthesis", "A '(' was opened but never closed.")
    }

    private fun tr(arg: List<Tok>): String = translate(arg)

    private fun emitFunction(s: List<Tok>, k: Int, to: Int, out: Emitter): Int {
        val name = s[k].upper
        val (args, after) = readArgs(s, k + 1, to)
        val a = args.map { tr(it) }
        fun need(n: Int) { if (a.size < n) throw OraException(909, "invalid number of arguments", "$name needs at least $n argument(s).") }
        // LISTAGG(x, sep) WITHIN GROUP (ORDER BY …): SQLite 3.44+ has group_concat(x, sep ORDER BY …)
        if (name == "LISTAGG") {
            need(1)
            val sep = a.getOrNull(1) ?: "''"
            if (peek(s, after, to)?.isWord("WITHIN") == true && peek(s, after + 1, to)?.isWord("GROUP") == true && peek(s, after + 2, to)?.isOp("(") == true) {
                val (order, end) = readArgs(s, after + 2, to)
                out.add("group_concat(${a[0]}, $sep ${order.joinToString(", ") { tr(it) }})")
                return end
            }
            out.add("group_concat(${a[0]}, $sep)")
            return after
        }
        val result: String? = when (name) {
            "NVL" -> { need(2); "IFNULL(${a[0]}, ${a[1]})" }
            "NVL2" -> { need(3); "(CASE WHEN (${a[0]}) IS NOT NULL THEN ${a[1]} ELSE ${a[2]} END)" }
            "DECODE" -> {
                need(3)
                val sb = StringBuilder("(CASE")
                var i = 1
                while (i + 1 < a.size) {
                    sb.append(" WHEN (${a[0]}) = (${a[i]}) OR ((${a[0]}) IS NULL AND (${a[i]}) IS NULL) THEN ${a[i + 1]}")
                    i += 2
                }
                if (i < a.size) sb.append(" ELSE ${a[i]}")
                sb.append(" END)")
                sb.toString()
            }
            "TO_CHAR" -> {
                need(1)
                val fmtTok = args.getOrNull(1)?.singleOrNull()
                if (fmtTok?.type == TokType.STRING) {
                    val fmt = Lexer.unquote(fmtTok.text)
                    if (OraValues.looksLikeDateFormat(fmt)) dateToChar(a[0], fmt) else numberToChar(a[0], fmt)
                } else "CAST(${a[0]} AS TEXT)"
            }
            "TO_DATE" -> {
                need(1)
                val valTok = args[0].singleOrNull()
                val fmtTok = args.getOrNull(1)?.singleOrNull()
                if (valTok?.type == TokType.STRING) {
                    val v = Lexer.unquote(valTok.text)
                    val d = if (fmtTok?.type == TokType.STRING) OraValues.parseDate(v, Lexer.unquote(fmtTok.text))
                    else OraDate.parseIso(v) ?: OraValues.parseDate(v, "DD/MM/YYYY") ?: OraValues.parseDate(v, "DD-MON-RR")
                    d ?: throw OraException(1861, "literal does not match format string",
                        "'$v' doesn't match the format" + (if (fmtTok != null) " ${fmtTok.text}" else "") + ".")
                    Lexer.quote(d.iso())
                } else a[0]
            }
            "TO_NUMBER" -> { need(1); "CAST(${a[0]} AS NUMERIC)" }
            "TRUNC" -> {
                need(1)
                val x = a[0]
                // a number of days (date - date) is truncated as a number; a date keeps its day
                val days = x.replace(" ", "").startsWith("(julianday(")
                if (!days && (DateArithmetic.isDate(args[0], ctx.dateColumns()) || x.contains("datetime(") || x.contains("date("))) "date($x)"
                else if (a.size >= 2) {
                    val places = a[1].trim().toIntOrNull()
                    if (places != null) {
                        val p = 10.0.pow(places)
                        "(CAST((${x}) * $p AS INTEGER) / $p)"
                    } else "CAST($x AS INTEGER)"
                } else "CAST($x AS INTEGER)"
            }
            "MOD" -> { need(2); "((${a[0]}) % (${a[1]}))" }
            "CONCAT" -> { need(2); "(IFNULL(${a[0]}, '') || IFNULL(${a[1]}, ''))" }
            "LPAD", "RPAD" -> {
                need(2)
                val pad = a.getOrNull(2) ?: "' '"
                val sx = a[0]; val n = a[1]
                val rep = "substr(replace(hex(zeroblob($n)), '00', $pad), 1, ($n) - length($sx))"
                if (name == "LPAD") "(CASE WHEN length($sx) >= ($n) THEN substr($sx, 1, $n) ELSE $rep || $sx END)"
                else "(CASE WHEN length($sx) >= ($n) THEN substr($sx, 1, $n) ELSE $sx || $rep END)"
            }
            "INITCAP" -> { need(1); "(upper(substr(${a[0]}, 1, 1)) || lower(substr(${a[0]}, 2)))" }
            "FLOOR" -> { need(1); "(CAST(${a[0]} AS INTEGER) - ((${a[0]}) < CAST(${a[0]} AS INTEGER)))" }
            "CEIL" -> { need(1); "(CAST(${a[0]} AS INTEGER) + ((${a[0]}) > CAST(${a[0]} AS INTEGER)))" }
            "POWER" -> {
                need(2)
                val e = a[1].trim().toIntOrNull()
                if (e != null && e in 0..12) (if (e == 0) "1" else "(" + List(e) { "(${a[0]})" }.joinToString(" * ") + ")") else null
            }
            "ADD_MONTHS" -> { need(2); "date(${a[0]}, (${a[1]}) || ' months')" }
            "LAST_DAY" -> { need(1); "date(${a[0]}, 'start of month', '+1 month', '-1 day')" }
            "MONTHS_BETWEEN" -> { need(2); "((julianday(${a[0]}) - julianday(${a[1]})) / 30.4375)" }
            "GREATEST" -> { need(1); "max(${a.joinToString(", ")})" }
            "LEAST" -> { need(1); "min(${a.joinToString(", ")})" }
            "EXTRACT" -> {
                // EXTRACT(YEAR FROM d)
                val inner = args.firstOrNull() ?: emptyList()
                val field = inner.firstOrNull()?.upper ?: ""
                val fromIdx = inner.indexOfFirst { it.isWord("FROM") }
                val expr = if (fromIdx >= 0) tr(inner.subList(fromIdx + 1, inner.size)) else "NULL"
                val f = when (field) { "YEAR" -> "%Y"; "MONTH" -> "%m"; "DAY" -> "%d"; "HOUR" -> "%H"; "MINUTE" -> "%M"; "SECOND" -> "%S"; else -> "%Y" }
                "CAST(strftime('$f', $expr) AS INTEGER)"
            }
            else -> null
        }
        if (result != null) out.add(result)
        else {
            out.add(s[k].text)
            out.add("(")
            // keep DISTINCT / * inside aggregates as written
            out.add(a.joinToString(", "))
            out.add(")")
        }
        return after
    }

    private fun dateToChar(x: String, fmt: String): String {
        val parts = ArrayList<String>()
        val up = fmt.uppercase()
        var i = 0
        val monthCase = "(CASE strftime('%m', $x) " + OraValues.months.mapIndexed { idx, m -> "WHEN '${(idx + 1).toString().padStart(2, '0')}' THEN '$m'" }.joinToString(" ") + " END)"
        val monthLong = "(CASE strftime('%m', $x) " + OraValues.monthNames.mapIndexed { idx, m -> "WHEN '${(idx + 1).toString().padStart(2, '0')}' THEN '$m'" }.joinToString(" ") + " END)"
        val days = listOf("SUNDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY")
        val dayLong = "(CASE strftime('%w', $x) " + days.mapIndexed { idx, d -> "WHEN '$idx' THEN '$d'" }.joinToString(" ") + " END)"
        val dayShort = "(CASE strftime('%w', $x) " + days.mapIndexed { idx, d -> "WHEN '$idx' THEN '${d.substring(0, 3)}'" }.joinToString(" ") + " END)"
        val tokens = listOf("YYYY", "RRRR", "YY", "RR", "MONTH", "MON", "MM", "DDD", "DD", "DAY", "DY", "HH24", "HH12", "HH", "MI", "SS", "AM", "PM", "FM", "Q", "D")
        while (i < fmt.length) {
            if (fmt[i] == '"') {
                val end = fmt.indexOf('"', i + 1).let { if (it < 0) fmt.length else it }
                parts += Lexer.quote(fmt.substring(i + 1, end)); i = end + 1; continue
            }
            val tok = tokens.firstOrNull { up.startsWith(it, i) }
            if (tok == null) { parts += Lexer.quote(fmt[i].toString()); i++; continue }
            parts += when (tok) {
                "YYYY", "RRRR" -> "strftime('%Y', $x)"
                "YY", "RR" -> "substr(strftime('%Y', $x), 3, 2)"
                "MM" -> "strftime('%m', $x)"
                "MON" -> monthCase
                "MONTH" -> monthLong
                "DD" -> "strftime('%d', $x)"
                "DDD" -> "strftime('%j', $x)"
                "DAY" -> dayLong
                "DY" -> dayShort
                "D" -> "CAST(strftime('%w', $x) + 1 AS TEXT)"
                "HH24" -> "strftime('%H', $x)"
                "HH", "HH12" -> "substr('0' || ((CAST(strftime('%H', $x) AS INTEGER) + 11) % 12 + 1), -2, 2)"
                "MI" -> "strftime('%M', $x)"
                "SS" -> "strftime('%S', $x)"
                "AM", "PM" -> "(CASE WHEN CAST(strftime('%H', $x) AS INTEGER) < 12 THEN 'AM' ELSE 'PM' END)"
                "Q" -> "CAST((CAST(strftime('%m', $x) AS INTEGER) + 2) / 3 AS TEXT)"
                else -> "''"
            }
            i += tok.length
        }
        return "(CASE WHEN ($x) IS NULL THEN NULL ELSE " + parts.joinToString(" || ") + " END)"
    }

    private fun numberToChar(x: String, fmt: String): String {
        val decimals = if (fmt.contains('.')) fmt.substringAfter('.').count { it == '9' || it == '0' } else 0
        return if (decimals > 0) "printf('%.${decimals}f', $x)" else "CAST(CAST(ROUND($x) AS INTEGER) AS TEXT)"
    }
}
