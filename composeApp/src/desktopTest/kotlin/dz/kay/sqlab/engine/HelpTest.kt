package dz.kay.sqlab.engine

import dz.kay.sqlab.app.Samples
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** HELP in a script, and what it promises actually runs. */
class HelpTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-help", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        assertTrue(s.run(Samples.sampleDatabase).errorLines.isEmpty())
        s.commit()
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    @Test fun helpListsTopicsAndFindsWords() {
        val all = s.run("help").grids.single()
        assertTrue(all.rows.size > 50)
        assertEquals(listOf("Topic", "Command", "What it does", "Example"), all.columns)
        assertTrue(s.run("HELP PLSQL").grids.single().rows.all { it[0] == "PL/SQL" })
        assertTrue(s.run("HELP NVL").grids.single().rows.any { it[1] == "NULL" })
        assertTrue(s.run("help trigger").grids.single().rows.any { it[1].toString().contains("TRIGGER") })
        val none = s.run("HELP xyz")
        assertTrue(none.grids.isEmpty() && none.log.any { it.text.startsWith("SP2-0172") })
        // a HELP line doesn't swallow the statement after it
        val r = s.run("HELP DDL\nSELECT COUNT(*) FROM client;")
        assertEquals(2, r.grids.size)
        Lang.french = true
        assertEquals("Thème", s.run("HELP").grids.single().columns[0])
        Lang.french = false
    }

    @Test fun whatHelpPromisesRuns() {
        val r = s.run("""
            SELECT c.nom, o.num_cmd FROM client c LEFT JOIN commande o ON o.num_cli = c.num_cli;
            SELECT * FROM client NATURAL JOIN commande;
            SELECT nom FROM client c FULL JOIN commande o USING (num_cli);
            SELECT ville FROM client MINUS SELECT 'Alger' FROM dual;
            SELECT EXTRACT(YEAR FROM date_cmd) FROM commande;
            SELECT LISTAGG(nom, ', ') WITHIN GROUP (ORDER BY nom) FROM client;
            SELECT * FROM article ORDER BY prix DESC NULLS LAST FETCH FIRST 3 ROWS ONLY;
            ALTER TABLE client ADD (email VARCHAR2(50));
            ALTER TABLE client ADD CONSTRAINT ck_email CHECK (email LIKE '%@%');
            ALTER TABLE client DROP CONSTRAINT ck_email;
            ALTER TABLE client RENAME COLUMN email TO mail;
            ALTER TABLE client DROP COLUMN mail;
            CREATE TABLE t (id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY, x VARCHAR2(10));
            CREATE OR REPLACE TRIGGER trg BEFORE INSERT ON t FOR EACH ROW WHEN (NEW.x IS NOT NULL)
            BEGIN
              :NEW.x := UPPER(:NEW.x);
            END;
            /
            INSERT INTO t (x) VALUES ('abc');
            DECLARE
              c CONSTANT NUMBER := 2;
              i NUMBER := 0;
            BEGIN
              LOOP i := i + 1; EXIT WHEN i >= c; END LOOP;
              EXECUTE IMMEDIATE 'DELETE FROM t WHERE 1 = 0';
            END;
            /
            EXEC DBMS_OUTPUT.PUT_LINE('ok')
            SELECT sequence_name FROM user_sequences;
        """.trimIndent())
        assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString("\n") { it.text })
    }
}
