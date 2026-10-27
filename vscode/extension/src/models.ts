// The Merise models of the open database, as in the app's Models tab: the MCD as a diagram
// (entities, associations, cardinalities) and the MLD in the course notation TABLE (_key_, #fk).
import * as vscode from 'vscode';

const esc = (s: unknown) => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]!));

type Kind = 'mcd' | 'mld';
interface Pt { x: number; y: number }

// same grid as the app: one entity per cell, related entities in neighbouring cells
const ENTITY_W = 170, CELL_W = 380, CELL_H = 270, HEAD_H = 28, ROW_H = 19;

function layout(mcd: any) {
  const names: string[] = mcd.entities.map((e: any) => e.name);
  const links = new Map<string, string[]>(names.map(n => [n, mcd.associations.flatMap((a: any) =>
    a.legs.some((l: any) => l.entity.toUpperCase() === n.toUpperCase()) ? a.legs.map((l: any) => l.entity) : [])]));
  // breadth-first from the most connected entity, so neighbours land in adjacent cells
  const order: string[] = [];
  const remaining = [...names].sort((a, b) => (links.get(b)?.length ?? 0) - (links.get(a)?.length ?? 0));
  while (remaining.length) {
    const queue = [remaining.shift()!];
    while (queue.length) {
      const n = queue.shift()!;
      order.push(n);
      for (const l of links.get(n) ?? []) {
        const i = remaining.findIndex(r => r.toUpperCase() === l.toUpperCase());
        if (i >= 0) queue.push(remaining.splice(i, 1)[0]);
      }
    }
  }
  const cols = Math.max(1, Math.ceil(Math.sqrt(order.length)));
  const rows = Math.max(1, Math.ceil(order.length / cols));
  const ent = new Map<string, Pt>(order.map((n, i) => [n.toUpperCase(), { x: ((i % cols) + 0.5) * CELL_W, y: (Math.floor(i / cols) + 0.5) * CELL_H }]));
  const used = new Map<string, number>();
  const assoc = new Map<string, Pt>();
  for (const a of mcd.associations) {
    const pts = (a.legs as any[]).map(l => ent.get(l.entity.toUpperCase())).filter(Boolean) as Pt[];
    let p: Pt = pts.length ? { x: pts.reduce((s, q) => s + q.x, 0) / pts.length, y: pts.reduce((s, q) => s + q.y, 0) / pts.length } : { x: 0, y: 0 };
    if (pts.length >= 2 && pts.every(q => q.x === pts[0].x && q.y === pts[0].y)) p = { x: p.x, y: p.y - CELL_H * 0.42 };   // reflexive
    // several associations between the same entities: fan them out
    const key = `${Math.round(p.x / 20)},${Math.round(p.y / 20)}`;
    const n = used.get(key) ?? 0; used.set(key, n + 1);
    if (n > 0) p = { x: p.x, y: p.y + (n % 2 === 1 ? 1 : -1) * 46 * Math.ceil(n / 2) };
    assoc.set(a.id, p);
  }
  return { ent, assoc, width: CELL_W * cols, height: CELL_H * rows };
}

/** Where the segment from the box centre [c] towards [to] leaves the box. */
function edge(c: Pt, w: number, h: number, to: Pt): Pt {
  const dx = to.x - c.x, dy = to.y - c.y;
  if (!dx && !dy) return c;
  const t = Math.min(dx ? (w / 2) / Math.abs(dx) : Infinity, dy ? (h / 2) / Math.abs(dy) : Infinity);
  return { x: c.x + dx * t, y: c.y + dy * t };
}

function mcdSvg(mcd: any, names: Record<string, string>): string {
  if (!mcd.entities.length) return '<p class="empty">This database has no tables yet: create some, then come back.</p>';
  const L = layout(mcd);
  const boxH = (e: any) => HEAD_H + 8 + e.attributes.length * ROW_H;
  // a node that lands on an entity box (the average of its entities can be one of them) moves above it
  for (const [id, p] of L.assoc) {
    for (const e of mcd.entities) {
      const c = L.ent.get(e.name.toUpperCase())!;
      const h = boxH(e);
      if (Math.abs(p.x - c.x) < ENTITY_W / 2 + 20 && Math.abs(p.y - c.y) < h / 2 + 20) {
        L.assoc.set(id, { x: p.x, y: c.y - h / 2 - 34 });
        break;
      }
    }
  }
  const byName = new Map<string, any>(mcd.entities.map((e: any) => [e.name.toUpperCase(), e]));
  const lines: string[] = [], labels: string[] = [], boxes: string[] = [], ovals: string[] = [];
  for (const a of mcd.associations) {
    const p = L.assoc.get(a.id)!;
    const name = names[a.id] || a.name;
    // a specialisation is a small round node (P partition, X exclusion), without cardinalities
    const w = a.isa ? 34 : Math.max(90, name.length * 8 + 30, ...a.attributes.map((t: string) => t.length * 7 + 26));
    const h = a.isa ? 34 : 30 + a.attributes.length * 15;
    a.legs.forEach((l: any, i: number) => {
      const e = byName.get(l.entity.toUpperCase()); const c = L.ent.get(l.entity.toUpperCase());
      if (!e || !c) return;
      // a reflexive association draws its two legs to the two upper corners
      const target = a.legs.length === 2 && a.legs[0].entity.toUpperCase() === a.legs[1].entity.toUpperCase()
        ? { x: c.x + (i === 0 ? -ENTITY_W / 4 : ENTITY_W / 4), y: c.y } : c;
      const from = edge(target, ENTITY_W, boxH(e), p);
      lines.push(`<line x1="${p.x}" y1="${p.y}" x2="${from.x}" y2="${from.y}" class="link"/>`);
      if (a.isa || !l.cardinality) return;
      // the cardinality sits by the entity, beside the line
      const len = Math.hypot(p.x - from.x, p.y - from.y) || 1;
      const ux = (p.x - from.x) / len, uy = (p.y - from.y) / len;
      const lx = from.x + ux * 22 - uy * 12, ly = from.y + uy * 22 + ux * 12 + 4;
      labels.push(`<text x="${lx}" y="${ly}" class="card" text-anchor="middle">${esc(l.cardinality)}</text>`);
    });
    if (a.isa) {
      ovals.push(`<g class="isa"><title>${a.constraint === 'P' ? 'Partition: exactly one sub-type' : 'Exclusion: at most one sub-type'}</title>
        <circle cx="${p.x}" cy="${p.y}" r="17"/><text x="${p.x}" y="${p.y + 5}" text-anchor="middle">${esc(a.constraint ?? '')}</text></g>`);
      continue;
    }
    ovals.push(`<g class="assoc" data-id="${esc(a.id)}"><title>Click to name this association</title>
      <rect x="${p.x - w / 2}" y="${p.y - h / 2}" width="${w}" height="${h}" rx="${Math.min(h / 2, 18)}"/>
      <text x="${p.x}" y="${p.y - h / 2 + 20}" text-anchor="middle" class="aname">${esc(name)}</text>
      ${a.attributes.map((t: string, k: number) => `<text x="${p.x}" y="${p.y - h / 2 + 36 + k * 15}" text-anchor="middle" class="aattr">${esc(t)}</text>`).join('')}</g>`);
  }
  for (const e of mcd.entities) {
    const c = L.ent.get(e.name.toUpperCase())!;
    const h = boxH(e), x = c.x - ENTITY_W / 2, y = c.y - h / 2;
    boxes.push(`<g class="entity"><rect x="${x}" y="${y}" width="${ENTITY_W}" height="${h}" rx="6"/>
      <rect x="${x}" y="${y}" width="${ENTITY_W}" height="${HEAD_H}" rx="6" class="head"/><rect x="${x}" y="${y + HEAD_H - 6}" width="${ENTITY_W}" height="6" class="head"/>
      <text x="${c.x}" y="${y + 19}" text-anchor="middle" class="ename">${esc(e.name.toUpperCase())}</text>
      ${e.attributes.map((a: any, k: number) => `<text x="${x + 12}" y="${y + HEAD_H + 18 + k * ROW_H}" class="attr ${a.identifier ? 'id' : ''}">${esc(a.name.toLowerCase())}</text>`).join('')}</g>`);
  }
  return `<svg id="mcd" viewBox="0 0 ${L.width} ${L.height}" xmlns="http://www.w3.org/2000/svg">
    ${lines.join('')}${ovals.join('')}${boxes.join('')}${labels.join('')}</svg>`;
}

function mldHtml(mld: any): string {
  if (!mld.tables.length) return '<p class="empty">This database has no tables yet.</p>';
  const rows = mld.tables.map((t: any) => `<div class="mldline"><b>${esc(t.name.toUpperCase())}</b> (${t.columns.map((c: any) => {
    const name = c.primaryKey ? `<u class="pk">${esc(c.name.toLowerCase())}</u>` : esc(c.name.toLowerCase());
    return c.references ? `<span class="fk" title="→ ${esc(String(c.references).toUpperCase())}">#${name}</span>` : name;
  }).join(', ')})</div>`).join('');
  const fks = mld.tables.flatMap((t: any) => t.columns.filter((c: any) => c.references)
    .map((c: any) => `<li><code>${esc(t.name.toUpperCase())}.${esc(c.name.toLowerCase())}</code> → <code>${esc(String(c.references).toUpperCase())}</code></li>`));
  return `${rows}<p class="legend"><u class="pk">underlined</u>: primary key · <span class="fk">#</span>: foreign key</p>
    ${fks.length ? `<h3>Foreign keys</h3><ul>${fks.join('')}</ul>` : ''}`;
}

export class ModelsPanel {
  private static panel: vscode.WebviewPanel | undefined;
  private static kind: Kind = 'mcd';
  private static source: () => { engine: any; db: string; names: Record<string, string> } | undefined;
  private static rename: (db: string, id: string, current: string) => Promise<void>;

  static init(source: typeof ModelsPanel.source, rename: typeof ModelsPanel.rename) {
    ModelsPanel.source = source;
    ModelsPanel.rename = rename;
  }

  static show(kind: Kind) {
    ModelsPanel.kind = kind;
    if (!ModelsPanel.panel) {
      ModelsPanel.panel = vscode.window.createWebviewPanel('sqlabModels', 'SQLab Models', { viewColumn: vscode.ViewColumn.Beside, preserveFocus: true },
        { enableScripts: true, retainContextWhenHidden: true });
      ModelsPanel.panel.onDidDispose(() => { ModelsPanel.panel = undefined; });
      ModelsPanel.panel.webview.onDidReceiveMessage(async m => {
        const src = ModelsPanel.source();
        if (m?.kind) { ModelsPanel.kind = m.kind; ModelsPanel.refresh(); }
        if (m?.copy && src) { await vscode.env.clipboard.writeText(src.engine.mld().text); vscode.window.setStatusBarMessage('SQLab: MLD copied.', 2500); }
        if (m?.rename && src) {
          const a = (src.engine.mcd().associations as any[]).find(x => x.id === m.rename);
          if (a) { await ModelsPanel.rename(src.db, a.id, src.names[a.id] ?? ''); ModelsPanel.refresh(); }
        }
      });
    } else {
      ModelsPanel.panel.reveal(undefined, true);
    }
    ModelsPanel.refresh();
  }

  /** After a run or a database switch: the models follow the database. */
  static refresh() {
    const p = ModelsPanel.panel;
    const src = ModelsPanel.source?.();
    if (!p || !src) return;
    const kind = ModelsPanel.kind;
    p.title = kind === 'mcd' ? `MCD · ${src.db}` : `MLD · ${src.db}`;
    let body: string;
    try {
      body = kind === 'mcd' ? mcdSvg(src.engine.mcd(), src.names) : mldHtml(src.engine.mld());
    } catch (e: any) {
      body = `<p class="empty">${esc(e?.message ?? e)}</p>`;
    }
    p.webview.html = ModelsPanel.html(kind, src.db, body);
  }

  private static html(kind: Kind, db: string, body: string): string {
    const nonce = Math.random().toString(36).slice(2);
    const hint = kind === 'mcd'
      ? 'Pinch to zoom, slide or drag to move, double-click to fit. Click an association to name it (usually a verb). Minimums on the n side can\'t be read from the tables: shown as 0,n.'
      : 'Relational model as on exercise sheets.';
    return `<!DOCTYPE html><html><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'nonce-${nonce}';">
<style>
  body { font-family: var(--vscode-font-family); font-size: var(--vscode-font-size); color: var(--vscode-foreground); padding: 8px 14px; }
  header { display: flex; gap: 8px; align-items: center; margin-bottom: 6px; }
  header .db { font-weight: 600; margin-right: 8px; }
  .pill { padding: 3px 12px; border-radius: 12px; cursor: pointer; border: 1px solid var(--vscode-panel-border); background: none; color: var(--vscode-foreground); }
  .pill.on { background: var(--vscode-button-background); color: var(--vscode-button-foreground); border-color: transparent; }
  .tools { margin-left: auto; display: flex; gap: 4px; }
  .tools button { padding: 2px 9px; border-radius: 3px; border: none; cursor: pointer; background: var(--vscode-button-secondaryBackground); color: var(--vscode-button-secondaryForeground); }
  .hint { color: var(--vscode-descriptionForeground); font-size: 12px; margin: 0 0 8px; }
  .canvas { overflow: hidden; border: 1px solid var(--vscode-panel-border); border-radius: 6px; height: calc(100vh - 110px); touch-action: none; }
  .canvas svg { display: block; width: 100%; height: 100%; cursor: grab; font-family: var(--vscode-editor-font-family); }
  .canvas svg.dragging { cursor: grabbing; }
  .link { stroke: var(--vscode-descriptionForeground); stroke-width: 1.4; }
  .entity rect { fill: var(--vscode-editor-background); stroke: var(--vscode-charts-green, #4c9); stroke-width: 1.4; }
  .entity rect.head { fill: color-mix(in srgb, var(--vscode-charts-green, #4c9) 22%, var(--vscode-editor-background)); stroke: none; }
  .ename { font-weight: 700; font-size: 13px; fill: var(--vscode-foreground); }
  .attr { font-size: 12px; fill: var(--vscode-foreground); } .attr.id { text-decoration: underline; font-weight: 600; }
  .assoc rect { fill: color-mix(in srgb, var(--vscode-charts-orange, #e90) 30%, var(--vscode-editor-background)); stroke: var(--vscode-charts-orange, #e90); stroke-width: 1.4; }
  .assoc { cursor: pointer; } .assoc:hover rect { stroke-width: 2.4; }
  .aname { font-weight: 600; font-size: 12px; fill: var(--vscode-foreground); } .aattr { font-size: 11px; fill: var(--vscode-descriptionForeground); }
  .card { font-size: 11px; font-weight: 700; fill: var(--vscode-charts-blue, #59f); }
  .isa circle { fill: var(--vscode-editor-background); stroke: var(--vscode-charts-purple, #b7f); stroke-width: 2; }
  .isa text { font-weight: 700; font-size: 14px; fill: var(--vscode-charts-purple, #b7f); }
  .mldline { font-family: var(--vscode-editor-font-family); font-size: calc(var(--vscode-editor-font-size) + 1px); padding: 5px 0; border-bottom: 1px solid var(--vscode-panel-border); }
  .fk { color: var(--vscode-charts-blue, #59f); }
  .pk { color: var(--vscode-charts-green, #4c9); font-weight: 600; }
  .legend, .empty { color: var(--vscode-descriptionForeground); }
  h3 { font-size: 11px; text-transform: uppercase; letter-spacing: .06em; color: var(--vscode-descriptionForeground); margin-top: 16px; }
  code { font-family: var(--vscode-editor-font-family); }
</style></head><body>
<header><span class="db">${esc(db)}</span>
  <button class="pill ${kind === 'mcd' ? 'on' : ''}" data-kind="mcd">MCD</button><button class="pill ${kind === 'mld' ? 'on' : ''}" data-kind="mld">MLD</button>
  <span class="tools">${kind === 'mcd' ? '<button id="out">−</button><button id="fit">Fit</button><button id="in">+</button>' : '<button id="copy">Copy MLD</button>'}</span></header>
<p class="hint">${esc(hint)}</p>
${kind === 'mcd' ? `<div class="canvas" id="canvas">${body}</div>` : body}
<script nonce="${nonce}">
  const vscode = acquireVsCodeApi();
  document.querySelectorAll('[data-kind]').forEach(b => b.addEventListener('click', () => vscode.postMessage({ kind: b.dataset.kind })));
  document.querySelectorAll('.assoc').forEach(g => g.addEventListener('click', () => vscode.postMessage({ rename: g.dataset.id })));
  document.getElementById('copy')?.addEventListener('click', () => vscode.postMessage({ copy: true }));
  // pan and zoom by moving the viewBox: trackpad pinch (a wheel event with ctrlKey) zooms around the
  // fingers, two-finger scroll and dragging the background move, double-click fits
  const svg = document.getElementById('mcd');
  if (svg) {
    const W = svg.viewBox.baseVal.width, H = svg.viewBox.baseVal.height, PAD = 24;
    let vb = { x: -PAD, y: -PAD, w: W + 2 * PAD, h: H + 2 * PAD };
    const set = () => svg.setAttribute('viewBox', vb.x + ' ' + vb.y + ' ' + vb.w + ' ' + vb.h);
    const fit = () => { vb = { x: -PAD, y: -PAD, w: W + 2 * PAD, h: H + 2 * PAD }; set(); };
    const unit = () => 1 / (svg.getScreenCTM()?.a || 1);   // diagram units per screen pixel
    const toSvg = (cx, cy) => { const p = svg.createSVGPoint(); p.x = cx; p.y = cy; return p.matrixTransform(svg.getScreenCTM().inverse()); };
    const zoomAt = (f, cx, cy) => {
      const nw = vb.w / f;
      if (nw < 60 || nw > (W + 2 * PAD) * 8) return;
      const p = toSvg(cx, cy);
      vb = { x: p.x - (p.x - vb.x) / f, y: p.y - (p.y - vb.y) / f, w: nw, h: vb.h / f };
      set();
    };
    const centre = () => { const r = svg.getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; };
    svg.addEventListener('wheel', e => {
      e.preventDefault();
      if (e.ctrlKey) zoomAt(Math.exp(-e.deltaY * 0.01), e.clientX, e.clientY);
      else { const u = unit(); vb.x += e.deltaX * u; vb.y += e.deltaY * u; set(); }
    }, { passive: false });
    let drag = null;
    svg.addEventListener('pointerdown', e => {
      if (e.target.closest('.assoc')) return;
      drag = { x: e.clientX, y: e.clientY }; svg.setPointerCapture(e.pointerId); svg.classList.add('dragging');
    });
    svg.addEventListener('pointermove', e => {
      if (!drag) return;
      const u = unit(); vb.x -= (e.clientX - drag.x) * u; vb.y -= (e.clientY - drag.y) * u; drag = { x: e.clientX, y: e.clientY }; set();
    });
    const end = () => { drag = null; svg.classList.remove('dragging'); };
    svg.addEventListener('pointerup', end); svg.addEventListener('pointercancel', end);
    svg.addEventListener('dblclick', e => { if (!e.target.closest('.assoc')) fit(); });
    document.getElementById('in')?.addEventListener('click', () => zoomAt(1.25, ...centre()));
    document.getElementById('out')?.addEventListener('click', () => zoomAt(1 / 1.25, ...centre()));
    document.getElementById('fit')?.addEventListener('click', fit);
    fit();
  }
</script></body></html>`;
  }
}
