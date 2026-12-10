import http from 'node:http';
import fs from 'node:fs';
const BASE='http://127.0.0.1:9333';
const get=p=>new Promise((res,rej)=>http.get(BASE+p,r=>{let d='';r.on('data',c=>d+=c);r.on('end',()=>{try{res(JSON.parse(d))}catch(e){rej(e)}})}).on('error',rej));
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const targets=await get('/json/list');
const page=targets.find(t=>t.type==='page');
const ws=new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r,j)=>{ws.onopen=r;ws.onerror=j});
let id=0;const pend=new Map();
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}};
const send=(method,params={})=>new Promise(r=>{const i=++id;pend.set(i,r);ws.send(JSON.stringify({id:i,method,params}))});
const ev=async expr=>{const r=await send('Runtime.evaluate',{expression:expr,returnByValue:true,awaitPromise:true});if(r.result?.exceptionDetails)return 'ERR '+(r.result.exceptionDetails.exception||{}).description;return r.result?.result?.value};
await send('Page.enable');await send('Runtime.enable');
console.log('url:',await ev('location.href'));
console.log('title:',await ev('document.title'));
await sleep(3000);
console.log('readyState:',await ev('document.readyState'));
const info=await ev(`JSON.stringify({
  bodyText:document.body.innerText.slice(0,4000),
  filters:document.querySelector('#filters')?.innerText.slice(0,3000)||null,
  filterBtn:[...document.querySelectorAll('a,button')].filter(e=>/filter|筛选|Filter/i.test(e.textContent||'')).map(e=>({tag:e.tagName,text:e.textContent.trim().slice(0,60),href:e.href||'',cls:e.className})).slice(0,20)
})`);
console.log(info);
const shot=await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/tmdb_discover2.png',Buffer.from(shot.result.data,'base64'));
console.log('截图已保存');
ws.close();
