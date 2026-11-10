package dz.kay.sqlab.engine

/**
 * Oracle ALTER TABLE on SQLite. SQLite can only rename and add simple columns, so for
 * constraints and MODIFY the table is rebuilt: new definition, copy rows, swap.
 */
class AlterTable(private val s: Session) {
    private val conn = s.conn

    fun run(sig: List<Tok>) {
        val table = sig.getOrNull(2)?.text?.trim('"') ?: throw OraException(903, "invalid table name")
        if (s.columnsOf(table) == null) throw OraException(942, "table or view does not exist")
        val action = sig.getOrNull(3) ?: throw OraException(1735, "invalid ALTER TABLE option")
        val rest = sig.subList(4, sig.size)
        when (action.upper) {
            "RENAME" -> {
                if (rest.firstOrNull()?.isWord("TO") == true) {
                    conn.execute("ALTER TABLE ${s.quoteIdent(table)} RENAME TO ${s.quoteIdent(rest[1].text)}")
                    conn.execute("UPDATE sqlab_object_tables SET name = ? WHERE name = ?", listOf(rest[1].text.trim('"'), table.trim('"')))
                }
                else if (rest.firstOrNull()?.isWord("COLUMN") == true) conn.execute("ALTER TABLE ${s.quoteIdent(table)} RENAME COLUMN ${s.quoteIdent(rest[1].text)} TO ${s.quoteIdent(rest[3].text)}")
                else throw OraException(14155, "missing PARTITION or SUBPARTITION keyword")
            }
            "ADD" -> {
                val first = rest.firstOrNull() ?: throw OraException(904, "invalid identifier")
                val newElements: List<List<Tok>> = when {
                    first.type == TokType.WORD && first.upper in Ddl.constraintStarters -> listOf(rest)
                    first.isOp("(") -> Ddl.splitElements(rest, 0).first
                    first.isWord("COLUMN") -> listOf(rest.drop(1))
                    else -> listOf(rest)
                }
                if (s.strict) newElements.mapNotNull { Ddl.columnOf(it) }.forEach { c -> Ddl.checkType(c, s.types.all().keys)?.let { throw it } }
                rebuild(table) { els -> els + newElements }
            }
            "MODIFY" -> {
                val mods = if (rest.firstOrNull()?.isOp("(") == true) Ddl.splitElements(rest, 0).first else listOf(rest)
                rebuild(table) { els ->
                    var out = els
                    for (m in mods) {
                        val colName = m.first().text.trim('"')
                        val idx = out.indexOfFirst { e -> Ddl.columnOf(e)?.name.equals(colName, ignoreCase = true) }
                        if (idx < 0) throw OraException(904, "\"${colName.uppercase()}\": invalid identifier")
                        out = out.toMutableList().also { it[idx] = modifyColumn(it[idx], m) }
                    }
                    out
                }
            }
            "DROP" -> {
                val w = rest.firstOrNull() ?: throw OraException(905, "missing keyword")
                when {
                    w.isWord("CONSTRAINT") -> {
                        val name = rest.getOrNull(1)?.text ?: throw OraException(905, "missing keyword")
                        rebuild(table) { els -> dropConstraint(els, name) }
                    }
                    w.isWord("PRIMARY") -> rebuild(table) { els -> dropPrimaryKey(els) }
                    w.isWord("COLUMN") || w.isOp("(") -> {
                        val names = if (w.isOp("(")) Ddl.splitElements(rest, 0).first.map { it.first().text.trim('"') } else listOf(rest[1].text.trim('"'))
                        rebuild(table, dropColumns = names.map { it.uppercase() }.toSet()) { els ->
                            els.filter { e -> Ddl.columnOf(e)?.name?.uppercase() !in names.map { it.uppercase() } }
                        }
                    }
                    else -> throw OraException(905, "missing keyword")
                }
            }
            else -> throw OraException(1735, "invalid ALTER TABLE option")
        }
    }

    private fun modifyColumn(el: List<Tok>, mod: List<Tok>): List<Tok> {
        val col = Ddl.columnOf(el)!!
        val m = Ddl.columnOf(mod)!!
        var type = if (m.typeTokens.isNotEmpty() && !m.typeTokens.first().isWord("NOT", "NULL", "DEFAULT")) m.typeTokens else col.typeTokens
        var rest = col.restTokens.toMutableList()
        val modRest = if (m.typeTokens.isNotEmpty() && m.typeTokens.first().isWord("NOT", "NULL", "DEFAULT")) m.typeTokens + m.restTokens else m.restTokens
        if (modRest.firstOrNull()?.isWord("NOT") == true) {
            if (rest.none { it.isWord("NOT") }) rest.addAll(0, modRest.take(2))
        } else if (modRest.firstOrNull()?.isWord("NULL") == true) {
            val idx = rest.indexOfFirst { it.isWord("NOT") }
            if (idx >= 0 && rest.getOrNull(idx + 1)?.isWord("NULL") == true) { rest.removeAt(idx); rest.removeAt(idx) }
        } else if (modRest.isNotEmpty()) {
            rest.addAll(modRest)
        }
        return listOf(el.first()) + type + rest
    }

    private fun dropConstraint(els: List<List<Tok>>, name: String): List<List<Tok>> {
        val out = ArrayList<List<Tok>>()
        var found = false
        for (e in els) {
            if (e.size >= 2 && e[0].isWord("CONSTRAINT") && e[1].text.equals(name, ignoreCase = true)) { found = true; continue }
            val idx = e.indexOfFirst { it.isWord("CONSTRAINT") }
            if (idx > 0 && e.getOrNull(idx + 1)?.text.equals(name, ignoreCase = true)) {
                // inline constraint: remove up to the next constraint keyword
                var end = idx + 2
                var depth = 0
                while (end < e.size) {
                    val t = e[end]
                    if (t.isOp("(")) depth++
                    if (t.isOp(")")) depth--
                    if (depth == 0 && end > idx + 2 && t.isWord("CONSTRAINT", "NOT", "NULL", "DEFAULT", "CHECK", "REFERENCES", "UNIQUE", "PRIMARY") &&
                        !(t.isWord("NULL") && e[end - 1].isWord("NOT"))) break
                    end++
                }
                // keep the first keyword after the constraint body when the body itself ended right before it
                out += e.subList(0, idx) + e.subList(end, e.size)
                found = true
                continue
            }
            out += e
        }
        if (!found) throw OraException(2443, "Cannot drop constraint - nonexistent constraint",
            "Only constraints you named (CONSTRAINT name …) can be dropped by name.")
        return out
    }

    private fun dropPrimaryKey(els: List<List<Tok>>): List<List<Tok>> {
        var found = false
        val out = els.mapNotNull { e ->
            val pkIdx = e.indexOfFirst { it.isWord("PRIMARY") }
            when {
                pkIdx < 0 -> e
                e[0].isWord("PRIMARY") || (e[0].isWord("CONSTRAINT") && pkIdx == 2) -> { found = true; null }
                else -> {
                    found = true
                    var start = pkIdx
                    if (pkIdx >= 2 && e[pkIdx - 2].isWord("CONSTRAINT")) start = pkIdx - 2
                    e.subList(0, start) + e.subList(minOf(pkIdx + 2, e.size), e.size)
                }
            }
        }
        if (!found) throw OraException(2441, "Cannot drop nonexistent primary key")
        return out
    }

    /** Removes foreign keys of [child] that point to [parent] (DROP TABLE … CASCADE CONSTRAINTS). */
    fun removeReferencesTo(child: String, parent: String) {
        rebuildRaw(child, null) { els ->
            els.mapNotNull { e ->
                val refIdx = e.indexOfFirst { it.isWord("REFERENCES") }
                if (refIdx < 0 || !e.getOrNull(refIdx + 1)?.text?.trim('"').equals(parent, ignoreCase = true)) e
                else if (e[0].isWord("FOREIGN") || e[0].isWord("CONSTRAINT")) null
                else {
                    // inline REFERENCES parent(col): cut it out of the column definition
                    var start = refIdx
                    if (refIdx >= 2 && e[refIdx - 2].isWord("CONSTRAINT")) start = refIdx - 2
                    var end = refIdx + 2
                    if (e.getOrNull(end)?.isOp("(") == true) { while (end < e.size && !e[end].isOp(")")) end++; end++ }
                    while (end < e.size && e[end].isWord("ON", "DELETE", "UPDATE", "CASCADE", "SET", "NULL", "NO", "ACTION", "RESTRICT")) end++
                    e.subList(0, start) + e.subList(minOf(end, e.size), e.size)
                }
            }
        }
    }

    private fun rebuild(table: String, dropColumns: Set<String> = emptySet(), change: (List<List<Tok>>) -> List<List<Tok>>) {
        s.withForeignKeysOff { rebuildRaw(table, dropColumns, change) }
        s.invalidateSchema()
    }

    /** Must run inside a transaction with foreign keys off. */
    private fun rebuildRaw(table: String, dropColumns: Set<String>?, change: (List<List<Tok>>) -> List<List<Tok>>) {
        val sql = conn.query("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ? COLLATE NOCASE", listOf(table)).single()?.toString()
            ?: throw OraException(942, "table or view does not exist")
        val realName = conn.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = ? COLLATE NOCASE", listOf(table)).single().toString()
        val info = Ddl.parseCreateTable(Lexer.significant(sql)) ?: throw OraException(942, "table or view does not exist")
        val elements = info.elements.filter { !(it.size >= 2 && it[0].isWord("CONSTRAINT") && it[1].text.lowercase().startsWith("sqlab_")) }
        val newElements = change(elements)
        val indexes = conn.query("SELECT sql FROM sqlite_master WHERE type = 'index' AND tbl_name = ? AND sql IS NOT NULL", listOf(realName)).rows.map { it[0].toString() }
        val oldCols = s.columnsOf(realName) ?: emptyList()
        val tmp = "sqlab_tmp_rebuild"
        conn.execute("DROP TABLE IF EXISTS $tmp")
        conn.execute(s.buildCreateTable(tmp, newElements))
        s.invalidateSchema()
        val newCols = s.columnsOf(tmp)?.map { it.uppercase() } ?: emptyList()
        val shared = oldCols.filter { it.uppercase() in newCols && (dropColumns == null || it.uppercase() !in dropColumns) }
        val list = shared.joinToString(", ") { s.quoteIdent(it) }
        try {
            // an object table keeps its row ids: REFs point to them
            val ids = if (realName.uppercase() in s.types.objectTables()) "rowid, " else ""
            if (shared.isNotEmpty()) conn.execute("INSERT INTO $tmp ($ids$list) SELECT $ids$list FROM ${s.quoteIdent(realName)}")
        } catch (e: SqliteError) {
            val msg = e.message ?: ""
            throw when {
                msg.contains("UNIQUE") -> OraException(2437, "cannot validate - primary key violated", "Existing rows have duplicate values for the new key.")
                msg.contains("CHECK") -> OraException(2293, "cannot validate - check constraint violated", "Some existing rows don't satisfy the new condition.")
                msg.contains("NOT NULL") -> OraException(2296, "cannot enable - null values found", "Some existing rows have NULL in this column.")
                else -> OracleErrors.fromSqlite(msg)
            }
        }
        conn.execute("DROP TABLE ${s.quoteIdent(realName)}")
        conn.execute("ALTER TABLE $tmp RENAME TO ${s.quoteIdent(realName)}")
        for (ix in indexes) try { conn.execute(ix) } catch (_: Exception) {}
        s.installRounding(realName)
        val violations = conn.query("SELECT * FROM pragma_foreign_key_check(?)", listOf(realName))
        if (violations.rows.isNotEmpty())
            throw OraException(2298, "cannot validate - parent keys not found",
                "Some existing rows point to values that don't exist in the referenced table.")
        s.invalidateSchema()
    }
}
