const PORT = process.argv[2] || '9231';
const NAV = process.argv[3] || 'http://127.0.0.1:8766/?mode=tv&v=' + Date.now();
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page = list.find(t => t.webSocketDebuggerUrl) || list[0];
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function ev(expr) { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return { error: r.result.exceptionDetails.text, detail: r.result.exceptionDetails.exception?.description }; return r.result?.result?.value; }
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');

const MOCK = `(()=>{const orig=window.fetch;window.__reqs=[];window.__bodies=[];
function mk(i){return {id:1000+i,title:'测试'+(i+1),year:2020+i%6,rating:9-i*0.5,vote_avg:9-i*0.5,vote_count:1000-i*100,popularity:1000-i*100,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情'],synopsis:'测试'};}
const pool=Array.from({length:30},(_,i)=>mk(i));
window.fetch=async function(url,opts){const u=String(url);window.__reqs.push(u);
if(u.includes('/v1/')){let d={};
if(u.includes('/v1/filter/query')){
  try{window.__bodies.push(JSON.parse(opts.body));}catch(e){}
  d={items:pool.slice(0,12),total:12,has_more:true};}
else if(u.includes('/v1/filter/count')){
  try{window.__bodies.push(JSON.parse(opts.body));}catch(e){}
  // 模拟：选了地区/题材就减少计数，验证数字随 draft 变化
  const b=window.__bodies[window.__bodies.length-1]||{};
  const n=(b.countries?.length||0)+(b.genres?.length||0);
  d={total:Math.max(1,60-n*13)};}
else if(u.includes('/v1/works/options'))d={movie:{genres:[['action','动作'],['scifi','科幻'],['thriller','惊悚']]},series:{genres:[]},variety:{genres:[]}};
else if(u.includes('/v1/meta/filter-options'))d={genres:['动作','科幻','惊悚']};
return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}});}
return orig.apply(this,arguments);};})();`;
await send('Page.addScriptToEvaluateOnNewDocument', { source: MOCK });
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 60; i++) { if (await ev("document.body.classList.contains('ready')")) break; await w(500); }
await w(600);
await ev("document.querySelector('.nav-item[data-nav=\\'discover\\']')?.click()");
await w(1200);

const out = await ev(`(async()=>{
  const sleep=ms=>new Promise(r=>setTimeout(r,ms));
  const R={ready:document.body.classList.contains('ready')};

  // 1. 排序常驻：应在筛选栏右侧，弹窗不在页面内
  R.sortLive=document.querySelectorAll('#sort-live [data-sort]').length;
  R.sortLabels=[...document.querySelectorAll('#sort-live [data-sort]')].map(b=>b.textContent.trim());
  R.sortDefault=document.querySelector('#sort-live [data-sort].on')?.dataset.sort;

  // 2. 打开弹窗
  document.querySelector('#open-filter')?.click(); await sleep(500);
  R.overlayOn=document.querySelector('#filter-overlay')?.classList.contains('on');
  R.layers=document.querySelectorAll('#filter-panel .fd-layer').length;
  R.segTypes=document.querySelectorAll('#filter-panel .fd-seg [data-fk="type"]').length;
  R.slider=!!document.querySelector('#year-slider');
  R.sliderMax=document.querySelector('#year-slider')?.max;
  R.sliderStartLabel=document.querySelector('#year-stop-label')?.textContent;
  R.regionChecks=document.querySelectorAll('#filter-panel [data-fk="regions"]').length;
  R.langChecks=document.querySelectorAll('#filter-panel [data-fk="languages"]').length;
  R.genreChips=document.querySelectorAll('#filter-panel [data-fk="genres"]').length;
  R.countInitial=document.querySelector('#fd-count')?.textContent;

  // 3. 点题材：面板不消失、列表不重排、计数更新、不触发新 query
  const gridBefore=document.querySelector('#discover-grid')?.innerHTML;
  const qBefore=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length;
  const genre=document.querySelector('#filter-panel [data-fk="genres"]');
  genre?.click(); await sleep(600);
  R.overlayStillOn=document.querySelector('#filter-overlay')?.classList.contains('on');
  R.gridUnchanged=document.querySelector('#discover-grid')?.innerHTML===gridBefore;
  R.countAfterGenre=document.querySelector('#fd-count')?.textContent;
  R.andHint=document.querySelector('#fd-and')?.textContent;
  R.countReqUsed=window.__reqs.some(u=>u.includes('/v1/filter/count'));
  R.queryNotFiredByClick=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length===qBefore;

  // 4. 拖年代滑块：index 4 = 2023（index 0 是不限，1=2026,2=2025,3=2024,4=2023）
  const slider=document.querySelector('#year-slider');
  if(slider){slider.value='4';slider.dispatchEvent(new Event('input',{bubbles:true}));}
  await sleep(600);
  R.sliderLabel2023=document.querySelector('#year-stop-label')?.textContent;
  R.countAfterYear=document.querySelector('#fd-count')?.textContent;
  R.overlayStillOn2=document.querySelector('#filter-overlay')?.classList.contains('on');

  // 5. 点「查看结果」：提交，面板消失，列表重算（query 触发）
  const reqBefore=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length;
  document.querySelector('#fd-apply')?.click(); await sleep(700);
  R.overlayClosed=!document.querySelector('#filter-overlay')?.classList.contains('on');
  R.queryFiredOnApply=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length>reqBefore;
  const lastBody=window.__bodies.filter(b=>b.yearBands&&b.yearBands.length).pop();
  R.submittedYearBand=lastBody?.yearBands;
  R.submittedGenre=lastBody?.genres;

  // 6. 点空白关闭＝提交：再打开改地区后点 overlay 空白
  document.querySelector('#open-filter')?.click(); await sleep(300);
  const region=document.querySelector('#filter-panel [data-fk="regions"]');
  region?.click(); await sleep(300);
  const reqBefore2=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length;
  document.querySelector('#filter-overlay')?.click(); await sleep(700);
  R.blankClickClosed=!document.querySelector('#filter-overlay')?.classList.contains('on');
  R.blankClickSubmitted=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length>reqBefore2;

  // 7. 排序常驻即时生效
  const reqBefore3=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length;
  const sortYear=[...document.querySelectorAll('#sort-live [data-sort]')].find(b=>b.dataset.sort==='year');
  sortYear?.click(); await sleep(700);
  R.sortYearOn=sortYear?.classList.contains('on');
  R.sortQueryFired=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length>reqBefore3;
  R.sortBody=window.__bodies.slice(-1)[0]?.sort;
  return R;
})()`);
console.log('FILTER_DIALOG', JSON.stringify(out, null, 2));
// 截图：重新打开弹窗拍下三层布局
await ev("document.querySelector('#open-filter')?.click()");
await w(600);
const shot = await send('Page.captureScreenshot', { format: 'png' });
const fs = await import('fs');
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/filter_dialog.png', Buffer.from(shot.result.data, 'base64'));
console.log('SCREENSHOT saved');
ws.close();
