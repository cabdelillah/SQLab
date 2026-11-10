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
        /** The type this one extends (CREATE TYPE … UNDER supertype). [attributes] already holds the inherited ones, first. */
        val supertype: String? = null,
        /** NOT FINAL: other types may be created UNDER this one. */
        val notFinal: Boolean = false,
        /** NOT INSTANTIABLE: no object of exactly this type can be built. */
        val notInstantiable: Boolean = false,
        val methods: List<Method> = emptyList(),
        /** CREATE TYPE BODY …, the code of the methods. */
        val body: String? = null,
    ) {
        val isCollection get() = kind == "VARRAY" || kind == "TABLE"
        /** Declared with CREATE TYPE name; only: a REF may point to it before it is completed. */
        val isIncomplete get() = kind == "INCOMPLETE"
    }

    /** MATIERE_TY for a type written REF matiere_ty [SCOPE IS t]; null for any other type. */
    fun refTarget(declared: String?): String? {
        val d = declared?.trim()?.uppercase() ?: return null
        return if (d.startsWith("REF ")) d.substring(4).trim().substringBefore(' ').substringBefore('(') else null
    }

    /** The user type a declared type names, through a REF too: REF matiere_ty and matiere_ty both give MATIERE_TY. */
    private fun baseTypeName(declared: String) = refTarget(declared) ?: declared.substringBefore('(').trim().uppercase()

    /** Object tables (CREATE TABLE t OF type): upper-case table name → type name. */
    fun objectTables(): Map<String, String> = try {
        s.conn.query("SELECT upper(name), upper(type) FROM sqlab_object_tables").rows.associate { it[0].toString() to it[1].toString() }
    } catch (_: Exception) { emptyMap() }

    /** A method announced in a type: MEMBER FUNCTION salaire RETURN NUMBER, STATIC PROCEDURE … */
    data class Method(val name: String, val isFunction: Boolean, val static: Boolean, val isConstructor: Boolean)

    private var cache: Map<String, UserType>? = null

    /** The user's types by upper-case name. */
    fun all(): Map<String, UserType> = cache ?: s.conn.query("SELECT name, kind, attrs, elem, lim, source, super, opts, body FROM sqlab_types ORDER BY name").rows.associate { r ->
        val attrs = r[2]?.toString().orEmpty().lines().filter { it.isNotBlank() }.map { it.substringBefore(' ') to it.substringAfter(' ') }
        val source = r[5]?.toString().orEmpty()
        val opts = r[7]?.toString().orEmpty()
        r[0].toString().uppercase() to UserType(r[0].toString().uppercase(), r[1].toString(), attrs, r[3]?.toString(), r[4]?.toString()?.toDoubleOrNull()?.toInt(), source,
            r[6]?.toString()?.takeIf { it.isNotBlank() }, "NOT FINAL" in opts, "NOT INSTANTIABLE" in opts,
            if (r[1] == "OBJECT") methodsOf(Lexer.significant(source)) else emptyList(), r[8]?.toString()?.takeIf { it.isNotBlank() })
    }.also { cache = it }

    private val methodWords = arrayOf("MEMBER", "STATIC", "MAP", "ORDER", "CONSTRUCTOR", "FINAL", "NOT", "OVERRIDING", "INSTANTIABLE")

    /** The methods a type's specification announces. */
    private fun methodsOf(sig: List<Tok>): List<Method> {
        val open = sig.indexOfFirst { it.isOp("(") }
        if (open < 0) return emptyList()
        return Ddl.splitElements(sig, open).first.mapNotNull { el ->
            if (el.firstOrNull()?.isWord(*methodWords) != true) return@mapNotNull null
            val k = el.indexOfFirst { it.isWord("FUNCTION", "PROCEDURE") }
            val name = el.getOrNull(k + 1)?.takeIf { k >= 0 }?.text?.trim('"')?.uppercase() ?: return@mapNotNull null
            Method(name, el[k].isWord("FUNCTION"), el.subList(0, k).any { it.isWord("STATIC") }, el.subList(0, k).any { it.isWord("CONSTRUCTOR") })
        }
    }

    /** [name] and the types created UNDER it, at any depth. */
    fun subtypesOf(name: String): List<String> {
        val n = name.uppercase()
        val out = arrayListOf(n)
        var k = 0
        while (k < out.size) { val cur = out[k++]; all().values.filter { it.supertype == cur && it.name !in out }.forEach { out += it.name } }
        return out
    }

    /** [name] and its supertypes, from the type itself up to the root. */
    fun lineage(name: String): List<UserType> {
        val out = ArrayList<UserType>()
        var t = get(name)
        while (t != null && t !in out) { out += t; t = t.supertype?.let { get(it) } }
        return out
    }

    /** The method [method] as [type] sees it: its own, or the nearest inherited one. */
    fun findMethod(type: String, method: String): Method? = lineage(type).firstNotNullOfOrNull { t -> t.methods.firstOrNull { it.name == method.uppercase() } }

    /** True when [type], one of its supertypes or one of its subtypes has a method called [method]. */
    private fun hasMethodAnywhere(type: String, method: String) =
        findMethod(type, method) != null || subtypesOf(type).any { st -> get(st)?.methods?.any { it.name == method.uppercase() } == true }

    fun setBody(type: String, body: String?) {
        s.conn.execute("UPDATE sqlab_types SET body = ? WHERE name = ?", listOf(body, type.uppercase()))
        cache = null
        s.plsql.invalidate()
    }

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
        val under = sig.getOrNull(i)?.isWord("UNDER") == true
        val upper = name.uppercase()
        val existing = get(upper)
        val clash = s.conn.query("SELECT 1 FROM main.sqlite_master WHERE name = ? COLLATE NOCASE UNION ALL SELECT 1 FROM sqlab_objects WHERE name = ? UNION ALL SELECT 1 FROM sqlab_sequences WHERE name = ?",
            listOf(name, name, name)).rows.isNotEmpty()
        // CREATE TYPE name; announces a type so that others can hold a REF to it before it is defined
        if (sig.getOrNull(i) == null) {
            if (clash || (existing != null && !existing.isIncomplete && !orReplace))
                throw OraException(955, "name is already used by an existing object", "Choose another name, or DROP TYPE ${name.lowercase()} first.")
            if (existing == null || existing.isIncomplete) {
                s.conn.execute("INSERT OR REPLACE INTO sqlab_types (name, kind, attrs, elem, lim, source) VALUES (?, 'INCOMPLETE', '', NULL, NULL, ?)", listOf(upper, Ddl.join(sig) + ";"))
                cache = null
            }
            return SqlOutcome(message = "Type ${upper} created.")
        }
        if (!under && sig.getOrNull(i)?.isWord("AS", "IS") != true)
            throw OraException(103, "Encountered the symbol \"${sig.getOrNull(i)?.text ?: "end of file"}\" when expecting one of the following: AS IS UNDER",
                "Write CREATE TYPE ${name.lowercase()} AS OBJECT (…), AS VARRAY(n) OF type, AS TABLE OF type, or UNDER a_supertype (…).", prefix = "PLS")
        if (!under) i++
        if (clash || (existing != null && !orReplace && !existing.isIncomplete))
            throw OraException(955, "name is already used by an existing object",
                if (existing != null) "Use CREATE OR REPLACE TYPE to change it (or DROP TYPE ${name.lowercase()} first)." else "Choose another name: types usually end in _T.")
        if (existing != null && !existing.isIncomplete && dependents(upper).isNotEmpty())
            throw OraException(2303, "cannot drop or replace a type with type or table dependents",
                "${dependents(upper).joinToString()} use${if (dependents(upper).size == 1) "s" else ""} ${upper}. Drop them first, or create a new type.")

        val w = sig.getOrNull(i)
        val type: UserType = when {
            w?.isWord("OBJECT") == true || under -> {
                // CREATE TYPE sub UNDER super (…): the supertype's attributes come first
                val parent = if (!under) null else {
                    val pn = sig.getOrNull(i + 1)?.text?.trim('"')?.uppercase()
                    val p = pn?.let { get(it) }?.takeIf { !it.isIncomplete }
                        ?: throw OraException(201, "identifier '${pn ?: ""}' must be declared",
                            Lang.m("UNDER names the supertype, which must be created first.", "UNDER nomme le super-type, qui doit être créé avant."), prefix = "PLS")
                    if (p.kind != "OBJECT") throw OraException(589, "no attribute found in object type \"$pn\"",
                        Lang.m("Only an object type can have subtypes.", "Seul un type objet peut avoir des sous-types."), prefix = "PLS")
                    if (!p.notFinal) throw OraException(590, "attempting to create a subtype UNDER a FINAL type",
                        Lang.m("$pn is FINAL, as every type is unless told otherwise. Create it with NOT FINAL at the end: CREATE TYPE ${pn.lowercase()} AS OBJECT (…) NOT FINAL;",
                            "$pn est FINAL, comme tout type par défaut. Créez-le avec NOT FINAL à la fin : CREATE TYPE ${pn.lowercase()} AS OBJECT (…) NOT FINAL;"), prefix = "PLS")
                    i++
                    p
                }
                val hasList = sig.getOrNull(i + 1)?.isOp("(") == true
                if (!hasList && parent == null) throw OraException(906, "missing left parenthesis", "List the attributes: AS OBJECT (rue VARCHAR2(40), ville VARCHAR2(30)).")
                val (elements, close) = if (hasList) Ddl.splitElements(sig, i + 1) else emptyList<List<Tok>>() to i
                // a comma with no attribute after it: AS OBJECT (a NUMBER, )
                if (hasList && (elements.any { it.isEmpty() } || sig.getOrNull(close - 1)?.isOp(",") == true))
                    throw OraException(103, "Encountered the symbol \"${if (elements.any { it.isEmpty() }) "," else ")"}\" when expecting one of the following: <an identifier>",
                        Lang.m("There's a comma with no attribute after it. Remove the extra comma.", "Il y a une virgule sans attribut après elle. Supprimez la virgule en trop."), prefix = "PLS")
                        .also { it.line = (sig.getOrNull(close - 1) ?: sig[i]).line }
                val attrs = ArrayList<Pair<String, String>>(parent?.attributes ?: emptyList())
                for (el in elements) {
                    // methods are announced here; their code comes with CREATE TYPE BODY
                    if (el.first().isWord(*methodWords)) {
                        if (el.none { it.isWord("FUNCTION", "PROCEDURE") })
                            throw OraException(103, "Encountered the symbol \"${el.last().text}\" when expecting one of the following: function procedure",
                                Lang.m("A method is announced as MEMBER FUNCTION name RETURN type, or MEMBER PROCEDURE name.", "Une méthode s'annonce par MEMBER FUNCTION nom RETURN type, ou MEMBER PROCEDURE nom."), prefix = "PLS").also { it.line = el.first().line }
                        continue
                    }
                    val col = Ddl.columnOf(el) ?: continue
                    checkAttributeType(col.typeTokens, name)
                    if (attrs.any { it.first == col.name.uppercase() }) throw OraException(410, "duplicate fields in RECORD,TABLE or argument list are not permitted",
                        Lang.m("${col.name.uppercase()} is listed twice" + (if (parent?.attributes?.any { it.first == col.name.uppercase() } == true) ": ${parent.name} already has it, and a subtype inherits it." else "."),
                            "${col.name.uppercase()} figure deux fois" + (if (parent?.attributes?.any { it.first == col.name.uppercase() } == true) " : ${parent.name} l'a déjà, et un sous-type en hérite." else ".")), prefix = "PLS")
                    attrs += col.name.uppercase() to col.fullType.uppercase()
                }
                if (attrs.isEmpty()) throw OraException(589, "no attribute found in object type \"$upper\"", "AS OBJECT (rue VARCHAR2(40), ville VARCHAR2(30))", prefix = "PLS")
                val tail = sig.subList(minOf(close + 1, sig.size), sig.size)
                fun negated(word: String) = tail.withIndex().any { (k, t) -> t.isWord(word) && tail.getOrNull(k - 1)?.isWord("NOT") == true }
                UserType(upper, "OBJECT", attrs, null, null, Ddl.join(sig) + ";", parent?.name, negated("FINAL"), negated("INSTANTIABLE"))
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
        s.conn.execute("INSERT OR REPLACE INTO sqlab_types (name, kind, attrs, elem, lim, source, super, opts, body) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NULL)",
            listOf(upper, type.kind, type.attributes.joinToString("\n") { "${it.first} ${it.second}" }, type.element, type.limit, type.source, type.supertype,
                listOfNotNull("NOT FINAL".takeIf { type.notFinal }, "NOT INSTANTIABLE".takeIf { type.notInstantiable }).joinToString(",")))
        cache = null
        s.plsql.invalidate()
        return SqlOutcome(message = "Type ${upper} created.")
    }

    private fun checkAttributeType(typeTokens: List<Tok>, owner: String) {
        val tn = typeTokens.firstOrNull()?.upper ?: throw OraException(902, "invalid datatype", "Each attribute needs a type.")
        if (tn == "REF") {
            // a REF points to an object of a type; that type may be this one, or still incomplete
            val target = typeTokens.getOrNull(1)?.upper
            val t = target?.let { get(it) }
            if (target == null || (t == null && target != owner.uppercase()))
                throw OraException(201, "identifier '${target ?: ""}' must be declared",
                    Lang.m("REF must name an object type: REF matiere_ty. If that type comes later, announce it first with CREATE TYPE ${target?.lowercase() ?: "name"};",
                        "REF doit nommer un type objet : REF matiere_ty. Si ce type vient plus tard, annoncez-le d'abord avec CREATE TYPE ${target?.lowercase() ?: "nom"};"), prefix = "PLS")
            if (t != null && t.isCollection) throw OraException(532, "REF modifier is not allowed for a collection type",
                Lang.m("A REF points to an object, so its type must be an object type.", "Un REF pointe vers un objet : son type doit être un type objet."), prefix = "PLS")
            return
        }
        if (get(tn)?.isIncomplete == true) throw OraException(311, "the declaration of the type of '$tn' is incomplete or malformed",
            Lang.m("$tn was only announced (CREATE TYPE ${tn.lowercase()};). Until it is defined it can only be used as REF ${tn.lowercase()}.",
                "$tn est seulement annoncé (CREATE TYPE ${tn.lowercase()};). Avant sa définition, il ne s'utilise que sous la forme REF ${tn.lowercase()}."), prefix = "PLS")
        if (tn == owner.uppercase()) throw OraException(0, "a type can't contain itself", "Use a collection (TABLE OF) of another type, or a REF.")
        if (tn in Ddl.oracleTypes || get(tn) != null) {
            if ((tn == "VARCHAR2" || tn == "NVARCHAR2") && typeTokens.getOrNull(1)?.isOp("(") != true)
                throw OraException(906, "missing left parenthesis", "VARCHAR2 needs a size, like VARCHAR2(50).").also { it.line = typeTokens[0].line }
            Ddl.checkTypeShape(typeTokens, allowTail = false)?.let { throw it }
            return
        }
        throw OraException(201, "identifier '$tn' must be declared",
            "Create the type $tn before the type that uses it (types are created in order, like tables).", prefix = "PLS")
    }

    /** Types and tables that use [name]. */
    fun dependents(name: String): List<String> {
        val n = name.uppercase()
        val types = all().values.filter { t -> t.name != n && (t.supertype == n || t.element?.let { baseTypeName(it) } == n ||
            (t.supertype == null && t.attributes.any { baseTypeName(it.second) == n }) ||
            (t.supertype != null && t.attributes.drop(get(t.supertype)?.attributes?.size ?: 0).any { baseTypeName(it.second) == n })) }.map { it.name }
        val objTables = objectTables()
        val tables = s.userTables().filter { t ->
            objTables[t.uppercase()] == n ||
                s.conn.query("SELECT type FROM pragma_table_info(?)", listOf(t)).rows.any { baseTypeName(it[0]?.toString().orEmpty()) == n }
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
        s.plsql.invalidate()
        return SqlOutcome(message = "Type ${t.name} dropped.")
    }

    fun dropBody(name: String, ifExists: Boolean): SqlOutcome {
        val t = get(name)
        if (t?.body == null) {
            if (ifExists) return SqlOutcome(message = "Type body ${name.uppercase()} dropped.")
            throw OraException(4043, "object ${name.uppercase()} does not exist", Lang.m("There's no type body with that name.", "Il n'y a pas de corps de type de ce nom."))
        }
        setBody(t.name, null)
        return SqlOutcome(message = "Type body ${t.name} dropped.")
    }

    // ------------------------------------------------------------------ CREATE TABLE … OF type

    /** The column list of CREATE TABLE t OF type [(constraints)], as CREATE TABLE elements. */
    fun objectTableElements(sig: List<Tok>): Pair<String, List<List<Tok>>>? {
        if (!Ddl.isCreateTable(sig)) return null
        val ti = sig.indexOfFirst { it.isWord("TABLE") }
        val ofIdx = ti + 2
        if (sig.getOrNull(ofIdx)?.isWord("OF") != true) return null
        val tableName = sig[ti + 1].text.trim('"')
        val type = get(sig.getOrNull(ofIdx + 1)?.text ?: "")?.takeIf { !it.isIncomplete }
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

    /**
     * CREATE TABLE with nested-table columns: Oracle keeps their rows in a storage table that the statement
     * must name with NESTED TABLE col STORE AS name (ORA-22913 without it). VARRAYs need nothing.
     */
    fun checkNestedStorage(sig: List<Tok>, elements: List<List<Tok>>) {
        val columns = elements.mapNotNull { Ddl.columnOf(it) }.associate { it.name.uppercase() to it.typeName }
        val stored = LinkedHashMap<String, Tok>()
        var depth = 0
        var k = 0
        while (k < sig.size) {
            val t = sig[k]
            if (t.isOp("(")) depth++
            if (t.isOp(")")) depth--
            if (depth == 0 && t.isWord("NESTED") && sig.getOrNull(k + 1)?.isWord("TABLE") == true) {
                var e = k + 2
                while (e < sig.size && !sig[e].isWord("STORE") && !sig[e].isWord("NESTED") && !sig[e].isOp(",")) e++
                val nameOk = e > k + 2 && sig.getOrNull(e)?.isWord("STORE") == true && sig.getOrNull(e + 1)?.isWord("AS") == true &&
                    sig.getOrNull(e + 2)?.let { it.type == TokType.WORD || it.type == TokType.QIDENT } == true
                if (!nameOk) throw OraException(905, "missing keyword",
                    Lang.m("Write NESTED TABLE column STORE AS a_name, for example NESTED TABLE enfants STORE AS enfants_nt.",
                        "Écrivez NESTED TABLE colonne STORE AS un_nom, par exemple NESTED TABLE enfants STORE AS enfants_nt.")).also { it.line = t.line }
                // col.attr names a nested table inside an object column: accepted as is
                if (e == k + 3) stored[sig[k + 2].text.trim('"').uppercase()] = sig[k + 2]
                k = e + 3
                continue
            }
            k++
        }
        for ((name, at) in stored) {
            val type = columns[name] ?: throw OraException(904, "\"$name\": invalid identifier",
                Lang.m("NESTED TABLE names a column of this table, and there's no column $name.", "NESTED TABLE nomme une colonne de cette table, et il n'y a pas de colonne $name.")).also { it.line = at.line }
            if (get(type)?.kind != "TABLE") throw OraException(22912, "specified column or attribute is not a nested table type",
                Lang.m("$name is not a nested table (its type isn't a TABLE OF …), so it needs no STORE AS. A VARRAY is stored in the row itself.",
                    "$name n'est pas une table imbriquée (son type n'est pas un TABLE OF …) : pas de STORE AS. Un VARRAY est rangé dans la ligne.")).also { it.line = at.line }
        }
        val missing = columns.entries.firstOrNull { (name, type) -> get(type)?.kind == "TABLE" && name !in stored } ?: return
        val n = missing.key.lowercase()
        throw OraException(22913, "must specify table name for nested table column or attribute",
            Lang.m("${missing.key} is a nested table (${missing.value} is a TABLE OF …): Oracle stores its rows in a separate table that you must name. Add after the closing parenthesis: NESTED TABLE $n STORE AS ${n}_nt",
                "${missing.key} est une table imbriquée (${missing.value} est un TABLE OF …) : Oracle range ses lignes dans une table à part qu'il faut nommer. Ajoutez après la parenthèse fermante : NESTED TABLE $n STORE AS ${n}_nt"))
    }

    /** The type of CREATE TABLE t OF type, to remember that t is an object table (its rows can be REFerenced). */
    fun objectTableType(sig: List<Tok>): String? {
        val ti = sig.indexOfFirst { it.isWord("TABLE") }
        return sig.getOrNull(ti + 3)?.takeIf { sig.getOrNull(ti + 2)?.isWord("OF") == true }?.text?.trim('"')?.uppercase()
    }

    /**
     * INSERT INTO TABLE (SELECT col FROM t WHERE …) VALUES (x) | SELECT …: the subquery names one row's nested
     * table, and the new elements are added at its end.
     */
    fun insertIntoCollection(sig: List<Tok>, binds: List<Any?>): SqlOutcome {
        val (inner, close) = Ddl.splitElements(sig, 3).let { (els, c) -> sig.subList(4, c) to c }
        fun bad(hint: String) = OraException(22905, "cannot access rows from a non-nested table item", hint).also { it.line = sig[2].line }
        if (inner.firstOrNull()?.isWord("SELECT") != true) throw bad(Lang.m("Write INSERT INTO TABLE (SELECT s.col FROM t s WHERE …) VALUES (…).", "Écrivez INSERT INTO TABLE (SELECT s.col FROM t s WHERE …) VALUES (…)."))
        val from = inner.indexOfFirst { it.isWord("FROM") }
        if (from < 2) throw bad(Lang.m("The subquery selects the nested table column: SELECT s.personnes FROM service s WHERE …", "La sous-requête sélectionne la colonne table imbriquée : SELECT s.personnes FROM service s WHERE …"))
        val colTok = inner[from - 1]
        val table = inner.getOrNull(from + 1)?.text ?: throw bad("")
        val typeName = objectColumns()[colTok.upper] ?: throw bad(Lang.m("${colTok.upper} isn't a column of a collection type.", "${colTok.upper} n'est pas une colonne de type collection."))
        val type = get(typeName)?.takeIf { it.isCollection } ?: throw bad(Lang.m("${colTok.upper} isn't a collection.", "${colTok.upper} n'est pas une collection."))
        if (type.kind == "VARRAY") throw OraException(22906, "cannot perform DML on expression or on nested table view column",
            Lang.m("Elements can't be inserted into a VARRAY one by one: give the column a whole new value with UPDATE … SET col = type(…).",
                "On n'insère pas les éléments d'un VARRAY un par un : donnez à la colonne une nouvelle valeur entière avec UPDATE … SET col = type(…)."))
        // the one row whose collection receives the elements
        val target = Lexer.significant("SELECT ROWID") + inner.subList(from, inner.size)
        val rows = s.executeStatement(target, binds).rows?.rows ?: emptyList()
        if (rows.isEmpty()) throw OraException(22908, "reference to NULL table value", Lang.m("The subquery finds no row: check its WHERE.", "La sous-requête ne trouve aucune ligne : vérifiez son WHERE."))
        if (rows.size > 1) throw OraException(1427, "single-row subquery returns more than one row", Lang.m("The subquery must name a single row.", "La sous-requête doit désigner une seule ligne."))
        val rowid = rows[0][0]
        val q = s.quoteIdent(table)
        val col = s.quoteIdent(colTok.text)
        if (s.conn.query("SELECT $col FROM $q WHERE rowid = ?", listOf(rowid)).single() == null)
            throw OraException(22908, "reference to NULL table value", Lang.m("This row's collection is NULL. Give it an empty one first: UPDATE … SET ${colTok.text.lowercase()} = ${type.name.lowercase()}();",
                "La collection de cette ligne est NULL. Donnez-lui d'abord une collection vide : UPDATE … SET ${colTok.text.lowercase()} = ${type.name.lowercase()}();"))
        // the new elements: VALUES (x) or the rows of a query
        val rest = sig.subList(close + 1, sig.size)
        val source = when {
            rest.firstOrNull()?.isWord("VALUES") == true -> {
                val (vals, _) = Ddl.splitElements(rest, 1)
                if (vals.size != 1) throw OraException(913, "too many values", Lang.m("A nested table element is one value.", "Un élément de table imbriquée est une seule valeur."))
                Lexer.significant("SELECT") + vals[0] + Lexer.significant("FROM dual")
            }
            rest.firstOrNull()?.isWord("SELECT", "WITH") == true -> rest
            else -> throw OraException(926, "missing VALUES keyword")
        }
        val added = s.executeStatement(source, binds).rows ?: RowSet.EMPTY
        if (added.columns.size != 1 && get(type.element?.substringBefore('(') ?: "")?.kind != "OBJECT") throw OraException(913, "too many values")
        var n = 0
        for (r in added.rows) {
            val v = r[0]
            val json = v is String && (v.startsWith("{\"_t\":") || v.startsWith("{\"_ref\":"))
            s.conn.execute("UPDATE $q SET $col = json_insert($col, '$.v[#]', ${if (json) "json(?1)" else "?1"}) WHERE rowid = ?2", listOf(v, rowid))
            n++
        }
        return SqlOutcome(changed = n, message = if (n == 1) "1 row inserted." else "$n rows inserted.")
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
                    .rows.filter { baseTypeName(it[1].toString()) in types }.associate { it[0].toString() to it[1].toString() }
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
    fun rewrite(sig0: List<Tok>): List<Tok> {
        val types = all()
        if (types.isEmpty()) return sig0
        val cols = objectColumns()
        objTables = objectTables()
        val sig = unwrapRowConstructor(sig0)
        aliases = tableAliases(sig)
        derefCount = 0
        unnestDeclared.clear()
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
                    val declared = collectionOf(inner, cols)?.element
                    val elem = declared?.let { get(it.substringBefore('(')) }
                    var a = close + 1
                    if (named.getOrNull(a)?.isWord("AS") == true) a++
                    val aliasTok = named.getOrNull(a)
                    if (aliasTok != null && aliasTok.type == TokType.WORD && !aliasTok.isWord("WHERE", "JOIN", "ON", "GROUP", "ORDER", "UNION", "MINUS", "INTERSECT", "CROSS", "LEFT", "INNER", "HAVING") ) {
                        unnest[aliasTok.upper] = elem
                        declared?.let { unnestDeclared[aliasTok.upper] = it }
                    } else {
                        val alias = "SQLAB_T${++auto}"
                        named.add(close + 1, word(named[close], alias))
                        unnest[alias] = elem
                        declared?.let { unnestDeclared[alias] = it }
                    }
                    i = close + 1
                } else i++
            }
        }
        return rewriteRange(named, types, cols, unnest)
    }

    // state of the statement being rewritten (the engine runs on one thread)
    private var objTables: Map<String, String> = emptyMap()
    /** Alias (or table name) → object table, for REF(alias) and VALUE(alias). */
    private var aliases: Map<String, String> = emptyMap()
    private var derefCount = 0
    /** TABLE(…) alias → the declared type of the collection's elements (REF personne_t, NUMBER…). */
    private val unnestDeclared = HashMap<String, String>()

    private val notAnAlias = setOf("WHERE", "SET", "VALUES", "JOIN", "ON", "GROUP", "ORDER", "UNION", "MINUS", "INTERSECT", "CROSS", "LEFT", "RIGHT",
        "FULL", "INNER", "NATURAL", "HAVING", "USING", "CONNECT", "START", "SELECT", "FOR", "RETURNING")

    private fun tableAliases(sig: List<Tok>): Map<String, String> {
        if (objTables.isEmpty()) return emptyMap()
        val out = HashMap<String, String>()
        for ((k, t) in sig.withIndex()) {
            if (t.type != TokType.WORD || t.upper !in objTables) continue
            if (sig.getOrNull(k - 1)?.let { it.isWord("FROM", "JOIN", "INTO", "UPDATE") || it.isOp(",") } != true) continue
            out[t.upper] = t.upper
            var a = k + 1
            if (sig.getOrNull(a)?.isWord("AS") == true) a++
            val alias = sig.getOrNull(a)
            if (alias != null && alias.type == TokType.WORD && alias.upper !in notAnAlias) out[alias.upper] = t.upper
        }
        return out
    }

    /** A subtype's row inserted in an object table: what the table has no column for, kept beside the row. */
    private class SubRow(val table: String, val type: UserType, val attrs: List<String>, val values: List<List<Tok>>,
        /** When the row came as one object value (a PL/SQL variable): that value. */
        val whole: List<Tok>? = null)
    private var pendingSubRow: SubRow? = null

    /**
     * INSERT INTO matiere VALUES (matiere_ty('fer', 10, 7)): an object table also takes its row as one object.
     * The object may be of a subtype: the table's columns get the inherited attributes, the others are kept aside.
     */
    private fun unwrapRowConstructor(sig: List<Tok>): List<Tok> {
        pendingSubRow = null
        if (!(sig.size > 3 && sig[0].isWord("INSERT") && sig[1].isWord("INTO"))) return sig
        val table = sig[2].text.trim('"').uppercase()
        val type = objTables[table] ?: return sig
        val v = sig.indexOfFirst { it.isWord("VALUES") }
        if (v < 0 || sig.getOrNull(v + 1)?.isOp("(") != true) return sig
        val (args, close) = Ddl.splitElements(sig, v + 1)
        val a = args.singleOrNull() ?: return sig
        if (a.size < 3 || a[0].type != TokType.WORD || a[0].upper !in subtypesOf(type) || !a[1].isOp("(")) {
            // VALUES (v) with one value for several columns: v is a whole object, such as a PL/SQL variable
            val row = get(type) ?: return sig
            if (row.attributes.size < 2) return sig
            pendingSubRow = SubRow(table, row, row.attributes.map { it.first }, emptyList(), a)
            val select = "SELECT " + row.attributes.joinToString(", ") { "json_extract(sqlab_o.v, '$.${it.first}')" } + " FROM (SELECT"
            return sig.subList(0, v) + sql(a[0], select) + a + sql(a[0], "AS v) sqlab_o") + sig.subList(close + 1, sig.size)
        }
        val (inner, innerClose) = Ddl.splitElements(a, 1)
        if (innerClose != a.size - 1) return sig
        val actual = get(a[0].upper) ?: return sig
        if (actual.name == type) return sig.subList(0, v + 2) + a.subList(2, a.size - 1) + sig.subList(close, sig.size)
        checkInstantiable(actual, a[0])
        val own = get(type)?.attributes?.size ?: return sig
        if (inner.size != actual.attributes.size) throw wrongArgumentCount(actual, inner.size, a[0])
        pendingSubRow = SubRow(table, actual, actual.attributes.drop(own).map { it.first }, inner.drop(own))
        val kept = ArrayList<Tok>()
        inner.take(own).forEachIndexed { n, e -> if (n > 0) kept += op(a[0], ","); kept += e }
        return sig.subList(0, v + 2) + kept + sig.subList(close, sig.size)
    }

    /** After the INSERT of a subtype's row: remembers its type and its own attributes. [binds] are the statement's. */
    fun finishInsert(binds: List<Any?>) {
        val sub = pendingSubRow ?: return
        pendingSubRow = null
        val types = all()
        val cols = objectColumns()
        if (sub.whole != null) {
            // what the table has no column for stays beside the row, when the object is of a subtype
            val obj = s.translate(rewriteRange(sub.whole, types, cols, emptyMap()))
            val isSub = (s.conn.query("SELECT json_extract($obj, '$._t')", binds).single()?.toString() ?: sub.type.name) != sub.type.name
            if (isSub) {
                installRowCleanup(sub.table)
                s.conn.execute("INSERT OR REPLACE INTO sqlab_row_types (tbl, row_id, extra) SELECT '${sub.table}', last_insert_rowid(), " +
                    "json_remove($obj${sub.attrs.joinToString("") { ", '$.$it'" }})", binds)
            }
            return
        }
        val extra = "json_object('_t', '${sub.type.name}'" + sub.attrs.indices.joinToString("") { n ->
            val value = s.translate(rewriteRange(sub.values[n], types, cols, emptyMap()))
            val nested = get(baseTypeName(sub.type.attributes.first { it.first == sub.attrs[n] }.second)) != null
            ", '${sub.attrs[n]}', " + if (nested) "json($value)" else value
        } + ")"
        installRowCleanup(sub.table)
        s.conn.execute("INSERT OR REPLACE INTO sqlab_row_types (tbl, row_id, extra) SELECT '${sub.table}', last_insert_rowid(), $extra", binds)
    }

    /** A deleted row takes what was kept beside it. */
    private fun installRowCleanup(table: String) {
        val safe = table.replace(Regex("[^A-Za-z0-9_]"), "_")
        s.conn.execute("CREATE TRIGGER IF NOT EXISTS sqlab_objdel_$safe AFTER DELETE ON ${s.quoteIdent(table)} BEGIN " +
            "DELETE FROM sqlab_row_types WHERE tbl = '$table' AND row_id = OLD.rowid; END")
    }

    private fun checkInstantiable(type: UserType, at: Tok) {
        if (type.notInstantiable) throw OraException(22826, "cannot construct an instance of a non instantiable type",
            Lang.m("${type.name} is NOT INSTANTIABLE: it only serves as a model. Build an object of one of its subtypes.",
                "${type.name} est NOT INSTANTIABLE : il ne sert que de modèle. Construisez un objet de l'un de ses sous-types.")).also { it.line = at.line }
    }

    private fun wrongArgumentCount(type: UserType, given: Int, at: Tok) =
        OraException(2315, "incorrect number of arguments for default constructor",
            "${type.name} has ${type.attributes.size} attributes (${type.attributes.joinToString { it.first.lowercase() }}), and $given values were given.").also { it.line = at.line }

    private fun sql(like: Tok, text: String) = Lexer.significant(text).map { it.copy(start = like.start, end = like.end, line = like.line) }

    /**
     * A row of an object table as one object value: what VALUE(alias) and DEREF(ref) give.
     * A row of a subtype gets its real type and its own attributes back.
     */
    private fun rowObject(type: UserType, alias: String, table: String): String {
        val base = "json_object('_t', '${type.name}'" + type.attributes.joinToString("") { (a, at) ->
            ", '$a', " + if (get(baseTypeName(at)) != null) "json($alias.$a)" else "$alias.$a"
        } + ")"
        if (subtypesOf(type.name).size == 1) return base
        val x = "sqlab_x${++derefCount}"
        return "json_patch($base, COALESCE((SELECT $x.extra FROM sqlab_row_types $x WHERE $x.tbl = '$table' AND $x.row_id = $alias.rowid), '{}'))"
    }

    /** Reads [what] from the row a REF points to. A REF holds its object table and the row's id. */
    private fun derefSql(target: String, ref: String, what: (alias: String, table: String) -> String): String {
        val kinds = subtypesOf(target)
        val tables = objTables.filter { it.value in kinds }.keys.sorted()
        fun one(table: String): String {
            val a = "sqlab_d${++derefCount}"
            return "(SELECT ${what(a, table)} FROM ${s.quoteIdent(table)} $a WHERE $a.rowid = json_extract($ref, '$.oid'))"
        }
        return when (tables.size) {
            0 -> "NULL"
            1 -> one(tables[0])
            else -> "(CASE upper(json_extract($ref, '$.t')) " + tables.joinToString(" ") { "WHEN '$it' THEN ${one(it)}" } + " END)"
        }
    }

    /** The whole object a REF points to. */
    private fun derefObject(target: String, ref: String) =
        derefSql(target, ref) { alias, table -> rowObject(get(objTables[table] ?: target) ?: get(target)!!, alias, table) }

    /** The declared type reached from [type0] by reading the attributes of [path], through REFs. */
    private fun typeAfter(type0: String?, path: List<String>): String? {
        var type = type0
        for (attr in path) type = type?.let { get(baseTypeName(it)) }?.attributes?.firstOrNull { it.first == attr }?.second ?: return null
        return type
    }

    /** True when reading [path] from a value of [type0] follows a REF: c.matiere.nom. */
    private fun crossesRef(type0: String?, path: List<String>): Boolean {
        var type = type0
        for (attr in path) {
            if (refTarget(type) != null) return true
            type = type?.let { get(baseTypeName(it)) }?.attributes?.firstOrNull { it.first == attr }?.second ?: return false
        }
        return false
    }

    /** SQL that reads expr.path: json_extract inside an object, a lookup in the object table through a REF. */
    private fun walk(expr: String, type0: String?, path: List<String>, at: Tok): String {
        var e = expr
        var type = type0
        for (attr in path) {
            val target = refTarget(type)
            if (target != null) {
                val t = get(target)
                val a = t?.attributes?.firstOrNull { it.first == attr }
                    ?: throw OraException(904, "\"$attr\": invalid identifier",
                        Lang.m("$target has no attribute $attr.", "$target n'a pas d'attribut $attr.")).also { it.line = at.line }
                val ref = e
                e = derefSql(target, ref) { alias, _ -> "$alias.$attr" }
                type = a.second
            } else {
                e = "json_extract($e, '$.$attr')"
                type = type?.let { get(baseTypeName(it)) }?.attributes?.firstOrNull { it.first == attr }?.second
            }
        }
        return e
    }

    /** The object a dotted name stands for, as SQL, with its declared type: a row alias, a column, an attribute, or a type (static call). */
    private fun objectOf(recv: List<Tok>, cols: Map<String, String>, unnest: Map<String, UserType?>): Pair<String, String?>? {
        val first = recv[0].upper
        if (first in unnest) {
            val viaValue = recv.getOrNull(1)?.isWord("COLUMN_VALUE") == true
            val type = if (viaValue) unnestDeclared[first] else unnest[first]?.name ?: unnestDeclared[first]
            val path = recv.drop(if (viaValue) 2 else 1).map { it.upper }
            return walk(recv[0].text + ".value", type, path, recv[0]) to typeAfter(type, path)
        }
        val table = aliases[first]
        if (recv.size == 1 && table != null && first !in cols)
            return objTables[table]?.let { get(it) }?.let { rowObject(it, recv[0].text, table) to it.name }
        val objAt = recv.indexOfFirst { it.upper in cols }
        if (objAt >= 0) {
            val type = cols[recv[objAt].upper]
            val path = recv.drop(objAt + 1).map { it.upper }
            return walk(recv.subList(0, objAt + 1).joinToString(".") { it.text }, type, path, recv[0]) to typeAfter(type, path)
        }
        if (recv.size == 1 && get(first)?.kind == "OBJECT") return "json_object('_t', '$first')" to first
        return null
    }

    /** obj.method(args): SQLite can't run PL/SQL, so the call is left as SQLAB_METHOD(…) for FunctionMaterializer. */
    private fun methodCall(name: Tok, obj: String, declared: String?, args: List<String>): String {
        val base = declared?.let { baseTypeName(it) }?.takeIf { get(it) != null }
        if (base != null && !hasMethodAnywhere(base, name.upper)) throw OraException(904, "\"${name.upper}\": invalid identifier",
            Lang.m("The type $base has no method ${name.upper}. Its methods: ${lineage(base).flatMap { it.methods }.joinToString { it.name }.ifEmpty { "none" }}.",
                "Le type $base n'a pas de méthode ${name.upper}. Ses méthodes : ${lineage(base).flatMap { it.methods }.joinToString { it.name }.ifEmpty { "aucune" }}.")).also { it.line = name.line }
        val self = refTarget(declared)?.let { derefObject(it, obj) } ?: obj
        return "SQLAB_METHOD('${name.upper}', $self" + args.joinToString("") { ", $it" } + ")"
    }

    /** obj IS [NOT] OF ([ONLY] type, …) at [k]: the SQL and the index after it, or null when it isn't there. */
    private fun isOf(obj: String, sig: List<Tok>, k: Int): Pair<String, Int>? {
        if (sig.getOrNull(k)?.isWord("IS") != true) return null
        var j = k + 1
        val not = sig.getOrNull(j)?.isWord("NOT") == true
        if (not) j++
        if (sig.getOrNull(j)?.isWord("OF") != true) return null
        j++
        if (sig.getOrNull(j)?.isWord("TYPE") == true) j++
        if (sig.getOrNull(j)?.isOp("(") != true) return null
        val (elements, close) = Ddl.splitElements(sig, j)
        val kinds = elements.filter { it.isNotEmpty() }.flatMap { el ->
            val n = el.last().upper
            if (get(n)?.kind != "OBJECT") throw OraException(902, "invalid datatype",
                Lang.m("IS OF lists object types: IS OF (medecin_t).", "IS OF liste des types objet : IS OF (medecin_t).")).also { it.line = el.last().line }
            if (el.first().isWord("ONLY")) listOf(n) else subtypesOf(n)
        }
        return "(json_extract($obj, '$._t') ${if (not) "NOT " else ""}IN (${kinds.joinToString(", ") { "'$it'" }}))" to close + 1
    }

    /**
     * What may follow an object value: .attribute, .method(args), IS [NOT] OF (types).
     * Returns the SQL and the index of the token after what was read.
     */
    private fun postfix(expr0: String, type0: String?, sig: List<Tok>, k0: Int, types: Map<String, UserType>, cols: Map<String, String>, unnest: Map<String, UserType?>): Pair<String, Int> {
        var e = expr0
        var type = type0
        var k = k0
        while (sig.getOrNull(k)?.isOp(".") == true && sig.getOrNull(k + 1)?.type == TokType.WORD) {
            val name = sig[k + 1]
            if (sig.getOrNull(k + 2)?.isOp("(") == true) {
                val (args, close) = Ddl.splitElements(sig, k + 2)
                e = methodCall(name, e, type, args.filter { it.isNotEmpty() }.map { Ddl.join(rewriteRange(it, types, cols, unnest)) })
                type = null
                k = close + 1
            } else {
                e = walk(e, type, listOf(name.upper), name)
                type = typeAfter(type, listOf(name.upper))
                k += 2
            }
        }
        return isOf(e, sig, k) ?: (e to k)
    }

    /** n tokens of IS [NOT] DANGLING at [k] (0 when it isn't there), and whether NOT was written. */
    private fun danglingAt(sig: List<Tok>, k: Int): Pair<Int, Boolean> = when {
        sig.getOrNull(k)?.isWord("IS") != true -> 0 to false
        sig.getOrNull(k + 1)?.isWord("DANGLING") == true -> 2 to false
        sig.getOrNull(k + 1)?.isWord("NOT") == true && sig.getOrNull(k + 2)?.isWord("DANGLING") == true -> 3 to true
        else -> 0 to false
    }

    /** A REF is dangling when the row it points to was deleted. */
    private fun danglingSql(target: String, ref: String, not: Boolean) =
        if (not) "(${derefSql(target, ref) { _, _ -> "1" }} IS NOT NULL)" else "($ref IS NOT NULL AND ${derefSql(target, ref) { _, _ -> "1" }} IS NULL)"

    /** The declared type of a simple expression: a column, alias.col.attr, or REF(alias). */
    private fun typeOf(expr: List<Tok>, cols: Map<String, String>, unnest: Map<String, UserType?>): String? {
        if (expr.size == 4 && expr[0].isWord("REF") && expr[1].isOp("(")) return aliases[expr[2].upper]?.let { "REF " + objTables[it] }
        val chain = expr.size % 2 == 1 && expr.withIndex().all { (k, t) -> if (k % 2 == 0) t.type == TokType.WORD else t.isOp(".") }
        if (chain) {
            val parts = expr.filter { it.type == TokType.WORD }.map { it.upper }
            if (parts.size >= 2 && parts[0] in unnest)
                return if (parts[1] == "COLUMN_VALUE") typeAfter(unnestDeclared[parts[0]], parts.drop(2)) else typeAfter(unnest[parts[0]]?.name, parts.drop(1))
            val objAt = parts.indexOfFirst { it in cols }
            if (objAt >= 0) return typeAfter(cols[parts[objAt]], parts.drop(objAt + 1))
        }
        return expr.asReversed().firstNotNullOfOrNull { t -> cols[t.upper]?.takeIf { refTarget(it) != null } }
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
                val built = construct(t, type, nonEmpty.map { rewriteRange(it, types, cols, unnest) })
                // adresse_t('…', '…').format(): a method called on the new object
                if (sig.getOrNull(close + 1)?.isOp(".") == true && type.kind == "OBJECT") {
                    val (e, k) = postfix(Ddl.join(built), type.name, sig, close + 1, types, cols, unnest)
                    out += sql(t, e); i = k
                    continue
                }
                out += built
                i = close + 1
                continue
            }

            // REF(alias) and VALUE(alias) of an object table's row
            if (t.isWord("REF", "VALUE") && prev?.isOp(".") != true && sig.getOrNull(i + 1)?.isOp("(") == true &&
                sig.getOrNull(i + 2)?.type == TokType.WORD && sig.getOrNull(i + 3)?.isOp(")") == true) {
                val alias = sig[i + 2]
                val table = aliases[alias.upper]
                val rowType = table?.let { objTables[it] }?.let { get(it) }
                if (table != null && rowType != null) {
                    val start = selectItemStart()
                    val (e, k) = if (t.isWord("REF")) "json_object('_ref', '${rowType.name}', 't', '$table', 'oid', ${alias.text}.rowid)" to i + 4
                        else postfix(rowObject(rowType, alias.text, table), rowType.name, sig, i + 4, types, cols, unnest)
                    out += sql(t, e)
                    if (start && selectItemEndsAt(k)) { out += word(t, "AS"); out += tok(t, TokType.QIDENT, "\"" + sig.subList(i, k).joinToString("") { it.upper } + "\"") }
                    i = k
                    continue
                }
                if (t.isWord("REF")) throw OraException(904, "\"${alias.upper}\": invalid identifier",
                    Lang.m("REF takes the alias of an object table (a table created with CREATE TABLE t OF type): SELECT REF(m) FROM matiere m.",
                        "REF prend l'alias d'une table objet (créée avec CREATE TABLE t OF type) : SELECT REF(m) FROM matiere m.")).also { it.line = t.line }
            }
            // DEREF(ref): the object a REF points to
            if (t.isWord("DEREF") && prev?.isOp(".") != true && sig.getOrNull(i + 1)?.isOp("(") == true) {
                val (_, close) = Ddl.splitElements(sig, i + 1)
                val inner = sig.subList(i + 2, close)
                val target = refTarget(typeOf(inner, cols, unnest))?.let { get(it) }
                    ?: throw OraException(932, "inconsistent datatypes: expected REF got CHAR",
                        Lang.m("DEREF takes a REF: a column or attribute declared REF type, or REF(alias).", "DEREF prend un REF : une colonne ou un attribut déclaré REF type, ou REF(alias).")).also { it.line = t.line }
                val start = selectItemStart()
                val ref = Ddl.join(rewriteRange(inner, types, cols, unnest))
                val (e, k) = postfix(derefObject(target.name, ref), target.name, sig, close + 1, types, cols, unnest)
                out += sql(t, e)
                if (start && selectItemEndsAt(k)) { out += word(t, "AS"); out += tok(t, TokType.QIDENT, "\"" + sig.subList(i, k).joinToString("") { it.upper } + "\"") }
                i = k
                continue
            }
            // TREAT(object AS subtype): the object seen as that subtype, or NULL when it isn't one
            if (t.isWord("TREAT") && prev?.isOp(".") != true && sig.getOrNull(i + 1)?.isOp("(") == true) {
                val (_, close) = Ddl.splitElements(sig, i + 1)
                val inner = sig.subList(i + 2, close)
                var asAt = -1
                var d = 0
                inner.forEachIndexed { n, x -> if (x.isOp("(")) d++; if (x.isOp(")")) d--; if (d == 0 && x.isWord("AS")) asAt = n }
                val target = inner.getOrNull(asAt + 1)?.takeIf { asAt > 0 }?.let { get(it.upper) }?.takeIf { it.kind == "OBJECT" }
                    ?: throw OraException(902, "invalid datatype",
                        Lang.m("Write TREAT(object AS a_subtype), for example TREAT(VALUE(p) AS medecin_t).", "Écrivez TREAT(objet AS un_sous_type), par exemple TREAT(VALUE(p) AS medecin_t).")).also { it.line = t.line }
                val start = selectItemStart()
                val obj = Ddl.join(rewriteRange(inner.subList(0, asAt), types, cols, unnest))
                val kinds = subtypesOf(target.name).joinToString(", ") { "'$it'" }
                val (e, k) = postfix("(CASE WHEN json_extract($obj, '$._t') IN ($kinds) THEN $obj END)", target.name, sig, close + 1, types, cols, unnest)
                out += sql(t, e)
                if (start && selectItemEndsAt(k)) { out += word(t, "AS"); out += tok(t, TokType.QIDENT, "\"" + sig.subList(i, k).joinToString("") { it.upper } + "\"") }
                i = k
                continue
            }
            // a REF column on its own: WHERE matiere IS DANGLING
            if (t.type == TokType.WORD && prev?.isOp(".") != true && sig.getOrNull(i + 1)?.isOp(".") != true) {
                val target = refTarget(cols[t.upper])
                val (n, not) = danglingAt(sig, i + 1)
                if (target != null && n > 0) { out += sql(t, danglingSql(target, t.text, not)); i += 1 + n; continue }
                // an object column on its own: WHERE adr IS OF (adresse_pro_t)
                val of = if (t.upper in cols) isOf(t.text, sig, i + 1) else null
                if (of != null) { out += sql(t, of.first); i = of.second; continue }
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
                // alias.method(…), alias.column.method(…), type.static_method(…)
                if (parts.size >= 2 && sig.getOrNull(end)?.isOp("(") == true) {
                    val recv = objectOf(parts.subList(0, parts.size - 1), cols, unnest)
                    val known = recv?.second?.let { get(baseTypeName(it)) }?.kind == "OBJECT"
                    if (recv != null && known) {
                        val start = selectItemStart()
                        val (args, close) = Ddl.splitElements(sig, end)
                        val call = methodCall(parts.last(), recv.first, recv.second, args.filter { it.isNotEmpty() }.map { Ddl.join(rewriteRange(it, types, cols, unnest)) })
                        val (e, k2) = postfix(call, null, sig, close + 1, types, cols, unnest)
                        out += sql(parts[0], e)
                        if (start && selectItemEndsAt(k2)) { out += word(parts[0], "AS"); out += tok(parts[0], TokType.QIDENT, "\"" + sig.subList(i, k2).joinToString("") { it.upper } + "\"") }
                        i = k2; continue
                    }
                }
                val isItem = selectItemStart() && selectItemEndsAt(end)
                // a TABLE(…) alias: COLUMN_VALUE is the value, other names are the element's attributes
                // where the chain starts (a TABLE(…) alias or an object column) and the attributes read from there
                val objAt0 = parts.indexOfFirst { it.upper in cols }
                val fromUnnest = parts.size >= 2 && parts[0].upper in unnest
                if (fromUnnest || objAt0 >= 0) {
                    // a collection of REFs or scalars is read as alias.COLUMN_VALUE, then followed like any value
                    val viaValue = fromUnnest && parts[1].isWord("COLUMN_VALUE") && parts.size > 2
                    val startExpr = if (fromUnnest) parts[0].text + ".value" else parts.subList(0, objAt0 + 1).joinToString(".") { it.text }
                    val startType = if (viaValue) unnestDeclared[parts[0].upper] else if (fromUnnest) unnest[parts[0].upper]?.name else cols[parts[objAt0].upper]
                    val path = parts.drop(if (viaValue) 2 else if (fromUnnest) 1 else objAt0 + 1).map { it.upper }
                    val (n, not) = danglingAt(sig, end)
                    val target = if (n > 0) refTarget(typeAfter(startType, path)) else null
                    if (target != null) {
                        out += sql(parts[0], danglingSql(target, walk(startExpr, startType, path, parts[0]), not))
                        i = end + n; continue
                    }
                    val of = if (sig.getOrNull(end)?.isWord("IS") == true) isOf(walk(startExpr, startType, path, parts[0]), sig, end) else null
                    if (of != null) { out += sql(parts[0], of.first); i = of.second; continue }
                    if (crossesRef(startType, path)) {
                        if (inSet && depth == 0 && sig.getOrNull(end)?.isOp("=") == true)
                            throw OraException(904, "\"${parts.joinToString(".") { it.upper }}\": invalid identifier",
                                Lang.m("An object can't be changed through a REF in SET. Update the object table itself.",
                                    "On ne modifie pas un objet à travers un REF dans SET. Mettez à jour la table objet elle-même.")).also { it.line = parts[0].line }
                        out += sql(parts[0], walk(startExpr, startType, path, parts[0]))
                        if (isItem) { out += word(parts[0], "AS"); out += tok(parts[0], TokType.QIDENT, "\"" + parts.joinToString(".") { it.upper } + "\"") }
                        i = end; continue
                    }
                }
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
            val nested = attrType?.let { get(baseTypeName(it)) } != null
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
            checkInstantiable(type, at)
            if (args.size != type.attributes.size) throw wrongArgumentCount(type, args.size, at)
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
        if (v !is String || !(v.startsWith("{\"_t\":") || v.startsWith("{\"_ref\":"))) return v
        return try { MiniJson.parse(v).let { format(it) } } catch (_: Exception) { v }
    }

    /** A stored value as SQL that builds it again: constructors, and a query for each REF. */
    fun literal(v: String): String = try { format(MiniJson.parse(v), export = true) } catch (_: Exception) { "NULL" }

    /** The object tables whose rows the REFs kept in [table] may point to. */
    fun referencedTables(table: String): Set<String> {
        val targets = HashSet<String>()
        val seen = HashSet<String>()
        fun visit(declared: String) {
            refTarget(declared)?.let { targets += it }
            val t = get(baseTypeName(declared)) ?: return
            if (!seen.add(t.name)) return
            t.attributes.forEach { visit(it.second) }
            t.element?.let { visit(it) }
        }
        s.conn.query("SELECT type FROM pragma_table_info(?)", listOf(table)).rows.forEach { visit(it[0]?.toString().orEmpty()) }
        return objectTables().filter { it.value in targets && !it.key.equals(table, ignoreCase = true) }.keys
    }

    private fun refLiteral(x: Map<*, *>): String {
        val table = x["t"]?.toString() ?: return "NULL"
        val row = (x["oid"] as? Double)?.toLong() ?: return "NULL"
        val pk = s.conn.query("SELECT name FROM pragma_table_info(?) WHERE pk > 0 ORDER BY pk", listOf(table)).rows.map { it[0].toString() }
        if (pk.isEmpty()) return "NULL"
        val key = s.conn.query("SELECT ${pk.joinToString { s.quoteIdent(it) }} FROM ${s.quoteIdent(table)} WHERE rowid = ?", listOf(row)).rows.firstOrNull() ?: return "NULL"
        return "(SELECT REF(o) FROM ${table.lowercase()} o WHERE " + pk.indices.joinToString(" AND ") { "o.${pk[it].lowercase()} = ${format(key[it])}" } + ")"
    }

    private fun format(x: Any?, export: Boolean = false): String = when (x) {
        null -> "NULL"
        is String -> "'" + x.replace("'", "''") + "'"
        is Double -> OraValues.formatNumber(x, false)
        is Boolean -> if (x) "1" else "0"
        is List<*> -> x.joinToString(", ") { format(it, export) }
        is Map<*, *> -> if ("_ref" in x) { if (export) refLiteral(x) else oid(x) } else {
            val t = x["_t"]?.toString() ?: ""
            val known = get(t)?.takeIf { it.kind == "OBJECT" }
            val body = when {
                "v" in x && x.size == 2 -> format(x["v"], export)
                // in the type's own order: a subtype's attributes may have been stored apart
                known != null -> known.attributes.joinToString(", ") { format(x[it.first], export) }
                else -> x.entries.filter { it.key != "_t" }.joinToString(", ") { format(it.value, export) }
            }
            "$t($body)"
        }
        else -> x.toString()
    }

    /** A REF as SQL*Plus shows it: a long hexadecimal object identifier. */
    private fun oid(x: Map<*, *>): String {
        var h = 7L
        for (c in x["t"]?.toString().orEmpty()) h = (h * 31 + c.code) and 0xFFFFFFFFL
        val row = (x["oid"] as? Double)?.toLong() ?: 0L
        return "0000220208" + h.toString(16).uppercase().padStart(8, '0') + row.toString(16).uppercase().padStart(24, '0')
    }

    // ------------------------------------------------------------------ DESC

    /** DESC of a type: its attributes, or what the collection holds. */
    fun describe(name: String): Grid? {
        val t = get(name) ?: return null
        if (t.isIncomplete) throw OraException(4043, "object ${t.name} does not exist",
            Lang.m("${t.name} was only announced with CREATE TYPE ${t.name.lowercase()}; and isn't defined yet.", "${t.name} est seulement annoncé avec CREATE TYPE ${t.name.lowercase()}; il n'est pas encore défini."))
        return if (t.isCollection) {
            val what = if (t.kind == "VARRAY") "VARRAY(${t.limit}) OF ${t.element}" else "TABLE OF ${t.element}"
            Grid("DESC ${t.name}", 0, listOf("Name", "Type"), listOf(listOf(t.name, what)), 1, 0)
        } else Grid("DESC ${t.name}", 0, listOf("Name", "Null?", "Type"), t.attributes.map { listOf(it.first, "", it.second) }, t.attributes.size, 0)
    }
}
