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
await send('Runtime.enable'); await send('Page.enable');
await send('Page.navigate',{url:navUrl});
await new Promise(r=>setTimeout(r,6000));
await send('Runtime.evaluate',{expression:"localStorage.clear();location.reload();"});
await new Promise(r=>setTimeout(r,6000));
const expr = `(async () => {
  const out = {};
  const wait = ms => new Promise(r=>setTimeout(r,ms));
  const click = s => { const el=document.querySelector(s); if(!el) throw new Error('missing '+s); el.click(); };
  const val = (s,v) => { const el=document.querySelector(s); if(!el) throw new Error('missing '+s); el.value=v; el.dispatchEvent(new Event('input',{bubbles:true})); };
  out.ready0 = document.body.classList.contains('ready');
  out.loginText0 = document.querySelector('#login-btn').textContent.trim();
  click('#login-btn'); await wait(200);
  out.form = {
    on: document.querySelector('#modal-overlay').classList.contains('on'),
    tabs: document.querySelectorAll('[data-auth-tab]').length,
    fields: ['#auth-user','#auth-pass','#auth-submit'].every(s=>!!document.querySelector(s)),
    note: document.querySelector('#modal-box').textContent.includes('云端')
  };
  val('#auth-user','proto_test_145237');
  val('#auth-pass','test123456');
  click('#auth-submit'); await wait(3500);
  const token = localStorage.getItem('yj_auth_token') || '';
  out.login = {
    button: document.querySelector('#login-btn').textContent.trim(),
    tokenLen: token.length,
    user: JSON.parse(localStorage.getItem('yj_auth_user')||'null')?.username || ''
  };
  const card = document.querySelector('#page-home .card');
  if(card){ card.click(); await wait(900); }
  out.detailOn = document.querySelector('#detail-overlay').classList.contains('on');
  const likeBtn = document.querySelector('#detail-box [data-act="like"]');
  if(likeBtn){ likeBtn.click(); await wait(700); }
  const watchedBtn = document.querySelector('#detail-box [data-act="watched"]');
  if(watchedBtn){ watchedBtn.click(); await wait(700); }
  out.localMarks = Object.values(JSON.parse(localStorage.getItem('yj_marks_v3')||'{}')).map(m=>({rating:m.rating,watched:m.watched}));
  if(token){
    try{
      const r = await fetch('https://api.truegrid.cc.cd/v1/user/marks/full?token='+encodeURIComponent(token));
      out.remoteMarks = await r.json();
    }catch(e){out.remoteError=String(e);}
  }
  click('#detail-close'); await wait(150);
  click('#login-btn'); await wait(150);
  out.accountPanel = document.querySelector('#modal-box').textContent.includes('退出登录');
  click('#auth-logout'); await wait(600);
  out.afterLogout = {
    button: document.querySelector('#login-btn').textContent.trim(),
    tokenLen: (localStorage.getItem('yj_auth_token')||'').length
  };
  return out;
})()`;
const res=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});
console.log(JSON.stringify(res.result?.result?.value || res,null,2));
if(logs.length)console.log('EXCEPTIONS',JSON.stringify(logs,null,2));
ws.close();
