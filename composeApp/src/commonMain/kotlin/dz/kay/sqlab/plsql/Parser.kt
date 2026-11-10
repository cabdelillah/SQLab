package dz.kay.sqlab.plsql

import dz.kay.sqlab.engine.Lexer
import dz.kay.sqlab.engine.OraDate
import dz.kay.sqlab.engine.OraException
import dz.kay.sqlab.engine.Tok
import dz.kay.sqlab.engine.TokType

/** Turns PL/SQL source into a syntax tree. Errors are reported as PLS-00103 like Oracle. */
class Parser(src: String) {
    private val t: List<Tok> = Lexer.significant(src)
    private var p = 0

    // ---------------------------------------------------------------- helpers

    private fun peek(o: Int = 0): Tok? = t.getOrNull(p + o)
    private val cur: Tok? get() = peek()
    private val line: Int get() = (cur ?: t.lastOrNull())?.line ?: 1
    private fun atWord(vararg w: String) = cur?.isWord(*w) == true
    private fun atOp(vararg o: String) = cur?.isOp(*o) == true
    private fun next(): Tok = t.getOrNull(p++) ?: throw err("end of input", "a statement or END")

    private fun err(found: String, expecting: String): OraException =
        OraException(103, "Encountered the symbol \"$found\" when expecting one of the following: $expecting", hintFor(found, expecting), line, "PLS")

    private fun hintFor(found: String, expecting: String): String = when {
        found == "end of input" -> "The block ends too early. Check that every BEGIN, IF, LOOP and CASE has its END, and that the block ends with END;"
        expecting.startsWith(";") -> "A semicolon is probably missing at the end of the previous line."
        expecting.contains("THEN") -> "IF and ELSIF conditions are followed by THEN."
        expecting.contains("LOOP") -> "WHILE and FOR need LOOP before their body."
        found.equals("ELSE IF", true) -> "PL/SQL writes ELSIF, in one word."
        else -> ""
    }

    private fun expectWord(vararg w: String): Tok {
        val c = cur ?: throw err("end of input", w.joinToString(" "))
        if (!c.isWord(*w)) throw err(c.text, w.joinToString(" "))
        return next()
    }

    private fun expectOp(o: String): Tok {
        val c = cur ?: throw err("end of input", o)
        if (!c.isOp(o)) throw err(c.text, o)
        return next()
    }

    private fun ident(): String {
        val c = cur ?: throw err("end of input", "an identifier")
        if (c.type == TokType.WORD) return next().upper
        if (c.type == TokType.QIDENT) return next().text.trim('"').uppercase()
        throw err(c.text, "an identifier")
    }

    private fun optSemi() { if (atOp(";")) next() }

    // ---------------------------------------------------------------- units

    fun parseUnit(): PlsqlUnit {
        if (atWord("CREATE")) {
            next()
            var orReplace = false
            if (atWord("OR")) { next(); expectWord("REPLACE"); orReplace = true }
            while (atWord("EDITIONABLE", "NONEDITIONABLE")) next()
            return when {
                atWord("PROCEDURE", "FUNCTION") -> {
                    val sub = parseSubprogram(standalone = true)
                    endOfUnit()
                    CreateSubprogramUnit(sub, orReplace)
                }
                atWord("TRIGGER") -> parseTrigger(orReplace)
                atWord("TYPE") -> parseTypeBody(orReplace)
                atWord("PACKAGE") -> parsePackage(orReplace)
                else -> throw err(cur?.text ?: "end of input", "PROCEDURE FUNCTION TRIGGER")
            }
        }
        val block = parseBlock(null)
        endOfUnit()
        return AnonymousUnit(block)
    }

    private fun endOfUnit() {
        optSemi()
        if (cur != null) throw err(cur!!.text, "end of block (did you forget a '/' line between two blocks?)")
    }

    /** CREATE PACKAGE [BODY] name IS declarations [BEGIN …] END [name]; */
    private fun parsePackage(orReplace: Boolean): PlsqlUnit {
        val l = line
        expectWord("PACKAGE")
        val body = atWord("BODY")
        if (body) next()
        var name = ident()
        if (atOp(".")) { next(); name = ident() }
        while (atWord("AUTHID", "CURRENT_USER", "DEFINER")) next()
        expectWord("IS", "AS")
        val decls = ArrayList<Decl>()
        while (!atWord("END", "BEGIN")) {
            if (cur == null) throw err("end of input", "END")
            decls += parseDecl()
        }
        var init: Block? = null
        if (atWord("BEGIN")) {
            if (!body) throw err("BEGIN", "END")
            init = parseBody(null, emptyList(), l)
        } else {
            expectWord("END")
            if (cur?.type == TokType.WORD) next()
        }
        endOfUnit()
        return CreatePackageUnit(name, body, decls, init, orReplace)
    }

    /** CREATE TYPE BODY name AS MEMBER FUNCTION … END; MEMBER PROCEDURE … END; END; */
    private fun parseTypeBody(orReplace: Boolean): PlsqlUnit {
        expectWord("TYPE"); expectWord("BODY")
        var name = ident()
        if (atOp(".")) { next(); name = ident() }
        expectWord("IS", "AS")
        val methods = ArrayList<MethodDef>()
        while (!atWord("END")) {
            if (cur == null) throw err("end of input", "MEMBER STATIC END")
            var static = false
            while (atWord("MEMBER", "STATIC", "MAP", "ORDER", "OVERRIDING", "FINAL", "INSTANTIABLE", "NOT", "CONSTRUCTOR")) {
                if (atWord("CONSTRUCTOR")) throw OraException(0, "Constructors written by hand aren't run in SQLab yet",
                    "Use the default constructor, which takes one value per attribute: ${name.lowercase()}(…).", line)
                if (atWord("STATIC")) static = true
                next()
            }
            if (!atWord("FUNCTION", "PROCEDURE")) throw err(cur?.text ?: "end of input", "MEMBER STATIC FUNCTION PROCEDURE END")
            methods += MethodDef(parseSubprogram(standalone = false), static)
        }
        expectWord("END")
        if (cur?.type == TokType.WORD) next()
        endOfUnit()
        return CreateTypeBodyUnit(name, methods, orReplace)
    }

    private fun parseTrigger(orReplace: Boolean): PlsqlUnit {
        expectWord("TRIGGER")
        var name = ident()
        if (atOp(".")) { next(); name = ident() }
        val timing = expectWord("BEFORE", "AFTER", "INSTEAD").upper
        if (timing == "INSTEAD") throw OraException(0, "INSTEAD OF triggers aren't supported by the simulator", line = line)
        val events = LinkedHashSet<String>()
        val ofCols = LinkedHashSet<String>()
        while (true) {
            val ev = expectWord("INSERT", "UPDATE", "DELETE").upper
            events += ev
            if (ev == "UPDATE" && atWord("OF")) {
                next()
                ofCols += ident()
                while (atOp(",")) { next(); ofCols += ident() }
            }
            if (atWord("OR")) { next(); continue }
            break
        }
        expectWord("ON")
        var table = ident()
        if (atOp(".")) { next(); table = ident() }
        if (atWord("REFERENCING")) {
            next()
            while (atWord("NEW", "OLD", "PARENT")) { next(); if (atWord("AS")) next(); ident() }
        }
        var forEachRow = false
        if (atWord("FOR")) { next(); expectWord("EACH"); expectWord("ROW"); forEachRow = true }
        while (atWord("ENABLE", "DISABLE", "FOLLOWS")) { next(); if (atWord("FOLLOWS")) ident() }
        var whenCond: Expr? = null
        if (atWord("WHEN")) {
            next(); expectOp("(")
            whenCond = parseExpr()
            expectOp(")")
        }
        val block = parseBlock(null)
        endOfUnit()
        return CreateTriggerUnit(TriggerHeader(name, timing, events, ofCols, table, forEachRow, whenCond), block, orReplace)
    }

    /** A subprogram with its code, or only announced (PROCEDURE p(x NUMBER);): then a SubprogramSpec. */
    private fun parseSubprogramOrSpec(): Decl {
        val l = line
        val save = p
        val kind = expectWord("PROCEDURE", "FUNCTION").upper
        val name = ident()
        if (atOp("(")) parseParams()
        if (kind == "FUNCTION") { expectWord("RETURN"); parseType(allowSize = false) }
        while (atWord("DETERMINISTIC", "PIPELINED", "RESULT_CACHE")) next()
        if (atOp(";")) { next(); return SubprogramSpec(name, kind == "FUNCTION", l) }
        p = save
        return SubprogramDecl(parseSubprogram(standalone = false), l)
    }

    fun parseSubprogram(standalone: Boolean): Subprogram {
        val l = line
        val kind = expectWord("PROCEDURE", "FUNCTION").upper
        var name = ident()
        if (atOp(".")) { next(); name = ident() }
        val params = if (atOp("(")) parseParams() else emptyList()
        var ret: TypeRef? = null
        if (kind == "FUNCTION") { expectWord("RETURN"); ret = parseType(allowSize = false) }
        while (atWord("DETERMINISTIC", "PIPELINED", "RESULT_CACHE", "AUTHID", "CURRENT_USER", "DEFINER")) next()
        expectWord("IS", "AS")
        val block = parseDeclSectionAndBody(null, l)
        return Subprogram(name, kind == "FUNCTION", params, ret, block, l)
    }

    private fun parseParams(): List<Param> {
        expectOp("(")
        val out = ArrayList<Param>()
        while (true) {
            val name = ident()
            var mode = "IN"
            if (atWord("IN")) { next(); if (atWord("OUT")) { next(); mode = "IN OUT" } }
            else if (atWord("OUT")) { next(); mode = "OUT" }
            if (atWord("NOCOPY")) next()
            val type = parseType(allowSize = false)
            var def: Expr? = null
            if (atOp(":=") || atWord("DEFAULT")) { next(); def = parseExpr() }
            out += Param(name, mode, type, def)
            if (atOp(",")) { next(); continue }
            break
        }
        expectOp(")")
        return out
    }

    fun parseType(allowSize: Boolean = true): TypeRef {
        val c = cur ?: throw err("end of input", "a data type")
        if (c.type != TokType.WORD) throw err(c.text, "a data type")
        // anchored: name[.name]%TYPE / %ROWTYPE
        val save = p
        val parts = ArrayList<String>()
        parts += ident()
        while (atOp(".")) { next(); parts += ident() }
        if (atOp("%")) {
            next()
            val a = expectWord("TYPE", "ROWTYPE").upper
            return if (a == "TYPE") TypeRef.Anchored(parts) else TypeRef.RowType(parts.joinToString("."))
        }
        p = save
        var base = ident()
        // package.type, or REF type (a REF is only passed around)
        while (atOp(".")) { next(); base += "." + ident() }
        if (base == "REF" && cur?.type == TokType.WORD) base = "REF " + ident()
        if (base == "DOUBLE" && atWord("PRECISION")) { next(); base = "DOUBLE PRECISION" }
        if (base == "LONG" && atWord("RAW")) { next(); base = "LONG RAW" }
        if (base == "TIMESTAMP" && atWord("WITH")) { while (atWord("WITH", "LOCAL", "TIME", "ZONE")) next() }
        val args = ArrayList<Int>()
        if (atOp("(")) {
            next()
            while (!atOp(")")) {
                val tk = next()
                if (tk.type == TokType.NUMBER) args += tk.text.toDouble().toInt()
                else if (tk.isOp("*")) args += 38
            }
            next()
        }
        if (base == "VARCHAR2" && args.isEmpty() && allowSize)
            throw OraException(215, "String length constraints must be in range (1 .. 32767)",
                "Give VARCHAR2 variables a size, like VARCHAR2(50).", line, "PLS")
        return TypeRef.Named(base, args)
    }

    // ---------------------------------------------------------------- blocks

    private fun parseLabel(): String? {
        if (atOp("<<")) {
            next(); val l = ident(); expectOp(">>"); return l
        }
        return null
    }

    fun parseBlock(label: String?): Block {
        val l = line
        if (atWord("DECLARE")) {
            next()
            return parseDeclSectionAndBody(label, l)
        }
        if (atWord("BEGIN")) return parseBody(label, emptyList(), l)
        throw err(cur?.text ?: "end of input", "DECLARE BEGIN")
    }

    private fun parseDeclSectionAndBody(label: String?, l: Int): Block {
        val decls = ArrayList<Decl>()
        while (!atWord("BEGIN")) {
            if (cur == null) throw err("end of input", "BEGIN")
            decls += parseDecl()
        }
        return parseBody(label, decls, l)
    }

    private fun parseBody(label: String?, decls: List<Decl>, l: Int): Block {
        expectWord("BEGIN")
        val body = parseStmts(setOf("EXCEPTION", "END"))
        val handlers = ArrayList<Handler>()
        if (atWord("EXCEPTION")) {
            next()
            while (atWord("WHEN")) {
                val hl = line
                next()
                val names = ArrayList<String>()
                names += qualifiedName()
                while (atWord("OR")) { next(); names += qualifiedName() }
                expectWord("THEN")
                handlers += Handler(names, parseStmts(setOf("WHEN", "END")), hl)
            }
        }
        expectWord("END")
        if (cur?.type == TokType.WORD && !atWord("IF", "LOOP", "CASE")) next() // END label
        if (atOp(";")) next() else if (cur != null && !atOp("/")) throw err(cur!!.text, ";")
        return Block(label, decls, body, handlers, l)
    }

    private fun qualifiedName(): String {
        var n = ident()
        while (atOp(".")) { next(); n += "." + ident() }
        return n
    }

    private fun parseDecl(): Decl {
        val l = line
        when {
            atWord("CURSOR") -> {
                next()
                val name = ident()
                val params = if (atOp("(")) parseParams() else emptyList()
                if (atWord("RETURN")) { next(); parseType() }
                expectWord("IS")
                val sql = collectSql()
                return CursorDecl(name, params, sql, l)
            }
            atWord("PROCEDURE", "FUNCTION") -> return parseSubprogramOrSpec()
            atWord("PRAGMA") -> {
                next()
                expectWord("EXCEPTION_INIT")
                expectOp("(")
                val name = ident()
                expectOp(",")
                var neg = false
                if (atOp("-")) { next(); neg = true }
                val num = next().text.toDouble().toInt()
                expectOp(")")
                expectOp(";")
                return ExceptionInit(name, if (neg) -num else num, l)
            }
            atWord("SUBTYPE") -> {
                next()
                val name = ident()
                expectWord("IS")
                val type = parseType(allowSize = false)
                if (atWord("RANGE")) { next(); parseExpr(); expectOp(".."); parseExpr() }
                if (atWord("NOT")) { next(); expectWord("NULL") }
                expectOp(";")
                return TypeDecl(name, AliasDef(type), l)
            }
            atWord("TYPE") -> {
                next()
                val name = ident()
                expectWord("IS")
                val def: TypeDef = when {
                    atWord("RECORD") -> {
                        next(); expectOp("(")
                        val fields = ArrayList<RecordField>()
                        while (true) {
                            val f = ident()
                            val ft = parseType()
                            if (atWord("NOT")) { next(); expectWord("NULL") }
                            var def: Expr? = null
                            if (atOp(":=") || atWord("DEFAULT")) { next(); def = parseExpr() }
                            fields += RecordField(f, ft, def)
                            if (atOp(",")) { next(); continue }
                            break
                        }
                        expectOp(")")
                        RecordDef(fields)
                    }
                    atWord("TABLE") -> {
                        next(); expectWord("OF")
                        val elem = parseType(allowSize = false)
                        if (atWord("NOT")) { next(); expectWord("NULL") }
                        if (atWord("INDEX")) {
                            next(); expectWord("BY")
                            val key = parseType(allowSize = false)
                            val text = key is TypeRef.Named && key.base in setOf("VARCHAR2", "VARCHAR", "STRING", "LONG")
                            CollectionDef("ASSOC", elem, null, text)
                        } else CollectionDef("TABLE", elem, null, false)
                    }
                    atWord("VARRAY", "VARYING") -> {
                        if (next().isWord("VARYING")) expectWord("ARRAY")
                        expectOp("(")
                        val n = next().text.toDoubleOrNull()?.toInt() ?: throw err(peek(-1)?.text ?: "", "a size")
                        expectOp(")"); expectWord("OF")
                        val elem = parseType(allowSize = false)
                        if (atWord("NOT")) { next(); expectWord("NULL") }
                        CollectionDef("VARRAY", elem, n, false)
                    }
                    atWord("REF") -> throw OraException(0, "REF CURSOR types aren't run in SQLab yet",
                        "Declare the cursor itself (CURSOR c IS SELECT …;), or use a FOR … IN (SELECT …) loop.", l)
                    else -> throw err(cur?.text ?: "end of input", "RECORD TABLE VARRAY")
                }
                expectOp(";")
                return TypeDecl(name, def, l)
            }
        }
        val name = ident()
        if (atWord("EXCEPTION")) { next(); expectOp(";"); return ExceptionDecl(name, l) }
        var constant = false
        if (atWord("CONSTANT")) { next(); constant = true }
        val type = parseType()
        var notNull = false
        if (atWord("NOT")) { next(); expectWord("NULL"); notNull = true }
        var init: Expr? = null
        if (atOp(":=") || atWord("DEFAULT")) { next(); init = parseExpr() }
        else if (atOp("=")) throw OraException(103, "Encountered the symbol \"=\" when expecting one of the following: := ;",
            "Initialize variables with := (colon equals), not =.", line, "PLS")
        if (constant && init == null) throw OraException(322, "declaration of a constant '$name' must contain an initialization assignment", "", l, "PLS")
        expectOp(";")
        return VarDecl(name, type, constant, notNull, init, l)
    }

    /** Collects SQL tokens up to the ';' that ends the statement (consumed). */
    private fun collectSql(): List<Tok> {
        val out = ArrayList<Tok>()
        var depth = 0
        while (true) {
            val c = cur ?: throw err("end of input", ";")
            if (c.isOp("(")) depth++
            if (c.isOp(")")) depth--
            if (c.isOp(";") && depth <= 0) { next(); break }
            out += next()
        }
        return out
    }

    // ---------------------------------------------------------------- statements

    private fun parseStmts(stops: Set<String>): List<Stmt> {
        val out = ArrayList<Stmt>()
        while (true) {
            val c = cur ?: throw err("end of input", stops.joinToString(" "))
            if (c.type == TokType.WORD && c.upper in stops) break
            out += parseStmt()
        }
        if (out.isEmpty()) {
            val c = cur
            throw OraException(103, "Encountered the symbol \"${c?.text ?: "end of input"}\" when expecting one of the following: begin case declare exit for goto if loop null raise return select update while…",
                "A block, IF branch or loop can't be empty. Write NULL; if it should do nothing.", line, "PLS")
        }
        return out
    }

    private fun parseStmt(): Stmt {
        val label = parseLabel()
        val c = cur ?: throw err("end of input", "a statement")
        val l = c.line
        if (c.type == TokType.BIND) return parseAssignOrCall(l)
        if (c.type != TokType.WORD) throw err(c.text, "a statement")
        return when (c.upper) {
            "NULL" -> { next(); expectOp(";"); NullStmt(l) }
            "IF" -> parseIf()
            "CASE" -> parseCaseStmt()
            "LOOP" -> { next(); val body = parseStmts(setOf("END")); endLoop(); LoopStmt(label, body, l) }
            "WHILE" -> {
                next()
                val cond = parseExpr()
                expectWord("LOOP")
                val body = parseStmts(setOf("END")); endLoop()
                WhileStmt(label, cond, body, l)
            }
            "FOR" -> parseFor(label)
            "EXIT", "CONTINUE" -> {
                next()
                var lab: String? = null
                if (cur?.type == TokType.WORD && !atWord("WHEN")) lab = ident()
                var cond: Expr? = null
                if (atWord("WHEN")) { next(); cond = parseExpr() }
                expectOp(";")
                ExitStmt(lab, cond, c.upper == "CONTINUE", l)
            }
            "RETURN" -> { next(); val v = if (atOp(";")) null else parseExpr(); expectOp(";"); ReturnStmt(v, l) }
            "RAISE" -> { next(); val n = if (atOp(";")) null else qualifiedName(); expectOp(";"); RaiseStmt(n, l) }
            "OPEN" -> {
                next()
                val name = ident()
                val args = if (atOp("(")) parseArgs() else emptyList()
                var forSql: List<Tok>? = null
                if (atWord("FOR")) { next(); forSql = collectSql() } else expectOp(";")
                OpenStmt(name, args, forSql, l)
            }
            "FETCH" -> {
                next()
                val name = ident()
                val bulk = atWord("BULK")
                if (bulk) { next(); expectWord("COLLECT") }
                expectWord("INTO")
                val targets = ArrayList<NameRef>()
                targets += parseTargetName()
                while (atOp(",")) { next(); targets += parseTargetName() }
                var limit: Expr? = null
                if (bulk && atWord("LIMIT")) { next(); limit = parseExpr() }
                expectOp(";")
                FetchStmt(name, targets, l, bulk, limit)
            }
            "CLOSE" -> { next(); val n = ident(); expectOp(";"); CloseStmt(n, l) }
            "BEGIN", "DECLARE" -> BlockStmt(parseBlock(label), l)
            "SELECT", "WITH" -> parseSelectInto(l)
            "INSERT", "UPDATE", "DELETE", "MERGE", "COMMIT", "ROLLBACK", "SAVEPOINT", "LOCK", "SET" -> {
                val toks = collectSql()
                if (toks.any { it.isWord("RETURNING") }) throw OraException(0, "RETURNING … INTO isn't supported by the simulator",
                    "Run a SELECT … INTO after the statement instead.", l)
                SqlStmt(toks, null, l)
            }
            "EXECUTE" -> {
                next(); expectWord("IMMEDIATE")
                val sql = parseExpr()
                var into: List<NameRef>? = null
                val using = ArrayList<Expr>()
                if (atWord("INTO")) { next(); val ts = ArrayList<NameRef>(); ts += parseTargetName(); while (atOp(",")) { next(); ts += parseTargetName() }; into = ts }
                if (atWord("USING")) { next(); if (atWord("IN")) next(); using += parseExpr(); while (atOp(",")) { next(); if (atWord("IN")) next(); using += parseExpr() } }
                expectOp(";")
                ExecImmediateStmt(sql, into, using, l)
            }
            "FORALL" -> {
                next()
                val v = ident()
                expectWord("IN")
                val lo = parseExpr(); expectOp(".."); val hi = parseExpr()
                if (atWord("SAVE")) { next(); expectWord("EXCEPTIONS") }
                if (!atWord("INSERT", "UPDATE", "DELETE", "MERGE")) throw err(cur?.text ?: "end of input", "INSERT UPDATE DELETE")
                ForAllStmt(v, lo, hi, collectSql(), l)
            }
            "GOTO" -> throw OraException(0, "GOTO isn't supported by the simulator", "Use loops with EXIT instead.", l)
            "ELSE" -> if (peek(1)?.isWord("IF") == true)
                throw OraException(103, "Encountered the symbol \"IF\" when expecting one of the following: …",
                    "PL/SQL writes ELSIF in one word (not ELSE IF).", l, "PLS")
                else throw err("ELSE", "a statement")
            else -> parseAssignOrCall(l)
        }
    }

    private fun endLoop() {
        expectWord("END"); expectWord("LOOP")
        if (cur?.type == TokType.WORD) next()
        expectOp(";")
    }

    private fun parseTargetName(): NameRef {
        val l = line
        val c = cur ?: throw err("end of input", "a variable")
        if (c.type == TokType.BIND) {
            next()
            val parts = arrayListOf(c.text.substring(1).uppercase())
            while (atOp(".")) { next(); parts += ident() }
            return NameRef(parts, true, l)
        }
        val parts = arrayListOf(ident())
        while (atOp(".")) { next(); parts += ident() }
        return NameRef(parts, false, l)
    }

    private fun parseAssignOrCall(l: Int): Stmt {
        val target = parseTargetName()
        if (atOp(":=")) {
            next()
            val v = parseExpr()
            expectOp(";")
            return AssignStmt(target, v, l)
        }
        if (atOp("=")) throw OraException(103, "Encountered the symbol \"=\" when expecting one of the following: := . ( @ % ;",
            "Assignment in PL/SQL is := (colon equals). A single = only compares.", line, "PLS")
        val args = if (atOp("(")) parseArgs() else emptyList()
        // v(i) := x;   v(i).field := x;   v(i).method(…);
        if (atOp(":=") || atOp(".")) {
            val path = ArrayList<String>()
            var call: List<Arg>? = null
            while (atOp(".")) { next(); path += ident(); if (atOp("(")) { call = parseArgs(); break } }
            if (atOp(":=") && call == null) {
                if (args.size != 1) throw err(":=", "; (an element is written v(i), with one index)")
                next()
                val v = parseExpr()
                expectOp(";")
                return IndexAssignStmt(target, args[0].expr, path, v, l)
            }
            if (!atOp(";")) throw err(cur?.text ?: "end of input", ":= . ( ;")
            next()
            var base: Expr = CallExpr(target.parts, args, l)
            for (f in path.dropLast(1)) base = Member(base, f, null, l)
            return MemberCallStmt(Member(base, path.last(), call ?: emptyList(), l), l)
        }
        if (!atOp(";")) throw err(cur?.text ?: "end of input", ":= . ( @ % ;")
        next()
        return CallStmt(CallExpr(target.parts, args, l), l)
    }

    private fun parseIf(): Stmt {
        val l = line
        expectWord("IF")
        val branches = ArrayList<Pair<Expr, List<Stmt>>>()
        val cond = parseExpr()
        expectWord("THEN")
        branches += cond to parseStmts(setOf("ELSIF", "ELSE", "END"))
        var elseBody: List<Stmt>? = null
        while (true) {
            if (atWord("ELSIF")) {
                next()
                val c = parseExpr(); expectWord("THEN")
                branches += c to parseStmts(setOf("ELSIF", "ELSE", "END"))
            } else if (atWord("ELSE")) {
                if (peek(1)?.isWord("IF") == true) throw OraException(103, "Encountered the symbol \"IF\"",
                    "PL/SQL writes ELSIF in one word. ELSE IF opens a new IF that needs its own END IF.", line, "PLS")
                next()
                elseBody = parseStmts(setOf("END"))
            } else break
        }
        expectWord("END"); expectWord("IF"); expectOp(";")
        return IfStmt(branches, elseBody, l)
    }

    private fun parseCaseStmt(): Stmt {
        val l = line
        expectWord("CASE")
        val subject = if (atWord("WHEN")) null else parseExpr()
        val whens = ArrayList<Pair<Expr, List<Stmt>>>()
        while (atWord("WHEN")) {
            next()
            val e = parseExpr()
            expectWord("THEN")
            whens += e to parseStmts(setOf("WHEN", "ELSE", "END"))
        }
        var elseBody: List<Stmt>? = null
        if (atWord("ELSE")) { next(); elseBody = parseStmts(setOf("END")) }
        expectWord("END"); expectWord("CASE")
        if (cur?.type == TokType.WORD) next()
        expectOp(";")
        return CaseStmt(subject, whens, elseBody, l)
    }

    private fun parseFor(label: String?): Stmt {
        val l = line
        expectWord("FOR")
        val v = ident()
        expectWord("IN")
        if (atWord("REVERSE")) {
            next()
            val lo = parseExpr(); expectOp(".."); val hi = parseExpr()
            expectWord("LOOP")
            val body = parseStmts(setOf("END")); endLoop()
            return ForNumStmt(label, v, lo, hi, true, body, l)
        }
        if (atOp("(")) {
            // FOR rec IN (SELECT …) LOOP
            if (peek(1)?.isWord("SELECT", "WITH") == true) {
                next()
                val sql = ArrayList<Tok>()
                var depth = 0
                while (true) {
                    val c = cur ?: throw err("end of input", ")")
                    if (c.isOp("(")) depth++
                    if (c.isOp(")")) { if (depth == 0) { next(); break }; depth-- }
                    sql += next()
                }
                expectWord("LOOP")
                val body = parseStmts(setOf("END")); endLoop()
                return ForCursorStmt(label, v, null, emptyList(), sql, body, l)
            }
        }
        // cursor name (with optional args) or numeric range
        val save = p
        if (cur?.type == TokType.WORD && (peek(1)?.isWord("LOOP") == true || peek(1)?.isOp("(") == true)) {
            val name = ident()
            val args = if (atOp("(")) parseArgs() else emptyList()
            if (atWord("LOOP")) {
                next()
                val body = parseStmts(setOf("END")); endLoop()
                return ForCursorStmt(label, v, name, args, null, body, l)
            }
            p = save
        }
        val lo = parseExpr()
        if (!atOp("..")) throw OraException(103, "Encountered the symbol \"${cur?.text ?: "end of input"}\" when expecting one of the following: ..",
            "A numeric FOR loop is written FOR i IN 1..10 LOOP (two dots).", line, "PLS")
        next()
        val hi = parseExpr()
        expectWord("LOOP")
        val body = parseStmts(setOf("END")); endLoop()
        return ForNumStmt(label, v, lo, hi, false, body, l)
    }

    private fun parseSelectInto(l: Int): Stmt {
        val toks = collectSql()
        // find INTO at depth 0
        var depth = 0
        var intoIdx = -1
        for ((i, tk) in toks.withIndex()) {
            if (tk.isOp("(")) depth++
            if (tk.isOp(")")) depth--
            if (depth == 0 && tk.isWord("INTO")) { intoIdx = i; break }
        }
        // SELECT … BULK COLLECT INTO collections
        val bulk = intoIdx >= 2 && toks[intoIdx - 1].isWord("COLLECT") && toks[intoIdx - 2].isWord("BULK")
        if (intoIdx < 0) throw OraException(428, "an INTO clause is expected in this SELECT statement",
            "In PL/SQL, a SELECT must put its result somewhere: SELECT col INTO variable FROM …, or use a cursor.", l, "PLS")
        var j = intoIdx + 1
        val targets = ArrayList<NameRef>()
        while (j < toks.size && !toks[j].isWord("FROM")) {
            val tk = toks[j]
            if (tk.isOp(",")) { j++; continue }
            val parts = ArrayList<String>()
            val bind = tk.type == TokType.BIND
            parts += if (bind) tk.text.substring(1).uppercase() else tk.upper
            j++
            while (j + 1 < toks.size && toks[j].isOp(".")) { parts += toks[j + 1].upper; j += 2 }
            targets += NameRef(parts, bind, tk.line)
        }
        val sql = toks.subList(0, if (bulk) intoIdx - 2 else intoIdx) + toks.subList(j, toks.size)
        return SqlStmt(sql, targets, l, bulk)
    }

    // ---------------------------------------------------------------- expressions

    private fun parseArgs(): List<Arg> {
        expectOp("(")
        val out = ArrayList<Arg>()
        if (atOp(")")) { next(); return out }
        while (true) {
            if (cur?.type == TokType.WORD && peek(1)?.isOp("=>") == true) {
                val n = ident(); next()
                out += Arg(n, parseExpr())
            } else out += Arg(null, parseExpr())
            if (atOp(",")) { next(); continue }
            break
        }
        expectOp(")")
        return out
    }

    fun parseExpr(): Expr = parseOr()

    private fun parseOr(): Expr {
        var e = parseAnd()
        while (atWord("OR")) { val l = line; next(); e = Binary("OR", e, parseAnd(), l) }
        return e
    }

    private fun parseAnd(): Expr {
        var e = parseNot()
        while (atWord("AND")) { val l = line; next(); e = Binary("AND", e, parseNot(), l) }
        return e
    }

    private fun parseNot(): Expr {
        if (atWord("NOT")) { val l = line; next(); return Unary("NOT", parseNot(), l) }
        return parseComparison()
    }

    private fun parseComparison(): Expr {
        val e = parseAdditive()
        val l = line
        if (atOp("=", "<>", "!=", "~=", "^=", "<", ">", "<=", ">=")) {
            var op = next().text
            if (op == "~=" || op == "^=") op = "!="
            if (op == "<>") op = "!="
            return Binary(op, e, parseAdditive(), l)
        }
        if (atWord("IS")) {
            next()
            var not = false
            if (atWord("NOT")) { next(); not = true }
            expectWord("NULL")
            return IsNull(e, not, l)
        }
        var not = false
        if (atWord("NOT") && peek(1)?.isWord("LIKE", "BETWEEN", "IN") == true) { next(); not = true }
        if (atWord("LIKE")) {
            next()
            val pat = parseAdditive()
            var esc: Expr? = null
            if (atWord("ESCAPE")) { next(); esc = parseAdditive() }
            return LikeExpr(e, pat, esc, not, l)
        }
        if (atWord("BETWEEN")) {
            next()
            val lo = parseAdditive(); expectWord("AND"); val hi = parseAdditive()
            return Between(e, lo, hi, not, l)
        }
        if (atWord("IN")) {
            next(); expectOp("(")
            val list = ArrayList<Expr>()
            list += parseExpr()
            while (atOp(",")) { next(); list += parseExpr() }
            expectOp(")")
            return InList(e, list, not, l)
        }
        return e
    }

    private fun parseAdditive(): Expr {
        var e = parseMultiplicative()
        while (atOp("+", "-", "||")) { val l = line; val op = next().text; e = Binary(op, e, parseMultiplicative(), l) }
        return e
    }

    private fun parseMultiplicative(): Expr {
        var e = parseUnary()
        while (atOp("*", "/") || atWord("MOD")) { val l = line; val op = next().upper; e = Binary(op, e, parseUnary(), l) }
        return e
    }

    private fun parseUnary(): Expr {
        if (atOp("-", "+")) { val l = line; val op = next().text; return Unary(op, parseUnary(), l) }
        return parsePower()
    }

    private fun parsePower(): Expr {
        val e = parsePrimary()
        if (atOp("**")) { val l = line; next(); return Binary("**", e, parseUnary(), l) }
        return e
    }

    private fun parsePrimary(): Expr {
        val c = cur ?: throw err("end of input", "an expression")
        val l = c.line
        when (c.type) {
            TokType.NUMBER -> { next(); return Lit(c.text.toDouble(), l) }
            TokType.STRING -> { next(); val s = Lexer.unquote(c.text); return Lit(if (s.isEmpty()) null else s, l) }
            TokType.BIND -> {
                next()
                val parts = arrayListOf(c.text.substring(1).uppercase())
                while (atOp(".")) { next(); parts += ident() }
                return NameRef(parts, true, l)
            }
            TokType.QIDENT -> { next(); return NameRef(listOf(c.text.trim('"').uppercase()), false, l) }
            else -> {}
        }
        if (c.isOp("(")) {
            next()
            val e = parseExpr()
            expectOp(")")
            return e
        }
        if (c.type != TokType.WORD) throw err(c.text, "an expression")
        when (c.upper) {
            "NULL" -> { next(); return Lit(null, l) }
            "TRUE" -> { next(); return Lit(true, l) }
            "FALSE" -> { next(); return Lit(false, l) }
            "CASE" -> return parseCaseExpr()
            "DATE" -> if (peek(1)?.type == TokType.STRING) {
                next()
                val s = Lexer.unquote(next().text)
                return Lit(OraDate.parseIso(s) ?: throw OraException(1861, "literal does not match format string", line = l), l)
            }
            "SQL" -> if (peek(1)?.isOp("%") == true) {
                next(); next()
                return AttrExpr("SQL", ident(), l)
            }
        }
        val parts = ArrayList<String>()
        parts += ident()
        while (atOp(".")) { next(); parts += ident() }
        if (atOp("%")) {
            next()
            val attr = ident()
            return AttrExpr(parts.joinToString("."), attr, l)
        }
        if (atOp("(")) {
            val args = parseArgs()
            var e: Expr = CallExpr(parts, args, l)
            // v(i).field, f(x).attribute, v(i).method(…)
            while (atOp(".") && peek(1)?.type == TokType.WORD) {
                next()
                val name = ident()
                e = Member(e, name, if (atOp("(")) parseArgs() else null, l)
            }
            return e
        }
        return NameRef(parts, false, l)
    }

    private fun parseCaseExpr(): Expr {
        val l = line
        expectWord("CASE")
        val subject = if (atWord("WHEN")) null else parseExpr()
        val whens = ArrayList<Pair<Expr, Expr>>()
        while (atWord("WHEN")) {
            next()
            val w = parseExpr(); expectWord("THEN")
            whens += w to parseExpr()
        }
        var els: Expr? = null
        if (atWord("ELSE")) { next(); els = parseExpr() }
        expectWord("END")
        return CaseExpr(subject, whens, els, l)
    }

    companion object {
        /** Parses a standalone expression (used for function calls found inside SQL). */
        fun expression(toks: List<Tok>): Expr {
            val src = toks.joinToString(" ") { it.text }
            val p = Parser(src)
            val e = p.parseExpr()
            if (p.cur != null) throw p.err(p.cur!!.text, "end of expression")
            return e
        }
    }
}
