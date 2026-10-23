// SQLab for VS Code: Oracle SQL and PL/SQL run offline by SQLab's engine (Kotlin compiled to
// JavaScript) on SQLite compiled to WebAssembly (sql.js).
import * as vscode from 'vscode';
import * as fs from 'node:fs';
import * as path from 'node:path';
import initSqlJs from 'sql.js';
import { ResultsPanel } from './results';
import { DbViewer } from './dbviewer';
import { ModelsPanel } from './models';

// eslint-disable-next-line @typescript-eslint/no-require-imports
const kotlin = require('../../engine/build/dist/js/productionLibrary/sqlab-engine.js').dz.kay.sqlab.vscode;

let SQL: any;
let db: any;
let engine: any;
let dbName = 'mydb';
let storage: vscode.Uri;
let output: vscode.OutputChannel;
let status: vscode.StatusBarItem;
let diagnostics: vscode.DiagnosticCollection;
let state: vscode.Memento;

const dbFile = (name: string) => path.join(storage.fsPath, `${name}.db`);

// plain SQL files, and the same files when Oracle's SQL Developer extension has taken them over
const languages = ['sql', 'oracle-sql', 'plsql'];
const isSql = (doc: vscode.TextDocument) => languages.includes(doc.languageId);

function french(): boolean {
  const lang = vscode.workspace.getConfiguration('sqlab').get<string>('language', 'auto');
  return lang === 'fr' || (lang === 'auto' && vscode.env.language.toLowerCase().startsWith('fr'));
}

function applySettings() {
  if (!engine) return;
  engine.setFrench(french());
  engine.setStrict(vscode.workspace.getConfiguration('sqlab').get<boolean>('strictOracle', true));
}

/** A database file that couldn't be read: never written to, so nothing in it is lost. */
let unreadable: string | undefined;

/**
 * Ends the session on the open database. Pending changes are committed first, like the SQLab app
 * and SQL*Plus do when you leave: closing VS Code shouldn't silently lose your INSERTs.
 */
function closeDatabase() {
  if (!engine) return;
  if (engine.inTransaction()) engine.runScript('COMMIT');
  saveDatabase();
  engine.close();
  engine = undefined;
}

/** Opens (or creates) a database file and starts a session on it. */
function openDatabase(name: string) {
  closeDatabase();
  const file = dbFile(name);
  try {
    db = fs.existsSync(file) ? new SQL.Database(fs.readFileSync(file)) : new SQL.Database();
    engine = new kotlin.SqlabEngine(db);
    unreadable = undefined;
  } catch (e: any) {
    // not a SQLite file (empty, half-copied…): say so, leave it alone, and use another database
    vscode.window.showErrorMessage(`SQLab: "${name}.db" can't be opened as a database (${e?.message ?? e}). The file was left untouched.`);
    try { db?.close(); } catch { /* already closed */ }
    if (name !== 'mydb') return openDatabase('mydb');
    unreadable = file;
    db = new SQL.Database();
    engine = new kotlin.SqlabEngine(db);
  }
  dbName = name;
  applySettings();
  saveDatabase();
  state.update('sqlab.database', name);
  updateStatus();
  refreshAllDiagnostics();
  ModelsPanel.refresh();
}

/**
 * Writes the database file. Not while INSERT/UPDATE/DELETE wait for COMMIT (ROLLBACK must still be
 * able to undo them); closeDatabase commits them when you leave. sql.js reopens the database when
 * exporting, so the SQLite settings go back on.
 */
function saveDatabase() {
  if (!engine || engine.inTransaction() || unreadable === dbFile(dbName)) return;
  const bytes: Uint8Array = db.export();
  engine.reopened();
  fs.mkdirSync(storage.fsPath, { recursive: true });
  fs.writeFileSync(dbFile(dbName), bytes);
}

function databases(): string[] {
  if (!fs.existsSync(storage.fsPath)) return [];
  return fs.readdirSync(storage.fsPath).filter(f => f.endsWith('.db')).map(f => f.slice(0, -3)).sort();
}

function updateStatus() {
  const pending = engine?.inTransaction();
  status.text = `$(database) ${dbName}${pending ? '  $(circle-filled) uncommitted' : ''}`;
  status.tooltip = pending
    ? 'Changes wait for COMMIT or ROLLBACK. Like SQL*Plus, they are committed when you switch database or close VS Code. Click to choose another database.'
    : 'SQLab database. Click to choose another one.';
  status.show();
}

// ------------------------------------------------------------------ running

type Mode = 'statement' | 'script';

function run(mode: Mode) {
  const editor = vscode.window.activeTextEditor;
  if (!editor || !engine) return;
  const doc = editor.document;
  const text = doc.getText();
  const sel = editor.selection;
  const started = Date.now();
  let result: any;
  try {
    if (!sel.isEmpty) result = engine.runSelection(text, doc.offsetAt(sel.start), doc.offsetAt(sel.end));
    else if (mode === 'script') result = engine.runScript(text);
    else result = engine.runStatement(text, doc.offsetAt(sel.active));
  } catch (e: any) {
    vscode.window.showErrorMessage(`SQLab: ${e?.message ?? e}`);
    return;
  }
  saveDatabase();
  updateStatus();
  writeOutput(result, doc);
  ResultsPanel.show(result, dbName, Date.now() - started, (line: number) => goToLine(doc, line));
  refreshAllDiagnostics();
  ModelsPanel.refresh();
  offerAnotherDatabase(result);
}

function writeOutput(result: any, doc: vscode.TextDocument) {
  output.appendLine(`── ${path.basename(doc.fileName)} · ${dbName} · ${new Date().toLocaleTimeString()}`);
  for (const l of result.log) {
    const where = l.line ? `[line ${l.line}] ` : '';
    output.appendLine(l.kind === 'OUTPUT' ? l.text : `${where}${l.text}`);
    if (l.hint) output.appendLine(`   → ${l.hint}`);
  }
  output.appendLine('');
}

function goToLine(doc: vscode.TextDocument, line: number) {
  vscode.window.showTextDocument(doc, { preserveFocus: false }).then(ed => {
    const pos = new vscode.Position(Math.max(0, line - 1), 0);
    ed.selection = new vscode.Selection(pos, pos);
    ed.revealRange(new vscode.Range(pos, pos), vscode.TextEditorRevealType.InCenter);
  });
}

/**
 * "Table doesn't exist" on a database that has no tables at all: the student is almost always on the
 * wrong database (mydb instead of commandes). Offer the one that has tables, or the course database.
 */
async function offerAnotherDatabase(result: any) {
  const missing = (result.log as any[]).some(l => l.kind === 'ERROR' && String(l.text).includes('ORA-00942'));
  if (!missing || engine.tables().length > 0) return;
  const others = databases().filter(d => d !== dbName && tableCount(d) > 0);
  const choices = others.includes('commandes') ? ['commandes', ...others.filter(d => d !== 'commandes')] : others;
  const buttons = [...choices.slice(0, 2).map(d => `Use ${d}`), ...(databases().includes('commandes') ? [] : ['Create the course database'])];
  const pick = await vscode.window.showWarningMessage(`"${dbName}" has no tables yet. Did you mean another database?`, ...buttons);
  if (!pick) return;
  if (pick.startsWith('Use ')) openDatabase(pick.slice(4));
  else loadSamples();
}

/** Tables in a database file, without opening a session on it. */
function tableCount(name: string): number {
  try {
    const d = new SQL.Database(fs.readFileSync(dbFile(name)));
    try {
      const r = d.exec("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND substr(name, 1, 6) <> 'sqlab_' AND substr(name, 1, 7) <> 'sqlite_' AND name <> 'dual'");
      return Number(r[0]?.values?.[0]?.[0] ?? 0);
    } finally { d.close(); }
  } catch { return 0; }
}

// ------------------------------------------------------------------ live checks

const timers = new Map<string, NodeJS.Timeout>();

function refreshDiagnostics(doc: vscode.TextDocument) {
  if (!isSql(doc) || !engine) return;
  if (!vscode.workspace.getConfiguration('sqlab').get<boolean>('liveChecks', true)) { diagnostics.delete(doc.uri); return; }
  let problems: any[] = [];
  try { problems = engine.check(doc.getText()); } catch { problems = []; }
  diagnostics.set(doc.uri, problems.map(p => {
    const line = Math.min(Math.max(0, p.line - 1), doc.lineCount - 1);
    const text = doc.lineAt(line);
    const range = new vscode.Range(line, text.firstNonWhitespaceCharacterIndex, line, text.text.length);
    const d = new vscode.Diagnostic(range, p.hint ? `${p.message}\n${p.hint}` : p.message,
      p.error ? vscode.DiagnosticSeverity.Error : vscode.DiagnosticSeverity.Warning);
    d.source = 'SQLab';
    return d;
  }));
}

function scheduleDiagnostics(doc: vscode.TextDocument) {
  const key = doc.uri.toString();
  clearTimeout(timers.get(key));
  timers.set(key, setTimeout(() => refreshDiagnostics(doc), 500));
}

function refreshAllDiagnostics() {
  vscode.workspace.textDocuments.forEach(refreshDiagnostics);
}

// ------------------------------------------------------------------ autocomplete

const kinds: Record<string, vscode.CompletionItemKind> = {
  table: vscode.CompletionItemKind.Class,
  view: vscode.CompletionItemKind.Interface,
  column: vscode.CompletionItemKind.Field,
  field: vscode.CompletionItemKind.Field,
  variable: vscode.CompletionItemKind.Variable,
  keyword: vscode.CompletionItemKind.Keyword,
  function: vscode.CompletionItemKind.Function,
  type: vscode.CompletionItemKind.TypeParameter,
  procedure: vscode.CompletionItemKind.Method,
  sequence: vscode.CompletionItemKind.Constant,
  alias: vscode.CompletionItemKind.Reference,
  attribute: vscode.CompletionItemKind.Property,
};

const completion: vscode.CompletionItemProvider = {
  provideCompletionItems(doc, position) {
    if (!engine) return [];
    const text = doc.getText();
    const res = engine.complete(text, doc.offsetAt(position));
    const range = new vscode.Range(doc.positionAt(res.start), doc.positionAt(res.end));
    return (res.items as any[]).map((s, i) => {
      const item = new vscode.CompletionItem({ label: s.label, description: s.detail ? `${s.kind} · ${s.detail.toLowerCase()}` : s.kind },
        kinds[s.kind] ?? vscode.CompletionItemKind.Text);
      item.insertText = s.insert;
      item.range = range;
      // keep SQLab's order: the context's own suggestions first
      item.sortText = String(i).padStart(4, '0');
      item.filterText = s.label;
      return item;
    });
  },
};

// ------------------------------------------------------------------ databases

async function selectDatabase() {
  const items: vscode.QuickPickItem[] = databases().map(d => ({ label: d, description: d === dbName ? 'open' : '' }));
  items.push({ label: '$(add) New database…' }, { label: '$(book) Create the course sample database (commandes)' });
  const pick = await vscode.window.showQuickPick(items, { placeHolder: 'Database to use' });
  if (!pick) return;
  if (pick.label.startsWith('$(add)')) return newDatabase();
  if (pick.label.startsWith('$(book)')) return loadSamples();
  openDatabase(pick.label);
}

async function newDatabase() {
  const name = await vscode.window.showInputBox({
    prompt: 'Name of the new database',
    validateInput: v => /^[A-Za-z0-9_-]+$/.test(v) ? (databases().includes(v) ? 'A database with that name exists' : null) : 'Letters, digits, _ and - only',
  });
  if (name) openDatabase(name);
}

function loadSamples() {
  if (databases().includes('commandes')) { openDatabase('commandes'); return; }
  openDatabase('commandes');
  const r = engine.runScript(kotlin.sampleDatabaseScript());
  engine.runScript('COMMIT');
  saveDatabase();
  updateStatus();
  refreshAllDiagnostics();
  vscode.window.showInformationMessage(r.hasErrors
    ? 'SQLab: the sample database was created with some errors (see Output).'
    : 'SQLab: database "commandes" created (client, article, commande, ligne_cmd).');
}

/** Names given to MCD associations, per database (like the app's Models tab). */
const assocKey = (db: string) => `sqlab.associations.${db}`;
const associationNames = (db: string) => state.get<Record<string, string>>(assocKey(db)) ?? {};

async function renameAssociation(db: string, id: string, current: string) {
  const name = await vscode.window.showInputBox({ prompt: 'Name of the association (usually a verb: passer, contenir…)', value: current });
  if (name === undefined) return;
  const names = { ...associationNames(db) };
  if (name.trim()) names[id] = name.trim(); else delete names[id];
  await state.update(assocKey(db), names);
}

/** "Use in SQLab" from the .db viewer: open it; a file from elsewhere is copied into .sqlab first. */
function useDatabaseFile(file: string) {
  const name = path.basename(file).replace(/\.(db|sqlite3?)$/i, '').replace(/[^A-Za-z0-9_-]/g, '_');
  if (path.resolve(path.dirname(file)) !== path.resolve(storage.fsPath)) {
    let target = name;
    for (let i = 2; databases().includes(target); i++) target = `${name}_${i}`;
    fs.mkdirSync(storage.fsPath, { recursive: true });
    fs.copyFileSync(file, dbFile(target));
    openDatabase(target);
    vscode.window.showInformationMessage(`SQLab: copied into your project as "${target}" and opened. The original file is unchanged.`);
    return;
  }
  openDatabase(name);
  vscode.window.setStatusBarMessage(`SQLab: using ${name}`, 3000);
}

function transaction(word: 'COMMIT' | 'ROLLBACK') {
  if (!engine) return;
  engine.runScript(word);
  saveDatabase();
  updateStatus();
  vscode.window.setStatusBarMessage(word === 'COMMIT' ? 'Changes committed.' : 'Changes rolled back.', 3000);
}

// ------------------------------------------------------------------ activation

export async function activate(context: vscode.ExtensionContext) {
  state = context.workspaceState;
  const folder = vscode.workspace.workspaceFolders?.[0]?.uri;
  storage = folder ? vscode.Uri.joinPath(folder, '.sqlab') : context.globalStorageUri;
  output = vscode.window.createOutputChannel('SQLab');
  diagnostics = vscode.languages.createDiagnosticCollection('sqlab');
  status = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 100);
  status.command = 'sqlab.selectDatabase';

  ModelsPanel.init(() => engine ? { engine, db: dbName, names: associationNames(dbName) } : undefined, renameAssociation);
  SQL = await initSqlJs({ locateFile: (f: string) => path.join(context.extensionPath, 'dist', f) });
  openDatabase(state.get<string>('sqlab.database') ?? 'mydb');

  context.subscriptions.push(
    output, diagnostics, status,
    vscode.commands.registerCommand('sqlab.runStatement', () => run('statement')),
    vscode.commands.registerCommand('sqlab.runScript', () => run('script')),
    vscode.commands.registerCommand('sqlab.selectDatabase', selectDatabase),
    vscode.commands.registerCommand('sqlab.newDatabase', newDatabase),
    vscode.commands.registerCommand('sqlab.loadSamples', loadSamples),
    vscode.commands.registerCommand('sqlab.showMcd', () => ModelsPanel.show('mcd')),
    vscode.commands.registerCommand('sqlab.showMld', () => ModelsPanel.show('mld')),
    vscode.commands.registerCommand('sqlab.commit', () => transaction('COMMIT')),
    vscode.commands.registerCommand('sqlab.rollback', () => transaction('ROLLBACK')),
    vscode.window.registerCustomEditorProvider(DbViewer.viewType, new DbViewer(() => SQL, kotlin, useDatabaseFile),
      { webviewOptions: { retainContextWhenHidden: true } }),
    vscode.languages.registerCompletionItemProvider(languages.map(language => ({ language })), completion, '.', '%'),
    vscode.workspace.onDidChangeTextDocument(e => scheduleDiagnostics(e.document)),
    vscode.workspace.onDidOpenTextDocument(refreshDiagnostics),
    vscode.workspace.onDidCloseTextDocument(d => diagnostics.delete(d.uri)),
    vscode.workspace.onDidChangeConfiguration(e => { if (e.affectsConfiguration('sqlab')) { applySettings(); refreshAllDiagnostics(); } }),
    { dispose: closeDatabase },
  );
}

export function deactivate() {
  closeDatabase();
}
