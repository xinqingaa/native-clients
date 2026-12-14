// Zero-dependency Markdown-enhancer static site builder for Edge-AI lessons.
import { readFileSync, writeFileSync, existsSync, readdirSync, mkdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';
import { escapeHtml, parseFrontmatter, renderInline, renderMarkdown } from './lib/markdown.mjs';

const repoRoot = fileURLToPath(new URL('../../', import.meta.url));
const toolRoot = fileURLToPath(new URL('./', import.meta.url));
const outRoot = join(repoRoot, 'courses/edge-ai');
const contentRoot = join(toolRoot, 'content/edge-ai');
const checkOnly = process.argv.includes('--check');

function fill(templateText, vars) {
  return templateText.replace(/{{(\w+)}}/g, (_, key) => {
    if (!Object.hasOwn(vars, key)) throw new Error(`未知模板变量: ${key}`);
    return vars[key];
  });
}

// Parse the 20-article curriculum into strictly TWO top-level categories:
// 1. 基础底座 (8 篇)
// 2. 核心场景方法论 (12 篇，内部带 3 个轻量主题分节标记)
function parseCurriculum() {
  const md = readFileSync(join(repoRoot, 'docs/edge-ai/curriculum.md'), 'utf8').replace(/\r\n/g, '\n');
  const categories = [
    { key: 'foundations', label: '基础底座', desc: '8 篇 · 去术语墙，小数字与动画打穿推理黑盒', items: [] },
    { key: 'scenarios', label: '核心场景方法论', desc: '12 篇 · 开源拆解、多模态与核心能力、移动端治理与落地', items: [] },
  ];
  const byCat = { foundations: categories[0], scenarios: categories[1] };
  let curCat = null;
  let curSub = '';

  for (const line of md.split('\n')) {
    if (line.includes('<a id="foundations">')) { curCat = byCat.foundations; curSub = ''; }
    else if (line.includes('<a id="open-source">')) { curCat = byCat.scenarios; curSub = '开源拆解'; }
    else if (line.includes('<a id="capabilities">')) { curCat = byCat.scenarios; curSub = '多模态与核心能力'; }
    else if (line.includes('<a id="engineering">')) { curCat = byCat.scenarios; curSub = '移动端治理与自研落地'; }
    else if (line.startsWith('## 五、')) { curCat = null; }

    if (!curCat || !line.startsWith('| **')) continue;
    const cells = line.split('|').slice(1, -1).map(s => s.trim());
    const idTitle = cells[0].match(/^\*\*([FS]\d{2})｜(.+?)\*\*$/);
    if (!idTitle) continue;
    const [, id, title] = idTitle;
    const orderNo = String(curCat.items.length + 1).padStart(2, '0');
    if (curCat.key === 'foundations') {
      curCat.items.push({
        id, orderNo, title, catKey: curCat.key, catLabel: curCat.label, subLabel: '',
        question: cells[1], mechanism: cells[2], practice: cells[3], judgment: cells[4],
      });
    } else {
      curCat.items.push({
        id, orderNo, title, catKey: curCat.key, catLabel: curCat.label, subLabel: curSub,
        question: cells[1], mechanism: cells[1], practice: cells[2], judgment: cells[3],
      });
    }
  }

  const allItems = categories.flatMap(c => c.items);
  if (allItems.length !== 20) {
    throw new Error(`期望从 curriculum.md 解析 20 篇专题，实际得到 ${allItems.length} 篇`);
  }
  return { categories, allItems, byId: new Map(allItems.map(u => [u.id, u])) };
}

function splitBullets(text) {
  return text
    .split(/[；;]/)
    .map(s => s.trim())
    .filter(Boolean);
}

const { categories, allItems, byId } = parseCurriculum();

// Discover authored articles under content/edge-ai/<ID>/article.md
const published = new Map();
if (existsSync(contentRoot)) {
  for (const entry of readdirSync(contentRoot, { withFileTypes: true })) {
    if (!entry.isDirectory()) continue;
    const id = entry.name.toUpperCase();
    const articlePath = join(contentRoot, entry.name, 'article.md');
    if (!existsSync(articlePath)) continue;
    const unit = byId.get(id);
    if (!unit) throw new Error(`目录 ${entry.name} 不在 20 篇大纲中`);
    const raw = readFileSync(articlePath, 'utf8');
    const { meta, body } = parseFrontmatter(raw);
    unit.file = `${id.toLowerCase()}.html`;
    unit.statusLabel = meta.status || '满配示例篇';
    unit.lead = meta.lead || unit.question;
    unit.articleDir = join(contentRoot, entry.name);
    unit.bodyMd = body;
    published.set(id, unit);
  }
}

const readerTpl = readFileSync(join(toolRoot, 'reader.html'), 'utf8');
const mapTpl = readFileSync(join(toolRoot, 'map.html'), 'utf8');
const outputs = new Map();

// Build each published lesson
for (const [id, u] of published) {
  const contentHtml = renderMarkdown(u.bodyMd, { articleDir: u.articleDir });
  const cssPath = join(u.articleDir, 'widgets', 'widgets.css');
  const jsPath = join(u.articleDir, 'widgets', 'widgets.js');
  const widgetCss = existsSync(cssPath) ? readFileSync(cssPath, 'utf8').trim() : '';
  const widgetJs = existsSync(jsPath) ? readFileSync(jsPath, 'utf8').trim() : '';

  // Two-level left catalog with smooth CSS-grid accordion
  const directoryHtml = categories.map(cat => {
    const isOpen = cat.key === u.catKey;
    let lastSub = '';
    const rows = cat.items.map(item => {
      const subHead = item.subLabel && item.subLabel !== lastSub
        ? `      <div class="cat-sub">${escapeHtml(item.subLabel)}</div>\n`
        : '';
      lastSub = item.subLabel;
      const isCur = item.id === id;
      const isLive = published.has(item.id);
      const href = isCur ? '#intro' : isLive ? item.file : `../index.html#${item.id}`;
      const cls = `navlink ${isLive ? 'live' : 'planned'}`;
      const curAttr = isCur ? ' aria-current="page"' : '';
      return `${subHead}      <a class="${cls}" href="${href}"${curAttr}><span class="cid">${item.orderNo}</span><span>${escapeHtml(item.title)}</span></a>`;
    }).join('\n');

    return `<div class="cat-group${isOpen ? ' open' : ''}" data-acc>
  <button type="button" class="cat-trigger" aria-expanded="${isOpen}">
    <span>${escapeHtml(cat.label)}</span>
    <span class="cat-meta">${cat.items.length}<span class="cat-chev" data-icon="chev"></span></span>
  </button>
  <div class="acc-panel"><div class="acc-inner"><div class="cat-list">
${rows}
  </div></div></div>
</div>`;
  }).join('\n');

  const idx = allItems.findIndex(x => x.id === id);
  const prev = allItems[idx - 1];
  const next = allItems[idx + 1];
  const card = (label, item) => {
    if (!item) return `<a class="foot-card" href="../index.html"><small>${label}</small><strong>返回 20 篇课程地图</strong></a>`;
    const href = published.has(item.id) ? item.file : `../index.html#${item.id}`;
    const tag = published.has(item.id) ? '' : '（规划大纲）';
    return `<a class="foot-card" href="${href}"><small>${label} · ${escapeHtml(item.catLabel)} ${item.orderNo}${tag}</small><strong>${escapeHtml(item.title)}</strong></a>`;
  };
  const footerNav = card('上一篇', prev) + '\n' + card('下一篇', next);

  const page = fill(readerTpl, {
    id: u.id,
    orderNo: u.orderNo,
    title: escapeHtml(u.title),
    groupLabel: escapeHtml(u.catLabel),
    statusLabel: escapeHtml(u.statusLabel),
    lead: escapeHtml(u.lead),
    directory: directoryHtml,
    content: contentHtml,
    footerNav,
    css: widgetCss,
    script: widgetJs,
  });

  const ids = [...page.matchAll(/\sid="([^"]+)"/g)].map(m => m[1]);
  const dupes = ids.filter((x, i) => ids.indexOf(x) !== i);
  if (dupes.length) throw new Error(`${id} 存在重复 DOM id: ${dupes.join(', ')}`);
  const scriptBlock = page.slice(page.lastIndexOf('<script>') + 8, page.lastIndexOf('</script>'));
  new Function(scriptBlock);

  outputs.set(`lessons/${u.file}`, page);
}

// Build Course Map (index.html) with two expandable categories in sidebar + structured bullet details
const mapNavHtml = categories.map((cat, cIdx) => {
  const isOpen = cIdx === 0;
  let lastSub = '';
  const itemsHtml = cat.items.map(item => {
    const sub = item.subLabel && item.subLabel !== lastSub
      ? `    <div class="cat-sub">${escapeHtml(item.subLabel)}</div>\n`
      : '';
    lastSub = item.subLabel;
    const liveCls = published.has(item.id) ? ' live' : '';
    return `${sub}    <a class="nav-item${liveCls}" href="#${item.id}"><span class="cid">${item.orderNo}</span><span>${escapeHtml(item.title)}</span></a>`;
  }).join('\n');

  return `<div class="cat-group${isOpen ? ' open' : ''}" data-acc>
  <button type="button" class="cat-trigger" aria-expanded="${isOpen}">
    <span>${escapeHtml(cat.label)}</span>
    <span class="cat-meta">${cat.items.length}<span class="cat-chev" data-icon="chev"></span></span>
  </button>
  <div class="acc-panel"><div class="acc-inner"><div class="cat-list">
${itemsHtml}
  </div></div></div>
</div>`;
}).join('\n');

const mapSectionsHtml = categories.map(cat => {
  let lastSub = '';
  const rows = cat.items.map(item => {
    const subDivider = item.subLabel && item.subLabel !== lastSub
      ? `<div class="sub-divider"><span>${escapeHtml(item.subLabel)}</span></div>\n`
      : '';
    lastSub = item.subLabel;

    const live = published.has(item.id);
    const badge = live
      ? `<a class="open-link" href="lessons/${item.file}">打开${escapeHtml(item.statusLabel)} →</a>`
      : `<span class="planned-tag">规划中</span>`;

    const mechPoints = splitBullets(item.mechanism);
    const mechHtml = mechPoints.length > 1
      ? `<ul>${mechPoints.map(pt => `<li>${renderInline(pt)}</li>`).join('')}</ul>`
      : `<p>${renderInline(item.mechanism)}</p>`;

    const obsPoints = splitBullets(item.practice);
    const obsHtml = obsPoints.length > 1
      ? `<ul>${obsPoints.map(pt => `<li>${renderInline(pt)}</li>`).join('')}</ul>`
      : `<p>${renderInline(item.practice)}</p>`;

    const chkPoints = splitBullets(item.judgment);
    const chkHtml = chkPoints.length > 1
      ? `<ul>${chkPoints.map(pt => `<li>${renderInline(pt)}</li>`).join('')}</ul>`
      : `<p>${renderInline(item.judgment)}</p>`;

    const leadLine = cat.key === 'foundations'
      ? `<p class="q">${renderInline(item.question)}</p>`
      : `<p class="q">${renderInline(mechPoints[0] || item.question)}${mechPoints.length > 1 ? '……' : ''}</p>`;

    return `${subDivider}<div class="unit${live ? ' is-live' : ''}" id="${item.id}">
  <div class="unit-top">
    <div class="unit-title"><span class="cid-badge">${item.orderNo}</span><h3>${escapeHtml(item.title)}</h3></div>
    ${badge}
  </div>
  ${leadLine}
  <div class="detail-box" data-acc>
    <button type="button" class="detail-trigger" aria-expanded="false">
      <span class="detail-chev" data-icon="chev"></span>
      <span>查看机制范围与检验标准</span>
    </button>
    <div class="acc-panel"><div class="acc-inner">
      <div class="detail-card">
        <div class="detail-block"><h4>核心机制与覆盖要点</h4>${mechHtml}</div>
        <div class="detail-block obs"><h4>动手观察与实验</h4>${obsHtml}</div>
        <div class="detail-block chk"><h4>学完后能独立判断什么</h4>${chkHtml}</div>
      </div>
    </div></div>
  </div>
</div>`;
  }).join('\n');

  return `<section class="cat-sec" id="${cat.key}">
  <div class="sec-head"><h2>${escapeHtml(cat.label)}</h2><span>${escapeHtml(cat.desc)}</span></div>
${rows}
</section>`;
}).join('\n');

const firstLive = [...published.values()][0];
const mapHtml = fill(mapTpl, {
  nav: mapNavHtml,
  sections: mapSectionsHtml,
  featured: firstLive ? `<a class="btn-cta" href="lessons/${firstLive.file}">体验示例篇 →</a>` : '',
  summary: `全套体系共 20 篇（8 篇基础底座 + 12 篇核心场景方法论），当前已发布 ${published.size} 篇满配示例篇，采用离线单文件 HTML“MD 加强器”承载（两级目录 + 右侧联动大纲 + 直出矢量大图灯箱与交互动画）。`,
});
outputs.set('index.html', mapHtml);

if (!checkOnly) mkdirSync(join(outRoot, 'lessons'), { recursive: true });

for (const [rel, html] of outputs) {
  const abs = join(outRoot, rel);
  if (existsSync(abs) && readFileSync(abs, 'utf8') === html) continue;
  if (checkOnly) throw new Error(`产物已过期，请重新运行 build.mjs: ${rel}`);
  writeFileSync(abs, html);
}

console.log(`构建完成：20 篇体系，已发布 ${published.size} 篇，生成 ${outputs.size} 个离线 HTML 文件。`);
