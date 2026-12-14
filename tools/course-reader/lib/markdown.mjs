import { readFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';

export function escapeHtml(str) {
  return String(str)
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;');
}

export function parseFrontmatter(raw) {
  const text = raw.replace(/\r\n/g, '\n');
  if (!text.startsWith('---\n')) return { meta: {}, body: text };
  const end = text.indexOf('\n---\n', 4);
  if (end === -1) return { meta: {}, body: text };
  const block = text.slice(4, end);
  const meta = {};
  for (const line of block.split('\n')) {
    const idx = line.indexOf(':');
    if (idx === -1) continue;
    const key = line.slice(0, idx).trim();
    const val = line.slice(idx + 1).trim().replace(/^["']|["']$/g, '');
    if (key) meta[key] = val;
  }
  return { meta, body: text.slice(end + 5) };
}

function highlightCode(code, lang) {
  const html = escapeHtml(code);
  const l = (lang || '').toLowerCase();
  const isShell = ['sh', 'bash', 'gbnf'].includes(l);
  const isC = ['cpp', 'c++', 'c'].includes(l);
  const isKt = ['kotlin', 'kt'].includes(l);
  const isJs = ['js', 'javascript', 'ts', 'typescript'].includes(l);
  if (!isShell && !isC && !isKt && !isJs && l !== 'json') return html;

  const kw = isC
    ? 'const|constexpr|static|struct|class|void|int|int32_t|int64_t|uint32_t|size_t|float|double|bool|auto|for|while|if|else|return|nullptr|true|false|std|namespace|template|typename'
    : isKt
      ? 'val|var|fun|class|data|sealed|interface|object|suspend|override|private|public|internal|return|if|else|when|for|while|try|catch|finally|null|true|false|import|package'
      : isJs
        ? 'const|let|var|function|async|await|return|if|else|for|of|in|while|try|catch|new|class|import|export|from|null|undefined|true|false'
        : isShell
          ? 'git|node|adb|cmake|echo|cd|export|if|then|fi|for|do|done'
          : 'true|false|null';

  const commentPart = isShell ? '#[^\\n]*' : '\\/\\*[\\s\\S]*?\\*\\/|\\/\\/[^\\n]*';
  const re = new RegExp(
    `(${commentPart})|(&quot;(?:\\\\.|[^&]|&(?!quot;))*?&quot;|'(?:\\\\.|[^'])*?')|\\b(${kw})\\b|\\b(0x[0-9a-fA-F]+|\\d+(?:\\.\\d+)?)\\b`,
    'g'
  );
  return html.replace(re, (m, com, str, word, num) => {
    if (com) return `<span class="tok-com">${com}</span>`;
    if (str) return `<span class="tok-str">${str}</span>`;
    if (word) return `<span class="tok-kw">${word}</span>`;
    if (num) return `<span class="tok-num">${num}</span>`;
    return m;
  });
}

export function renderInline(text) {
  const codeSpans = [];
  let s = text.replace(/`([^`\n]+)`/g, (_, code) => {
    const i = codeSpans.length;
    codeSpans.push(`<code>${escapeHtml(code)}</code>`);
    return `\uE002${i}\uE003`;
  });
  s = escapeHtml(s);
  // Links
  s = s.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_, label, href) => {
    const ext = /^https?:\/\//.test(href) ? ' target="_blank" rel="noopener noreferrer"' : '';
    return `<a href="${href}"${ext}>${label}</a>`;
  });
  // Bold + italic
  s = s.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
  s = s.replace(/\*([^*]+)\*/g, '<em>$1</em>');
  return s.replace(/\uE002(\d+)\uE003/g, (_, i) => codeSpans[Number(i)]);
}

function parseTableRow(line) {
  return line.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map(c => c.trim());
}

function isTableSeparator(line) {
  return /^\|?(\s*:?-{3,}:?\s*\|)+\s*:?-{3,}:?\s*\|?$/.test(line.trim());
}

const CALLOUT_TITLES = {
  NOTE: ['note', '背景说明'],
  TIP: ['tip', '工程提示'],
  IMPORTANT: ['important', '核心结论'],
  WARNING: ['warning', '避坑提醒'],
};

export function renderMarkdown(markdown, { articleDir }) {
  const lines = markdown.replace(/\r\n/g, '\n').split('\n');
  const out = [];
  let i = 0;
  let h2Count = 0;
  let h3Count = 0;
  let figCount = 0;

  function renderSubMarkdown(subLines) {
    return renderMarkdown(subLines.join('\n'), { articleDir });
  }

  while (i < lines.length) {
    const line = lines[i];
    const trimmed = line.trim();

    if (!trimmed) {
      i++;
      continue;
    }

    // Horizontal rule
    if (/^---+$/.test(trimmed)) {
      out.push('<hr class="section-rule">');
      i++;
      continue;
    }

    // Inline widget directive: :::widget name | Outline Label :::
    const widgetMatch = trimmed.match(/^:::widget\s+([a-zA-Z0-9_-]+)(?:\s*\|\s*(.+?))?\s*:::$/);
    if (widgetMatch) {
      const [, name, title] = widgetMatch;
      const widgetPath = join(articleDir, 'widgets', `${name}.html`);
      if (!existsSync(widgetPath)) {
        throw new Error(`找不到交互组件文件: ${widgetPath}`);
      }
      const widgetHtml = readFileSync(widgetPath, 'utf8').trim();
      const label = escapeHtml((title || name).trim());
      out.push(
        `<section class="widget-stage" id="widget-${escapeHtml(name)}" data-outline="widget" data-name="${label}" aria-label="${label}">\n${widgetHtml}\n</section>`
      );
      i++;
      continue;
    }

    // Collapsible <details> block (rendered as smooth CSS-grid accordion!)
    if (trimmed.startsWith('<details')) {
      let summary = '展开查看';
      const inner = [];
      i++;
      while (i < lines.length && !lines[i].trim().startsWith('</details>')) {
        const cur = lines[i].trim();
        const sm = cur.match(/^<summary>(.*)<\/summary>$/);
        if (sm) {
          summary = sm[1].trim();
        } else {
          inner.push(lines[i]);
        }
        i++;
      }
      if (i < lines.length && lines[i].trim().startsWith('</details>')) i++;
      out.push(
        `<div class="qa-card" data-acc>` +
        `<button type="button" class="qa-trigger" aria-expanded="false"><span class="qa-q">${renderInline(summary)}</span><span class="qa-chev" data-icon="chev"></span></button>` +
        `<div class="acc-panel"><div class="acc-inner"><div class="qa-body">${renderSubMarkdown(inner)}</div></div></div>` +
        `</div>`
      );
      continue;
    }

    // Fenced code or math block
    const fenceMatch = trimmed.match(/^```([a-zA-Z0-9_+-]*)(?:\s+(.*))?$/);
    if (fenceMatch) {
      const lang = fenceMatch[1] || '';
      const metaLabel = fenceMatch[2] || '';
      const codeLines = [];
      i++;
      while (i < lines.length && !lines[i].trim().startsWith('```')) {
        codeLines.push(lines[i]);
        i++;
      }
      if (i < lines.length) i++;
      const codeText = codeLines.join('\n');
      if (lang.toLowerCase() === 'math') {
        const titleHtml = metaLabel ? `<div class="math-title">${escapeHtml(metaLabel)}</div>` : '';
        out.push(
          `<div class="math-block" role="note">${titleHtml}<div class="math-body">${escapeHtml(codeText).replaceAll('\n', '<br>')}</div></div>`
        );
      } else {
        const label = metaLabel || lang || 'text';
        out.push(
          `<div class="code-block"><div class="code-head"><span class="code-lang">${escapeHtml(label)}</span><button type="button" class="copy-btn" data-copy>复制代码</button></div><pre><code class="lang-${escapeHtml(lang.toLowerCase())}">${highlightCode(codeText, lang)}</code></pre></div>`
        );
      }
      continue;
    }

    // Headings (## and ###)
    const hMatch = line.match(/^(#{2,4})\s+(.+?)(?:\s+\{#([a-zA-Z0-9_-]+)\})?\s*$/);
    if (hMatch) {
      const level = hMatch[1].length;
      const rawTitle = hMatch[2].trim();
      let id = hMatch[3];
      if (level === 2) {
        h2Count++;
        h3Count = 0;
        if (!id) id = `sec-${h2Count}`;
      } else if (level === 3) {
        h3Count++;
        if (!id) id = `sec-${h2Count}-${h3Count}`;
      } else if (!id) {
        id = `sec-${h2Count}-${h3Count}-${i}`;
      }
      const cleanName = rawTitle.replace(/`([^`]+)`/g, '$1').replace(/\*\*([^*]+)\*\*/g, '$1');
      const outlineAttr = level <= 3 ? ` data-outline="h${level}" data-name="${escapeHtml(cleanName)}"` : '';
      out.push(`<h${level} id="${escapeHtml(id)}"${outlineAttr}>${renderInline(rawTitle)}</h${level}>`);
      i++;
      continue;
    }

    // Standalone image / inline SVG diagram: ![caption](assets/foo.svg)
    const imgMatch = trimmed.match(/^!\[([^\]]*)\]\(([^)\s]+)\)$/);
    if (imgMatch) {
      const [, caption, src] = imgMatch;
      figCount++;
      const figId = `fig-${figCount}`;
      const shortName = caption.split(/[：:｜|]/)[0].trim() || `图解 ${figCount}`;
      const resolved = join(articleDir, src);
      if (src.endsWith('.svg') && existsSync(resolved)) {
        const svgBuf = readFileSync(resolved);
        const dataUri = `data:image/svg+xml;base64,${svgBuf.toString('base64')}`;
        out.push(
          `<figure class="diagram-fig" id="${figId}" data-outline="diagram" data-name="${escapeHtml(shortName)}" data-diagram-idx="${figCount - 1}">` +
          `<div class="diagram-stage" data-zoom role="button" tabindex="0" aria-label="点击放大查看图解：${escapeHtml(shortName)}">` +
          `<button type="button" class="zoom-fab" data-zoom-btn data-icon="expand" aria-label="放大查看图解"></button>` +
          `<img src="${dataUri}" alt="${escapeHtml(caption || shortName)}" decoding="async">` +
          `</div>` +
          (caption ? `<figcaption>${renderInline(caption)}</figcaption>` : '') +
          `</figure>`
        );
      } else {
        out.push(
          `<figure class="diagram-fig" id="${figId}" data-outline="diagram" data-name="${escapeHtml(shortName)}">` +
          `<img src="${escapeHtml(src)}" alt="${escapeHtml(caption)}" loading="lazy">` +
          (caption ? `<figcaption>${renderInline(caption)}</figcaption>` : '') +
          `</figure>`
        );
      }
      i++;
      continue;
    }

    // Blockquote or GitHub Callout (> [!NOTE] ...)
    if (trimmed.startsWith('>')) {
      const quoteLines = [];
      while (i < lines.length && lines[i].trim().startsWith('>')) {
        quoteLines.push(lines[i].replace(/^\s*>\s?/, ''));
        i++;
      }
      const first = quoteLines[0]?.trim() || '';
      const calloutMatch = first.match(/^\[!(NOTE|TIP|IMPORTANT|WARNING)\](?:\s+(.*))?$/);
      if (calloutMatch) {
        const [, kind, customTitle] = calloutMatch;
        const [cls, defaultTitle] = CALLOUT_TITLES[kind];
        const title = customTitle?.trim() || defaultTitle;
        const body = renderSubMarkdown(quoteLines.slice(1));
        out.push(
          `<div class="callout callout-${cls}" role="note"><div class="callout-title">${escapeHtml(title)}</div><div class="callout-body">${body}</div></div>`
        );
      } else {
        out.push(`<blockquote>${renderSubMarkdown(quoteLines)}</blockquote>`);
      }
      continue;
    }

    // Pipe Table
    if (trimmed.includes('|') && i + 1 < lines.length && isTableSeparator(lines[i + 1])) {
      const headers = parseTableRow(lines[i]);
      const aligns = parseTableRow(lines[i + 1]).map(cell => {
        if (cell.startsWith(':') && cell.endsWith(':')) return 'center';
        if (cell.endsWith(':')) return 'right';
        return 'left';
      });
      i += 2;
      const rows = [];
      while (i < lines.length && lines[i].trim() && lines[i].includes('|')) {
        rows.push(parseTableRow(lines[i]));
        i++;
      }
      const thead = headers
        .map((h, idx) => `<th style="text-align:${aligns[idx] || 'left'}">${renderInline(h)}</th>`)
        .join('');
      const tbody = rows
        .map(row => '<tr>' + headers.map((_, idx) => `<td style="text-align:${aligns[idx] || 'left'}">${renderInline(row[idx] || '')}</td>`).join('') + '</tr>')
        .join('');
      out.push(`<div class="tablewrap"><table><thead><tr>${thead}</tr></thead><tbody>${tbody}</tbody></table></div>`);
      continue;
    }

    // Unordered list
    if (/^[-*+]\s+/.test(trimmed)) {
      const items = [];
      while (i < lines.length && /^[-*+]\s+/.test(lines[i].trim())) {
        items.push(lines[i].trim().replace(/^[-*+]\s+/, ''));
        i++;
      }
      out.push('<ul>' + items.map(it => `<li>${renderInline(it)}</li>`).join('') + '</ul>');
      continue;
    }

    // Ordered list
    if (/^\d+\.\s+/.test(trimmed)) {
      const items = [];
      while (i < lines.length && /^\d+\.\s+/.test(lines[i].trim())) {
        items.push(lines[i].trim().replace(/^\d+\.\s+/, ''));
        i++;
      }
      out.push('<ol>' + items.map(it => `<li>${renderInline(it)}</li>`).join('') + '</ol>');
      continue;
    }

    // Paragraph
    const paraLines = [];
    while (
      i < lines.length &&
      lines[i].trim() &&
      !/^(#{2,4}\s+|```|:::widget\s|!\[[^\]]*\]\(|>|[-*+]\s+|\d+\.\s+|---+$|<details)/.test(lines[i].trim()) &&
      !(lines[i].includes('|') && i + 1 < lines.length && isTableSeparator(lines[i + 1]))
    ) {
      paraLines.push(lines[i].trim());
      i++;
    }
    if (paraLines.length) {
      out.push(`<p>${renderInline(paraLines.join(' '))}</p>`);
    } else {
      i++;
    }
  }

  return out.join('\n');
}
