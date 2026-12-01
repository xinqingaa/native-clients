import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import WebSocket from 'ws';
import { createStockServer } from '../src/server.js';
import { fixture } from '../src/domain.js';

const faultDefaults = {
  routeRules: [],
  dropNextOrderCommitResponse: false,
  quoteTickIntervalMs: 1500,
  wsDropPong: false,
  wsSkipNextSequence: false,
  marketClosed: false,
  allowOrderFill: true,
  mediaImages: null,
  mediaVideos: null,
};

async function startServer(application) {
  await once(application.server.listen(0, '127.0.0.1'), 'listening');
  const origin = `http://127.0.0.1:${application.server.address().port}`;
  async function request(path, { method = 'GET', token, body } = {}) {
    const response = await fetch(`${origin}/api/v1${path}`, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body ? JSON.stringify(body) : undefined });
    return { status: response.status, ...(await response.json()) };
  }
  const sockets = [];
  async function connect() {
    const socket = new WebSocket(origin.replace('http', 'ws') + '/stream'); sockets.push(socket); const messages = [];
    socket.on('message', value => messages.push(JSON.parse(value.toString())));
    await new Promise(resolve => socket.once('open', resolve));
    return { socket, messages, async wait(predicate) {
      for (let attempt = 0; attempt < 50; attempt++) { const message = messages.find(predicate); if (message) return message; await new Promise(resolve => setTimeout(resolve, 10)); }
      throw new Error('Timed out waiting for websocket message');
    } };
  }
  return { origin, request, sockets, connect };
}

test('HTTP, two stream clients, private snapshots, reconnect, and account isolation', async () => {
  const application = createStockServer({ autoTick: false });
  const { origin, request, sockets, connect } = await startServer(application);
  try {
    assert.equal((await request('/account')).status, 401);
    assert.equal((await request('/watchlist')).status, 401);
    const example = await request('/watchlist/example');
    assert.equal(example.status, 200);
    assert.deepEqual(example.data, { instrumentIds: fixture.instruments.slice(0, 6).map(item => item.id) });
    assert.equal((await request('/auth/login', { method: 'POST', body: [] })).status, 400);
    assert.equal((await request('/instruments/HK.00700/candles?before=invalid')).status, 400);
    const session = (await request('/auth/login', { method: 'POST', body: fixture.demo })).data;
    const other = (await request('/auth/register', { method: 'POST', body: { email: 'isolated@example.test', password: 'strong-pass' } })).data;
    const initialWatchlist = (await request('/watchlist', { token: other.accessToken })).data;
    assert.deepEqual(initialWatchlist.instrumentIds, example.data.instrumentIds);
    assert.equal((await request('/watchlist', { method: 'PUT', token: other.accessToken, body: { instrumentIds: [], version: initialWatchlist.version } })).status, 200);
    assert.deepEqual((await request('/watchlist/example')).data, example.data);
    const first = await connect(), second = await connect();
    for (const client of [first, second]) {
      client.socket.send(JSON.stringify({ type: 'authenticate', accessToken: session.accessToken }));
      client.socket.send(JSON.stringify({ type: 'subscribe', topics: ['account', 'orders', 'quote:HK.00700'] }));
      await client.wait(message => message.type === 'snapshot' && message.topic === 'account');
    }
    application.tick(); await first.wait(message => message.type === 'event' && message.topic === 'account');
    application.tick(); await second.wait(message => message.topic === 'account' && message.sequence === 3);
    for (const client of [first, second]) assert.deepEqual(client.messages.filter(message => message.topic === 'account').map(message => message.sequence), [1, 2, 3]);
    const preview = (await request('/orders/previews', { method: 'POST', token: session.accessToken, body: { instrumentId: 'HK.00700', side: 'BUY', limitPrice: '440.00', quantity: 100 } })).data;
    const body = { previewId: preview.previewId, clientOrderId: crypto.randomUUID() };
    const submitted = await request('/orders', { method: 'POST', token: session.accessToken, body });
    assert.equal(submitted.status, 201);
    assert.equal((await request(`/orders/${submitted.data.id}`, { token: other.accessToken })).status, 404);
    application.tick();
    const recovered = await request(`/orders/by-client-id/${body.clientOrderId}`, { token: session.accessToken });
    assert.equal(recovered.data.status, 'FILLED');
    assert.equal((await request('/orders', { method: 'POST', token: session.accessToken, body })).data.id, submitted.data.id);
    first.socket.close(); const restored = await connect();
    restored.socket.send(JSON.stringify({ type: 'authenticate', accessToken: session.accessToken }));
    restored.socket.send(JSON.stringify({ type: 'subscribe', topics: ['orders'] }));
    const snapshot = await restored.wait(message => message.type === 'snapshot' && message.topic === 'orders');
    assert.equal(snapshot.data.items[0].status, 'FILLED');
    assert.equal((await request('/trades', { token: session.accessToken })).data.items.length, 1);
    const html = await fetch(origin); assert.equal(html.status, 200); assert.match(await html.text(), /Harbor/);
  } finally { sockets.forEach(socket => socket.terminate()); await application.close(); }
});

test('public fault controls inject HTTP and websocket faults and restore defaults', async t => {
  const intervals = t.mock.method(globalThis, 'setInterval');
  const application = createStockServer();
  t.after(() => application.close());
  const { request, connect } = await startServer(application);
  const faultsPath = '/dev/faults';
  const updateFaults = body => request(faultsPath, { method: 'PUT', body });
  const initial = await request(faultsPath);
  assert.equal(initial.status, 200);
  assert.deepEqual(initial.data, faultDefaults);
  assert.ok(initial.meta.requestId);

  const controlRule = { path: '/api/v1/dev/faults', statusCode: 500 };
  const enabled = {
    ...faultDefaults,
    routeRules: [controlRule, { path: '/api/v1/health', method: 'GET', delayMs: 50, statusCode: 503, once: true }],
    dropNextOrderCommitResponse: true,
    quoteTickIntervalMs: 10000,
    wsDropPong: true,
    wsSkipNextSequence: true,
  };
  const updated = await updateFaults(enabled);
  assert.equal(updated.status, 200);
  assert.deepEqual(updated.data, enabled);
  assert.equal((await updateFaults({ wsDropPong: false, quoteTickIntervalMs: 10001 })).status, 400);
  assert.deepEqual((await request(faultsPath)).data, enabled);

  assert.equal((await request('/health', { method: 'POST' })).status, 404);
  const startedAt = performance.now();
  const injected = await request('/health?probe=1');
  assert.ok(performance.now() - startedAt >= 45);
  assert.equal(injected.status, 503);
  assert.deepEqual(injected.error, { code: 'FAULT_INJECTED', message: '已触发模拟故障' });
  assert.equal(injected.meta.epoch, initial.meta.epoch);
  assert.equal((await request('/health')).status, 200);

  const client = await connect();
  client.socket.send(JSON.stringify({ type: 'ping' }));
  client.socket.send(JSON.stringify({ type: 'subscribe', topics: ['market'] }));
  assert.equal((await client.wait(message => message.type === 'snapshot')).sequence, 1);
  assert.equal(client.messages.some(message => message.type === 'pong'), false);

  const { data: session } = await request('/auth/login', { method: 'POST', body: fixture.demo });
  const token = session.accessToken;
  const { data: preview } = await request('/orders/previews', { method: 'POST', token, body: { instrumentId: 'HK.00700', side: 'BUY', limitPrice: '440.00', quantity: 100 } });
  const body = { previewId: preview.previewId, clientOrderId: crypto.randomUUID() };
  const dropped = await request('/orders', { method: 'POST', token, body });
  assert.equal(dropped.status, 504);
  assert.deepEqual(dropped.error, { code: 'FAULT_DROPPED_RESPONSE', message: '模拟下单受理后回执丢失' });
  assert.equal((await client.wait(message => message.type === 'event')).sequence, 3);
  const recovered = await request(`/orders/by-client-id/${body.clientOrderId}`, { token });
  assert.equal(recovered.status, 200);
  assert.equal(recovered.data.clientOrderId, body.clientOrderId);
  const retried = await request('/orders', { method: 'POST', token, body });
  assert.equal(retried.status, 201);
  assert.equal(retried.data.id, recovered.data.id);
  await client.wait(message => message.type === 'event' && message.sequence === 4);

  assert.deepEqual((await updateFaults({ quoteTickIntervalMs: 50 })).data, {
    ...faultDefaults, routeRules: [controlRule], quoteTickIntervalMs: 50, wsDropPong: true,
  });
  await client.wait(message => message.type === 'event' && message.sequence === 5);
  const reset = await request(faultsPath, { method: 'DELETE' });
  assert.equal(reset.status, 200);
  assert.deepEqual(reset.data, faultDefaults);
  assert.deepEqual((await request(faultsPath)).data, faultDefaults);
  client.socket.send(JSON.stringify({ type: 'ping' }));
  await client.wait(message => message.type === 'pong');
  assert.deepEqual(intervals.mock.calls.filter(call => call.arguments[0] === application.tick).map(call => call.arguments[1]), [1500, 10000, 50, 1500]);
});

test('market and fill controls work after the fixture close time and reset together', async t => {
  let time = Date.parse(fixture.marketTimeOrigin);
  const application = createStockServer({ autoTick: false, now: () => time });
  t.after(() => application.close());
  const { request, connect } = await startServer(application);
  time += 7 * 3600000;
  application.tick();
  const market = (await request('/market')).data;
  assert.equal(market.marketStatus, 'OPEN');

  const faultsPath = '/dev/faults';
  const updateFaults = body => request(faultsPath, { method: 'PUT', body });
  for (const body of [{ marketClosed: 'true' }, { allowOrderFill: 0 }]) {
    const invalid = await updateFaults(body);
    assert.equal(invalid.status, 400);
    assert.equal(invalid.error.code, 'INVALID_FAULTS');
  }
  const { data: session } = await request('/auth/login', { method: 'POST', body: fixture.demo });
  const token = session.accessToken;
  const instrumentId = 'HK.00700';
  const preview = () => request('/orders/previews', {
    method: 'POST', token, body: { instrumentId, side: 'BUY', limitPrice: '440.00', quantity: 100 },
  });
  const client = await connect();
  client.socket.send(JSON.stringify({ type: 'subscribe', topics: ['market'] }));
  await client.wait(message => message.type === 'snapshot');

  assert.equal((await updateFaults({ marketClosed: true })).data.marketClosed, true);
  await client.wait(message => message.type === 'event' && message.data.marketStatus === 'CLOSED');
  const rejected = await preview();
  assert.equal(rejected.status, 409);
  assert.equal(rejected.error.code, 'MARKET_CLOSED');

  assert.deepEqual((await updateFaults({ marketClosed: false, allowOrderFill: false })).data, {
    ...faultDefaults, allowOrderFill: false,
  });
  await client.wait(message => message.type === 'event' && message.data.marketStatus === 'OPEN');
  const ready = await preview();
  assert.equal(ready.status, 200);
  const submitted = await request('/orders', {
    method: 'POST', token, body: { previewId: ready.data.previewId, clientOrderId: crypto.randomUUID() },
  });
  assert.equal(submitted.status, 201);
  assert.equal(submitted.data.expiresAt, time + 24 * 3600000);
  assert.equal(submitted.data.marketExpiresAt, market.marketTime + 24 * 3600000);
  const readOrder = async () => (await request(`/orders/${submitted.data.id}`, { token })).data;

  application.tick();
  const pending = await readOrder();
  assert.equal(pending.status, 'OPEN');
  assert.equal(pending.filledQuantity, 0);
  assert.ok((await request(`/quotes?ids=${instrumentId}`)).data.items[0].version > ready.data.quote.version);

  assert.equal((await updateFaults({ allowOrderFill: true })).data.allowOrderFill, true);
  application.tick();
  const filled = await readOrder();
  assert.equal(filled.status, 'FILLED');
  assert.equal(filled.filledQuantity, 100);

  await updateFaults({ allowOrderFill: false });
  const legacyClose = await request('/dev/market', { method: 'POST', token, body: { status: 'CLOSED' } });
  assert.equal(legacyClose.data.marketStatus, 'CLOSED');
  assert.equal((await request(faultsPath)).data.marketClosed, true);
  const reset = await request(faultsPath, { method: 'DELETE' });
  assert.equal(reset.status, 200);
  assert.deepEqual(reset.data, faultDefaults);
  assert.equal((await request('/market')).data.marketStatus, 'OPEN');
});

test('community pages, scoped cursors, optional identity and idempotent writes', async t => {
  const application = createStockServer({ autoTick: false });
  t.after(() => application.close());
  const { request } = await startServer(application);
  const route = '/community/posts';
  const first = (await request(route + '?limit=3')).data;
  assert.deepEqual(first.items.map(item => item.images.length), [4, 1, 9]);
  for (const post of first.items) {
    assert.deepEqual(post.instrumentIds, [...new Set([...post.text.matchAll(/\$(HK\.\d{5})\$/g)].map(match => match[1]))]);
  }
  for (const tab of ['recommend', 'following', 'research', 'showcase', 'trending']) {
    assert.ok((await request(route + '?tab=' + tab)).data.items.length > 0);
  }
  assert.equal((await request(route + '?tab=research&cursor=' + first.nextCursor)).error.code, 'INVALID_CURSOR');
  const seen = new Set(first.items.map(item => item.id));
  for (let cursor = first.nextCursor; cursor;) {
    const page = (await request(route + '?limit=25&cursor=' + cursor)).data;
    for (const item of page.items) {
      assert.ok(!seen.has(item.id));
      seen.add(item.id);
    }
    cursor = page.nextCursor;
  }
  assert.equal(seen.size, 72);
  assert.equal((await request(route + '/p1/like', { method: 'PUT', body: { enabled: true } })).status, 401);
  assert.equal((await request(route, { token: 'invalid' })).status, 401);
  const a = (await request('/auth/login', { method: 'POST', body: fixture.demo })).data.accessToken;
  const b = (await request('/auth/register', { method: 'POST', body: { email: 'community@example.test', password: 'strong-pass' } })).data.accessToken;
  const put = (path, token, enabled) => request(path, { method: 'PUT', token, body: { enabled } });
  assert.equal((await put(route + '/p1/like', a, true)).data.likeCount, 429);
  assert.equal((await put(route + '/p1/like', a, true)).data.likeCount, 429);
  assert.equal((await request(route + '/p1', { token: b })).data.liked, false);
  assert.equal((await put(route + '/p1/save', a, true)).data.saved, true);
  assert.equal((await request(route + '/p1', { token: b })).data.saved, false);
  assert.equal((await put('/community/authors/research-desk/follow', a, false)).data.following, false);
  assert.equal((await request(route + '/p1', { token: a })).data.following, false);
  assert.equal((await request(route + '/p1', { token: b })).data.following, true);
  const draft = { text: '留意 $HK.00700$', requestId: 'post-attempt-one' };
  const post = () => request(route, { method: 'POST', token: a, body: draft });
  const created = (await post()).data;
  assert.deepEqual(created.instrumentIds, ['HK.00700']);
  assert.equal((await post()).data.id, created.id);
  const comment = () => request(route + '/' + created.id + '/comments', {
    method: 'POST', token: b, body: { text: '同意', requestId: 'comment-attempt-one' },
  });
  assert.equal((await comment()).data.items.length, 1);
  assert.equal((await comment()).data.items.length, 1);
  assert.equal((await request(route + '/' + created.id + '/comments')).data.items[0].text, '同意');
  const videos = (await request('/community/videos?limit=1')).data;
  assert.ok(videos.nextCursor);
  const allVideos = await request('/community/videos?limit=20');
  assert.equal(allVideos.status, 200);
  assert.equal(allVideos.data.nextCursor, null);
  const items = allVideos.data.items;
  assert.equal(items.length, 15);
  assert.equal(new Set(items.map(video => video.id)).size, 15);
  assert.equal(new Set(items.map(video => video.videoUrl)).size, 15);
  const catalog = new Set((await request('/instruments')).data.items.map(item => item.id));
  assert.deepEqual(new Set(items.map(video => video.instrumentId)), catalog);
  for (const [index, video] of items.entries()) {
    const number = index + 1;
    assert.equal(video.id, `v${number}`);
    assert.equal(video.coverUrl, `/media/images/video-${number}.jpg`);
    assert.equal(video.videoUrl, `/media/videos/roadshow-${number}.mp4`);
  }

  const firstVideos = (await request('/community/videos?limit=6')).data;
  assert.ok(firstVideos.nextCursor);
  const secondVideos = (await request(`/community/videos?limit=6&cursor=${firstVideos.nextCursor}`)).data;
  assert.ok(secondVideos.nextCursor);
  const thirdVideos = (await request(`/community/videos?limit=6&cursor=${secondVideos.nextCursor}`)).data;
  assert.equal(thirdVideos.nextCursor, null);
  assert.deepEqual([firstVideos.items.length, secondVideos.items.length, thirdVideos.items.length], [6, 6, 3]);
  assert.deepEqual([...firstVideos.items, ...secondVideos.items, ...thirdVideos.items], items);
  assert.equal(items[0].likeCount, 3820);
  assert.equal((await put('/community/videos/v1/like', a, true)).data.likeCount, 3821);
});

test('media Range, streaming limits and reset are independent of business APIs', async t => {
  const { mkdtemp, mkdir, writeFile, rm } = await import('node:fs/promises');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const mediaRoot = await mkdtemp(join(tmpdir(), 'harbor-media-test-'));
  const application = createStockServer({ autoTick: false, mediaRoot });
  t.after(async () => {
    await application.close();
    await rm(mediaRoot, { recursive: true, force: true });
  });
  await mkdir(join(mediaRoot, 'videos'));
  const bytes = Buffer.alloc(4096, 0x66);
  await writeFile(join(mediaRoot, 'videos', 'test.mp4'), bytes);
  const { origin, request } = await startServer(application);
  const url = origin + '/media/videos/test.mp4';
  const read = (range) => fetch(url, { headers: { Range: range } });
  const partial = await read('bytes=100-199');
  assert.equal(partial.status, 206);
  assert.equal(partial.headers.get('content-range'), 'bytes 100-199/4096');
  assert.deepEqual(Buffer.from(await partial.arrayBuffer()), bytes.subarray(100, 200));
  assert.equal((await read('bytes=-10')).headers.get('content-range'), 'bytes 4086-4095/4096');
  const invalid = await read('bytes=5000-');
  assert.equal(invalid.status, 416);
  assert.equal(invalid.headers.get('content-range'), 'bytes */4096');
  assert.equal((await fetch(url, { method: 'HEAD' })).headers.get('accept-ranges'), 'bytes');
  const faults = '/dev/faults';
  assert.equal((await request(faults, { method: 'PUT', body: { mediaVideos: { bytesPerSecond: 8192 } } })).status, 200);
  const start = performance.now();
  assert.deepEqual(Buffer.from(await (await fetch(url)).arrayBuffer()), bytes);
  assert.ok(performance.now() - start >= 450);
  assert.equal((await request(faults, { method: 'PUT', body: { mediaVideos: { statusCode: 503 } } })).status, 200);
  assert.equal((await fetch(url)).status, 503);
  assert.equal((await request('/community/videos')).status, 200);
  assert.deepEqual((await request(faults, { method: 'DELETE' })).data, faultDefaults);
  assert.equal((await fetch(url, { method: 'HEAD' })).status, 200);
});
