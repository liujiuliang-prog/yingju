import fs from 'node:fs';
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
const expr = `(async () => {
  const out = {};
  const wait = ms => new Promise(r=>setTimeout(r,ms));
  const click = s => { const el=document.querySelector(s); if(!el) throw new Error('missing '+s); el.click(); };
  out.ready = document.body.classList.contains('ready');
  // discover
  click('[data-nav="discover"]'); await wait(2200);
  out.discover = {
    on: document.querySelector('#page-discover').classList.contains('on'),
    filterGroups: document.querySelectorAll('#filter-panel .filter-group').length,
    cards: document.querySelectorAll('#discover-grid .card').length,
    chips: document.querySelectorAll('#active-chips .chip').length
  };
  // language menu
  click('#lang-btn'); await wait(120);
  out.langOptions = [...document.querySelectorAll('#lang-menu button')].map(b=>b.textContent.trim());
  click('#lang-menu button[data-code="en"]'); await wait(1800);
  out.langAfter = document.querySelector('#lang-label').textContent.trim();
  click('#lang-btn'); await wait(80); click('#lang-menu button[data-code="zh"]'); await wait(1800);
  // login modal
  click('#login-btn'); await wait(120);
  out.loginModal = document.querySelector('#modal-overlay').classList.contains('on') && /账号系统尚未接入/.test(document.querySelector('#modal-box').textContent);
  click('#auth-ok'); await wait(100);
  // detail
  click('[data-nav="home"]'); await wait(1600);
  const card = document.querySelector('#page-home .card');
  if(card){ card.click(); await wait(700); }
  out.detail = {
    on: document.querySelector('#detail-overlay').classList.contains('on'),
    actions: document.querySelectorAll('#detail-box [data-act]').length,
    playDisabled: document.querySelector('#detail-box [disabled]')?.disabled || false
  };
  // mark like
  click('#detail-box [data-act="like"]'); await wait(300);
  out.markedLike = document.querySelector('#detail-box [data-act="like"]')?.classList.contains('on');
  click('#detail-close'); await wait(120);
  // library
  click('[data-nav="library"]'); await wait(400);
  out.library = {
    on: document.querySelector('#page-library').classList.contains('on'),
    tabs: document.querySelectorAll('[data-libtab]').length,
    cards: document.querySelectorAll('#lib-grid .card').length
  };
  // context menu via keyboard on focused card
  click('[data-nav="home"]'); await wait(1200);
  const c2=document.querySelector('#page-home .card'); if(c2)c2.focus();
  document.dispatchEvent(new KeyboardEvent('keydown',{key:'ContextMenu',bubbles:true})); await wait(150);
  out.menu = {
    on: document.querySelector('#menu-overlay').classList.contains('on'),
    items: document.querySelectorAll('#menu-box [data-mi]').length,
    hints: [...document.querySelectorAll('#menu-box .hint')].map(x=>x.textContent)
  };
  return out;
})()`;
const res=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});
console.log(JSON.stringify(res.result?.result?.value || res,null,2));
if(logs.length)console.log('EXCEPTIONS',JSON.stringify(logs,null,2));
ws.close();
