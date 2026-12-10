const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
let page=list.find(t=>t.type==='page'&&t.url.includes('8766'));
if(!page){page=(await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json());}
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const p=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&p.has(m.id)){p.get(m.id)(m);p.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,params={})=>new Promise(res=>{const n=++id;p.set(n,res);ws.send(JSON.stringify({id:n,method:m,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8766/index.html?lang=zh&mode=tv&probe='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(200)}
await w(1200);

// 语言按钮位置
const lang=await ev("JSON.stringify({top:!!document.querySelector('#lang-btn'),topVis:document.querySelector('#lang-btn')?getComputedStyle(document.querySelector('#lang-btn')).display!=='none':false,dockVis:document.querySelector('.side-lang-dock')?getComputedStyle(document.querySelector('.side-lang-dock')).display:'NONE',rect:document.querySelector('#lang-btn')?document.querySelector('#lang-btn').getBoundingClientRect().toJSON():null})");
console.log('LANG',lang);

// 菜单 toggle：点"榜单"两次
const tog=await ev(`(()=>{
  const tree=document.querySelector('#home-tree');
  const btn=tree.querySelector('[data-mpath="chart"]');
  const body=()=>tree.querySelector('[data-mbody="chart"]');
  const s0=body()?body().classList.contains('hidden'):'NOBODY';
  btn.click();
  const s1=body()?body().classList.contains('hidden'):'NOBODY';
  btn.click();
  const s2=body()?body().classList.contains('hidden'):'NOBODY';
  return JSON.stringify({s0,s1,s2});
})()`);
console.log('TOGGLE',tog);

// 榜单各 key 实际内容（后端直连）
const charts=await ev(`(async()=>{const keys=['filmarks_trend_movie','filmarks_rec_movie','rank_tv_filmarks','rank_tv','hot_tv','rank_tv_cn','rank_tv_kr','rank_tv_us'];const out={};for(const k of keys){try{const r=await fetch('/v1/charts?key='+k);const d=await r.json();out[k]={status:r.status,title:d.title,count:d.count,n:(d.items||[]).length,top:(d.items||[]).slice(0,5).map(x=>x.title+'['+x.type+']')};}catch(e){out[k]={err:String(e)}}}return JSON.stringify(out)})()`);
console.log('CHARTS',charts);
process.exit(0);
