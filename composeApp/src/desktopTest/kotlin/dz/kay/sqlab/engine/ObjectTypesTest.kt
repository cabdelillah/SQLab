package dz.kay.sqlab.engine

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** CREATE TYPE (objects, VARRAY, nested tables) and the data dictionary views. */
class ObjectTypesTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-types", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun ok(sql: String): RunResult = s.run(sql).also { r ->
        assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text })
    }
    private fun rows(sql: String) = ok(sql).grids.single().rows.map { r -> r.map { it?.toString() } }
    private fun error(sql: String) = s.run(sql).log.first { it.kind == LogKind.ERROR }.text

    private val schema = """
        CREATE TYPE adresse_t AS OBJECT (rue VARCHAR2(40), ville VARCHAR2(30));
        /
        CREATE TYPE tels_t AS VARRAY(3) OF VARCHAR2(15);
        CREATE TYPE enfant_t AS OBJECT (prenom VARCHAR2(20), age NUMBER);
        CREATE TYPE enfants_t AS TABLE OF enfant_t;
        CREATE TABLE client (id NUMBER PRIMARY KEY, nom VARCHAR2(30), adr adresse_t, tels tels_t, enfants enfants_t)
          NESTED TABLE enfants STORE AS enfants_nt;
        INSERT INTO client VALUES (1, 'Ali', adresse_t('1 rue A', 'Alger'), tels_t('0550', '0660'),
          enfants_t(enfant_t('Sara', 7), enfant_t('Omar', 4)));
        INSERT INTO client VALUES (2, 'Nora', adresse_t('2 rue B', 'Oran'), tels_t(), enfants_t());
    """.trimIndent()

    @Test fun objectsAndCollectionsAreStoredAndShownLikeSqlPlus() {
        ok(schema)
        assertEquals(listOf(listOf("1", "Ali", "ADRESSE_T('1 rue A', 'Alger')", "TELS_T('0550', '0660')", "ENFANTS_T(ENFANT_T('Sara', 7), ENFANT_T('Omar', 4))")),
            rows("SELECT * FROM client WHERE id = 1;"))
        val g = ok("SELECT c.nom, c.adr.ville FROM client c WHERE c.adr.ville = 'Alger';").grids.single()
        assertEquals(listOf("nom", "C.ADR.VILLE"), g.columns)
        assertEquals(listOf(listOf("Ali", "Alger")), g.rows.map { r -> r.map { it?.toString() } })
        ok("UPDATE client c SET c.adr.ville = 'Blida' WHERE c.id = 1;")
        assertEquals(listOf(listOf("Blida")), rows("SELECT c.adr.ville FROM client c WHERE c.id = 1;"))
    }

    @Test fun tableUnnestsACollection() {
        ok(schema)
        assertEquals(listOf(listOf("Ali", "0550"), listOf("Ali", "0660")), rows("SELECT c.nom, t.COLUMN_VALUE FROM client c, TABLE(c.tels) t;"))
        assertEquals(listOf(listOf("0550"), listOf("0660")), rows("SELECT * FROM TABLE(SELECT tels FROM client WHERE id = 1);"))
        assertEquals(listOf(listOf("Omar", "4"), listOf("Sara", "7")), rows("SELECT e.prenom, e.age FROM client c, TABLE(c.enfants) e ORDER BY e.age;"))
        assertEquals(listOf("PRENOM", "AGE"), ok("SELECT * FROM TABLE(SELECT enfants FROM client WHERE id = 1);").grids.single().columns)
    }

    @Test fun oracleErrorsForTypes() {
        ok(schema)
        assertTrue("ORA-02315" in error("INSERT INTO client (id, adr) VALUES (3, adresse_t('x'));"))
        assertTrue("ORA-22909" in error("INSERT INTO client (id, tels) VALUES (4, tels_t('1', '2', '3', '4'));"))
        assertTrue("ORA-02303" in error("DROP TYPE adresse_t;"))
        assertTrue("PLS-00201" in error("CREATE TYPE bad_t AS OBJECT (a inconnu_t);"))
        assertTrue("ORA-00955" in error("CREATE TYPE adresse_t AS OBJECT (x NUMBER);"))
        ok("DROP TABLE client; DROP TYPE adresse_t;")
    }

    @Test fun objectTableAndDesc() {
        ok("CREATE TYPE personne_t AS OBJECT (id NUMBER, nom VARCHAR2(20));\nCREATE TABLE personne OF personne_t (id PRIMARY KEY);\nINSERT INTO personne VALUES (1, 'Lina');")
        assertEquals(listOf(listOf("1", "Lina")), rows("SELECT * FROM personne;"))
        assertTrue("ORA-00001" in error("INSERT INTO personne VALUES (1, 'Rami');"))
        assertEquals(listOf(listOf("ID", "", "NUMBER"), listOf("NOM", "", "VARCHAR2(20)")), rows("DESC personne_t"))
    }

    @Test fun dictionaryViews() {
        ok("""
            CREATE TABLE dept (deptno NUMBER(2) CONSTRAINT pk_dept PRIMARY KEY, dname VARCHAR2(14) NOT NULL);
            CREATE TABLE emp (empno NUMBER(4) PRIMARY KEY, sal NUMBER(7,2) CHECK (sal > 0), deptno NUMBER(2),
              CONSTRAINT fk_emp_dept FOREIGN KEY (deptno) REFERENCES dept(deptno) ON DELETE CASCADE);
            CREATE TYPE adresse_t AS OBJECT (rue VARCHAR2(40));
        """.trimIndent())
        assertEquals(listOf(listOf("DEPT"), listOf("EMP")), rows("SELECT table_name FROM user_tables ORDER BY 1;"))
        assertEquals(listOf(listOf("SQLAB", "DEPT"), listOf("SQLAB", "EMP")), rows("SELECT owner, table_name FROM all_tables WHERE owner = USER ORDER BY 2;"))
        assertEquals(listOf(listOf("SAL", "NUMBER", "7", "2", "Y")),
            rows("SELECT column_name, data_type, data_precision, data_scale, nullable FROM user_tab_columns WHERE table_name = 'EMP' AND column_name = 'SAL';"))
        assertEquals(listOf(listOf("FK_EMP_DEPT", "PK_DEPT", "CASCADE")),
            rows("SELECT constraint_name, r_constraint_name, delete_rule FROM user_constraints WHERE constraint_type = 'R';"))
        assertEquals(listOf(listOf("DEPTNO")), rows("SELECT column_name FROM user_cons_columns WHERE constraint_name = 'FK_EMP_DEPT';"))
        assertEquals(listOf(listOf("ADRESSE_T", "OBJECT")), rows("SELECT type_name, typecode FROM user_types;"))
        assertTrue(rows("SELECT * FROM tab;").any { it[0] == "EMP" })
    }
}
