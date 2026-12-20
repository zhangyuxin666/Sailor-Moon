// 仅用于本机已初始化的测试项目。先运行 cluster-chat.cjs 创建夹具。
const assert = require('node:assert/strict');
const base = 'http://127.0.0.1:' + (process.env.QA_PORT || 39280);
async function check() {
  const page = await fetch(base);
  assert.equal(page.headers.get('x-served-by'),'nginx-static');
  assert.match(page.headers.get('cache-control'),/no-cache/);
  const html = await page.text();
  for (const path of ['/activity/test','/forms/test','/chat']) {
    assert.equal(await (await fetch(base+path)).text(),html);
  }
  for (const ext of ['js','css']) {
    const path = html.match(new RegExp('/assets/[^"]+?\\.'+ext+'"'))[0].slice(0,-1);
    const asset = await fetch(base+path);
    assert.equal(asset.headers.get('x-served-by'),'nginx-static');
    assert.match(asset.headers.get('cache-control'),/immutable/);
    assert.match(asset.headers.get('content-type'),/javascript|css/);
    console.log(path,asset.headers.get('content-type'));
  }
  assert.equal((await fetch(base+'/assets/absent.js')).status,404);
  assert.match((await fetch(base+'/favicon.svg')).headers.get('cache-control'),/max-age=300$/);
  console.log('static OK');
  if (process.argv.includes('--static')) return;
  const nodes = new Set();
  for (let i=0;i<12;i++) {
    const res = await fetch(base+'/auth/status');
    assert.equal(res.status,200);
    nodes.add(res.headers.get('x-upstream-addr').split(', ').at(-1));
  }
  console.log('backends',...nodes);
  assert.equal(nodes.size,2);
  const login = await fetch(base+'/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},
    body:JSON.stringify({username:'aria_test',password:process.env.QA_PASS})});
  assert.equal(login.status,200);
  const headers = {cookie:login.headers.get('set-cookie').split(';')[0]};
  const missing = await fetch(base+'/api/does-not-exist',{headers});
  console.log('unknown API',missing.status);
  assert(!missing.ok && (await missing.text())!==html);
  const stream = await fetch(base+'/analytics/stream',{headers,signal:AbortSignal.timeout(12000)});
  assert.match(stream.headers.get('content-type')||'',/text\/event-stream/);
  const reader = stream.body.getReader();
  const first = await reader.read();
  assert(first.value?.length);
  console.log('SSE first bytes',first.value.length);
  await reader.cancel();
  const form = new FormData();
  const data = 'M2 test '+Date.now();
  form.append('files',new Blob([data],{type:'text/plain'}),'m2.txt');
  const batch = await (await fetch(base+'/files/batch',{method:'POST',headers,body:form})).json();
  assert.equal(batch.failed,0);
  const file = base+'/files/'+batch.results[0].file_id;
  assert.equal(await (await fetch(file+'/download',{headers})).text(),data);
  console.log('file round trip OK');
}
check().catch(e=>{console.error(e.message);process.exitCode=1;});
