import { readFileSync } from 'fs';
const charts=JSON.parse(readFileSync('../yingju-demo/cloud/snapshot/charts.json','utf-8')).charts;
// 新建标签，关掉旧的
const old=await(await fetch('http://127.0.0.1:9333/json/list')).json();
for(const t of old){if(t.type==='page'&&t.url.includes('8766'))await fetch('http://127.0.0.1:9333/json/close/'+t.id);}
const np=await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json();
const ws=new WebSocket(np.webSocketDebuggerUrl);let id=0;const pm=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pm.has(m.id)){pm.get(m.id)(m);pm.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,p={})=>new Promise(res=>{const n=++id;pm.set(n,res);ws.send(JSON.stringify({id:n,method:m,params:p}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
const MOCK=`(function(){var charts=${JSON.stringify(charts)};var o=window.fetch;window.fetch=function(u,opt){var s=String(u);if(s.indexOf('/v1/charts')>=0){var m=s.match(/[?&]key=([^&]+)/);var key=m?decodeURIComponent(m[1]):'';if(!key)return Promise.resolve(new Response(JSON.stringify({charts:Object.fromEntries(Object.entries(charts).map(function(e){return [e[0],{title:e[1].title,count:e[1].count}]]))}),{status:200,headers:{'Content-Type':'application/json'}}));var c=charts[key];if(!c)return Promise.resolve(new Response(JSON.stringify({error:'unknown chart'}),{status:404,headers:{'Content-Type':'application/json'}}));return Promise.resolve(new Response(JSON.stringify({key:key,title:c.title,count:c.count,note:c.note,items:c.items}),{status:200,headers:{'Content-Type':'application/json'}}));}if(s.indexOf('/v1/')>=0)return Promise.resolve(new Response(JSON.stringify({items:[],total:0,groups:{}}),{status:200,headers:{'Content-Type':'application/json'}}));return o.apply(this,arguments);};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8766/index.html?lang=zh&mode=tv&clean='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(200)}
await w(1200);
let pass=0,fail=0;const ck=(n,ok,i)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,JSON.stringify(i))}};
console.log('INIT',await ev("JSON.stringify({lang:document.querySelector('#lang-label')?.textContent,home:document.querySelector('#page-home')?.classList.contains('on'),cards:[...document.querySelectorAll('#page-home .card .title')].slice(0,3).map(e=>e.textContent),sec:[...document.querySelectorAll('#page-home .section h2')].map(e=>e.textContent)})"));

// 点榜单→电视剧榜单→实时热门电视，逐次展开
async function clickPath(pathArr){
  for(const p of pathArr){
    await ev(`(function(){var b=document.querySelector('#home-tree [data-mpath="${p}"]');if(b)b.click();})()`);
    await w(150);
  }
  await w(800);
  return await ev("JSON.stringify({cards:[...document.querySelectorAll('#page-home .card .title')].slice(0,6).map(e=>e.textContent),sec:[...document.querySelectorAll('#page-home .section h2')].map(e=>e.textContent)})");
}
const r1=await clickPath(['chart','chart/tv','chart/tv/pick_hot_tv']);
console.log('hot_tv',r1);
const r2=await clickPath(['chart','chart/tv','chart/tv/pick_rank_tv_filmarks']);
console.log('filmarks_tv',r2);
const r3=await clickPath(['chart','chart/movie','chart/movie/pick_filmarks_trend_movie']);
console.log('filmarks_movie',r3);
console.log('RESULT',pass+'/'+(pass+fail));
process.exit(0);
