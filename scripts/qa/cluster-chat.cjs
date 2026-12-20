// 仅在本机隔离集群使用。QA_PASS 来自环境，不打印 Cookie 或令牌。
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const { execFileSync, execFile } = require('node:child_process');
const root = n => 'http://127.0.0.1:' + (Number(process.env.QA_PORT || 39280) + n);
const delay = n => new Promise(resolve => setTimeout(resolve, n));
async function wait(fn) {
  for (let i = 0; i < 400; i++) {
    if (await fn()) return;
    await delay(100);
  }
  throw Error(String(fn));
}
async function run(browser) {
  const ctx = await browser.newContext(), req = ctx.request;
  const post = async (n, path, data) => {
    const res = await req.post(root(n) + path, { data, timeout: 15000 });
    if (!res.ok()) throw Error(path + ' HTTP ' + res.status());
    return res.json();
  };
  const login = { username: 'aria_test', password: process.env.QA_PASS };
  assert(login.password);
  const initial = await (await req.get(root(0) + '/auth/status')).json();
  if (!initial.initialized) await post(0, '/auth/bootstrap', {
    ...login, display_name: '测试管理员', organization_name: '临时测试组织', accept_privacy: true
  });
  await post(0, '/auth/login', login);
  const rooms = (await (await req.get(root(0) + '/api/chat/rooms')).json()).rooms;
  const id = rooms[0]?.id || (await post(0, '/classes', { name: '临时测试班' })).id;
  const path = '/api/chat/rooms/' + id + '/messages';
  const msg = (n, body) => post(n, path, { body, client_message_id: body });
  async function tab(n) {
    const page = await ctx.newPage(), cdp = await ctx.newCDPSession(page), frames = [], hand = [];
    await cdp.send('Network.enable');
    cdp.on('Network.webSocketHandshakeResponseReceived', ({ response: r }) => {
      const ip = Object.entries(r.headers).find(([k]) => k.toLowerCase() === 'x-upstream-addr')?.[1];
      console.log(n, 'upgrade', r.status, ip || 'direct');
      if (r.status === 101) hand.push(ip || 'direct');
    });
    page.on('websocket', s => {
      page.lastSocket = s;
      s.on('framereceived', f => frames.push(f.payload));
      s.on('framesent', f => frames.push('>' + f.payload));
    });
    await page.goto(root(n) + '/chat?class=' + id);
    await wait(() => frames.includes('messages_changed') && hand.length);
    return { page, frames, hand };
  }
  const [a,b,g] = await Promise.all([tab(1),tab(2),tab(0)]);
  const key = Date.now().toString();
  for (const [n,target] of [[1,b],[2,a]]) {
    const prev = target.frames.length;
    await msg(n,key+'from'+n);
    await wait(() => target.frames.slice(prev).includes('messages_changed'));
    await target.page.getByText(key+'from'+n,{exact:true}).waitFor({timeout:5000});
    console.log('cross', n, 'ok');
  }
  await wait(() => [a,b,g].every(t => t.frames.includes('pong') && t.frames.includes('>ping')));
  console.log('three heartbeats OK');
  if (process.argv.includes('--fault')) {
    // 故障开关仅适用本次独立项目，且核对页面实际上游。
    const project = process.env.QA_PROJECT || 'ariam2qa';
    assert(/^aria(m2qa|releaseqa\d*)$/.test(project));
    const name = n => project+'-app'+n+'-1';
    const ip = n => execFileSync('docker',['inspect','-f','{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}',name(n)],{encoding:'utf8'}).trim()+':8080';
    const node = [1,2].find(n => ip(n) === g.hand.at(-1).split(', ').at(-1));
    assert(node);
    const other = 3-node, survivor = ip(other);
    await a.page.close();
    await b.page.close();
    const count = g.hand.length;
    const lost = g.page.lastSocket.waitForEvent('close',{timeout:20000});
    const stopped = new Promise((ok,fail) => execFile('docker',['stop','-t','1',name(node)],e => e ? fail(e) : ok()));
    try {
      await lost;
      await msg(other,key+'missed');
      assert.equal(g.hand.length,count);
      await wait(() => g.hand.length>count && g.hand.at(-1).split(', ').at(-1)===survivor);
      const item = g.page.getByText(key+'missed',{exact:true});
      await item.waitFor({timeout:10000});
      assert.equal(await item.count(),1);
      console.log('failover and gap OK',node,other);
    } finally {
      await stopped;
      execFileSync('docker',['start',name(node)]);
    }
  }
}
(async () => {
  const browser = await chromium.launch({channel:'chrome',headless:true});
  try { await run(browser); } finally { await browser.close(); }
})().catch(e => { console.error(e.message); process.exitCode = 1; });
