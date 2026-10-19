package dz.kay.sqlab.plsql

import dz.kay.sqlab.engine.OraDate
import dz.kay.sqlab.engine.OraException
import dz.kay.sqlab.engine.OraValues
import dz.kay.sqlab.engine.OracleErrors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.round

enum class Kind { NUMBER, INTEGER, VARCHAR, CHAR, DATE, BOOLEAN, RECORD, ANY }

/** A resolved PL/SQL data type. */
data class PlType(
    val kind: Kind,
    val name: String,
    val len: Int? = null,
    val precision: Int? = null,
    val scale: Int? = null,
    val fields: List<String>? = null,
) {
    override fun toString() = name + when {
        len != null -> "($len)"
        precision != null && scale != null -> "($precision,$scale)"
        precision != null -> "($precision)"
        else -> ""
    }

    companion object {
        val ANY = PlType(Kind.ANY, "ANY")
        val NUMBER = PlType(Kind.NUMBER, "NUMBER")
        val VARCHAR = PlType(Kind.VARCHAR, "VARCHAR2")
        val BOOLEAN = PlType(Kind.BOOLEAN, "BOOLEAN")
        val DATE = PlType(Kind.DATE, "DATE")
        val INTEGER = PlType(Kind.INTEGER, "PLS_INTEGER")

        /** Maps an Oracle/SQLite declared type text (from a column) to a PlType. */
        fun fromDeclared(text: String): PlType {
            val m = Regex("^\\s*([A-Za-z_ 0-9]+?)\\s*(?:\\(\\s*(\\d+)\\s*(?:(?:BYTE|CHAR)\\s*)?(?:,\\s*(-?\\d+))?\\s*\\))?\\s*$", RegexOption.IGNORE_CASE).find(text)
                ?: return ANY
            val base = m.groupValues[1].trim().uppercase()
            val a = m.groupValues[2].toIntOrNull()
            val b = m.groupValues[3].toIntOrNull()
            return named(base, listOfNotNull(a, b))
        }

        fun named(base: String, args: List<Int>): PlType = when (base) {
            "VARCHAR2", "VARCHAR", "NVARCHAR2", "STRING", "LONG", "CLOB", "NCLOB", "TEXT", "RAW", "LONG RAW" -> PlType(Kind.VARCHAR, base, len = args.firstOrNull())
            "CHAR", "NCHAR", "CHARACTER" -> PlType(Kind.CHAR, base, len = args.firstOrNull() ?: 1)
            "NUMBER", "NUMERIC", "DECIMAL", "DEC", "FLOAT", "REAL", "DOUBLE PRECISION", "BINARY_FLOAT", "BINARY_DOUBLE", "SIMPLE_DOUBLE", "DOUBLE" ->
                PlType(Kind.NUMBER, base, precision = args.getOrNull(0), scale = args.getOrNull(1) ?: (if (args.isNotEmpty() && base in setOf("NUMBER", "NUMERIC", "DECIMAL", "DEC")) 0 else null))
            "INTEGER", "INT", "SMALLINT", "PLS_INTEGER", "BINARY_INTEGER", "NATURAL", "NATURALN", "POSITIVE", "POSITIVEN", "SIGNTYPE", "SIMPLE_INTEGER" ->
                PlType(Kind.INTEGER, base)
            "DATE", "TIMESTAMP" -> PlType(Kind.DATE, base)
            "BOOLEAN" -> PlType(Kind.BOOLEAN, base)
            else -> PlType(Kind.ANY, base)
        }
    }
}

/** A record (%ROWTYPE, cursor row, :NEW/:OLD). Fields are uppercase. */
class PlRecord(val fields: MutableMap<String, Any?>, val readOnlyReason: String? = null) {
    fun copy() = PlRecord(LinkedHashMap(fields))
    override fun toString() = fields.toString()
}

/** Value helpers with Oracle semantics. */
object PlValues {
    /** Oracle's default date display used for implicit date-to-text conversion (French NLS). */
    var defaultDateFormat = "DD/MM/RR"

    fun fromSql(v: Any?): Any? = when (v) {
        is Long -> v.toDouble()
        is Int -> v.toDouble()
        is Float -> v.toDouble()
        is String -> if (v.isEmpty()) null else v
        else -> v
    }

    fun toSql(v: Any?): Any? = when (v) {
        is Double -> if (v == floor(v) && abs(v) < 9.0e15) v.toLong() else v
        is OraDate -> v.iso()
        is Boolean -> if (v) 1L else 0L
        is PlRecord -> throw OraException(382, "expression is of wrong type", "A whole record can't be used as a single value.", prefix = "PLS")
        else -> v
    }

    fun toText(v: Any?): String? = when (v) {
        null -> null
        is String -> v
        is Double -> OraValues.formatNumber(v, true)
        is OraDate -> OraValues.formatDate(v, defaultDateFormat)
        is Boolean -> throw OraException(306, "wrong number or types of arguments in call to '||'",
            "A BOOLEAN can't be turned into text. Use CASE WHEN b THEN 'TRUE' ELSE 'FALSE' END.", prefix = "PLS")
        is PlRecord -> throw OraException(306, "wrong number or types of arguments", "A record can't be used as text; use one of its fields.", prefix = "PLS")
        else -> v.toString()
    }

    fun toNumber(v: Any?): Double? = when (v) {
        null -> null
        is Double -> v
        is Long -> v.toDouble()
        is Int -> v.toDouble()
        is String -> OraValues.parseNumber(v) ?: throw OracleErrors.valueError("character to number conversion error")
        is Boolean -> throw OraException(382, "expression is of wrong type", "A BOOLEAN can't be used as a number.", prefix = "PLS")
        is OraDate -> throw OraException(932, "inconsistent datatypes: expected NUMBER got DATE")
        else -> throw OracleErrors.valueError("conversion error")
    }

    fun toDate(v: Any?): OraDate? = when (v) {
        null -> null
        is OraDate -> v
        is String -> OraDate.parseIso(v)
            ?: OraValues.parseDate(v, defaultDateFormat)
            ?: OraValues.parseDate(v, "DD/MM/YYYY")
            ?: OraValues.parseDate(v, "DD-MON-RR")
            ?: throw OraException(1858, "a non-numeric character was found where a numeric was expected",
                "'$v' isn't a date Oracle understands. Use TO_DATE('$v', 'format').")
        is Double -> throw OraException(932, "inconsistent datatypes: expected DATE got NUMBER")
        else -> throw OraException(932, "inconsistent datatypes")
    }

    fun toBool(v: Any?): Boolean? = when (v) {
        null -> null
        is Boolean -> v
        else -> throw OraException(382, "expression is of wrong type",
            "A condition must be TRUE or FALSE, e.g. IF x > 0 THEN, not IF x THEN.", prefix = "PLS")
    }

    fun roundTo(d: Double, places: Int): Double {
        val f = 10.0.pow(places)
        val r = round(abs(d) * f) / f
        return if (d < 0) -r else r
    }

    /** Converts [v] for storage in a variable of [type]; enforces sizes like Oracle. */
    fun coerce(v: Any?, type: PlType, name: String): Any? {
        if (v == null) return null
        return when (type.kind) {
            Kind.ANY -> if (v is Long) v.toDouble() else v
            Kind.NUMBER -> {
                var d = toNumber(v)!!
                if (type.scale != null) d = roundTo(d, type.scale)
                if (type.precision != null) {
                    val limit = 10.0.pow(type.precision - (type.scale ?: 0))
                    if (abs(d) >= limit) throw OracleErrors.valueError("number precision too large")
                }
                d
            }
            Kind.INTEGER -> {
                val d = toNumber(v)!!
                val r = roundTo(d, 0)
                if (type.name in setOf("NATURAL", "NATURALN") && r < 0) throw OracleErrors.valueError("value out of range")
                if (type.name in setOf("POSITIVE", "POSITIVEN") && r < 1) throw OracleErrors.valueError("value out of range")
                if (type.name in setOf("PLS_INTEGER", "BINARY_INTEGER", "SIMPLE_INTEGER") && abs(r) > 2147483647.0)
                    throw OraException(1426, "numeric overflow")
                r
            }
            Kind.VARCHAR, Kind.CHAR -> {
                val s = toText(v) ?: return null
                if (type.len != null && s.length > type.len)
                    throw OraException(6502, "PL/SQL: numeric or value error: character string buffer too small",
                        "The value '${if (s.length > 30) s.take(30) + "…" else s}' has ${s.length} characters, but $name is ${type}.")
                if (type.kind == Kind.CHAR && type.len != null) s.padEnd(type.len) else s
            }
            Kind.DATE -> toDate(v)
            Kind.BOOLEAN -> toBool(v)
            Kind.RECORD -> when (v) {
                is PlRecord -> {
                    val fields = type.fields
                    if (fields == null) v.copy()
                    else {
                        val src = v.fields.values.toList()
                        if (src.size != fields.size) throw OraException(6504, "PL/SQL: Return types of Result Set variables or query do not match",
                            "The row has ${src.size} columns but the record has ${fields.size} fields.")
                        val m = LinkedHashMap<String, Any?>()
                        fields.forEachIndexed { i, f -> m[f] = src[i] }
                        PlRecord(m)
                    }
                }
                else -> throw OraException(382, "expression is of wrong type", "Assign a whole row (SELECT * … INTO rec) or one field at a time.", prefix = "PLS")
            }
        }
    }

    // ---------------------------------------------------------------- comparisons

    /** Compares two non-null values; returns negative, zero or positive. */
    fun compare(a: Any, b: Any): Int {
        if (a is Double || b is Double) {
            if (a is OraDate || b is OraDate) return compareDates(a, b)
            return toNumber(a)!!.compareTo(toNumber(b)!!)
        }
        if (a is OraDate || b is OraDate) return compareDates(a, b)
        if (a is Boolean && b is Boolean) return a.compareTo(b)
        if (a is String && b is String) return a.compareTo(b)
        return toText(a)!!.compareTo(toText(b)!!)
    }

    private fun compareDates(a: Any, b: Any) = toDate(a)!!.compareTo(toDate(b)!!)

    /** Oracle LIKE: % and _, case-sensitive, optional escape character. */
    fun like(s: String, pattern: String, escape: Char?): Boolean {
        val rx = StringBuilder("^")
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                escape != null && c == escape && i + 1 < pattern.length -> { rx.append(Regex.escape(pattern[i + 1].toString())); i += 2; continue }
                c == '%' -> rx.append("[\\s\\S]*")
                c == '_' -> rx.append("[\\s\\S]")
                else -> rx.append(Regex.escape(c.toString()))
            }
            i++
        }
        rx.append("$")
        return Regex(rx.toString()).matches(s)
    }
}
