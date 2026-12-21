import assert from 'node:assert/strict';
const root='http://127.0.0.1:'+process.env.QA_PORT;
const request=async (path,body,cookie='')=>{
  const r=await fetch(root+path,{method:body?'POST':'GET',headers:{cookie,'Content-Type':'application/json'},body:body&&JSON.stringify(body)});
  assert.equal(r.status,200,path);
  return r;
};
const login=await request('/auth/login',{username:'aria_test',password:process.env.QA_PASS});
const cookie=login.headers.get('set-cookie').split(';')[0];
const {rooms}=await (await request('/api/chat/rooms',null,cookie)).json();
const path='/api/chat/rooms/'+rooms[0].id+'/messages';
if(process.argv[2]==='write')await request(path,{body:process.env.QA_MARK,client_message_id:process.env.QA_MARK},cookie);
const {messages}=await (await request(path,null,cookie)).json();
assert.equal(messages.filter(m=>m.body===process.env.QA_MARK).length,1);
console.log('persistence',process.argv[2],messages.length,'unique marker OK');
