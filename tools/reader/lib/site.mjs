/**
 * Unified three-shelf site model, shared asset registry, and minified HTML renderer.
 * Shared by both static builder (build.mjs) and zero-dependency live server (serve.mjs).
 */
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { escapeHtml, extractDocMeta, renderInline, renderMarkdown } from './markdown.mjs';
import { minifyCss, minifyHtml, minifyJs, minifySvg } from './minify.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
export const READER_DIR = path.resolve(__dirname, '..');
export const REPO_ROOT = path.resolve(READER_DIR, '..', '..');

const SHELF_META = [
  { id: 'architecture', label: '项目架构' },
  { id: 'android', label: '原生 Android' },
  { id: 'edge-ai', label: '端侧 AI' },
];

function readTemplate(name) {
  return fs.readFileSync(path.join(READER_DIR, name), 'utf8');
}

function replaceAllTokens(tpl, vars) {
  let out = tpl;
  for (const [k, v] of Object.entries(vars)) {
    out = out.split(`{{${k}}}`).join(String(v ?? ''));
  }
  return out;
}

function splitBullets(text) {
  if (!text) return [];
  return String(text)
    .split(/[；;]/)
    .map(s => s.trim())
    .filter(Boolean);
}

function parseAndroidReadme() {
  const readmePath = path.join(REPO_ROOT, 'docs/android/README.md');
  const raw = fs.readFileSync(readmePath, 'utf8');
  const metaByFile = new Map();
  const rowRe = /^\|\s*\[([^\]]+)\]\(([^)]+\.md)\)\s*\|\s*([^|]+)\|\s*([^|]+)\|\s*([^|]+)\|$/gm;
  let m;
  while ((m = rowRe.exec(raw))) {
    metaByFile.set(m[2].trim(), {
      linkTitle: m[1].trim(),
      summary: m[3].trim(),
      extra: m[4].trim(),
      diagramsNote: m[5].trim(),
    });
  }
  return metaByFile;
}

function parseEdgeAiCurriculum() {
  const curPath = path.join(REPO_ROOT, 'docs/edge-ai/curriculum.md');
  const raw = fs.readFileSync(curPath, 'utf8');
  const foundations = [];
  const scenarios = [];

  let section = null;
  for (const line of raw.split(/\r?\n/)) {
    if (/^##\s+三、/.test(line)) { section = 'foundations'; continue; }
    if (/^##\s+四、/.test(line)) { section = 'scenarios'; continue; }
    if (/^##\s+五、/.test(line)) { section = null; continue; }
    if (!section || !line.trim().startsWith('|')) continue;
    const m = line.match(/^\|\s*\*\*([0-9-]+)｜([^*]+)\*\*\s*\|\s*([\s\S]+)\|$/);
    if (!m) continue;
    const num = m[1].trim();
    const title = m[2].trim().replace(/`([^`]+)`/g, '$1');
    const restCells = m[3].split('|').map(c => c.trim());
    if (section === 'foundations') {
      foundations.push({
        num,
        title,
        desc: restCells[0] || '',
        details: [
          { heading: '必须讲透的底层机制', items: splitBullets(restCells[1]) },
          { heading: '动手观察与小实验', items: splitBullets(restCells[2]) },
          { heading: '读完后能独立判断', items: splitBullets(restCells[3]) },
        ],
      });
    } else {
      scenarios.push({
        num,
        title,
        desc: (restCells[0] || '').split(/[；;]/)[0] || '',
        details: [
          { heading: '核心方法论与架构分野', items: splitBullets(restCells[0]) },
          { heading: '开源二开与动手验证', items: splitBullets(restCells[1]) },
          { heading: '读完后能独立做到', items: splitBullets(restCells[2]) },
        ],
      });
    }
  }
  return { foundations, scenarios };
}

export function buildSiteModel() {
  const routeBySource = new Map();
  const pages = new Map();
  // Deduplicated static assets map: assetRoute (e.g. 'assets/app.css', 'assets/svg/foo.svg') -> { mime, body (Buffer|string) }
  const assets = new Map();

  // Register shared minified app.css and app.js
  assets.set('assets/app.css', {
    mime: 'text/css; charset=utf-8',
    body: minifyCss(fs.readFileSync(path.join(READER_DIR, 'assets/app.css'), 'utf8')),
  });
  assets.set('assets/app.js', {
    mime: 'application/javascript; charset=utf-8',
    body: minifyJs(fs.readFileSync(path.join(READER_DIR, 'assets/app.js'), 'utf8')),
  });

  // -------------------------------------------------------------------------
  // SHELF 1: 原生 Android
  // -------------------------------------------------------------------------
  const androidDir = path.join(REPO_ROOT, 'docs/android');
  const androidReadmeMeta = parseAndroidReadme();
  const androidFiles = fs
    .readdirSync(androidDir)
    .filter(f => f.endsWith('.md') && f !== 'README.md')
    .sort();

  const androidFoundations = [];
  const androidScenarios = [];

  for (const file of androidFiles) {
    const absPath = path.join(androidDir, file);
    const raw = fs.readFileSync(absPath, 'utf8');
    const { meta } = extractDocMeta(raw, file.replace(/\.md$/, ''));
    const numMatch = file.match(/^(\d{2}-\d+|\d{2})-/);
    const num = numMatch ? numMatch[1] : '';
    const slug = file.replace(/\.md$/, '');
    const route = `android/${slug}.html`;
    const isFoundation = num.startsWith('00-');
    const rm = androidReadmeMeta.get(file);
    const cleanTitle = meta.title.replace(/^(\d{2}-\d+|\d{2})\s*[｜|·:\s]+/, '').trim() || meta.title;

    const item = {
      shelf: 'android',
      categoryId: isFoundation ? 'android-foundations' : 'android-scenarios',
      categoryName: isFoundation ? '基础底座' : '高级架构场景',
      num,
      slug,
      title: cleanTitle,
      fullTitle: meta.title,
      desc: rm ? rm.summary : meta.lead,
      badge: rm ? rm.diagramsNote : '已定稿',
      sourcePath: absPath,
      route,
      ready: true,
      details: rm
        ? [
            { heading: '核心体系与机制', items: splitBullets(rm.summary) },
            { heading: isFoundation ? '解决什么认知断层' : '覆盖能力域', items: splitBullets(rm.extra) },
            { heading: '配图与验证状态', items: [rm.diagramsNote] },
          ]
        : [],
    };
    routeBySource.set(path.relative(REPO_ROOT, absPath), route);
    if (isFoundation) androidFoundations.push(item);
    else androidScenarios.push(item);
  }
  routeBySource.set('docs/android/README.md', 'android/index.html');

  const androidShelf = {
    id: 'android',
    name: '原生 Android',
    eyebrow: '第一阶段 · 已全部定稿（直接编译自 docs/android/）',
    heading: '原生 Android 架构与原理体系（10 篇 · 29 张矢量图）',
    desc: '按「先筑底闭环、再场景攻坚」两层组织：3 篇平台/语言/应用层基础底座 + 7 篇高级客户端架构专题。从进程、语言和应用骨架进入，在场景中回查机制。',
    indexRoute: 'android/index.html',
    panoramas: [
      {
        title: 'Android 开发全栈生态与架构分层全景图',
        absPath: path.join(androidDir, 'assets/00-panorama-android-ecosystem.svg'),
      },
      {
        title: '高级 Android 客户端七大核心场景与联动全景图',
        absPath: path.join(androidDir, 'assets/00-panorama-seven-scenarios.svg'),
      },
    ].filter(p => fs.existsSync(p.absPath)),
    categories: [
      {
        id: 'android-foundations',
        title: '一、基础底座',
        subtitle: '系统与工具链 → Kotlin 与协程 → 应用层开发骨架',
        items: androidFoundations,
      },
      {
        id: 'android-scenarios',
        title: '二、高级架构场景',
        subtitle: '核心矛盾、成本模型、选型权衡与口述闭环排障',
        items: androidScenarios,
      },
    ],
  };

  // -------------------------------------------------------------------------
  // SHELF 2: 端侧 AI
  // -------------------------------------------------------------------------
  const edgeArticlesDir = path.join(REPO_ROOT, 'docs/edge-ai/articles');
  const publishedByNum = new Map();
  if (fs.existsSync(edgeArticlesDir)) {
    for (const file of fs.readdirSync(edgeArticlesDir).filter(f => f.endsWith('.md')).sort()) {
      const m = file.match(/^(\d{2}-\d+|\d{2})-/);
      if (!m) continue;
      const absPath = path.join(edgeArticlesDir, file);
      const slug = file.replace(/\.md$/, '');
      const route = `edge-ai/${slug}.html`;
      publishedByNum.set(m[1], { absPath, slug, route, file });
      routeBySource.set(path.relative(REPO_ROOT, absPath), route);
    }
  }

  const { foundations: edgeRawF, scenarios: edgeRawS } = parseEdgeAiCurriculum();
  const mapEdgeEntry = (entry, isFoundation) => {
    const pub = publishedByNum.get(entry.num);
    return {
      shelf: 'edge-ai',
      categoryId: isFoundation ? 'edge-foundations' : 'edge-scenarios',
      categoryName: isFoundation ? '基础底座' : '核心场景方法论',
      num: entry.num,
      slug: pub ? pub.slug : `planned-${entry.num}`,
      title: entry.title,
      fullTitle: `${entry.num}｜${entry.title}`,
      desc: entry.desc,
      badge: pub ? '已成篇' : '待写',
      sourcePath: pub ? pub.absPath : null,
      route: pub ? pub.route : null,
      ready: Boolean(pub),
      details: entry.details,
    };
  };

  const edgeFoundations = edgeRawF.map(e => mapEdgeEntry(e, true));
  const edgeScenarios = edgeRawS.map(e => mapEdgeEntry(e, false));

  const edgeAiShelf = {
    id: 'edge-ai',
    name: '端侧 AI',
    eyebrow: '第二阶段 · 当前活跃主线（8 篇基础底座 + 12 篇核心场景方法论）',
    heading: 'Android 端侧 AI 体系与交互教材（20 篇）',
    desc: '围绕 llama.cpp 主引擎、成熟开源项目拆解与 Android 离线多模态知识助手落地，先用小数字与交互动画打穿推理黑盒，再用 12 篇场景方法论建立端侧真机工程掌控力。',
    indexRoute: 'edge-ai/index.html',
    panoramas: [],
    categories: [
      {
        id: 'edge-foundations',
        title: '一、基础底座',
        subtitle: '00-1 至 00-8 · 去术语墙，小数字与动画打通推理黑盒',
        items: edgeFoundations,
      },
      {
        id: 'edge-scenarios',
        title: '二、核心场景方法论',
        subtitle: '01 至 12 · 开源拆解、多模态与检索、生存治理与端云协同',
        items: edgeScenarios,
      },
    ],
  };

  // -------------------------------------------------------------------------
  // SHELF 3: 项目架构
  // -------------------------------------------------------------------------
  const archSpecs = [
    {
      cat: 'harbor',
      items: [
        { num: 'H1', slug: 'harbor-readme', file: 'docs/android/product/README.md', desc: '海港项目定位、核心协作约束与设计-架构-代码核对顺序。' },
        { num: 'H2', slug: 'harbor-product', file: 'docs/android/product/product.md', desc: '海港 5-Tab 金融行情/资讯/交易产品需求与 S1–S14 核心场景。' },
        { num: 'H3', slug: 'harbor-design', file: 'docs/android/product/design.md', desc: '视觉规范、组件状态、交互反馈与容错兜底设计契约。' },
        { num: 'H4', slug: 'harbor-architecture', file: 'docs/android/product/architecture.md', desc: '模块依赖、三层作用域、WS 状态机、冷启动 DAG 与 4 张离线渲染架构图。' },
      ],
    },
    {
      cat: 'edge',
      items: [
        { num: 'E1', slug: 'edge-ai-readme', file: 'docs/edge-ai/README.md', desc: '端侧 AI 目标定位、三步联动学法与高 ROI 三阶段路线。' },
        { num: 'E2', slug: 'edge-ai-curriculum', file: 'docs/edge-ai/curriculum.md', desc: '20 篇大纲（8 篇基础底座 + 12 篇场景方法论）完整范围与判断标准。' },
        { num: 'E3', slug: 'edge-ai-pedagogy', file: 'docs/edge-ai/pedagogy.md', desc: '去术语墙教学方法、单篇结构规范、动画契约与卡点补学闭环。' },
        { num: 'E4', slug: 'edge-ai-open-source-study', file: 'docs/edge-ai/open-source-study.md', desc: 'llama.cpp、gallery、pocketpal-ai、sherpa-onnx 四仓拆解与补丁隔离机制。' },
        { num: 'E5', slug: 'edge-ai-product', file: 'docs/edge-ai/product.md', desc: '离线个人多模态知识助手（语音 + 识图 + 本地问答）产品方案与拒答红线。' },
        { num: 'E6', slug: 'edge-ai-design', file: 'docs/edge-ai/design.md', desc: '助手信息架构、信息流转图、采集安全与出处回溯交互规范。' },
        { num: 'E7', slug: 'edge-ai-architecture', file: 'docs/edge-ai/architecture.md', desc: '8 条 ADR、模块依赖、问答时序、取消状态机与 4 张离线渲染架构图。' },
        { num: 'E8', slug: 'edge-ai-prototype', file: 'prototype/edge-ai/README.md', desc: '助手原型制作清单与评审条件。' },
      ],
    },
  ];

  const archHarborItems = [];
  const archEdgeItems = [];
  for (const grp of archSpecs) {
    for (const spec of grp.items) {
      const absPath = path.join(REPO_ROOT, spec.file);
      if (!fs.existsSync(absPath)) continue;
      const raw = fs.readFileSync(absPath, 'utf8');
      const { meta } = extractDocMeta(raw, spec.slug);
      const route = `architecture/${spec.slug}.html`;
      routeBySource.set(spec.file, route);
      const hasMermaid = /```mermaid\b/.test(raw);
      const item = {
        shelf: 'architecture',
        categoryId: grp.cat === 'harbor' ? 'arch-harbor' : 'arch-edge',
        categoryName: grp.cat === 'harbor' ? '海港 · 原生 Android' : '端侧 AI · 上游规范',
        num: spec.num,
        slug: spec.slug,
        title: meta.title,
        fullTitle: meta.title,
        desc: spec.desc,
        badge: hasMermaid ? '含架构图' : '规范文档',
        sourcePath: absPath,
        route,
        ready: true,
        details: [],
      };
      if (grp.cat === 'harbor') archHarborItems.push(item);
      else archEdgeItems.push(item);
    }
  }

  const archShelf = {
    id: 'architecture',
    name: '项目架构',
    eyebrow: '上游产品、交互、架构与协作规范（支持离线 Mermaid 矢量渲染）',
    heading: '项目上游规范与架构文档',
    desc: '汇总第一阶段「海港 · 原生 Android」与第二阶段「端侧 AI」全部上游产品、交互与工程架构文档。可按项目回查原型、接口边界与技术决策。',
    indexRoute: 'architecture/index.html',
    panoramas: [],
    categories: [
      {
        id: 'arch-harbor',
        title: '一、海港 · 原生 Android',
        subtitle: 'docs/android/product/ · 产品、交互与客户端工程架构',
        items: archHarborItems,
      },
      {
        id: 'arch-edge',
        title: '二、端侧 AI · 上游规范',
        subtitle: 'docs/edge-ai/ · 大纲、教法、开源拆解、产品与架构 ADR',
        items: archEdgeItems,
      },
    ],
  };

  const shelves = {
    android: androidShelf,
    'edge-ai': edgeAiShelf,
    architecture: archShelf,
  };

  pages.set('index.html', { kind: 'home' });
  for (const shelf of Object.values(shelves)) {
    pages.set(shelf.indexRoute, { kind: 'map', shelf });
    const flatReady = shelf.categories.flatMap(c => c.items).filter(it => it.ready);
    flatReady.forEach((item, idx) => {
      pages.set(item.route, {
        kind: 'article',
        shelf,
        item,
        prev: idx > 0 ? flatReady[idx - 1] : null,
        next: idx < flatReady.length - 1 ? flatReady[idx + 1] : null,
      });
    });
  }

  return { shelves, pages, routeBySource, assets };
}

function relRoute(fromRoute, toRoute) {
  const fromDir = path.posix.dirname(fromRoute);
  let rel = path.posix.relative(fromDir, toRoute);
  if (!rel) rel = path.posix.basename(toRoute);
  return rel;
}

function makeAssetResolver(site, currentRoute) {
  return req => {
    if (req.kind === 'svg') {
      const assetRoute = `assets/svg/${req.name}`;
      if (!site.assets.has(assetRoute)) {
        site.assets.set(assetRoute, { mime: 'image/svg+xml; charset=utf-8', body: req.content });
      }
      return relRoute(currentRoute, assetRoute);
    }
    if (req.kind === 'file') {
      const ext = path.extname(req.absPath).toLowerCase();
      const relSource = path.relative(REPO_ROOT, req.absPath).split(path.sep).join('/');
      const hash = crypto.createHash('sha1').update(relSource).digest('hex').slice(0, 6);
      const baseName = `${path.basename(req.absPath, ext)}-${hash}${ext}`;
      const assetRoute = `assets/svg/${baseName}`;
      if (!site.assets.has(assetRoute)) {
        if (ext === '.svg') {
          const raw = fs.readFileSync(req.absPath, 'utf8');
          site.assets.set(assetRoute, { mime: 'image/svg+xml; charset=utf-8', body: minifySvg(raw) });
        } else {
          const mime =
            ext === '.png' ? 'image/png'
              : ext === '.jpg' || ext === '.jpeg' ? 'image/jpeg'
                : ext === '.webp' ? 'image/webp'
                  : 'application/octet-stream';
          site.assets.set(assetRoute, { mime, body: fs.readFileSync(req.absPath) });
        }
      }
      return relRoute(currentRoute, assetRoute);
    }
    return '';
  };
}

function renderShelfTabs(currentRoute, activeShelfId = null) {
  return SHELF_META.map(s => {
    const href = relRoute(currentRoute, `${s.id}/index.html`);
    const cls = s.id === activeShelfId ? 'shelf-tab is-active' : 'shelf-tab';
    return `<a class="${cls}" href="${escapeHtml(href)}">${escapeHtml(s.label)}</a>`;
  }).join('');
}

function renderLibraryNav(shelf, currentRoute, activeSlug = null) {
  const chev =
    '<span class="cat-chev" aria-hidden="true"><svg class="ico" viewBox="0 0 24 24"><path d="M9 6l6 6-6 6"/></svg></span>';
  return shelf.categories
    .map(cat => {
      const itemsHtml = cat.items
        .map(it => {
          const isActive = activeSlug && it.slug === activeSlug;
          const fullLabel = it.num ? `${it.num}｜${it.title}` : it.title;
          if (!it.ready) {
            return (
              `<div class="navlink planned" data-full="${escapeHtml(fullLabel + '（待撰写）')}">` +
              `<span class="cid">${escapeHtml(it.num)}</span>` +
              `<span class="nav-txt">${escapeHtml(it.title)}</span></div>`
            );
          }
          const href = relRoute(currentRoute, it.route);
          return (
            `<a class="navlink" href="${escapeHtml(href)}" data-full="${escapeHtml(fullLabel)}"${isActive ? ' aria-current="page"' : ''}>` +
            `<span class="cid">${escapeHtml(it.num)}</span>` +
            `<span class="nav-txt">${escapeHtml(it.title)}</span></a>`
          );
        })
        .join('');
      return (
        `<div class="cat-group open" data-acc>` +
        `<button class="cat-trigger" type="button" aria-expanded="true" data-full="${escapeHtml(cat.title)}">` +
        `<span class="nav-txt">${escapeHtml(cat.title)}</span>` +
        `<span class="cat-meta"><span>${cat.items.length}</span>${chev}</span></button>` +
        `<div class="acc-panel"><div class="acc-inner"><div class="cat-list">${itemsHtml}</div></div></div></div>`
      );
    })
    .join('');
}

function makeLinkResolver(sourceAbsPath, currentRoute, routeBySource) {
  const sourceDir = path.dirname(sourceAbsPath);
  return href => {
    if (!href || /^(https?:|mailto:|tel:|#|data:)/i.test(href)) return href;
    const [rawPath, hash] = href.split('#');
    if (!rawPath) return href;
    const absTarget = path.resolve(sourceDir, rawPath);
    const repoRel = path.relative(REPO_ROOT, absTarget).split(path.sep).join('/');
    if (routeBySource.has(repoRel)) {
      const targetRoute = routeBySource.get(repoRel);
      const rel = relRoute(currentRoute, targetRoute);
      return hash ? `${rel}#${hash}` : rel;
    }
    return null;
  };
}

// A projected circuit board for the reading desk and three miniature bookplates.
function plate(kind) {
  const repeat = (n, draw) => Array.from({length:n}, (_,i) => draw(i)).join('');
  const pins = repeat(4, side => `<g transform="rotate(${side * 90})">` +
    repeat(11, i => {
      const x = (i - 5) * 11;
      const y = -125 - (i * 31 + side * 13) % 49;
      return `<path d="M${x} -71V-91l${x * .6} -32V${y}"/><circle cx="${x * 1.6}" cy="${y}" r="3"/>`;
    }) + '</g>');
  const layers = repeat(kind === 'android' ? 5 : 3, i => {
    const y = (1-i)*24;
    return `<g transform="translate(0 ${y}) scale(1 .54) rotate(45)">
      <rect x="-90" y="-90" width="180" height="180" rx="10" fill="var(--cover)"/>
      <rect x="-81" y="-81" width="162" height="162" rx="6" opacity=".6"/>
      ${kind === 'edge-ai' && i === 0 ? pins : ''}
      ${kind === 'architecture' ? '<path d="M-90 -30H90M-30 -90V90M30 -30V90M-30 30H90"/>' : ''}
      </g>`;
  });
  const die = repeat(6, i => repeat(6, j => `<rect x="${i*21-62}" y="${j*21-62}" width="17" height="17" rx="2" fill="currentColor" opacity="${.18+((i+3*j)%5)*.15}"/>`));
  return `<svg aria-hidden="true" viewBox="-220 -160 440 320" fill="none" stroke="currentColor" stroke-width="1.6">
    <g transform="translate(0 ${kind === 'android' ? 25 : 0})">
    ${layers}
    ${kind === 'edge-ai' ? `<g transform="translate(0 -24) scale(1 .54) rotate(45)">${die}</g>` : ''}
    ${kind === 'architecture' ? '<path stroke-dasharray="5 6" d="M-127 -90V95M127 -90V95M0 -130V130M-186 0H186"/>' : ''}
    </g></svg>`;
}

const HOME_SUMMARIES = {
  architecture: '产品、交互、架构 ADR 与离线 Mermaid 图',
  android: '系统底座到七大架构专题 · 含 29 张矢量图',
  'edge-ai': '推理基础底座、开源二开与端侧方法论',
};

export function renderHomePage(site) {
  const currentRoute = 'index.html';
  const shelves = ['architecture', 'android', 'edge-ai'].map(id => site.shelves[id]);
  const cards = shelves.map(shelf => {
    const items = shelf.categories.flatMap(c => c.items);
    const ready = items.filter(i => i.ready).length;
    const count = ready === items.length ? ready + ' 篇可读' : ready + ' / ' + items.length + ' 篇可读';
    return `<a class="volume" href="${shelf.indexRoute}">
      <span class="binding ${shelf.id}">${plate(shelf.id)}</span>
      <span class="vol-body">
        <strong>${escapeHtml(shelf.name)}</strong>
        <span class="vol-desc">${escapeHtml(HOME_SUMMARIES[shelf.id] || '')}</span>
        <small>${count}</small>
      </span>
      <span class="vol-go" aria-hidden="true">→</span>
    </a>`;
  }).join('');
  const catalog = [...site.pages.values()].filter(p => p.kind === 'article').map(({item, shelf}) =>
    `<a href="${escapeHtml(item.route)}" data-book="${escapeHtml(shelf.name)}">${escapeHtml(item.fullTitle || item.title)}</a>`).join('');
  return minifyHtml(replaceAllTokens(readTemplate('home.html'), {
    PAGE_TITLE: 'Native Clients · 我的书架',
    APP_CSS_HREF: 'assets/app.css', APP_JS_HREF: 'assets/app.js',
    SHELF_TABS: renderShelfTabs(currentRoute, null),
    SHELF_CARDS: cards, CATALOG: catalog,
  }));
}

export function renderMapPage(site, shelf) {
  const tpl = readTemplate('map.html');
  const resolveLink = makeLinkResolver(path.join(REPO_ROOT, 'docs/edge-ai/curriculum.md'), shelf.indexRoute, site.routeBySource);
  const currentRoute = shelf.indexRoute;
  const resolveAsset = makeAssetResolver(site, currentRoute);
  const allItems = shelf.categories.flatMap(c => c.items);
  const readyCount = allItems.filter(i => i.ready).length;
  const statChips = [
    `<span class="stat-chip">总篇目 <b>${allItems.length}</b></span>`,
    `<span class="stat-chip">当前可读 <b>${readyCount}</b></span>`,


  ].join('');

  const zoomSvg =
    '<svg class="ico" viewBox="0 0 24 24" aria-hidden="true"><path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7"/></svg>';
  let panoramaHtml = '';
  if (shelf.panoramas.length) {
    const figs = shelf.panoramas
      .map((p, idx) => {
        const src = resolveAsset({ kind: 'file', absPath: p.absPath });
        return (
          `<figure class="diagram-fig" data-title="${escapeHtml(p.title)}">` +
          `<div class="diagram-stage" role="button" tabindex="0" aria-label="点击放大查看：${escapeHtml(p.title)}">` +
          `<img src="${escapeHtml(src)}" alt="${escapeHtml(p.title)}">` +
          `<button class="zoom-fab" type="button" aria-label="放大查看图 ${idx + 1}">${zoomSvg}</button>` +
          `</div><figcaption>${escapeHtml(p.title)}（点击放大 · 支持左右翻页）</figcaption></figure>`
        );
      })
      .join('');
    panoramaHtml =
      `<section class="panorama-block">` +
      `<div class="section-head"><h2>全局鸟瞰全景图</h2><span class="section-sub">先看全局定位，再进入单篇精读</span></div>` +
      `<div class="panorama-grid">${figs}</div></section>`;
  }

  const chevMore =
    '<svg class="more-chev" viewBox="0 0 24 24" aria-hidden="true"><path d="M9 6l6 6-6 6"/></svg>';

  const sectionsHtml = shelf.categories
    .map(cat => {
      const cards = cat.items
        .map(it => {
          const href = it.ready ? relRoute(currentRoute, it.route) : null;
          const titleHtml = href
            ? `<a href="${escapeHtml(href)}">${escapeHtml(it.title)}</a>`
            : escapeHtml(it.title);
          const actionHtml = href
            ? `<span class="badge-ready">${escapeHtml(it.badge)}</span><span class="card-go" aria-hidden="true">→</span>`
            : `<span class="badge-planned">${escapeHtml(it.badge)}</span>`;

          let moreHtml = '';
          if (it.details && it.details.length) {
            const cols = it.details
              .map(col => {
                const lis = col.items.map(li => `<li>${renderInline(li, {resolveLink})}</li>`).join('');
                return `<div class="more-col"><h4>${escapeHtml(col.heading)}</h4><ul>${lis}</ul></div>`;
              })
              .join('');
            moreHtml =
              `<div class="card-more" data-acc>` +
              `<button class="more-btn" type="button" aria-expanded="false">` +
              `<span>查看机制范围与检验标准</span>${chevMore}</button>` +
              `<div class="acc-panel"><div class="acc-inner"><div class="more-grid">${cols}</div></div></div>` +
              `</div>`;
          }

          return (
            `<article class="lesson-card ${it.ready ? 'is-ready' : 'is-planned'}"${href ? ` data-href="${escapeHtml(href)}"` : ''}>` +
            `<div class="card-top"><div class="card-main">` +
            `<span class="card-num">${escapeHtml(it.num)}</span>` +
            `<div><h3 class="card-title">${titleHtml}</h3>` +
            `<p class="card-desc">${renderInline(it.desc, {resolveLink})}</p></div></div>` +
            `<div class="card-actions">${actionHtml}</div></div>` +
            `${moreHtml}</article>`
          );
        })
        .join('');

      return (
        `<section class="cat-section" id="${escapeHtml(cat.id)}">` +
        `<div class="section-head"><h2>${escapeHtml(cat.title)}（${cat.items.length} 篇）</h2>` +
        `<span class="section-sub">${escapeHtml(cat.subtitle)}</span></div>` +
        `<div class="card-list">${cards}</div></section>`
      );
    })
    .join('');

  return minifyHtml(
    replaceAllTokens(tpl, {
      PAGE_TITLE: `${shelf.name} · 知识体系阅读器`,
      APP_CSS_HREF: relRoute(currentRoute, 'assets/app.css'),
      APP_JS_HREF: relRoute(currentRoute, 'assets/app.js'),
      HOME_HREF: relRoute(currentRoute, 'index.html'),
      SHELF_TABS: renderShelfTabs(currentRoute, shelf.id),
      SHELF_NAME: shelf.name,
      SHELF_COUNT: `${readyCount}/${allItems.length} 篇`,
      LIBRARY_NAV: renderLibraryNav(shelf, currentRoute),
      SHELF_EYEBROW: shelf.eyebrow,
      SHELF_HEADING: shelf.heading,
      SHELF_DESC: shelf.desc,
      STAT_CHIPS: statChips,
      PANORAMA_HTML: panoramaHtml,
      SECTIONS_HTML: sectionsHtml,
    }),
  );
}

export function renderArticlePage(site, pageDesc) {
  const tpl = readTemplate('reader.html');
  const { shelf, item, prev, next } = pageDesc;
  const currentRoute = item.route;
  const raw = fs.readFileSync(item.sourcePath, 'utf8');
  const { meta, body } = extractDocMeta(raw, item.fullTitle);
  const baseDir = path.dirname(item.sourcePath);

  const widgetsRoot =
    shelf.id === 'edge-ai' ? path.join(REPO_ROOT, 'docs/edge-ai/articles/widgets') : null;

  const resolveLink = makeLinkResolver(item.sourcePath, currentRoute, site.routeBySource);
  const resolveAsset = makeAssetResolver(site, currentRoute);
  const compiled = renderMarkdown(body, {
    baseDir,
    widgetsRoot,
    resolveLink,
    resolveAsset,
  });

  // Collect widget CSS/JS if referenced (minified inline)
  let widgetCss = '';
  let widgetJs = '';
  if (widgetsRoot) {
    const widgetDirs = new Set();
    const wRe = /:::widget\s+([^|\s]+)/g;
    let wm;
    while ((wm = wRe.exec(body))) {
      const dirName = path.dirname(wm[1].trim());
      if (dirName && dirName !== '.') widgetDirs.add(dirName);
    }
    for (const dirName of widgetDirs) {
      const cssFile = path.join(widgetsRoot, dirName, 'widgets.css');
      const jsFile = path.join(widgetsRoot, dirName, 'widgets.js');
      if (fs.existsSync(cssFile)) {
        widgetCss += `<style>${minifyCss(fs.readFileSync(cssFile, 'utf8'))}</style>`;
      }
      if (fs.existsSync(jsFile)) {
        widgetJs += `<script>${minifyJs(fs.readFileSync(jsFile, 'utf8'))}</script>`;
      }
    }
  }

  const allItems = shelf.categories.flatMap(c => c.items);
  const readyCount = allItems.filter(i => i.ready).length;

  const tocChev = '<svg class="ico" aria-hidden="true" viewBox="0 0 24 24"><path d="M9 6l6 6-6 6"/></svg>';
  const renderOutlineLink = (o, isH2) => {
    if (o.kind === 'diagram') {
      return `<a class="jump diagram" href="#${escapeHtml(o.id)}" data-icon="diagram" data-full="${escapeHtml('图解 · ' + o.title)}"><span class="nav-txt">${escapeHtml(o.title)}</span></a>`;
    }
    if (o.kind === 'widget') {
      return `<a class="jump widget" href="#${escapeHtml(o.id)}" data-icon="widget" data-full="${escapeHtml('实验 · ' + o.title)}"><span class="nav-txt">${escapeHtml(o.title)}</span></a>`;
    }
    if (!isH2) {
      return `<a class="jump h3" href="#${escapeHtml(o.id)}" data-full="${escapeHtml(o.title)}"><span class="nav-txt">${escapeHtml(o.title)}</span></a>`;
    }
    return `<a class="jump h2" href="#${escapeHtml(o.id)}" data-full="${escapeHtml(o.title)}"><span class="nav-txt">${escapeHtml(o.title)}</span></a>`;
  };

  // Group h2 sections with their nested h3 / diagram / widget children for collapsible outline
  const tocGroups = [];
  let curGroup = null;
  for (const o of compiled.outline) {
    if (o.kind === 'heading' && o.level === 2) {
      curGroup = { head: o, children: [] };
      tocGroups.push(curGroup);
    } else if (curGroup) {
      curGroup.children.push(o);
    } else {
      tocGroups.push({ head: null, children: [o] });
    }
  }
  const outlineNav = tocGroups
    .map(g => {
      if (!g.head) {
        return g.children.map(c => renderOutlineLink(c, false)).join('');
      }
      const headLink = renderOutlineLink(g.head, true);
      if (!g.children.length) {
        return `<div class="toc-group leaf"><div class="toc-row"><span class="toc-spacer" aria-hidden="true"></span>${headLink}</div></div>`;
      }
      const subHtml = g.children.map(c => renderOutlineLink(c, false)).join('');
      return (
        `<div class="toc-group open" data-toc-group>` +
        `<div class="toc-row">` +
        `<button type="button" class="toc-toggle" aria-expanded="true" aria-label="收起或展开子章节">${tocChev}</button>` +
        `${headLink}</div>` +
        `<div class="acc-panel"><div class="acc-inner"><div class="toc-sub">${subHtml}</div></div></div>` +
        `</div>`
      );
    })
    .join('');

  const leadHtml = meta.lead ? `<p class="art-lead">${renderInline(meta.lead, { resolveLink })}</p>` : '';

  const chips = [
    ...(compiled.diagramCount > 0 ? [`<span class="badge-soft">配图 ${compiled.diagramCount} 张</span>`] : []),
    ...(compiled.widgetCount > 0 ? [`<span class="badge-soft">交互组件 ${compiled.widgetCount} 个</span>`] : []),

  ].join('');

  let pagerHtml = '';
  if (prev || next) {
    const prevCard = prev
      ? `<a class="foot-card prev" href="${escapeHtml(relRoute(currentRoute, prev.route))}">` +
        `<small>← 上一篇</small><strong>${escapeHtml(prev.num)} · ${escapeHtml(prev.title)}</strong></a>`
      : '<div></div>';
    const nextCard = next
      ? `<a class="foot-card next" href="${escapeHtml(relRoute(currentRoute, next.route))}">` +
        `<small>下一篇 →</small><strong>${escapeHtml(next.num)} · ${escapeHtml(next.title)}</strong></a>`
      : '<div></div>';
    pagerHtml = `<footer class="art-foot">${prevCard}${nextCard}</footer>`;
  }

  return minifyHtml(
    replaceAllTokens(tpl, {
      PAGE_TITLE: `${meta.title} · ${shelf.name}`,
      APP_CSS_HREF: relRoute(currentRoute, 'assets/app.css'),
      APP_JS_HREF: relRoute(currentRoute, 'assets/app.js'),
      HOME_HREF: relRoute(currentRoute, 'index.html'),
      SHELF_INDEX_HREF: relRoute(currentRoute, shelf.indexRoute),
      SHELF_TABS: renderShelfTabs(currentRoute, shelf.id),
      SHELF_NAME: shelf.name,
      SHELF_COUNT: `${readyCount}/${allItems.length} 篇`,
      LIBRARY_NAV: renderLibraryNav(shelf, currentRoute, item.slug),
      CATEGORY_NAME: item.categoryName,
      ARTICLE_TITLE: escapeHtml(meta.title),
      ARTICLE_LEAD_HTML: leadHtml,
      META_CHIPS: chips,
      ARTICLE_BODY: compiled.html,
      PAGER_HTML: pagerHtml,
      OUTLINE_NAV: outlineNav || '<div class="jump">本篇无二级标题</div>',
      WIDGET_CSS: widgetCss,
      WIDGET_JS: widgetJs,
    }),
  );
}

/** Render any HTML route or resolve a registered static asset. */
export function renderRoute(site, route) {
  const clean = route.replace(/^\/+/, '') || 'index.html';
  const page = site.pages.get(clean);
  if (!page) return null;
  if (page.kind === 'home') return renderHomePage(site);
  if (page.kind === 'map') return renderMapPage(site, page.shelf);
  return renderArticlePage(site, page);
}
