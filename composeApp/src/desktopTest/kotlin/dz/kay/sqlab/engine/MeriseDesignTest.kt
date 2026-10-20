package dz.kay.sqlab.engine

import dz.kay.sqlab.engine.MeriseDesign.Association
import dz.kay.sqlab.engine.MeriseDesign.Attr
import dz.kay.sqlab.engine.MeriseDesign.Design
import dz.kay.sqlab.engine.MeriseDesign.Entity
import dz.kay.sqlab.engine.MeriseDesign.Leg
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Merise rules MCD → MLD → CREATE TABLE, checked on the course's own examples. */
class MeriseDesignTest {
    init { Lang.french = false }

    private fun mld(d: Design) = MeriseDesign.mldText(MeriseDesign.mld(d))

    /** Runs the generated SQL in a fresh database: it must be valid Oracle as SQLab checks it. */
    private fun runs(d: Design): Session {
        val f = File.createTempFile("mcd", ".db").also { it.delete(); it.deleteOnExit() }
        val s = Session(BundledConnection(f.path))
        val r = s.run(MeriseDesign.sql(d))
        assertTrue(r.errorLines.isEmpty(), MeriseDesign.sql(d) + "\n" + r.log.joinToString("\n") { it.text + " " + it.hint })
        return s
    }

    @Test fun commandesExampleGivesTheCourseMld() {
        assertTrue(MeriseDesign.problems(MeriseDesign.example).isEmpty())
        assertEquals(
            """
            CLIENT (_num_cli_, nom, prenom, ville)
            COMMANDE (_num_cmd_, date_cmd, #num_cli)
            ARTICLE (_num_art_, designation, prix)
            ligne_cmd (#_num_cmd_, #_num_art_, qte)
            """.trimIndent().replace("ligne_cmd", "LIGNE_CMD"),
            mld(MeriseDesign.example),
        )
        val s = runs(MeriseDesign.example)
        // the generated schema behaves like the real one: COMMANDE needs an existing client
        s.run("INSERT INTO client VALUES (1, 'A', 'B', 'Oran')")
        assertTrue(s.run("INSERT INTO commande VALUES (1, SYSDATE, 99)").hasErrors)
        assertTrue(!s.run("INSERT INTO commande VALUES (1, SYSDATE, 1)").hasErrors)
        // and the MCD read back from it matches the drawing
        val back = Merise.mcd(s.schema())
        assertEquals(setOf("ARTICLE", "CLIENT", "COMMANDE"), back.entities.map { it.name.uppercase() }.toSet())
    }

    @Test fun oneToOneSideGetsAUniqueForeignKey() {
        val d = Design(entities = listOf(
            Entity("PERSONNE", listOf(Attr("num_p", "NUMBER", "5", true))),
            Entity("PASSEPORT", listOf(Attr("num_pass", "NUMBER", "9", true))),
        ), associations = listOf(Association("posseder", listOf(Leg("PERSONNE", 0, "1"), Leg("PASSEPORT", 1, "1")))))
        assertEquals("PERSONNE (_num_p_)\nPASSEPORT (_num_pass_, #num_p)", mld(d))
        val col = MeriseDesign.mld(d)[1].columns.last()
        assertTrue(col.unique && col.notNull)
        runs(d)
    }

    @Test fun reflexiveAssociationNamesItsRoles() {
        val d = Design(entities = listOf(Entity("EMPLOYE", listOf(Attr("matricule", "NUMBER", "5", true), Attr("nom")))),
            associations = listOf(Association("diriger", listOf(Leg("EMPLOYE", 0, "1"), Leg("EMPLOYE", 0, "n")))))
        assertEquals("EMPLOYE (_matricule_, nom, #matricule_diriger)", mld(d))
        runs(d)
    }

    @Test fun ternaryAssociationBecomesATable() {
        val d = Design(entities = listOf(
            Entity("ETUDIANT", listOf(Attr("num_e", "NUMBER", "5", true))),
            Entity("MODULE", listOf(Attr("code", "VARCHAR2", "8", true))),
            Entity("SEMESTRE", listOf(Attr("num_s", "NUMBER", "2", true))),
        ), associations = listOf(Association("inscrire",
            listOf(Leg("ETUDIANT", 0, "n"), Leg("MODULE", 0, "n"), Leg("SEMESTRE", 1, "n")), listOf(Attr("note", "NUMBER", "4")))))
        assertTrue("INSCRIRE (#_num_e_, #_code_, #_num_s_, note)" in mld(d), mld(d))
        runs(d)
    }

    @Test fun problemsAreExplained() {
        val p = MeriseDesign.problems(Design(entities = listOf(Entity("CLIENT", listOf(Attr("nom"))), Entity("")),
            associations = listOf(Association("", listOf(Leg("CLIENT"), Leg("X"))))))
        assertTrue(p.any { "identifier" in it }, p.toString())
        assertTrue(p.any { "no name" in it }, p.toString())
        assertTrue(p.any { "choose the entity" in it }, p.toString())
    }
}
