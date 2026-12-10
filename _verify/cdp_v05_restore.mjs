const port = process.argv[2] || '9224';
const navUrl = process.argv[3] || 'http://127.0.0.1:8766/?mode=tv';
const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
const target = targets.find(t => t.type === 'page' && t.webSocketDebuggerUrl);
if (!target) throw new Error('no page');
const ws = new WebSocket(target.webSocketDebuggerUrl);
let id=0; const pending=new Map(); const logs=[];
ws.addEventListener('message', ev => {
  const m=JSON.parse(ev.data);
  if(m.id&&pending.has(m.id)){pending.get(m.id)(m);pending.delete(m.id);}
  else if(m.method==='Runtime.exceptionThrown')logs.push(m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text);
});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){const n=++id;return new Promise(res=>{pending.set(n,res);ws.send(JSON.stringify({id:n,method,params}));});}
async function ev(expression){const r=await send('Runtime.evaluate',{expression,awaitPromise:true,returnByValue:true});return r.result?.result?.value;}
await send('Runtime.enable'); await send('Page.enable');
await send('Page.navigate',{url:navUrl});
await new Promise(r=>setTimeout(r,6000));
const loginExpr=`(async()=>{
  const w=ms=>new Promise(r=>setTimeout(r,ms));
  document.querySelector('#login-btn').click(); await w(150);
  document.querySelector('#auth-user').value='proto_test_145237';
  document.querySelector('#auth-pass').value='test123456';
  document.querySelector('#auth-submit').click(); await w(3200);
  return {button:document.querySelector('#login-btn').textContent.trim(),tokenLen:(localStorage.getItem('yj_auth_token')||'').length};
})()`;
console.log('after login', JSON.stringify(await ev(loginExpr)));
await send('Page.navigate',{url:navUrl+'&restore=1'});
await new Promise(r=>setTimeout(r,6000));
console.log('after reload', JSON.stringify(await ev(`({ready:document.body.classList.contains('ready'),button:document.querySelector('#login-btn').textContent.trim(),tokenLen:(localStorage.getItem('yj_auth_token')||'').length,user:JSON.parse(localStorage.getItem('yj_auth_user')||'null')?.username||''})`)));
if(logs.length)console.log('EXCEPTIONS',JSON.stringify(logs,null,2));
ws.close();
