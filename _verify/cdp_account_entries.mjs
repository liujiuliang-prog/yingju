const PORT='9360';
const list=await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const p=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list.find(t=>t.webSocketDebuggerUrl);
const ws=new WebSocket(p.webSocketDebuggerUrl);let id=0;const pend=new Map();const errs=[];
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}else if(m.method==='Runtime.exceptionThrown')errs.push((m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text||'').slice(0,160))});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(method,params={})=>new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});return r.result?.result?.value??(r.result?.exceptionDetails?'EXC:'+(r.result.exceptionDetails.exception?.description||'').slice(0,160):'')};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
const R={};
await send('Emulation.setDeviceMetricsOverride',{width:412,height:915,deviceScaleFactor:1,mobile:true});
await send('Page.navigate',{url:'file:///C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/static/index.html'});
await w(5500);
// 未登录：进设置页
R.goto=await ev(`(()=>{const b=document.querySelector('[data-nav=settings]');if(!b)return false;b.click();return true})()`);
await w(900);
R.settingsGuest=await ev(`(()=>{const e=document.getElementById('ac-taste-entry');const s=document.getElementById('ac-signin');return {taste:e?.textContent.trim()||'',tasteVisible:!!e&&e.getBoundingClientRect().width>0,signin:!!s};})()`);
// 点偏好卡片（未登录）应弹登录框
await ev(`document.getElementById('ac-taste-entry')?.click()`);
await w(500);
R.guestClick=await ev(`({modal:!!document.getElementById('modal-overlay')?.classList.contains('on'),tasteLink:!!document.getElementById('auth-taste-link')})`);
// 登录弹窗里的偏好链接
await ev(`document.getElementById('auth-taste-link')?.click()`);
await w(300);
R.authLinkClick=await ev(`location.href`);
R.exceptions=errs;
console.log(JSON.stringify(R,null,2));
ws.close();
