package dz.kay.sqlab.engine

enum class UnitKind { SQL, PLSQL, COMMAND }

/**
 * One runnable piece of a script. [text] excludes the terminating ';' (SQL) or '/' line.
 * [startOffset]/[endOffset] are positions in the whole script; [startLine] is 1-based.
 */
data class ScriptUnit(
    val kind: UnitKind,
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val startLine: Int,
)

/**
 * Splits a script the way SQL*Plus and SQL Developer do:
 * - SQL statements end with ';' (or a line holding only '/').
 * - PL/SQL units (DECLARE/BEGIN blocks, CREATE PROCEDURE/FUNCTION/TRIGGER) end with a
 *   '/' line; when the '/' is forgotten, the unit ends after the END; that closes it.
 * - SQL*Plus commands (SET, DESC, EXEC, PROMPT, SHOW) end at the end of their line.
 */
object ScriptSplitter {
    private val commandWords = setOf("HELP", "BREAK", "SET", "DESC", "DESCRIBE", "EXEC", "EXECUTE", "PROMPT", "SHOW", "CLEAR", "SPOOL", "CONNECT", "CONN", "REM", "REMARK")
    private val plsqlCreates = setOf("PROCEDURE", "FUNCTION", "TRIGGER", "PACKAGE", "TYPE")

    private val statementStarts = setOf(
        "SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "DROP", "ALTER", "TRUNCATE", "COMMIT", "ROLLBACK",
        "GRANT", "REVOKE", "MERGE", "WITH", "BEGIN", "DECLARE", "DESC", "DESCRIBE",
    )
    /** Words after which a SELECT/WITH on the next line still belongs to the same statement. */
    private val continuations = setOf("UNION", "INTERSECT", "MINUS", "EXCEPT", "ALL", "AS", "IS", "THEN", "ELSE")

    /** A statement with no ';' that runs on into the next one. Lines are 1-based in the script. */
    data class MissingTerminator(val line: Int, val nextLine: Int)

    /**
     * Finds SQL statements that lack their ';' and so swallow the statement after them.
     * A new statement is only assumed when its keyword starts a line, at the top level, after a
     * blank or comment line: that's how exercise sheets separate questions, and it avoids flagging
     * subqueries, INSERT … SELECT or CREATE … AS SELECT.
     */
    fun missingTerminators(script: String): List<MissingTerminator> {
        val out = ArrayList<MissingTerminator>()
        for (u in split(script)) {
            if (u.kind != UnitKind.SQL) continue
            val toks = Lexer.lex(u.text)
            var depth = 0
            var prev: Tok? = null
            var newlines = 0
            for (t in toks) {
                when {
                    t.type == TokType.SPACE -> newlines += t.text.count { it == '\n' }
                    t.type == TokType.COMMENT -> {}
                    else -> {
                        val p = prev
                        if (p != null && depth == 0 && newlines >= 2 && t.type == TokType.WORD && t.upper in statementStarts &&
                            !(p.type == TokType.WORD && p.upper in continuations) && !p.isOp("(", ",")
                        ) out += MissingTerminator(u.startLine + p.line - 1, u.startLine + t.line - 1)
                        if (t.isOp("(")) depth++
                        if (t.isOp(")")) depth--
                        prev = t
                        newlines = 0
                    }
                }
            }
        }
        return out
    }

    fun split(script: String): List<ScriptUnit> {
        val toks = Lexer.lex(script)
        val units = ArrayList<ScriptUnit>()
        var i = 0
        while (i < toks.size) {
            // skip to the first significant token
            while (i < toks.size && !toks[i].isSignificant) i++
            if (i >= toks.size) break
            val first = toks[i]
            if (isSlashLine(toks, i)) { i++; continue }
            val kind = classify(toks, i)
            val startIdx = i
            var endIdx: Int      // exclusive index of the unit's last token
            var next: Int        // where scanning continues
            when (kind) {
                UnitKind.COMMAND -> {
                    var j = i
                    while (j < toks.size && !(toks[j].type == TokType.SPACE && toks[j].text.contains('\n'))) {
                        if (toks[j].isOp(";")) break
                        j++
                    }
                    endIdx = j
                    next = if (j < toks.size && toks[j].isOp(";")) j + 1 else j
                }
                UnitKind.SQL -> {
                    var j = i
                    var depth = 0
                    while (j < toks.size) {
                        val t = toks[j]
                        if (t.isOp("(")) depth++
                        if (t.isOp(")")) depth--
                        if (t.isOp(";") && depth <= 0) break
                        if (isSlashLine(toks, j)) break
                        j++
                    }
                    endIdx = j
                    next = if (j < toks.size) j + 1 else j
                }
                UnitKind.PLSQL -> {
                    var j = i
                    var depth = 0
                    var opened = false
                    var prevSig: Tok? = null
                    var afterEnd = false
                    var pendingSubs = 0   // nested PROCEDURE/FUNCTION bodies declared before the main BEGIN
                    var headerSkipped = !toks[i].isWord("CREATE")
                    // a type body or a package holds several subprograms and closes with an END of its own
                    val container = isContainer(toks, i)
                    if (container) headerSkipped = true
                    endIdx = toks.size
                    next = toks.size
                    while (j < toks.size) {
                        val t = toks[j]
                        if (isSlashLine(toks, j)) { endIdx = j; next = j + 1; break }
                        if (t.isSignificant) {
                            if (t.isWord("PROCEDURE", "FUNCTION", "TRIGGER") && depth == 0) {
                                if (!headerSkipped) headerSkipped = true
                                else if (hasBody(toks, j)) pendingSubs++
                            }
                            if (t.isWord("BEGIN")) { depth++; opened = true }
                            else if (t.isWord("CASE") && !(prevSig?.isWord("END") ?: false)) depth++
                            else if (t.isWord("END")) {
                                // END IF / END LOOP close IF / LOOP, which we don't count
                                val nxt = nextSig(toks, j)
                                if (nxt == null || !nxt.isWord("IF", "LOOP")) depth--
                                afterEnd = true
                                // the END that closes the type body or the package: the unit stops at its ';'
                                if (container && depth < 0) {
                                    var e = j + 1
                                    while (e < toks.size && !toks[e].isOp(";") && !isSlashLine(toks, e)) e++
                                    endIdx = minOf(e + 1, toks.size); next = endIdx
                                    if (e < toks.size && isSlashLine(toks, e)) { endIdx = e; next = e + 1 }
                                    break
                                }
                            }
                            if (t.isOp(";") && opened && depth <= 0 && afterEnd) {
                                if (pendingSubs > 0) { pendingSubs--; opened = false }
                                else { endIdx = j + 1; next = j + 1; break }
                            }
                            if (t.isOp(";")) afterEnd = false
                            prevSig = t
                        }
                        j++
                    }
                }
            }
            // trim trailing whitespace/comments
            var lastIdx = endIdx - 1
            while (lastIdx > startIdx && !toks[lastIdx].isSignificant) lastIdx--
            val so = first.start
            val eo = if (lastIdx >= startIdx) toks[lastIdx].end else first.end
            val text = script.substring(so, eo)
            if (text.isNotBlank()) units += ScriptUnit(kind, text, so, eo, first.line)
            i = maxOf(next, i + 1)
        }
        return units
    }

    /** Finds the unit containing [offset], or the closest one before it. */
    fun unitAt(script: String, offset: Int): ScriptUnit? {
        val units = split(script)
        return units.firstOrNull { offset in it.startOffset..it.endOffset + 1 }
            ?: units.lastOrNull { it.endOffset < offset }
            ?: units.firstOrNull()
    }

    /** True when the PROCEDURE/FUNCTION at [at] has a body (IS/AS), not a forward declaration (;). */
    private fun hasBody(toks: List<Tok>, at: Int): Boolean {
        var k = at + 1
        var depth = 0
        while (k < toks.size) {
            val t = toks[k]
            if (t.isOp("(")) depth++
            if (t.isOp(")")) depth--
            if (depth == 0 && t.isWord("IS", "AS")) return true
            if (depth == 0 && t.isOp(";")) return false
            k++
        }
        return false
    }

    /** CREATE [OR REPLACE] TYPE BODY … or PACKAGE [BODY] … */
    private fun isContainer(toks: List<Tok>, i: Int): Boolean {
        if (!toks[i].isWord("CREATE")) return false
        val words = ArrayList<Tok>()
        var k = i
        while (k < toks.size && words.size < 6) { if (toks[k].isSignificant) words += toks[k]; k++ }
        var p = 1
        if (words.getOrNull(p)?.isWord("OR") == true) p += 2
        while (words.getOrNull(p)?.isWord("EDITIONABLE", "NONEDITIONABLE") == true) p++
        return words.getOrNull(p)?.isWord("PACKAGE") == true || (words.getOrNull(p)?.isWord("TYPE") == true && words.getOrNull(p + 1)?.isWord("BODY") == true)
    }

    private fun nextSig(toks: List<Tok>, from: Int): Tok? {
        var k = from + 1
        while (k < toks.size) { if (toks[k].isSignificant) return toks[k]; k++ }
        return null
    }

    private fun classify(toks: List<Tok>, i: Int): UnitKind {
        val t = toks[i]
        if (t.isWord("DECLARE", "BEGIN")) return UnitKind.PLSQL
        if (t.isWord("CREATE")) {
            var k = i
            val words = ArrayList<Tok>()
            while (k < toks.size && words.size < 5) { if (toks[k].isSignificant) words += toks[k]; k++ }
            var p = 1
            if (p < words.size && words[p].isWord("OR")) p += 2
            while (p < words.size && words[p].isWord("EDITIONABLE", "NONEDITIONABLE")) p++
            // a type spec (not its BODY) has no PL/SQL inside: it ends at its ';' like a table
            if (p < words.size && words[p].isWord("TYPE") && words.getOrNull(p + 1)?.isWord("BODY") != true) return UnitKind.SQL
            if (p < words.size && words[p].upper in plsqlCreates) return UnitKind.PLSQL
        }
        if (t.type == TokType.WORD && t.upper in commandWords) {
            // EXECUTE IMMEDIATE only exists inside PL/SQL
            val nxt = nextSig(toks, i)
            if (t.isWord("EXECUTE") && nxt?.isWord("IMMEDIATE") == true) return UnitKind.SQL
            return UnitKind.COMMAND
        }
        if (t.isOp("@")) return UnitKind.COMMAND
        return UnitKind.SQL
    }

    /** True if toks[idx] is a '/' that sits alone on its line. */
    fun isSlashLine(toks: List<Tok>, idx: Int): Boolean {
        val t = toks[idx]
        if (!(t.type == TokType.OP && t.text == "/")) return false
        val before = if (idx > 0) toks[idx - 1] else null
        val okBefore = before == null || (before.type == TokType.SPACE && before.text.contains('\n'))
        val after = if (idx + 1 < toks.size) toks[idx + 1] else null
        val okAfter = after == null || (after.type == TokType.SPACE && after.text.contains('\n')) ||
            (after.type == TokType.SPACE && idx + 2 >= toks.size)
        return okBefore && okAfter
    }
}
