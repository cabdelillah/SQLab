// The results beside the editor: one table per query, then the script output (messages, ORA errors
// with their hints, DBMS_OUTPUT), like SQL Developer's Query Result and Script Output.
import * as vscode from 'vscode';

const esc = (s: unknown) => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]!));
const numeric = /^-?\d+([.,]\d+)?$/;

export class ResultsPanel {
  private static panel: vscode.WebviewPanel | undefined;
  private static onLine: (line: number) => void = () => {};

  static show(result: any, db: string, millis: number, onLine: (line: number) => void) {
    ResultsPanel.onLine = onLine;
    if (!ResultsPanel.panel) {
      ResultsPanel.panel = vscode.window.createWebviewPanel('sqlabResults', 'SQLab Results',
        { viewColumn: vscode.ViewColumn.Beside, preserveFocus: true }, { enableScripts: true, retainContextWhenHidden: true });
      ResultsPanel.panel.onDidDispose(() => { ResultsPanel.panel = undefined; });
      ResultsPanel.panel.webview.onDidReceiveMessage(m => { if (m?.line) ResultsPanel.onLine(m.line); });
    } else {
      ResultsPanel.panel.reveal(vscode.ViewColumn.Beside, true);
    }
    ResultsPanel.panel.webview.html = ResultsPanel.html(result, db, millis);
  }

  private static html(r: any, db: string, millis: number): string {
    const nonce = Math.random().toString(36).slice(2);
    const grids = (r.grids as any[]).map((g, i) => {
      const head = `<tr><th class="n">#</th>${g.columns.map((c: string) => `<th>${esc(c.toUpperCase())}</th>`).join('')}</tr>`;
      const rows = (g.rows as any[][]).map((row, k) => `<tr><td class="n">${k + 1}</td>${row.map(v =>
        v === null ? '<td class="null">(null)</td>' : `<td class="${numeric.test(v) ? 'num' : ''}">${esc(v)}</td>`).join('')}</tr>`).join('');
      const more = g.totalRows > g.rows.length ? ` · first ${g.rows.length} shown` : '';
      return `<section>
        <div class="meta"><a class="line" data-line="${g.line}">line ${g.line}</a> · ${g.totalRows} row${g.totalRows === 1 ? '' : 's'}${more} · ${g.millis} ms
          ${r.grids.length > 1 ? `<span class="badge">${i + 1}/${r.grids.length}</span>` : ''}</div>
        <div class="scroll"><table>${head}${rows}</table></div></section>`;
    }).join('');
    const log = (r.log as any[]).map(l => {
      const line = l.line ? `<a class="line" data-line="${l.line}">${l.line}</a>` : '<span class="line"></span>';
      const hint = l.hint ? `<div class="hint">${esc(l.hint)}</div>` : '';
      return `<div class="log ${l.kind.toLowerCase()}">${line}<div><pre>${esc(l.text)}</pre>${hint}</div></div>`;
    }).join('');
    return `<!DOCTYPE html><html><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'nonce-${nonce}';">
<style>
  body { font-family: var(--vscode-font-family); font-size: var(--vscode-font-size); color: var(--vscode-foreground); padding: 8px 12px; }
  header { display: flex; gap: 10px; align-items: baseline; margin-bottom: 10px; color: var(--vscode-descriptionForeground); }
  header b { color: var(--vscode-foreground); }
  .ok { color: var(--vscode-testing-iconPassed, #3a3); } .bad { color: var(--vscode-errorForeground); }
  section { margin-bottom: 18px; }
  .meta { color: var(--vscode-descriptionForeground); margin-bottom: 4px; }
  .badge { margin-left: 6px; padding: 0 6px; border-radius: 8px; background: var(--vscode-badge-background); color: var(--vscode-badge-foreground); }
  .scroll { overflow: auto; max-height: 60vh; border: 1px solid var(--vscode-panel-border); border-radius: 4px; }
  table { border-collapse: collapse; font-family: var(--vscode-editor-font-family); font-size: var(--vscode-editor-font-size); }
  th { position: sticky; top: 0; background: var(--vscode-editorGroupHeader-tabsBackground); text-align: left; font-weight: 600; }
  th, td { padding: 3px 10px; border-bottom: 1px solid var(--vscode-panel-border); white-space: nowrap; }
  tr:nth-child(even) td { background: var(--vscode-list-hoverBackground); }
  td.num { text-align: right; } td.null { color: var(--vscode-disabledForeground); font-style: italic; }
  th.n, td.n { color: var(--vscode-descriptionForeground); text-align: right; }
  .log { display: grid; grid-template-columns: 34px 1fr; gap: 6px; padding: 4px 0; border-bottom: 1px solid var(--vscode-panel-border); }
  .log pre { margin: 0; white-space: pre-wrap; font-family: var(--vscode-editor-font-family); }
  .log.error pre { color: var(--vscode-errorForeground); }
  .log.warning pre { color: var(--vscode-editorWarning-foreground); }
  .log.info pre, .log.message pre { color: var(--vscode-descriptionForeground); }
  .hint { margin-top: 2px; color: var(--vscode-foreground); }
  .hint::before { content: "→ "; color: var(--vscode-descriptionForeground); }
  a.line { color: var(--vscode-textLink-foreground); cursor: pointer; text-align: right; }
  h3 { font-size: 12px; text-transform: uppercase; letter-spacing: .06em; color: var(--vscode-descriptionForeground); margin: 14px 0 4px; }
</style></head><body>
<header><b>${esc(db)}</b><span class="${r.hasErrors ? 'bad' : 'ok'}">${r.hasErrors ? 'finished with errors' : 'done'}</span><span>${millis} ms</span></header>
${grids}
${log ? `<h3>Script output</h3>${log}` : ''}
<script nonce="${nonce}">
  const vscode = acquireVsCodeApi();
  document.querySelectorAll('a.line').forEach(a => a.addEventListener('click', () => vscode.postMessage({ line: Number(a.dataset.line) })));
</script>
</body></html>`;
  }
}
