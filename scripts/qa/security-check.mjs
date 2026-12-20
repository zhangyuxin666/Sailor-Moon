// 仅对已由 cluster-chat 初始化的本地测试项目运行，无需真实用户。
import { request, createServer } from 'node:http';
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
const base = 'http://127.0.0.1:' + (process.env.QA_PORT || 39280);
const credentials = { username:'aria_test', password:process.env.QA_PASS };
assert(credentials.password);
function call(path, cookie='', data) {
  return fetch(base+path,{method:data?'POST':'GET',headers:{cookie,'Content-Type':'application/json'},
    body:data && JSON.stringify(data)});
}
function cookieOf(res) {
  assert.equal(res.status,200);
  return res.headers.get('set-cookie').split(';')[0];
}
function check(label,code,allowed) {
  console.log(label,code);
  assert(allowed.includes(code),label);
}
function handshake(path,cookie) {
  return new Promise((resolve,reject)=>{
    const req = request(base+path,{headers:{cookie,Origin:base,Upgrade:'websocket',Connection:'Upgrade',
      'Sec-WebSocket-Key':randomBytes(16).toString('base64'),'Sec-WebSocket-Version':'13'}});
    req.once('upgrade',(r,s)=>{s.destroy();resolve(r.statusCode);});
    req.on('response',r=>{r.resume();resolve(r.statusCode);});
    req.setTimeout(8000,()=>req.destroy(new Error('handshake timeout')));
    req.on('error',reject);
    req.end();
  });
}
const good = await call('/auth/login','',credentials);
const cookie = cookieOf(good);
check('SEC-01',good.status,[200]);
check('SEC-02',(await call('/auth/login','',{...credentials,password:randomBytes(16).toString('hex')})).status,[400,401,403]);
const rooms='/api/chat/rooms';
check('SEC-03',(await call(rooms)).status,[403]);
const list=await call(rooms,cookie);
check('SEC-04',list.status,[200]);
const id=(await list.json()).rooms[0].id;
const other = cookieOf(await call('/auth/register','',{...credentials,username:'student'+Date.now(),display_name:'隔离测试',
  role:'participant',accept_privacy:true}));
check('SEC-05',(await call('/discovery/activities',cookie)).status,[403]);
check('SEC-06',(await call(rooms,'activity_session=invalid')).status,[403]);
const ws='/ws/chat?classId='+id;
check('SEC-07',await handshake(ws,cookie),[101]);
check('SEC-08',await handshake(ws,''),[403]);
check('SEC-09 HTTP',(await call(rooms+'/'+id+'/messages',other)).status,[403]);
check('SEC-09 WS',await handshake(ws,other),[403]);
await call('/auth/logout',cookie,{});
check('SEC-06 revoked',(await call(rooms,cookie)).status,[403]);
// 用真正的 WebSocket 客户端确认普通 200 响应不能当作升级成功。
const server=createServer((_,res)=>res.end('ordinary page'));
await new Promise(ok=>server.listen(0,'127.0.0.1',ok));
try {
  const result=await new Promise(resolve=>{
    const socket=new WebSocket('ws://127.0.0.1:'+server.address().port);
    socket.onopen=()=>resolve('open');
    socket.onerror=()=>resolve('rejected');
  });
  assert.equal(result,'rejected');
  console.log('HTTP 200 rejected');
} finally { server.close(); }
