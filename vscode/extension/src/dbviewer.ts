// Opening a .db file shows its tables instead of binary: the list of tables and views on the left,
// the chosen table's columns (Oracle types as written, keys) and rows on the right. Read-only: the
// file is read into memory and never written from here.
import * as vscode from 'vscode';
import * as fs from 'node:fs';
import * as path from 'node:path';

const esc = (s: unknown) => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]!));
const numeric = /^-?\d+([.,]\d+)?$/;
const MAX_ROWS = 500;

interface Column { name: string; type: string; pk: boolean; notNull: boolean; fk?: string }
interface Table { name: string; kind: 'table' | 'view' | 'type'; columns: Column[]; count: number; what?: string }

export class DbViewer implements vscode.CustomReadonlyEditorProvider {
  static readonly viewType = 'sqlab.dbViewer';

  constructor(
    private readonly sql: () => any,
    private readonly kotlin: any,
    private readonly useDatabase: (file: string) => void,
  ) {}

  openCustomDocument(uri: vscode.Uri): vscode.CustomDocument {
    return { uri, dispose: () => {} };
  }

  resolveCustomEditor(doc: vscode.CustomDocument, panel: vscode.WebviewPanel): void {
    panel.webview.options = { enableScripts: true };
    let selected: string | undefined;
    const render = () => { panel.webview.html = this.html(doc.uri, selected); };
    render();
    panel.webview.onDidReceiveMessage(m => {
      if (m?.table) { selected = m.table; render(); }
      if (m?.refresh) render();
      if (m?.use) this.useDatabase(doc.uri.fsPath);
    });
    // runs from the editor rewrite the file: follow them
    const watcher = vscode.workspace.createFileSystemWatcher(new vscode.RelativePattern(path.dirname(doc.uri.fsPath), path.basename(doc.uri.fsPath)));
    watcher.onDidChange(render);
    panel.onDidDispose(() => watcher.dispose());
  }

  /** Tables, views, their columns and row counts, from SQLite's own catalog. */
  private read(file: string): { tables: Table[]; rows?: { columns: string[]; rows: (string | null)[][]; total: number }; error?: string; selected?: string } {
    const SQL = this.sql();
    const db = new SQL.Database(fs.readFileSync(file));
    try {
      const list = db.exec(`SELECT name, type FROM sqlite_master WHERE type IN ('table', 'view')
        AND substr(name, 1, 6) <> 'sqlab_' AND substr(name, 1, 7) <> 'sqlite_' AND name <> 'dual'
        AND name NOT IN ('user_tables', 'user_tab_columns', 'user_objects', 'user_views', 'user_sequences', 'user_constraints', 'user_cons_columns', 'tab', 'cat') ORDER BY type, name`);
      const tables: Table[] = (list[0]?.values ?? []).map(([name, type]: any[]) => {
        const info = db.exec(`PRAGMA table_info("${name}")`)[0]?.values ?? [];
        const fks = db.exec(`PRAGMA foreign_key_list("${name}")`)[0]?.values ?? [];
        const columns: Column[] = info.map((c: any[]) => {
          const fk = fks.find((f: any[]) => String(f[3]).toLowerCase() === String(c[1]).toLowerCase());
          return { name: String(c[1]), type: String(c[2] || ''), notNull: c[3] === 1, pk: c[5] > 0, fk: fk ? `${fk[2]}(${fk[4]})` : undefined };
        });
        const count = Number(db.exec(`SELECT COUNT(*) FROM "${name}"`)[0]?.values?.[0]?.[0] ?? 0);
        return { name: String(name), kind: type === 'view' ? 'view' : 'table', columns, count };
      });
      // CREATE TYPE: object types and collections, kept by SQLab in sqlab_types
      const hasTypes = (db.exec(`SELECT 1 FROM sqlite_master WHERE name = 'sqlab_types'`)[0]?.values ?? []).length > 0;
      const types: Table[] = !hasTypes ? [] : (db.exec(`SELECT name, kind, attrs, elem, lim FROM sqlab_types ORDER BY name`)[0]?.values ?? [])
        .map(([name, kind, attrs, elem, lim]: any[]) => ({
          name: String(name), kind: 'type' as const, count: 0,
          what: kind === 'OBJECT' ? 'object type' : kind === 'VARRAY' ? `VARRAY(${lim}) OF ${elem}` : `TABLE OF ${elem}`,
          columns: kind !== 'OBJECT' ? [] : String(attrs ?? '').split('\n').filter(Boolean)
            .map(l => ({ name: l.slice(0, l.indexOf(' ')), type: l.slice(l.indexOf(' ') + 1), notNull: false, pk: false })),
        }));
      return { tables: [...tables, ...types] };
    } finally {
      db.close();
    }
  }

  /** The rows of [table], formatted the way Oracle (and SQLab) shows them: dates, numbers, NULL. */
  private rows(file: string, table: string) {
    const SQL = this.sql();
    const db = new SQL.Database(fs.readFileSync(file));
    // an in-memory engine on a copy of the file: nothing is written back
    const engine = new this.kotlin.SqlabEngine(db);
    try {
      const r = engine.runScript(`SELECT * FROM "${table.replace(/"/g, '')}" FETCH FIRST ${MAX_ROWS} ROWS ONLY`);
      const g = r.grids[0];
      if (!g) return { error: r.log.map((l: any) => l.text).join('\n') };
      return { columns: g.columns as string[], rows: g.rows as (string | null)[][] };
    } finally {
      engine.close();
    }
  }

  private html(uri: vscode.Uri, selected?: string): string {
    const nonce = Math.random().toString(36).slice(2);
    const file = uri.fsPath;
    let body: string;
    try {
      const { tables } = this.read(file);
      const current = tables.find(t => t.name === selected) ?? tables.find(t => t.kind === 'table') ?? tables[0];
      const link = (t: Table) => `<a class="tbl ${t === current ? 'on' : ''}" data-table="${esc(t.name)}">
          <span class="ic">${t.kind === 'view' ? '◇' : t.kind === 'type' ? '◆' : '▦'}</span><span class="nm">${esc(t.name.toUpperCase())}</span><span class="ct">${t.kind === 'type' ? '' : t.count}</span></a>`;
      const typeList = tables.filter(t => t.kind === 'type');
      const side = tables.filter(t => t.kind !== 'type').map(link).join('') + (typeList.length ? `<div class="grp">Types</div>${typeList.map(link).join('')}` : '');
      let main = '<p class="empty">No tables yet. Create one with CREATE TABLE in a .sql file, or with SQLab: Create the Course Sample Database.</p>';
      if (current?.kind === 'type') {
        // a type: its attributes, or what the collection holds
        main = `<h2>${esc(current.name.toUpperCase())} <span class="meta">${esc(current.what ?? 'type')}</span></h2>` + (current.columns.length
          ? `<h3>Attributes</h3><table class="cols">${current.columns.map(c => `<tr><td class="cn">${esc(c.name)}</td><td>${esc(c.type)}</td></tr>`).join('')}</table>`
          : '') + `<p class="meta">Use it as a column type: CREATE TABLE t (…, x ${esc(current.name.toLowerCase())}). See also SELECT * FROM user_types.</p>`;
      } else if (current) {
        const cols = current.columns.map(c => `<tr><td class="cn">${c.pk ? '<span class="key" title="primary key">🔑</span>' : ''}${esc(c.name.toUpperCase())}</td>
          <td>${esc(c.type.toUpperCase().replace(/\s+\(/, '(').replace(/,\s*/g, ', '))}</td><td>${c.pk ? 'PRIMARY KEY' : c.notNull ? 'NOT NULL' : ''}</td><td>${c.fk ? '→ ' + esc(c.fk.toUpperCase()) : ''}</td></tr>`).join('');
        const data = this.rows(file, current.name) as any;
        const grid = data.error ? `<pre class="err">${esc(data.error)}</pre>` : `<div class="scroll"><table class="grid">
          <tr><th class="n">#</th>${data.columns.map((c: string) => `<th>${esc(c.toUpperCase())}</th>`).join('')}</tr>
          ${data.rows.map((row: (string | null)[], i: number) => `<tr><td class="n">${i + 1}</td>${row.map(v => v === null
            ? '<td class="null">(null)</td>' : `<td class="${numeric.test(v) ? 'num' : ''}">${esc(v)}</td>`).join('')}</tr>`).join('')}
        </table></div>${current.count > MAX_ROWS ? `<p class="meta">First ${MAX_ROWS} of ${current.count} rows.</p>` : ''}`;
        main = `<h2>${esc(current.name.toUpperCase())} <span class="meta">${current.kind} · ${current.count} row${current.count === 1 ? '' : 's'}</span></h2>
          <h3>Columns</h3><table class="cols">${cols}</table>
          <h3>Rows</h3>${grid}`;
      }
      body = `<aside><div class="db">${esc(path.basename(file))}</div>${side}
          <button id="use">Use in SQLab</button><button id="refresh" class="sec">Refresh</button></aside><main>${main}</main>`;
    } catch (e: any) {
      body = `<main><p class="err">This file can't be opened as a database: ${esc(e?.message ?? e)}</p></main>`;
    }
    return `<!DOCTYPE html><html><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'nonce-${nonce}';">
<style>
  body { margin: 0; display: flex; height: 100vh; font-family: var(--vscode-font-family); font-size: var(--vscode-font-size); color: var(--vscode-foreground); }
  aside { width: 220px; flex: none; border-right: 1px solid var(--vscode-panel-border); padding: 10px 6px; overflow: auto; background: var(--vscode-sideBar-background); }
  .db { font-weight: 600; padding: 4px 8px 10px; color: var(--vscode-descriptionForeground); }
  a.tbl { display: flex; gap: 6px; align-items: center; padding: 4px 8px; border-radius: 4px; cursor: pointer; color: var(--vscode-foreground); text-decoration: none; }
  a.tbl:hover { background: var(--vscode-list-hoverBackground); }
  a.tbl.on { background: var(--vscode-list-activeSelectionBackground); color: var(--vscode-list-activeSelectionForeground); }
  .nm { flex: 1; font-family: var(--vscode-editor-font-family); } .ct { color: var(--vscode-descriptionForeground); font-size: 11px; }
  .ic { width: 14px; text-align: center; }
  .grp { font-size: 11px; text-transform: uppercase; letter-spacing: .06em; color: var(--vscode-descriptionForeground); padding: 12px 8px 4px; }
  button { display: block; width: calc(100% - 16px); margin: 14px 8px 0; padding: 5px; border: none; border-radius: 3px; cursor: pointer;
    background: var(--vscode-button-background); color: var(--vscode-button-foreground); }
  button.sec { margin-top: 6px; background: var(--vscode-button-secondaryBackground); color: var(--vscode-button-secondaryForeground); }
  main { flex: 1; overflow: auto; padding: 12px 18px; }
  h2 { margin: 0 0 8px; font-family: var(--vscode-editor-font-family); } h2 .meta { font-weight: normal; font-size: 12px; }
  h3 { font-size: 11px; text-transform: uppercase; letter-spacing: .06em; color: var(--vscode-descriptionForeground); margin: 16px 0 6px; }
  .meta { color: var(--vscode-descriptionForeground); }
  table { border-collapse: collapse; font-family: var(--vscode-editor-font-family); font-size: var(--vscode-editor-font-size); }
  td, th { padding: 3px 12px 3px 6px; border-bottom: 1px solid var(--vscode-panel-border); white-space: nowrap; text-align: left; }
  .cols td:nth-child(n+3) { color: var(--vscode-descriptionForeground); }
  .key { margin-right: 4px; }
  .scroll { overflow: auto; max-height: 70vh; border: 1px solid var(--vscode-panel-border); border-radius: 4px; display: inline-block; max-width: 100%; }
  .grid th { position: sticky; top: 0; background: var(--vscode-editorGroupHeader-tabsBackground); font-weight: 600; }
  .grid tr:nth-child(even) td { background: var(--vscode-list-hoverBackground); }
  td.num { text-align: right; } td.null { color: var(--vscode-disabledForeground); font-style: italic; }
  th.n, td.n { color: var(--vscode-descriptionForeground); text-align: right; }
  .empty, .err { color: var(--vscode-descriptionForeground); } .err { color: var(--vscode-errorForeground); white-space: pre-wrap; }
</style></head><body>${body}
<script nonce="${nonce}">
  const vscode = acquireVsCodeApi();
  document.querySelectorAll('a.tbl').forEach(a => a.addEventListener('click', () => vscode.postMessage({ table: a.dataset.table })));
  document.getElementById('use')?.addEventListener('click', () => vscode.postMessage({ use: true }));
  document.getElementById('refresh')?.addEventListener('click', () => vscode.postMessage({ refresh: true }));
</script></body></html>`;
  }
}
