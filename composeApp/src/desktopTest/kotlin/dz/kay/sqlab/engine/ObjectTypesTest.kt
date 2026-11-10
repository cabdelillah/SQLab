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

    @Test fun typeFormsOracleRejects() {
        // a collection of fields, empty parentheses, a size on INTEGER, a stray comma
        assertTrue("ORA-02017" in error("create type listeSP as table of varchar2 (domaine varchar2 (20), tech varchar2 (15),);"))
        assertTrue("ORA-00907" in error("create type listeTels as table of number (10) ();"))
        assertTrue("ORA-02017" in error("create type listeTel as table of varchar2 ();"))
        assertTrue("ORA-00906" in error("create type listeTel as table of varchar2;"))
        assertTrue("ORA-00907" in error("create type Tbureau as object (centre varchar2 (2), numBur integer (3));"))
        assertTrue("PLS-00103" in error("create type t1 as object (a number, );"))
        assertTrue(s.types.all().isEmpty())
        ok("create type Tbureau as object (centre varchar2 (2), batiment char(1), numBur number (3));\ncreate type listeTels as table of number (10);\ncreate type tsp as varray(5) of varchar2(20 char);")
        assertTrue("ORA-00907" in error("create table t (a integer(3));"))
        assertTrue("ORA-00907" in error("create table t (a number, b Tbureau());"))
        assertTrue("ORA-00904" in error("create table t (a number, b date, );"))
        ok("create table t (a integer, b number(7,2), c number(*,2), d varchar2(10 char), e timestamp(6), f double precision, g Tbureau);")
    }

    @Test fun nestedTablesNeedTheirStorageClause() {
        ok("CREATE TYPE tels_t AS VARRAY(3) OF VARCHAR2(15);\nCREATE TYPE notes_t AS TABLE OF NUMBER(4,2);")
        assertTrue("ORA-22913" in error("CREATE TABLE etu (id NUMBER, tels tels_t, notes notes_t);"))
        assertTrue("ORA-22912" in error("CREATE TABLE etu (id NUMBER, tels tels_t, notes notes_t) NESTED TABLE notes STORE AS notes_nt NESTED TABLE tels STORE AS tels_nt;"))
        assertTrue("ORA-00904" in error("CREATE TABLE etu (id NUMBER, notes notes_t) NESTED TABLE note STORE AS notes_nt;"))
        assertTrue("ORA-00905" in error("CREATE TABLE etu (id NUMBER, notes notes_t) NESTED TABLE notes STORE notes_nt;"))
        ok("CREATE TABLE etu (id NUMBER, tels tels_t, notes notes_t) NESTED TABLE notes STORE AS notes_nt;")
        ok("CREATE TYPE etu_t AS OBJECT (id NUMBER, notes notes_t);")
        assertTrue("ORA-22913" in error("CREATE TABLE etu2 OF etu_t;"))
        ok("CREATE TABLE etu2 OF etu_t (id PRIMARY KEY) NESTED TABLE notes STORE AS notes2_nt;")
        // lenient mode keeps the old behaviour
        s.strict = false
        ok("CREATE TABLE etu3 (id NUMBER, notes notes_t);")
    }

    @Test fun insertIntoANestedTableOfOneRow() {
        ok(schema)
        ok("INSERT INTO TABLE (SELECT c.enfants FROM client c WHERE c.id = 2) VALUES (enfant_t('Ines', 3));")
        ok("INSERT INTO TABLE (SELECT enfants FROM client WHERE id = 2) SELECT enfant_t(e.prenom, e.age + 20) FROM client c, TABLE(c.enfants) e WHERE c.id = 1;")
        assertEquals(listOf(listOf("Ines", "3"), listOf("Omar", "24"), listOf("Sara", "27")),
            rows("SELECT e.prenom, e.age FROM client c, TABLE(c.enfants) e WHERE c.id = 2 ORDER BY 1;"))
        assertTrue("ORA-01427" in error("INSERT INTO TABLE (SELECT enfants FROM client) VALUES (enfant_t('x', 1));"))
        assertTrue("ORA-22906" in error("INSERT INTO TABLE (SELECT tels FROM client WHERE id = 1) VALUES ('1');"))
        ok("ROLLBACK;")
        assertEquals(listOf(listOf("0")), rows("SELECT COUNT(*) FROM client c, TABLE(c.enfants) e WHERE c.id = 2;"))
    }

    @Test fun exportRebuildsTypesAndObjectValues() {
        ok(schema)
        val script = ScriptExport.export(s, "test")
        assertTrue("NESTED TABLE enfants STORE AS client_enfants_nt" in script, script)
        val f2 = File.createTempFile("sqlab-types2", ".db").also { it.delete() }
        val s2 = Session(BundledConnection(f2.path))
        try {
            val r = s2.run(script)
            assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text } + "\n" + script)
            assertEquals("ENFANTS_T(ENFANT_T('Sara', 7), ENFANT_T('Omar', 4))",
                s2.run("SELECT enfants FROM client WHERE id = 1;").grids.single().rows[0][0].toString())
        } finally { s2.conn.close(); f2.delete() }
    }

    /** TD3, exercice 2: pieces made of a material (REF) and of other pieces (nested tables of REFs). */
    private val pieces = """
        create type matiere_ty as object (nom varchar(20), prix_kilo number(3), masse_volumique number(3));
        create type geometrie_ty as varray(3) of number;
        create type pbase_ty as object (nom varchar(20), forme varchar(20), geometrie geometrie_ty, matiere REF matiere_ty);
        create type base_ty as object (piece REF pbase_ty, nombre number(3));
        create type tbase as table of base_ty;
        create type pcomposite_ty;
        create type composite_ty as object (piece REF pcomposite_ty, nombre number(3));
        create type tcomposite as table of composite_ty;
        create type pcomposite_ty as object (nom varchar(20), cout number(3), base tbase, composite tcomposite);
        create table matiere of matiere_ty (constraint pk_matiere primary key(nom));
        create table piece_base of pbase_ty (constraint pk_piece_base primary key (nom));
        create table piece_composite of pcomposite_ty (constraint pk_piece_composite primary key (nom))
          nested table base store as table_base, nested table composite store as table_composite;
        insert into matiere values ('fer', 10, 7);
        insert into matiere values (matiere_ty('bois', 5, 1));
        insert into piece_base values ('vis', 'cylindre', geometrie_ty(1, 5), (select ref(m) from matiere m where m.nom = 'fer'));
        insert into piece_base select 'cale', 'cube', geometrie_ty(2, 2, 2), ref(m) from matiere m where m.nom = 'bois';
        insert into piece_composite values ('boite', 30,
          tbase(base_ty((select ref(p) from piece_base p where p.nom = 'vis'), 8), base_ty((select ref(p) from piece_base p where p.nom = 'cale'), 2)),
          tcomposite());
    """.trimIndent()

    @Test fun refsPointToRowsOfObjectTables() {
        ok(pieces)
        // a REF is followed with the dot, like an object
        assertEquals(listOf(listOf("cale", "bois", "5"), listOf("vis", "fer", "10")),
            rows("select p.nom, p.matiere.nom, p.matiere.prix_kilo from piece_base p order by p.nom;"))
        assertEquals(listOf("NOM", "P.MATIERE.NOM"), ok("select p.nom, p.matiere.nom from piece_base p;").grids.single().columns)
        assertEquals(listOf(listOf("vis")), rows("select p.nom from piece_base p where p.matiere.nom = 'fer';"))
        // DEREF gives the object, VALUE the row as an object, and a REF shows as an identifier
        assertEquals(listOf(listOf("MATIERE_TY('fer', 10, 7)")), rows("select deref(p.matiere) from piece_base p where p.nom = 'vis';"))
        assertEquals(listOf(listOf("MATIERE_TY('bois', 5, 1)")), rows("select value(m) from matiere m where m.nom = 'bois';"))
        val oid = rows("select ref(m) from matiere m where m.nom = 'fer';").single().single()!!
        assertTrue(Regex("[0-9A-F]{42}").matches(oid), oid)
        assertEquals(oid, rows("select p.matiere from piece_base p where p.nom = 'vis';").single().single())
        // through a nested table of REFs, down to the material
        assertEquals(listOf(listOf("boite", "cale", "2", "bois"), listOf("boite", "vis", "8", "fer")),
            rows("select c.nom, b.piece.nom, b.nombre, b.piece.matiere.nom from piece_composite c, table(c.base) b order by 2;"))
        // the exported script rebuilds the REFs from the keys of the rows they point to
        val script = ScriptExport.export(s, "pieces")
        val f2 = File.createTempFile("sqlab-refs", ".db").also { it.delete() }
        val s2 = Session(BundledConnection(f2.path))
        try {
            val r = s2.run(script)
            assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text } + "\n" + script)
            assertEquals(listOf(listOf("boite", "cale", "bois"), listOf("boite", "vis", "fer")),
                s2.run("select c.nom, b.piece.nom, b.piece.matiere.nom from piece_composite c, table(c.base) b order by 2;").grids.single().rows.map { r2 -> r2.map { it?.toString() } })
        } finally { s2.conn.close(); f2.delete() }
        // a REF whose row is gone is dangling
        ok("delete from matiere where nom = 'bois';")
        assertEquals(listOf(listOf("cale")), rows("select p.nom from piece_base p where p.matiere is dangling;"))
        assertEquals(listOf(listOf("vis")), rows("select p.nom from piece_base p where p.matiere is not dangling;"))
        assertEquals(listOf(listOf("cale", null)), rows("select p.nom, p.matiere.nom from piece_base p where p.nom = 'cale';"))
    }

    @Test fun refErrorsAndIncompleteTypes() {
        ok("create type a_t;")
        assertTrue("PLS-00311" in error("create type b_t as object (a a_t);"))
        assertTrue("PLS-00201" in error("create type b_t as object (a REF nulle_part);"))
        ok("create type b_t as object (a REF a_t, suivant REF b_t);\ncreate type a_t as object (x number);")
        assertEquals(listOf(listOf("A_T", "NO"), listOf("B_T", "NO")), rows("select type_name, incomplete from user_types order by 1;"))
        assertTrue("ORA-00955" in error("create type a_t as object (y number);"))
        ok("create table ta of a_t;\ncreate table tb (id number, a REF a_t);\ninsert into ta values (1);\ninsert into tb select 1, ref(x) from ta x;")
        assertEquals(listOf(listOf("1", "1")), rows("select t.id, t.a.x from tb t;"))
        assertTrue("ORA-00902" in error("create table tc (a REF pas_un_type);"))
        assertTrue("ORA-00904" in error("select ref(t) from tb t;"))
        assertTrue("ORA-00932" in error("select deref(t.id) from tb t;"))
        assertTrue("ORA-02303" in error("drop type a_t;"))
    }
}
