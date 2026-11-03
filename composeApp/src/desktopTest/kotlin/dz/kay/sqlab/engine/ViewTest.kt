package dz.kay.sqlab.engine

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Views: column lists, WITH CHECK OPTION / READ ONLY, and INSERT / UPDATE / DELETE through a view. */
class ViewTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-view", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        ok("""
            CREATE TABLE emp (empno NUMBER PRIMARY KEY, ename VARCHAR2(10), sal NUMBER(7,2), deptno NUMBER(2));
            INSERT INTO emp VALUES (1, 'ALI', 1200, 10);
            INSERT INTO emp VALUES (2, 'SARA', 900, 20);
            INSERT INTO emp VALUES (3, 'OMAR', 2000, 10);
            COMMIT;
        """.trimIndent())
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun ok(sql: String): RunResult = s.run(sql).also { r ->
        assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text })
    }
    private fun rows(sql: String) = ok(sql).grids.single().rows.map { r -> r.map { it?.toString() } }
    private fun messages(sql: String) = ok(sql).log.map { it.text }
    private fun oraCode(sql: String): String? = s.run(sql).log.firstOrNull { it.kind == LogKind.ERROR }
        ?.text?.let { Regex("ORA-\\d{5}").find(it)?.value }

    @Test fun columnListRenamesTheColumns() {
        ok("CREATE VIEW v_sal (nom, salaire) AS SELECT ename, sal FROM emp;")
        assertEquals(listOf(listOf("ALI", "1200")), rows("SELECT nom, salaire FROM v_sal WHERE nom = 'ALI';"))
        assertEquals(listOf("NOM", "SALAIRE"), rows("DESC v_sal").map { it[0] })
        assertEquals("ORA-01730", oraCode("CREATE VIEW v_bad (a) AS SELECT ename, sal FROM emp;"))
    }

    @Test fun dmlThroughASimpleView() {
        ok("CREATE VIEW v10 (num, nom, salaire) AS SELECT empno, ename, sal FROM emp WHERE deptno = 10;")
        assertTrue("1 row inserted." in messages("INSERT INTO v10 (num, nom) VALUES (4, 'NADIA');"))
        assertEquals(listOf(listOf("NADIA", null, null)), rows("SELECT ename, sal, deptno FROM emp WHERE empno = 4;"))
        // only the view's rows change, and SET can read the view's own columns
        assertTrue("2 rows updated." in messages("UPDATE v10 x SET x.salaire = x.salaire + 100 WHERE x.salaire IS NOT NULL;"))
        assertEquals(listOf(listOf("1", "1300"), listOf("2", "900"), listOf("3", "2100")), rows("SELECT empno, sal FROM emp WHERE empno < 4 ORDER BY empno;"))
        assertTrue("1 row deleted." in messages("DELETE FROM v10 WHERE nom = 'OMAR';"))
        assertEquals(listOf(listOf("1"), listOf("2"), listOf("4")), rows("SELECT empno FROM emp ORDER BY empno;"))
        // a view with SELECT * and a table alias
        ok("CREATE VIEW v_all AS SELECT e.* FROM emp e;")
        assertTrue("1 row inserted." in messages("INSERT INTO v_all VALUES (5, 'KARIM', 1500, 20);"))
        ok("ROLLBACK;")
        assertEquals(listOf(listOf("3")), rows("SELECT COUNT(*) FROM emp;"))
    }

    @Test fun checkOptionAndReadOnly() {
        ok("CREATE VIEW v_d10 AS SELECT * FROM emp WHERE deptno = 10 WITH CHECK OPTION;")
        assertEquals("ORA-01402", oraCode("INSERT INTO v_d10 VALUES (9, 'X', 100, 20);"))
        assertEquals("ORA-01402", oraCode("UPDATE v_d10 SET deptno = 20 WHERE empno = 1;"))
        ok("INSERT INTO v_d10 VALUES (9, 'X', 100, 10);")
        ok("UPDATE v_d10 SET sal = 1250 WHERE empno = 1;")
        assertEquals(listOf(listOf("1", "1250", "10"), listOf("9", "100", "10")), rows("SELECT empno, sal, deptno FROM emp WHERE empno IN (1, 9) ORDER BY empno;"))
        // the temporary check trigger is gone: the table itself accepts any department
        ok("UPDATE emp SET deptno = 20 WHERE empno = 9;")

        ok("CREATE VIEW v_ro AS SELECT ename FROM emp WITH READ ONLY;")
        assertEquals(listOf(listOf("3")), rows("SELECT COUNT(*) FROM v_ro WHERE ename <> 'X';"))
        assertEquals("ORA-42399", oraCode("DELETE FROM v_ro;"))
    }

    @Test fun viewsOracleWontChange() {
        ok("CREATE TABLE dept (deptno NUMBER(2) PRIMARY KEY, dname VARCHAR2(14));")
        ok("CREATE VIEW v_grp AS SELECT deptno, COUNT(*) n FROM emp GROUP BY deptno;")
        ok("CREATE VIEW v_dist AS SELECT DISTINCT deptno FROM emp;")
        ok("CREATE VIEW v_join AS SELECT e.ename, d.dname FROM emp e, dept d WHERE e.deptno = d.deptno;")
        ok("CREATE VIEW v_calc AS SELECT empno, sal * 12 annuel FROM emp;")
        assertEquals("ORA-01732", oraCode("DELETE FROM v_grp;"))
        assertEquals("ORA-01732", oraCode("UPDATE v_dist SET deptno = 30;"))
        assertEquals("ORA-01779", oraCode("UPDATE v_join SET ename = 'Z';"))
        assertEquals("ORA-01733", oraCode("UPDATE v_calc SET annuel = 0;"))
        assertEquals(listOf(listOf("3")), rows("SELECT COUNT(*) FROM emp;"))
    }

    @Test fun baseTableTriggersStillFire() {
        ok("""
            CREATE OR REPLACE TRIGGER trg_sal BEFORE INSERT OR UPDATE OF sal ON emp FOR EACH ROW
            BEGIN
              :NEW.sal := ABS(:NEW.sal);
            END;
            /
        """.trimIndent())
        ok("CREATE VIEW v_s AS SELECT empno, sal FROM emp;")
        ok("UPDATE v_s SET sal = -500 WHERE empno = 2;")
        assertEquals(listOf(listOf("500")), rows("SELECT sal FROM emp WHERE empno = 2;"))
    }

    @Test fun exportKeepsTheViewOptions() {
        ok("CREATE VIEW v_d10 (num, nom) AS SELECT empno, ename FROM emp WHERE deptno = 10 WITH CHECK OPTION;")
        val script = ScriptExport.export(s, "t")
        assertTrue("WITH CHECK OPTION" in script, script)
    }
}
