const PORT='9333';
const BASE='http://127.0.0.1:8766/index.html?lang=zh&v='+Date.now();
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return{ERR:r.result.exceptionDetails.exception?.description};return r.result?.result?.value}
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
const errs=[];ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.method==='Runtime.exceptionThrown')errs.push(m.params.exceptionDetails.text+' '+(m.params.exceptionDetails.exception?.description||''))});
const MOCK=`(()=>{const orig=window.fetch;const pool=Array.from({length:20},(_,i)=>({id:1000+i,title:'T'+(i+1),year:2020,rating:9,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情']}));window.fetch=async function(u){const x=String(u);if(x.includes('/v1/')){let d={items:[],total:0};if(x.includes('/v1/filter/query')||x.includes('/v1/recommend')||x.includes('/v1/hot')||x.includes('/v1/charts'))d={items:pool,total:20};return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}})}return orig.apply(this,arguments)};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:BASE+'&mode=tv'});
for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(400)}
await w(1200);
const snap=()=>ev(`JSON.stringify({l1:[...document.querySelectorAll('.nav-main [data-nav-root]')].map(b=>b.textContent.trim().replace(/[?◉⌂◇⌕▣›]/g,'').trim()),home:[...document.querySelectorAll('#home-tree > .tree-node > [data-mpath]')].map(b=>b.textContent.trim()),homeOpen:[...document.querySelectorAll('#home-tree .tree-body:not(.hidden) > .tree-node > [data-mpath]')].map(b=>b.textContent.trim()),account:[...document.querySelectorAll('#account-tree > .tree-node > [data-mpath]')].map(b=>b.textContent.trim()),navAcc:window.state?.navAcc,menuOpen:window.state?.menuOpen})`);
console.log('INIT',await snap());
await ev(`document.querySelector('#home-tree [data-mpath="home/hot"]').click()`);await w(500);
console.log('HOT',await snap());
await ev(`document.querySelector('#home-tree [data-mpath="home/hot/movie"]').click()`);await w(500);
console.log('MOVIE',await snap());
await ev(`document.querySelector('#home-tree [data-mpath="home/hot/movie/region"]').click()`);await w(500);
console.log('REGION',await snap());
await ev(`document.querySelector('.nav-item[data-nav="account"]').click()`);await w(500);
console.log('ACCOUNT',await snap());
console.log('ERRORS',JSON.stringify(errs));
