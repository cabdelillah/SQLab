package dz.kay.sqlab.engine

import dz.kay.sqlab.app.Samples
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Oracle's (+) outer joins give the same rows as the ANSI LEFT JOIN, and misuse gives Oracle's errors. */
class OuterJoinTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-oj", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        assertTrue(s.run(Samples.sampleDatabase).errorLines.isEmpty())
        // a client without orders, so the outer join has something to keep
        s.run("INSERT INTO client (num_cli, nom, prenom, ville) VALUES (99, 'Seul', 'Sans', 'Tlemcen')")
        s.commit()
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun rows(sql: String): List<List<Any?>> {
        val r = s.run(sql)
        assertTrue(r.errorLines.isEmpty(), "$sql\n" + r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text + " " + it.hint })
        return r.grids.single().rows
    }
    private fun error(sql: String): Int {
        val r = s.run(sql)
        val line = r.log.first { it.kind == LogKind.ERROR }.text
        return Regex("ORA-(\\d+)").find(line)!!.groupValues[1].toInt()
    }

    @Test fun plusGivesTheLeftJoinRows() {
        val ansi = rows("SELECT c.nom, o.num_cmd FROM client c LEFT JOIN commande o ON c.num_cli = o.num_cli ORDER BY 1, 2")
        assertEquals(ansi, rows("SELECT c.nom, o.num_cmd FROM client c, commande o WHERE c.num_cli = o.num_cli(+) ORDER BY 1, 2"))
        // either side of the = can carry the (+)
        assertEquals(ansi, rows("SELECT c.nom, o.num_cmd FROM commande o, client c WHERE o.num_cli(+) = c.num_cli ORDER BY 1, 2"))
        assertTrue(ansi.any { it[0] == "Seul" && it[1] == null })
    }

    @Test fun clientsWithoutOrders() {
        val ansi = rows("SELECT c.nom FROM client c LEFT JOIN commande o ON c.num_cli = o.num_cli WHERE o.num_cmd IS NULL ORDER BY 1")
        assertTrue(listOf<Any?>("Seul") in ansi)
        assertEquals(ansi, rows("SELECT c.nom FROM client c, commande o WHERE c.num_cli = o.num_cli(+) AND o.num_cmd IS NULL ORDER BY 1"))
    }

    @Test fun conditionsOnTheOptionalTable() {
        // with (+): part of the join, every client stays
        val all = rows("SELECT c.num_cli, o.num_cmd FROM client c, commande o WHERE c.num_cli = o.num_cli(+) AND o.num_cmd(+) > 1000 ORDER BY 1")
        assertEquals(rows("SELECT COUNT(*) FROM client").single().single().toString().toDouble().toInt(), all.size)
        assertTrue(all.all { it[1] == null })
        // without (+): a filter, so clients without a matching order disappear, as in Oracle
        assertTrue(rows("SELECT c.num_cli FROM client c, commande o WHERE c.num_cli = o.num_cli(+) AND o.num_cmd > 1000").isEmpty())
    }

    @Test fun chainOfThreeTables() {
        val ansi = rows("""SELECT c.nom, o.num_cmd, l.num_art FROM client c LEFT JOIN commande o ON c.num_cli = o.num_cli
            LEFT JOIN ligne_cmd l ON o.num_cmd = l.num_cmd ORDER BY 1, 2, 3""")
        assertEquals(ansi, rows("""SELECT c.nom, o.num_cmd, l.num_art FROM client c, commande o, ligne_cmd l
            WHERE c.num_cli = o.num_cli(+) AND o.num_cmd = l.num_cmd(+) ORDER BY 1, 2, 3"""))
    }

    @Test fun insideASubqueryAndAView() {
        assertEquals(rows("SELECT nom FROM client WHERE num_cli NOT IN (SELECT num_cli FROM commande) ORDER BY 1"),
            rows("""SELECT nom FROM client WHERE num_cli IN (
            SELECT c.num_cli FROM client c, commande o WHERE c.num_cli = o.num_cli(+) AND o.num_cmd IS NULL) ORDER BY 1"""))
        assertTrue(s.run("CREATE VIEW v_oj AS SELECT c.nom, o.num_cmd FROM client c, commande o WHERE c.num_cli = o.num_cli(+)").errorLines.isEmpty())
        assertTrue(rows("SELECT * FROM v_oj WHERE num_cmd IS NULL").isNotEmpty())
    }

    @Test fun withRownum() {
        assertEquals(3, rows("SELECT c.nom FROM client c, commande o WHERE c.num_cli = o.num_cli(+) AND ROWNUM <= 3").size)
        // ROWNUM in parentheses limits the query, not the parentheses
        assertEquals(2, rows("SELECT nom FROM client WHERE (ROWNUM <= 2)").size)
    }

    @Test fun misuseGivesOracleErrors() {
        assertEquals(1719, error("SELECT * FROM client c, commande o WHERE c.num_cli = o.num_cli(+) OR c.ville = 'Oran'"))
        assertEquals(1416, error("SELECT * FROM client c, commande o WHERE c.num_cli(+) = o.num_cli AND o.num_cli = c.num_cli(+) AND c.num_cli = o.num_cli(+)"))
        assertEquals(25156, error("SELECT * FROM client c JOIN commande o ON c.num_cli = o.num_cli, article a WHERE a.num_art = o.num_cmd(+)"))
    }

    @Test fun aggregateInsideASubqueryIsNotAGroupError() {
        val r = rows("SELECT c.nom, (SELECT COUNT(*) FROM commande o WHERE o.num_cli = c.num_cli) AS nb FROM client c ORDER BY c.num_cli")
        assertEquals(listOf<Any?>("Seul", 0L), r.last().let { listOf(it[0], (it[1] as Number).toLong()) })
        // a real ORA-00937 is still caught
        assertEquals(937, error("SELECT nom, COUNT(*) FROM client"))
    }
}
