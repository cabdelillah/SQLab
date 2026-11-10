package dz.kay.sqlab.engine

/**
 * HELP, like SQL*Plus: HELP alone lists everything SQLab runs; HELP word lists one topic
 * (HELP PLSQL, HELP TYPES) or the commands that match (HELP SELECT, HELP NVL).
 */
object Help {

    private class Entry(val topic: String, val command: String, val example: String, val en: String, val fr: String)

    private val topics = linkedMapOf(
        "SQLPLUS" to Lang.m("SQL*Plus commands", "Commandes SQL*Plus"),
        "QUERY" to Lang.m("Queries", "Requêtes"),
        "DML" to Lang.m("Changing rows", "Modifier les lignes"),
        "TRANSACTION" to Lang.m("Transactions", "Transactions"),
        "DDL" to Lang.m("Tables, views, sequences", "Tables, vues, séquences"),
        "TYPES" to Lang.m("Object types and collections", "Types objet et collections"),
        "PLSQL" to "PL/SQL",
        "FUNCTIONS" to Lang.m("Functions", "Fonctions"),
        "DICTIONARY" to Lang.m("Data dictionary", "Dictionnaire de données"),
    )

    /** Other words that name a topic. */
    private val aliases = mapOf(
        "SQL*PLUS" to "SQLPLUS", "COMMANDS" to "SQLPLUS", "QUERIES" to "QUERY", "JOIN" to "QUERY", "JOINS" to "QUERY",
        "TRANSACTIONS" to "TRANSACTION", "TYPE" to "TYPES", "OBJECT" to "TYPES", "VARRAY" to "TYPES",
        "PL/SQL" to "PLSQL", "FUNCTION" to "FUNCTIONS", "DICT" to "DICTIONARY", "CATALOG" to "DICTIONARY",
    )

    private val entries: List<Entry> get() = listOf(
        Entry("SQLPLUS", "HELP [topic]", "HELP PLSQL", "This help. HELP followed by a topic or a command shows only that.", "Cette aide. HELP suivi d'un thème ou d'une commande n'affiche que celui-ci."),
        Entry("SQLPLUS", "DESC table", "DESC client", "Columns of a table or view, their types and NOT NULL; also a type's attributes.", "Colonnes d'une table ou vue, leurs types et NOT NULL ; aussi les attributs d'un type."),
        Entry("SQLPLUS", "SET SERVEROUTPUT ON", "SET SERVEROUTPUT ON", "Shows DBMS_OUTPUT lines, as in SQL*Plus and SQL Developer.", "Affiche les lignes de DBMS_OUTPUT, comme dans SQL*Plus et SQL Developer."),
        Entry("SQLPLUS", "EXEC procedure(args)", "EXEC augmenter(10)", "Runs one PL/SQL call.", "Exécute un appel PL/SQL."),
        Entry("SQLPLUS", "SHOW ERRORS", "SHOW ERRORS", "Compilation errors of your procedures, functions and triggers.", "Erreurs de compilation des procédures, fonctions et déclencheurs."),
        Entry("SQLPLUS", "SHOW USER · SHOW SERVEROUTPUT", "SHOW USER", "The current user (SQLAB). SHOW TABLES is MySQL: use SELECT * FROM tab;", "L'utilisateur courant (SQLAB). SHOW TABLES est du MySQL : utilisez SELECT * FROM tab;"),
        Entry("SQLPLUS", "BREAK ON column [SKIP n] · CLEAR BREAKS", "BREAK ON table_name SKIP 1", "Shows a column's value only when it changes (sort on it with ORDER BY), with n blank lines between groups.",
            "N'affiche la valeur d'une colonne que quand elle change (triez dessus avec ORDER BY), avec n lignes vides entre les groupes."),
        Entry("SQLPLUS", "PROMPT text", "PROMPT Question 1", "Prints a line in the output.", "Affiche une ligne dans la sortie."),
        Entry("SQLPLUS", "/", "END;\n/", "Ends a PL/SQL block, procedure, function or trigger.", "Termine un bloc PL/SQL, une procédure, une fonction ou un déclencheur."),

        Entry("QUERY", "SELECT … FROM … WHERE …", "SELECT nom, ville FROM client WHERE ville = 'Alger';", "Reads rows. Text in single quotes; every SELECT needs FROM (use DUAL for a single value).", "Lit des lignes. Texte entre apostrophes ; tout SELECT a un FROM (DUAL pour une seule valeur)."),
        Entry("QUERY", "JOIN … ON", "SELECT c.nom, o.num_cmd FROM client c JOIN commande o ON o.num_cli = c.num_cli;", "Inner join; also LEFT/RIGHT/FULL JOIN, NATURAL JOIN, USING (col).", "Jointure interne ; aussi LEFT/RIGHT/FULL JOIN, NATURAL JOIN, USING (col)."),
        Entry("QUERY", "a.x = b.x(+)", "SELECT c.nom, o.num_cmd FROM client c, commande o WHERE c.num_cli = o.num_cli(+);", "Oracle's old outer join notation.", "L'ancienne notation de jointure externe d'Oracle."),
        Entry("QUERY", "GROUP BY … HAVING", "SELECT ville, COUNT(*) FROM client GROUP BY ville HAVING COUNT(*) > 1;", "Groups rows; every selected column must be grouped or aggregated.", "Regroupe les lignes ; chaque colonne sélectionnée doit être groupée ou agrégée."),
        Entry("QUERY", "ORDER BY", "SELECT * FROM article ORDER BY prix DESC NULLS LAST;", "Sorts the result (ASC, DESC, NULLS FIRST/LAST).", "Trie le résultat (ASC, DESC, NULLS FIRST/LAST)."),
        Entry("QUERY", "FETCH FIRST n ROWS ONLY · ROWNUM", "SELECT * FROM article ORDER BY prix DESC FETCH FIRST 3 ROWS ONLY;", "Keeps the first rows; ROWNUM works too (WHERE ROWNUM <= 3).", "Garde les premières lignes ; ROWNUM marche aussi (WHERE ROWNUM <= 3)."),
        Entry("QUERY", "Subqueries · IN · EXISTS", "SELECT nom FROM client WHERE num_cli IN (SELECT num_cli FROM commande);", "Queries inside a query, also ANY/ALL and correlated subqueries.", "Requêtes dans une requête, aussi ANY/ALL et sous-requêtes corrélées."),
        Entry("QUERY", "UNION · INTERSECT · MINUS", "SELECT ville FROM client MINUS SELECT 'Alger' FROM dual;", "Combines the rows of two queries.", "Combine les lignes de deux requêtes."),
        Entry("QUERY", "START WITH … CONNECT BY PRIOR", "SELECT LEVEL, nom FROM employe START WITH chef IS NULL CONNECT BY PRIOR num = chef;", "A tree read from its root, parents first: LEVEL, SYS_CONNECT_BY_PATH(nom, '/'), CONNECT_BY_ROOT, CONNECT_BY_ISLEAF, NOCYCLE, ORDER SIBLINGS BY. Also SELECT LEVEL FROM dual CONNECT BY LEVEL <= 10. One table per hierarchical query.",
            "Un arbre lu depuis sa racine, parents d'abord : LEVEL, SYS_CONNECT_BY_PATH(nom, '/'), CONNECT_BY_ROOT, CONNECT_BY_ISLEAF, NOCYCLE, ORDER SIBLINGS BY. Aussi SELECT LEVEL FROM dual CONNECT BY LEVEL <= 10. Une seule table par requête hiérarchique."),
        Entry("QUERY", "WITH … AS", "WITH grands AS (SELECT * FROM article WHERE prix > 100) SELECT * FROM grands;", "Names a subquery before the main query.", "Nomme une sous-requête avant la requête principale."),
        Entry("QUERY", "CASE WHEN … END", "SELECT nom, CASE WHEN ville = 'Alger' THEN 'local' ELSE 'autre' END FROM client;", "A value chosen by conditions (DECODE works too).", "Une valeur choisie selon des conditions (DECODE marche aussi)."),
        Entry("QUERY", "SELECT … FOR UPDATE", "SELECT * FROM article WHERE num_art = 1 FOR UPDATE;", "Accepted; with one user there is nothing to lock.", "Accepté ; avec un seul utilisateur il n'y a rien à verrouiller."),

        Entry("DML", "INSERT INTO … VALUES", "INSERT INTO client (num_cli, nom) VALUES (10, 'Ali');", "Adds one row (one INSERT per row); INSERT … SELECT copies rows.", "Ajoute une ligne (un INSERT par ligne) ; INSERT … SELECT copie des lignes."),
        Entry("DML", "UPDATE … SET … WHERE", "UPDATE article SET prix = prix * 1.1 WHERE num_art = 1;", "Changes rows. Without WHERE, every row changes.", "Modifie des lignes. Sans WHERE, toutes les lignes changent."),
        Entry("DML", "DELETE FROM … WHERE", "DELETE FROM ligne_cmd WHERE num_cmd = 3;", "Removes rows.", "Supprime des lignes."),
        Entry("DML", "MERGE INTO … USING", "MERGE INTO article a USING (SELECT 1 id FROM dual) s ON (a.num_art = s.id) WHEN MATCHED THEN UPDATE SET prix = 0;", "Updates matching rows and inserts the others.", "Met à jour les lignes qui correspondent et insère les autres."),

        Entry("TRANSACTION", "COMMIT", "COMMIT;", "Keeps your INSERT/UPDATE/DELETE. Any CREATE, ALTER or DROP commits too.", "Valide vos INSERT/UPDATE/DELETE. Tout CREATE, ALTER ou DROP valide aussi."),
        Entry("TRANSACTION", "ROLLBACK", "ROLLBACK;", "Undoes everything since the last COMMIT.", "Annule tout depuis le dernier COMMIT."),
        Entry("TRANSACTION", "SAVEPOINT · ROLLBACK TO", "SAVEPOINT avant; DELETE FROM client; ROLLBACK TO avant;", "Undoes only what came after the savepoint.", "N'annule que ce qui suit le point de sauvegarde."),

        Entry("DDL", "CREATE TABLE", "CREATE TABLE client (num_cli NUMBER PRIMARY KEY, nom VARCHAR2(30) NOT NULL);", "Oracle types (VARCHAR2(n), NUMBER(p,s), DATE…) and constraints: PRIMARY KEY, FOREIGN KEY … REFERENCES, UNIQUE, CHECK, NOT NULL, DEFAULT.",
            "Types Oracle (VARCHAR2(n), NUMBER(p,s), DATE…) et contraintes : PRIMARY KEY, FOREIGN KEY … REFERENCES, UNIQUE, CHECK, NOT NULL, DEFAULT."),
        Entry("DDL", "GENERATED ALWAYS AS IDENTITY", "CREATE TABLE t (id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY, x VARCHAR2(10));", "A column that numbers itself.", "Une colonne qui se numérote toute seule."),
        Entry("DDL", "CREATE TABLE … AS SELECT", "CREATE TABLE copie AS SELECT * FROM client;", "A new table filled from a query.", "Une nouvelle table remplie par une requête."),
        Entry("DDL", "ALTER TABLE", "ALTER TABLE client ADD (email VARCHAR2(50));", "ADD a column or a constraint, MODIFY, DROP COLUMN, DROP CONSTRAINT, RENAME COLUMN, RENAME TO.", "ADD une colonne ou une contrainte, MODIFY, DROP COLUMN, DROP CONSTRAINT, RENAME COLUMN, RENAME TO."),
        Entry("DDL", "DROP TABLE [CASCADE CONSTRAINTS]", "DROP TABLE commande CASCADE CONSTRAINTS;", "Deletes a table; CASCADE CONSTRAINTS also drops the foreign keys pointing to it.", "Supprime une table ; CASCADE CONSTRAINTS supprime aussi les clés étrangères qui y pointent."),
        Entry("DDL", "TRUNCATE TABLE · RENAME", "TRUNCATE TABLE ligne_cmd;", "Empties a table; RENAME a TO b renames one.", "Vide une table ; RENAME a TO b la renomme."),
        Entry("DDL", "CREATE [OR REPLACE] VIEW", "CREATE VIEW v_alger AS SELECT * FROM client WHERE ville = 'Alger';", "A saved query you can SELECT from.", "Une requête enregistrée qu'on interroge avec SELECT."),
        Entry("DDL", "CREATE VIEW v (col, …) AS …", "CREATE VIEW v_cli (num, nom) AS SELECT num_cli, nom FROM client;", "Names the view's columns.", "Donne un nom aux colonnes de la vue."),
        Entry("DDL", "WITH CHECK OPTION · WITH READ ONLY", "CREATE VIEW v_oran AS SELECT * FROM client WHERE ville = 'Oran' WITH CHECK OPTION;", "CHECK OPTION refuses rows the view wouldn't show (ORA-01402); READ ONLY refuses any change (ORA-42399).", "CHECK OPTION refuse les lignes que la vue ne montrerait pas (ORA-01402) ; READ ONLY refuse toute modification (ORA-42399)."),
        Entry("DML", "INSERT / UPDATE / DELETE on a view", "UPDATE v_oran SET nom = 'Ali' WHERE num_cli = 1;", "Changes the table under a view on one table. Not allowed with GROUP BY, DISTINCT or joins (ORA-01732, ORA-01779).", "Modifie la table sous une vue sur une seule table. Interdit avec GROUP BY, DISTINCT ou une jointure (ORA-01732, ORA-01779)."),
        Entry("DDL", "CREATE SEQUENCE · NEXTVAL · CURRVAL", "CREATE SEQUENCE seq_cli START WITH 100; INSERT INTO client (num_cli, nom) VALUES (seq_cli.NEXTVAL, 'Lina');", "Numbers for keys. ALTER SEQUENCE and DROP SEQUENCE too.", "Des numéros pour les clés. Aussi ALTER SEQUENCE et DROP SEQUENCE."),
        Entry("DDL", "CREATE INDEX", "CREATE INDEX idx_nom ON client(nom);", "An index (UNIQUE too); DROP INDEX removes it.", "Un index (UNIQUE aussi) ; DROP INDEX le supprime."),
        Entry("DDL", "COMMENT ON TABLE · COLUMN", "COMMENT ON COLUMN client.ville IS 'Ville de livraison';", "Documents a table or column; read back in USER_TAB_COMMENTS and USER_COL_COMMENTS.", "Documente une table ou une colonne ; relu dans USER_TAB_COMMENTS et USER_COL_COMMENTS."),
        Entry("DDL", "CREATE USER · GRANT · REVOKE", "GRANT SELECT ON client TO etudiant;", "Checked and answered like Oracle, without effect: SQLab has one user.", "Vérifiés et acceptés comme dans Oracle, sans effet : SQLab n'a qu'un utilisateur."),

        Entry("TYPES", "CREATE TYPE … AS OBJECT", "CREATE TYPE adresse_t AS OBJECT (rue VARCHAR2(40), ville VARCHAR2(30));", "An object type, usable as a column type. Add NOT FINAL at the end to allow subtypes.", "Un type objet, utilisable comme type de colonne. Ajoutez NOT FINAL à la fin pour autoriser des sous-types."),
        Entry("TYPES", "CREATE TYPE … AS VARRAY(n) OF", "CREATE TYPE tels_t AS VARRAY(3) OF VARCHAR2(15);", "A list of at most n values.", "Une liste d'au plus n valeurs."),
        Entry("TYPES", "CREATE TYPE … AS TABLE OF", "CREATE TYPE enfants_t AS TABLE OF enfant_t;", "A nested table: a list with no limit (add NESTED TABLE col STORE AS name to the table).", "Une table imbriquée : liste sans limite (ajoutez NESTED TABLE col STORE AS nom à la table)."),
        Entry("TYPES", "Constructor · c.col.attr", "INSERT INTO client VALUES (1, adresse_t('1 rue A', 'Alger')); SELECT c.adr.ville FROM client c;", "Build a value with the type's name; read an attribute through a table alias (UPDATE … SET c.adr.ville = … too).", "Construisez une valeur avec le nom du type ; lisez un attribut via un alias de table (UPDATE … SET c.adr.ville = … aussi)."),
        Entry("TYPES", "TABLE(collection)", "SELECT c.nom, t.COLUMN_VALUE FROM client c, TABLE(c.tels) t;", "One row per element of a VARRAY or nested table.", "Une ligne par élément d'un VARRAY ou d'une table imbriquée."),
        Entry("TYPES", "CREATE TABLE … OF type", "CREATE TABLE personne OF personne_t (id PRIMARY KEY);", "A table with one column per attribute.", "Une table avec une colonne par attribut."),
        Entry("TYPES", "REF type · REF(alias) · DEREF", "SELECT p.nom, p.matiere.nom, DEREF(p.matiere) FROM piece p;", "A REF points to a row of an object table. Get one with SELECT REF(m) FROM matiere m; follow it with the dot, or DEREF for the whole object. IS DANGLING finds a REF whose row is gone.",
            "Un REF pointe vers une ligne d'une table objet. On l'obtient avec SELECT REF(m) FROM matiere m ; on le suit avec le point, ou DEREF pour l'objet entier. IS DANGLING repère un REF dont la ligne a disparu."),
        Entry("TYPES", "CREATE TYPE name;", "CREATE TYPE service_t;", "Announces a type so that another can hold a REF to it before it is defined (two types that point to each other).", "Annonce un type pour qu'un autre puisse contenir un REF vers lui avant sa définition (deux types qui se pointent l'un l'autre)."),
        Entry("TYPES", "CREATE TYPE … UNDER supertype", "CREATE TYPE medecin_t UNDER personnel_t (bip NUMBER);", "A subtype: it inherits the attributes and methods of a NOT FINAL type. An object table of the supertype accepts it.", "Un sous-type : il hérite des attributs et des méthodes d'un type NOT FINAL. Une table objet du super-type l'accepte."),
        Entry("TYPES", "MEMBER FUNCTION · CREATE TYPE BODY", "CREATE TYPE BODY personnel_t AS\n  MEMBER FUNCTION salaire RETURN NUMBER IS BEGIN RETURN sal_mensuel * 12; END;\nEND;\n/", "Methods are announced in the type (MEMBER FUNCTION salaire RETURN NUMBER) and written in its body. Call them with parentheses: SELECT p.salaire() FROM personnel p. A subtype replaces one with OVERRIDING; STATIC methods are called on the type.",
            "Les méthodes s'annoncent dans le type (MEMBER FUNCTION salaire RETURN NUMBER) et s'écrivent dans son corps. On les appelle avec des parenthèses : SELECT p.salaire() FROM personnel p. Un sous-type en remplace une avec OVERRIDING ; les méthodes STATIC s'appellent sur le type."),
        Entry("TYPES", "VALUE(alias) · TREAT · IS OF", "SELECT TREAT(VALUE(p) AS medecin_t).bip FROM personnel p WHERE VALUE(p) IS OF (medecin_t);", "VALUE gives a row of an object table as an object, with its real type; IS OF tests that type, TREAT reads a subtype's own attributes.", "VALUE donne une ligne d'une table objet sous forme d'objet, avec son vrai type ; IS OF teste ce type, TREAT lit les attributs propres à un sous-type."),
        Entry("TYPES", "DROP TYPE [FORCE]", "DROP TYPE adresse_t;", "Refused while a table or type uses it, unless FORCE.", "Refusé tant qu'une table ou un type l'utilise, sauf FORCE."),

        Entry("PLSQL", "DECLARE … BEGIN … EXCEPTION … END;", "DECLARE\n  v_nb NUMBER;\nBEGIN\n  SELECT COUNT(*) INTO v_nb FROM client;\n  DBMS_OUTPUT.PUT_LINE(v_nb);\nEND;\n/", "An anonymous block, ended by / on its own line.", "Un bloc anonyme, terminé par / seul sur sa ligne."),
        Entry("PLSQL", "Variables · %TYPE · %ROWTYPE · CONSTANT", "v_nom client.nom%TYPE;", "Variables typed like a column or a whole row.", "Des variables du type d'une colonne ou d'une ligne entière."),
        Entry("PLSQL", "IF · CASE · LOOP · WHILE · FOR", "FOR i IN 1..5 LOOP DBMS_OUTPUT.PUT_LINE(i); END LOOP;", "Conditions and loops, with EXIT WHEN.", "Conditions et boucles, avec EXIT WHEN."),
        Entry("PLSQL", "SELECT … INTO", "SELECT nom INTO v_nom FROM client WHERE num_cli = 1;", "One row into variables; none raises NO_DATA_FOUND, several TOO_MANY_ROWS.", "Une ligne dans des variables ; aucune lève NO_DATA_FOUND, plusieurs TOO_MANY_ROWS."),
        Entry("PLSQL", "CURSOR · OPEN · FETCH · CLOSE", "FOR r IN (SELECT nom FROM client) LOOP DBMS_OUTPUT.PUT_LINE(r.nom); END LOOP;", "Goes through rows; %FOUND, %NOTFOUND, %ROWCOUNT, %ISOPEN, WHERE CURRENT OF.", "Parcourt des lignes ; %FOUND, %NOTFOUND, %ROWCOUNT, %ISOPEN, WHERE CURRENT OF."),
        Entry("PLSQL", "EXCEPTION · RAISE · RAISE_APPLICATION_ERROR", "RAISE_APPLICATION_ERROR(-20001, 'Prix négatif');", "Catches and raises errors: WHEN NO_DATA_FOUND, WHEN OTHERS, your own exceptions, SQLCODE, SQLERRM.", "Intercepte et lève des erreurs : WHEN NO_DATA_FOUND, WHEN OTHERS, vos exceptions, SQLCODE, SQLERRM."),
        Entry("PLSQL", "CREATE [OR REPLACE] PROCEDURE · FUNCTION", "CREATE OR REPLACE FUNCTION ttc(p NUMBER) RETURN NUMBER IS BEGIN RETURN p * 1.19; END;\n/", "Stored code with IN / OUT / IN OUT parameters; a function can be used in SQL.", "Du code enregistré avec paramètres IN / OUT / IN OUT ; une fonction s'utilise dans SQL."),
        Entry("PLSQL", "CREATE [OR REPLACE] TRIGGER", "CREATE OR REPLACE TRIGGER trg BEFORE INSERT ON client FOR EACH ROW BEGIN :NEW.nom := UPPER(:NEW.nom); END;\n/", "Runs on INSERT/UPDATE/DELETE: BEFORE/AFTER, FOR EACH ROW, :NEW, :OLD, INSERTING, WHEN. ALTER TRIGGER ENABLE/DISABLE.",
            "S'exécute sur INSERT/UPDATE/DELETE : BEFORE/AFTER, FOR EACH ROW, :NEW, :OLD, INSERTING, WHEN. ALTER TRIGGER ENABLE/DISABLE."),
        Entry("PLSQL", "TYPE … IS RECORD", "TYPE t_emp IS RECORD (nom VARCHAR2(20), sal NUMBER := 0);", "A record type of your own; then v t_emp; and v.nom := 'Ali';", "Un type enregistrement à vous ; puis v t_emp; et v.nom := 'Ali';"),
        Entry("PLSQL", "TYPE … IS TABLE OF · VARRAY · INDEX BY", "TYPE t_noms IS TABLE OF VARCHAR2(20) INDEX BY PLS_INTEGER;", "Collections: v(i), v.COUNT, v.FIRST, v.LAST, v.NEXT(i), v.EXISTS(i), v.EXTEND, v.DELETE, v.TRIM. A nested table or VARRAY is built first: v := t_noms('a', 'b'); an INDEX BY table is ready to use.",
            "Collections : v(i), v.COUNT, v.FIRST, v.LAST, v.NEXT(i), v.EXISTS(i), v.EXTEND, v.DELETE, v.TRIM. Une table imbriquée ou un VARRAY se construit d'abord : v := t_noms('a', 'b'); une table INDEX BY est prête à l'emploi."),
        Entry("PLSQL", "BULK COLLECT · FORALL", "SELECT nom BULK COLLECT INTO v_noms FROM client;", "Fills collections with every row at once (FETCH c BULK COLLECT INTO v LIMIT 100 too); FORALL i IN 1 .. v.COUNT runs one INSERT, UPDATE or DELETE per element.", "Remplit des collections avec toutes les lignes d'un coup (aussi FETCH c BULK COLLECT INTO v LIMIT 100) ; FORALL i IN 1 .. v.COUNT exécute un INSERT, UPDATE ou DELETE par élément."),
        Entry("PLSQL", "Object variables", "v adresse_t := adresse_t('1 rue A', 'Alger');", "A variable of a type made with CREATE TYPE: v.ville, v.method(), SELECT VALUE(p) INTO v, INSERT … VALUES (v).", "Une variable d'un type créé avec CREATE TYPE : v.ville, v.methode(), SELECT VALUE(p) INTO v, INSERT … VALUES (v)."),
        Entry("PLSQL", "CREATE PACKAGE · PACKAGE BODY", "CREATE PACKAGE compta AS\n  taux CONSTANT NUMBER := 0.19;\n  FUNCTION ttc(ht NUMBER) RETURN NUMBER;\nEND;\n/", "A package groups procedures, functions, variables, types and exceptions. The specification says what it offers, the body holds the code; use them as compta.ttc(100). Its variables keep their value for the session.",
            "Un paquetage regroupe procédures, fonctions, variables, types et exceptions. La spécification dit ce qu'il offre, le corps contient le code ; on écrit compta.ttc(100). Ses variables gardent leur valeur pendant la session."),
        Entry("PLSQL", "DBMS_OUTPUT.PUT_LINE", "DBMS_OUTPUT.PUT_LINE('Total : ' || v_total);", "Prints a line (run SET SERVEROUTPUT ON first in SQL*Plus).", "Affiche une ligne (SET SERVEROUTPUT ON d'abord dans SQL*Plus)."),
        Entry("PLSQL", "EXECUTE IMMEDIATE", "EXECUTE IMMEDIATE 'DROP TABLE tmp';", "Runs a statement built as text.", "Exécute une instruction construite en texte."),

        Entry("FUNCTIONS", "Text", "SELECT UPPER(nom), SUBSTR(nom, 1, 3), nom || ' ' || prenom FROM client;", "UPPER, LOWER, INITCAP, LENGTH, SUBSTR, INSTR, TRIM, LTRIM, RTRIM, LPAD, RPAD, REPLACE, CONCAT, ||, LISTAGG.", "UPPER, LOWER, INITCAP, LENGTH, SUBSTR, INSTR, TRIM, LTRIM, RTRIM, LPAD, RPAD, REPLACE, CONCAT, ||, LISTAGG."),
        Entry("FUNCTIONS", "Regular expressions", "SELECT nom FROM client WHERE REGEXP_LIKE(nom, '^[A-C]', 'i');", "REGEXP_LIKE, REGEXP_SUBSTR, REGEXP_REPLACE, REGEXP_INSTR, REGEXP_COUNT, with [[:digit:]], [[:alpha:]]… and the match parameter ('i' ignores case).",
            "REGEXP_LIKE, REGEXP_SUBSTR, REGEXP_REPLACE, REGEXP_INSTR, REGEXP_COUNT, avec [[:digit:]], [[:alpha:]]… et le paramètre de correspondance ('i' ignore la casse)."),
        Entry("FUNCTIONS", "Numbers", "SELECT ROUND(prix * 1.19, 2) FROM article;", "ROUND, TRUNC, MOD, ABS, CEIL, FLOOR, POWER, SQRT, GREATEST, LEAST, TO_NUMBER.", "ROUND, TRUNC, MOD, ABS, CEIL, FLOOR, POWER, SQRT, GREATEST, LEAST, TO_NUMBER."),
        Entry("FUNCTIONS", "Dates", "SELECT SYSDATE - date_cmd AS jours FROM commande;", "SYSDATE, TO_DATE, TO_CHAR, ADD_MONTHS, MONTHS_BETWEEN, LAST_DAY, EXTRACT, TRUNC; date - date gives days, date + n adds days.",
            "SYSDATE, TO_DATE, TO_CHAR, ADD_MONTHS, MONTHS_BETWEEN, LAST_DAY, EXTRACT, TRUNC ; date - date donne des jours, date + n ajoute des jours."),
        Entry("FUNCTIONS", "NULL", "SELECT nom, NVL(ville, 'inconnue') FROM client;", "NVL, NVL2, COALESCE, NULLIF, DECODE; test with IS NULL, never = NULL.", "NVL, NVL2, COALESCE, NULLIF, DECODE ; testez avec IS NULL, jamais = NULL."),
        Entry("FUNCTIONS", "Aggregates", "SELECT COUNT(*), AVG(prix), MAX(prix) FROM article;", "COUNT, SUM, AVG, MIN, MAX, LISTAGG … WITHIN GROUP (ORDER BY …).", "COUNT, SUM, AVG, MIN, MAX, LISTAGG … WITHIN GROUP (ORDER BY …)."),

        Entry("DICTIONARY", "USER_TABLES · TAB · CAT", "SELECT table_name FROM user_tables;", "Your tables (TAB and CAT add views and sequences).", "Vos tables (TAB et CAT ajoutent vues et séquences)."),
        Entry("DICTIONARY", "USER_TAB_COLUMNS", "SELECT table_name, column_name, data_type, data_length, nullable FROM user_tab_columns ORDER BY table_name, column_id;", "Every column of your tables and views.", "Toutes les colonnes de vos tables et vues."),
        Entry("DICTIONARY", "USER_CONSTRAINTS · USER_CONS_COLUMNS", "SELECT constraint_name, constraint_type, table_name FROM user_constraints;", "Constraints: P primary key, R foreign key, U unique, C check / NOT NULL.", "Contraintes : P clé primaire, R clé étrangère, U unique, C check / NOT NULL."),
        Entry("DICTIONARY", "USER_OBJECTS · USER_SOURCE", "SELECT object_name, object_type, status FROM user_objects;", "All your objects; USER_SOURCE has the PL/SQL code line by line.", "Tous vos objets ; USER_SOURCE contient le code PL/SQL ligne par ligne."),
        Entry("DICTIONARY", "USER_VIEWS · USER_SEQUENCES · USER_INDEXES · USER_TRIGGERS", "SELECT sequence_name, last_number FROM user_sequences;", "Your views, sequences, indexes and triggers.", "Vos vues, séquences, index et déclencheurs."),
        Entry("DICTIONARY", "USER_TYPES · USER_TYPE_ATTRS · USER_COLL_TYPES", "SELECT type_name, typecode FROM user_types;", "Your object types and collections.", "Vos types objet et collections."),
        Entry("DICTIONARY", "USER_TAB_COMMENTS · USER_COL_COMMENTS", "SELECT column_name, comments FROM user_col_comments WHERE table_name = 'CLIENT';", "Comments written with COMMENT ON.", "Les commentaires écrits avec COMMENT ON."),
        Entry("DICTIONARY", "USER_USERS · ALL_USERS · SESSION_PRIVS · V\$VERSION", "SELECT * FROM session_privs;", "The user, the users, your privileges, and the version (SQLab on SQLite).", "L'utilisateur, les utilisateurs, vos privilèges, et la version (SQLab sur SQLite)."),
        Entry("DICTIONARY", "ALL_… · DBA_…", "SELECT owner, table_name FROM all_tables WHERE owner = USER;", "Same as USER_ with an OWNER column: the open database is the schema of the user SQLAB.", "Comme USER_ avec une colonne OWNER : la base ouverte est le schéma de l'utilisateur SQLAB."),
        Entry("DICTIONARY", "DICTIONARY · DICT", "SELECT * FROM dictionary;", "The list of all these views.", "La liste de toutes ces vues."),
    )

    /** The answer to HELP [word]: one grid, or null when nothing matches. */
    fun answer(word: String?, line: Int): Grid? {
        val all = entries
        val w = word?.trim()?.uppercase()?.removeSuffix(";")?.takeIf { it.isNotEmpty() && it != "INDEX" && it != "TOPICS" && it != "ALL" }
        val topic = w?.let { aliases[it] ?: it.takeIf { t -> t in topics } }
        val shown = when {
            w == null -> all
            topic != null -> all.filter { it.topic == topic }
            else -> all.filter { e -> Regex("\\b" + Regex.escape(w) + "\\b").containsMatchIn(e.command.uppercase() + " " + e.en.uppercase()) }
        }
        if (shown.isEmpty()) return null
        val cols = listOf(Lang.m("Topic", "Thème"), Lang.m("Command", "Commande"), Lang.m("What it does", "Rôle"), Lang.m("Example", "Exemple"))
        val rows = shown.map { listOf(topics[it.topic], it.command, Lang.m(it.en, it.fr), it.example) }
        return Grid(if (w == null) "HELP" else "HELP $w", line, cols, rows, rows.size, 0)
    }

    /** The line printed above the grid of HELP alone. */
    fun intro() = Lang.m(
        "Type HELP and a topic for less: HELP QUERY, HELP DML, HELP DDL, HELP TYPES, HELP PLSQL, HELP FUNCTIONS, HELP DICTIONARY, HELP SQLPLUS. HELP and a word finds it: HELP NVL, HELP TRIGGER.",
        "Tapez HELP et un thème pour moins : HELP QUERY, HELP DML, HELP DDL, HELP TYPES, HELP PLSQL, HELP FUNCTIONS, HELP DICTIONARY, HELP SQLPLUS. HELP et un mot le retrouve : HELP NVL, HELP TRIGGER.",
    )
}
