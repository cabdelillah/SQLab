# Changelog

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
