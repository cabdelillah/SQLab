package dz.kay.sqlab.engine

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The MCD read back from a schema with composite foreign keys and specialisations (the mutuelle case). */
class MeriseMcdTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-mcd", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
        val r = s.run("""
            CREATE TABLE organisme (num_org NUMBER PRIMARY KEY, designation VARCHAR2(30));
            CREATE TABLE assure (num_ss VARCHAR2(9) PRIMARY KEY, nom VARCHAR2(30),
                statut VARCHAR2(8) NOT NULL CHECK (statut IN ('SALARIE', 'RETRAITE')),
                num_ss_conjoint VARCHAR2(9) REFERENCES assure(num_ss),
                CONSTRAINT uq_statut UNIQUE (num_ss, statut));
            CREATE TABLE salarie (num_ss VARCHAR2(9) PRIMARY KEY, statut VARCHAR2(8) DEFAULT 'SALARIE' CHECK (statut = 'SALARIE'),
                num_org NUMBER NOT NULL REFERENCES organisme(num_org),
                FOREIGN KEY (num_ss, statut) REFERENCES assure(num_ss, statut));
            CREATE TABLE retraite (num_ss VARCHAR2(9) PRIMARY KEY, statut VARCHAR2(8) DEFAULT 'RETRAITE' CHECK (statut = 'RETRAITE'),
                date_retraite DATE, FOREIGN KEY (num_ss, statut) REFERENCES assure(num_ss, statut));
            CREATE TABLE conjoint_externe (num_ss VARCHAR2(9) PRIMARY KEY REFERENCES assure(num_ss), nom VARCHAR2(30));
            CREATE TABLE ayant_droit (num_ss VARCHAR2(9) REFERENCES assure(num_ss), rang NUMBER, nom VARCHAR2(30),
                PRIMARY KEY (num_ss, rang));
            CREATE TABLE contrat (num_contrat NUMBER PRIMARY KEY, num_ss VARCHAR2(9) NOT NULL REFERENCES assure(num_ss),
                CONSTRAINT uq_contrat UNIQUE (num_contrat, num_ss));
            CREATE TABLE capital_deces (num_contrat NUMBER PRIMARY KEY, num_ss VARCHAR2(9) NOT NULL,
                FOREIGN KEY (num_contrat, num_ss) REFERENCES contrat(num_contrat, num_ss),
                CONSTRAINT uq_cd UNIQUE (num_contrat, num_ss));
            CREATE TABLE beneficiaire (num_contrat NUMBER, num_ss VARCHAR2(9) NOT NULL, rang NUMBER, PRIMARY KEY (num_contrat, rang),
                FOREIGN KEY (num_contrat, num_ss) REFERENCES capital_deces(num_contrat, num_ss),
                FOREIGN KEY (num_ss, rang) REFERENCES ayant_droit(num_ss, rang));
            CREATE TABLE decompte (num_decompte NUMBER PRIMARY KEY, num_contrat NUMBER NOT NULL, num_ss VARCHAR2(9) NOT NULL, rang NUMBER,
                type_decompte VARCHAR2(5) NOT NULL CHECK (type_decompte IN ('ACTE', 'PRIME', 'AUTRE')),
                CONSTRAINT uq_dt UNIQUE (num_decompte, type_decompte),
                FOREIGN KEY (num_contrat, num_ss) REFERENCES contrat(num_contrat, num_ss),
                FOREIGN KEY (num_ss, rang) REFERENCES ayant_droit(num_ss, rang));
            CREATE TABLE decompte_acte (num_decompte NUMBER PRIMARY KEY, type_decompte VARCHAR2(5) DEFAULT 'ACTE',
                FOREIGN KEY (num_decompte, type_decompte) REFERENCES decompte(num_decompte, type_decompte));
            CREATE TABLE decompte_prime (num_decompte NUMBER PRIMARY KEY, type_decompte VARCHAR2(5) DEFAULT 'PRIME',
                FOREIGN KEY (num_decompte, type_decompte) REFERENCES decompte(num_decompte, type_decompte));
        """.trimIndent())
        assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text })
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private val mcd by lazy { Merise.mcd(s.schema()) }

    /** "A 1,1 / B 0,n" for the plain associations between two tables, in either order. */
    private fun links(a: String, b: String) = mcd.associations.filter { x -> !x.isa &&
        x.legs.map { it.entity.uppercase() }.toSet() == setOf(a, b) && x.legs.size == 2 }
        .map { x -> x.legs.sortedBy { it.entity.uppercase() != a }.joinToString(" / ") { "${it.entity.uppercase()} ${it.cardinality}" } }

    @Test fun compositeForeignKeyIsOneAssociation() {
        assertEquals(listOf("CAPITAL_DECES 1,1 / CONTRAT 0,1"), links("CAPITAL_DECES", "CONTRAT"))
        assertEquals(listOf("DECOMPTE 1,1 / CONTRAT 0,n"), links("DECOMPTE", "CONTRAT"))
        // the optional rang makes it optional
        assertEquals(listOf("DECOMPTE 0,1 / AYANT_DROIT 0,n"), links("DECOMPTE", "AYANT_DROIT"))
        // no association is listed twice
        val ids = mcd.associations.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun specialisationsAreOneLinkEach() {
        val isa = mcd.associations.filter { it.isa }.associateBy { it.legs.first().entity.uppercase() }
        assertEquals(setOf("ASSURE", "DECOMPTE"), isa.keys)
        val assure = isa.getValue("ASSURE")
        assertEquals("P", assure.constraint)          // CHECK lists exactly SALARIE and RETRAITE
        assertEquals(setOf("SALARIE", "RETRAITE"), assure.legs.drop(1).map { it.entity.uppercase() }.toSet())
        assertEquals("X", isa.getValue("DECOMPTE").constraint)   // 'AUTRE' has no sub-type: only an exclusion
        // the type column belongs to the specialisation, not to the sub-type's attributes
        val salarie = mcd.entities.first { it.name.equals("salarie", true) }
        assertEquals(listOf("num_ss"), salarie.attributes.map { it.name })
        assertEquals(listOf("SALARIE 1,1 / ORGANISME 0,n"), links("SALARIE", "ORGANISME"))
        // without a type column, a one-to-one stays an association
        assertEquals(listOf("CONJOINT_EXTERNE 1,1 / ASSURE 0,1"), links("CONJOINT_EXTERNE", "ASSURE"))
    }

    @Test fun junctionWithCompositeKeysLinksItsTwoEntities() {
        val b = mcd.associations.single { it.id == "jt:beneficiaire" }
        assertEquals(setOf("CAPITAL_DECES", "AYANT_DROIT"), b.legs.map { it.entity.uppercase() }.toSet())
        assertTrue(mcd.entities.none { it.name.equals("beneficiaire", true) })
    }
}
