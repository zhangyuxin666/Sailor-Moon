import assert from 'node:assert/strict';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { createServer } from 'vite';

// 直接加载生产请求层和会话策略，不启动 HTTP 监听或连接真实服务。
const server = await createServer({
  root: fileURLToPath(new URL('../', import.meta.url)),
  configFile: false,
  envFile: false,
  server: { middlewareMode: true, hmr: false, watch: null },
  optimizeDeps: { noDiscovery: true },
});
const { api } = await server.ssrLoadModule('/src/lib/api.ts').finally(() => server.close());

function respond(t, status, body, type = 'application/json') {
  const events = [];
  globalThis.window = { dispatchEvent: event => events.push(event.type) };
  t.after(() => { delete globalThis.window; });
  const fetch = t.mock.method(globalThis, 'fetch', async () =>
    new Response(body, { status, headers: { 'Content-Type': type } }));
  return { events, fetch };
}

test('请求保留调用方 Headers 和会话 cookie', async t => {
  const { fetch } = respond(t, 200, '{"ok":true}');
  const headers = new Headers({ 'If-Match': 'v2', 'Content-Type': 'application/merge-patch+json' });
  assert.deepEqual(await api('/settings', { headers, credentials: 'omit' }), { ok: true });
  const options = fetch.mock.calls[0].arguments[1];
  assert.equal(options.credentials, 'include');
  assert.deepEqual([...new Headers(options.headers)], [...headers]);
});

test('上传文件让浏览器添加 multipart boundary', async t => {
  const { fetch } = respond(t, 201, 'uploaded', 'text/plain');
  const body = new FormData();
  body.append('file', new Blob(['hello']), 'note.txt');
  assert.equal(await api('/files', { method: 'POST', body }), 'uploaded');
  const options = fetch.mock.calls[0].arguments[1];
  assert.equal(options.body, body);
  assert.equal(new Headers(options.headers).has('Content-Type'), false);
});

test('204 即使带 JSON 类型也能完成保存', async t => {
  respond(t, 204, null);
  assert.equal(await api('/settings'), '');
});

test('空的 401 仍保留状态并触发一次重新登录', async t => {
  const { events } = respond(t, 401, '');
  await assert.rejects(api('/portal/dashboard'), { status: 401, message: '请求失败（401）' });
  assert.deepEqual(events, ['activity:authentication-required']);
});

test('强制改密保留业务码并只触发改密事件', async t => {
  const { events } = respond(t, 403, '{"code":"password_change_required","detail":"请修改密码"}',
    'application/problem+json; charset=utf-8');
  await assert.rejects(api('/settings'), { status: 403, code: 'password_change_required', message: '请修改密码' });
  assert.deepEqual(events, ['activity:password-change-required']);
});

test('多项校验失败保留原始数据，不触发登录', async t => {
  const data = { detail: [{ msg: '姓名必填' }, { msg: '请选择班级' }] };
  const { events } = respond(t, 422, JSON.stringify(data));
  await assert.rejects(api('/forms'), { status: 422, data, message: '姓名必填；请选择班级' });
  assert.deepEqual(events, []);
});

test('错误响应 JSON 损坏仍保留 HTTP 状态', async t => {
  respond(t, 502, '{"detail":');
  await assert.rejects(api('/activities'), { status: 502, message: '请求失败（502）' });
});

test('成功响应 JSON 损坏时拒绝返回无效数据', async t => {
  respond(t, 200, '{"ok":');
  await assert.rejects(api('/activities'), SyntaxError);
});
