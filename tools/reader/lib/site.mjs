/**
 * Unified multi-shelf site model, shared asset registry, and minified HTML renderer.
 * Shared by both static builder (build.mjs) and zero-dependency live server (serve.mjs).
 *
 * All bookshelves are declared in ../shelves.mjs (single source of truth).
 */
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { HOME_CONFIG, SHELVES } from '../shelves.mjs';
import { escapeHtml, extractDocMeta, renderInline, renderMarkdown } from './markdown.mjs';
import { minifyCss, minifyHtml, minifyJs, minifySvg } from './minify.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
export const READER_DIR = path.resolve(__dirname, '..');
export const REPO_ROOT = path.resolve(READER_DIR, '..', '..');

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

/**
 * Generic Markdown table parser for domain README files.
 * Matches any pipe-table row whose first link cell points to a `.md` file
 * (optionally wrapped in `**...**`), and collects all subsequent cells into `cells[]`.
 */
function parseReadmeTable(readmeAbsPath) {
  const metaByFile = new Map();
  if (!readmeAbsPath || !fs.existsSync(readmeAbsPath)) return metaByFile;
  const raw = fs.readFileSync(readmeAbsPath, 'utf8');
  const linkCellRe = /^(?:\*\*|__)?\[([^\]]+)\]\(([^)#\s]+\.md)(?:#[^)]*)?\)(?:\*\*|__)?$/;
  for (const line of raw.split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed.startsWith('|') || !trimmed.endsWith('|')) continue;
    const rawCells = trimmed
      .slice(1, -1)
      .split('|')
      .map(c => c.trim());
    if (!rawCells.length || rawCells.every(c => /^:?-{2,}:?$/.test(c))) continue;

    const linkIdx = rawCells.findIndex(c => linkCellRe.test(c));
    if (linkIdx === -1) continue;
    const m = rawCells[linkIdx].match(linkCellRe);
    if (!m) continue;
    const fileKey = m[2].trim().replace(/^\.\//, '');
    metaByFile.set(fileKey, {
      linkTitle: m[1].trim(),
      cells: rawCells.slice(linkIdx + 1),
    });
  }
  return metaByFile;
}

function buildReadmeDirShelf(spec, routeBySource, configErrors) {
  const src = spec.source;
  const dirAbs = path.join(REPO_ROOT, src.dir);
  const readmeRel = src.readme || `${src.dir.replace(/\/+$/, '')}/README.md`;
  const readmeAbs = path.join(REPO_ROOT, readmeRel);
  if (!fs.existsSync(dirAbs)) {
    configErrors.push(`shelves.mjs: shelf "${spec.id}" source.dir not found: ${src.dir}`);
  }
  if (src.readme && !fs.existsSync(readmeAbs)) {
    configErrors.push(`shelves.mjs: shelf "${spec.id}" source.readme not found: ${src.readme}`);
  }
  const readmeMeta = parseReadmeTable(readmeAbs);
  const exclude = new Set(['README.md', ...(src.exclude || [])]);

  const files = fs.existsSync(dirAbs)
    ? fs
        .readdirSync(dirAbs)
        .filter(f => f.endsWith('.md') && !exclude.has(f))
        .sort()
    : [];

  const catSpecs =
    Array.isArray(src.categories) && src.categories.length
      ? src.categories
      : [
          {
            id: `${spec.id}-all`,
            title: '全部文章',
            categoryName: spec.name,
            subtitle: '',
            detailHeadings: [],
          },
        ];

  const buckets = catSpecs.map(c => ({
    spec: c,
    items: [],
  }));

  const pickBucket = (file, num) => {
    for (const b of buckets) {
      if (b.spec.matchPrefix && (num.startsWith(b.spec.matchPrefix) || file.startsWith(b.spec.matchPrefix))) {
        return b;
      }
      if (b.spec.matchRegex && b.spec.matchRegex.test(file)) {
        return b;
      }
    }
    return buckets.find(b => !b.spec.matchPrefix && !b.spec.matchRegex) || buckets[buckets.length - 1];
  };

  for (const file of files) {
    const absPath = path.join(dirAbs, file);
    const raw = fs.readFileSync(absPath, 'utf8');
    const { meta } = extractDocMeta(raw, file.replace(/\.md$/, ''));
    const numMatch = file.match(/^(\d{2}-\d+|\d{2})-/);
    const num = numMatch ? numMatch[1] : '';
    const slug = file.replace(/\.md$/, '');
    const route = `${spec.id}/${slug}.html`;
    const rm = readmeMeta.get(file);
    const cleanTitle = meta.title.replace(/^(\d{2}-\d+|\d{2})\s*[｜|·:\s]+/, '').trim() || meta.title;
    const bucket = pickBucket(file, num);
    const cells = rm ? rm.cells : [];

    const badge =
      typeof src.badgeCell === 'number' && cells[src.badgeCell]
        ? cells[src.badgeCell]
        : src.defaultBadge || '已定稿';

    const detailHeadings = bucket.spec.detailHeadings || [];
    const details =
      rm && detailHeadings.length
        ? detailHeadings
            .map((heading, idx) => {
              const val = cells[idx];
              if (!val) return null;
              const items = idx === src.badgeCell ? [val] : splitBullets(val);
              return items.length ? { heading, items } : null;
            })
            .filter(Boolean)
        : [];

    const item = {
      shelf: spec.id,
      categoryId: bucket.spec.id,
      categoryName: bucket.spec.categoryName || bucket.spec.title,
      num,
      slug,
      title: cleanTitle,
      fullTitle: meta.title,
      desc: cells[0] || meta.lead,
      badge,
      sourcePath: absPath,
      route,
      ready: true,
      details,
    };
    routeBySource.set(path.relative(REPO_ROOT, absPath).split(path.sep).join('/'), route);
    bucket.items.push(item);
  }

  if (fs.existsSync(readmeAbs)) {
    routeBySource.set(path.relative(REPO_ROOT, readmeAbs).split(path.sep).join('/'), `${spec.id}/index.html`);
  }

  const panoramas = [];
  for (const p of src.panoramas || []) {
    const absPath = path.join(REPO_ROOT, p.file);
    if (!fs.existsSync(absPath)) {
      configErrors.push(`shelves.mjs: shelf "${spec.id}" panorama file not found: ${p.file}`);
      continue;
    }
    panoramas.push({ title: p.title, absPath });
  }

  return {
    id: spec.id,
    name: spec.name,
    homeSummary: spec.homeSummary || '',
    cover: spec.cover || {},
    eyebrow: spec.eyebrow || '',
    heading: spec.heading || spec.name,
    desc: spec.desc || '',
    indexRoute: `${spec.id}/index.html`,
    sourceBaseFile: fs.existsSync(readmeAbs) ? readmeAbs : path.join(dirAbs, 'README.md'),
    widgetsRoot: spec.widgetsDir ? path.join(REPO_ROOT, spec.widgetsDir) : null,
    panoramas,
    categories: buckets.map(b => ({
      id: b.spec.id,
      title: b.spec.title,
      subtitle: b.spec.subtitle || '',
      items: b.items,
    })),
  };
}

function buildCurriculumShelf(spec, routeBySource, configErrors) {
  const src = spec.source;
  const articlesDirAbs = path.join(REPO_ROOT, src.articlesDir);
  const curAbs = path.join(REPO_ROOT, src.curriculumFile);

  const publishedByNum = new Map();
  if (fs.existsSync(articlesDirAbs)) {
    for (const file of fs.readdirSync(articlesDirAbs).filter(f => f.endsWith('.md')).sort()) {
      const m = file.match(/^(\d{2}-\d+|\d{2})-/);
      if (!m) continue;
      const absPath = path.join(articlesDirAbs, file);
      const slug = file.replace(/\.md$/, '');
      const route = `${spec.id}/${slug}.html`;
      publishedByNum.set(m[1], { absPath, slug, route, file });
      routeBySource.set(path.relative(REPO_ROOT, absPath).split(path.sep).join('/'), route);
    }
  } else {
    configErrors.push(`shelves.mjs: shelf "${spec.id}" articlesDir not found: ${src.articlesDir}`);
  }

  const sectionBuckets = src.sections.map(s => ({ spec: s, items: [] }));
  if (!fs.existsSync(curAbs)) {
    configErrors.push(`shelves.mjs: shelf "${spec.id}" curriculumFile not found: ${src.curriculumFile}`);
  } else {
    const raw = fs.readFileSync(curAbs, 'utf8');
    let activeBucket = null;

    for (const line of raw.split(/\r?\n/)) {
      const matched = sectionBuckets.find(b => b.spec.headingMatch.test(line));
      if (matched) {
        activeBucket = matched;
        continue;
      }
      if (src.stopHeadingMatch && src.stopHeadingMatch.test(line)) {
        activeBucket = null;
        continue;
      }
      if (!activeBucket || !line.trim().startsWith('|')) continue;

      const m = line.match(/^\|\s*\*\*([0-9-]+)｜([^*]+)\*\*\s*\|\s*([\s\S]+)\|$/);
      if (!m) continue;
      const num = m[1].trim();
      const title = m[2].trim().replace(/`([^`]+)`/g, '$1');
      const restCells = m[3].split('|').map(c => c.trim());
      const pub = publishedByNum.get(num);
      const descRaw = restCells[0] || '';
      const desc = activeBucket.spec.descMode === 'first-clause' ? descRaw.split(/[；;]/)[0] || '' : descRaw;

      activeBucket.items.push({
        shelf: spec.id,
        categoryId: activeBucket.spec.id,
        categoryName: activeBucket.spec.categoryName || activeBucket.spec.title,
        num,
        slug: pub ? pub.slug : `planned-${num}`,
        title,
        fullTitle: `${num}｜${title}`,
        desc,
        badge: pub ? '已成篇' : '待写',
        sourcePath: pub ? pub.absPath : null,
        route: pub ? pub.route : null,
        ready: Boolean(pub),
        details: (activeBucket.spec.detailColumns || []).map(col => ({
          heading: col.heading,
          items: splitBullets(restCells[col.cell]),
        })),
      });
    }
  }

  return {
    id: spec.id,
    name: spec.name,
    homeSummary: spec.homeSummary || '',
    cover: spec.cover || {},
    eyebrow: spec.eyebrow || '',
    heading: spec.heading || spec.name,
    desc: spec.desc || '',
    indexRoute: `${spec.id}/index.html`,
    sourceBaseFile: curAbs,
    widgetsRoot: spec.widgetsDir ? path.join(REPO_ROOT, spec.widgetsDir) : null,
    panoramas: [],
    categories: sectionBuckets.map(b => ({
      id: b.spec.id,
      title: b.spec.title,
      subtitle: b.spec.subtitle || '',
      items: b.items,
    })),
  };
}

function buildManifestShelf(spec, routeBySource, configErrors) {
  const src = spec.source;
  const categories = (src.categories || []).map(cat => {
    const items = [];
    for (const entry of cat.items || []) {
      const absPath = path.join(REPO_ROOT, entry.file);
      if (!fs.existsSync(absPath)) {
        configErrors.push(`shelves.mjs: shelf "${spec.id}" manifest file not found: ${entry.file}`);
        continue;
      }
      const raw = fs.readFileSync(absPath, 'utf8');
      const { meta } = extractDocMeta(raw, entry.slug);
      const route = `${spec.id}/${entry.slug}.html`;
      routeBySource.set(entry.file, route);
      const hasMermaid = /```mermaid\b/.test(raw);
      items.push({
        shelf: spec.id,
        categoryId: cat.id,
        categoryName: cat.categoryName || cat.title,
        num: entry.num || '',
        slug: entry.slug,
        title: entry.title || meta.title,
        fullTitle: entry.title || meta.title,
        desc: entry.desc || meta.lead,
        badge: entry.badge || (hasMermaid ? '含架构图' : '规范文档'),
        sourcePath: absPath,
        route,
        ready: true,
        details: entry.details || [],
      });
    }
    return {
      id: cat.id,
      title: cat.title,
      subtitle: cat.subtitle || '',
      items,
    };
  });

  return {
    id: spec.id,
    name: spec.name,
    homeSummary: spec.homeSummary || '',
    cover: spec.cover || {},
    eyebrow: spec.eyebrow || '',
    heading: spec.heading || spec.name,
    desc: spec.desc || '',
    indexRoute: `${spec.id}/index.html`,
    sourceBaseFile: path.join(REPO_ROOT, src.baseFile || 'docs/README.md'),
    widgetsRoot: spec.widgetsDir ? path.join(REPO_ROOT, spec.widgetsDir) : null,
    panoramas: [],
    categories,
  };
}

function buildShelf(spec, routeBySource, configErrors) {
  const kind = spec.source?.kind;
  if (kind === 'readme-dir') return buildReadmeDirShelf(spec, routeBySource, configErrors);
  if (kind === 'curriculum') return buildCurriculumShelf(spec, routeBySource, configErrors);
  if (kind === 'manifest') return buildManifestShelf(spec, routeBySource, configErrors);
  configErrors.push(`shelves.mjs: unknown source kind "${kind}" for shelf "${spec.id}"`);
  return {
    id: spec.id,
    name: spec.name || spec.id,
    homeSummary: spec.homeSummary || '',
    cover: spec.cover || {},
    eyebrow: spec.eyebrow || '',
    heading: spec.heading || spec.name || spec.id,
    desc: spec.desc || '',
    indexRoute: `${spec.id}/index.html`,
    sourceBaseFile: path.join(REPO_ROOT, 'docs/README.md'),
    widgetsRoot: null,
    panoramas: [],
    categories: [],
  };
}

export function buildSiteModel() {
  const routeBySource = new Map();
  const pages = new Map();
  const configErrors = [];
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

  const shelves = {};
  const shelfList = [];
  for (const spec of SHELVES) {
    const shelf = buildShelf(spec, routeBySource, configErrors);
    shelves[shelf.id] = shelf;
    shelfList.push(shelf);
  }

  pages.set('index.html', { kind: 'home' });
  for (const shelf of shelfList) {
    if (pages.has(shelf.indexRoute)) {
      configErrors.push(`shelves.mjs: duplicate route "${shelf.indexRoute}"`);
    }
    pages.set(shelf.indexRoute, { kind: 'map', shelf });
    const flatReady = shelf.categories.flatMap(c => c.items).filter(it => it.ready);
    flatReady.forEach((item, idx) => {
      if (pages.has(item.route)) {
        configErrors.push(`shelves.mjs: duplicate article route "${item.route}"`);
      }
      pages.set(item.route, {
        kind: 'article',
        shelf,
        item,
        prev: idx > 0 ? flatReady[idx - 1] : null,
        next: idx < flatReady.length - 1 ? flatReady[idx + 1] : null,
      });
    });
  }

  return { shelves, shelfList, pages, routeBySource, assets, configErrors };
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

function renderLibraryNav(shelf, currentRoute, activeSlug = null) {
  const chev =
    '<span class="cat-chev" aria-hidden="true"><svg class="ico" viewBox="0 0 24 24"><path d="M9 6l6 6-6 6"/></svg></span>';
  return shelf.categories
    .map(cat => {
      const itemsHtml = cat.items
        .map(it => {
          const isActive = activeSlug && it.slug === activeSlug;
          const fullLabel = it.num ? `${it.num}｜${it.title}` : it.title;
          const cidHtml = it.num ? `<span class="cid">${escapeHtml(it.num)}</span>` : '';
          if (!it.ready) {
            return (
              `<div class="navlink planned" data-full="${escapeHtml(fullLabel + '（待撰写）')}">` +
              `${cidHtml}` +
              `<span class="nav-txt">${escapeHtml(it.title)}</span></div>`
            );
          }
          const href = relRoute(currentRoute, it.route);
          return (
            `<a class="navlink" href="${escapeHtml(href)}" data-full="${escapeHtml(fullLabel)}"${isActive ? ' aria-current="page"' : ''}>` +
            `${cidHtml}` +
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

/**
 * Projected miniature bookplate SVG driven by cover preset from shelves.mjs.
 * Presets: "blueprint" | "layers" | "tree" | "chip" | "waves" | "rings"
 */
function plate(cover = {}) {
  const kind = cover.plate || 'layers';
  const layerCount = cover.layers || (kind === 'tree' ? 4 : 3);
  const offsetY = typeof cover.offsetY === 'number' ? cover.offsetY : layerCount >= 5 ? 25 : 0;

  const repeat = (n, draw) => Array.from({ length: n }, (_, i) => draw(i)).join('');
  const pins = repeat(
    4,
    side =>
      `<g transform="rotate(${side * 90})">` +
      repeat(11, i => {
        const x = (i - 5) * 11;
        const y = -125 - ((i * 31 + side * 13) % 49);
        return `<path d="M${x} -71V-91l${x * 0.6} -32V${y}"/><circle cx="${x * 1.6}" cy="${y}" r="3"/>`;
      }) +
      '</g>',
  );
  const layers = repeat(layerCount, i => {
    const y = (1 - i) * 24;
    return `<g transform="translate(0 ${y}) scale(1 .54) rotate(45)">
      <rect x="-90" y="-90" width="180" height="180" rx="10" fill="var(--cover)"/>
      <rect x="-81" y="-81" width="162" height="162" rx="6" opacity=".6"/>
      ${kind === 'chip' && i === 0 ? pins : ''}
      ${kind === 'blueprint' ? '<path d="M-90 -30H90M-30 -90V90M30 -30V90M-30 30H90"/>' : ''}
      </g>`;
  });

  const topY = (2 - layerCount) * 24;
  let overlay = '';
  if (kind === 'chip') {
    const die = repeat(6, i =>
      repeat(
        6,
        j =>
          `<rect x="${i * 21 - 62}" y="${j * 21 - 62}" width="17" height="17" rx="2" fill="currentColor" opacity="${0.18 + ((i + 3 * j) % 5) * 0.15}"/>`,
      ),
    );
    overlay = `<g transform="translate(0 ${topY}) scale(1 .54) rotate(45)">${die}</g>`;
  } else if (kind === 'blueprint') {
    overlay = '<path stroke-dasharray="5 6" d="M-127 -90V95M127 -90V95M0 -130V130M-186 0H186"/>';
  } else if (kind === 'tree') {
    overlay =
      '<g transform="translate(0 -18) scale(1 .54) rotate(45)">' +
      '<rect x="-42" y="-78" width="84" height="28" rx="6"/>' +
      '<path d="M0 -50V-28M-36 -28H36M-36 -28V-8M36 -28V-8"/>' +
      '<rect x="-72" y="-8" width="72" height="28" rx="6"/>' +
      '<rect x="0" y="-8" width="72" height="28" rx="6"/>' +
      '<path d="M-36 20V40M36 20V40"/>' +
      '<rect x="-72" y="40" width="72" height="28" rx="6"/>' +
      '<rect x="0" y="40" width="72" height="28" rx="6"/>' +
      '</g>';
  } else if (kind === 'waves') {
    overlay =
      `<g transform="translate(0 ${topY}) scale(1 .54) rotate(45)">` +
      '<circle cx="0" cy="0" r="24"/><circle cx="0" cy="0" r="48" opacity=".75"/><circle cx="0" cy="0" r="72" opacity=".45" stroke-dasharray="6 5"/>' +
      '</g>';
  } else if (kind === 'rings') {
    overlay =
      `<g transform="translate(0 ${topY}) scale(1 .54) rotate(45)">` +
      '<path d="M-46 -46L46 46M46 -46L-46 46M-46 -46H46V46H-46Z" opacity=".65"/>' +
      '<circle cx="-46" cy="-46" r="10" fill="var(--cover)"/><circle cx="46" cy="-46" r="10" fill="var(--cover)"/>' +
      '<circle cx="46" cy="46" r="10" fill="var(--cover)"/><circle cx="-46" cy="46" r="10" fill="var(--cover)"/>' +
      '<circle cx="0" cy="0" r="14" fill="var(--cover)"/>' +
      '</g>';
  }

  return `<svg aria-hidden="true" viewBox="-220 -160 440 320" fill="none" stroke="currentColor" stroke-width="1.6">
    <g transform="translate(0 ${offsetY})">
    ${layers}
    ${overlay}
    </g></svg>`;
}

export function renderHomePage(site) {
  const currentRoute = 'index.html';
  const shelves = site.shelfList;
  const cards = shelves
    .map(shelf => {
      const items = shelf.categories.flatMap(c => c.items);
      const ready = items.filter(i => i.ready).length;
      const count = ready === items.length ? ready + ' 篇可读' : ready + ' / ' + items.length + ' 篇可读';
      const coverStyle =
        shelf.cover?.bg || shelf.cover?.ink
          ? ` style="${shelf.cover.bg ? `--cover:${escapeHtml(shelf.cover.bg)};` : ''}${shelf.cover.ink ? `color:${escapeHtml(shelf.cover.ink)}` : ''}"`
          : '';
      return `<a class="volume" href="${escapeHtml(shelf.indexRoute)}">
      <span class="binding ${escapeHtml(shelf.id)}"${coverStyle}>${plate(shelf.cover)}</span>
      <span class="vol-body">
        <strong>${escapeHtml(shelf.name)}</strong>
        <span class="vol-desc">${escapeHtml(shelf.homeSummary || '')}</span>
        <small>${count}</small>
      </span>
      <span class="vol-go" aria-hidden="true">→</span>
    </a>`;
    })
    .join('');

  const subtitle =
    HOME_CONFIG.subtitle ||
    `按书架直达各领域知识体系：${shelves.map(s => s.name).join(' · ')}。`;

  const catalog = [...site.pages.values()]
    .filter(p => p.kind === 'article')
    .map(
      ({ item, shelf }) =>
        `<a href="${escapeHtml(item.route)}" data-book="${escapeHtml(shelf.name)}">${escapeHtml(item.fullTitle || item.title)}</a>`,
    )
    .join('');

  return minifyHtml(
    replaceAllTokens(readTemplate('home.html'), {
      PAGE_TITLE: escapeHtml(HOME_CONFIG.title || 'Native Clients · 我的书架'),
      HOME_SUBTITLE: escapeHtml(subtitle),
      SHELF_COUNT: String(shelves.length),
      APP_CSS_HREF: 'assets/app.css',
      APP_JS_HREF: 'assets/app.js',
      SHELF_CARDS: cards,
      CATALOG: catalog,
    }),
  );
}

export function renderMapPage(site, shelf) {
  const tpl = readTemplate('map.html');
  const resolveLink = makeLinkResolver(shelf.sourceBaseFile, shelf.indexRoute, site.routeBySource);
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
                const lis = col.items.map(li => `<li>${renderInline(li, { resolveLink })}</li>`).join('');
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
            `${it.num ? `<span class="card-num">${escapeHtml(it.num)}</span>` : ''}` +
            `<div><h3 class="card-title">${titleHtml}</h3>` +
            `<p class="card-desc">${renderInline(it.desc, { resolveLink })}</p></div></div>` +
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
      PAGE_TITLE: escapeHtml(`${shelf.name} · 知识体系阅读器`),
      APP_CSS_HREF: relRoute(currentRoute, 'assets/app.css'),
      APP_JS_HREF: relRoute(currentRoute, 'assets/app.js'),
      HOME_HREF: relRoute(currentRoute, 'index.html'),
      SHELF_NAME: escapeHtml(shelf.name),
      SHELF_COUNT: `${readyCount}/${allItems.length} 篇`,
      LIBRARY_NAV: renderLibraryNav(shelf, currentRoute),
      SHELF_EYEBROW: escapeHtml(shelf.eyebrow),
      SHELF_HEADING: escapeHtml(shelf.heading),
      SHELF_DESC: escapeHtml(shelf.desc),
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

  const widgetsRoot = shelf.widgetsRoot || null;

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
    const fmtLabel = entry => (entry.num ? `${escapeHtml(entry.num)} · ${escapeHtml(entry.title)}` : escapeHtml(entry.title));
    const prevCard = prev
      ? `<a class="foot-card prev" href="${escapeHtml(relRoute(currentRoute, prev.route))}">` +
        `<small>← 上一篇</small><strong>${fmtLabel(prev)}</strong></a>`
      : '<div></div>';
    const nextCard = next
      ? `<a class="foot-card next" href="${escapeHtml(relRoute(currentRoute, next.route))}">` +
        `<small>下一篇 →</small><strong>${fmtLabel(next)}</strong></a>`
      : '<div></div>';
    pagerHtml = `<footer class="art-foot">${prevCard}${nextCard}</footer>`;
  }

  return minifyHtml(
    replaceAllTokens(tpl, {
      PAGE_TITLE: escapeHtml(`${meta.title} · ${shelf.name}`),
      APP_CSS_HREF: relRoute(currentRoute, 'assets/app.css'),
      APP_JS_HREF: relRoute(currentRoute, 'assets/app.js'),
      HOME_HREF: relRoute(currentRoute, 'index.html'),
      SHELF_INDEX_HREF: relRoute(currentRoute, shelf.indexRoute),
      SHELF_NAME: escapeHtml(shelf.name),
      SHELF_COUNT: `${readyCount}/${allItems.length} 篇`,
      LIBRARY_NAV: renderLibraryNav(shelf, currentRoute, item.slug),
      CATEGORY_NAME: escapeHtml(item.categoryName),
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
