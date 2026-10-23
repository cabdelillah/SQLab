package dz.kay.sqlab.app

/** Content created on first launch. */
object Samples {

    const val SAMPLE_DB = "commandes"

    /** The schema of the exercise sheet, in Oracle syntax, with test data that covers every question. */
    val sampleDatabase = """
CREATE TABLE client (
    num_cli  NUMBER(5) PRIMARY KEY,
    nom      VARCHAR2(30) NOT NULL,
    prenom   VARCHAR2(30),
    ville    VARCHAR2(30)
);

CREATE TABLE article (
    num_art      NUMBER(5) PRIMARY KEY,
    designation  VARCHAR2(40) NOT NULL,
    prix         NUMBER(10,2)
);

CREATE TABLE commande (
    num_cmd   NUMBER(5) PRIMARY KEY,
    date_cmd  DATE DEFAULT SYSDATE,
    num_cli   NUMBER(5) NOT NULL,
    CONSTRAINT fk_commande_client FOREIGN KEY (num_cli) REFERENCES client(num_cli)
);

CREATE TABLE ligne_cmd (
    num_cmd  NUMBER(5),
    num_art  NUMBER(5),
    qte      NUMBER(5) NOT NULL,
    CONSTRAINT pk_ligne_cmd PRIMARY KEY (num_cmd, num_art),
    CONSTRAINT fk_ligne_commande FOREIGN KEY (num_cmd) REFERENCES commande(num_cmd),
    CONSTRAINT fk_ligne_article FOREIGN KEY (num_art) REFERENCES article(num_art)
);

INSERT INTO client VALUES (1, 'Benali', 'Amine', 'Saida');
INSERT INTO client VALUES (2, 'Kaci', 'Lina', 'Oran');
INSERT INTO client VALUES (3, 'Haddad', 'Yacine', 'Alger');
INSERT INTO client VALUES (4, 'Mansour', 'Sara', 'Saida');
INSERT INTO client VALUES (5, 'Bouzid', 'Karim', 'SBA');
INSERT INTO client VALUES (6, 'Meziane', 'Nadia', 'Mascara');
INSERT INTO client VALUES (7, 'Rahmani', 'Walid', 'Tlemcen');
INSERT INTO client VALUES (8, 'Zitouni', 'Imane', 'Saida');
INSERT INTO client VALUES (9, 'Messaoudi', 'Riad', 'SBA');
INSERT INTO client VALUES (10, 'Belkacem', 'Hana', 'Mascara');

INSERT INTO article VALUES (1, 'Clavier', 2500);
INSERT INTO article VALUES (2, 'Souris', 1200);
INSERT INTO article VALUES (3, 'Ecran', 28000);
INSERT INTO article VALUES (4, 'Casque', 4500);
INSERT INTO article VALUES (5, 'Imprimante', 35000);
INSERT INTO article VALUES (6, 'PC portable', 95000);
INSERT INTO article VALUES (7, 'Disque dur', 12000);
INSERT INTO article VALUES (8, 'Webcam', 6000);
INSERT INTO article VALUES (9, 'Tablette', 62000);

INSERT INTO commande VALUES (1, TO_DATE('01/09/2026', 'DD/MM/YYYY'), 1);
INSERT INTO commande VALUES (2, TO_DATE('15/09/2026', 'DD/MM/YYYY'), 2);
INSERT INTO commande VALUES (3, TO_DATE('02/10/2026', 'DD/MM/YYYY'), 1);
INSERT INTO commande VALUES (4, TO_DATE('10/10/2026', 'DD/MM/YYYY'), 3);
INSERT INTO commande VALUES (5, TO_DATE('12/10/2026', 'DD/MM/YYYY'), 6);
INSERT INTO commande VALUES (6, TO_DATE('13/10/2026', 'DD/MM/YYYY'), 5);
INSERT INTO commande VALUES (7, TO_DATE('14/10/2026', 'DD/MM/YYYY'), 6);
INSERT INTO commande VALUES (8, TO_DATE('15/10/2026', 'DD/MM/YYYY'), 7);
INSERT INTO commande VALUES (9, TO_DATE('16/10/2026', 'DD/MM/YYYY'), 8);
INSERT INTO commande VALUES (10, TO_DATE('17/10/2026', 'DD/MM/YYYY'), 10);
INSERT INTO commande VALUES (11, TO_DATE('18/10/2026', 'DD/MM/YYYY'), 3);

INSERT INTO ligne_cmd VALUES (1, 1, 1);
INSERT INTO ligne_cmd VALUES (1, 2, 2);
INSERT INTO ligne_cmd VALUES (2, 3, 1);
INSERT INTO ligne_cmd VALUES (2, 1, 1);
INSERT INTO ligne_cmd VALUES (3, 4, 1);
INSERT INTO ligne_cmd VALUES (3, 2, 1);
INSERT INTO ligne_cmd VALUES (4, 1, 3);
INSERT INTO ligne_cmd VALUES (5, 6, 1);
INSERT INTO ligne_cmd VALUES (5, 2, 1);
INSERT INTO ligne_cmd VALUES (5, 5, 1);
INSERT INTO ligne_cmd VALUES (5, 7, 2);
INSERT INTO ligne_cmd VALUES (6, 2, 1);
INSERT INTO ligne_cmd VALUES (6, 5, 1);
INSERT INTO ligne_cmd VALUES (7, 1, 2);
INSERT INTO ligne_cmd VALUES (7, 3, 2);
INSERT INTO ligne_cmd VALUES (7, 2, 3);
INSERT INTO ligne_cmd VALUES (7, 4, 1);
INSERT INTO ligne_cmd VALUES (8, 9, 1);
INSERT INTO ligne_cmd VALUES (8, 5, 2);
INSERT INTO ligne_cmd VALUES (9, 7, 1);
INSERT INTO ligne_cmd VALUES (9, 4, 2);
INSERT INTO ligne_cmd VALUES (10, 2, 4);
INSERT INTO ligne_cmd VALUES (11, 1, 2);
COMMIT;
""".trimIndent()

    val welcome = """
-- Bienvenue dans SQLab
-- ---------------------
-- A pocket Oracle SQL and PL/SQL workbench that works offline.
--
-- Run     : runs the statement under the cursor
-- Run all : runs everything (or the selected part)
--
-- The database "commandes" is already loaded (client, article,
-- commande, ligne_cmd). Put the cursor on a line below and tap Run.

SELECT * FROM client;

SELECT designation, prix
FROM article
WHERE prix > 10000
ORDER BY prix DESC;

-- PL/SQL works too (end blocks with a / line, like SQL Developer):
SET SERVEROUTPUT ON

DECLARE
    v_total NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_total FROM client;
    DBMS_OUTPUT.PUT_LINE('Nombre de clients : ' || v_total);
END;
/

-- Tips
--  • Schema tab: tables, columns, keys, data and DDL.
--  • Long-press a table there to insert its name here.
--  • Explain (above a result, or ⋮ → Explain query) shows how
--    Oracle evaluates a SELECT, clause by clause.
--  • ⋮ → Snippets gives you ready-made blocks.
--  • SQLab checks Oracle rules: "double quotes" for text, LIMIT,
--    GROUP BY mistakes… are reported with the real ORA- error.
--  • INSERT, UPDATE and DELETE stay pending until COMMIT;
--    ROLLBACK undoes them, as in Oracle.
""".trimIndent()

    val welcomeFr = """
-- Bienvenue dans SQLab
-- ---------------------
-- Un atelier Oracle SQL et PL/SQL de poche, qui marche hors ligne.
--
-- Exécuter       : lance l'instruction sous le curseur
-- Tout exécuter  : lance tout le script (ou la partie sélectionnée)
--
-- La base "commandes" est déjà chargée (client, article,
-- commande, ligne_cmd). Placez le curseur sur une ligne ci-dessous
-- et touchez Exécuter.

SELECT * FROM client;

SELECT designation, prix
FROM article
WHERE prix > 10000
ORDER BY prix DESC;

-- Le PL/SQL marche aussi (terminez les blocs par une ligne /, comme dans SQL Developer) :
SET SERVEROUTPUT ON

DECLARE
    v_total NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_total FROM client;
    DBMS_OUTPUT.PUT_LINE('Nombre de clients : ' || v_total);
END;
/

-- Astuces
--  • Onglet Schéma : tables, colonnes, clés, données et DDL.
--  • Appui long sur une table pour insérer son nom ici.
--  • Expliquer (au-dessus d'un résultat, ou ⋮ → Expliquer la requête)
--    montre comment Oracle évalue un SELECT, clause par clause.
--  • ⋮ → Modèles de code donne des blocs prêts à l'emploi.
--  • SQLab vérifie les règles d'Oracle : "guillemets doubles" pour du texte,
--    LIMIT, erreurs de GROUP BY… sont signalés avec la vraie erreur ORA-.
--  • INSERT, UPDATE et DELETE restent en attente jusqu'à COMMIT ;
--    ROLLBACK les annule, comme dans Oracle.
""".trimIndent()

    /** The welcome script in the interface language. */
    fun welcomeScript() = if (dz.kay.sqlab.engine.Lang.french) welcomeFr else welcome

    /** The revision sheet: questions only, the answers are yours to write. */
    val revisionSheet = """
-- Rappel SQL (Révision) — BDDAV
-- Modèle relationnel :
--   COMMANDE (num_cmd, date_cmd, num_cli*)
--   CLIENT (num_cli, nom, prenom, ville)
--   ARTICLE (num_art, designation, prix)
--   LIGNE_CMD (num_cmd*, num_art*, qte)
-- Écrivez votre requête sous chaque question, puis Run.

-- 01) Afficher tous les clients / (Les noms et prénoms des clients) / Les noms des clients ?

-- 02) Afficher tous les articles ?

-- 03) Les noms et prénoms des clients ?

-- 04) Les noms des clients ?

-- 05) La liste des clients par ordre alphabétique des noms ?

-- 06) La liste des clients par ordre alphabétique des noms puis les prénoms ?

-- 07) La liste des articles par ordre descendant des prix ?

-- 08) Afficher le nom et prénom des clients n°3 ?

-- 09) Afficher le nom et prénom des clients n°3 et n°5 ?

-- 10) Afficher le nom et prénom des clients n°3, n°5, n°6 et n°8 ?

-- 11) Les clients de la ville de Saida ?

-- 12) Les clients qui ne sont pas de SBA ?

-- 13) Les clients dont la ville commence par 's' ?

-- 14) Les clients dont le nom ne commence pas par 'm' ?

-- 15) Les clients dont le nom se termine par 'i' ?

-- 16) Les clients dont le nom ne se termine pas par 'i' ?

-- 17) Les clients qui sont de Saida ou de Mascara ?

-- 18) Les clients qui ne sont ni d'Alger ni d'Oran ?

-- 19) Les articles dont le prix dépasse 50000 ?

-- 20) Le client qui a fait la commande n°2 ?

-- 21) Les articles du bon de commande n°1 (numéro, désignation, prix et quantité commandée) ?

-- 22) Les clients qui ont fait une commande ?

-- 23) Les articles commandés ?

-- 24) Total des quantités commandées par article ?

-- 25) Calculer les montants des articles du bon de commande n°7 ?

-- 26) Les clients qui n'ont passé aucune commande ?

-- 27) Les articles dont les quantités commandées sont plus que 2 ?

-- 28) Les clients qui ont acheté une souris ?

-- 29) Les clients qui n'ont pas acheté de clavier ?

-- 30) Les clients qui ont acheté un clavier ou une souris ?

-- 31) Les clients qui ont acheté un clavier et une souris ?

-- 32) Les clients qui ont acheté un clavier et jamais une souris ?

-- 33) Les clients qui ont acheté uniquement le produit clavier ?

-- 34) Combien d'articles y a-t-il dans le bon de commande n°5 ?

-- 35) Combien d'articles y a-t-il dans chaque bon de commande ?

-- 36) Combien de clients ont acheté une imprimante ?

-- 37) Combien de produits différents a acheté le client n°6 ?

-- 38) Donner le total du bon de commande n°7 ?

-- 39) Donner le total pour chaque bon de commande ?

-- 40) Donner le total des achats du client n°6 ?

-- 41) Donner le total des achats par client ?
""".trimIndent()

    val plsqlTour = """
-- PL/SQL : exemples à exécuter et modifier
SET SERVEROUTPUT ON

-- 1) Variables, %TYPE et SELECT … INTO
DECLARE
    v_nom   client.nom%TYPE;
    v_ville client.ville%TYPE;
BEGIN
    SELECT nom, ville INTO v_nom, v_ville FROM client WHERE num_cli = 1;
    DBMS_OUTPUT.PUT_LINE(v_nom || ' habite à ' || v_ville);
EXCEPTION
    WHEN NO_DATA_FOUND THEN
        DBMS_OUTPUT.PUT_LINE('Client introuvable');
END;
/

-- 2) Curseur explicite
DECLARE
    CURSOR c_articles IS SELECT designation, prix FROM article ORDER BY prix DESC;
    r c_articles%ROWTYPE;
BEGIN
    OPEN c_articles;
    LOOP
        FETCH c_articles INTO r;
        EXIT WHEN c_articles%NOTFOUND;
        DBMS_OUTPUT.PUT_LINE(c_articles%ROWCOUNT || '. ' || r.designation || ' : ' || r.prix);
    END LOOP;
    CLOSE c_articles;
END;
/

-- 3) Fonction stockée
CREATE OR REPLACE FUNCTION total_commande (p_cmd IN NUMBER) RETURN NUMBER IS
    v_total NUMBER;
BEGIN
    SELECT SUM(l.qte * a.prix) INTO v_total
    FROM ligne_cmd l JOIN article a ON a.num_art = l.num_art
    WHERE l.num_cmd = p_cmd;
    RETURN NVL(v_total, 0);
END total_commande;
/

SELECT num_cmd, total_commande(num_cmd) AS total FROM commande ORDER BY num_cmd;

-- 4) Déclencheur
CREATE OR REPLACE TRIGGER trg_qte_positive
BEFORE INSERT OR UPDATE ON ligne_cmd
FOR EACH ROW
BEGIN
    IF :NEW.qte <= 0 THEN
        RAISE_APPLICATION_ERROR(-20001, 'La quantité doit être positive');
    END IF;
END;
/

-- Essayez : cette ligne doit être refusée par le déclencheur
INSERT INTO ligne_cmd VALUES (11, 5, 0);
""".trimIndent()
}
