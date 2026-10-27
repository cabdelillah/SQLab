# Changelog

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
