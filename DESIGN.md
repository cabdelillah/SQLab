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
- `SYSDATE`, `NVL`, `NVL2`, `TO_CHAR`, `TO_DATE`, `TO_NUMBER`, `DECODE`, `MINUS`, `FETCH FIRST n ROWS ONLY`, `DUAL`.
- Sequences: `CREATE SEQUENCE`, `seq.NEXTVAL`, `seq.CURRVAL`.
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

Not simulated: packages, collections, records types declared with `TYPE … IS RECORD`,
dynamic SQL beyond simple `EXECUTE IMMEDIATE`, user functions called from inside SQL.
The app labels the engine "PL/SQL simulator" so it is never mistaken for real Oracle.
