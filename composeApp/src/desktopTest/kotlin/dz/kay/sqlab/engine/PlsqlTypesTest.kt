package dz.kay.sqlab.engine

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** PL/SQL records, collections, BULK COLLECT, FORALL and packages. */
class PlsqlTypesTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-pltypes", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        ok("""
            CREATE TABLE emp (empno NUMBER(4) PRIMARY KEY, ename VARCHAR2(10), mgr NUMBER(4), sal NUMBER(7,2));
            INSERT INTO emp VALUES (7839, 'KING', NULL, 5000);
            INSERT INTO emp VALUES (7698, 'BLAKE', 7839, 2850);
            INSERT INTO emp VALUES (7566, 'JONES', 7839, 2975);
            INSERT INTO emp VALUES (7788, 'SCOTT', 7566, 3000);
            INSERT INTO emp VALUES (7499, 'ALLEN', 7698, 1600);
            INSERT INTO emp VALUES (7876, 'ADAMS', 7788, 1100);
            SET SERVEROUTPUT ON
        """.trimIndent())
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun ok(sql: String): RunResult = s.run(sql).also { r ->
        assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text + " " + it.hint })
    }
    private fun rows(sql: String) = ok(sql).grids.single().rows.map { r -> r.map { it?.toString() } }
    private fun error(sql: String) = s.run(sql).log.first { it.kind == LogKind.ERROR }.text
    private fun output(sql: String) = ok(sql).log.filter { it.kind == LogKind.OUTPUT }.map { it.text }

    @Test fun records() {
        assertEquals(listOf("Ali 100 Nora", "KING 5000", "Saida"), output("""
            DECLARE
              TYPE t_adr IS RECORD (ville VARCHAR2(20), cp NUMBER);
              TYPE t_emp IS RECORD (nom VARCHAR2(20), sal NUMBER := 100, adr t_adr);
              e t_emp;
              e2 t_emp;
            BEGIN
              e.nom := 'Ali';
              e2 := e;
              e2.nom := 'Nora';
              DBMS_OUTPUT.PUT_LINE(e.nom || ' ' || e.sal || ' ' || e2.nom);
              e.adr.ville := 'Saida';
              SELECT ename, sal INTO e.nom, e.sal FROM emp WHERE empno = 7839;
              DBMS_OUTPUT.PUT_LINE(e.nom || ' ' || e.sal);
              DBMS_OUTPUT.PUT_LINE(e.adr.ville);
            END;
            /
        """.trimIndent()))
        assertTrue("PLS-00302" in error("DECLARE\n  TYPE t IS RECORD (a NUMBER);\n  r t;\nBEGIN\n  r.b := 1;\nEND;\n/"))
    }

    @Test fun collections() {
        assertEquals(listOf("3 ac", "2 1 3 non", "3 25.5", "ali=12", "bob=5", "zoe=9", "X 2"), output("""
            DECLARE
              TYPE t_noms IS TABLE OF VARCHAR2(20);
              TYPE t_notes IS VARRAY(3) OF NUMBER;
              TYPE t_idx IS TABLE OF NUMBER INDEX BY VARCHAR2(10);
              TYPE t_rows IS TABLE OF emp%ROWTYPE INDEX BY PLS_INTEGER;
              noms t_noms := t_noms('a', 'b');
              notes t_notes := t_notes();
              par_nom t_idx;
              lignes t_rows;
              k VARCHAR2(10);
            BEGIN
              noms.EXTEND;
              noms(3) := 'c';
              DBMS_OUTPUT.PUT_LINE(noms.COUNT || ' ' || noms(1) || noms(noms.LAST));
              noms.DELETE(2);
              DBMS_OUTPUT.PUT_LINE(noms.COUNT || ' ' || noms.FIRST || ' ' || noms.NEXT(1) || ' ' || CASE WHEN noms.EXISTS(2) THEN 'oui' ELSE 'non' END);
              notes.EXTEND(2);
              notes(1) := 10;
              notes(2) := 15.5;
              DBMS_OUTPUT.PUT_LINE(notes.LIMIT || ' ' || (notes(1) + notes(2)));
              par_nom('zoe') := 9;
              par_nom('ali') := 12;
              par_nom('bob') := 5;
              k := par_nom.FIRST;
              WHILE k IS NOT NULL LOOP
                DBMS_OUTPUT.PUT_LINE(k || '=' || par_nom(k));
                k := par_nom.NEXT(k);
              END LOOP;
              lignes(5).ename := 'X';
              lignes(9).ename := 'Y';
              DBMS_OUTPUT.PUT_LINE(lignes(5).ename || ' ' || lignes.COUNT);
            END;
            /
        """.trimIndent()))
        val head = "DECLARE\n  TYPE t_noms IS TABLE OF VARCHAR2(20);\n  TYPE t_notes IS VARRAY(2) OF NUMBER;\n  TYPE t_idx IS TABLE OF NUMBER INDEX BY PLS_INTEGER;\n  vide t_noms;\n  noms t_noms := t_noms('a');\n  notes t_notes := t_notes(1);\n  idx t_idx;\n  x VARCHAR2(20);\nBEGIN\n"
        assertTrue("ORA-06531" in error(head + "  vide(1) := 'x';\nEND;\n/"))
        assertTrue("ORA-06531" in error(head + "  x := vide.COUNT;\nEND;\n/"))
        assertTrue("ORA-06533" in error(head + "  x := noms(9);\nEND;\n/"))
        assertTrue("ORA-06533" in error(head + "  noms(2) := 'b';\nEND;\n/"))
        assertTrue("ORA-06532" in error(head + "  notes.EXTEND(5);\nEND;\n/"))
        assertTrue("ORA-01403" in error(head + "  x := idx(3);\nEND;\n/"))
        assertTrue("PLS-00201" in error(head + "  nulle_part(1) := 'x';\nEND;\n/"))
    }

    @Test fun bulkCollectAndForall() {
        assertEquals(listOf("3 JONES SCOTT", "6 KING 1100", "4", "2", "2", "0"), output("""
            DECLARE
              TYPE t_noms IS TABLE OF emp.ename%TYPE;
              TYPE t_emps IS TABLE OF emp%ROWTYPE;
              noms t_noms;
              tous t_emps;
              CURSOR c IS SELECT ename FROM emp ORDER BY empno;
            BEGIN
              SELECT ename BULK COLLECT INTO noms FROM emp WHERE sal > 2900 ORDER BY ename;
              DBMS_OUTPUT.PUT_LINE(noms.COUNT || ' ' || noms(1) || ' ' || noms(noms.LAST));
              SELECT * BULK COLLECT INTO tous FROM emp ORDER BY sal DESC;
              DBMS_OUTPUT.PUT_LINE(tous.COUNT || ' ' || tous(1).ename || ' ' || tous(tous.LAST).sal);
              OPEN c;
              LOOP
                FETCH c BULK COLLECT INTO noms LIMIT 4;
                EXIT WHEN noms.COUNT = 0;
                DBMS_OUTPUT.PUT_LINE(noms.COUNT);
                EXIT WHEN c%NOTFOUND;
              END LOOP;
              CLOSE c;
              FORALL i IN 1 .. noms.COUNT
                UPDATE emp SET sal = sal + 1 WHERE ename = noms(i);
              DBMS_OUTPUT.PUT_LINE(SQL%ROWCOUNT);
              SELECT ename BULK COLLECT INTO noms FROM emp WHERE 1 = 0;
              DBMS_OUTPUT.PUT_LINE(noms.COUNT);
            END;
            /
        """.trimIndent()))
        // the last batch fetched was KING and ADAMS
        assertEquals(listOf(listOf("1101"), listOf("5001")), rows("SELECT sal FROM emp WHERE empno IN (7839, 7876) ORDER BY 1;"))
        assertTrue("PLS-00497" in error("DECLARE\n  n VARCHAR2(10);\nBEGIN\n  SELECT ename BULK COLLECT INTO n FROM emp;\nEND;\n/"))
    }

    @Test fun typesMadeWithCreateTypeInPlsql() {
        assertEquals(listOf("33", "3", "Oran"), output("""
            CREATE TYPE tels_t AS VARRAY(3) OF VARCHAR2(15);
            CREATE TYPE adresse_t AS OBJECT (rue VARCHAR2(40), ville VARCHAR2(30));
            CREATE TABLE client (id NUMBER, adr adresse_t, tels tels_t);
            DECLARE
              t tels_t := tels_t('1', '2');
              a adresse_t := adresse_t('1 rue A', 'Alger');
              n NUMBER;
            BEGIN
              INSERT INTO client VALUES (1, a, t);
              t.EXTEND;
              t(3) := '3';
              a.ville := 'Oran';
              UPDATE client SET tels = t, adr = a WHERE id = 1;
              SELECT tels INTO t FROM client WHERE id = 1;
              DBMS_OUTPUT.PUT_LINE(t.COUNT || t(3));
              SELECT COUNT(*) INTO n FROM TABLE(t);
              DBMS_OUTPUT.PUT_LINE(n);
              SELECT c.adr INTO a FROM client c WHERE c.id = 1;
              DBMS_OUTPUT.PUT_LINE(a.ville);
            END;
            /
        """.trimIndent()))
        assertEquals(listOf(listOf("ADRESSE_T('1 rue A', 'Oran')", "TELS_T('1', '2', '3')")), rows("SELECT adr, tels FROM client;"))
    }

    private val compta = """
        CREATE OR REPLACE PACKAGE compta AS
          taux CONSTANT NUMBER := 0.19;
          compteur NUMBER := 0;
          TYPE t_liste IS TABLE OF NUMBER;
          e_negatif EXCEPTION;
          FUNCTION ttc(ht NUMBER) RETURN NUMBER;
          PROCEDURE incrementer(pas NUMBER DEFAULT 1);
          FUNCTION total_sal RETURN NUMBER;
        END compta;
        /
        CREATE OR REPLACE PACKAGE BODY compta AS
          dernier NUMBER;
          FUNCTION arrondi(x NUMBER) RETURN NUMBER IS
          BEGIN
            RETURN ROUND(x, 2);
          END;
          FUNCTION ttc(ht NUMBER) RETURN NUMBER IS
          BEGIN
            IF ht < 0 THEN
              RAISE e_negatif;
            END IF;
            dernier := ht;
            RETURN arrondi(ht * (1 + taux));
          END ttc;
          PROCEDURE incrementer(pas NUMBER DEFAULT 1) IS
          BEGIN
            compteur := compteur + pas;
          END;
          FUNCTION total_sal RETURN NUMBER IS
            v NUMBER;
          BEGIN
            SELECT SUM(sal) INTO v FROM emp;
            RETURN v;
          END;
        BEGIN
          compteur := 10;
        END compta;
        /
    """.trimIndent()

    @Test fun packages() {
        val r = ok(compta)
        assertTrue(r.log.any { it.text == "Package COMPTA compiled" } && r.log.any { it.text == "Package body COMPTA compiled" }, r.log.joinToString { it.text })
        assertEquals(listOf(listOf("119")), rows("SELECT compta.ttc(100) FROM dual;"))
        assertEquals(listOf(listOf("KING", "5950")), rows("SELECT ename, compta.ttc(sal) FROM emp WHERE empno = 7839;"))
        assertEquals(listOf("16 19 16525", "2", "negatif"), output("""
            DECLARE
              l compta.t_liste := compta.t_liste(4, 5);
              n NUMBER;
            BEGIN
              compta.incrementer;
              compta.incrementer(5);
              DBMS_OUTPUT.PUT_LINE(compta.compteur || ' ' || compta.taux * 100 || ' ' || compta.total_sal);
              DBMS_OUTPUT.PUT_LINE(l.COUNT);
              n := compta.ttc(-1);
            EXCEPTION
              WHEN compta.e_negatif THEN
                DBMS_OUTPUT.PUT_LINE('negatif');
            END;
            /
        """.trimIndent()))
        // the package keeps its state for the session
        assertEquals(listOf("17"), output("BEGIN\n  compta.compteur := compta.compteur + 1;\n  DBMS_OUTPUT.PUT_LINE(compta.compteur);\nEND;\n/"))
        assertEquals(listOf(listOf("3")), rows("SELECT COUNT(*) FROM emp WHERE compta.ttc(sal) > 3500;"))
        assertTrue("PLS-00302" in error("BEGIN\n  DBMS_OUTPUT.PUT_LINE(compta.arrondi(1));\nEND;\n/"))
        assertTrue("PLS-00363" in error("BEGIN\n  compta.taux := 1;\nEND;\n/") || "PLS-00363" in s.run("BEGIN\n  compta.taux := 1;\nEND;\n/").log.joinToString { it.text })
        assertTrue("PLS-00304" in error("CREATE PACKAGE BODY rien AS\n  PROCEDURE p IS BEGIN NULL; END;\nEND;\n/"))
        assertTrue("PLS-00323" in error("CREATE PACKAGE outil AS\n  PROCEDURE p;\n  PROCEDURE q;\nEND;\n/\nCREATE PACKAGE BODY outil AS\n  PROCEDURE p IS BEGIN NULL; END;\nEND;\n/"))
        // the exported script rebuilds it
        val script = ScriptExport.export(s, "compta")
        val f2 = File.createTempFile("sqlab-pkg", ".db").also { it.delete() }
        val s2 = Session(BundledConnection(f2.path))
        try {
            s2.run("DROP PACKAGE outil;")
            val r2 = s2.run(script.replace(Regex("(?s)CREATE PACKAGE outil.*?\n/\n\n", RegexOption.IGNORE_CASE), "").replace(Regex("(?s)CREATE PACKAGE BODY outil.*?\n/\n\n", RegexOption.IGNORE_CASE), ""))
            assertTrue(r2.errorLines.isEmpty(), r2.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text } + "\n" + script)
            assertEquals("119", s2.run("SELECT compta.ttc(100) FROM dual;").grids.single().rows[0][0].toString())
        } finally { s2.conn.close(); f2.delete() }
        ok("DROP PACKAGE BODY compta;")
        assertTrue("ORA-04067" in error("SELECT compta.ttc(100) FROM dual;"))
        ok("DROP PACKAGE compta;")
        assertTrue("ORA-04043" in error("DROP PACKAGE compta;"))
    }
}
