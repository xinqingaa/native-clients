/**
 * Zero-dependency Markdown compiler for the unified multi-shelf reader.
 * Supports:
 * - Standard GFM headings, nested ul/ol lists, blockquotes, pipe tables, horizontal rules
 * - Optional YAML frontmatter OR pure Markdown starting with `# Title`
 * - GitHub Callouts (> [!NOTE|TIP|IMPORTANT|WARNING|CAUTION]) rendered as <div> (never <aside>)
 * - Single-pass syntax-highlighted fenced code blocks + copy button
 * - Math blocks (```math)
 * - Offline Mermaid diagrams (```mermaid) rendered via mermaid-svg.mjs -> Base64 isolated <img>
 * - Local SVG/raster images embedded as Base64 data URIs inside .diagram-fig (click-to-zoom)
 * - Edge-AI interactive widgets (:::widget <path> | <title> :::) with basename ID derivation
 * - Smooth <details> accordions with wrapped <span class="qa-q">
 * - Relative .md link rewriting via resolveLink(href)
 */
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { renderMermaidToSvg } from './mermaid-svg.mjs';
import { minifySvg } from './minify.mjs';

export function escapeHtml(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

export function slugify(text, usedSlugs) {
  let base = String(text)
    .replace(/`([^`]+)`/g, '$1')
    .replace(/<[^>]+>/g, '')
    .trim()
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s-]/gu, '')
    .replace(/\s+/g, '-')
    .replace(/-+/g, '-')
    .replace(/^-|-$/g, '');
  if (!base) base = 'sec';
  if (!usedSlugs) return base;
  let candidate = base;
  let n = 2;
  while (usedSlugs.has(candidate)) {
    candidate = `${base}-${n++}`;
  }
  usedSlugs.add(candidate);
  return candidate;
}

export function parseFrontmatter(raw) {
  const m = raw.match(/^---\r?\n([\s\S]*?)\r?\n---\r?\n([\s\S]*)$/);
  if (!m) return { meta: {}, body: raw };
  const meta = {};
  for (const line of m[1].split(/\r?\n/)) {
    const kv = line.match(/^([A-Za-z0-9_-]+):\s*(.*)$/);
    if (!kv) continue;
    let val = kv[2].trim();
    if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
      val = val.slice(1, -1);
    }
    meta[kv[1]] = val;
  }
  return { meta, body: m[2] };
}

/**
 * Extract document title & lead paragraph cleanly from pure Markdown (no frontmatter required).
 * Also strips the leading `# H1` so the template renders a single hero H1 without duplication.
 */
export function extractDocMeta(raw, fallbackTitle = '') {
  const { meta, body } = parseFrontmatter(raw);
  const lines = body.split(/\r?\n/);
  let title = meta.title || '';
  let lead = meta.lead || '';
  let startIdx = 0;

  // Skip leading empty lines or HTML anchor lines
  while (startIdx < lines.length && lines[startIdx].trim() === '') startIdx++;
  if (startIdx < lines.length && /^#\s+/.test(lines[startIdx])) {
    if (!title) title = lines[startIdx].replace(/^#\s+/, '').trim();
    startIdx++;
  }

  // Extract first non-meta paragraph as lead if not specified in frontmatter
  let bodyStart = startIdx;
  if (!lead) {
    let pIdx = startIdx;
    while (pIdx < lines.length && lines[pIdx].trim() === '') pIdx++;
    if (
      pIdx < lines.length &&
      !/^(#{1,6}\s|>|[-*+]\s|\d+\.\s|```|\||---|!\[|<a\s|:::)/.test(lines[pIdx].trim())
    ) {
      const pLines = [];
      let cur = pIdx;
      while (cur < lines.length && lines[cur].trim() !== '' && !/^(#{1,6}\s|>|[-*+]\s|\d+\.\s|```|\||---|!\[|<a\s|:::)/.test(lines[cur].trim())) {
        pLines.push(lines[cur].trim());
        cur++;
      }
      const candidate = pLines.join(' ');
      // Only promote to hero lead if it's a clean intro paragraph (not a nav link bar)
      if (candidate.length >= 16 && !/^\[.+\]\(.+\)(\s*[·|]\s*\[.+\]\(.+\))+$/.test(candidate)) {
        lead = candidate;
        bodyStart = cur;
      }
    }
  }

  return {
    meta: { ...meta, title: title || fallbackTitle, lead },
    body: lines.slice(bodyStart).join('\n'),
  };
}

/** Single-pass syntax highlighter (comments | strings | keywords | numbers). */
function highlightCode(code, lang) {
  const l = (lang || '').toLowerCase();
  if (!['c', 'cpp', 'c++', 'kotlin', 'kt', 'java', 'js', 'javascript', 'ts', 'typescript', 'python', 'py', 'bash', 'sh', 'zsh', 'json', 'yaml', 'xml', 'sql', 'groovy', 'gradle'].includes(l)) {
    return escapeHtml(code);
  }
  const kwList =
    'const|let|var|function|return|if|else|for|while|switch|case|break|continue|class|struct|enum|interface|object|data|sealed|suspend|fun|val|import|export|from|as|try|catch|finally|throw|new|null|true|false|void|int|int32_t|int64_t|uint32_t|uint64_t|size_t|float|double|bool|char|auto|static|inline|override|private|public|protected|internal|companion|def|async|await|in|of|with|when|this|super|sizeof|nullptr|std|SELECT|FROM|WHERE|INSERT|UPDATE|DELETE|CREATE|TABLE|INDEX|JOIN|AND|OR|NOT|ON|AS|BY|ORDER|GROUP|LIMIT';
  const tokenRe =
    /(\/\/[^\n]*|\/\*[\s\S]*?\*\/|#[^\n]*)|("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`)|\b(const|let|var|function|return|if|else|for|while|switch|case|break|continue|class|struct|enum|interface|object|data|sealed|suspend|fun|val|import|export|from|as|try|catch|finally|throw|new|null|true|false|void|int|int32_t|int64_t|uint32_t|uint64_t|size_t|float|double|bool|char|auto|static|inline|override|private|public|protected|internal|companion|def|async|await|in|of|with|when|this|super|sizeof|nullptr|std|SELECT|FROM|WHERE|INSERT|UPDATE|DELETE|CREATE|TABLE|INDEX|JOIN|AND|OR|NOT|ON|AS|BY|ORDER|GROUP|LIMIT)\b|\b(0x[0-9a-fA-F]+|\d+(?:\.\d+)?)\b/g;
  void kwList;

  let out = '';
  let last = 0;
  let m;
  while ((m = tokenRe.exec(code)) !== null) {
    if (m.index > last) out += escapeHtml(code.slice(last, m.index));
    const [full, comment, str, kw, num] = m;
    if (comment) {
      // Only highlight `#` comments in shell/python/yaml/groovy
      if (comment.startsWith('#') && !['py', 'python', 'bash', 'sh', 'zsh', 'yaml'].includes(l)) {
        out += escapeHtml(full);
      } else {
        out += `<span class="tok-c">${escapeHtml(comment)}</span>`;
      }
    } else if (str) {
      out += `<span class="tok-s">${escapeHtml(str)}</span>`;
    } else if (kw) {
      out += `<span class="tok-k">${escapeHtml(kw)}</span>`;
    } else if (num) {
      out += `<span class="tok-n">${escapeHtml(num)}</span>`;
    } else {
      out += escapeHtml(full);
    }
    last = m.index + full.length;
  }
  if (last < code.length) out += escapeHtml(code.slice(last));
  return out;
}

export function renderInline(text, opts = {}) {
  if (!text) return '';
  const resolveLink = opts.resolveLink || (href => href);
  const tokens = [];
  const stash = html => {
    const idx = tokens.length;
    tokens.push(html);
    return `\uE000${idx}\uE001`;
  };

  let s = String(text);

  // 1. Inline code
  s = s.replace(/`([^`]+)`/g, (_, code) => stash(`<code>${escapeHtml(code)}</code>`));

  // 2. Links [text](href)
  s = s.replace(/\[([^\]]+)\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g, (_, label, href) => {
    const resolved = resolveLink(href);
    if (resolved === null) {
      // Keep repository-only references identifiable without sending readers to a missing file.
      return stash(`<span title="仓库内路径 · ${escapeHtml(href)}">${renderInline(label, opts)}</span>`);
    }
    const isExt = /^https?:\/\//i.test(resolved);
    const attrs = isExt ? ' target="_blank" rel="noopener noreferrer"' : '';
    const inner = renderInline(label, opts);
    return stash(`<a href="${escapeHtml(resolved)}"${attrs}>${inner}</a>`);
  });

  // 3. Escape raw HTML
  s = escapeHtml(s);

  // 4. Bold + italic, bold, italic, strikethrough
  s = s.replace(/\*\*\*([^*]+?)\*\*\*/g, '<strong><em>$1</em></strong>');
  s = s.replace(/\*\*([^*\n]+?)\*\*/g, '<strong>$1</strong>');
  s = s.replace(/~~([^~\n]+?)~~/g, '<del>$1</del>');
  s = s.replace(/(^|[\s(（【「『，。；：])\*([^*\n]+?)\*(?=[\s)）】」』，。；：,.!?]|$)/g, '$1<em>$2</em>');

  // 5. Restore stashed HTML tokens
  return s.replace(/\uE000(\d+)\uE001/g, (_, idx) => tokens[Number(idx)]);
}

const ZOOM_SVG =
  '<svg class="ico" viewBox="0 0 24 24" aria-hidden="true"><path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7"/></svg>';

function renderDiagramFigure({ id, src, alt, caption, index }) {
  const label = alt || caption || `配图 ${index}`;
  const figcap = caption ? `<figcaption>${escapeHtml(caption)}</figcaption>` : '';
  return [
    `<figure class="diagram-fig" id="${escapeHtml(id)}" data-title="${escapeHtml(label)}">`,
    `<div class="diagram-stage" role="button" tabindex="0" aria-label="点击放大查看：${escapeHtml(label)}">`,
    `<img src="${escapeHtml(src)}" alt="${escapeHtml(label)}" loading="eager">`,
    `<button class="zoom-fab" type="button" aria-label="放大查看图 ${index}">${ZOOM_SVG}</button>`,
    `</div>`,
    figcap,
    `</figure>`,
  ].join('');
}

function registerAsset(absPath, resolveAsset) {
  if (resolveAsset) return resolveAsset({ kind: 'file', absPath });
  const ext = path.extname(absPath).toLowerCase();
  const buf = fs.readFileSync(absPath);
  const mime =
    ext === '.svg' ? 'image/svg+xml'
      : ext === '.png' ? 'image/png'
        : ext === '.jpg' || ext === '.jpeg' ? 'image/jpeg'
          : ext === '.webp' ? 'image/webp'
            : 'application/octet-stream';
  return `data:${mime};base64,${buf.toString('base64')}`;
}

function registerMermaidSvg(svgText, resolveAsset) {
  const minSvg = minifySvg(svgText);
  if (resolveAsset) {
    const hash = crypto.createHash('sha1').update(minSvg).digest('hex').slice(0, 10);
    return resolveAsset({ kind: 'svg', name: `m-${hash}.svg`, content: minSvg });
  }
  return `data:image/svg+xml;base64,${Buffer.from(minSvg, 'utf8').toString('base64')}`;
}

/**
 * Parse a nested Markdown list (ul or ol) supporting arbitrary indentation.
 */
function parseListBlock(lines, startIdx, opts) {
  const itemRe = /^(\s*)([-*+]|\d+\.)\s+(.*)$/;
  const items = [];
  let i = startIdx;

  while (i < lines.length) {
    const line = lines[i];
    if (line.trim() === '') {
      // Peek ahead: if next non-empty line is a list item at same/deeper indent, continue
      let next = i + 1;
      while (next < lines.length && lines[next].trim() === '') next++;
      if (next < lines.length && itemRe.test(lines[next])) {
        i = next;
        continue;
      }
      break;
    }
    const m = line.match(itemRe);
    if (m) {
      const indent = m[1].replace(/\t/g, '  ').length;
      const ordered = /^\d+\./.test(m[2]);
      items.push({ indent, ordered, text: m[3].trim() });
      i++;
      continue;
    }
    // Continuation line indented under previous item
    if (items.length && /^\s{2,}\S/.test(line)) {
      items[items.length - 1].text += ' ' + line.trim();
      i++;
      continue;
    }
    break;
  }

  // Build nested tree from flat indent items
  function buildTree(arr, idx, baseIndent) {
    const ordered = arr[idx].ordered;
    const tag = ordered ? 'ol' : 'ul';
    const chunks = [`<${tag}>`];
    let cur = idx;

    while (cur < arr.length) {
      const it = arr[cur];
      if (it.indent < baseIndent) break;
      if (it.indent > baseIndent) {
        // Attach nested list to previous <li>
        const nested = buildTree(arr, cur, it.indent);
        if (chunks.length > 1 && chunks[chunks.length - 1].endsWith('</li>')) {
          chunks[chunks.length - 1] = chunks[chunks.length - 1].slice(0, -5) + nested.html + '</li>';
        } else {
          chunks.push(`<li>${nested.html}</li>`);
        }
        cur = nested.nextIdx;
        continue;
      }
      if (it.ordered !== ordered) break;
      chunks.push(`<li>${renderInline(it.text, opts)}</li>`);
      cur++;
    }
    chunks.push(`</${tag}>`);
    return { html: chunks.join('\n'), nextIdx: cur };
  }

  const res = buildTree(items, 0, items[0].indent);
  return { html: res.html, nextIdx: i };
}

/**
 * Compile Markdown body to HTML + outline items + diagram count.
 */
export function renderMarkdown(markdownBody, options = {}) {
  const {
    baseDir = process.cwd(),
    widgetsRoot = null,
    resolveLink = href => href,
    resolveAsset = null,
    usedSlugs = new Set(),
  } = options;

  const inlineOpts = { resolveLink };
  const outline = [];
  const lines = String(markdownBody || '').split(/\r?\n/);
  const out = [];
  let diagramCount = 0;
  let widgetCount = 0;
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];
    const trimmed = line.trim();

    // Blank line
    if (!trimmed) {
      i++;
      continue;
    }

    // Standalone HTML anchor <a id="..."></a>
    const anchorM = trimmed.match(/^<a\s+id="([^"]+)"><\/a>$/i);
    if (anchorM) {
      out.push(`<span class="md-anchor" id="${escapeHtml(anchorM[1])}"></span>`);
      i++;
      continue;
    }

    // Horizontal rule
    if (/^(-{3,}|\*{3,}|_{3,})$/.test(trimmed)) {
      out.push('<hr>');
      i++;
      continue;
    }

    // Widget slot: :::widget <path> | <title> :::
    const widgetM = trimmed.match(/^:::widget\s+([^|\s]+)\s*(?:\|\s*(.+?))?\s*:::$/);
    if (widgetM) {
      const widgetPath = widgetM[1].trim();
      const widgetTitle = (widgetM[2] || widgetPath).trim();
      widgetCount++;
      const shortName = path.basename(widgetPath);
      const widgetId = `widget-${shortName}`;
      const rootDir = widgetsRoot || path.join(baseDir, 'widgets');
      const htmlPath = path.join(rootDir, `${widgetPath}.html`);
      let inner = `<p class="widget-missing">交互组件未找到：<code>${escapeHtml(widgetPath)}</code></p>`;
      if (fs.existsSync(htmlPath)) {
        inner = fs.readFileSync(htmlPath, 'utf8');
      }
      outline.push({ id: widgetId, title: widgetTitle, kind: 'widget', level: 2 });
      out.push(
        `<section class="widget-card" id="${escapeHtml(widgetId)}" data-widget="${escapeHtml(widgetPath)}">\n${inner}\n</section>`,
      );
      i++;
      continue;
    }

    // <details> collapsible block (custom smooth grid accordion)
    if (/^<details\b/i.test(trimmed)) {
      const isOpen = /\bopen\b/i.test(trimmed);
      const innerLines = [];
      let summaryText = '展开查看';
      i++;
      while (i < lines.length && !/^<\/details>/i.test(lines[i].trim())) {
        const sm = lines[i].trim().match(/^<summary>([\s\S]*?)<\/summary>$/i);
        if (sm) {
          summaryText = sm[1].trim();
        } else {
          innerLines.push(lines[i]);
        }
        i++;
      }
      if (i < lines.length && /^<\/details>/i.test(lines[i].trim())) i++;
      const bodyRendered = renderMarkdown(innerLines.join('\n'), {
        ...options,
        usedSlugs,
      });
      const chevron =
        '<span class="qa-chev" aria-hidden="true"><svg class="ico" viewBox="0 0 24 24"><path d="M9 6l6 6-6 6"/></svg></span>';
      out.push(
        `<div class="qa-card${isOpen ? ' open' : ''}" data-acc>` +
          `<button class="qa-trigger" type="button" aria-expanded="${isOpen ? 'true' : 'false'}">` +
          `<span class="qa-q">${renderInline(summaryText, inlineOpts)}</span>${chevron}` +
          `</button>` +
          `<div class="acc-panel"><div class="acc-inner"><div class="qa-body">${bodyRendered.html}</div></div></div>` +
          `</div>`,
      );
      continue;
    }

    // Fenced code / math / mermaid block (supports optional title after language, e.g. ```cpp Title)
    const fenceM = trimmed.match(/^```([A-Za-z0-9_+.-]*)(?:\s+(.*))?$/);
    if (fenceM) {
      const lang = fenceM[1] || '';
      const fenceTitle = (fenceM[2] || '').trim();
      const codeLines = [];
      i++;
      while (i < lines.length && !/^```\s*$/.test(lines[i].trim())) {
        codeLines.push(lines[i]);
        i++;
      }
      if (i < lines.length) i++;
      const rawCode = codeLines.join('\n');

      if (lang.toLowerCase() === 'mermaid') {
        diagramCount++;
        const { svg, title } = renderMermaidToSvg(rawCode);
        const src = registerMermaidSvg(svg, resolveAsset);
        const diagId = slugify(`mermaid-${diagramCount}`, usedSlugs);
        const displayTitle = fenceTitle || `${title} #${diagramCount}`;
        outline.push({ id: diagId, title: displayTitle, kind: 'diagram', level: 2 });
        out.push(
          renderDiagramFigure({
            id: diagId,
            src,
            alt: displayTitle,
            caption: `${displayTitle}（离线矢量渲染 · 点击放大查看）`,
            index: diagramCount,
          }),
        );
        continue;
      }

      if (lang.toLowerCase() === 'math') {
        const capHtml = fenceTitle ? `<div class="math-cap">${escapeHtml(fenceTitle)}</div>` : '';
        out.push(`<div class="math-block">${capHtml}<pre>${escapeHtml(rawCode)}</pre></div>`);
        continue;
      }

      const langLabel = lang ? lang.toUpperCase() : 'TEXT';
      const titleSpan = fenceTitle ? `<span class="code-title">${escapeHtml(fenceTitle)}</span>` : '';
      out.push(
        `<div class="code-wrap">` +
          `<div class="code-bar"><div class="flex"><span class="code-lang">${escapeHtml(langLabel)}</span>${titleSpan}</div>` +
          `<button class="code-copy" type="button">复制</button></div>` +
          `<pre><code class="lang-${escapeHtml(lang.toLowerCase())}">${highlightCode(rawCode, lang)}</code></pre>` +
          `</div>`,
      );
      continue;
    }

    // Headings
    const headM = trimmed.match(/^(#{1,6})\s+(.+)$/);
    if (headM) {
      const level = headM[1].length;
      const rawTitle = headM[2].trim();
      const plainTitle = rawTitle.replace(/`([^`]+)`/g, '$1').replace(/\*\*([^*]+)\*\*/g, '$1');
      const id = slugify(plainTitle, usedSlugs);
      if (level === 2 || level === 3) {
        outline.push({ id, title: plainTitle, kind: 'heading', level });
      }
      out.push(`<h${level} id="${escapeHtml(id)}">${renderInline(rawTitle, inlineOpts)}</h${level}>`);
      i++;
      continue;
    }

    // Standalone image: ![alt](src "optional title")
    const imgM = trimmed.match(/^!\[([^\]]*)\]\(([^)\s]+)(?:\s+"([^"]*)")?\)$/);
    if (imgM) {
      const alt = imgM[1].trim();
      const src = imgM[2].trim();
      const titleCap = (imgM[3] || '').trim();
      const absImg = path.resolve(baseDir, src);
      diagramCount++;
      const diagId = slugify(alt || `diagram-${diagramCount}`, usedSlugs);
      if (fs.existsSync(absImg)) {
        const src = registerAsset(absImg, resolveAsset);
        outline.push({ id: diagId, title: alt || `配图 ${diagramCount}`, kind: 'diagram', level: 2 });
        out.push(
          renderDiagramFigure({
            id: diagId,
            src,
            alt: alt || `配图 ${diagramCount}`,
            caption: titleCap || alt,
            index: diagramCount,
          }),
        );
      } else {
        out.push(
          `<figure class="diagram-fig" id="${escapeHtml(diagId)}"><p class="widget-missing">图片未找到：<code>${escapeHtml(src)}</code></p></figure>`,
        );
      }
      i++;
      continue;
    }

    // Blockquote / GitHub Callout
    if (trimmed.startsWith('>')) {
      const bqLines = [];
      while (i < lines.length && lines[i].trim().startsWith('>')) {
        bqLines.push(lines[i].trim().replace(/^>\s?/, ''));
        i++;
      }
      const calloutM = bqLines[0]?.match(/^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*(.*)$/i);
      if (calloutM) {
        const kind = calloutM[1].toLowerCase();
        const kindLabelMap = {
          note: '补充说明',
          tip: '实践提示',
          important: '关键结论',
          warning: '工程警示',
          caution: '高危红线',
        };
        const titleTxt = calloutM[2].trim() || kindLabelMap[kind] || calloutM[1];
        const bodyMd = bqLines.slice(1).join('\n');
        const bodyHtml = renderMarkdown(bodyMd, { ...options, usedSlugs }).html;
        out.push(
          `<div class="callout callout-${escapeHtml(kind)}">` +
            `<div class="callout-title">${renderInline(titleTxt, inlineOpts)}</div>` +
            `<div class="callout-body">${bodyHtml}</div>` +
            `</div>`,
        );
      } else {
        const bodyHtml = renderMarkdown(bqLines.join('\n'), { ...options, usedSlugs }).html;
        out.push(`<blockquote>${bodyHtml}</blockquote>`);
      }
      continue;
    }

    // Pipe table
    if (
      trimmed.includes('|') &&
      i + 1 < lines.length &&
      /^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)+\|?\s*$/.test(lines[i + 1])
    ) {
      const splitRow = row => {
        let r = row.trim();
        if (r.startsWith('|')) r = r.slice(1);
        if (r.endsWith('|')) r = r.slice(0, -1);
        // Split on unescaped pipe (preserve pipes inside inline code)
        const cells = [];
        let cur = '';
        let inCode = false;
        for (let k = 0; k < r.length; k++) {
          const ch = r[k];
          if (ch === '`') inCode = !inCode;
          if (ch === '|' && !inCode && r[k - 1] !== '\\') {
            cells.push(cur.trim());
            cur = '';
          } else {
            cur += ch;
          }
        }
        cells.push(cur.trim());
        return cells;
      };

      const headers = splitRow(lines[i]);
      i += 2; // skip header + separator
      const rows = [];
      while (i < lines.length && lines[i].trim() !== '' && lines[i].includes('|')) {
        rows.push(splitRow(lines[i]));
        i++;
      }
      const ths = headers.map(h => `<th>${renderInline(h, inlineOpts)}</th>`).join('');
      const trs = rows
        .map(r => `<tr>${headers.map((_, ci) => `<td>${renderInline(r[ci] || '', inlineOpts)}</td>`).join('')}</tr>`)
        .join('\n');
      out.push(`<div class="table-wrap"><table><thead><tr>${ths}</tr></thead><tbody>${trs}</tbody></table></div>`);
      continue;
    }

    // Nested ul / ol list
    if (/^\s*([-*+]|\d+\.)\s+/.test(line)) {
      const listRes = parseListBlock(lines, i, inlineOpts);
      out.push(listRes.html);
      i = listRes.nextIdx;
      continue;
    }

    // Paragraph
    const pLines = [];
    while (i < lines.length) {
      const cur = lines[i];
      const ct = cur.trim();
      if (
        !ct ||
        /^(#{1,6}\s|>|```|(-{3,}|\*{3,}|_{3,})$|!\[|<details\b|<a\s+id=|:::widget\s)/.test(ct) ||
        /^\s*([-*+]|\d+\.)\s+/.test(cur) ||
        (ct.includes('|') && i + 1 < lines.length && /^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)+\|?\s*$/.test(lines[i + 1]))
      ) {
        break;
      }
      pLines.push(ct);
      i++;
    }
    if (pLines.length) {
      out.push(`<p>${renderInline(pLines.join(' '), inlineOpts)}</p>`);
    } else {
      // Safety advance
      out.push(`<p>${renderInline(trimmed, inlineOpts)}</p>`);
      i++;
    }
  }

  return {
    html: out.join('\n'),
    outline,
    diagramCount,
    widgetCount,
  };
}
