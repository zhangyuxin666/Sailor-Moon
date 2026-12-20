import test from 'node:test';
import assert from 'node:assert/strict';
import { loadTypeScript } from './load-typescript.mjs';

const { startChat, mergeMessages, retryDelay } = await loadTypeScript('../src/features/activity/chat-reliability.ts');
const flush = () => new Promise(resolve => setImmediate(resolve));
const page = (first, count) => Array.from({ length: count }, (_, i) => ({ sequence: first + i }));

function setup(t, read = async () => []) {
  t.mock.timers.enable({ apis: ['setTimeout', 'setInterval'] });
  const sockets = [], states = [], errors = [], cursors = [];
  let rows = [];
  class Socket {
    static OPEN = 1;
    readyState = 1;
    sent = [];
    constructor() { sockets.push(this); }
    send(text) { this.sent.push(text); }
    close() { this.closed = true; }
    drop(code = 1006) { this.onclose({ code }); }
    receive(data) { this.onmessage({ data }); }
  }
  const saved = ['window', 'WebSocket', 'navigator'].map(k => [k, Object.getOwnPropertyDescriptor(globalThis, k)]);
  globalThis.window = Object.assign(new EventTarget(), { setTimeout, clearTimeout, setInterval, clearInterval });
  globalThis.WebSocket = Socket;
  Object.defineProperty(globalThis, 'navigator', { configurable: true, value: { onLine: true } });
  t.mock.method(Math, 'random', () => 0.5);
  const chat = startChat({
    read: after => { cursors.push(after); return read(after); },
    append: batch => { rows = mergeMessages(rows, batch); },
    status: s => states.push(s), error: e => errors.push(e),
  });
  t.after(() => {
    chat.stop();
    for (const [k, d] of saved) {
      if (d) Object.defineProperty(globalThis, k, d);
      else delete globalThis[k];
    }
  });
  return { ...chat, sockets, states, errors, cursors, rows: () => rows, tick: n => t.mock.timers.tick(n) };
}

test('WS-02/03 stale callbacks and notifications cannot satisfy heartbeat', t => {
  const { sockets, tick } = setup(t);
  const first = sockets[0];
  first.onopen();
  tick(20000);
  assert.deepEqual(first.sent, ['ping']);
  first.receive('messages_changed');
  tick(10000);
  assert.ok(first.closed);
  first.drop();
  tick(900);
  sockets[1].onopen();
  first.drop(1008);
  first.receive('pong');
  tick(20000);
  sockets[1].receive('pong');
  tick(10000);
  assert.equal(sockets.length, 2);
  assert.ok(!sockets[1].closed);
});

test('WS-04/06 short connections keep backoff until first heartbeat', t => {
  const { sockets, tick } = setup(t);
  for (const delay of [900, 1800, 3600, 7200, 14400, 27000, 27000]) {
    const n = sockets.length;
    const s = sockets.at(-1);
    s.onopen();
    s.drop();
    s.drop();
    tick(delay - 1);
    assert.equal(sockets.length, n);
    tick(1);
    assert.equal(sockets.length, n + 1);
  }
  const stable = sockets.at(-1);
  stable.onopen();
  tick(20000);
  stable.receive('pong');
  stable.drop();
  tick(900);
  assert.notEqual(sockets.at(-1), stable);
});

test('WS-05 jitter covers both ends and is capped', t => {
  let random = 0;
  t.mock.method(Math, 'random', () => random);
  assert.equal(retryDelay(0), 800);
  assert.equal(retryDelay(9), 24000);
  random = 0.999999;
  assert.equal(retryDelay(0), 1000);
  assert.equal(retryDelay(10000), 30000);
});

test('WS-07/08 reconnect catches up 203 messages without a notification', async t => {
  const c = setup(t, async after => after === undefined ? page(21, 1) : page(after + 1, Math.min(100, 224 - after)));
  await flush();
  c.sockets[0].drop();
  c.tick(900);
  c.sockets[1].onopen();
  await flush();
  assert.deepEqual(c.cursors, [undefined, 21, 121, 221]);
  assert.deepEqual(c.rows(), page(21, 204));
});

test('WS-09 coalesce pending work, retry failed cursor and merge overlap', async t => {
  let resolve;
  const c = setup(t, () => new Promise(done => { resolve = done; }));
  c.sockets[0].onopen();
  c.sockets[0].receive('messages_changed');
  c.sync();
  assert.equal(c.cursors.length, 1);
  resolve(page(1, 2));
  await flush();
  c.sync();
  resolve(Promise.reject(new Error('offline')));
  await flush();
  assert.deepEqual(c.cursors, [undefined, 2, 2]);
  resolve([{ sequence: 4 }, ...page(2, 2)]);
  await flush();
  assert.deepEqual(c.rows(), page(1, 4));
  assert.ok(c.errors.includes('offline'));
});

test('WS-12 dispose aborts in-flight result, timers and online listeners', async t => {
  let resolve;
  const c = setup(t, () => new Promise(done => { resolve = done; }));
  c.sockets[0].onopen();
  c.stop();
  resolve(page(1, 1));
  await flush();
  c.sockets[0].drop();
  window.dispatchEvent(new Event('online'));
  c.tick(60000);
  assert.deepEqual(c.rows(), []);
  assert.equal(c.sockets.length, 1);
  assert.equal(c.cursors.length, 1);
  assert.ok(c.sockets[0].closed);
});

test('WS-13 HTTP polling runs even when socket handshake stalls', async t => {
  const c = setup(t, async after => page(after === undefined ? 1 : 2, 1));
  await flush();
  c.tick(15000);
  await flush();
  assert.deepEqual(c.rows(), page(1, 2));
  assert.ok(c.sockets[0].closed);
});

test('WS-14 explicit access denial stops retries and polling', async t => {
  const c = setup(t, async () => { throw Object.assign(new Error('denied'), { status: 403 }); });
  await flush();
  c.tick(60000);
  assert.equal(c.sockets.length, 1);
  assert.equal(c.cursors.length, 1);
  assert.ok(c.sockets[0].closed);
});
