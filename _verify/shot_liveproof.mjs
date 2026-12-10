const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
const page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const p=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&p.has(m.id)){p.get(m.id)(m);p.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,params={})=>new Promise(res=>{const n=++id;p.set(n,res);ws.send(JSON.stringify({id:n,method:m,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});return r.result?.result?.value??('ERR:'+JSON.stringify(r.result?.exceptionDetails?.exception?.description))};
const w=ms=>new Promise(r=>setTimeout(r,ms));
import fs from 'fs';
await send('Runtime.enable');await send('Page.enable');
const MOCK=`(()=>{const o=window.fetch;const pool=Array.from({length:18},(_,i)=>({id:1000+i,title:'测试影片'+(i+1),year:2020+i%6,rating:9-i*.3,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情'],poster:''}));window.fetch=async function(u){if(String(u).includes('/v1/'))return new Response(JSON.stringify({items:pool,total:18}),{status:200,headers:{'Content-Type':'application/json'}});return o.apply(this,arguments)};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8767/index.html?lang=zh&mode=tv&v='+Date.now()});
for(let i=0;i<50;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(300)}
await w(1200);
console.log('FACTS',await ev(`JSON.stringify({url:location.href,l1:[...document.querySelectorAll('.nav-main [data-nav-root]')].map(b=>b.textContent.trim().replace(/[^\\u4e00-\\u9fa5A-Za-z]/g,'')),home:[...document.querySelectorAll('#home-tree > .tree-node > [data-mpath]')].map(b=>b.textContent.trim()),rightLinkBtns:document.querySelectorAll('#page-home .link-btn').length,rightSearch:!!document.querySelector('#page-home #q-page'),accountCol:!!document.querySelector('[data-group="account"]')})`));
let r=await send('Page.captureScreenshot',{format:'png'});fs.writeFileSync('shot_liveproof_tv.png',Buffer.from(r.result.data,'base64'));
// 展开热播看逐级
await ev(`document.querySelector('#home-tree [data-mpath="hot"]').click()`);await w(400);
r=await send('Page.captureScreenshot',{format:'png'});fs.writeFileSync('shot_liveproof_hot.png',Buffer.from(r.result.data,'base64'));
console.log('saved 2 shots');process.exit(0);
