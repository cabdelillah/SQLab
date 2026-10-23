package dz.kay.sqlab.engine

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** LISTAGG, users and privileges, FOR UPDATE / WHERE CURRENT OF, and MERGE, as Oracle runs them. */
class OracleFeaturesTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-feat", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        ok("""
            CREATE TABLE emp (id NUMBER(5) PRIMARY KEY, nom VARCHAR2(20), dep NUMBER(3), sal NUMBER(8));
            INSERT INTO emp VALUES (1, 'Ali', 10, 100);
            INSERT INTO emp VALUES (2, 'Bia', 10, 200);
            INSERT INTO emp VALUES (3, 'Cyr', 20, 300);
            CREATE TABLE maj (id NUMBER(5), sal NUMBER(8));
            INSERT INTO maj VALUES (2, 250);
            INSERT INTO maj VALUES (4, 400);
            COMMIT;
        """.trimIndent())
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun ok(script: String): RunResult {
        val r = s.run(script)
        assertTrue(r.errorLines.isEmpty(), script + "\n" + r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text + " // " + it.hint })
        return r
    }
    private fun rows(sql: String) = ok(sql).grids.single().rows
    private fun num(v: Any?) = (v as Number).toInt()
    private fun error(sql: String): String = s.run(sql).log.first { it.kind == LogKind.ERROR }.text

    @Test fun listagg() {
        assertEquals(listOf(listOf<Any?>(10, "Ali, Bia"), listOf<Any?>(20, "Cyr")),
            rows("SELECT dep, LISTAGG(nom, ', ') WITHIN GROUP (ORDER BY nom) FROM emp GROUP BY dep ORDER BY dep").map { listOf(num(it[0]), it[1]) })
        assertEquals("Cyr;Bia;Ali", rows("SELECT LISTAGG(nom, ';') WITHIN GROUP (ORDER BY sal DESC, nom) FROM emp").single().single())
    }

    @Test fun usersAndPrivilegesAreAcceptedWithOraclesAnswers() {
        val r = ok("CREATE USER etudiant IDENTIFIED BY secret;\nGRANT SELECT, INSERT ON emp TO etudiant;\nREVOKE INSERT ON emp FROM etudiant;\nCREATE ROLE lecteur;\nDROP USER etudiant CASCADE;")
        val msgs = r.log.filter { it.kind == LogKind.MESSAGE }.map { it.text }
        assertEquals(listOf("User ETUDIANT created.", "Grant succeeded.", "Revoke succeeded.", "Role LECTEUR created.", "User ETUDIANT dropped."), msgs)
        assertTrue(r.log.any { it.kind == LogKind.INFO && "single user" in it.text })
        assertTrue("ORA-00942" in error("GRANT SELECT ON nulle_part TO etudiant"))
    }

    @Test fun selectForUpdateRunsAndCurrentOfUpdatesTheFetchedRow() {
        assertEquals(3, rows("SELECT * FROM emp FOR UPDATE NOWAIT").size)
        assertEquals(3, rows("SELECT e.id FROM emp e WHERE e.sal > 0 FOR UPDATE OF e.sal").size)
        ok("""
            DECLARE
              CURSOR c IS SELECT id, sal FROM emp WHERE dep = 10 FOR UPDATE OF sal;
            BEGIN
              FOR r IN c LOOP
                UPDATE emp SET sal = r.sal * 2 WHERE CURRENT OF c;
              END LOOP;
            END;
            /
        """.trimIndent())
        assertEquals(listOf(200, 400, 300), rows("SELECT sal FROM emp ORDER BY id").map { num(it[0]) })
        // explicit OPEN/FETCH, and DELETE … CURRENT OF
        ok("""
            DECLARE
              CURSOR c IS SELECT * FROM emp ORDER BY id FOR UPDATE;
              r emp%ROWTYPE;
            BEGIN
              OPEN c;
              FETCH c INTO r;
              DELETE FROM emp WHERE CURRENT OF c;
              CLOSE c;
            END;
            /
        """.trimIndent())
        assertEquals(listOf(2, 3), rows("SELECT id FROM emp ORDER BY id").map { num(it[0]) })
    }

    @Test fun currentOfMisuse() {
        assertTrue("PLS-00404" in error("""
            DECLARE CURSOR c IS SELECT id FROM emp;
            BEGIN FOR r IN c LOOP UPDATE emp SET sal = 0 WHERE CURRENT OF c; END LOOP; END;
            /
        """.trimIndent()))
        assertTrue("ORA-01002" in error("""
            DECLARE CURSOR c IS SELECT id FROM emp FOR UPDATE;
            BEGIN OPEN c; UPDATE emp SET sal = 0 WHERE CURRENT OF c; END;
            /
        """.trimIndent()))
    }

    @Test fun mergeUpdatesMatchedRowsAndInsertsTheOthers() {
        val r = ok("""
            MERGE INTO emp e USING maj m ON (e.id = m.id)
            WHEN MATCHED THEN UPDATE SET e.sal = m.sal
            WHEN NOT MATCHED THEN INSERT (id, nom, dep, sal) VALUES (m.id, 'Nouveau', 30, m.sal);
        """.trimIndent())
        assertTrue(r.log.any { it.text == "2 rows merged." })
        assertEquals(listOf(listOf(1, 100), listOf(2, 250), listOf(3, 300), listOf(4, 400)),
            rows("SELECT id, sal FROM emp ORDER BY id").map { listOf(num(it[0]), num(it[1])) })
        // ROLLBACK undoes it, like any DML
        ok("ROLLBACK;")
        assertEquals(3, rows("SELECT * FROM emp").size)
    }

    @Test fun mergeWithASubqueryWhereAndDeleteWhere() {
        ok("""
            MERGE INTO emp e
            USING (SELECT id, sal + 1 AS sal FROM maj) m
            ON (e.id = m.id)
            WHEN MATCHED THEN UPDATE SET e.sal = m.sal WHERE e.dep = 10 DELETE WHERE e.sal > 250
            WHEN NOT MATCHED THEN INSERT VALUES (m.id, 'X', 40, m.sal) WHERE m.sal < 100;
        """.trimIndent())
        // emp 2 was updated to 251, then deleted by DELETE WHERE; maj 4 is not inserted (WHERE m.sal < 100)
        assertEquals(listOf(1, 3), rows("SELECT id FROM emp ORDER BY id").map { num(it[0]) })
    }

    @Test fun mergeInPlsqlWithVariables() {
        ok("""
            DECLARE v_id NUMBER := 3; v_sal NUMBER := 999;
            BEGIN
              MERGE INTO emp e USING (SELECT v_id AS id, v_sal AS sal FROM dual) m ON (e.id = m.id)
              WHEN MATCHED THEN UPDATE SET e.sal = m.sal;
              DBMS_OUTPUT.PUT_LINE(SQL%ROWCOUNT);
            END;
            /
        """.trimIndent())
        assertEquals(999, num(rows("SELECT sal FROM emp WHERE id = 3").single().single()))
    }

    @Test fun updateAndDeleteWithATableAlias() {
        ok("UPDATE emp e SET e.sal = e.sal + 1 WHERE e.id = 1;\nDELETE FROM emp e WHERE e.id = 3;")
        assertEquals(listOf(listOf(1, 101), listOf(2, 200)), rows("SELECT id, sal FROM emp ORDER BY id").map { listOf(num(it[0]), num(it[1])) })
    }

    @Test fun mergeFiresTriggers() {
        ok("""
            CREATE TABLE journal (id NUMBER, quoi VARCHAR2(10));
            CREATE OR REPLACE TRIGGER trg_emp AFTER INSERT OR UPDATE ON emp FOR EACH ROW
            BEGIN
              IF INSERTING THEN INSERT INTO journal VALUES (:NEW.id, 'insert');
              ELSE INSERT INTO journal VALUES (:NEW.id, 'update');
              END IF;
            END;
            /
            MERGE INTO emp e USING maj m ON (e.id = m.id)
            WHEN MATCHED THEN UPDATE SET e.sal = m.sal
            WHEN NOT MATCHED THEN INSERT (id, nom, dep, sal) VALUES (m.id, 'N', 30, m.sal);
        """.trimIndent())
        assertEquals(listOf(listOf<Any?>(2, "update"), listOf<Any?>(4, "insert")),
            rows("SELECT id, quoi FROM journal ORDER BY id").map { listOf(num(it[0]), it[1]) })
        assertEquals(250, num(rows("SELECT sal FROM emp WHERE id = 2").single().single()))
    }

    @Test fun dateArithmeticLikeOracle() {
        ok("""
            CREATE TABLE pret (id NUMBER, d1 DATE, d2 DATE, n NUMBER);
            INSERT INTO pret VALUES (1, TO_DATE('01/10/2025', 'DD/MM/YYYY'), TO_DATE('15/10/2025', 'DD/MM/YYYY'), 3);
            COMMIT;
        """.trimIndent())
        // date - date: days between
        assertEquals(14, num(rows("SELECT d2 - d1 FROM pret").single().single()))
        assertEquals(14, num(rows("SELECT p.d2 - p.d1 FROM pret p").single().single()))
        assertEquals(1, rows("SELECT * FROM pret WHERE d2 - d1 > 10").size)
        assertEquals(19, num(rows("SELECT TO_DATE('20/10/2025', 'DD/MM/YYYY') - d1 FROM pret").single().single()))
        assertTrue(num(rows("SELECT TRUNC(SYSDATE - d1) FROM pret").single().single()) > 300)
        assertEquals("2025-10-01", rows("SELECT TRUNC(d1) FROM pret").single().single())
        // date ± number: another date
        assertEquals("2025-10-08", rows("SELECT d1 + 7 FROM pret").single().single())
        assertEquals("2025-09-30", rows("SELECT d1 - 1 FROM pret").single().single())
        assertEquals("2025-10-04", rows("SELECT d1 + n FROM pret").single().single())
        assertEquals("2025-10-08", rows("SELECT TO_CHAR(7 + d1, 'YYYY-MM-DD') FROM pret").single().single())
        // numbers stay numbers
        assertEquals(2, num(rows("SELECT n - 1 FROM pret").single().single()))
        assertEquals(1, rows("SELECT * FROM pret WHERE d1 + 14 = d2").size)
    }

    @Test fun rowTriggerMayReadItsTableOnASingleRowInsert() {
        ok("""
            CREATE TABLE pret (adh NUMBER, livre NUMBER);
            CREATE OR REPLACE TRIGGER trg_max BEFORE INSERT ON pret FOR EACH ROW
            DECLARE v NUMBER;
            BEGIN
              SELECT COUNT(*) INTO v FROM pret WHERE adh = :NEW.adh;
              IF v >= 2 THEN RAISE_APPLICATION_ERROR(-20002, 'max 2'); END IF;
            END;
            /
            INSERT INTO pret VALUES (1, 10);
            INSERT INTO pret VALUES (1, 11);
        """.trimIndent())
        assertTrue("ORA-20002" in error("INSERT INTO pret VALUES (1, 12)"))
        // INSERT … SELECT still makes the table mutating, as in Oracle
        assertTrue("ORA-04091" in error("INSERT INTO pret SELECT 2, 13 FROM dual"))
    }

    @Test fun postgresSerialPointsToIdentity() {
        val r = s.run("CREATE TABLE users (id serial PRIMARY KEY, nom VARCHAR2(20));")
        val e = r.log.first { it.kind == LogKind.ERROR }
        assertTrue("ORA-00902" in e.text && "GENERATED ALWAYS AS IDENTITY" in e.hint, e.hint)
    }

    @Test fun mergeErrorsLikeOracle() {
        ok("INSERT INTO maj VALUES (2, 260);")
        assertTrue("ORA-30926" in error("MERGE INTO emp e USING maj m ON (e.id = m.id) WHEN MATCHED THEN UPDATE SET e.sal = m.sal"))
        assertTrue("ORA-38104" in error("MERGE INTO emp e USING maj m ON (e.id = m.id) WHEN MATCHED THEN UPDATE SET e.id = m.id"))
    }
}
