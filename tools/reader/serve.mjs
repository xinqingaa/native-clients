#!/usr/bin/env node
/**
 * Zero-dependency local live reader server.
 * Dynamically compiles Markdown + SVGs + Mermaid diagrams directly from docs/ on each request,
 * serves shared minified CSS/JS/SVG assets, and exits cleanly & instantly on Ctrl+C.
 */
import http from 'node:http';
import { escapeHtml } from './lib/markdown.mjs';
import { buildSiteModel, renderRoute } from './lib/site.mjs';
import { SHELVES } from './shelves.mjs';

const HOST = '127.0.0.1';
const PORT = Number(process.env.READER_PORT || 4173);

// Keep an asset cache hydrated by the latest page render so /assets/svg/* always resolves instantly
let latestAssets = new Map();

function ensureSiteAndAssets(needAllAssets = false) {
  const site = buildSiteModel();
  if (needAllAssets) {
    for (const route of site.pages.keys()) renderRoute(site, route);
  }
  for (const [k, v] of site.assets.entries()) latestAssets.set(k, v);
  return site;
}

const server = http.createServer((req, res) => {
  try {
    const urlObj = new URL(req.url || '/', `http://${HOST}:${PORT}`);
    let pathname = decodeURIComponent(urlObj.pathname);
    if (pathname === '/' || pathname === '') pathname = '/index.html';
    if (pathname.endsWith('/')) pathname += 'index.html';

    const route = pathname.replace(/^\/+/, '');

    // Serve shared CSS / JS / SVG assets
    if (route.startsWith('assets/')) {
      let asset = null;
      if (route === 'assets/app.css' || route === 'assets/app.js') {
        const site = buildSiteModel();
        asset = site.assets.get(route);
      } else {
        asset = latestAssets.get(route);
        if (!asset) {
          ensureSiteAndAssets(true);
          asset = latestAssets.get(route);
        }
      }
      if (!asset) {
        res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
        res.end(`Asset not found: ${route}`);
        return;
      }
      res.writeHead(200, {
        'Content-Type': asset.mime,
        'Cache-Control': 'no-store',
      });
      res.end(asset.body);
      return;
    }

    // Serve dynamically rendered HTML pages
    const site = buildSiteModel();
    const html = renderRoute(site, route);
    for (const [k, v] of site.assets.entries()) latestAssets.set(k, v);

    if (!html) {
      const shelfLinks = site.shelfList
        .map(s => `<a href="/${escapeHtml(s.indexRoute)}">${escapeHtml(s.name)}</a>`)
        .join(' · ');
      res.writeHead(404, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end(
        `<!doctype html><meta charset="utf-8"><title>404</title>` +
          `<body style="font-family:sans-serif;padding:32px;background:#f9f5eb;color:#24201a"><h2>页面未找到：${escapeHtml(route)}</h2>` +
          `<p><a href="/">引导首页</a>${shelfLinks ? ' · ' + shelfLinks : ''}</p></body>`,
      );
      return;
    }

    res.writeHead(200, {
      'Content-Type': 'text/html; charset=utf-8',
      'Cache-Control': 'no-store',
    });
    res.end(html);
  } catch (err) {
    res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end(`Reader render error:\n${err?.stack || err}`);
  }
});

// Prevent browser HTTP/1.1 Keep-Alive sockets from blocking Ctrl+C shutdown
server.keepAliveTimeout = 1000;
server.headersTimeout = 2000;

server.on('error', err => {
  if (err.code === 'EADDRINUSE') {
    console.error(`[reader] 端口 ${PORT} 已被占用，可通过 READER_PORT=4174 ./read.sh 指定其他端口。`);
  } else {
    console.error('[reader] Server error:', err);
  }
  process.exit(1);
});

server.listen(PORT, HOST, () => {
  console.log(`[reader] 护眼纸张阅读器已启动：http://${HOST}:${PORT}/`);
  console.log(`         - 引导首页：http://${HOST}:${PORT}/`);
  for (const s of SHELVES) {
    console.log(`         - ${s.name}：http://${HOST}:${PORT}/${s.id}/index.html`);
  }
  console.log(`[reader] 修改 docs/ 下的 Markdown 或 SVG 后刷新浏览器即生效，按 Ctrl+C 立即退出。`);
});

let shuttingDown = false;
function shutdown() {
  if (shuttingDown) return;
  shuttingDown = true;
  console.log('\n[reader] 已停止服务。');
  if (typeof server.closeIdleConnections === 'function') server.closeIdleConnections();
  if (typeof server.closeAllConnections === 'function') server.closeAllConnections();
  server.close(() => process.exit(0));
  // Hard fallback so Ctrl+C can never hang under any OS/browser state
  setTimeout(() => process.exit(0), 120).unref();
}

process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
