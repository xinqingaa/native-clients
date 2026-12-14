/**
 * Zero-dependency offline Mermaid -> SVG renderer for architecture diagrams.
 * Supports the diagram families used across this repository:
 *   - flowchart TD / TB / LR (including subgraph, solid/dashed arrows, edge labels, <br/>)
 *   - sequenceDiagram (participant ... as ..., ->> / -->>, self-calls, par/alt/else/end, Note over)
 *   - stateDiagram-v2 ([*], state "Label" as Id, labeled transitions, self-loops)
 *
 * Output is standalone UTF-8 SVG using the reader's calm technical palette.
 */

function escXml(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

/** Estimate rendered width in px for mixed CJK / Latin text. */
function measureText(str, fontSize = 13) {
  let units = 0;
  for (const ch of String(str)) {
    const code = ch.codePointAt(0);
    if (
      (code >= 0x2e80 && code <= 0x9fff) ||
      (code >= 0xf900 && code <= 0xfaff) ||
      (code >= 0xff00 && code <= 0xffef) ||
      (code >= 0x3000 && code <= 0x303f)
    ) {
      units += 1.02;
    } else if (ch === ' ') {
      units += 0.34;
    } else if (/[A-ZMW@#%&]/.test(ch)) {
      units += 0.68;
    } else if (/[ilI1.,:;|!'`()]/.test(ch)) {
      units += 0.36;
    } else {
      units += 0.56;
    }
  }
  return Math.ceil(units * fontSize);
}

/** Wrap a single line into multiple lines within maxWidth px. */
function wrapLine(text, maxWidth, fontSize = 12) {
  const s = String(text).trim();
  if (!s) return [];
  if (measureText(s, fontSize) <= maxWidth) return [s];
  const lines = [];
  let cur = '';
  // Tokenize by spaces/slashes/CJK chars for natural breaks
  const tokens = s.match(/[\u2e80-\u9fff\uf900-\ufaff\uff00-\uffef\u3000-\u303f]|[^\s\u2e80-\u9fff\uf900-\ufaff\uff00-\uffef\u3000-\u303f]+\s*|\s+/g) || [s];
  for (const tok of tokens) {
    if (cur && measureText(cur + tok, fontSize) > maxWidth) {
      lines.push(cur.trimEnd());
      cur = tok.trimStart();
    } else {
      cur += tok;
    }
  }
  if (cur.trim()) lines.push(cur.trim());
  return lines.length ? lines : [s];
}

function splitLabelLines(raw, maxWidth = 260, fontSize = 13) {
  const parts = String(raw ?? '')
    .replace(/^["']|["']$/g, '')
    .split(/<br\s*\/?>|\\n/i)
    .map(p => p.trim())
    .filter(Boolean);
  const out = [];
  for (const p of parts) {
    out.push(...wrapLine(p, maxWidth, fontSize));
  }
  return out.length ? out : [''];
}

function svgHeader(width, height, titleText) {
  return [
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${width} ${height}" width="${width}" height="${height}" role="img">`,
    `<title>${escXml(titleText)}</title>`,
    `<defs>`,
    `  <marker id="m-arr" viewBox="0 0 10 10" refX="8.5" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">`,
    `    <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="#475569"/>`,
    `  </marker>`,
    `  <marker id="m-arr-accent" viewBox="0 0 10 10" refX="8.5" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">`,
    `    <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="#006d64"/>`,
    `  </marker>`,
    `  <marker id="m-arr-dash" viewBox="0 0 10 10" refX="8.5" refY="5" markerWidth="7" markerHeight="7" orient="auto-start-reverse">`,
    `    <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="#64748b"/>`,
    `  </marker>`,
    `  <filter id="m-shadow" x="-6%" y="-6%" width="112%" height="116%">`,
    `    <feDropShadow dx="0" dy="1.5" stdDeviation="2" flood-color="#0f172a" flood-opacity="0.06"/>`,
    `  </filter>`,
    `</defs>`,
    `<style>`,
    `  text { font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", "Segoe UI", sans-serif; }`,
    `  .m-bg { fill: #f8fafc; }`,
    `  .m-node { fill: #ffffff; stroke: #cbd5e1; stroke-width: 1.4; filter: url(#m-shadow); }`,
    `  .m-node-primary { fill: #edf7f5; stroke: #006d64; stroke-width: 1.6; filter: url(#m-shadow); }`,
    `  .m-node-blue { fill: #eff6ff; stroke: #2c5aa0; stroke-width: 1.5; filter: url(#m-shadow); }`,
    `  .m-node-warm { fill: #fef9ec; stroke: #b4690e; stroke-width: 1.4; filter: url(#m-shadow); }`,
    `  .m-node-title { fill: #0f172a; font-size: 13px; font-weight: 700; }`,
    `  .m-node-sub { fill: #475569; font-size: 11.5px; font-weight: 400; }`,
    `  .m-sg { fill: #f1f5f9; stroke: #94a3b8; stroke-width: 1.3; stroke-dasharray: 6 4; }`,
    `  .m-sg-title { fill: #006d64; font-size: 13px; font-weight: 700; }`,
    `  .m-edge { fill: none; stroke: #475569; stroke-width: 1.5; }`,
    `  .m-edge-dash { fill: none; stroke: #64748b; stroke-width: 1.4; stroke-dasharray: 5 4; }`,
    `  .m-edge-accent { fill: none; stroke: #006d64; stroke-width: 1.6; }`,
    `  .m-elbl-bg { fill: #ffffff; stroke: #e2e8f0; stroke-width: 1; }`,
    `  .m-elbl { fill: #334155; font-size: 11px; font-weight: 500; }`,
    `  .m-seq-head { fill: #ffffff; stroke: #006d64; stroke-width: 1.5; filter: url(#m-shadow); }`,
    `  .m-seq-line { stroke: #cbd5e1; stroke-width: 1.4; stroke-dasharray: 5 4; }`,
    `  .m-seq-block { fill: rgba(0, 109, 100, 0.045); stroke: #006d64; stroke-width: 1.2; stroke-dasharray: 5 3; }`,
    `  .m-seq-tag { fill: #006d64; }`,
    `  .m-seq-tag-txt { fill: #ffffff; font-size: 11px; font-weight: 700; }`,
    `  .m-seq-note { fill: #fffbeb; stroke: #d97706; stroke-width: 1.2; }`,
    `  .m-seq-note-txt { fill: #78350f; font-size: 11.5px; font-weight: 500; }`,
    `  .m-seq-msg { fill: #0f172a; font-size: 12px; font-weight: 500; }`,
    `  .m-state { fill: #ffffff; stroke: #2c5aa0; stroke-width: 1.6; filter: url(#m-shadow); }`,
    `  .m-state-term { fill: #edf7f5; stroke: #006d64; stroke-width: 1.6; filter: url(#m-shadow); }`,
    `  .m-state-warn { fill: #fff7ed; stroke: #c2410c; stroke-width: 1.5; filter: url(#m-shadow); }`,
    `</style>`,
    `<rect class="m-bg" x="0" y="0" width="${width}" height="${height}" rx="12"/>`,
  ].join('\n');
}

/* ============================================================================
 * 1. FLOWCHART (TD / TB / LR) + SUBGRAPH
 * ========================================================================== */

function parseNodeToken(tok) {
  const s = tok.trim();
  // Match id["label"] or id[label] or id("label") or id(label) or id{label}
  const m = s.match(/^([A-Za-z0-9_:-]+)\s*(?:\["([\s\S]*?)"\]|\[([^\]]+)\]|"([^"]+)"|\("([\s\S]*?)"\)|\(([^)]+)\)|\{([^}]+)\})?$/);
  if (!m) return { id: s, label: null };
  const id = m[1];
  const label = m[2] ?? m[3] ?? m[4] ?? m[5] ?? m[6] ?? m[7] ?? null;
  return { id, label };
}

function parseFlowchart(code) {
  const lines = code.split(/\r?\n/).map(l => l.trim()).filter(l => l && !l.startsWith('%%'));
  const head = lines[0] || 'flowchart TD';
  const dirMatch = head.match(/\b(TD|TB|LR)\b/i);
  const dir = dirMatch ? dirMatch[1].toUpperCase() : 'TD';

  const nodes = new Map();
  const edges = [];
  const subgraphs = [];
  const sgStack = [];

  function ensureNode(id, label) {
    if (!nodes.has(id)) {
      nodes.set(id, { id, label: label || id, sgId: sgStack.length ? sgStack[sgStack.length - 1].id : null });
    } else if (label) {
      nodes.get(id).label = label;
    }
    const n = nodes.get(id);
    if (sgStack.length && !n.sgId) {
      n.sgId = sgStack[sgStack.length - 1].id;
      sgStack[sgStack.length - 1].nodes.push(id);
    } else if (sgStack.length && !sgStack[sgStack.length - 1].nodes.includes(id)) {
      sgStack[sgStack.length - 1].nodes.push(id);
    }
  }

  // Edge regexes supporting:
  //   A --> B
  //   A -- "lbl" --> B   |  A -- lbl --> B
  //   A -->|lbl| B
  //   A -.-> B
  //   A -. "lbl" .-> B   |  A -. lbl .-> B
  const edgeRe = /^(.+?)\s+(?:--\s*"?([^"-]+?)"?\s*-->|-->\|([^|]+)\||-->|-\.\s*"?([^".]+?)"?\s*\.->|-\.->)\s+(.+)$/;

  for (let i = 1; i < lines.length; i++) {
    const line = lines[i];
    if (/^subgraph\b/i.test(line)) {
      const m = line.match(/^subgraph\s+([A-Za-z0-9_-]+)(?:\s*\["?([^"\]]+)"?\])?/i);
      if (m) {
        const sg = { id: m[1], title: m[2] || m[1], nodes: [] };
        subgraphs.push(sg);
        sgStack.push(sg);
      }
      continue;
    }
    if (line === 'end') {
      sgStack.pop();
      continue;
    }
    if (/^(classDef|class|style|linkStyle)\b/i.test(line)) continue;

    const em = line.match(edgeRe);
    if (em) {
      const left = parseNodeToken(em[1]);
      const right = parseNodeToken(em[5]);
      const dashed = line.includes('-.');
      const label = (em[2] ?? em[3] ?? em[4] ?? '').replace(/^["']|["']$/g, '').trim();
      const sgIds = new Set(subgraphs.map(s => s.id));
      if (!sgIds.has(left.id)) ensureNode(left.id, left.label);
      if (!sgIds.has(right.id)) ensureNode(right.id, right.label);
      edges.push({ from: left.id, to: right.id, label, dashed });
      continue;
    }

    // Standalone node definition
    const nt = parseNodeToken(line);
    if (nt.id) ensureNode(nt.id, nt.label);
  }

  return { dir, nodes, edges, subgraphs };
}

function renderFlowchartSubgraphStack(parsed) {
  // Specialized clean vertical stack when edges connect subgraphs directly (e.g. AppScope -> SessionScope -> ScreenScope)
  const { nodes, edges, subgraphs } = parsed;
  const padX = 36;
  const padY = 28;
  const sgPadX = 24;
  const sgPadTop = 44;
  const sgPadBot = 20;
  const gapY = 48;
  const maxBoxW = 680;

  const sgLayouts = subgraphs.map(sg => {
    const innerNodes = sg.nodes.map(id => nodes.get(id)).filter(Boolean);
    const nodeBoxes = innerNodes.map(n => {
      const lines = splitLabelLines(n.label, maxBoxW - 44, 13);
      const w = Math.min(maxBoxW, Math.max(260, ...lines.map((l, idx) => measureText(l, idx === 0 ? 13.5 : 12))) + 44);
      const h = Math.max(54, lines.length * 21 + 22);
      return { ...n, lines, w, h };
    });
    const innerW = Math.max(380, measureText(sg.title, 13.5) + 48, ...nodeBoxes.map(b => b.w));
    const innerH = nodeBoxes.reduce((s, b) => s + b.h, 0) + Math.max(0, nodeBoxes.length - 1) * 14;
    return {
      ...sg,
      nodeBoxes,
      w: innerW + sgPadX * 2,
      h: sgPadTop + innerH + sgPadBot,
    };
  });

  const maxSgW = Math.max(...sgLayouts.map(s => s.w));
  const totalW = maxSgW + padX * 2;
  let curY = padY;
  const sgPos = new Map();
  for (const sg of sgLayouts) {
    sg.w = maxSgW;
    sg.x = padX;
    sg.y = curY;
    sgPos.set(sg.id, sg);
    let ny = sg.y + sgPadTop;
    for (const b of sg.nodeBoxes) {
      b.w = sg.w - sgPadX * 2;
      b.x = sg.x + sgPadX;
      b.y = ny;
      ny += b.h + 14;
    }
    curY += sg.h + gapY;
  }
  const totalH = curY - gapY + padY;

  const out = [svgHeader(totalW, totalH, '流程图')];

  for (const sg of sgLayouts) {
    out.push(`<rect class="m-sg" x="${sg.x}" y="${sg.y}" width="${sg.w}" height="${sg.h}" rx="12"/>`);
    out.push(`<text class="m-sg-title" x="${sg.x + 18}" y="${sg.y + 27}">${escXml(sg.title)}</text>`);
    for (const b of sg.nodeBoxes) {
      out.push(`<rect class="m-node" x="${b.x}" y="${b.y}" width="${b.w}" height="${b.h}" rx="8"/>`);
      const textStart = b.y + (b.h - b.lines.length * 20) / 2 + 15;
      b.lines.forEach((ln, idx) => {
        const cls = idx === 0 ? 'm-node-title' : 'm-node-sub';
        out.push(`<text class="${cls}" x="${b.x + b.w / 2}" y="${textStart + idx * 20}" text-anchor="middle">${escXml(ln)}</text>`);
      });
    }
  }

  for (const e of edges) {
    const a = sgPos.get(e.from);
    const b = sgPos.get(e.to);
    if (!a || !b) continue;
    const x = totalW / 2;
    const y1 = a.y + a.h;
    const y2 = b.y - 3;
    out.push(`<line class="m-edge-accent" x1="${x}" y1="${y1}" x2="${x}" y2="${y2}" marker-end="url(#m-arr-accent)"/>`);
  }

  out.push('</svg>');
  return out.join('\n');
}

function renderFlowchart(code) {
  const parsed = parseFlowchart(code);
  const { dir, nodes, edges, subgraphs } = parsed;

  // Check if edges connect subgraphs directly
  const sgIds = new Set(subgraphs.map(s => s.id));
  if (subgraphs.length > 0 && edges.some(e => sgIds.has(e.from) || sgIds.has(e.to))) {
    return renderFlowchartSubgraphStack(parsed);
  }

  const nodeList = [...nodes.values()];
  const isLR = dir === 'LR';

  // Compute node dimensions
  const maxTextW = isLR ? 170 : 215;
  for (const n of nodeList) {
    n.lines = splitLabelLines(n.label, maxTextW, 12.5);
    const wText = Math.max(...n.lines.map((l, idx) => measureText(l, idx === 0 ? 13 : 11.5)));
    n.w = Math.max(isLR ? 120 : 148, Math.min(maxTextW + 34, wText + 30));
    n.h = Math.max(46, n.lines.length * 18 + 20);
  }

  // Assign topological ranks (longest-path layering with cycle safety)
  const inDeg = new Map(nodeList.map(n => [n.id, 0]));
  const adj = new Map(nodeList.map(n => [n.id, []]));
  const revAdj = new Map(nodeList.map(n => [n.id, []]));
  for (const e of edges) {
    if (!nodes.has(e.from) || !nodes.has(e.to) || e.from === e.to) continue;
    adj.get(e.from).push(e.to);
    revAdj.get(e.to).push(e.from);
    inDeg.set(e.to, (inDeg.get(e.to) || 0) + 1);
  }

  const rank = new Map();
  const queue = [];
  for (const n of nodeList) {
    if ((inDeg.get(n.id) || 0) === 0) {
      rank.set(n.id, 0);
      queue.push(n.id);
    }
  }
  if (!queue.length && nodeList.length) {
    rank.set(nodeList[0].id, 0);
    queue.push(nodeList[0].id);
  }

  // Relax ranks along DAG edges (bounded iterations for cycles)
  for (let pass = 0; pass < nodeList.length; pass++) {
    let changed = false;
    for (const e of edges) {
      if (!nodes.has(e.from) || !nodes.has(e.to) || e.from === e.to) continue;
      const rf = rank.has(e.from) ? rank.get(e.from) : 0;
      const rt = rank.has(e.to) ? rank.get(e.to) : 0;
      if (!rank.has(e.from)) rank.set(e.from, 0);
      // Avoid infinite cycle bump by capping at nodeList.length - 1
      if (rt < rf + 1 && rf + 1 < nodeList.length) {
        rank.set(e.to, rf + 1);
        changed = true;
      }
    }
    if (!changed) break;
  }
  for (const n of nodeList) {
    if (!rank.has(n.id)) rank.set(n.id, 0);
  }

  // Group by rank
  const layers = new Map();
  for (const n of nodeList) {
    const r = rank.get(n.id);
    if (!layers.has(r)) layers.set(r, []);
    layers.get(r).push(n);
  }
  const sortedRanks = [...layers.keys()].sort((a, b) => a - b);

  // Order within layers using simple barycenter pass
  const orderIndex = new Map();
  sortedRanks.forEach(r => {
    layers.get(r).forEach((n, idx) => orderIndex.set(n.id, idx));
  });
  for (let pass = 0; pass < 3; pass++) {
    for (let li = 1; li < sortedRanks.length; li++) {
      const arr = layers.get(sortedRanks[li]);
      arr.sort((a, b) => {
        const pa = revAdj.get(a.id);
        const pb = revAdj.get(b.id);
        const ba = pa.length ? pa.reduce((s, id) => s + (orderIndex.get(id) ?? 0), 0) / pa.length : orderIndex.get(a.id);
        const bb = pb.length ? pb.reduce((s, id) => s + (orderIndex.get(id) ?? 0), 0) / pb.length : orderIndex.get(b.id);
        return ba - bb;
      });
      arr.forEach((n, idx) => orderIndex.set(n.id, idx));
    }
  }

  // Compute coordinates
  const padX = 36;
  const padY = 34;
  const hasEdgeLabels = edges.some(e => e.label);
  const gapMain = isLR ? (hasEdgeLabels ? 96 : 64) : (hasEdgeLabels ? 74 : 58);
  const gapCross = isLR ? 26 : 24;

  let totalW = 0;
  let totalH = 0;

  if (!isLR) {
    // Top-Down layout
    const layerMeta = sortedRanks.map(r => {
      const arr = layers.get(r);
      const rowW = arr.reduce((s, n) => s + n.w, 0) + Math.max(0, arr.length - 1) * gapCross;
      const rowH = Math.max(...arr.map(n => n.h));
      return { r, arr, rowW, rowH };
    });
    const maxW = Math.max(...layerMeta.map(m => m.rowW), 480);
    totalW = maxW + padX * 2;
    let curY = padY;
    for (const m of layerMeta) {
      let curX = (totalW - m.rowW) / 2;
      for (const n of m.arr) {
        n.x = curX;
        n.y = curY + (m.rowH - n.h) / 2;
        curX += n.w + gapCross;
      }
      curY += m.rowH + gapMain;
    }
    totalH = curY - gapMain + padY;
  } else {
    // Left-to-Right layout
    const colMeta = sortedRanks.map(r => {
      const arr = layers.get(r);
      const colH = arr.reduce((s, n) => s + n.h, 0) + Math.max(0, arr.length - 1) * gapCross;
      const colW = Math.max(...arr.map(n => n.w));
      return { r, arr, colW, colH };
    });
    const maxH = Math.max(...colMeta.map(m => m.colH), 260);
    totalH = maxH + padY * 2;
    let curX = padX;
    for (const m of colMeta) {
      let curY = (totalH - m.colH) / 2;
      for (const n of m.arr) {
        n.x = curX + (m.colW - n.w) / 2;
        n.y = curY;
        curY += n.h + gapCross;
      }
      curX += m.colW + gapMain;
    }
    totalW = curX - gapMain + padX;
  }

  const out = [svgHeader(Math.ceil(totalW), Math.ceil(totalH), '架构流程图')];

  // Draw edges first (under nodes)
  const labelDraws = [];
  const pairCounts = new Map();
  const outIdx = new Map();
  const inIdx = new Map();
  const outTotal = new Map();
  const inTotal = new Map();

  for (const e of edges) {
    outTotal.set(e.from, (outTotal.get(e.from) || 0) + 1);
    inTotal.set(e.to, (inTotal.get(e.to) || 0) + 1);
  }

  for (const e of edges) {
    const a = nodes.get(e.from);
    const b = nodes.get(e.to);
    if (!a || !b) continue;

    const oi = outIdx.get(e.from) || 0;
    outIdx.set(e.from, oi + 1);
    const ii = inIdx.get(e.to) || 0;
    inIdx.set(e.to, ii + 1);
    const ot = outTotal.get(e.from) || 1;
    const it = inTotal.get(e.to) || 1;

    const pKey = `${e.from}->${e.to}`;
    const pc = pairCounts.get(pKey) || 0;
    pairCounts.set(pKey, pc + 1);

    const cls = e.dashed ? 'm-edge-dash' : 'm-edge';
    const marker = e.dashed ? 'url(#m-arr-dash)' : 'url(#m-arr)';

    let d = '';
    let lx = 0;
    let ly = 0;

    if (!isLR) {
      const forward = b.y >= a.y + a.h - 4;
      if (forward) {
        const x1 = a.x + a.w * (0.2 + 0.6 * ((oi + 0.5) / ot));
        const y1 = a.y + a.h;
        const x2 = b.x + b.w * (0.2 + 0.6 * ((ii + 0.5) / it));
        const y2 = b.y - 3;
        const dy = y2 - y1;
        // If skipping more than 1 rank, bow slightly outward to avoid passing straight behind middle nodes
        const rankDiff = (rank.get(e.to) || 0) - (rank.get(e.from) || 0);
        if (rankDiff > 1 && Math.abs(x1 - x2) < 90) {
          const bow = (x1 < totalW / 2 ? -1 : 1) * (54 + rankDiff * 14);
          const cx = (x1 + x2) / 2 + bow;
          d = `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${cx.toFixed(1)} ${(y1 + dy * 0.35).toFixed(1)}, ${cx.toFixed(1)} ${(y2 - dy * 0.35).toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`;
          lx = (x1 + x2) / 2 + bow * 0.72;
          ly = (y1 + y2) / 2;
        } else {
          const cy1 = y1 + Math.max(22, dy * 0.45);
          const cy2 = y2 - Math.max(22, dy * 0.45);
          d = `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${x1.toFixed(1)} ${cy1.toFixed(1)}, ${x2.toFixed(1)} ${cy2.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`;
          lx = (x1 + x2) / 2;
          ly = (y1 + y2) / 2;
        }
      } else {
        // Back edge (loops upward along right edge)
        const sideX = Math.max(a.x + a.w, b.x + b.w) + 54 + pc * 22;
        const x1 = a.x + a.w;
        const y1 = a.y + a.h * 0.5;
        const x2 = b.x + b.w + 3;
        const y2 = b.y + b.h * 0.5;
        d = `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${sideX.toFixed(1)} ${y1.toFixed(1)}, ${sideX.toFixed(1)} ${y2.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`;
        lx = sideX - 10;
        ly = (y1 + y2) / 2;
      }
    } else {
      const forward = b.x >= a.x + a.w - 4;
      if (forward) {
        const x1 = a.x + a.w;
        const y1 = a.y + a.h * (0.25 + 0.5 * ((oi + 0.5) / ot));
        const x2 = b.x - 3;
        const y2 = b.y + b.h * (0.25 + 0.5 * ((ii + 0.5) / it));
        const dx = x2 - x1;
        const rankDiff = (rank.get(e.to) || 0) - (rank.get(e.from) || 0);
        if (rankDiff > 1 && Math.abs(y1 - y2) < 40) {
          const bow = (y1 < totalH / 2 ? -1 : 1) * 44;
          const cy = (y1 + y2) / 2 + bow;
          d = `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${(x1 + dx * 0.35).toFixed(1)} ${cy.toFixed(1)}, ${(x2 - dx * 0.35).toFixed(1)} ${cy.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`;
          lx = (x1 + x2) / 2;
          ly = cy;
        } else {
          const cx1 = x1 + Math.max(24, dx * 0.45);
          const cx2 = x2 - Math.max(24, dx * 0.45);
          d = `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${cx1.toFixed(1)} ${y1.toFixed(1)}, ${cx2.toFixed(1)} ${y2.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`;
          lx = (x1 + x2) / 2;
          ly = (y1 + y2) / 2;
        }
      } else {
        // Back edge in LR (loop below)
        const loopY = Math.max(a.y + a.h, b.y + b.h) + 28;
        const x1 = a.x + a.w * 0.5;
        const y1 = a.y + a.h;
        const x2 = b.x + b.w * 0.5;
        const y2 = b.y + b.h + 3;
        d = `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${x1.toFixed(1)} ${loopY.toFixed(1)}, ${x2.toFixed(1)} ${loopY.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`;
        lx = (x1 + x2) / 2;
        ly = loopY - 4;
      }
    }

    out.push(`<path class="${cls}" d="${d}" marker-end="${marker}"/>`);
    if (e.label) {
      labelDraws.push({ x: lx, y: ly, text: e.label });
    }
  }

  // Draw nodes
  const minRank = sortedRanks[0] ?? 0;
  const maxRank = sortedRanks[sortedRanks.length - 1] ?? 0;
  for (const n of nodeList) {
    const r = rank.get(n.id);
    const isDebug = /debug|devtools|选配|扩展/i.test(n.label);
    let nodeCls = 'm-node';
    if (r === minRank) nodeCls = 'm-node-primary';
    else if (isDebug) nodeCls = 'm-node-warm';
    else if (r === maxRank && maxRank > 1) nodeCls = 'm-node-blue';

    out.push(`<rect class="${nodeCls}" x="${n.x.toFixed(1)}" y="${n.y.toFixed(1)}" width="${n.w.toFixed(1)}" height="${n.h.toFixed(1)}" rx="9"/>`);
    const textStart = n.y + (n.h - n.lines.length * 18) / 2 + 13.5;
    n.lines.forEach((ln, idx) => {
      const cls = idx === 0 ? 'm-node-title' : 'm-node-sub';
      out.push(`<text class="${cls}" x="${(n.x + n.w / 2).toFixed(1)}" y="${(textStart + idx * 18).toFixed(1)}" text-anchor="middle">${escXml(ln)}</text>`);
    });
  }

  // Draw edge labels on top with subtle white pill + collision avoidance
  const placedLabels = [];
  for (const l of labelDraws) {
    const w = measureText(l.text, 11) + 14;
    const h = 20;
    let bx = Math.max(8, Math.min(totalW - w - 8, l.x - w / 2));
    let by = l.y - h / 2;
    for (let tries = 0; tries < 6; tries++) {
      const hit = placedLabels.find(p => bx < p.x + p.w + 4 && bx + w + 4 > p.x && by < p.y + p.h + 3 && by + h + 3 > p.y);
      if (!hit) break;
      by = hit.y + hit.h + 4;
    }
    placedLabels.push({ x: bx, y: by, w, h });
    out.push(`<rect class="m-elbl-bg" x="${bx.toFixed(1)}" y="${by.toFixed(1)}" width="${w.toFixed(1)}" height="${h}" rx="10"/>`);
    out.push(`<text class="m-elbl" x="${(bx + w / 2).toFixed(1)}" y="${(by + 14).toFixed(1)}" text-anchor="middle">${escXml(l.text)}</text>`);
  }

  out.push('</svg>');
  return out.join('\n');
}

/* ============================================================================
 * 2. SEQUENCE DIAGRAM
 * ========================================================================== */

function renderSequenceDiagram(code) {
  const lines = code.split(/\r?\n/).map(l => l.trim()).filter(l => l && !l.startsWith('%%'));
  const participants = [];
  const partMap = new Map();
  const events = [];

  function ensurePart(id, label) {
    if (!partMap.has(id)) {
      const p = { id, label: label || id };
      partMap.set(id, p);
      participants.push(p);
    } else if (label) {
      partMap.get(id).label = label;
    }
  }

  const blockStack = [];
  const blocks = [];

  for (let i = 1; i < lines.length; i++) {
    const line = lines[i];
    const pm = line.match(/^participant\s+([A-Za-z0-9_-]+)(?:\s+as\s+(.+))?$/i);
    if (pm) {
      ensurePart(pm[1], pm[2] ? pm[2].trim() : pm[1]);
      continue;
    }
    const bm = line.match(/^(par|alt|opt|loop)\s*(.*)$/i);
    if (bm) {
      const blk = { kind: bm[1].toLowerCase(), label: bm[2].trim(), startIdx: events.length, elses: [], endIdx: events.length };
      blockStack.push(blk);
      blocks.push(blk);
      events.push({ type: 'block-start', block: blk });
      continue;
    }
    const em = line.match(/^else\s*(.*)$/i);
    if (em && blockStack.length) {
      const blk = blockStack[blockStack.length - 1];
      blk.elses.push({ idx: events.length, label: em[1].trim() });
      events.push({ type: 'block-else', block: blk, label: em[1].trim() });
      continue;
    }
    if (/^end$/i.test(line) && blockStack.length) {
      const blk = blockStack.pop();
      blk.endIdx = events.length;
      events.push({ type: 'block-end', block: blk });
      continue;
    }
    const nm = line.match(/^Note\s+over\s+([A-Za-z0-9_-]+)(?:\s*,\s*([A-Za-z0-9_-]+))?\s*:\s*(.+)$/i);
    if (nm) {
      ensurePart(nm[1]);
      if (nm[2]) ensurePart(nm[2]);
      events.push({ type: 'note', from: nm[1], to: nm[2] || nm[1], text: nm[3].trim() });
      continue;
    }
    const mm = line.match(/^([A-Za-z0-9_]+)\s*(-->>|->>|-->|->)\s*([A-Za-z0-9_]+)\s*:\s*(.+)$/);
    if (mm) {
      ensurePart(mm[1]);
      ensurePart(mm[3]);
      events.push({
        type: 'msg',
        from: mm[1],
        to: mm[3],
        dashed: mm[2].startsWith('--'),
        text: mm[4].trim(),
      });
    }
  }

  // Layout columns
  const padX = 36;
  const padY = 26;
  const headH = 44;
  const colW = Math.max(156, ...participants.map(p => measureText(p.label, 12.5) + 30));
  const colGap = 28;
  const totalW = Math.max(760, padX * 2 + participants.length * colW + Math.max(0, participants.length - 1) * colGap);
  const actualStep = participants.length > 1
    ? (totalW - padX * 2 - colW) / (participants.length - 1)
    : 0;

  participants.forEach((p, idx) => {
    p.idx = idx;
    p.cx = padX + colW / 2 + idx * actualStep;
    p.w = Math.min(colW, Math.max(116, measureText(p.label, 12.5) + 28));
    p.x = p.cx - p.w / 2;
  });

  // Assign Y coordinates to events
  let curY = padY + headH + 26;
  for (const ev of events) {
    ev.y = curY;
    if (ev.type === 'block-start') {
      ev.block.yTop = curY - 4;
      curY += 32;
    } else if (ev.type === 'block-else') {
      ev.yLine = curY;
      curY += 30;
    } else if (ev.type === 'block-end') {
      ev.block.yBot = curY + 6;
      curY += 20;
    } else if (ev.type === 'note') {
      const p1 = partMap.get(ev.from);
      const p2 = partMap.get(ev.to);
      const spanW = Math.max(240, Math.abs(p2.cx - p1.cx) + colW * 0.72);
      ev.lines = wrapLine(ev.text, spanW - 24, 11.5);
      ev.boxW = spanW;
      ev.boxH = ev.lines.length * 17 + 16;
      curY += ev.boxH + 18;
    } else if (ev.type === 'msg') {
      if (ev.from === ev.to) {
        ev.lines = wrapLine(ev.text, Math.max(190, actualStep * 1.15), 11.5);
        ev.rowH = Math.max(46, ev.lines.length * 16 + 24);
        curY += ev.rowH + 10;
      } else {
        const p1 = partMap.get(ev.from);
        const p2 = partMap.get(ev.to);
        const span = Math.abs(p2.cx - p1.cx);
        ev.lines = wrapLine(ev.text, Math.max(165, span - 24), 11.5);
        ev.rowH = ev.lines.length * 16 + 24;
        curY += ev.rowH + 12;
      }
    }
  }

  const footY = curY + 8;
  const totalH = footY + headH + padY;

  const out = [svgHeader(Math.ceil(totalW), Math.ceil(totalH), '时序交互图')];

  // Draw blocks background first
  for (const blk of blocks) {
    const bx = padX - 10;
    const bw = totalW - (padX - 10) * 2;
    const by = blk.yTop ?? padY + headH + 20;
    const bh = Math.max(40, (blk.yBot ?? curY) - by);
    out.push(`<rect class="m-seq-block" x="${bx}" y="${by}" width="${bw}" height="${bh}" rx="8"/>`);
    const tagTxt = blk.kind.toUpperCase();
    const tagW = measureText(tagTxt, 11) + 18;
    out.push(`<rect class="m-seq-tag" x="${bx}" y="${by}" width="${tagW}" height="22" rx="4"/>`);
    out.push(`<text class="m-seq-tag-txt" x="${bx + tagW / 2}" y="${by + 15}" text-anchor="middle">${escXml(tagTxt)}</text>`);
    if (blk.label) {
      out.push(`<text class="m-elbl" x="${bx + tagW + 10}" y="${by + 15}" font-weight="600">[${escXml(blk.label)}]</text>`);
    }
  }

  // Lifelines
  for (const p of participants) {
    out.push(`<line class="m-seq-line" x1="${p.cx.toFixed(1)}" y1="${padY + headH}" x2="${p.cx.toFixed(1)}" y2="${footY}"/>`);
  }

  // Draw top & bottom participant headers
  for (const yBox of [padY, footY]) {
    for (const p of participants) {
      out.push(`<rect class="m-seq-head" x="${p.x.toFixed(1)}" y="${yBox}" width="${p.w.toFixed(1)}" height="${headH}" rx="8"/>`);
      const pLines = wrapLine(p.label, p.w - 16, 12);
      const startY = yBox + (headH - pLines.length * 16) / 2 + 12;
      pLines.forEach((ln, idx) => {
        out.push(`<text class="m-node-title" x="${p.cx.toFixed(1)}" y="${(startY + idx * 16).toFixed(1)}" text-anchor="middle" font-size="12">${escXml(ln)}</text>`);
      });
    }
  }

  // Draw events
  for (const ev of events) {
    if (ev.type === 'block-else') {
      const bx = padX - 10;
      const bw = totalW - (padX - 10) * 2;
      out.push(`<line x1="${bx}" y1="${ev.yLine}" x2="${bx + bw}" y2="${ev.yLine}" stroke="#006d64" stroke-width="1.2" stroke-dasharray="5 4"/>`);
      if (ev.label) {
        out.push(`<text class="m-elbl" x="${bx + 14}" y="${ev.yLine + 17}" font-weight="600">[else: ${escXml(ev.label)}]</text>`);
      }
      continue;
    }
    if (ev.type === 'note') {
      const p1 = partMap.get(ev.from);
      const p2 = partMap.get(ev.to);
      const midX = (p1.cx + p2.cx) / 2;
      const nx = Math.max(padX, Math.min(totalW - padX - ev.boxW, midX - ev.boxW / 2));
      const ny = ev.y;
      out.push(`<rect class="m-seq-note" x="${nx.toFixed(1)}" y="${ny}" width="${ev.boxW.toFixed(1)}" height="${ev.boxH}" rx="7"/>`);
      ev.lines.forEach((ln, idx) => {
        out.push(`<text class="m-seq-note-txt" x="${(nx + ev.boxW / 2).toFixed(1)}" y="${ny + 19 + idx * 17}" text-anchor="middle">${escXml(ln)}</text>`);
      });
      continue;
    }
    if (ev.type === 'msg') {
      const p1 = partMap.get(ev.from);
      const p2 = partMap.get(ev.to);
      const cls = ev.dashed ? 'm-edge-dash' : 'm-edge-accent';
      const marker = ev.dashed ? 'url(#m-arr-dash)' : 'url(#m-arr-accent)';

      if (ev.from === ev.to) {
        const yTop = ev.y + 8;
        const yBot = yTop + 26;
        const loopX = p1.cx + 42;
        out.push(`<path class="${cls}" d="M ${p1.cx.toFixed(1)} ${yTop} H ${loopX.toFixed(1)} V ${yBot} H ${(p1.cx + 4).toFixed(1)}" marker-end="${marker}"/>`);
        ev.lines.forEach((ln, idx) => {
          out.push(`<text class="m-seq-msg" x="${(loopX + 8).toFixed(1)}" y="${yTop + 12 + idx * 16}">${escXml(ln)}</text>`);
        });
      } else {
        const yLine = ev.y + ev.lines.length * 16 + 8;
        const dirSign = p2.cx > p1.cx ? 1 : -1;
        const x1 = p1.cx;
        const x2 = p2.cx - dirSign * 4;
        out.push(`<line class="${cls}" x1="${x1.toFixed(1)}" y1="${yLine}" x2="${x2.toFixed(1)}" y2="${yLine}" marker-end="${marker}"/>`);
        const midX = (p1.cx + p2.cx) / 2;
        const maxLineW = Math.max(...ev.lines.map(l => measureText(l, 11.5)));
        const pillW = maxLineW + 14;
        const pillH = ev.lines.length * 16 + 4;
        const pillX = Math.max(padX, Math.min(totalW - padX - pillW, midX - pillW / 2));
        const pillY = yLine - pillH - 4;
        out.push(`<rect x="${pillX.toFixed(1)}" y="${pillY.toFixed(1)}" width="${pillW.toFixed(1)}" height="${pillH}" rx="4" fill="#f8fafc" fill-opacity="0.92"/>`);
        ev.lines.forEach((ln, idx) => {
          out.push(`<text class="m-seq-msg" x="${(pillX + pillW / 2).toFixed(1)}" y="${(pillY + 14 + idx * 16).toFixed(1)}" text-anchor="middle">${escXml(ln)}</text>`);
        });
      }
    }
  }

  out.push('</svg>');
  return out.join('\n');
}

/* ============================================================================
 * 3. STATE DIAGRAM V2
 * ========================================================================== */

function renderStateDiagram(code) {
  const lines = code.split(/\r?\n/).map(l => l.trim()).filter(l => l && !l.startsWith('%%'));
  const states = new Map();
  const transitions = [];

  function ensureState(id, label) {
    if (id === '[*]') {
      if (!states.has('__start__')) {
        states.set('__start__', { id: '__start__', label: 'START', isStart: true });
      }
      return '__start__';
    }
    if (!states.has(id)) {
      states.set(id, { id, label: label || id, isStart: false });
    } else if (label) {
      states.get(id).label = label;
    }
    return id;
  }

  for (let i = 1; i < lines.length; i++) {
    const line = lines[i];
    const sm = line.match(/^state\s+"([^"]+)"\s+as\s+([A-Za-z0-9_-]+)$/i);
    if (sm) {
      ensureState(sm[2], `${sm[2]}\n${sm[1]}`);
      continue;
    }
    const tm = line.match(/^(\[\*\]|[A-Za-z0-9_-]+)\s*-->\s*(\[\*\]|[A-Za-z0-9_-]+)(?:\s*:\s*(.+))?$/);
    if (tm) {
      const from = ensureState(tm[1]);
      const to = ensureState(tm[2]);
      transitions.push({ from, to, label: (tm[3] || '').trim() });
    }
  }

  // BFS depth from start node
  const depth = new Map();
  const startId = states.has('__start__') ? '__start__' : [...states.keys()][0];
  if (startId) {
    depth.set(startId, 0);
    const q = [startId];
    while (q.length) {
      const cur = q.shift();
      const d = depth.get(cur);
      for (const tr of transitions) {
        if (tr.from === cur && !depth.has(tr.to)) {
          depth.set(tr.to, d + 1);
          q.push(tr.to);
        }
      }
    }
  }
  for (const id of states.keys()) {
    if (!depth.has(id)) depth.set(id, 1);
  }

  // Compute node sizes
  const stateList = [...states.values()];
  for (const s of stateList) {
    if (s.isStart) {
      s.w = 24;
      s.h = 24;
      s.lines = [];
    } else {
      s.lines = s.label.split('\n');
      const tw = Math.max(...s.lines.map((l, idx) => measureText(l, idx === 0 ? 13 : 11.5)));
      s.w = Math.max(126, tw + 30);
      s.h = Math.max(44, s.lines.length * 19 + 18);
    }
  }

  // Group by depth
  const layers = new Map();
  for (const s of stateList) {
    const d = depth.get(s.id);
    if (!layers.has(d)) layers.set(d, []);
    layers.get(d).push(s);
  }
  const sortedDepths = [...layers.keys()].sort((a, b) => a - b);

  // Separate transitions: draw clean state graph top-down, AND if there are many dense cross-labels,
  // place numbered badges on edges + compact transition legend table right below for 100% zero-overlap legibility!
  const padX = 48;
  const padY = 28;
  const gapX = 56;
  const gapY = 74;

  const layerMeta = sortedDepths.map(d => {
    const arr = layers.get(d);
    const rowW = arr.reduce((sum, s) => sum + s.w, 0) + Math.max(0, arr.length - 1) * gapX;
    const rowH = Math.max(...arr.map(s => s.h));
    return { d, arr, rowW, rowH };
  });

  const graphW = Math.max(760, ...layerMeta.map(m => m.rowW) ) + padX * 2;
  let curY = padY;
  for (const m of layerMeta) {
    let curX = (graphW - m.rowW) / 2;
    for (const s of m.arr) {
      s.x = curX;
      s.y = curY + (m.rowH - s.h) / 2;
      curX += s.w + gapX;
    }
    curY += m.rowH + (m.d === 0 ? 46 : gapY);
  }
  const graphH = curY - gapY + 34;

  // Legend of numbered transitions for crisp zero-collision reading
  const labeledTrs = transitions.filter(t => t.label);
  const useLegend = labeledTrs.length >= 6;
  const legendCols = 2;
  const legendRowH = 26;
  const legendRows = useLegend ? Math.ceil(labeledTrs.length / legendCols) : 0;
  const legendPad = useLegend ? 24 : 0;
  const legendH = useLegend ? 38 + legendRows * legendRowH + 14 : 0;
  const totalH = graphH + legendPad + legendH + 18;

  const out = [svgHeader(Math.ceil(graphW), Math.ceil(totalH), '状态机图')];

  // Render transitions
  let trNum = 0;
  const legendItems = [];
  const edgeBadges = [];

  for (const tr of transitions) {
    const a = states.get(tr.from);
    const b = states.get(tr.to);
    if (!a || !b) continue;

    const acx = a.x + a.w / 2;
    const acy = a.y + a.h / 2;
    const bcx = b.x + b.w / 2;
    const bcy = b.y + b.h / 2;

    let d = '';
    let lx = 0;
    let ly = 0;
    const isSelf = a.id === b.id;

    if (isSelf) {
      const rx = a.x + a.w;
      const ry = a.y + a.h / 2;
      d = `M ${rx} ${ry - 9} C ${rx + 46} ${ry - 32}, ${rx + 46} ${ry + 32}, ${rx + 3} ${ry + 9}`;
      lx = rx + 42;
      ly = ry;
    } else if (depth.get(b.id) > depth.get(a.id)) {
      const x1 = acx;
      const y1 = a.y + a.h;
      const x2 = bcx;
      const y2 = b.y - 3;
      const dy = y2 - y1;
      d = `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${x1.toFixed(1)} ${(y1 + dy * 0.45).toFixed(1)}, ${x2.toFixed(1)} ${(y2 - dy * 0.45).toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`;
      lx = (x1 + x2) / 2;
      ly = (y1 + y2) / 2;
    } else if (depth.get(b.id) === depth.get(a.id)) {
      const leftToRight = bcx > acx;
      const x1 = leftToRight ? a.x + a.w : a.x;
      const x2 = leftToRight ? b.x - 3 : b.x + b.w + 3;
      const yOff = leftToRight ? -7 : 7;
      const midX = (x1 + x2) / 2;
      const arcY = acy + (leftToRight ? -24 : 24);
      d = `M ${x1.toFixed(1)} ${(acy + yOff).toFixed(1)} Q ${midX.toFixed(1)} ${arcY.toFixed(1)}, ${x2.toFixed(1)} ${(bcy + yOff).toFixed(1)}`;
      lx = midX;
      ly = arcY;
    } else {
      // Back edge upward: curve cleanly along left or right outside channel
      const goLeft = acx <= graphW / 2;
      const laneX = goLeft ? 28 + (trNum % 3) * 18 : graphW - 28 - (trNum % 3) * 18;
      const x1 = goLeft ? a.x : a.x + a.w;
      const x2 = goLeft ? b.x - 3 : b.x + b.w + 3;
      const y1 = acy;
      const y2 = bcy;
      d = `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${laneX.toFixed(1)} ${y1.toFixed(1)}, ${laneX.toFixed(1)} ${y2.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`;
      lx = laneX + (goLeft ? 12 : -12);
      ly = (y1 + y2) / 2;
    }

    const isBack = !isSelf && depth.get(b.id) < depth.get(a.id);
    out.push(`<path class="${isBack ? 'm-edge-dash' : 'm-edge-accent'}" d="${d}" marker-end="${isBack ? 'url(#m-arr-dash)' : 'url(#m-arr-accent)'}"/>`);

    if (tr.label) {
      trNum++;
      if (useLegend) {
        edgeBadges.push({ x: lx, y: ly, num: trNum });
        const fromName = a.isStart ? '开始' : a.lines[0];
        const toName = b.isStart ? '结束' : b.lines[0];
        legendItems.push({ num: trNum, text: `${fromName} → ${toName}：${tr.label}` });
      } else {
        edgeBadges.push({ x: lx, y: ly, text: tr.label });
      }
    }
  }

  // Draw state nodes
  for (const s of stateList) {
    if (s.isStart) {
      out.push(`<circle cx="${(s.x + 12).toFixed(1)}" cy="${(s.y + 12).toFixed(1)}" r="9" fill="#006d64"/>`);
    } else {
      const isTerm = /done|cancelled|idle|subscribed/i.test(s.id);
      const isWarn = /fail|stop|drain|reconnect|resync/i.test(s.id);
      const cls = isWarn ? 'm-state-warn' : isTerm ? 'm-state-term' : 'm-state';
      out.push(`<rect class="${cls}" x="${s.x.toFixed(1)}" y="${s.y.toFixed(1)}" width="${s.w.toFixed(1)}" height="${s.h.toFixed(1)}" rx="14"/>`);
      const textStart = s.y + (s.h - s.lines.length * 19) / 2 + 14;
      s.lines.forEach((ln, idx) => {
        const tCls = idx === 0 ? 'm-node-title' : 'm-node-sub';
        out.push(`<text class="${tCls}" x="${(s.x + s.w / 2).toFixed(1)}" y="${(textStart + idx * 19).toFixed(1)}" text-anchor="middle">${escXml(ln)}</text>`);
      });
    }
  }

  // Draw edge badges or labels
  for (const b of edgeBadges) {
    if (b.num !== undefined) {
      out.push(`<circle cx="${b.x.toFixed(1)}" cy="${b.y.toFixed(1)}" r="10" fill="#006d64" stroke="#ffffff" stroke-width="1.6"/>`);
      out.push(`<text x="${b.x.toFixed(1)}" y="${(b.y + 3.8).toFixed(1)}" text-anchor="middle" fill="#ffffff" font-size="10.5" font-weight="700">${b.num}</text>`);
    } else {
      const w = measureText(b.text, 11) + 14;
      const bx = Math.max(8, Math.min(graphW - w - 8, b.x - w / 2));
      out.push(`<rect class="m-elbl-bg" x="${bx.toFixed(1)}" y="${(b.y - 10).toFixed(1)}" width="${w.toFixed(1)}" height="20" rx="10"/>`);
      out.push(`<text class="m-elbl" x="${(bx + w / 2).toFixed(1)}" y="${(b.y + 4).toFixed(1)}" text-anchor="middle">${escXml(b.text)}</text>`);
    }
  }

  // Draw transition condition legend below graph
  if (useLegend) {
    const lx = 24;
    const ly = graphH + 10;
    const lw = graphW - 48;
    out.push(`<rect x="${lx}" y="${ly}" width="${lw}" height="${legendH}" rx="10" fill="#ffffff" stroke="#e2e8f0" stroke-width="1.2"/>`);
    out.push(`<text x="${lx + 16}" y="${ly + 24}" fill="#0f172a" font-size="12" font-weight="700">状态流转触发条件对照表</text>`);
    const colSpan = (lw - 32) / legendCols;
    legendItems.forEach((item, idx) => {
      const col = idx % legendCols;
      const row = Math.floor(idx / legendCols);
      const ix = lx + 16 + col * colSpan;
      const iy = ly + 46 + row * legendRowH;
      out.push(`<circle cx="${(ix + 9).toFixed(1)}" cy="${(iy - 4).toFixed(1)}" r="8.5" fill="#006d64"/>`);
      out.push(`<text x="${(ix + 9).toFixed(1)}" y="${(iy - 0.5).toFixed(1)}" text-anchor="middle" fill="#ffffff" font-size="10" font-weight="700">${item.num}</text>`);
      const maxTxtW = colSpan - 32;
      let txt = item.text;
      if (measureText(txt, 11) > maxTxtW) {
        while (txt.length > 6 && measureText(txt + '…', 11) > maxTxtW) txt = txt.slice(0, -1);
        txt += '…';
      }
      out.push(`<text x="${(ix + 24).toFixed(1)}" y="${iy.toFixed(1)}" fill="#334155" font-size="11">${escXml(txt)}</text>`);
    });
  }

  out.push('</svg>');
  return out.join('\n');
}

/**
 * Render a Mermaid source block to a standalone SVG string.
 * Returns { svg, title } where title is a descriptive label.
 */
export function renderMermaidToSvg(source) {
  const code = String(source || '').trim();
  const firstLine = code.split(/\r?\n/)[0]?.trim() || '';
  if (/^(flowchart|graph)\b/i.test(firstLine)) {
    return { svg: renderFlowchart(code), title: '架构流程图' };
  }
  if (/^sequenceDiagram\b/i.test(firstLine)) {
    return { svg: renderSequenceDiagram(code), title: '时序交互图' };
  }
  if (/^stateDiagram(-v2)?\b/i.test(firstLine)) {
    return { svg: renderStateDiagram(code), title: '状态机流转图' };
  }
  // Safe fallback card for any unexpected Mermaid dialect
  const lines = code.split(/\r?\n/).slice(0, 12);
  const h = 48 + lines.length * 18;
  const body = lines
    .map((l, i) => `<text x="20" y="${42 + i * 18}" fill="#334155" font-size="12" font-family="ui-monospace, monospace">${escXml(l)}</text>`)
    .join('\n');
  return {
    svg: `${svgHeader(720, h, 'Mermaid 图')}\n${body}\n</svg>`,
    title: 'Mermaid 图',
  };
}
