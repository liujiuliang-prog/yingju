import fs from 'fs';
const PORT='9334';
const NAV='http://127.0.0.1:8899/index.html?fresh='+Date.now();
const acct=JSON.parse(fs.readFileSync('yingju/_verify/_acct_token.json','utf8'));
const list=await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl);
const ws=new WebSocket(page.webSocketDebuggerUrl);
let id=0;const pend=new Map();const errs=[];
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);
  if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id);}
  else if(m.method==='Runtime.exceptionThrown')errs.push(m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text);});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(method,params={})=>new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}));});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true});return r.result?.result?.value??('EXC:'+r.result?.exceptionDetails?.exception?.description);};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');

// 1) 未登录：清 token，进账号页
await ev('localStorage.removeItem("yj_ui_lang")');
await send('Page.navigate',{url:NAV});
for(let i=0;i<50;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(250);}
await w(400);
await ev(`localStorage.removeItem('yj_auth_token');localStorage.removeItem('yj_auth_user');'ok'`);
await ev("document.querySelector('[data-nav=\"settings\"]').click()");await w(300);
const notLogged=await ev(`({title:document.querySelector('#page-settings h1')?.textContent,
  cta:document.querySelector('#ac-signin')?.textContent.trim(),
  hasTabs:!!document.querySelector('.ac-tabs'),
  body:document.querySelector('#page-settings').innerText.slice(0,150)})`);
console.log('NOT LOGGED IN:',JSON.stringify(notLogged,null,2));

// 2) 注入 token，重进账号页
await ev(`localStorage.setItem('yj_auth_token',${JSON.stringify(acct.token)});
  localStorage.setItem('yj_auth_user',JSON.stringify({username:${JSON.stringify(acct.username)}}));'ok'`);
await send('Page.navigate',{url:NAV+'&auth=1'});
for(let i=0;i<50;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(250);}
await w(400);
await ev("document.querySelector('[data-nav=\"settings\"]').click()");await w(600);
const logged=await ev(`({
  tabs:[...document.querySelectorAll('.ac-tab')].map(x=>x.textContent.trim()),
  profile:document.querySelector('#page-settings').innerText.slice(0,260)
})`);
console.log('LOGGED IN TABS:',JSON.stringify(logged,null,2));

// 3) 四个模块切换
const modules={};
for(const t of ['profile','privacy','devices','support']){
  await ev(`document.querySelector('[data-ac-tab="${t}"]').click()`);await w(600);
  modules[t]=await ev(`({text:document.querySelector('#ac-body')?.innerText.slice(0,280),
    activeTab:document.querySelector('.ac-tab.on')?.dataset.acTab})`);
}
console.log('MODULES:',JSON.stringify(modules,null,2));

// 4) 清空数据弹窗：未勾选不能执行
await ev("document.querySelector('[data-ac-tab=\"privacy\"]').click()");await w(500);
await ev("document.querySelector('#ac-clear').click()");await w(200);
const clearModal=await ev(`({title:document.querySelector('#modal-box h3')?.textContent,
  warn:document.querySelector('#modal-box .auth-note')?.textContent.slice(0,60),
  hasPw:!!document.querySelector('#clr-pw'),hasCheck:!!document.querySelector('#clr-ok')})`);
console.log('CLEAR MODAL:',JSON.stringify(clearModal,null,2));
await ev("document.querySelector('#clr-go').click()");await w(150);
console.log('CLEAR UNCHECKED ERR:',await ev("document.querySelector('#clr-err')?.textContent"));

// 5) TV 码
await ev("document.querySelector('[data-ac-tab=\"devices\"]').click()");await w(500);
await ev("document.querySelector('#ac-tvcode').click()");await w(600);
console.log('TV CODE:',await ev(`({code:document.querySelector('#ac-code-num')?.textContent,
  left:document.querySelector('#ac-code-left')?.textContent})`));

console.log('EXCEPTIONS:',JSON.stringify(errs));
ws.close();
