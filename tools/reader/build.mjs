#!/usr/bin/env node
/**
 * Extreme-minified static exporter & validator for the unified multi-shelf reader.
 * Usage:
 *   node tools/reader/build.mjs          # export minified HTML + shared assets to dist/reader/
 *   node tools/reader/build.mjs --check  # compile & validate in memory without writing
 */
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { REPO_ROOT, buildSiteModel, renderRoute } from './lib/site.mjs';
import { SHELVES } from './shelves.mjs';

const CHECK_ONLY = process.argv.includes('--check');
const OUT_DIR = path.join(REPO_ROOT, 'dist', 'reader');

function validateHtml(route, html) {
  const errors = [];

  // 1. No unreplaced template placeholders
  const unreplaced = html.match(/\{\{[A-Z0-9_]+\}\}/g);
  if (unreplaced) {
    errors.push(`unreplaced placeholders: ${[...new Set(unreplaced)].join(', ')}`);
  }

  // 2. No duplicate HTML element IDs
  const idCounts = new Map();
  const idRe = /\bid="([^"]+)"/g;
  let m;
  while ((m = idRe.exec(html))) {
    idCounts.set(m[1], (idCounts.get(m[1]) || 0) + 1);
  }
  const dups = [...idCounts.entries()].filter(([, c]) => c > 1).map(([id, c]) => `${id}(${c})`);
  if (dups.length) {
    errors.push(`duplicate IDs: ${dups.join(', ')}`);
  }

  // 3. Inline script syntax check
  const scriptRe = /<script\b([^>]*)>([\s\S]*?)<\/script>/gi;
  let sm;
  let scriptIdx = 0;
  while ((sm = scriptRe.exec(html))) {
    if (/\bsrc=/.test(sm[1]) || !sm[2].trim()) continue;
    scriptIdx++;
    try {
      new vm.Script(sm[2], { filename: `${route}#script-${scriptIdx}` });
    } catch (e) {
      errors.push(`JS syntax error in script #${scriptIdx}: ${e.message}`);
    }
  }

  // 4. Map cards must have no raw **bold** markdown left unrendered
  if (route.endsWith('/index.html')) {
    const rawBold = html.match(/<(?:p|li)[^>]*>[^<]*\*\*[^<]+<\/(?:p|li)>/);
    if (rawBold) {
      errors.push(`unrendered **bold** in map card: ${rawBold[0].slice(0, 80)}`);
    }
  }

  // 5. Missing asset/widget markers
  if (html.includes('class="widget-missing"')) {
    errors.push('contains missing image or widget placeholder');
  }

  return errors;
}

function main() {
  const t0 = Date.now();
  const site = buildSiteModel();
  const routes = [...site.pages.keys()];
  // 0. Validate shelves registry integrity & config errors
  const allErrors = [...(site.configErrors || [])];
  let totalHtmlBytes = 0;
  let totalAssetBytes = 0;

  const seenShelfIds = new Set();
  for (const spec of SHELVES) {
    if (!spec.id || !/^[a-z0-9-]+$/.test(spec.id)) {
      allErrors.push(`shelves.mjs: invalid shelf id "${spec.id}"`);
    } else if (seenShelfIds.has(spec.id)) {
      allErrors.push(`shelves.mjs: duplicate shelf id "${spec.id}"`);
    }
    seenShelfIds.add(spec.id);
    const built = site.shelves[spec.id];
    const count = built ? built.categories.flatMap(c => c.items).length : 0;
    if (count === 0) {
      allErrors.push(`shelves.mjs: shelf "${spec.id}" resolved 0 items`);
    }
  }

  if (!CHECK_ONLY) {
    fs.rmSync(OUT_DIR, { recursive: true, force: true });
    fs.mkdirSync(OUT_DIR, { recursive: true });
  }

  // Render all HTML pages first (which also registers all referenced SVGs into site.assets)
  for (const route of routes) {
    const html = renderRoute(site, route);
    if (!html) {
      allErrors.push(`${route}: failed to render`);
      continue;
    }
    const errs = validateHtml(route, html);
    for (const e of errs) allErrors.push(`${route}: ${e}`);
    totalHtmlBytes += Buffer.byteLength(html, 'utf8');

    if (!CHECK_ONLY) {
      const dest = path.join(OUT_DIR, route);
      fs.mkdirSync(path.dirname(dest), { recursive: true });
      fs.writeFileSync(dest, html, 'utf8');
    }
  }

  // Validate shared JS asset syntax & write all shared/SVG assets
  for (const [assetRoute, asset] of site.assets.entries()) {
    if (assetRoute.endsWith('.js')) {
      try {
        new vm.Script(String(asset.body), { filename: assetRoute });
      } catch (e) {
        allErrors.push(`${assetRoute}: JS syntax error: ${e.message}`);
      }
    }
    totalAssetBytes += Buffer.isBuffer(asset.body) ? asset.body.length : Buffer.byteLength(asset.body, 'utf8');
    if (!CHECK_ONLY) {
      const dest = path.join(OUT_DIR, assetRoute);
      fs.mkdirSync(path.dirname(dest), { recursive: true });
      fs.writeFileSync(dest, asset.body);
    }
  }

  const ms = Date.now() - t0;
  if (allErrors.length) {
    console.error(`[reader] Validation failed (${allErrors.length} issue(s)):`);
    for (const e of allErrors) console.error(`  - ${e}`);
    process.exit(1);
  }

  const fmtKb = b => `${(b / 1024).toFixed(1)} KB`;
  const shelfSummary = site.shelfList
    .map(s => {
      const total = s.categories.flatMap(c => c.items).length;
      const ready = s.categories.flatMap(c => c.items).filter(i => i.ready).length;
      return `${s.name}(${ready}/${total})`;
    })
    .join(' · ');

  if (CHECK_ONLY) {
    console.log(
      `[reader] CHECK OK · ${routes.length} pages (${fmtKb(totalHtmlBytes)}) + ${site.assets.size} assets (${fmtKb(totalAssetBytes)}) in ${ms}ms · ${shelfSummary}`,
    );
  } else {
    console.log(
      `[reader] Built ${routes.length} minified HTML (${fmtKb(totalHtmlBytes)}) + ${site.assets.size} shared assets (${fmtKb(totalAssetBytes)}) -> dist/reader/ in ${ms}ms · ${shelfSummary}`,
    );
  }
}

main();
