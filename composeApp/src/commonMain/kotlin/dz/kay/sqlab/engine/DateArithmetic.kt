package dz.kay.sqlab.engine

/**
 * Oracle's date arithmetic, which SQLite doesn't have (it would subtract the leading years of the
 * stored text):
 *
 *     date - date    → number of days between them      (date_retour - date_emp → 14)
 *     date ± number  → the date that many days later/earlier (date_emp + 7)
 *
 * A side is a date when it is a DATE/TIMESTAMP column, SYSDATE and friends, a DATE 'yyyy-mm-dd'
 * literal, or a call to TO_DATE, ADD_MONTHS, LAST_DAY, NEXT_DAY (or TRUNC/ROUND of a date).
 * Only clear cases are rewritten: an operand next to * or / is left alone.
 */
object DateArithmetic {
    private val dateWords = setOf("SYSDATE", "CURRENT_DATE", "SYSTIMESTAMP", "CURRENT_TIMESTAMP", "LOCALTIMESTAMP")
    private val dateFunctions = setOf("TO_DATE", "TO_TIMESTAMP", "ADD_MONTHS", "LAST_DAY", "NEXT_DAY")
    private val arithmetic = setOf("+", "-", "*", "/", "||")

    fun rewrite(sig: List<Tok>, dateColumns: Set<String>): List<Tok> {
        if (sig.none { it.isOp("+", "-") }) return sig
        var toks = sig
        var i = 0
        while (i < toks.size) {
            val op = toks[i]
            if (op.isOp("+", "-")) {
                val ls = leftStart(toks, i)
                val re = rightEnd(toks, i)
                if (ls != null && re != null && clearBoundaries(toks, ls, re)) {
                    val left = toks.subList(ls, i)
                    val right = toks.subList(i + 1, re + 1)
                    val lDate = isDate(left, dateColumns)
                    val rDate = isDate(right, dateColumns)
                    val replacement = when {
                        lDate && rDate && op.isOp("-") -> daysBetween(left, right, op.line)
                        lDate && !rDate -> shift(left, right, op.isOp("-"), op.line)
                        !lDate && rDate && op.isOp("+") -> shift(right, left, false, op.line)
                        else -> null
                    }
                    if (replacement != null) {
                        toks = toks.subList(0, ls) + replacement + toks.subList(re + 1, toks.size)
                        i = ls + replacement.size
                        continue
                    }
                }
            }
            i++
        }
        return toks
    }

    // ------------------------------------------------------------------ operands

    private fun matchingOpen(t: List<Tok>, close: Int): Int? {
        var depth = 0
        for (k in close downTo 0) {
            if (t[k].isOp(")")) depth++
            if (t[k].isOp("(")) { depth--; if (depth == 0) return k }
        }
        return null
    }

    private fun matchingClose(t: List<Tok>, open: Int): Int? {
        var depth = 0
        for (k in open until t.size) {
            if (t[k].isOp("(")) depth++
            if (t[k].isOp(")")) { depth--; if (depth == 0) return k }
        }
        return null
    }

    private fun isName(t: Tok?) = t != null && (t.type == TokType.WORD || t.type == TokType.QIDENT)

    /** First token of the operand ending just before [op]. */
    private fun leftStart(t: List<Tok>, op: Int): Int? {
        val j = op - 1
        if (j < 0) return null
        val last = t[j]
        return when {
            last.isOp(")") -> {
                val o = matchingOpen(t, j) ?: return null
                if (isName(t.getOrNull(o - 1)) && !keyword(t[o - 1])) o - 1 else o
            }
            last.type == TokType.STRING && t.getOrNull(j - 1)?.isWord("DATE") == true -> j - 1
            isName(last) || last.type == TokType.NUMBER || last.type == TokType.BIND || last.type == TokType.STRING ->
                if (t.getOrNull(j - 1)?.isOp(".") == true && isName(t.getOrNull(j - 2))) j - 2 else j
            else -> null
        }
    }

    /** Last token of the operand starting just after [op]. */
    private fun rightEnd(t: List<Tok>, op: Int): Int? {
        val j = op + 1
        val first = t.getOrNull(j) ?: return null
        return when {
            first.isOp("(") -> matchingClose(t, j)
            first.isWord("DATE") && t.getOrNull(j + 1)?.type == TokType.STRING -> j + 1
            isName(first) && t.getOrNull(j + 1)?.isOp("(") == true -> matchingClose(t, j + 1)
            isName(first) && t.getOrNull(j + 1)?.isOp(".") == true && isName(t.getOrNull(j + 2)) -> j + 2
            isName(first) || first.type == TokType.NUMBER || first.type == TokType.BIND || first.type == TokType.STRING -> j
            else -> null
        }
    }

    /** a - b * c: b isn't the whole right side. Leave anything ambiguous to SQLite as before. */
    private fun clearBoundaries(t: List<Tok>, ls: Int, re: Int): Boolean {
        val before = t.getOrNull(ls - 1)
        val after = t.getOrNull(re + 1)
        if (before != null && (before.type == TokType.OP || before.type == TokType.PUNCT) && before.text in arithmetic) return false
        if (after != null && after.isOp("*", "/", "||")) return false
        return true
    }

    private fun keyword(t: Tok) = t.isWord("AND", "OR", "NOT", "WHERE", "ON", "IN", "SELECT", "THEN", "ELSE", "WHEN", "EXISTS", "VALUES", "BY")

    /** Whether an operand (already a token range) is a date. */
    fun isDate(op: List<Tok>, dateColumns: Set<String>): Boolean {
        if (op.isEmpty()) return false
        val first = op[0]
        return when {
            op.size == 1 && first.type == TokType.WORD -> first.upper in dateWords || first.upper in dateColumns
            op.size == 1 && first.type == TokType.QIDENT -> first.text.trim('"').uppercase() in dateColumns
            op.size == 3 && op[1].isOp(".") -> op[2].text.trim('"').uppercase() in dateColumns
            first.isWord("DATE") && op.size == 2 && op[1].type == TokType.STRING -> true
            first.type == TokType.WORD && op.getOrNull(1)?.isOp("(") == true -> when (first.upper) {
                in dateFunctions -> true
                // TRUNC(d) / ROUND(d) keep a date a date
                "TRUNC", "ROUND" -> {
                    val inner = op.subList(2, op.size - 1)
                    val comma = inner.indexOfFirst { it.isOp(",") }.let { if (it < 0) inner.size else it }
                    isDate(inner.subList(0, comma), dateColumns)
                }
                else -> false
            }
            first.isOp("(") -> isDate(op.subList(1, op.size - 1), dateColumns)
            else -> false
        }
    }

    // ------------------------------------------------------------------ replacements

    private fun word(s: String, line: Int) = Tok(TokType.WORD, s, 0, 0, line)
    private fun p(s: String, line: Int) = Tok(TokType.PUNCT, s, 0, 0, line)
    private fun o(s: String, line: Int) = Tok(TokType.OP, s, 0, 0, line)
    private fun str(s: String, line: Int) = Tok(TokType.STRING, Lexer.quote(s), 0, 0, line)

    /** (julianday(a) - julianday(b)) */
    private fun daysBetween(a: List<Tok>, b: List<Tok>, line: Int): List<Tok> =
        listOf(p("(", line), word("julianday", line), p("(", line)) + a + listOf(p(")", line), o("-", line),
            word("julianday", line), p("(", line)) + b + listOf(p(")", line), p(")", line))

    /** The date [d] moved by [n] days; a date without a time stays without one. */
    private fun shift(d: List<Tok>, n: List<Tok>, minus: Boolean, line: Int): List<Tok> {
        val days = listOf(p("(", line)) + (if (minus) listOf(o("-", line), p("(", line)) else emptyList()) + n +
            (if (minus) listOf(p(")", line)) else emptyList()) + listOf(p(")", line), o("||", line), str(" days", line))
        return listOf(word("strftime", line), p("(", line), word("CASE", line), word("WHEN", line), word("length", line), p("(", line)) + d +
            listOf(p(")", line), o(">", line), Tok(TokType.NUMBER, "10", 0, 0, line), word("THEN", line), str("%Y-%m-%d %H:%M:%S", line),
                word("ELSE", line), str("%Y-%m-%d", line), word("END", line), p(",", line)) + d + listOf(p(",", line)) + days + listOf(p(")", line))
    }
}
