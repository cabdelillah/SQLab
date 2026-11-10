package dz.kay.sqlab.engine

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Subtypes (UNDER), methods (MEMBER, STATIC, CREATE TYPE BODY) and what goes with them: TREAT, IS OF, VALUE. */
class InheritanceTest {
    private lateinit var file: File
    private lateinit var s: Session

    @BeforeTest fun setUp() {
        Lang.french = false
        file = File.createTempFile("sqlab-inherit", ".db").also { it.delete() }
        s = Session(BundledConnection(file.path))
    }

    @AfterTest fun tearDown() { s.conn.close(); file.delete() }

    private fun ok(sql: String): RunResult = s.run(sql).also { r ->
        assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text + " " + it.hint })
    }
    private fun rows(sql: String) = ok(sql).grids.single().rows.map { r -> r.map { it?.toString() } }
    private fun error(sql: String) = s.run(sql).log.first { it.kind == LogKind.ERROR }.text
    private fun output(sql: String) = ok(sql).log.filter { it.kind == LogKind.OUTPUT }.map { it.text }

    /** TD3, exercice 3: a hospital's staff, with doctors and surgeons as subtypes. */
    private val hospital = """
        create type service_t;
        create type personnel_t as object (
          avs number, nom varchar2(30), adresse varchar2(50), sal_mensuel number(8,2), service REF service_t,
          member function salaire return number,
          member procedure afficher,
          member function nom_complet(titre varchar2) return varchar2
        ) not final;
        /
        create type personnels_t as table of REF personnel_t;
        create type service_t as object (nom varchar2(30), personnes personnels_t);
        create type infirmier_t under personnel_t (horaire varchar2(10));
        create type jours_t as varray(7) of varchar2(10);
        create type medecin_t under personnel_t (jours_garde jours_t, bip number,
          overriding member function salaire return number) not final;
        create type chirurgien_t under medecin_t (nb_oper number, overriding member function salaire return number);

        create type body personnel_t as
          member function salaire return number is
          begin
            return sal_mensuel * 12;
          end;
          member procedure afficher is
          begin
            dbms_output.put_line(nom || ' gagne ' || salaire());
          end;
          member function nom_complet(titre varchar2) return varchar2 is
          begin
            return titre || ' ' || SELF.nom;
          end;
        end;
        /
        create type body medecin_t as
          overriding member function salaire return number is
          begin
            return sal_mensuel * 12 + 1000 * bip;
          end;
        end;
        /
        create or replace type body chirurgien_t as
          overriding member function salaire return number is
          begin
            return sal_mensuel * 12 + 500 * nb_oper;
          end salaire;
        end chirurgien_t;
        /
        create table service of service_t (primary key (nom)) nested table personnes store as personnes_nt;
        create table personnel of personnel_t (avs primary key);
        insert into service values ('Urgences', personnels_t());
        insert into personnel values (personnel_t(1, 'Ali', 'Saida', 1000, (select ref(s) from service s where s.nom = 'Urgences')));
        insert into personnel values (infirmier_t(2, 'Nora', 'Oran', 2000, null, 'nuit'));
        insert into personnel values (medecin_t(3, 'Sami', 'Alger', 3000, null, jours_t('lundi'), 2));
        insert into personnel values (chirurgien_t(4, 'Lina', 'Blida', 4000, null, jours_t(), 1, 10));
    """.trimIndent()

    @Test fun methodsRunTheCodeOfTheObjectsRealType() {
        ok(hospital)
        val g = ok("select p.nom, p.salaire() from personnel p order by p.avs;").grids.single()
        assertEquals(listOf("NOM", "P.SALAIRE()"), g.columns)
        assertEquals(listOf(listOf("Ali", "12000"), listOf("Nora", "24000"), listOf("Sami", "38000"), listOf("Lina", "53000")), g.rows.map { r -> r.map { it?.toString() } })
        assertEquals(listOf(listOf("Dr Sami")), rows("select p.nom_complet('Dr') from personnel p where p.avs = 3;"))
        assertEquals(listOf(listOf("Lina")), rows("select p.nom from personnel p where p.salaire() > 40000;"))
        assertEquals(listOf(listOf("Urgences")), rows("select p.service.nom from personnel p where p.avs = 1;"))
    }

    @Test fun anObjectTableHoldsSubtypes() {
        ok(hospital)
        assertEquals(listOf(listOf("CHIRURGIEN_T(4, 'Lina', 'Blida', 4000, NULL, JOURS_T(), 1, 10)")), rows("select value(p) from personnel p where p.avs = 4;"))
        assertEquals(listOf(listOf("INFIRMIER_T(2, 'Nora', 'Oran', 2000, NULL, 'nuit')")), rows("select value(p) from personnel p where p.avs = 2;"))
        // the table itself only shows what every member of staff has
        assertEquals(listOf("AVS", "NOM", "ADRESSE", "SAL_MENSUEL", "SERVICE"), ok("select * from personnel;").grids.single().columns)
        assertEquals(listOf(listOf("Lina"), listOf("Sami")), rows("select p.nom from personnel p where value(p) is of (medecin_t) order by 1;"))
        assertEquals(listOf(listOf("Sami")), rows("select p.nom from personnel p where value(p) is of (only medecin_t);"))
        assertEquals(listOf(listOf("Ali"), listOf("Nora")), rows("select p.nom from personnel p where value(p) is not of (medecin_t) order by 1;"))
        assertEquals(listOf(listOf("2")), rows("select treat(value(p) as medecin_t).bip from personnel p where p.avs = 3;"))
        assertEquals(listOf(listOf("Ali", null), listOf("Nora", null), listOf("Sami", null), listOf("Lina", "10")),
            rows("select p.nom, treat(value(p) as chirurgien_t).nb_oper from personnel p order by p.avs;"))
        assertEquals(listOf(listOf("53000")), rows("select treat(value(p) as medecin_t).salaire() from personnel p where p.avs = 4;"))
        // a deleted row takes its subtype's attributes with it
        ok("delete from personnel where avs = 4;\ninsert into personnel values (5, 'Rami', 'Saida', 500, null);")
        assertEquals(listOf(listOf("PERSONNEL_T(5, 'Rami', 'Saida', 500, NULL)")), rows("select value(p) from personnel p where p.avs = 5;"))
    }

    @Test fun objectsAndMethodsInPlsql() {
        ok(hospital)
        assertEquals(listOf("Lina 53000", "Lina gagne 53000", "5400", "M. Zed", "MEDECIN"), output("""
            set serveroutput on
            declare
              v personnel_t;
              m medecin_t := medecin_t(9, 'Zed', 'x', 100, null, jours_t(), 3);
            begin
              select value(p) into v from personnel p where p.avs = 4;
              dbms_output.put_line(v.nom || ' ' || v.salaire());
              v.afficher();
              m.sal_mensuel := 200;
              dbms_output.put_line(m.salaire);
              dbms_output.put_line(m.nom_complet('M.'));
              insert into personnel values (m);
              for r in (select p.nom from personnel p where value(p) is of (only medecin_t) and p.avs = 9) loop
                dbms_output.put_line('MEDECIN');
              end loop;
            end;
            /
        """.trimIndent()))
        assertEquals(listOf(listOf("5400")), rows("select p.salaire() from personnel p where p.avs = 9;"))
    }

    @Test fun methodsOnColumnsStaticMethodsAndErrors() {
        ok("""
            create type adresse_t as object (rue varchar2(40), ville varchar2(30),
              member function etiquette return varchar2, static function inconnue(v varchar2) return adresse_t);
            /
            create type body adresse_t as
              member function etiquette return varchar2 is begin return rue || ', ' || upper(ville); end;
              static function inconnue(v varchar2) return adresse_t is begin return adresse_t('?', v); end;
            end;
            /
            create table client (id number primary key, adr adresse_t);
            insert into client values (1, adresse_t('1 rue A', 'Alger'));
            insert into client values (2, adresse_t.inconnue('Oran'));
        """.trimIndent())
        assertEquals(listOf(listOf("1", "1 rue A, ALGER"), listOf("2", "?, ORAN")), rows("select c.id, c.adr.etiquette() from client c order by 1;"))
        assertEquals(listOf(listOf("ADRESSE_T('?', 'Saida')")), rows("select adresse_t.inconnue('Saida') from dual;"))
        assertEquals(listOf(listOf("9 rue Z, BLIDA")), rows("select adresse_t('9 rue Z', 'Blida').etiquette() from dual;"))
        assertTrue("ORA-00904" in error("select c.adr.rien() from client c;"))
        assertTrue("PLS-00590" in error("create type adresse_pro_t under adresse_t (societe varchar2(20));"))
        assertTrue("PLS-00201" in error("create type x_t under nulle_part_t (a number);"))
        assertTrue("PLS-00539" in error("create or replace type body adresse_t as\n  member function autre return number is begin return 1; end;\nend;\n/"))
        ok("create type forme_t as object (nom varchar2(10), not instantiable member function aire return number) not instantiable not final;\n" +
            "create type carre_t under forme_t (cote number, overriding member function aire return number);")
        assertTrue("ORA-22826" in error("select forme_t('x') from dual;"))
        assertTrue("ORA-04067" in error("select carre_t('c', 2).aire() from dual;"))
        ok("create type body carre_t as\n  overriding member function aire return number is begin return cote * cote; end;\nend;\n/")
        assertEquals(listOf(listOf("4")), rows("select carre_t('c', 2).aire() from dual;"))
        assertEquals(listOf(listOf("CARRE_T", "FORME_T"), listOf("FORME_T", null)), rows("select type_name, supertype_name from user_types where type_name in ('CARRE_T', 'FORME_T') order by 1;"))
        ok("drop type body carre_t;")
        assertTrue("ORA-02303" in error("drop type forme_t;"))
    }

    @Test fun exportRebuildsSubtypesAndBodies() {
        ok(hospital)
        val script = ScriptExport.export(s, "hopital")
        val f2 = File.createTempFile("sqlab-inherit2", ".db").also { it.delete() }
        val s2 = Session(BundledConnection(f2.path))
        try {
            val r = s2.run(script)
            assertTrue(r.errorLines.isEmpty(), r.log.filter { it.kind == LogKind.ERROR }.joinToString { it.text } + "\n" + script)
            assertEquals(listOf(listOf("Ali", "12000"), listOf("Nora", "24000")),
                s2.run("select p.nom, p.salaire() from personnel p where p.avs < 3 order by p.avs;").grids.single().rows.map { x -> x.map { it?.toString() } })
        } finally { s2.conn.close(); f2.delete() }
    }
}
