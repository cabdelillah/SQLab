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
  const idCount = (e: any) => e.attributes.filter((a: any) => a.identifier).length;
  // header, identifiers, a divider when there are other attributes, then those
  const boxH = (e: any) => HEAD_H + 10 + e.attributes.length * ROW_H + (idCount(e) && idCount(e) < e.attributes.length ? 6 : 0);
  // a node that lands on an entity box (the average of its entities can be one of them) moves above it
  for (const [id, p] of L.assoc) {
    for (const e of mcd.entities) {
      const c = L.ent.get(e.name.toUpperCase())!;
      const h = boxH(e);
      if (Math.abs(p.x - c.x) < ENTITY_W / 2 + 24 && Math.abs(p.y - c.y) < h / 2 + 24) {
        L.assoc.set(id, { x: p.x, y: c.y - h / 2 - 40 });
        break;
      }
    }
  }
  // nodes are drawn here around their centre; links and cardinalities are drawn by the page script from
  // the model (data-model), so they follow a node while it is dragged
  const nodes: string[] = [], boxes: string[] = [];
  const model: { nodes: Record<string, { x: number; y: number; w: number; h: number }>; links: any[] } = { nodes: {}, links: [] };
  for (const a of mcd.associations) {
    const p = L.assoc.get(a.id)!;
    const key = 'a:' + a.id;
    const name = names[a.id] || a.name;
    const reflexive = a.legs.length === 2 && a.legs[0].entity.toUpperCase() === a.legs[1].entity.toUpperCase();
    a.legs.forEach((l: any, i: number) => {
      if (!L.ent.has(l.entity.toUpperCase())) return;
      model.links.push({ a: key, e: 'e:' + l.entity.toUpperCase(), isa: !!a.isa, arrow: !!a.isa && i === 0, side: reflexive ? (i === 0 ? -1 : 1) : 0, card: a.isa ? '' : (l.cardinality ?? '') });
    });
    if (a.isa) {
      const tip = a.constraint === 'P' ? 'Partition (P): every row is exactly one sub-type' : 'Exclusion (X): a row is at most one sub-type';
      model.nodes[key] = { x: p.x, y: p.y, w: 32, h: 32 };
      nodes.push(`<g class="node isa" data-node="${esc(key)}"><title>${tip}</title><circle cx="0" cy="0" r="16"/>
        <text x="0" y="5" text-anchor="middle">${esc(a.constraint ?? '')}</text></g>`);
      continue;
    }
    // association: an ellipse, its name, its attributes under a divider
    const rx = Math.max(52, name.length * 4.6 + 22, ...a.attributes.map((t: string) => t.length * 3.9 + 22));
    const ry = a.attributes.length ? 18 + a.attributes.length * 8 : 17;
    model.nodes[key] = { x: p.x, y: p.y, w: rx * 2, h: ry * 2 };
    nodes.push(`<g class="node assoc" data-node="${esc(key)}" data-id="${esc(a.id)}"><title>Click to name this association · drag to move it</title>
      <ellipse cx="0" cy="0" rx="${rx}" ry="${ry}"/>
      <text x="0" y="${a.attributes.length ? -ry + 21 : 4}" text-anchor="middle" class="aname">${esc(name)}</text>
      ${a.attributes.length ? `<line x1="${-rx * 0.7}" y1="${-ry + 28}" x2="${rx * 0.7}" y2="${-ry + 28}" class="adiv"/>` : ''}
      ${a.attributes.map((t: string, k: number) => `<text x="0" y="${-ry + 42 + k * 14}" text-anchor="middle" class="aattr">${esc(t)}</text>`).join('')}</g>`);
  }
  for (const e of mcd.entities) {
    const c = L.ent.get(e.name.toUpperCase())!;
    const h = boxH(e), x = -ENTITY_W / 2, y = -h / 2;
    const key = 'e:' + e.name.toUpperCase();
    model.nodes[key] = { x: c.x, y: c.y, w: ENTITY_W, h };
    // identifiers first (key, underlined), a divider, then the other attributes
    const ids = e.attributes.filter((a: any) => a.identifier), rest = e.attributes.filter((a: any) => !a.identifier);
    let ty = y + HEAD_H + 18;
    const rows: string[] = [];
    for (const a of ids) { rows.push(`<text x="${x + 10}" y="${ty}" class="attr id">🔑 <tspan class="idname">${esc(a.name.toLowerCase())}</tspan></text>`); ty += ROW_H; }
    if (ids.length && rest.length) { rows.push(`<line x1="${x + 8}" y1="${ty - 12}" x2="${x + ENTITY_W - 8}" y2="${ty - 12}" class="ediv"/>`); ty += 6; }
    for (const a of rest) { rows.push(`<text x="${x + 12}" y="${ty}" class="attr">${esc(a.name.toLowerCase())}</text>`); ty += ROW_H; }
    boxes.push(`<g class="node entity" data-node="${esc(key)}"><title>Drag to move</title><rect x="${x}" y="${y}" width="${ENTITY_W}" height="${h}" rx="8" class="body"/>
      <path d="M ${x} ${y + HEAD_H} V ${y + 8} Q ${x} ${y} ${x + 8} ${y} H ${x + ENTITY_W - 8} Q ${x + ENTITY_W} ${y} ${x + ENTITY_W} ${y + 8} V ${y + HEAD_H} Z" class="head"/>
      <text x="0" y="${y + 19}" text-anchor="middle" class="ename">${esc(e.name.toUpperCase())}</text>${rows.join('')}</g>`);
  }
  return `<svg id="mcd" viewBox="0 0 ${L.width} ${L.height}" xmlns="http://www.w3.org/2000/svg" data-model="${esc(JSON.stringify(model))}">
    <defs>
      <marker id="isa-arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="9" markerHeight="9" orient="auto-start-reverse">
        <path d="M 0 0 L 10 5 L 0 10 z" class="isa-head"/></marker>
      <filter id="lift" x="-10%" y="-10%" width="120%" height="130%"><feDropShadow dx="0" dy="2" stdDeviation="2.5" flood-opacity="0.25"/></filter>
    </defs>
    <g id="links"></g><g id="nodes">${nodes.join('')}</g><g id="boxes">${boxes.join('')}</g><g id="cards"></g></svg>`;
}

/** What each shape means, in a line above the diagram. */
function legend(): string {
  return `<div class="legend-box">
    <div><svg width="34" height="18"><rect x="1" y="1" width="32" height="16" rx="4" class="lg-ent"/><rect x="1" y="1" width="32" height="6" class="lg-head"/></svg>Entity · 🔑 identifier</div>
    <div><svg width="34" height="18"><ellipse cx="17" cy="9" rx="16" ry="8" class="lg-assoc"/></svg>Association</div>
    <div><svg width="34" height="18"><rect x="3" y="2" width="28" height="14" rx="7" class="lg-card"/><text x="17" y="13" text-anchor="middle" class="lg-cardt">0,n</text></svg>Cardinality</div>
    <div><svg width="34" height="18"><circle cx="17" cy="9" r="8" class="lg-isa"/><text x="17" y="13" text-anchor="middle" class="lg-isat">P</text></svg>Partition: exactly one sub-type</div>
    <div><svg width="34" height="18"><circle cx="17" cy="9" r="8" class="lg-isa"/><text x="17" y="13" text-anchor="middle" class="lg-isat">X</text></svg>Exclusion: at most one</div>
  </div>`;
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
    // tests: the page as a file, to look at the diagram without a screenshot
    if (process.env.SQLAB_DUMP_HTML) require('node:fs').writeFileSync(`${process.env.SQLAB_DUMP_HTML}.${kind}.html`, p.webview.html);
  }

  private static html(kind: Kind, db: string, body: string): string {
    const nonce = Math.random().toString(36).slice(2);
    const hint = kind === 'mcd'
      ? 'Drag a box or an association to move it and see what\'s under it. Click this text to hide it. Pinch to zoom, slide or drag the background to move, double-click to fit. Click an association to name it (usually a verb). Minimums on the n side can\'t be read from the tables: shown as 0,n.'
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
  .canvas { overflow: hidden; border: 1px solid var(--vscode-panel-border); border-radius: 6px; height: calc(100vh - 136px); touch-action: none; }
  .canvas svg#mcd { display: block; width: 100%; height: 100%; cursor: grab; font-family: var(--vscode-editor-font-family); }
  .canvas svg#mcd.dragging { cursor: grabbing; }
  .link { stroke: var(--vscode-descriptionForeground); stroke-width: 1.5; fill: none; opacity: .8; }
  .entity .body { fill: var(--vscode-editor-background); stroke: var(--vscode-charts-green, #3c9); stroke-width: 1.6; filter: url(#lift); }
  .entity .head { fill: var(--vscode-charts-green, #3c9); }
  .ename { font-weight: 700; font-size: 13px; fill: var(--vscode-editor-background); letter-spacing: .03em; }
  .attr { font-size: 12px; fill: var(--vscode-foreground); }
  .attr.id { font-size: 11px; } .attr.id .idname { font-size: 12px; font-weight: 700; text-decoration: underline; }
  .ediv { stroke: var(--vscode-panel-border); stroke-width: 1; }
  .assoc ellipse { fill: color-mix(in srgb, var(--vscode-charts-orange, #e90) 18%, var(--vscode-editor-background)); stroke: var(--vscode-charts-orange, #e90); stroke-width: 1.8; filter: url(#lift); }
  .node { cursor: move; } .node.moving { opacity: .9; } .assoc:hover ellipse { stroke-width: 3; }
  .entity:hover .body { stroke-width: 2.6; }
  .aname { font-weight: 700; font-size: 12px; fill: var(--vscode-foreground); }
  .adiv { stroke: var(--vscode-charts-orange, #e90); stroke-width: 1; opacity: .5; }
  .aattr { font-size: 11px; font-style: italic; fill: var(--vscode-descriptionForeground); }
  .card rect { fill: var(--vscode-editor-background); stroke: var(--vscode-charts-blue, #59f); stroke-width: 1.2; }
  .card text { font-size: 11px; font-weight: 700; fill: var(--vscode-charts-blue, #59f); }
  .isa-link { stroke: var(--vscode-charts-purple, #b7f); stroke-width: 2.2; }
  .isa-head { fill: var(--vscode-charts-purple, #b7f); }
  .isa circle { fill: var(--vscode-charts-purple, #b7f); stroke: var(--vscode-editor-background); stroke-width: 2; filter: url(#lift); }
  .isa text { font-weight: 800; font-size: 15px; fill: var(--vscode-editor-background); }
  .canvas { position: relative; }
  body.notext .hint, body.notext .legend-box { display: none; }
  body.notext .canvas { height: calc(100vh - 70px); }
  body:not(.notext) #info { display: none; }
  .mcd .hint, .legend-box { cursor: pointer; }
  .legend-box { display: flex; flex-wrap: wrap; gap: 4px 18px; margin: 0 0 6px; font-size: 11px; color: var(--vscode-descriptionForeground); }
  .legend-box div { display: flex; align-items: center; gap: 8px; } .legend-box svg { flex: none; width: 34px; height: 18px; }
  .lg-ent { fill: var(--vscode-editor-background); stroke: var(--vscode-charts-green, #3c9); } .lg-head { fill: var(--vscode-charts-green, #3c9); }
  .lg-assoc { fill: color-mix(in srgb, var(--vscode-charts-orange, #e90) 18%, var(--vscode-editor-background)); stroke: var(--vscode-charts-orange, #e90); }
  .lg-card { fill: none; stroke: var(--vscode-charts-blue, #59f); } .lg-cardt { font-size: 8px; font-weight: 700; fill: var(--vscode-charts-blue, #59f); }
  .lg-isa { fill: var(--vscode-charts-purple, #b7f); } .lg-isat { font-size: 10px; font-weight: 800; fill: var(--vscode-editor-background); }
  .mldline { font-family: var(--vscode-editor-font-family); font-size: calc(var(--vscode-editor-font-size) + 1px); padding: 5px 0; border-bottom: 1px solid var(--vscode-panel-border); }
  .fk { color: var(--vscode-charts-blue, #59f); }
  .pk { color: var(--vscode-charts-green, #4c9); font-weight: 600; }
  .legend, .empty { color: var(--vscode-descriptionForeground); }
  h3 { font-size: 11px; text-transform: uppercase; letter-spacing: .06em; color: var(--vscode-descriptionForeground); margin-top: 16px; }
  code { font-family: var(--vscode-editor-font-family); }
</style></head><body>
<header><span class="db">${esc(db)}</span>
  <button class="pill ${kind === 'mcd' ? 'on' : ''}" data-kind="mcd">MCD</button><button class="pill ${kind === 'mld' ? 'on' : ''}" data-kind="mld">MLD</button>
  <span class="tools">${kind === 'mcd' ? '<button id="info" title="Show the legend and the hint">ⓘ</button><button id="reset" title="Put every box back where it was">Reset layout</button><button id="out">−</button><button id="fit">Fit</button><button id="in">+</button>' : '<button id="copy">Copy MLD</button>'}</span></header>
<p class="hint" title="${kind === 'mcd' ? 'Click to hide' : ''}">${esc(hint)}</p>
${kind === 'mcd' ? `${body.startsWith('<svg') ? legend() : ''}<div class="canvas" id="canvas">${body}</div>` : body}
<script nonce="${nonce}">
  const vscode = acquireVsCodeApi();
  // the hint and the legend hide with a click and come back with ⓘ (remembered)
  if (document.getElementById('canvas')) {
    document.body.classList.add('mcd');
    if ((vscode.getState() || {}).noText) document.body.classList.add('notext');
    const showText = on => { document.body.classList.toggle('notext', !on); vscode.setState({ ...(vscode.getState() || {}), noText: !on }); };
    document.querySelector('.hint')?.addEventListener('click', () => showText(false));
    document.querySelector('.legend-box')?.addEventListener('click', () => showText(false));
    document.getElementById('info')?.addEventListener('click', () => showText(true));
  }
  const DB = ${JSON.stringify(db)};
  document.querySelectorAll('[data-kind]').forEach(b => b.addEventListener('click', () => vscode.postMessage({ kind: b.dataset.kind })));
  let justDragged = false;
  document.querySelectorAll('.assoc').forEach(g => g.addEventListener('click', () => { if (!justDragged) vscode.postMessage({ rename: g.dataset.id }); }));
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
    // ---- the diagram: node positions (dragged ones remembered per database), links redrawn from them
    const model = JSON.parse(svg.dataset.model);
    const state = vscode.getState() || {};
    const saved = (state.moved || {})[DB] || {};
    const pos = {};
    for (const k in model.nodes) pos[k] = saved[k] ? { x: saved[k].x, y: saved[k].y } : { x: model.nodes[k].x, y: model.nodes[k].y };
    const nodeEls = {};
    svg.querySelectorAll('[data-node]').forEach(g => { nodeEls[g.dataset.node] = g; });
    const place = k => nodeEls[k]?.setAttribute('transform', 'translate(' + pos[k].x + ' ' + pos[k].y + ')');
    const edge = (c, w, h, to) => {
      const dx = to.x - c.x, dy = to.y - c.y;
      if (!dx && !dy) return c;
      const t = Math.min(dx ? (w / 2) / Math.abs(dx) : Infinity, dy ? (h / 2) / Math.abs(dy) : Infinity);
      return { x: c.x + dx * t, y: c.y + dy * t };
    };
    const linksEl = svg.getElementById('links'), cardsEl = svg.getElementById('cards');
    const draw = () => {
      let links = '', cards = '';
      for (const l of model.links) {
        const p = pos[l.a], c = pos[l.e], n = model.nodes[l.e];
        if (!p || !c) continue;
        if (l.isa) {
          const tip = edge(c, n.w, n.h, p);
          links += '<line x1="' + p.x + '" y1="' + p.y + '" x2="' + tip.x + '" y2="' + tip.y + '" class="isa-link"' + (l.arrow ? ' marker-end="url(#isa-arrow)"' : '') + '/>';
          continue;
        }
        let from;
        if (l.side) {
          // a reflexive association bends its two legs to the two upper corners
          from = { x: c.x + l.side * n.w / 3, y: c.y - n.h / 2 };
          const mx = (p.x + from.x) / 2 + l.side * 30, my = (p.y + from.y) / 2;
          links += '<path d="M ' + p.x + ' ' + p.y + ' Q ' + mx + ' ' + my + ' ' + from.x + ' ' + from.y + '" class="link"/>';
        } else {
          from = edge(c, n.w, n.h, p);
          links += '<line x1="' + p.x + '" y1="' + p.y + '" x2="' + from.x + '" y2="' + from.y + '" class="link"/>';
        }
        if (!l.card) continue;
        // the cardinality: a pill just outside the entity, beside the link
        const len = Math.hypot(p.x - from.x, p.y - from.y) || 1;
        const ux = (p.x - from.x) / len, uy = (p.y - from.y) / len;
        const along = Math.min(26, len / 3);
        const cx = from.x + ux * along - uy * 12, cy = from.y + uy * along + ux * 12;
        cards += '<g class="card"><rect x="' + (cx - 16) + '" y="' + (cy - 9) + '" width="32" height="18" rx="9"/><text x="' + cx + '" y="' + (cy + 4) + '" text-anchor="middle">' + l.card.replace(/[<&]/g, '') + '</text></g>';
      }
      linksEl.innerHTML = links; cardsEl.innerHTML = cards;
    };
    Object.keys(pos).forEach(place);
    draw();
    const remember = () => {
      const moved = (vscode.getState() || {}).moved || {};
      const mine = {};
      for (const k in pos) if (pos[k].x !== model.nodes[k].x || pos[k].y !== model.nodes[k].y) mine[k] = pos[k];
      moved[DB] = mine;
      vscode.setState({ ...(vscode.getState() || {}), moved });
    };
    document.getElementById('reset')?.addEventListener('click', () => {
      for (const k in pos) { pos[k] = { x: model.nodes[k].x, y: model.nodes[k].y }; place(k); }
      draw(); remember();
    });

    // a press on a node drags the node (one redraw per frame); on the background it pans
    let drag = null, frame = 0;
    svg.addEventListener('pointerdown', e => {
      const g = e.target.closest('[data-node]');
      try { svg.setPointerCapture(e.pointerId); } catch {}
      if (g) {
        const k = g.dataset.node;
        g.parentNode.appendChild(g);   // on top while it moves
        const p = toSvg(e.clientX, e.clientY);
        drag = { node: k, dx: p.x - pos[k].x, dy: p.y - pos[k].y, sx: e.clientX, sy: e.clientY, moved: false };
        g.classList.add('moving');
      } else {
        drag = { x: e.clientX, y: e.clientY };
        svg.classList.add('dragging');
      }
    });
    svg.addEventListener('pointermove', e => {
      if (!drag) return;
      if (drag.node) {
        if (!drag.moved && Math.hypot(e.clientX - drag.sx, e.clientY - drag.sy) < 3) return;
        drag.moved = true;
        const p = toSvg(e.clientX, e.clientY);
        pos[drag.node] = { x: p.x - drag.dx, y: p.y - drag.dy };
        place(drag.node);
        if (!frame) frame = requestAnimationFrame(() => { frame = 0; draw(); });
        return;
      }
      const u = unit(); vb.x -= (e.clientX - drag.x) * u; vb.y -= (e.clientY - drag.y) * u; drag = { x: e.clientX, y: e.clientY }; set();
    });
    const end = () => {
      if (drag?.node) {
        nodeEls[drag.node]?.classList.remove('moving');
        if (drag.moved) { justDragged = true; setTimeout(() => { justDragged = false; }, 0); draw(); remember(); }
      }
      drag = null; svg.classList.remove('dragging');
    };
    svg.addEventListener('pointerup', end); svg.addEventListener('pointercancel', end);
    svg.addEventListener('dblclick', e => { if (!e.target.closest('[data-node]')) fit(); });
    document.getElementById('in')?.addEventListener('click', () => zoomAt(1.25, ...centre()));
    document.getElementById('out')?.addEventListener('click', () => zoomAt(1 / 1.25, ...centre()));
    document.getElementById('fit')?.addEventListener('click', fit);
    fit();
  }
</script></body></html>`;
  }
}
