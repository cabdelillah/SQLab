package dz.kay.sqlab.engine

/**
 * Oracle object types and collections (CREATE TYPE … AS OBJECT, VARRAY(n) OF, TABLE OF).
 *
 * A value is kept as JSON text in its SQLite column, tagged with its type:
 * an object is {"_t":"ADRESSE_T","RUE":…,"VILLE":…}, a collection {"_t":"TELS_T","v":[…]}.
 * Statements are rewritten before translation:
 * - a constructor adresse_t('…', '…') becomes json_object(…), checked against the type;
 * - c.adr.ville reads an attribute with json_extract, and SET c.adr.ville = x writes it with json_set;
 * - TABLE(c.tels) in FROM unnests a collection (json_each), with COLUMN_VALUE or the element's attributes.
 * Results show values the way SQL*Plus does: ADRESSE_T('1 rue A', 'Alger').
 */
class ObjectTypes(private val s: Session) {

    data class UserType(
        val name: String,
        /** OBJECT, VARRAY or TABLE */
        val kind: String,
        val attributes: List<Pair<String, String>>,
        val element: String?,
        val limit: Int?,
        val source: String,
    ) {
        val isCollection get() = kind != "OBJECT"
    }

    private var cache: Map<String, UserType>? = null

    /** The user's types by upper-case name. */
    fun all(): Map<String, UserType> = cache ?: s.conn.query("SELECT name, kind, attrs, elem, lim, source FROM sqlab_types ORDER BY name").rows.associate { r ->
        val attrs = r[2]?.toString().orEmpty().lines().filter { it.isNotBlank() }.map { it.substringBefore(' ') to it.substringAfter(' ') }
        r[0].toString().uppercase() to UserType(r[0].toString().uppercase(), r[1].toString(), attrs, r[3]?.toString(), r[4]?.toString()?.toDoubleOrNull()?.toInt(), r[5]?.toString().orEmpty())
    }.also { cache = it }

    fun get(name: String) = all()[name.trim('"').uppercase()]

    // ------------------------------------------------------------------ CREATE / DROP

    /** CREATE [OR REPLACE] TYPE name [FORCE] AS|IS OBJECT (…) | VARRAY(n) OF t | TABLE OF t. */
    fun create(sig: List<Tok>): SqlOutcome {
        var i = 1
        var orReplace = false
        if (sig.getOrNull(i)?.isWord("OR") == true) { orReplace = true; i += 2 }
        while (sig.getOrNull(i)?.isWord("EDITIONABLE", "NONEDITIONABLE") == true) i++
        i++  // TYPE
        if (sig.getOrNull(i)?.isWord("BODY") == true)
            throw OraException(0, "Type bodies (MEMBER methods) aren't run in SQLab yet.",
                "Object types, VARRAYs and nested tables work, without methods. Write the logic in a FUNCTION or PROCEDURE that takes the object instead.")
        val name = sig.getOrNull(i)?.text?.trim('"') ?: throw OraException(902, "invalid datatype", "Give the type a name: CREATE TYPE adresse_t AS OBJECT (…);")
        i++
        if (sig.getOrNull(i)?.isWord("FORCE") == true) i++
        if (sig.getOrNull(i)?.isWord("UNDER") == true)
            throw OraException(0, "Type inheritance (UNDER) isn't supported in SQLab yet.",
                "Give the sub-type all the attributes it needs, or model it as a separate table (a specialisation).")
        if (sig.getOrNull(i)?.isWord("AS", "IS") != true)
            throw OraException(103, "Encountered the symbol \"${sig.getOrNull(i)?.text ?: "end of file"}\" when expecting one of the following: AS IS",
                "Write CREATE TYPE ${name.lowercase()} AS OBJECT (…), AS VARRAY(n) OF type, or AS TABLE OF type.", prefix = "PLS")
        i++
        val upper = name.uppercase()
        val existing = get(upper)
        val clash = s.conn.query("SELECT 1 FROM main.sqlite_master WHERE name = ? COLLATE NOCASE UNION ALL SELECT 1 FROM sqlab_objects WHERE name = ? UNION ALL SELECT 1 FROM sqlab_sequences WHERE name = ?",
            listOf(name, name, name)).rows.isNotEmpty()
        if (clash || (existing != null && !orReplace))
            throw OraException(955, "name is already used by an existing object",
                if (existing != null) "Use CREATE OR REPLACE TYPE to change it (or DROP TYPE ${name.lowercase()} first)." else "Choose another name: types usually end in _T.")
        if (existing != null && dependents(upper).isNotEmpty())
            throw OraException(2303, "cannot drop or replace a type with type or table dependents",
                "${dependents(upper).joinToString()} use${if (dependents(upper).size == 1) "s" else ""} ${upper}. Drop them first, or create a new type.")

        val w = sig.getOrNull(i)
        val type: UserType = when {
            w?.isWord("OBJECT") == true -> {
                if (sig.getOrNull(i + 1)?.isOp("(") != true) throw OraException(906, "missing left parenthesis", "List the attributes: AS OBJECT (rue VARCHAR2(40), ville VARCHAR2(30)).")
                val (elements, _) = Ddl.splitElements(sig, i + 1)
                val attrs = ArrayList<Pair<String, String>>()
                for (el in elements) {
                    if (el.firstOrNull()?.isWord("MEMBER", "STATIC", "MAP", "ORDER", "CONSTRUCTOR", "FINAL", "NOT", "OVERRIDING") == true)
                        throw OraException(0, "Type methods (MEMBER FUNCTION, MAP, ORDER…) aren't run in SQLab yet.",
                            "Keep the attributes in the type, and write the method as a FUNCTION that takes the object.")
                    val col = Ddl.columnOf(el) ?: continue
                    checkAttributeType(col.typeTokens, name)
                    if (attrs.any { it.first == col.name.uppercase() }) throw OraException(0, "duplicate attribute name ${col.name.uppercase()}")
                    attrs += col.name.uppercase() to col.fullType.uppercase()
                }
                if (attrs.isEmpty()) throw OraException(0, "an object type needs at least one attribute", "AS OBJECT (rue VARCHAR2(40), ville VARCHAR2(30))")
                UserType(upper, "OBJECT", attrs, null, null, Ddl.join(sig) + ";")
            }
            w?.isWord("VARRAY") == true || (w?.isWord("VARYING") == true && sig.getOrNull(i + 1)?.isWord("ARRAY") == true) -> {
                var k = if (w.isWord("VARYING")) i + 2 else i + 1
                if (sig.getOrNull(k)?.isOp("(") != true) throw OraException(906, "missing left parenthesis", "A VARRAY needs its maximum size: AS VARRAY(3) OF VARCHAR2(15).")
                val limit = sig.getOrNull(k + 1)?.text?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
                    ?: throw OraException(0, "the VARRAY size must be a positive number", "AS VARRAY(3) OF VARCHAR2(15)")
                k += 3
                if (sig.getOrNull(k)?.isWord("OF") != true) throw OraException(905, "missing keyword", "AS VARRAY($limit) OF type")
                val elem = sig.subList(k + 1, sig.size).takeWhile { !it.isOp(";") && !it.isWord("NOT") }
                checkAttributeType(elem, name)
                UserType(upper, "VARRAY", emptyList(), Ddl.join(elem).uppercase().replace(" (", "(").replace("( ", "(").replace(" )", ")"), limit, Ddl.join(sig) + ";")
            }
            w?.isWord("TABLE") == true -> {
                if (sig.getOrNull(i + 1)?.isWord("OF") != true) throw OraException(905, "missing keyword", "AS TABLE OF type")
                val elem = sig.subList(i + 2, sig.size).takeWhile { !it.isOp(";") && !it.isWord("NOT") }
                checkAttributeType(elem, name)
                UserType(upper, "TABLE", emptyList(), Ddl.join(elem).uppercase().replace(" (", "(").replace("( ", "(").replace(" )", ")"), null, Ddl.join(sig) + ";")
            }
            else -> throw OraException(103, "Encountered the symbol \"${w?.text ?: "end of file"}\" when expecting one of the following: OBJECT VARRAY TABLE",
                "Write AS OBJECT (…), AS VARRAY(n) OF type, or AS TABLE OF type.", prefix = "PLS")
        }
        s.conn.execute("INSERT OR REPLACE INTO sqlab_types (name, kind, attrs, elem, lim, source) VALUES (?, ?, ?, ?, ?, ?)",
            listOf(upper, type.kind, type.attributes.joinToString("\n") { "${it.first} ${it.second}" }, type.element, type.limit, type.source))
        cache = null
        return SqlOutcome(message = "Type ${upper} created.")
    }

    private fun checkAttributeType(typeTokens: List<Tok>, owner: String) {
        val tn = typeTokens.firstOrNull()?.upper ?: throw OraException(902, "invalid datatype", "Each attribute needs a type.")
        if (tn == owner.uppercase()) throw OraException(0, "a type can't contain itself", "Use a collection (TABLE OF) of another type, or a REF.")
        if (tn in Ddl.oracleTypes || get(tn) != null) return
        throw OraException(201, "identifier '$tn' must be declared",
            "Create the type $tn before the type that uses it (types are created in order, like tables).", prefix = "PLS")
    }

    /** Types and tables that use [name]. */
    fun dependents(name: String): List<String> {
        val n = name.uppercase()
        val types = all().values.filter { t -> t.name != n && (t.element?.substringBefore('(') == n || t.attributes.any { it.second.substringBefore('(') == n }) }.map { it.name }
        val tables = s.userTables().filter { t ->
            s.conn.query("SELECT 1 FROM pragma_table_info(?) WHERE upper(type) = ?", listOf(t, n)).rows.isNotEmpty()
        }.map { it.uppercase() }
        return types + tables
    }

    fun drop(name: String, force: Boolean, ifExists: Boolean): SqlOutcome {
        val t = get(name)
        if (t == null) {
            if (ifExists) return SqlOutcome(message = "Type ${name.uppercase()} dropped.")
            throw OraException(4043, "object ${name.uppercase()} does not exist")
        }
        val deps = dependents(t.name)
        if (deps.isNotEmpty() && !force)
            throw OraException(2303, "cannot drop or replace a type with type or table dependents",
                "${deps.joinToString()} use${if (deps.size == 1) "s" else ""} ${t.name}. Drop them first, or write DROP TYPE ${t.name.lowercase()} FORCE.")
        s.conn.execute("DELETE FROM sqlab_types WHERE name = ?", listOf(t.name))
        cache = null
        return SqlOutcome(message = "Type ${t.name} dropped.")
    }

    // ------------------------------------------------------------------ CREATE TABLE … OF type

    /** The column list of CREATE TABLE t OF type [(constraints)], as CREATE TABLE elements. */
    fun objectTableElements(sig: List<Tok>): Pair<String, List<List<Tok>>>? {
        if (!Ddl.isCreateTable(sig)) return null
        val ti = sig.indexOfFirst { it.isWord("TABLE") }
        val ofIdx = ti + 2
        if (sig.getOrNull(ofIdx)?.isWord("OF") != true) return null
        val tableName = sig[ti + 1].text.trim('"')
        val type = get(sig.getOrNull(ofIdx + 1)?.text ?: "")
            ?: throw OraException(902, "invalid datatype", "There's no type ${sig.getOrNull(ofIdx + 1)?.text?.uppercase()}. Create it first with CREATE TYPE.")
        if (type.isCollection) throw OraException(22913, "must specify table name for nested table column or attribute",
            "A table OF a type needs an object type. For a collection, use a column: CREATE TABLE t (id NUMBER, tels ${type.name.lowercase()}).")
        val extras = if (sig.getOrNull(ofIdx + 2)?.isOp("(") == true) Ddl.splitElements(sig, ofIdx + 2).first else emptyList()
        val line = sig[ti].line
        fun toks(text: String) = Lexer.significant(text).map { it.copy(line = line) }
        val elements = ArrayList<List<Tok>>()
        for ((attr, t) in type.attributes) {
            // "id PRIMARY KEY" in the list adds to the attribute's column
            val extra = extras.firstOrNull { it.firstOrNull()?.upper == attr && it.size > 1 }
            elements += toks("$attr $t") + (extra?.drop(1) ?: emptyList())
        }
        elements += extras.filter { el -> type.attributes.none { it.first == el.firstOrNull()?.upper } }
        return tableName to elements
    }

    // ------------------------------------------------------------------ statements

    private var columnsVersion = -1L
    private var objectColumns: Map<String, String> = emptyMap()

    /** Column name → type name, for every column whose type is a user type. */
    private fun objectColumns(): Map<String, String> {
        val version = (try { s.conn.query("PRAGMA schema_version").single() } catch (_: Exception) { null }).toLongOrZero()
        if (version != columnsVersion) {
            val types = all()
            objectColumns = if (types.isEmpty()) emptyMap() else try {
                s.conn.query("SELECT DISTINCT upper(p.name), upper(p.type) FROM main.sqlite_master m JOIN pragma_table_info(m.name) p WHERE m.type = 'table'")
                    .rows.filter { it[1].toString() in types }.associate { it[0].toString() to it[1].toString() }
            } catch (_: Exception) { emptyMap() }
            columnsVersion = version
        }
        return objectColumns
    }

    private fun tok(like: Tok, type: TokType, text: String) = Tok(type, text, like.start, like.end, like.line)
    private fun word(like: Tok, text: String) = tok(like, TokType.WORD, text)
    private fun op(like: Tok, text: String) = tok(like, TokType.OP, text)
    private fun str(like: Tok, text: String) = tok(like, TokType.STRING, "'" + text.replace("'", "''") + "'")

    /** Rewrites constructors, attribute reads and writes, and TABLE(collection) into SQLite's JSON functions. */
    fun rewrite(sig: List<Tok>): List<Tok> {
        val types = all()
        if (types.isEmpty()) return sig
        val cols = objectColumns()
        // TABLE(…) aliases first: their attributes are read through the alias anywhere in the statement
        val unnest = HashMap<String, UserType?>()   // alias → element type (null: scalar)
        var auto = 0
        val named = ArrayList<Tok>(sig)
        run {
            var i = 0
            while (i < named.size) {
                if (isTableCall(named, i)) {
                    val (_, close) = Ddl.splitElements(named, i + 1)
                    val inner = named.subList(i + 2, close)
                    val elem = collectionOf(inner, cols)?.element?.let { get(it.substringBefore('(')) }
                    var a = close + 1
                    if (named.getOrNull(a)?.isWord("AS") == true) a++
                    val aliasTok = named.getOrNull(a)
                    if (aliasTok != null && aliasTok.type == TokType.WORD && !aliasTok.isWord("WHERE", "JOIN", "ON", "GROUP", "ORDER", "UNION", "MINUS", "INTERSECT", "CROSS", "LEFT", "INNER", "HAVING") ) {
                        unnest[aliasTok.upper] = elem
                    } else {
                        val alias = "SQLAB_T${++auto}"
                        named.add(close + 1, word(named[close], alias))
                        unnest[alias] = elem
                    }
                    i = close + 1
                } else i++
            }
        }
        return rewriteRange(named, types, cols, unnest)
    }

    private fun isTableCall(t: List<Tok>, i: Int) =
        t[i].isWord("TABLE") && t.getOrNull(i + 1)?.isOp("(") == true && (t.getOrNull(i - 1)?.let { it.isWord("FROM", "JOIN") || it.isOp(",") } == true)

    /** The collection type an expression (c.tels, or SELECT tels FROM …) gives. */
    private fun collectionOf(expr: List<Tok>, cols: Map<String, String>): UserType? =
        expr.asReversed().firstNotNullOfOrNull { t -> cols[t.upper]?.let { get(it) }?.takeIf { it.isCollection } }

    private fun rewriteRange(sig: List<Tok>, types: Map<String, UserType>, cols: Map<String, String>, unnest: Map<String, UserType?>): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        var inSet = false
        var depth = 0
        val selectDepths = HashSet<Int>()
        fun selectItemStart() = depth in selectDepths && out.lastOrNull()?.let { it.isWord("SELECT", "DISTINCT", "ALL") || it.isOp(",") } == true
        fun selectItemEndsAt(k: Int) = depth in selectDepths && sig.getOrNull(k).let { it == null || it.isOp(",") || it.isWord("FROM", "INTO") }
        while (i < sig.size) {
            val t = sig[i]
            if (t.isOp("(")) depth++
            if (t.isOp(")")) { selectDepths.remove(depth); depth-- }
            if (t.isWord("SELECT")) selectDepths += depth
            if (t.isWord("FROM", "INTO")) selectDepths.remove(depth)
            if (t.isWord("SET") && depth == 0) inSet = true
            if (t.isWord("WHERE") && depth == 0) inSet = false
            val prev = out.lastOrNull()

            // SELECT * over TABLE(…): the collection's values as COLUMN_VALUE or its attributes, not json_each's columns
            if (t.isOp("*") && unnest.isNotEmpty() && prev?.isWord("SELECT", "DISTINCT") == true && depth in selectDepths) {
                val items = starItems(sig, i, unnest, t)
                if (items != null) { out += items; i++; continue }
            }
            if (t.type == TokType.WORD && sig.getOrNull(i + 1)?.isOp(".") == true && sig.getOrNull(i + 2)?.isOp("*") == true && t.upper in unnest) {
                out += unnestItems(t, t.upper, unnest[t.upper]); i += 3; continue
            }

            // a constructor: adresse_t('…', '…')
            val type = if (t.type == TokType.WORD) types[t.upper] else null
            if (type != null && sig.getOrNull(i + 1)?.isOp("(") == true && prev?.isOp(".") != true) {
                val (args, close) = Ddl.splitElements(sig, i + 1)
                val nonEmpty = args.filter { it.isNotEmpty() }
                out += construct(t, type, nonEmpty.map { rewriteRange(it, types, cols, unnest) })
                i = close + 1
                continue
            }

            // TABLE(collection) in FROM
            if (isTableCall(sig, i)) {
                val (_, close) = Ddl.splitElements(sig, i + 1)
                val inner = rewriteRange(sig.subList(i + 2, close), types, cols, unnest)
                // TABLE(SELECT tels FROM …) is a scalar subquery: it needs its own brackets inside json_each
                val sub = inner.firstOrNull()?.isWord("SELECT") == true
                out += word(t, "json_each"); out += op(t, "(")
                if (sub) out += op(t, "(")
                out += inner
                if (sub) out += op(t, ")")
                out += op(t, ","); out += str(t, "$.v"); out += op(t, ")")
                i = close + 1
                continue
            }

            // a dotted chain: alias.col.attr…, or alias.attr / alias.COLUMN_VALUE of a TABLE(…)
            if (t.type == TokType.WORD && prev?.isOp(".") != true && sig.getOrNull(i + 1)?.isOp(".") == true) {
                val parts = ArrayList<Tok>()
                var k = i
                while (k < sig.size && sig[k].type == TokType.WORD) {
                    parts += sig[k]
                    if (sig.getOrNull(k + 1)?.isOp(".") == true && sig.getOrNull(k + 2)?.type == TokType.WORD) k += 2 else break
                }
                val end = k + 1
                val isItem = selectItemStart() && selectItemEndsAt(end)
                // a TABLE(…) alias: COLUMN_VALUE is the value, other names are the element's attributes
                if (parts.size >= 2 && parts[0].upper in unnest) {
                    val a = parts[0]
                    val label = parts.drop(1).joinToString(".") { it.upper }
                    if (parts[1].isWord("COLUMN_VALUE") && parts.size == 2) {
                        out += word(a, a.text); out += op(a, "."); out += word(a, "value")
                    } else {
                        out += word(a, "json_extract"); out += op(a, "("); out += word(a, a.text); out += op(a, "."); out += word(a, "value")
                        out += op(a, ","); out += str(a, "$." + label); out += op(a, ")")
                    }
                    if (isItem) { out += word(a, "AS"); out += tok(a, TokType.QIDENT, "\"$label\"") }
                    i = end; continue
                }
                val objAt = parts.indexOfFirst { it.upper in cols }
                if (objAt >= 0 && objAt < parts.size - 1) {
                    val column = parts.subList(0, objAt + 1)
                    val path = "$." + parts.subList(objAt + 1, parts.size).joinToString(".") { it.upper }
                    val first = parts[0]
                    if (inSet && depth == 0 && sig.getOrNull(end)?.isOp("=") == true) {
                        // SET c.adr.ville = x  →  adr = json_set(adr, '$.VILLE', x)
                        var e = end + 1
                        var d = 0
                        while (e < sig.size) {
                            val x = sig[e]
                            if (x.isOp("(")) d++
                            if (x.isOp(")")) d--
                            if (d == 0 && (x.isOp(",") || x.isWord("WHERE", "RETURNING"))) break
                            e++
                        }
                        val value = rewriteRange(sig.subList(end + 1, e), types, cols, unnest)
                        val col = word(first, parts[objAt].text)
                        out += col; out += op(first, "="); out += word(first, "json_set"); out += op(first, "("); out += col
                        out += op(first, ","); out += str(first, path); out += op(first, ","); out += value; out += op(first, ")")
                        i = e; continue
                    }
                    out += word(first, "json_extract"); out += op(first, "(")
                    column.forEachIndexed { n, p -> if (n > 0) out += op(p, "."); out += p }
                    out += op(first, ","); out += str(first, path); out += op(first, ")")
                    if (isItem) { out += word(first, "AS"); out += tok(first, TokType.QIDENT, "\"" + parts.joinToString(".") { it.upper } + "\"") }
                    i = end; continue
                }
            }
            if (t.isWord("COLUMN_VALUE") && prev?.isOp(".") != true && unnest.isNotEmpty()) {
                val alias = unnest.keys.first()
                out += word(t, alias); out += op(t, "."); out += word(t, "value")
                if (selectItemStart() && selectItemEndsAt(i + 1)) { out += word(t, "AS"); out += tok(t, TokType.QIDENT, "\"COLUMN_VALUE\"") }
                i++; continue
            }
            out += t
            i++
        }
        return out
    }

    /** The select list for SELECT * when FROM has TABLE(…) items: tables keep their columns, collections their values. */
    private fun starItems(sig: List<Tok>, star: Int, unnest: Map<String, UserType?>, like: Tok): List<Tok>? {
        // the FROM items at this level
        var k = star + 1
        if (sig.getOrNull(k)?.isWord("FROM") != true) return null
        k++
        val out = ArrayList<Tok>()
        var d = 0
        var itemStart = k
        fun item(from: Int, to: Int) {
            if (to <= from) return
            val toks = sig.subList(from, to)
            val alias = toks.lastOrNull()?.takeIf { it.type == TokType.WORD }?.upper
            if (toks.first().isWord("TABLE") && alias != null && alias in unnest) {
                if (out.isNotEmpty()) out += op(like, ",")
                out += unnestItems(like, alias, unnest[alias])
            } else {
                if (out.isNotEmpty()) out += op(like, ",")
                val name = alias ?: toks.first().text
                out += word(like, name); out += op(like, "."); out += op(like, "*")
            }
        }
        while (k < sig.size) {
            val x = sig[k]
            if (x.isOp("(")) d++
            if (x.isOp(")")) { if (d == 0) break; d-- }
            if (d == 0 && x.isWord("WHERE", "GROUP", "ORDER", "UNION", "MINUS", "INTERSECT", "CONNECT", "HAVING")) break
            if (d == 0 && x.isOp(",")) { item(itemStart, k); itemStart = k + 1 }
            k++
        }
        item(itemStart, k)
        return out.takeIf { it.isNotEmpty() }
    }

    private fun unnestItems(like: Tok, alias: String, elem: UserType?): List<Tok> {
        val out = ArrayList<Tok>()
        if (elem == null || elem.isCollection) {
            out += word(like, alias); out += op(like, "."); out += word(like, "value"); out += word(like, "AS"); out += tok(like, TokType.QIDENT, "\"COLUMN_VALUE\"")
        } else elem.attributes.forEachIndexed { n, (attr, _) ->
            if (n > 0) out += op(like, ",")
            out += word(like, "json_extract"); out += op(like, "("); out += word(like, alias); out += op(like, "."); out += word(like, "value")
            out += op(like, ","); out += str(like, "$.$attr"); out += op(like, ")"); out += word(like, "AS"); out += tok(like, TokType.QIDENT, "\"$attr\"")
        }
        return out
    }

    /** json_object('_t', 'ADRESSE_T', 'RUE', …) for an object, json_object('_t', 'TELS_T', 'v', json_array(…)) for a collection. */
    private fun construct(at: Tok, type: UserType, args: List<List<Tok>>): List<Tok> {
        val out = ArrayList<Tok>()
        out += word(at, "json_object"); out += op(at, "("); out += str(at, "_t"); out += op(at, ","); out += str(at, type.name)
        // an argument that is itself an object stays JSON, not text
        fun arg(a: List<Tok>, attrType: String?) {
            val nested = attrType?.let { get(it.substringBefore('(')) } != null
            val isLiteralNull = a.size == 1 && a[0].isWord("NULL")
            if (nested && !isLiteralNull && a.firstOrNull()?.isWord("json_object") != true) { out += word(at, "json"); out += op(at, "("); out += a; out += op(at, ")") }
            else out += a
        }
        if (type.isCollection) {
            if (type.limit != null && args.size > type.limit)
                throw OraException(22909, "exceeded maximum VARRAY limit",
                    "${type.name} holds at most ${type.limit} value${if (type.limit == 1) "" else "s"}, and ${args.size} were given.").also { it.line = at.line }
            out += op(at, ","); out += str(at, "v"); out += op(at, ","); out += word(at, "json_array"); out += op(at, "(")
            args.forEachIndexed { n, a -> if (n > 0) out += op(at, ","); arg(a, type.element) }
            out += op(at, ")")
        } else {
            if (args.size != type.attributes.size)
                throw OraException(2315, "incorrect number of arguments for default constructor",
                    "${type.name} has ${type.attributes.size} attributes (${type.attributes.joinToString { it.first.lowercase() }}), and ${args.size} values were given.").also { it.line = at.line }
            type.attributes.forEachIndexed { n, (attr, attrType) ->
                out += op(at, ","); out += str(at, attr); out += op(at, ","); arg(args[n], attrType)
            }
        }
        out += op(at, ")")
        return out
    }

    // ------------------------------------------------------------------ results

    /** A stored value as SQL*Plus prints it: ADRESSE_T('1 rue A', 'Alger'), TELS_T('0550', '0660'). */
    fun display(v: Any?): Any? {
        if (v !is String || !v.startsWith("{\"_t\":")) return v
        return try { Json(v).value().let { format(it) } } catch (_: Exception) { v }
    }

    private fun format(x: Any?): String = when (x) {
        null -> "NULL"
        is String -> "'" + x.replace("'", "''") + "'"
        is Double -> OraValues.formatNumber(x, false)
        is Boolean -> if (x) "1" else "0"
        is List<*> -> x.joinToString(", ") { format(it) }
        is Map<*, *> -> {
            val t = x["_t"]?.toString() ?: ""
            val body = if ("v" in x && x.size == 2) format(x["v"]) else x.entries.filter { it.key != "_t" }.joinToString(", ") { format(it.value) }
            "$t($body)"
        }
        else -> x.toString()
    }

    /** A tiny JSON reader (the engine runs on JS and native too, without a JSON library). */
    private class Json(val t: String) {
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

    // ------------------------------------------------------------------ DESC

    /** DESC of a type: its attributes, or what the collection holds. */
    fun describe(name: String): Grid? {
        val t = get(name) ?: return null
        return if (t.isCollection) {
            val what = if (t.kind == "VARRAY") "VARRAY(${t.limit}) OF ${t.element}" else "TABLE OF ${t.element}"
            Grid("DESC ${t.name}", 0, listOf("Name", "Type"), listOf(listOf(t.name, what)), 1, 0)
        } else Grid("DESC ${t.name}", 0, listOf("Name", "Null?", "Type"), t.attributes.map { listOf(it.first, "", it.second) }, t.attributes.size, 0)
    }
}
