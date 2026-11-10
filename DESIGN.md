# SQLab — design notes

A pocket Oracle-style SQL and PL/SQL workbench for Android and iPhone, fully offline.
Built with Compose Multiplatform; the engine is SQLite (bundled in the app) with an
Oracle compatibility layer and a PL/SQL simulator written in shared Kotlin.

## What we take from desktop IDEs

| Idea | Seen in | How SQLab does it on a phone |
|---|---|---|
| Connections / workspace tree | SQL Developer, DBeaver | **Workspace** screen: databases and script files side by side |
| Worksheet with "Run statement" vs "Run script" | SQL Developer (F9 / F5) | Two run buttons: run the statement under the cursor, or the whole script |
| Script Output panel with DBMS_OUTPUT | SQL Developer | **Output** tab collects messages, errors and DBMS_OUTPUT lines |
| Result grid | all | Scrollable grid, sticky header, NULL shown in grey, copy as CSV |
| Errors with line numbers, click to jump | all | Error line is highlighted in the editor; tap the error to jump there |
| Problems / lint view | VS Code, DataGrip inspections | **Oracle warnings**: code that SQLite accepts but Oracle rejects |
| Autocomplete | DataGrip, SQL Developer | Suggestion strip above the keyboard: keywords, tables, columns, variables |
| Live templates / snippets | DataGrip, VS Code | Snippet menu: CREATE TABLE, anonymous block, cursor loop, procedure, trigger… |
| Code formatter | SQL Developer (Ctrl+F7) | **Format** button: keywords uppercased, one clause per line |
| Database navigator with DDL tab | SQL Developer | **Schema** screen: tables, columns, keys, procedures, triggers, generated DDL |
| Query history | DataGrip, SQL Developer | Per-database history, tap to reload |
| Multiple editor tabs | all | Several scripts open at once |
| DESC / describe | SQL*Plus | `DESC table` works |
| Phone-only addition | — | **Symbol bar**: `; ' ( ) , * = < > % _ :=` one tap away |

## Oracle fidelity on SQLite

The goal: code written for an Oracle exam runs and behaves like Oracle wherever practical.

- Types: `VARCHAR2`, `NUMBER(p,s)`, `DATE`, `CHAR` accepted as is.
- `''` is NULL (Oracle rule). `7/2` gives 3.5 (Oracle), not 3 (SQLite).
- `LIKE` is case-sensitive (Oracle), not case-insensitive (SQLite default).
- `SYSDATE`, `NVL`, `NVL2`, `TO_CHAR`, `TO_DATE`, `TO_NUMBER`, `DECODE`, `MINUS`, `FETCH FIRST n ROWS ONLY`, `DUAL`,
  `LISTAGG … WITHIN GROUP (ORDER BY …)`.
- Old-style outer joins `WHERE a.x = b.x(+)`, rewritten to `LEFT JOIN … ON` (`OuterJoins.kt`), with Oracle's
  errors for misuse (ORA-01719 with OR, ORA-01416 both sides, ORA-25156 mixed with ANSI joins).
- `MERGE INTO … USING … ON (…) WHEN MATCHED THEN UPDATE … [DELETE WHERE …] WHEN NOT MATCHED THEN INSERT …`,
  run as UPDATE + INSERT so triggers fire (`Merge.kt`); ORA-30926 and ORA-38104 like Oracle.
- `UPDATE emp e SET e.sal = …` and `DELETE FROM emp e …` (table aliases, which SQLite spells with AS).
- `SELECT … FOR UPDATE [OF …] [NOWAIT]` runs (one user, nothing to lock); in PL/SQL, cursors declared
  `FOR UPDATE` support `UPDATE/DELETE … WHERE CURRENT OF c` (`ForUpdate.kt`).
- `CREATE USER`, `GRANT`, `REVOKE`, roles: checked and answered like Oracle ("Grant succeeded."), but
  SQLab has a single user, so privileges are not enforced (an info line says so).
- Sequences: `CREATE SEQUENCE`, `seq.NEXTVAL`, `seq.CURRVAL`.
- Views: `CREATE [OR REPLACE] [FORCE] VIEW v [(col, …)] AS … [WITH CHECK OPTION | WITH READ ONLY]`.
  INSERT / UPDATE / DELETE through a view on one table are rewritten onto that table, so its triggers fire
  (`ViewDml.kt`); CHECK OPTION gives ORA-01402, READ ONLY ORA-42399, and GROUP BY / DISTINCT / aggregates
  ORA-01732, joins ORA-01779, computed columns ORA-01733. Join views are read-only in SQLab.
- `ALTER TABLE … ADD CONSTRAINT / DROP CONSTRAINT / MODIFY` (SQLite cannot; SQLab rebuilds the table).
- Dictionary views: `USER_TABLES`, `USER_TAB_COLUMNS`, `USER_OBJECTS`.
- Errors are reported with the Oracle code you would see (`ORA-00942`, `ORA-00001`, `ORA-02291`…).
- Transactions like Oracle: INSERT/UPDATE/DELETE stay pending until `COMMIT`; `ROLLBACK` and
  `ROLLBACK TO SAVEPOINT` undo them; DDL commits first; a failed statement only undoes itself.
  Switching database commits; quitting without COMMIT loses pending changes, as in an Oracle session.

## PL/SQL simulator scope

Anonymous blocks, `DECLARE` section, scalar types, `%TYPE`, `%ROWTYPE`, constants,
`IF/ELSIF/ELSE`, `CASE`, `LOOP/EXIT WHEN`, `WHILE`, numeric `FOR` (with `REVERSE`),
cursor `FOR` loops, explicit cursors with parameters, `OPEN/FETCH/CLOSE`,
`%FOUND %NOTFOUND %ROWCOUNT %ISOPEN`, `SQL%ROWCOUNT`, `SELECT … INTO`,
DML with variables, nested blocks, predefined exceptions, user exceptions,
`RAISE`, `RAISE_APPLICATION_ERROR`, `SQLCODE`, `SQLERRM`, `DBMS_OUTPUT.PUT_LINE/PUT/NEW_LINE`,
`CREATE OR REPLACE PROCEDURE / FUNCTION` with `IN / OUT / IN OUT` parameters,
`EXEC`, functions callable from PL/SQL, and row/statement triggers
(`BEFORE/AFTER INSERT/UPDATE/DELETE`, `FOR EACH ROW`, `:NEW`, `:OLD`, `WHEN`,
`INSERTING/UPDATING/DELETING`).

Your own functions can be called from SQL (`SELECT double_de(sal) FROM emp`).

Also simulated: `TYPE … IS RECORD`, collections (`TABLE OF`, `VARRAY`, `INDEX BY`) with their methods,
`BULK COLLECT` and `FORALL`, variables of `CREATE TYPE` object and collection types, and packages
(`CREATE PACKAGE` / `PACKAGE BODY`; a package's variables live for the session and are reset when any
stored code is recompiled).

Not simulated: `REF CURSOR`, `GOTO`, `RETURNING … INTO`, hand-written object constructors, package
cursors, dynamic SQL beyond simple `EXECUTE IMMEDIATE`. Not in SQL: `PIVOT`.

Object-relational SQL (`engine/ObjectTypes.kt`): `REF` (a REF holds its object table and the row's id;
`REF()`, `DEREF`, `VALUE`, `IS DANGLING`, navigation with the dot), subtypes (`UNDER`, `NOT FINAL`,
`NOT INSTANTIABLE`, `TREAT`, `IS OF`; an object table of the supertype keeps a subtype row's own
attributes in `sqlab_row_types`), and methods (`MEMBER` / `STATIC`, `OVERRIDING`, `CREATE TYPE BODY`).
SQLite can't call PL/SQL, so `obj.method()` in SQL is evaluated like a stored function: once per
distinct object, through `FunctionMaterializer`. `REGEXP_*` functions go the same way, and
`CONNECT BY` (`engine/ConnectBy.kt`) is rewritten into a recursive query, one table per block.
The app labels the engine "PL/SQL simulator" so it is never mistaken for real Oracle.
