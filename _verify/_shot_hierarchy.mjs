const PORT='9333';import fs from 'fs';
const BASE='http://127.0.0.1:8766/index.html?lang=zh&v='+Date.now();
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});return r.result?.result?.value}
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
const MOCK=`(()=>{const orig=window.fetch;const pool=Array.from({length:20},(_,i)=>({id:1000+i,title:'测试影片'+(i+1),year:2020+i%6,rating:9-i*.4,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情'],poster:''}));window.fetch=async function(u){const x=String(u);if(x.includes('/v1/')){let d={items:[],total:0};if(x.includes('/v1/filter/query')||x.includes('/v1/recommend')||x.includes('/v1/hot')||x.includes('/v1/charts'))d={items:pool,total:20};return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}})}return orig.apply(this,arguments)};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:BASE+'&mode=tv'});
for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(400)}await w(1500);
await ev(`document.querySelector('#home-tree [data-tree="hot"]').click()`);await w(800);
let r=await send('Page.captureScreenshot',{format:'png'});fs.writeFileSync('shot_hierarchy_tv.png',Buffer.from(r.result.data,'base64'));
console.log('saved shot_hierarchy_tv.png');
await send('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:2,mobile:true});
await send('Page.navigate',{url:BASE+'&mode=mobile'});
for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(400)}await w(1200);
r=await send('Page.captureScreenshot',{format:'png'});fs.writeFileSync('shot_hierarchy_mobile.png',Buffer.from(r.result.data,'base64'));
console.log('saved shot_hierarchy_mobile.png');
