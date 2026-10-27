# Plan: run SQLab against a real Oracle database

Status: **planned, not started** (written 2026-10-27).

## Why

SQLab is an Oracle emulator on SQLite. It is good for learning, offline work, exam practice and schema design,
but it can't be used for real development:

- programs (JDBC, `oracledb` for Python/Node, Spring, SQL Developer) talk to Oracle over its proprietary network
  protocol, which a SQLab "localhost server" could not speak;
- the engine underneath is SQLite. It has one user, no real concurrency, a PL/SQL subset and approximate types,
  so code that passes in SQLab can still fail on Oracle.

The way to use SQLab for real work is to keep SQLab's editor and tools and let them **run on a real Oracle
database** when one is available. A good local one is Oracle Database 23ai Free in Docker on `localhost:1521`.
SQLab's offline engine stays as the default.

## Goal

In the VS Code extension, a **target** chooser in the status bar offers:

1. **SQLab (offline)**, which is today's behaviour, unchanged;
2. **Oracle: <connection name>**, a real database reached with Oracle's own Node driver.

The same editor, Run Statement / Run Script, results panel, autocomplete, MCD/MLD and HELP work on both. Things only
the emulator can do (PL/SQL debugger, plain-language hints computed by the engine) degrade gracefully on Oracle.

Out of scope for this project: the Android/iOS apps (no supported Oracle driver on mobile), and a SQLab server.

## Building blocks

| Need | Choice | Notes |
|---|---|---|
| Driver | `oracledb` (node-oracledb) **thin mode** | Pure JavaScript, no Oracle Client install. Supports Oracle 12.1+, Easy Connect, TLS, wallets (Autonomous DB). Licence: Apache 2.0 / UPL. |
| Local Oracle for dev and tests | `gvenzl/oracle-free` (23ai) Docker image | Runs on Apple Silicon. Service `FREEPDB1`, port 1521. |
| Passwords | VS Code `SecretStorage` | Never in `settings.json`, never in workspace files, never logged. |
| Script splitting, SQL*Plus commands, HELP, BREAK | The SQLab engine (Kotlin/JS) | Already exported to the extension; needs a few new entry points (below). |

## Architecture

```
extension.ts
  ├─ Target (interface)  run(script | statement) → RunResult, complete(), schema(), commit(), rollback(), close()
  │    ├─ SqlabTarget    wraps today's SqlabEngine (sql.js)
  │    └─ OracleTarget   wraps an oracledb Connection
  ├─ ConnectionStore     profiles in globalState + passwords in SecretStorage
  └─ panels (results, models, db viewer) take a RunResult / schema, no matter the target
```

`RunResult` stays the shape the results panel already shows: grids plus log lines (MESSAGE / OUTPUT / WARNING / ERROR,
with line numbers and hints). Both targets return it.

### What OracleTarget does with a script

1. **Split** with SQLab's `ScriptSplitter` (export `splitScript(text)` from the engine: kind, text, start line). It
   already knows SQL vs PL/SQL units, `/` lines and SQL*Plus commands.
2. For each unit:
   - **SQL**: strip the final `;`, `connection.execute(sql, [], { outFormat: ARRAY, fetchArraySize: 500, maxRows: 5000 })`.
     Queries become grids. DML gives "n rows inserted/updated/deleted". DDL gives Oracle's feedback text ("Table created.").
   - **PL/SQL**: execute the block as written (keeping the `END;`). Then, if SERVEROUTPUT is on, call
     `DBMS_OUTPUT.GET_LINES` and put the lines in the output log.
   - **SQL*Plus commands**, emulated on the client as SQL*Plus does:
     `SET SERVEROUTPUT ON` → `DBMS_OUTPUT.ENABLE(NULL)`; `DESC t` → query `ALL_TAB_COLUMNS` and format like SQLab's DESC;
     `SHOW ERRORS` → `USER_ERRORS`; `SHOW USER` → `SELECT USER FROM dual`; `EXEC x` → `BEGIN x; END;`;
     `PROMPT`, `HELP`, `BREAK ON` and `CLEAR BREAKS` → handled locally (export the BREAK formatting from the engine).
   - After `CREATE PROCEDURE/FUNCTION/TRIGGER/TYPE …` Oracle reports success even with compilation errors. Check
     `USER_ERRORS` for that object and print "Warning: … created with compilation errors" plus the errors, like SQL*Plus.
3. **Errors**: an `oracledb` error carries the real `ORA-xxxxx` code and message. Keep Oracle's text and add SQLab's
   plain-language hint for that code (export a `hintFor(code, statement)` lookup from the engine's error tables), so
   students keep the explanations.
4. **Values**: DATE / TIMESTAMP → the format SQLab shows (`YYYY-MM-DD HH24:MI:SS`); NUMBER → as Oracle prints;
   CLOB → first 4000 characters; BLOB/RAW → "(BLOB n bytes)"; object types → `TYPE(attr, …)` like SQLab's display.

### Transactions

- `autoCommit: false`, like SQL*Plus and SQL Developer.
- Track "uncommitted": set after DML and cleared by COMMIT, ROLLBACK and DDL. Show it in the status bar as today.
- On switching target, closing VS Code or disconnecting with pending changes, **ask** whether to commit or roll back.
  Unlike SQLab's offline databases, nothing is committed silently on a real server.

### Live checks and autocomplete

- Keep SQLab's static checks (GROUP BY, JOIN without ON, missing `;`, …). They need only text plus table and column
  names. Give them the real schema: export `setSchema(json)` so checks and autocomplete read a supplied catalog
  instead of the SQLite one.
- The catalog comes from one query each over `ALL_TABLES`, `ALL_TAB_COLUMNS`, `ALL_SEQUENCES`, `ALL_OBJECTS`, for the
  connected user (optionally a list of extra schemas). Refresh it after DDL and with a manual Refresh.
- Never send the text being typed to the server for checking (no parse round trips while typing).

### MCD / MLD on a real schema

- Merise needs `TableInfo` (columns, PK, FKs, CHECK IN, fixed columns). Build it from `USER_TAB_COLUMNS`,
  `USER_CONSTRAINTS`, `USER_CONS_COLUMNS` (and `SEARCH_CONDITION` for CHECK IN / `= 'X'`). Pass it to a new engine
  export `mcdFromTables(json)` / `mldFromTables(json)`.
- The models panel itself doesn't change.

### Connections

- Command **SQLab: Add Oracle Connection**: name, host, port (1521), service name (FREEPDB1), user, password (to
  SecretStorage), optional TLS / wallet folder for Autonomous Database. Command **Test Connection**.
- Status bar: `SQLab ▸ <target>`; click → pick SQLab database or Oracle connection.
- A **"production" flag** per connection (off by default): red status bar, and confirmation before DROP, TRUNCATE,
  DELETE/UPDATE without WHERE. An optional **read-only** flag: refuse anything but SELECT/WITH/DESC.
- Disconnect on idle (configurable) and on window close. **Cancel** a long query with `connection.break()` (a Stop
  button in the results panel).

### Compare mode (helps SQLab itself)

Command **SQLab: Run on Both**: runs the script on the offline engine and on Oracle and shows the differences
(results, errors, messages). It turns every exercise into a fidelity test for the emulator; differences can be saved as
new engine tests.

## Phases

| # | Phase | Done when |
|---|---|---|
| 0 | **Spike**: bundle `oracledb` thin into the .vsix (esbuild may need it marked external and shipped in `node_modules`; drop `--no-dependencies` for that package). Connect to Docker Oracle Free, run `SELECT 1 FROM dual`. | A packaged .vsix connects on macOS, Windows, Linux. |
| 1 | `Target` interface; SqlabTarget wraps today's code (no behaviour change; all 13 VS Code checks still pass). | Refactor merged, tests green. |
| 2 | ConnectionStore + Add/Test/Remove connection + status bar picker; SecretStorage for passwords. | Connect, switch, disconnect; password never on disk in clear. |
| 3 | OracleTarget run: splitting, SQL, PL/SQL with DBMS_OUTPUT, SQL*Plus commands, errors with hints, value formatting, compile-error warnings. | The course scripts (commandes, mutuelle 01–04) run on Oracle with the same results layout as offline. |
| 4 | Transactions: autoCommit off, uncommitted indicator, commit/rollback prompts, cancel. | No silent commits; Stop works on a long query. |
| 5 | Catalog → live checks + autocomplete (`setSchema`). | Autocomplete lists real tables/columns; checks don't call the server. |
| 6 | MCD/MLD from the Oracle schema (`mcdFromTables`). | Mutuelle schema on Oracle draws the same MCD as offline. |
| 7 | Safety: production and read-only flags, confirmations. | Destructive statements on a production connection need a confirm. |
| 8 | Compare mode. | Differences listed; one click saves a case as an engine test. |
| 9 | Docs (README section, HELP entries), CHANGELOG, Marketplace release 1.1.0. | Published. |

Phases 1–4 are the useful core (≈ a first release); 5–8 can follow one by one.

## Testing

- **Unit**: engine exports (`splitScript`, `hintFor`, `mcdFromTables`) in Kotlin tests.
- **Integration**: the VS Code test runner against `gvenzl/oracle-free` in Docker locally, and as a service container
  in a GitHub Actions job (`ubuntu-latest`). Scripts: the course samples, mutuelle 01–04, error cases (ORA-00942,
  ORA-00001, ORA-02291, PLS-00201), DBMS_OUTPUT, a compile error, COMMIT/ROLLBACK, cancel.
- **Manual**: Autonomous Database (Always Free) with a wallet; Windows and Linux installs of the .vsix.

## Risks and open questions

- **Bundling `oracledb`**: thin mode is pure JS, but the package has dynamic requires for thick mode. Phase 0 settles
  how it ships (external + shipped module is the fallback). It adds a few MB to the .vsix.
- **Old databases**: thin mode needs Oracle 12.1 or later. University servers on 11g would need thick mode (an Oracle
  Instant Client install). Decide whether to support that or document it as unsupported.
- **Network access**: university databases are often behind a VPN; nothing to do in SQLab, but the README should say so.
- **Credentials**: only SecretStorage. Never write a password in settings, logs, the results panel or error reports.
- **Desktop app later**: the JVM desktop build could use JDBC thin (`ojdbc11`, Oracle Free Use Terms allow shipping
  it) with the same Target idea; mobile stays offline-only.
- **Decisions for Kay**: support 11g (thick mode) or not; compare mode in the first release or later; default fetch
  limit (5000 rows like offline?).
