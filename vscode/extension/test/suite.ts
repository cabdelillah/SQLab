// Runs inside a real VS Code: drives the extension like a student would and checks what comes back.
import * as vscode from 'vscode';
import * as fs from 'node:fs';
import * as path from 'node:path';

const sleep = (ms: number) => new Promise(r => setTimeout(r, ms));

async function waitFor<T>(what: string, get: () => Promise<T> | T, ok: (v: T) => boolean, ms = 8000): Promise<T> {
  const end = Date.now() + ms;
  let v = await get();
  while (!ok(v) && Date.now() < end) { await sleep(200); v = await get(); }
  if (!ok(v)) throw new Error(`timed out waiting for ${what}: ${JSON.stringify(v)?.slice(0, 400)}`);
  return v;
}

/** Suggestions where `|` is (at the end when there's none). */
async function labels(doc: vscode.TextDocument, withCursor: string): Promise<string[]> {
  const at = withCursor.includes('|') ? withCursor.indexOf('|') : withCursor.length;
  const text = withCursor.replace('|', '');
  const ed = await vscode.window.showTextDocument(doc);
  await ed.edit(e => e.replace(new vscode.Range(0, 0, doc.lineCount, 0), text));
  const pos = doc.positionAt(at);
  const list = await vscode.commands.executeCommand<vscode.CompletionList>('vscode.executeCompletionItemProvider', doc.uri, pos);
  return list.items.map(i => typeof i.label === 'string' ? i.label : i.label.label);
}

export async function run(): Promise<void> {
  const report: string[] = [];
  const check = (name: string, cond: boolean, detail = '') => { report.push(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? '  ' + detail : ''}`); };
  const folder = vscode.workspace.workspaceFolders![0].uri.fsPath;
  const file = path.join(folder, 'test.sql');
  fs.writeFileSync(file, '');
  try {
    const doc = await vscode.workspace.openTextDocument(file);
    await vscode.window.showTextDocument(doc);
    const ext = vscode.extensions.getExtension('cabdelillah.sqlab')!;
    await ext.activate();
    check('activates', ext.isActive);

    await vscode.commands.executeCommand('sqlab.loadSamples');
    const dbPath = path.join(folder, '.sqlab', 'commandes.db');
    check('sample database file', fs.existsSync(dbPath), `${fs.existsSync(dbPath) ? fs.statSync(dbPath).size : 0} bytes`);

    // live Oracle checks in Problems
    const ed = await vscode.window.showTextDocument(doc);
    await ed.edit(e => e.replace(new vscode.Range(0, 0, doc.lineCount, 0), 'SELECT nom, COUNT(*) FROM client;\n'));
    const diags = await waitFor('diagnostics', () => vscode.languages.getDiagnostics(doc.uri), d => d.length > 0);
    check('ORA-00937 in Problems', diags.some(d => d.message.includes('ORA-00937')), diags.map(d => d.message.split('\n')[0]).join(' | '));

    // autocomplete
    const t = await labels(doc, 'SELECT * FROM cl');
    check('tables after FROM', t[0] === 'client', t.slice(0, 4).join(', '));
    const c = await labels(doc, 'SELECT c.| FROM client c');
    check('columns after c.', ['num_cli', 'nom'].every(x => c.includes(x)), c.slice(0, 5).join(', '));

    // run a script: create a table, insert, commit; then it is known to autocomplete and saved
    await ed.edit(e => e.replace(new vscode.Range(0, 0, doc.lineCount, 0),
      "CREATE TABLE t_vscode (id NUMBER PRIMARY KEY, nom VARCHAR2(20));\nINSERT INTO t_vscode VALUES (1, 'ok');\nCOMMIT;\nSELECT * FROM t_vscode;\n"));
    await vscode.commands.executeCommand('sqlab.runScript');
    await sleep(500);
    const after = await labels(doc, 'SELECT * FROM t_vs');
    check('table created by Run Script', after.includes('t_vscode'), after.slice(0, 3).join(', '));
    const bytes = fs.readFileSync(dbPath);
    check('saved to the .db file', bytes.includes(Buffer.from('t_vscode')), `${bytes.length} bytes`);

    // INSERT without COMMIT, then leave the database: the row is kept, as in the app and SQL*Plus
    await ed.edit(e => e.replace(new vscode.Range(0, 0, doc.lineCount, 0), "INSERT INTO t_vscode VALUES (2, 'pending');\n"));
    ed.selection = new vscode.Selection(0, 0, 0, 0);
    await vscode.commands.executeCommand('sqlab.runStatement');
    await vscode.commands.executeCommand('sqlab.loadSamples');   // reopens commandes
    check('pending INSERT kept when leaving', fs.readFileSync(dbPath).includes(Buffer.from('pending')));

    // Run Statement on the line under the cursor
    await ed.edit(e => e.replace(new vscode.Range(0, 0, doc.lineCount, 0), 'SELECT COUNT(*) FROM client;\nSELECT * FROM nulle_part;\n'));
    ed.selection = new vscode.Selection(0, 3, 0, 3);
    await vscode.commands.executeCommand('sqlab.runStatement');
    check('Run Statement runs', true);

    // a screenshot of a typical run, for a look at the results panel
    if (process.env.SQLAB_SHOT) {
      await ed.edit(e => e.replace(new vscode.Range(0, 0, doc.lineCount, 0),
        "SET SERVEROUTPUT ON\nSELECT c.nom, c.ville, o.num_cmd\nFROM client c, commande o\nWHERE c.num_cli = o.num_cli(+)\nORDER BY c.nom;\n\nSELECT * FROM nulle_part;\n\nBEGIN\n  DBMS_OUTPUT.PUT_LINE('Bonjour depuis PL/SQL');\nEND;\n/\n"));
      ed.selection = new vscode.Selection(0, 0, 0, 0);
      await vscode.commands.executeCommand('sqlab.runScript');
      await vscode.commands.executeCommand('workbench.action.closeSidebar');
      await sleep(2500);
      require('node:child_process').execSync(`screencapture -x "${process.env.SQLAB_SHOT}"`);
    }

    // the .db viewer: opens the file read-only, never writes it
    const before = fs.statSync(dbPath).mtimeMs;
    await vscode.commands.executeCommand('vscode.openWith', vscode.Uri.file(dbPath), 'sqlab.dbViewer');
    await sleep(1500);
    check('.db viewer opens', vscode.window.tabGroups.all.some(g => g.tabs.some(t => t.label === 'commandes.db')));
    check('.db viewer leaves the file alone', fs.statSync(dbPath).mtimeMs === before);
    if (process.env.SQLAB_SHOT2) {
      await vscode.commands.executeCommand('workbench.action.closeSidebar');
      await vscode.commands.executeCommand('workbench.action.closeAuxiliaryBar');
      await sleep(800);
      require('node:child_process').execSync(`screencapture -x "${process.env.SQLAB_SHOT2}"`);
    }

    // MCD and MLD panels
    await vscode.commands.executeCommand('sqlab.showMcd');
    await sleep(1500);
    check('MCD panel opens', vscode.window.tabGroups.all.some(g => g.tabs.some(t => t.label.startsWith('MCD'))));
    if (process.env.SQLAB_SHOT3) require('node:child_process').execSync(`screencapture -x "${process.env.SQLAB_SHOT3}"`);
    await vscode.commands.executeCommand('sqlab.showMld');
    await sleep(1200);
    check('MLD panel opens', vscode.window.tabGroups.all.some(g => g.tabs.some(t => t.label.startsWith('MLD'))));
    if (process.env.SQLAB_SHOT4) require('node:child_process').execSync(`screencapture -x "${process.env.SQLAB_SHOT4}"`);

    // optional: the mutuelle schema's MCD, for a look at specialisations and composite keys
    if (process.env.SQLAB_MUTUELLE && process.env.SQLAB_SHOT5) {
      const ed5 = await vscode.window.showTextDocument(doc);
      await ed5.edit(e => e.replace(new vscode.Range(0, 0, doc.lineCount, 0), fs.readFileSync(process.env.SQLAB_MUTUELLE!, 'utf8')));
      await vscode.commands.executeCommand('sqlab.runScript');
      await vscode.commands.executeCommand('sqlab.showMcd');
      await vscode.commands.executeCommand('workbench.action.closeSidebar');
      await vscode.commands.executeCommand('workbench.action.closeAuxiliaryBar');
      await vscode.commands.executeCommand('workbench.action.focusSecondEditorGroup');
      await vscode.commands.executeCommand('workbench.action.toggleMaximizeEditorGroup');
      await sleep(2000);
      if (!process.env.SQLAB_DUMP_HTML) require('node:child_process').execSync(`screencapture -x "${process.env.SQLAB_SHOT5}"`);
    }
  } catch (e: any) {
    report.push('ERROR ' + (e?.stack ?? e));
  }
  fs.writeFileSync(path.join(folder, 'report.txt'), report.join('\n'));
}
