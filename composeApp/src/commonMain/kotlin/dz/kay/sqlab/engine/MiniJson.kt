package dz.kay.sqlab.engine

import kotlin.math.abs
import kotlin.math.floor

/** A tiny JSON reader and writer (the engine runs on JS and native too, without a JSON library). */
object MiniJson {
    /** Objects become LinkedHashMap, arrays ArrayList, numbers Double. */
    fun parse(text: String): Any? = Reader(text).value()

    fun write(v: Any?): String = StringBuilder().also { write(v, it) }.toString()

    private fun write(v: Any?, out: StringBuilder) {
        when (v) {
            null -> out.append("null")
            is Boolean -> out.append(if (v) "true" else "false")
            is Double -> out.append(if (v == floor(v) && abs(v) < 9.0e15) v.toLong().toString() else v.toString())
            is Number -> out.append(v.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, x) in v) { if (!first) out.append(','); first = false; string(k.toString(), out); out.append(':'); write(x, out) }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                v.forEachIndexed { n, x -> if (n > 0) out.append(','); write(x, out) }
                out.append(']')
            }
            else -> string(v.toString(), out)
        }
    }

    private fun string(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else -> if (c < ' ') out.append("\\u").append(c.code.toString(16).padStart(4, '0')) else out.append(c)
        }
        out.append('"')
    }

    private class Reader(val t: String) {
        var i = 0
        fun value(): Any? {
            ws()
            return when (t[i]) {
                '{' -> { i++; val m = LinkedHashMap<String, Any?>(); ws(); if (t[i] == '}') { i++; return m }
                    while (true) { ws(); val k = string(); ws(); i++; m[k] = value(); ws(); if (t[i++] == '}') break }; m }
                '[' -> { i++; val l = ArrayList<Any?>(); ws(); if (t[i] == ']') { i++; return l }
                    while (true) { l += value(); ws(); if (t[i++] == ']') break }; l }
                '"' -> string()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> { val st = i; while (i < t.length && t[i] in "+-.eE0123456789") i++; t.substring(st, i).toDouble() }
            }
        }
        fun ws() { while (i < t.length && t[i].isWhitespace()) i++ }
        fun string(): String {
            val sb = StringBuilder(); i++
            while (t[i] != '"') {
                if (t[i] == '\\') {
                    i++
                    when (t[i]) {
                        'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                        'u' -> { sb.append(t.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                        else -> sb.append(t[i])
                    }
                } else sb.append(t[i])
                i++
            }
            i++
            return sb.toString()
        }
    }
}
