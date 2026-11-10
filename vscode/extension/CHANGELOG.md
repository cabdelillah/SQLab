# Changelog

## 1.0.11

- Stricter, like Oracle: `INTEGER(3)`, empty or field-list parentheses in a type, stray commas, and nested-table
  columns without `NESTED TABLE … STORE AS` (ORA-22913) are refused.
- Object types: `REF`, `DEREF`, `VALUE`, `IS DANGLING`, `CREATE TYPE t;`, subtypes (`UNDER`, `NOT FINAL`, `TREAT`,
  `IS OF`), methods with `CREATE TYPE BODY`, and `INSERT INTO TABLE (subquery)`.
- `CONNECT BY` hierarchies, `REGEXP_LIKE` / `SUBSTR` / `REPLACE` / `INSTR` / `COUNT`, Explain for UNION / INTERSECT / MINUS.
- PL/SQL: `TYPE … IS RECORD`, collections (`TABLE OF`, `VARRAY`, `INDEX BY`), `BULK COLLECT`, `FORALL`, object
  variables, packages.

## 1.0.10

- Views: `CREATE VIEW v (col, …) AS …` names the columns; `WITH CHECK OPTION` (ORA-01402) and `WITH READ ONLY`
  (ORA-42399).
- INSERT / UPDATE / DELETE through a view on one table change the table underneath, and its triggers fire.
  GROUP BY, DISTINCT and aggregates give ORA-01732, joins ORA-01779, computed columns ORA-01733.

## 1.0.9

- MCD: only the ⓘ button hides or shows the hint and the legend; clicks on the diagram and the text are left alone.

## 1.0.8

- MCD: click the hint or the legend to hide them (the diagram gets the space); the ⓘ button brings them back.

## 1.0.7

- SQL*Plus `BREAK ON column [SKIP n]` and `CLEAR BREAKS`: a column shows its value only when it changes
  (`BREAK ON table_name SKIP 1` before a query on `user_tab_columns` lists each table once).

## 1.0.6

- The data dictionary matches Oracle's: every view has Oracle's columns in Oracle's order (`SELECT * FROM user_tables`
  looks as in SQL*Plus), with row counts, `CREATED` / `LAST_DDL_TIME`, the indexes Oracle makes for primary and unique
  keys, trigger types and events, view text, `USER_TAB_COMMENTS` / `USER_COL_COMMENTS` (from `COMMENT ON`),
  `USER_ERRORS`, `SESSION_PRIVS`, `V$VERSION`.
- `DESC` prints types like SQL*Plus (`NUMBER(38)` for INTEGER, NOT NULL on primary keys).
- `SHOW TABLES` answers like SQL*Plus (SP2-0158) and shows the Oracle query to use.

## 1.0.5

- **HELP** in a script: `HELP` lists every command SQLab runs, with an example; `HELP PLSQL`, `HELP TYPES`,
  `HELP DICTIONARY`… show one topic, and `HELP NVL` or `HELP TRIGGER` finds a command.

## 1.0.4

- **CREATE TYPE**: object types (`AS OBJECT`), `VARRAY(n) OF` and nested tables (`TABLE OF`), as column types or
  `CREATE TABLE t OF type`. Constructors, `c.adr.ville` (read and `UPDATE … SET c.adr.ville =`), `TABLE(c.tels)`
  with `COLUMN_VALUE`, `DESC type`, `DROP TYPE [FORCE]`, and Oracle's errors (ORA-02315, ORA-22909, ORA-02303…).
  Types are listed in the .db viewer.
- **Data dictionary**: `USER_TABLES`, `ALL_TABLES`, `TAB`, `CAT`, `USER_TAB_COLUMNS`, `USER_CONSTRAINTS` (with names and
  `SYS_C` names), `USER_CONS_COLUMNS`, `USER_INDEXES`, `USER_OBJECTS`, `USER_SOURCE`, `USER_TYPES`, `USER_TYPE_ATTRS`,
  `DICTIONARY`… The open database is the schema of the user `SQLAB`.
- MCD: drag an entity, an association or a P/X node to move it; links follow. **Reset layout** puts them back.

## 1.0.3

- MCD: each element has its own look. Entities are green cards with their identifiers first (🔑, underlined).
  Associations are orange ovals, with their attributes in italics. Cardinalities are blue pills beside the link.
  Specialisations are purple **P** / **X** circles, with an arrow to the parent.
- MCD: a reflexive association curves its two legs; a legend above the diagram says what each shape means.

## 1.0.2

- MCD: a composite foreign key is one association, with the right cardinality.
- MCD: specialisations (a sub-type table whose key carries a type column) are shown as one node,
  **P** for a partition or **X** for an exclusion, linked to the parent and its sub-types.
- MCD: association nodes no longer hide behind an entity box.

## 1.0.1

- Pending INSERT/UPDATE/DELETE are committed when you switch database or close VS Code (like
  SQL*Plus and the SQLab app), instead of being lost.
- A `.db` file that isn't a database no longer stops the extension: it is reported and left untouched.
- Oracle date arithmetic: `date - date` gives days, `date ± n` moves the date.
- Row triggers may read their own table on a single-row `INSERT … VALUES`, as in Oracle.
- `SERIAL` (PostgreSQL) now points to `GENERATED ALWAYS AS IDENTITY`.
- After `FROM`, autocomplete offers only tables.

## 1.0.0

First release of SQLab for VS Code.

- Run Oracle SQL and PL/SQL offline: `Ctrl/Cmd+Enter` for the statement under the cursor,
  `Ctrl/Cmd+Shift+Enter` or `F5` for the whole file.
- Results beside the editor, with the script output: messages, `ORA-` errors with a plain hint,
  `DBMS_OUTPUT`.
- Live Oracle checks in Problems, and context-aware autocomplete (tables, columns, record fields…).
- Databases as `.db` files in the project's `.sqlab` folder; the course database **commandes**
  in one click; `.db` files open as a table viewer.
- **SQLab: Show MCD** (diagram, pan and zoom, nameable associations) and **SQLab: Show MLD**.
- Oracle behaviour: transactions with COMMIT/ROLLBACK, `(+)` outer joins, `MERGE`, `LISTAGG`,
  date arithmetic, sequences, constraints, views, procedures, functions and triggers.
