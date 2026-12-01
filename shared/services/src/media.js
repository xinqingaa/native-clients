import { createReadStream } from 'node:fs';
import { stat } from 'node:fs/promises';
import { join } from 'node:path';
import { pipeline } from 'node:stream/promises';
import { setTimeout as delay } from 'node:timers/promises';
import { DomainError } from './domain.js';

export function validMediaFault(value) {
  if (value === null) return true;
  return value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).every(key => ['delayMs', 'bytesPerSecond', 'statusCode'].includes(key))
    && (value.delayMs === undefined || Number.isInteger(value.delayMs) && value.delayMs >= 0 && value.delayMs <= 30000)
    && (value.bytesPerSecond === undefined || Number.isInteger(value.bytesPerSecond) && value.bytesPerSecond >= 8192 && value.bytesPerSecond <= 10000000)
    && (value.statusCode === undefined || [404, 503].includes(value.statusCode));
}

function readRange(header, size) {
  const match = /^bytes=(\d*)-(\d*)$/.exec(header);
  if (!match || (!match[1] && !match[2])) return null;
  const start = match[1] ? Number(match[1]) : Math.max(0, size - Number(match[2]));
  const end = match[1] && match[2] ? Math.min(Number(match[2]), size - 1) : size - 1;
  return start < size && start <= end ? { start, end } : null;
}

async function* throttle(source, bytesPerSecond, signal) {
  const startedAt = performance.now();
  let sent = 0;
  for await (const chunk of source) {
    sent += chunk.length;
    const wait = sent * 1000 / bytesPerSecond - (performance.now() - startedAt);
    if (wait > 0) await delay(wait, undefined, { signal });
    yield chunk;
  }
}

export async function serveMedia(request, response, path, root, faults) {
  const match = /^\/media\/(images|videos)\/([a-z0-9-]+)\.(jpg|mp4)$/.exec(path);
  if (!match || !['GET', 'HEAD'].includes(request.method) || (match[1] === 'videos') !== (match[3] === 'mp4')) {
    throw new DomainError('NOT_FOUND', '媒体不存在', 404);
  }
  const [, kind, name, extension] = match;
  const file = join(root, kind, `${name}.${extension}`);
  const fault = faults[kind];
  const controller = new AbortController();
  const cancel = () => controller.abort();
  response.once('close', cancel);
  try {
    if (fault?.delayMs) await delay(fault.delayMs, undefined, { signal: controller.signal });
    if (fault?.statusCode) throw new DomainError('FAULT_INJECTED', '已触发媒体故障', fault.statusCode);
    const info = await stat(file).catch(error => {
      if (error.code === 'ENOENT') throw new DomainError('NOT_FOUND', '媒体尚未生成', 404);
      throw error;
    });
    if (!info.isFile() || info.size === 0) throw new DomainError('NOT_FOUND', '媒体不存在', 404);
    if (controller.signal.aborted) return;
    const headers = {
      'Content-Type': extension === 'mp4' ? 'video/mp4' : 'image/jpeg',
      'Cache-Control': fault ? 'no-store' : 'public, max-age=3600',
      'X-Content-Type-Options': 'nosniff',
    };
    const requestedRange = kind === 'videos' ? request.headers.range : undefined;
    if (kind === 'videos') headers['Accept-Ranges'] = 'bytes';
    const range = requestedRange ? readRange(requestedRange, info.size) : { start: 0, end: info.size - 1 };
    if (range === null) {
      response.writeHead(416, { ...headers, 'Content-Range': `bytes */${info.size}` });
      response.end();
      return;
    }
    const { start, end } = range;
    if (requestedRange) headers['Content-Range'] = `bytes ${start}-${end}/${info.size}`;
    headers['Content-Length'] = end - start + 1;
    response.writeHead(requestedRange ? 206 : 200, headers);
    if (request.method === 'HEAD') {
      response.end();
      return;
    }
    const bytesPerSecond = fault?.bytesPerSecond;
    const source = createReadStream(file, { start, end, highWaterMark: bytesPerSecond ? Math.ceil(bytesPerSecond / 8) : undefined });
    const stream = bytesPerSecond ? throttle(source, bytesPerSecond, controller.signal) : source;
    try { await pipeline(stream, response, { signal: controller.signal }); }
    finally { source.destroy(); }
  } catch (error) {
    if (!controller.signal.aborted && !response.headersSent) throw error;
    if (!response.destroyed) response.destroy();
  } finally {
    response.off('close', cancel);
  }
}
