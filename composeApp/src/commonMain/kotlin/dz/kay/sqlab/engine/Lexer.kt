package dz.kay.sqlab.engine

enum class TokType { WORD, QIDENT, STRING, NUMBER, OP, PUNCT, COMMENT, SPACE, BIND, UNKNOWN }

/**
 * A token with its position in the source. [line] is 1-based.
 * [upper] is the uppercased text for WORD tokens, used for keyword checks.
 */
data class Tok(val type: TokType, val text: String, val start: Int, val end: Int, val line: Int) {
    val upper: String = if (type == TokType.WORD || type == TokType.BIND) text.uppercase() else text
    val isSignificant get() = type != TokType.SPACE && type != TokType.COMMENT
    fun isWord(vararg words: String) = type == TokType.WORD && words.any { it == upper }
    fun isOp(vararg ops: String) = (type == TokType.OP || type == TokType.PUNCT) && ops.any { it == text }
    override fun toString() = text
}

object Lexer {
    private val twoCharOps = setOf(":=", "||", "<=", ">=", "<>", "!=", "^=", "~=", "**", "=>", "..", "<<", ">>")

    fun lex(src: String): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        var line = 1
        val n = src.length
        while (i < n) {
            val c = src[i]
            val start = i
            val startLine = line
            when {
                c.isWhitespace() -> {
                    while (i < n && src[i].isWhitespace()) { if (src[i] == '\n') line++; i++ }
                    out += Tok(TokType.SPACE, src.substring(start, i), start, i, startLine)
                }
                c == '-' && i + 1 < n && src[i + 1] == '-' -> {
                    while (i < n && src[i] != '\n') i++
                    out += Tok(TokType.COMMENT, src.substring(start, i), start, i, startLine)
                }
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    i += 2
                    while (i < n && !(src[i] == '*' && i + 1 < n && src[i + 1] == '/')) { if (src[i] == '\n') line++; i++ }
                    i = minOf(n, i + 2)
                    out += Tok(TokType.COMMENT, src.substring(start, i), start, i, startLine)
                }
                c == '\'' || ((c == 'N' || c == 'n') && i + 1 < n && src[i + 1] == '\'') -> {
                    if (c != '\'') i++
                    i++
                    while (i < n) {
                        if (src[i] == '\'') {
                            if (i + 1 < n && src[i + 1] == '\'') { i += 2; continue }
                            i++; break
                        }
                        if (src[i] == '\n') line++
                        i++
                    }
                    out += Tok(TokType.STRING, src.substring(start, i), start, i, startLine)
                }
                c == '"' -> {
                    i++
                    while (i < n && src[i] != '"') { if (src[i] == '\n') line++; i++ }
                    i = minOf(n, i + 1)
                    out += Tok(TokType.QIDENT, src.substring(start, i), start, i, startLine)
                }
                c.isDigit() || (c == '.' && i + 1 < n && src[i + 1].isDigit() && !(i > 0 && src[i - 1] == '.')) -> {
                    while (i < n && src[i].isDigit()) i++
                    // a '.' followed by '.' is the range operator (1..10), not a decimal point
                    if (i < n && src[i] == '.' && !(i + 1 < n && src[i + 1] == '.')) {
                        i++
                        while (i < n && src[i].isDigit()) i++
                    }
                    if (i < n && (src[i] == 'e' || src[i] == 'E') && i + 1 < n &&
                        (src[i + 1].isDigit() || ((src[i + 1] == '+' || src[i + 1] == '-') && i + 2 < n && src[i + 2].isDigit()))
                    ) {
                        i += 2
                        while (i < n && src[i].isDigit()) i++
                    }
                    out += Tok(TokType.NUMBER, src.substring(start, i), start, i, startLine)
                }
                c.isLetter() || c == '_' -> {
                    while (i < n && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '$' || src[i] == '#')) i++
                    out += Tok(TokType.WORD, src.substring(start, i), start, i, startLine)
                }
                c == ':' && i + 1 < n && (src[i + 1].isLetterOrDigit() || src[i + 1] == '_') -> {
                    i++
                    while (i < n && (src[i].isLetterOrDigit() || src[i] == '_')) i++
                    out += Tok(TokType.BIND, src.substring(start, i), start, i, startLine)
                }
                else -> {
                    val two = if (i + 1 < n) src.substring(i, i + 2) else ""
                    if (two in twoCharOps) {
                        i += 2
                        out += Tok(TokType.OP, two, start, i, startLine)
                    } else {
                        i++
                        val type = when (c) {
                            '(', ')', ',', ';', '.', '@' -> TokType.PUNCT
                            '+', '-', '*', '/', '=', '<', '>', '%', '|', '!', '^', '~', '&', '?', ':' -> TokType.OP
                            else -> TokType.UNKNOWN
                        }
                        out += Tok(type, c.toString(), start, i, startLine)
                    }
                }
            }
        }
        return out
    }

    fun significant(src: String) = lex(src).filter { it.isSignificant }

    /** Unquotes a string literal token text: 'it''s' -> it's */
    fun unquote(text: String): String {
        var t = text
        if (t.startsWith("N'") || t.startsWith("n'")) t = t.substring(1)
        if (t.length >= 2 && t.startsWith("'") && t.endsWith("'")) t = t.substring(1, t.length - 1)
        return t.replace("''", "'")
    }

    fun quote(s: String) = "'" + s.replace("'", "''") + "'"
}
