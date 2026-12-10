const PORT = '9333';
const BASE = 'http://127.0.0.1:8766/index.html?lang=zh&v=' + Date.now();
const fs = await import('fs');
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl);
if (!page) page = list[0];
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function ev(expr) { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); return r.result?.result?.value; }
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');

const MOCK = `(()=>{const orig=window.fetch;
function mk(i){return {id:1000+i,title:'测试影片'+(i+1),year:2020+i%6,rating:9-i*0.5,vote_avg:9-i*0.5,vote_count:1000-i*100,popularity:1000-i*100,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情'],synopsis:'测试简介'};}
const pool=Array.from({length:30},(_,i)=>mk(i));
window.fetch=async function(url,opts){const u=String(url);
if(u.includes('/v1/')){let d={};
if(u.includes('/v1/filter/query'))d={items:pool.slice(0,12),total:12,has_more:true};
else if(u.includes('/v1/filter/count'))d={total:60};
else if(u.includes('/v1/works/options'))d={movie:{genres:[]},series:{genres:[]},variety:{genres:[]}};
else if(u.includes('/v1/meta/filter-options'))d={genres:['动作','科幻','惊悚','剧情','喜剧','爱情','犯罪','冒险','动画','奇幻']};
else if(u.includes('/v1/home/grid')||u.includes('/v1/recommend'))d={items:[],groups:[]};
else d={items:[],total:0,groups:[]};
return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}});}
return orig.apply(this,arguments);};})();`;
await send('Page.addScriptToEvaluateOnNewDocument', { source: MOCK });

async function shot(mode, outfile) {
  const nav = BASE + '&mode=' + mode;
  await send('Emulation.setDeviceMetricsOverride', mode === 'mobile'
    ? { width: 390, height: 844, deviceScaleFactor: 2, mobile: true }
    : { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: nav });
  for (let i = 0; i < 40; i++) { if (await ev("document.body.classList.contains('ready')")) break; await w(400); }
  await w(1000);
  // 进入发现页
  await ev("document.querySelector('.nav-item[data-nav=\"discover\"]')?.click()");
  await w(1200);
  const info = await ev(`(()=>{
    const R={};
    R.bodyClass=document.body.className;
    R.mode=document.body.classList.contains('mobile')?'mobile':(document.body.classList.contains('tv')?'tv':'desktop');
    const side=document.querySelector('#discover-side');
    R.sideVisible=side?getComputedStyle(side).display!=='none'&&!side.classList.contains('hidden'):false;
    R.sideText=side?side.innerText.replace(/\\s+/g,' ').slice(0,300):'';
    R.accCount=document.querySelectorAll('#discover-side .acc-group').length;
    R.accTitles=[...document.querySelectorAll('#discover-side .acc-head')].map(h=>h.innerText.trim());
    R.openTitles=[...document.querySelectorAll('#discover-side .acc-group.open .acc-head')].map(h=>h.innerText.trim());
    R.filterDrawerCount=document.querySelectorAll('#filter-drawer .acc-group').length;
    const grid=document.querySelector('#discover-grid');
    R.gridCards=grid?grid.querySelectorAll('.card').length:0;
    R.navText=[...document.querySelectorAll('.nav-item')].map(n=>n.innerText.trim()).filter(Boolean);
    return R;
  })()`);
  if (mode === 'mobile') {
    // 竖版打开顶栏筛选面板
    await ev("document.querySelector('#discover-side .sp-head, #open-filter, [data-open-filter]')?.click()");
    await w(800);
  }
  const shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
  fs.writeFileSync(outfile, Buffer.from(shot.result.data, 'base64'));
  console.log('=== ' + mode + ' ===');
  console.log(JSON.stringify(info, null, 2));
  console.log('screenshot ->', outfile);
}

await shot('tv', 'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/shot_nav_tv.png');
await shot('mobile', 'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/shot_nav_mobile.png');
ws.close();
