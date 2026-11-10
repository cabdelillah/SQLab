package dz.kay.sqlab.engine

import dz.kay.sqlab.app.Samples
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Behaviour students rely on: Oracle rules, error codes, transactions, PL/SQL, and the
 * study tools (Explain, normal forms, MCD/MLD, script export). Each test gets a fresh copy
 * of the sample database "commandes". Expected counts were checked with plain sqlite3.
 */
class EngineTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-test", ".db")
        file.delete()
        s = Session(BundledConnection(file.path))
        val r = s.run(Samples.sampleDatabase)
        assertTrue(r.errorLines.isEmpty(), "sample database: " + r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text })
        s.commit()
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun rows(sql: String): List<List<Any?>> {
        val r = s.run(sql)
        assertTrue(r.errorLines.isEmpty(), "$sql\n" + r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text + " " + it.hint })
        return r.grids.single().rows
    }
    private fun one(sql: String): Any? = rows(sql).single().single()
    private fun count(sql: String) = (one(sql) as Number).toInt()

    /** The ORA code a statement fails with, or null if it runs. */
    private fun oraCode(sql: String): String? = s.run(sql).log.firstOrNull { it.kind == LogKind.ERROR }
        ?.text?.let { Regex("(ORA|PLS)-\\d{5}").find(it)?.value }

    private fun output(sql: String) = s.run(sql).log.filter { it.kind == LogKind.OUTPUT }.map { it.text }

    // ------------------------------------------------------------------ sample data

    @Test fun sampleDatabaseHasTheExerciseTables() {
        assertEquals(10, count("SELECT COUNT(*) FROM client"))
        assertEquals(9, count("SELECT COUNT(*) FROM article"))
        assertEquals(11, count("SELECT COUNT(*) FROM commande"))
        assertEquals(23, count("SELECT COUNT(*) FROM ligne_cmd"))
    }

    @Test fun revisionSheetQuestionsGiveTheRightAnswers() {
        assertEquals(3, count("SELECT COUNT(*) FROM client WHERE ville = 'Saida'"))
        assertEquals(3, count("SELECT COUNT(*) FROM client WHERE nom LIKE 'B%'"))
        assertEquals(listOf("Bouzid", "Haddad"), rows("SELECT nom FROM client WHERE num_cli IN (3, 5) ORDER BY nom").map { it[0] })
        assertEquals(2, count("SELECT COUNT(*) FROM client c WHERE NOT EXISTS (SELECT 1 FROM commande o WHERE o.num_cli = c.num_cli)"))
        assertEquals(2, count("SELECT COUNT(*) FROM (SELECT num_cli FROM client MINUS SELECT num_cli FROM commande)"))
        assertEquals(69100L, (one("SELECT SUM(l.qte * a.prix) FROM ligne_cmd l JOIN article a ON a.num_art = l.num_art WHERE l.num_cmd = 7") as Number).toLong())
        assertEquals(3, count("SELECT COUNT(DISTINCT num_cli) FROM commande NATURAL JOIN ligne_cmd NATURAL JOIN article WHERE designation = 'Imprimante'"))
        assertEquals("PC portable", one("SELECT designation FROM article ORDER BY prix DESC FETCH FIRST 1 ROWS ONLY"))
        assertEquals(6, count("SELECT COUNT(*) FROM client NATURAL JOIN commande NATURAL JOIN ligne_cmd NATURAL JOIN article WHERE designation = 'Souris'"))
    }

    @Test fun everyRevisionQuestionIsInTheSheet() {
        val numbers = Regex("^-- (\\d\\d)\\)", RegexOption.MULTILINE).findAll(Samples.revisionSheet).map { it.groupValues[1].toInt() }.toList()
        assertEquals((1..41).toList(), numbers)
    }

    // ------------------------------------------------------------------ Oracle rules on SQLite

    @Test fun emptyStringIsNull() {
        assertEquals(1, count("SELECT COUNT(*) FROM dual WHERE '' IS NULL"))
    }

    @Test fun divisionIsDecimal() {
        assertEquals(3.5, (one("SELECT 7/2 FROM dual") as Number).toDouble())
    }

    @Test fun likeIsCaseSensitive() {
        assertEquals(0, count("SELECT COUNT(*) FROM client WHERE ville LIKE 'saida'"))
        assertEquals(3, count("SELECT COUNT(*) FROM client WHERE ville LIKE 'Saida'"))
    }

    @Test fun oracleFunctionsWork() {
        assertEquals("aucune", one("SELECT NVL(NULL, 'aucune') FROM dual"))
        assertEquals("deux", one("SELECT DECODE(2, 1, 'un', 2, 'deux', 'autre') FROM dual"))
        assertEquals("05/10/2026", one("SELECT TO_CHAR(DATE '2026-10-05', 'DD/MM/YYYY') FROM dual"))
        assertEquals("ORACLE", one("SELECT UPPER('oracle') FROM dual"))
    }

    @Test fun sequencesCountUp() {
        s.run("CREATE SEQUENCE seq_test START WITH 10 INCREMENT BY 5")
        assertEquals(10L, (one("SELECT seq_test.NEXTVAL FROM dual") as Number).toLong())
        assertEquals(15L, (one("SELECT seq_test.NEXTVAL FROM dual") as Number).toLong())
        assertEquals(15L, (one("SELECT seq_test.CURRVAL FROM dual") as Number).toLong())
    }

    @Test fun lengthLimitsAreEnforced() {
        s.run("CREATE TABLE t_len (code VARCHAR2(3))")
        assertNotNull(oraCode("INSERT INTO t_len VALUES ('ABCD')"))
        assertNull(oraCode("INSERT INTO t_len VALUES ('ABC')"))
    }

    // ------------------------------------------------------------------ error codes

    @Test fun errorsUseOracleCodes() {
        assertEquals("ORA-00942", oraCode("SELECT * FROM n_existe_pas"))
        assertEquals("ORA-00001", oraCode("INSERT INTO client VALUES (1, 'X', 'Y', 'Oran')"))
        assertEquals("ORA-02291", oraCode("INSERT INTO commande VALUES (99, SYSDATE, 999)"))
        assertEquals("ORA-00933", oraCode("SELECT * FROM client LIMIT 3"))
        assertEquals("ORA-00904", oraCode("SELECT IFNULL(ville, 'x') FROM client"))
    }

    @Test fun joinWithoutConditionFailsAndNamesTheTypo() {
        val r = s.run("SELECT * FROM client naural join commande")
        val e = r.log.first { it.kind == LogKind.ERROR }
        assertTrue("ORA-00905" in e.text)
        assertTrue("NATURAL JOIN" in e.hint, e.hint)
    }

    @Test fun naturalJoinWithoutSharedColumnWarnsAndNamesTheBridge() {
        val r = s.run("SELECT * FROM client NATURAL JOIN ligne_cmd")
        val w = r.log.first { it.kind == LogKind.WARNING }.text
        assertTrue("cartesian product" in w && "COMMANDE" in w, w)
        assertEquals(230, r.grids.single().totalRows)
    }

    @Test fun validJoinsRaiseNothing() {
        for (q in listOf(
            "SELECT c.nom FROM client c INNER JOIN commande o ON c.num_cli = o.num_cli",
            "SELECT nom FROM client LEFT OUTER JOIN commande USING (num_cli)",
            "SELECT COUNT(*) FROM client CROSS JOIN article",
            "SELECT * FROM client NATURAL JOIN commande",
        )) {
            val r = s.run(q)
            assertTrue(r.log.none { it.kind == LogKind.ERROR || it.kind == LogKind.WARNING }, q + "\n" + r.log.joinToString { it.text })
        }
    }

    @Test fun missingSemicolonIsDetected() {
        val m = ScriptSplitter.missingTerminators("SELECT * FROM client\n\nSELECT * FROM article;")
        assertEquals(1, m.single().line)
        assertEquals(3, m.single().nextLine)
        assertTrue(ScriptSplitter.missingTerminators("SELECT * FROM client;\n\nSELECT * FROM article;").isEmpty())
        assertTrue(ScriptSplitter.missingTerminators("SELECT nom FROM client\nUNION\nSELECT designation FROM article;").isEmpty())
    }

    // ------------------------------------------------------------------ transactions

    @Test fun rollbackUndoesChanges() {
        s.run("INSERT INTO client VALUES (99, 'Test', 'T', 'Oran')")
        assertTrue(s.inTransaction)
        assertEquals(11, count("SELECT COUNT(*) FROM client"))
        s.run("ROLLBACK")
        assertEquals(10, count("SELECT COUNT(*) FROM client"))
    }

    @Test fun rollbackToSavepointKeepsEarlierChanges() {
        s.run("INSERT INTO client VALUES (99, 'Test', 'T', 'Oran')")
        s.run("SAVEPOINT avant")
        s.run("UPDATE client SET ville = 'Alger' WHERE num_cli = 99")
        s.run("ROLLBACK TO SAVEPOINT avant")
        assertEquals("Oran", one("SELECT ville FROM client WHERE num_cli = 99"))
        assertEquals("ORA-01086", oraCode("ROLLBACK TO inconnu"))
    }

    @Test fun ddlCommitsPendingChanges() {
        s.run("INSERT INTO client VALUES (99, 'Test', 'T', 'Oran')")
        s.run("CREATE TABLE t_ddl (x NUMBER)")
        s.run("ROLLBACK")
        assertEquals(1, count("SELECT COUNT(*) FROM client WHERE num_cli = 99"))
    }

    @Test fun uncommittedChangesAreLostOnReopen() {
        s.run("INSERT INTO client VALUES (98, 'Gardé', 'G', 'SBA')")
        s.run("COMMIT")
        s.run("INSERT INTO client VALUES (97, 'Perdu', 'P', 'SBA')")
        s.conn.close()
        s = Session(BundledConnection(file.path))
        assertEquals(listOf(98L), rows("SELECT num_cli FROM client WHERE num_cli IN (97, 98)").map { (it[0] as Number).toLong() })
    }

    // ------------------------------------------------------------------ PL/SQL

    @Test fun blockWithCursorAndOutput() {
        val out = output("""
            SET SERVEROUTPUT ON
            DECLARE
                CURSOR c IS SELECT designation FROM article WHERE prix > 50000 ORDER BY designation;
            BEGIN
                FOR r IN c LOOP
                    DBMS_OUTPUT.PUT_LINE(r.designation);
                END LOOP;
            END;
            /
        """.trimIndent())
        assertEquals(count("SELECT COUNT(*) FROM article WHERE prix > 50000"), out.size)
    }

    @Test fun exceptionsAreCaught() {
        val out = output("""
            SET SERVEROUTPUT ON
            DECLARE v client.nom%TYPE;
            BEGIN
                SELECT nom INTO v FROM client WHERE num_cli = 999;
            EXCEPTION WHEN NO_DATA_FOUND THEN DBMS_OUTPUT.PUT_LINE('absent');
            END;
            /
        """.trimIndent())
        assertEquals(listOf("absent"), out)
    }

    @Test fun functionsAreCallableFromSql() {
        s.run("""
            CREATE OR REPLACE FUNCTION double_de (p NUMBER) RETURN NUMBER IS
            BEGIN RETURN p * 2; END;
            /
        """.trimIndent())
        assertEquals(42L, (one("SELECT double_de(21) FROM dual") as Number).toLong())
    }

    @Test fun triggersCanRefuseRows() {
        s.run("""
            CREATE OR REPLACE TRIGGER trg_qte BEFORE INSERT ON ligne_cmd FOR EACH ROW
            BEGIN
                IF :NEW.qte <= 0 THEN RAISE_APPLICATION_ERROR(-20001, 'quantité invalide'); END IF;
            END;
            /
        """.trimIndent())
        assertEquals("ORA-20001", oraCode("INSERT INTO ligne_cmd VALUES (11, 5, 0)"))
        assertEquals(23, count("SELECT COUNT(*) FROM ligne_cmd"))
    }

    // ------------------------------------------------------------------ Explain

    @Test fun explainFollowsOraclesOrder() {
        val steps = QueryExplainer(s).explain(
            "SELECT ville, COUNT(*) FROM client WHERE nom LIKE 'B%' GROUP BY ville HAVING COUNT(*) >= 1 ORDER BY ville")
        assertEquals(
            listOf(QueryExplainer.Clause.FROM, QueryExplainer.Clause.WHERE, QueryExplainer.Clause.GROUP_BY,
                QueryExplainer.Clause.HAVING, QueryExplainer.Clause.SELECT, QueryExplainer.Clause.ORDER_BY),
            steps.map { it.clause })
        assertEquals(10, steps[0].count)
        assertEquals(3, steps[1].count)
    }

    @Test fun explainCombinesQueriesOneOperatorAtATime() {
        val steps = QueryExplainer(s).explain(
            "SELECT ville FROM client UNION SELECT ville FROM client WHERE 1 = 0 UNION ALL SELECT ville FROM client MINUS SELECT 'nulle part' FROM dual ORDER BY 1")
        assertEquals(listOf(QueryExplainer.Clause.QUERY, QueryExplainer.Clause.QUERY, QueryExplainer.Clause.QUERY, QueryExplainer.Clause.QUERY,
            QueryExplainer.Clause.UNION, QueryExplainer.Clause.UNION_ALL, QueryExplainer.Clause.MINUS, QueryExplainer.Clause.ORDER_BY), steps.map { it.clause })
        val clients = steps[0].count
        val towns = steps[4].count
        assertTrue(towns in 1..clients)
        assertEquals(towns + clients, steps[5].count)
        assertEquals(0, steps[1].count)
        assertTrue(steps.all { it.error == null }, steps.mapNotNull { it.error }.joinToString())
        // a different number of columns fails at the operator, with Oracle's error
        val bad = QueryExplainer(s).explain("SELECT nom, ville FROM client INTERSECT SELECT ville FROM client")
        assertEquals(QueryExplainer.Clause.INTERSECT, bad.last().clause)
        assertTrue("ORA-01789" in (bad.last().error ?: ""), bad.last().error)
    }

    @Test fun explainFlagsCartesianProducts() {
        val steps = QueryExplainer(s).explain("SELECT * FROM client NATURAL JOIN ligne_cmd")
        assertEquals(230, steps[1].count)
        assertNotNull(steps[1].warning)
    }

    @Test fun explainSpeaksFrench() {
        Lang.french = true
        val steps = QueryExplainer(s).explain("SELECT * FROM client")
        assertTrue("lignes" in steps.first().note, steps.first().note)
    }

    // ------------------------------------------------------------------ normal forms

    @Test fun flatCommandeIsOnlyIn1NF() {
        val a = Normalizer.analyse(
            "num_cmd, date_cmd, num_cli, nom_cli, num_art, designation, prix, qte",
            "num_cmd -> date_cmd, num_cli\nnum_cli -> nom_cli\nnum_art -> designation, prix\nnum_cmd, num_art -> qte")
        assertEquals("1NF", a.highestForm)
        assertEquals(listOf(setOf("num_art", "num_cmd")), a.keys)
        assertEquals(4, a.decomposition.size)
    }

    @Test fun transitiveDependencyBreaks3NF() {
        val a = Normalizer.analyse("matricule, nom, num_dep, nom_dep", "matricule -> nom, num_dep\nnum_dep -> nom_dep")
        assertEquals("2NF", a.highestForm)
        assertEquals(setOf("num_dep"), a.thirdNf.single().fd.lhs)
    }

    @Test fun threeNfButNotBcnf() {
        val a = Normalizer.analyse("a, b, c", "a, b -> c\nc -> b")
        assertEquals("3NF", a.highestForm)
        assertEquals(2, a.keys.size)
    }

    // ------------------------------------------------------------------ MCD / MLD

    @Test fun mcdTurnsTheJunctionTableIntoAnAssociation() {
        val mcd = Merise.mcd(s.schema())
        assertEquals(setOf("ARTICLE", "CLIENT", "COMMANDE"), mcd.entities.map { it.name.uppercase() }.toSet())
        val lc = mcd.associations.single { it.defaultName == "ligne_cmd" }
        assertEquals(listOf("qte"), lc.attributes)
        val passer = mcd.associations.single { a -> a.legs.any { it.entity.equals("client", true) } }
        assertEquals("1,1", passer.legs.first { it.entity.equals("commande", true) }.cardinality)
    }

    @Test fun mldMarksKeysAndForeignKeys() {
        val text = Merise.mldText(Merise.mld(s.schema()))
        assertTrue("LIGNE_CMD (#_num_cmd_, #_num_art_, qte)" in text, text)
    }

    // ------------------------------------------------------------------ export

    @Test fun ddlIsWrittenTheOracleWay() {
        val ddl = s.ddlOf("commande")
        assertTrue("NUMBER(5)" in ddl && "DEFAULT SYSDATE" in ddl, ddl)
        assertTrue("datetime" !in ddl && "NUMBER (" !in ddl, ddl)
    }

    @Test fun exportedScriptRebuildsTheSameDatabase() {
        s.run("CREATE VIEW v_oran AS SELECT nom FROM client WHERE ville = 'Oran'")
        s.run("UPDATE commande SET date_cmd = TO_DATE('2026-10-05 14:30', 'YYYY-MM-DD HH24:MI') WHERE num_cmd = 1")
        s.run("COMMIT")
        val script = ScriptExport.export(s, "commandes")
        val copy = File.createTempFile("sqlab-copy", ".db").also { it.delete() }
        val t = Session(BundledConnection(copy.path))
        try {
            val r = t.runUnits(ScriptSplitter.split(script)); t.commit()
            assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text })
            for (q in listOf("SELECT COUNT(*) FROM ligne_cmd", "SELECT COUNT(*) FROM v_oran",
                "SELECT TO_CHAR(date_cmd, 'YYYY-MM-DD HH24:MI') FROM commande WHERE num_cmd = 1")) {
                assertEquals(s.run(q).grids.single().rows, t.run(q).grids.single().rows, q)
            }
        } finally { t.conn.close(); copy.delete() }
    }
}
