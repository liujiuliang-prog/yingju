const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
const page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const p=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&p.has(m.id)){p.get(m.id)(m);p.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,params={})=>new Promise(res=>{const n=++id;p.set(n,res);ws.send(JSON.stringify({id:n,method:m,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});return r.result?.result?.value??('ERR:'+JSON.stringify(r.result?.exceptionDetails?.exception?.description))};
import fs from 'fs';
await send('Runtime.enable');await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'https://yingju-web.pages.dev/index.html?lang=zh&v=proof'+Date.now()});
for(let i=0;i<50;i++){if(await ev("document.body.classList.contains('ready')"))break;await new Promise(r=>setTimeout(r,400))}
await new Promise(r=>setTimeout(r,1500));
const facts=await ev(`JSON.stringify({url:location.href,md5mark:!!document.querySelector('[data-mpath]'),l1:[...document.querySelectorAll('.nav-main [data-nav-root]')].map(b=>b.textContent.trim().replace(/[^\\u4e00-\\u9fa5A-Za-z]/g,'')),home:[...document.querySelectorAll('#home-tree > .tree-node > [data-mpath]')].map(b=>b.textContent.trim()),rightBtns:document.querySelectorAll('#page-home .link-btn, #page-home .board-chip').length,searchBoxRight:!!document.querySelector('#page-home #q-page'),accountCol:!!document.querySelector('[data-group="account"]'),crumb:!!document.querySelector('#mobile-catalog')})`);
console.log('FACTS',facts);
const r=await send('Page.captureScreenshot',{format:'png'});
fs.writeFileSync('shot_live_proof_tv.png',Buffer.from(r.result.data,'base64'));
console.log('saved shot_live_proof_tv.png');
process.exit(0);
