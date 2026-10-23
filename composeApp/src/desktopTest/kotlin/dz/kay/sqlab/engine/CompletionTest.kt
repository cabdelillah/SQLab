package dz.kay.sqlab.engine

import dz.kay.sqlab.app.Samples
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What autocomplete offers depends on where the cursor is, like SQL Developer. `|` marks the cursor. */
class CompletionTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-compl", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        assertTrue(s.run(Samples.sampleDatabase).errorLines.isEmpty())
        s.run("CREATE SEQUENCE seq_cli START WITH 100;")
        s.commit()
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun suggest(withCursor: String): List<Suggestion> {
        val at = withCursor.indexOf('|')
        return Completion(s).suggest(withCursor.removeRange(at, at + 1), at).second
    }
    private fun labels(t: String) = suggest(t).map { it.label }

    @Test fun tablesAfterFromJoinIntoUpdate() {
        // only tables fit after FROM: no keywords padding the list
        assertEquals(listOf("client"), labels("SELECT * FROM cl|"))
        assertEquals("commande", labels("SELECT * FROM client c JOIN com|").first())
        assertEquals("article", labels("INSERT INTO ar|").first())
        assertEquals("ligne_cmd", labels("UPDATE li|").first())
        // after a comma in FROM: another table
        assertEquals("commande", labels("SELECT * FROM client c, co|").first())
    }

    @Test fun columnsOfTheStatementsTables() {
        // in the table's own column order
        val s1 = suggest("SELECT n| FROM client")
        assertEquals(listOf("num_cli", "nom"), s1.take(2).map { it.label })
        assertEquals("column", s1.first().kind)
        assertEquals("CLIENT", s1.first().detail)
        // only the tables of the statement: no article columns here
        assertTrue(labels("SELECT * FROM client WHERE d|").none { it == "designation" })
        assertEquals("ville", labels("SELECT * FROM client WHERE vi|").first())
        assertEquals("ville", labels("UPDATE client SET vi|").first())
        assertEquals("prix", labels("SELECT * FROM article ORDER BY pr|").first())
        // SELECT before FROM: every table's columns, with their table
        assertTrue(suggest("SELECT desi|").any { it.label == "designation" && it.detail == "ARTICLE" })
        // part of a long name
        assertTrue("date_cmd" in labels("SELECT cmd| FROM commande"))
    }

    @Test fun afterAQualifier() {
        assertEquals(listOf("num_cli", "nom", "prenom", "ville"), labels("SELECT c.| FROM client c"))
        assertEquals(listOf("num_cmd", "date_cmd", "num_cli"), labels("SELECT * FROM client c, commande o WHERE o.|"))
        assertEquals(listOf("designation"), labels("SELECT article.d| FROM article"))
        assertEquals(listOf("NEXTVAL", "CURRVAL"), labels("INSERT INTO client VALUES (seq_cli.|"))
        assertEquals(listOf("PUT_LINE", "PUT", "NEW_LINE"), labels("BEGIN DBMS_OUTPUT.|"))
    }

    @Test fun insertColumnList() {
        assertEquals("nom", labels("INSERT INTO client (num_cli, n|").first())
    }

    @Test fun afterATableItsClauses() {
        assertEquals("WHERE", labels("SELECT * FROM client W|").first())
        assertEquals("WHERE", labels("SELECT * FROM client c W|").first())
    }

    @Test fun typesWhereATypeGoes() {
        assertEquals("NUMBER", labels("CREATE TABLE t (id NU|").first())
        assertEquals("VARCHAR2", labels("CREATE TABLE t (id NUMBER, nom VA|").first())
        assertEquals("NUMBER", labels("DECLARE\n  v_total NU|").first())
    }

    @Test fun statementsAndCase() {
        assertEquals("SELECT", labels("SEL|").first())
        assertEquals("select", suggest("sel|").first().insert)
        assertEquals("DECLARE", labels("COMMIT;\nDEC|").first())
        assertTrue("TABLE" in labels("CREATE TA|"))
        // a function comes with its parenthesis
        assertEquals("NVL(", suggest("SELECT NV| FROM client").first { it.label == "NVL" }.insert)
    }

    @Test fun plsqlRecordsVariablesAndAttributes() {
        val loop = "DECLARE\n  CURSOR c IS SELECT nom, ville FROM client;\nBEGIN\n  FOR r IN c LOOP\n    DBMS_OUTPUT.PUT_LINE(r.|"
        assertEquals(listOf("nom", "ville"), labels(loop))
        assertEquals(listOf("num_cli", "nom", "prenom", "ville"), labels("DECLARE\n  v client%ROWTYPE;\nBEGIN\n  v.|"))
        assertEquals(listOf("num_cmd", "date_cmd", "num_cli"), labels("BEGIN FOR r IN (SELECT * FROM commande) LOOP r.|"))
        assertEquals(listOf("NOTFOUND"), labels("DECLARE CURSOR c IS SELECT * FROM client; BEGIN OPEN c; IF c%NO|"))
        assertEquals("v_total", labels("DECLARE\n  v_total NUMBER := 0;\nBEGIN\n  v_t|").first())
        val trg = "CREATE OR REPLACE TRIGGER t BEFORE INSERT ON client FOR EACH ROW\nBEGIN\n  :NEW.|"
        assertEquals(listOf("num_cli", "nom", "prenom", "ville"), labels(trg))
    }
}
