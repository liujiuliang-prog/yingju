const PORT = '9333';
const BASE = 'http://127.0.0.1:8766/index.html?lang=zh&v=' + Date.now();
const fs = await import('fs');
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl) || list[0];
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function ev(expr) { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return { error: r.result.exceptionDetails.exception?.description }; return r.result?.result?.value; }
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
else d={items:[],total:0,groups:[]};
return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}});}
return orig.apply(this,arguments);};})();`;
await send('Page.addScriptToEvaluateOnNewDocument', { source: MOCK });

const results = [];
function check(name, cond, extra='') { results.push({name, ok: !!cond, extra}); console.log((cond?'PASS':'FAIL') + ' ' + name + (extra?' :: '+extra:'')); }

async function load(mode){
  await send('Emulation.setDeviceMetricsOverride', mode==='mobile'
    ? {width:390,height:844,deviceScaleFactor:2,mobile:true}
    : {width:1440,height:900,deviceScaleFactor:1,mobile:false});
  await send('Page.navigate', {url: BASE+'&mode='+mode});
  for(let i=0;i<40;i++){ if(await ev("document.body.classList.contains('ready')"))break; await w(400); }
  await w(900);
}

// ---------- 横版 ----------
await load('tv');
await ev("document.querySelector('.nav-item[data-nav=\"discover\"]')?.click()");
await w(900);
let s = await ev(`(()=>({
  page:document.querySelector('#page-discover')?.classList.contains('on'),
  folded:document.querySelector('#discover-side')?.classList.contains('folded'),
  navAria:document.querySelector('.nav-item[data-nav="discover"]')?.getAttribute('aria-expanded'),
  panelVisible:(()=>{const p=document.querySelector('#discover-side #filter-panel');return p?getComputedStyle(p).display!=='none':false})(),
  accCount:document.querySelectorAll('#discover-side .acc-group').length
}))()`);
check('横版进入发现页默认展开', s.page && !s.folded && s.panelVisible && s.navAria==='true', JSON.stringify(s));
check('横版6组手风琴仍在', s.accCount===6, 'acc='+s.accCount);

// 点「发现」收起
await ev("document.querySelector('.nav-item[data-nav=\"discover\"]')?.click()");
await w(400);
s = await ev(`(()=>({
  folded:document.querySelector('#discover-side')?.classList.contains('folded'),
  navAria:document.querySelector('.nav-item[data-nav="discover"]')?.getAttribute('aria-expanded'),
  panelVisible:(()=>{const p=document.querySelector('#discover-side #filter-panel');return p?getComputedStyle(p).display!=='none':false})(),
  stillDiscover:document.querySelector('#page-discover')?.classList.contains('on')
}))()`);
check('横版再点发现→整组收起(仍停留发现页)', s.folded && !s.panelVisible && s.navAria==='false' && s.stillDiscover, JSON.stringify(s));
let shot = await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/shot_folded_tv.png', Buffer.from(shot.result.data,'base64'));

// 组内手风琴在展开态仍可点
await ev("document.querySelector('.nav-item[data-nav=\"discover\"]')?.click()");
await w(400);
const beforeOpen = await ev("document.querySelectorAll('#discover-side .acc-group.open').length");
await ev("document.querySelector('#discover-side .acc-head[data-acc-toggle=\"type\"]')?.click()");
await w(200);
const afterOpen = await ev("document.querySelectorAll('#discover-side .acc-group.open').length");
check('组内手风琴仍独立可展开', afterOpen===beforeOpen+1, beforeOpen+'->'+afterOpen);
// 收起态：点标题条重开
await ev("document.querySelector('#discover-side .sp-head')?.click()");
await w(300);
s = await ev(`(()=>({folded:document.querySelector('#discover-side')?.classList.contains('folded')}))()`);
check('横版点侧栏标题条整组收起', s.folded===true, JSON.stringify(s));
await ev("document.querySelector('#discover-side .sp-head')?.click()");
await w(300);
s = await ev(`(()=>({folded:document.querySelector('#discover-side')?.classList.contains('folded')}))()`);
check('横版点侧栏标题条整组展开', s.folded===false, JSON.stringify(s));

// ---------- 竖版 ----------
await load('mobile');
await ev("document.querySelector('[data-nav=\"discover\"]')?.click()");
await w(900);
s = await ev(`(()=>({
  barText:document.querySelector('#discover-side')?.innerText.replace(/\\s+/g,' ').trim(),
  drawerOn:document.querySelector('#filter-overlay')?.classList.contains('on')
}))()`);
check('竖版进入发现页抽屉默认关闭', s.drawerOn===false, JSON.stringify(s));
// 点吸顶条空白（.sp-head 区域内非按钮）
await ev("(()=>{const h=document.querySelector('#discover-side .sp-head');if(!h)return;const r=h.getBoundingClientRect();h.dispatchEvent(new MouseEvent('click',{bubbles:true,clientX:r.left+2,clientY:r.top+2}));})()");
await w(400);
s = await ev(`(()=>({drawerOn:document.querySelector('#filter-overlay')?.classList.contains('on'),btn:document.querySelector('#open-filter')?.textContent.trim()}))()`);
check('竖版点吸顶条→抽屉打开', s.drawerOn===true, JSON.stringify(s));
shot = await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/shot_drawer_mobile.png', Buffer.from(shot.result.data,'base64'));
// 再点收起
await ev("document.querySelector('#open-filter')?.click()");
await w(400);
s = await ev(`(()=>({drawerOn:document.querySelector('#filter-overlay')?.classList.contains('on'),btn:document.querySelector('#open-filter')?.textContent.trim()}))()`);
check('竖版再点→抽屉收起', s.drawerOn===false, JSON.stringify(s));

const pass = results.filter(r=>r.ok).length;
console.log(`\n=== ${pass}/${results.length} PASS ===`);
ws.close();
process.exit(pass===results.length?0:1);
