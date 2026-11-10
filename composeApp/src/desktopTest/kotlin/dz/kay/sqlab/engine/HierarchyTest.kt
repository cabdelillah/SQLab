package dz.kay.sqlab.engine

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** CONNECT BY (hierarchical queries) and the REGEXP_ functions. */
class HierarchyTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-tree", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        ok("""
            CREATE TABLE emp (empno NUMBER(4) PRIMARY KEY, ename VARCHAR2(10), mgr NUMBER(4), sal NUMBER(7,2));
            INSERT INTO emp VALUES (7839, 'KING', NULL, 5000);
            INSERT INTO emp VALUES (7698, 'BLAKE', 7839, 2850);
            INSERT INTO emp VALUES (7566, 'JONES', 7839, 2975);
            INSERT INTO emp VALUES (7788, 'SCOTT', 7566, 3000);
            INSERT INTO emp VALUES (7499, 'ALLEN', 7698, 1600);
            INSERT INTO emp VALUES (7876, 'ADAMS', 7788, 1100);
        """.trimIndent())
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun ok(sql: String): RunResult = s.run(sql).also { r ->
        assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text + " " + it.hint })
    }
    private fun rows(sql: String) = ok(sql).grids.single().rows.map { r -> r.map { it?.toString() } }
    private fun error(sql: String) = s.run(sql).log.first { it.kind == LogKind.ERROR }.text

    @Test fun treeFromTheRootParentsFirst() {
        val g = ok("SELECT LEVEL, ename FROM emp START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr;").grids.single()
        assertEquals(listOf("LEVEL", "ename"), g.columns)
        // each employee comes right after their manager, as in Oracle
        assertEquals(listOf(listOf("1", "KING"), listOf("2", "BLAKE"), listOf("3", "ALLEN"), listOf("2", "JONES"), listOf("3", "SCOTT"), listOf("4", "ADAMS")),
            g.rows.map { r -> r.map { it?.toString() } })
        assertEquals(listOf(listOf("KING"), listOf("  BLAKE"), listOf("    ALLEN"), listOf("  JONES"), listOf("    SCOTT"), listOf("      ADAMS")),
            rows("SELECT LPAD(' ', 2 * (LEVEL - 1)) || ename AS arbre FROM emp START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr;"))
        assertEquals(listOf(listOf("KING"), listOf("JONES"), listOf("SCOTT"), listOf("ADAMS"), listOf("BLAKE"), listOf("ALLEN")),
            rows("SELECT ename FROM emp START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr ORDER SIBLINGS BY sal DESC;"))
        assertEquals(listOf(listOf("KING"), listOf("BLAKE"), listOf("ALLEN"), listOf("JONES"), listOf("SCOTT"), listOf("ADAMS")),
            rows("SELECT ename FROM emp START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr ORDER SIBLINGS BY ename;"))
        assertEquals(listOf("empno", "ename", "mgr", "sal"), ok("SELECT * FROM emp START WITH ename = 'JONES' CONNECT BY PRIOR empno = mgr;").grids.single().columns)
    }

    @Test fun upTheTreeAndTheHierarchyColumns() {
        // from an employee up to the top: the PRIOR side is the manager's number
        assertEquals(listOf(listOf("ADAMS"), listOf("SCOTT"), listOf("JONES"), listOf("KING")),
            rows("SELECT e.ename FROM emp e START WITH e.ename = 'ADAMS' CONNECT BY e.empno = PRIOR e.mgr;"))
        assertEquals(listOf(listOf("SCOTT", "/KING/JONES/SCOTT", "KING", "JONES", "0"), listOf("ADAMS", "/KING/JONES/SCOTT/ADAMS", "KING", "SCOTT", "1")),
            rows("SELECT ename, SYS_CONNECT_BY_PATH(ename, '/'), CONNECT_BY_ROOT ename, PRIOR ename, CONNECT_BY_ISLEAF FROM emp WHERE LEVEL >= 3 AND sal <> 1600 START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr;"))
        assertEquals(listOf("SYS_CONNECT_BY_PATH(ENAME,'/')", "CONNECT_BY_ROOTENAME"),
            ok("SELECT SYS_CONNECT_BY_PATH(ename, '/'), CONNECT_BY_ROOT ename FROM emp START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr;").grids.single().columns)
        assertEquals(listOf(listOf("1", "1"), listOf("2", "2"), listOf("3", "2"), listOf("4", "1")),
            rows("SELECT LEVEL, COUNT(*) FROM emp START WITH mgr IS NULL CONNECT BY PRIOR empno = mgr GROUP BY LEVEL ORDER BY LEVEL;"))
        assertEquals(listOf(listOf("3")), rows("SELECT COUNT(*) FROM (SELECT ename FROM emp START WITH ename = 'JONES' CONNECT BY PRIOR empno = mgr);"))
    }

    @Test fun rowGeneratorAndLoops() {
        assertEquals(listOf(listOf("1"), listOf("2"), listOf("3"), listOf("4"), listOf("5")), rows("SELECT LEVEL FROM dual CONNECT BY LEVEL <= 5;"))
        ok("UPDATE emp SET mgr = 7876 WHERE ename = 'KING';")
        assertTrue("ORA-01436" in error("SELECT ename FROM emp START WITH ename = 'KING' CONNECT BY PRIOR empno = mgr;"))
        assertEquals(listOf(listOf("6")), rows("SELECT COUNT(*) FROM emp START WITH ename = 'KING' CONNECT BY NOCYCLE PRIOR empno = mgr;"))
        assertTrue("CONNECT BY" in error("SELECT e.ename FROM emp e, emp m START WITH e.mgr IS NULL CONNECT BY PRIOR e.empno = e.mgr;"))
    }

    @Test fun regularExpressions() {
        assertEquals(listOf(listOf("ADAMS"), listOf("ALLEN")), rows("SELECT ename FROM emp WHERE REGEXP_LIKE(ename, '^A') ORDER BY 1;"))
        assertEquals(listOf(listOf("KING")), rows("SELECT ename FROM emp WHERE REGEXP_LIKE(ename, '^k.*g$', 'i');"))
        assertEquals(listOf(listOf("2")), rows("SELECT COUNT(*) FROM emp WHERE NOT REGEXP_LIKE(ename, '^[[:alpha:]]{5}$') OR REGEXP_LIKE(ename, 'TT');"))
        assertEquals(listOf(listOf("213", "ab-cd", "5", "3", "06 87 99")),
            rows("SELECT REGEXP_SUBSTR('rue 213 bis', '[0-9]+'), REGEXP_REPLACE('ab cd', '(\\w+) (\\w+)', '\\1-\\2'), REGEXP_INSTR('abc 42', '[[:digit:]]'), REGEXP_COUNT('a1b22c333', '[0-9]+'), REGEXP_REPLACE('068799', '(..)(..)(..)', '\\1 \\2 \\3') FROM dual;"))
        assertEquals(listOf(listOf("K*NG"), listOf("BL*K*")), rows("SELECT REGEXP_REPLACE(ename, '[AEIOU]', '*') FROM emp WHERE empno IN (7839, 7698) ORDER BY empno DESC;"))
        assertEquals(listOf("oui"), ok("SET SERVEROUTPUT ON\nBEGIN\n  IF REGEXP_LIKE('Saida31', '[0-9]{2}$') THEN DBMS_OUTPUT.PUT_LINE('oui'); END IF;\nEND;\n/").log.filter { it.kind == LogKind.OUTPUT }.map { it.text })
        assertTrue("ORA-12725" in error("SELECT ename FROM emp WHERE REGEXP_LIKE(ename, '(A');"))
    }
}
