package dz.kay.sqlab.engine

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The data dictionary answers the usual exercise queries the way Oracle does. */
class DictionaryTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-dict", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        ok("""
            CREATE TABLE dept (deptno NUMBER(2) CONSTRAINT pk_dept PRIMARY KEY, dname VARCHAR2(14) NOT NULL UNIQUE);
            CREATE TABLE emp (empno INTEGER PRIMARY KEY, ename VARCHAR2(10), sal NUMBER(7,2) CHECK (sal > 0), embauche DATE DEFAULT SYSDATE,
              deptno NUMBER(2), CONSTRAINT fk_emp_dept FOREIGN KEY (deptno) REFERENCES dept(deptno) ON DELETE CASCADE);
            INSERT INTO dept VALUES (10, 'COMPTA');
            INSERT INTO dept VALUES (20, 'RECHERCHE');
            INSERT INTO emp (empno, ename, sal, deptno) VALUES (1, 'ALI', 1200, 10);
            COMMIT;
            CREATE INDEX idx_ename ON emp(ename);
            CREATE VIEW v_emp AS SELECT ename, sal FROM emp WHERE sal > 1000;
            CREATE OR REPLACE TRIGGER trg_sal BEFORE INSERT OR UPDATE OF sal ON emp FOR EACH ROW
            BEGIN
              :NEW.sal := ABS(:NEW.sal);
            END;
            /
        """.trimIndent())
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun ok(sql: String): RunResult = s.run(sql).also { r ->
        assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text })
    }
    private fun rows(sql: String) = ok(sql).grids.single().rows.map { r -> r.map { it?.toString() } }
    private fun columns(sql: String) = ok(sql).grids.single().columns

    @Test fun tablesAndColumnsLikeOracle() {
        // Oracle's columns, in Oracle's order
        assertEquals(listOf("TABLE_NAME", "TABLESPACE_NAME", "CLUSTER_NAME", "IOT_NAME", "STATUS"), columns("SELECT * FROM user_tables;").take(5))
        assertEquals(listOf("TNAME", "TABTYPE", "CLUSTERID"), columns("SELECT * FROM tab;"))
        assertEquals(listOf(listOf("DEPT", "2"), listOf("EMP", "1")), rows("SELECT table_name, num_rows FROM user_tables ORDER BY 1;"))
        assertEquals(listOf(listOf("OWNER", "TABLE_NAME")).first(), columns("SELECT owner, table_name FROM all_tables;"))
        assertEquals(listOf(
            listOf("EMPNO", "NUMBER", "22", null, "0", "N", null),
            listOf("ENAME", "VARCHAR2", "10", null, null, "Y", null),
            listOf("SAL", "NUMBER", "22", "7", "2", "Y", null),
            listOf("EMBAUCHE", "DATE", "7", null, null, "Y", "SYSDATE"),
            listOf("DEPTNO", "NUMBER", "22", "2", "0", "Y", null),
        ), rows("SELECT column_name, data_type, data_length, data_precision, data_scale, nullable, data_default FROM user_tab_columns WHERE table_name = 'EMP' ORDER BY column_id;"))
        assertEquals(listOf(listOf("EMPNO", "NOT NULL", "NUMBER(38)"), listOf("ENAME", "", "VARCHAR2(10)")), rows("DESC emp").take(2))
    }

    @Test fun constraintsAndTheirIndexes() {
        val cons = rows("SELECT constraint_name, constraint_type, table_name, r_constraint_name, delete_rule, generated FROM user_constraints;")
        assertTrue(listOf("PK_DEPT", "P", "DEPT", null, null, "USER NAME") in cons)
        assertTrue(listOf("FK_EMP_DEPT", "R", "EMP", "PK_DEPT", "CASCADE", "USER NAME") in cons)
        assertTrue(cons.any { it[1] == "C" && it[2] == "DEPT" && it[0]!!.startsWith("SYS_C") })
        assertEquals(listOf(listOf("\"DNAME\" IS NOT NULL")), rows("SELECT search_condition FROM user_constraints WHERE table_name = 'DEPT' AND constraint_type = 'C';"))
        // Oracle makes an index for each primary key and unique constraint
        val ix = rows("SELECT index_name, uniqueness FROM user_indexes WHERE table_name = 'DEPT' ORDER BY 1;")
        assertTrue(listOf("PK_DEPT", "UNIQUE") in ix && ix.size == 2)
        assertEquals(listOf(listOf("DEPTNO", "1")), rows("SELECT column_name, position FROM user_cons_columns WHERE constraint_name = 'FK_EMP_DEPT';"))
    }

    @Test fun objectsTriggersViewsAndComments() {
        val objs = rows("SELECT object_name, object_type, status FROM user_objects WHERE object_type IN ('TABLE', 'VIEW', 'TRIGGER', 'INDEX') ORDER BY object_type, object_name;")
        assertTrue(listOf("TRG_SAL", "TRIGGER", "VALID") in objs && listOf("V_EMP", "VIEW", "VALID") in objs && listOf("IDX_ENAME", "INDEX", "VALID") in objs)
        assertEquals(listOf(listOf("1")), rows("SELECT COUNT(*) FROM user_objects WHERE object_name = 'EMP' AND created IS NOT NULL AND last_ddl_time >= created;"))
        assertEquals(listOf(listOf("TRG_SAL", "BEFORE EACH ROW", "INSERT OR UPDATE", "SAL", "EMP", "ENABLED")),
            rows("SELECT trigger_name, trigger_type, triggering_event, column_name, table_name, status FROM user_triggers;"))
        assertEquals(listOf(listOf("V_EMP", "SELECT ename, sal FROM emp WHERE sal > 1000")), rows("SELECT view_name, text FROM user_views;"))
        ok("COMMENT ON TABLE emp IS 'Les employés';\nCOMMENT ON COLUMN emp.sal IS 'Salaire';")
        assertEquals(listOf(listOf("EMP", "TABLE", "Les employés")), rows("SELECT table_name, table_type, comments FROM user_tab_comments WHERE comments IS NOT NULL;"))
        assertEquals(listOf(listOf("SAL", "Salaire")), rows("SELECT column_name, comments FROM user_col_comments WHERE comments IS NOT NULL;"))
        assertTrue("ORA-00904" in s.run("COMMENT ON COLUMN emp.salaire IS 'x';").log.first { it.kind == LogKind.ERROR }.text)
        assertEquals(listOf(listOf("PROCEDURE p IS")), rows("CREATE PROCEDURE p IS\nBEGIN\n  NULL;\nEND;\n/\nSELECT text FROM user_source WHERE name = 'P' AND line = 1;"))
    }

    @Test fun breakOnShowsEachTableOnce() {
        ok("BREAK ON table_name SKIP 1")
        val g = rows("SELECT table_name, column_name FROM user_tab_columns WHERE table_name IN ('DEPT', 'EMP') ORDER BY table_name, column_id;")
        assertEquals(listOf(listOf("DEPT", "DEPTNO"), listOf("", "DNAME"), listOf("", ""), listOf("EMP", "EMPNO"), listOf("", "ENAME")), g.take(5))
        assertEquals("break on table_name skip 1 nodup", s.run("BREAK").log.single().text)
        ok("CLEAR BREAKS")
        assertEquals(listOf("DEPT", "DNAME"), rows("SELECT table_name, column_name FROM user_tab_columns WHERE table_name = 'DEPT' ORDER BY column_id;")[1])
    }

    @Test fun sqlPlusAnswersAndAUsersOwnTableWins() {
        val show = s.run("SHOW TABLES")
        assertTrue(show.log.any { it.text.startsWith("SP2-0158") && it.hint.contains("user_tables") })
        assertEquals("SERVEROUTPUT OFF", s.run("SHOW SERVEROUTPUT").log.first().text.uppercase())
        assertTrue(rows("SELECT banner FROM v\$version;").single()[0]!!.contains("SQLite"))
        // a table of the user's called CAT is the user's, not the dictionary's
        ok("CREATE TABLE cat (id NUMBER, nom VARCHAR2(10));\nINSERT INTO cat VALUES (1, 'Minou');")
        assertEquals(listOf(listOf("1", "Minou")), rows("SELECT * FROM cat;"))
    }
}
