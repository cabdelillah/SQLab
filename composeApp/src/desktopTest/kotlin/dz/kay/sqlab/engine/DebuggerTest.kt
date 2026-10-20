package dz.kay.sqlab.engine

import dz.kay.sqlab.plsql.Debugger
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The step-by-step debugger: where each step is, what the variables hold, and what changed. */
class DebuggerTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-debug", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        val r = s.run("""
            CREATE TABLE emp (id NUMBER(5) PRIMARY KEY, sal NUMBER(8));
            INSERT INTO emp VALUES (1, 100);
            CREATE OR REPLACE PROCEDURE bump(p_id NUMBER) IS
            BEGIN
              UPDATE emp SET sal = sal + 10 WHERE id = p_id;
            END;
            /
        """.trimIndent())
        assertTrue(r.errorLines.isEmpty(), r.log.joinToString { it.text })
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun debug(script: String) = Debugger(s).run(ScriptSplitter.split(script))

    @Test fun stepsThroughABlockAndIntoAProcedure() {
        val t = debug("""
            -- a comment first, so editor lines differ from block lines
            DECLARE
              v NUMBER := 0;
              CURSOR c IS SELECT id FROM emp;
            BEGIN
              FOR i IN 1..3 LOOP
                v := v + i;
              END LOOP;
              DBMS_OUTPUT.PUT_LINE('v=' || v);
              bump(1);
            END;
            /
        """.trimIndent())
        assertTrue(!t.result.hasErrors, t.result.log.joinToString { it.text })
        val first = t.steps.first()
        assertEquals(listOf("anonymous block"), first.stack)
        assertEquals("FOR i IN 1..3 LOOP", first.source.lines()[first.line - 1].trim())
        assertEquals(6, first.editorLine)
        assertEquals(listOf("v"), first.vars.map { it.name })
        assertEquals(listOf("c", "SQL%ROWCOUNT"), first.cursors.map { it.name })
        assertEquals("0", first.vars.single { it.name == "v" }.text)
        // the loop body runs three times, and each time v is marked as changed afterwards
        assertEquals(3, t.steps.count { it.source.lines()[it.line - 1].trim() == "v := v + i;" })
        val afterLoop = t.steps.first { it.source.lines()[it.line - 1].trim().startsWith("DBMS_OUTPUT") }
        assertEquals("6", afterLoop.vars.single { it.name == "v" }.text)
        assertTrue(afterLoop.vars.single { it.name == "v" }.changed)
        // inside the procedure: its own source, its parameter, and the output printed so far
        val inside = t.steps.single { it.stack == listOf("anonymous block", "BUMP") }
        assertEquals(null, inside.editorLine)
        assertTrue(inside.source.lines()[inside.line - 1].trim().startsWith("UPDATE emp"))
        assertEquals("1", inside.vars.single { it.name == "p_id" }.text)
        assertEquals(listOf("v=6"), inside.output)
        assertEquals(110, (s.run("SELECT sal FROM emp").grids.single().rows.single().single() as Number).toInt())
    }

    @Test fun showsNewAndOldInATrigger() {
        s.run("""
            CREATE OR REPLACE TRIGGER trg_sal BEFORE UPDATE ON emp FOR EACH ROW
            BEGIN
              IF :NEW.sal < :OLD.sal THEN
                :NEW.sal := :OLD.sal;
              END IF;
            END;
            /
        """.trimIndent())
        val t = debug("UPDATE emp SET sal = 50 WHERE id = 1;")
        val st = t.steps.first()
        assertEquals(listOf("TRIGGER TRG_SAL"), st.stack)
        assertEquals("(id = 1, sal = 50)", st.vars.single { it.name == ":NEW" }.text)
        assertEquals("(id = 1, sal = 100)", st.vars.single { it.name == ":OLD" }.text)
        assertTrue(t.steps.last().vars.single { it.name == ":NEW" }.text.endsWith("sal = 50)"))
        assertEquals(100, (s.run("SELECT sal FROM emp").grids.single().rows.single().single() as Number).toInt())
    }

    @Test fun anErrorStopsTheTraceWhereItHappened() {
        val t = debug("""
            DECLARE
              x NUMBER := 0;
            BEGIN
              x := 10 / x;
            END;
            /
        """.trimIndent())
        assertTrue(t.result.hasErrors)
        assertEquals(4, t.steps.last().line)
    }

    @Test fun plainSqlGivesNoSteps() {
        assertTrue(debug("SELECT * FROM emp;").steps.isEmpty())
    }
}
