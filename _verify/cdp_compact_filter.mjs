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
  const b=window.__bodies[window.__bodies.length-1]||{};
  const n=(b.regions?.length||0)+(b.genres?.length||0);
  d={total:Math.max(1,60-n*13)};}
else if(u.includes('/v1/works/options'))d={movie:{genres:[]},series:{genres:[]},variety:{genres:[]}};
else if(u.includes('/v1/meta/filter-options'))d={genres:['动作','科幻','惊悚','剧情','喜剧','爱情','犯罪','冒险','动画','奇幻','家庭','恐怖','历史','纪录片','战争','悬疑惊悚']};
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

  document.querySelector('#open-filter')?.click(); await sleep(500);
  R.overlayOn=document.querySelector('#filter-overlay')?.classList.contains('on');
  R.layers=document.querySelectorAll('#filter-panel .fd-layer').length;
  R.segTypes=document.querySelectorAll('#filter-panel .fd-seg [data-fk="type"]').length;
  R.regionChecks=document.querySelectorAll('#filter-panel [data-fk="regions"]').length;
  R.regionLabels=[...document.querySelectorAll('#filter-panel [data-fk="regions"]')].map(b=>b.textContent.trim());
  R.langChecks=document.querySelectorAll('#filter-panel [data-fk="languages"]').length;
  R.langLabels=[...document.querySelectorAll('#filter-panel [data-fk="languages"]')].map(b=>b.textContent.trim());
  R.genreChips=document.querySelectorAll('#filter-panel [data-fk="genres"]').length;
  R.hasLo=!!document.querySelector('#year-lo');
  R.hasHi=!!document.querySelector('#year-hi');
  R.yearLabel=document.querySelector('#year-range-label')?.textContent;
  R.noOldSlider=!document.querySelector('#year-slider');
  R.countInitial=document.querySelector('#fd-count')?.textContent;

  // 一屏可见：dialog 高度 <= 视口，body 不滚动
  const dlg=document.querySelector('.filter-dialog');
  const body=document.querySelector('#filter-panel .fd-body');
  R.dialogH=Math.round(dlg?.getBoundingClientRect().height||0);
  R.viewportH=window.innerHeight;
  R.bodyScroll=body?(body.scrollHeight-body.clientHeight):-1;
  R.fitsScreen=(dlg?.getBoundingClientRect().height||9999)<=window.innerHeight;

  // 地区每行≥4：检查第一行 4 个元素的 top 是否一致
  const rcs=[...document.querySelectorAll('#filter-panel [data-fk="regions"]')];
  R.regionRow1SameTop=rcs.length>=4 && rcs.slice(0,4).every(b=>Math.abs(b.getBoundingClientRect().top-rcs[0].getBoundingClientRect().top)<2);
  const gcs=[...document.querySelectorAll('#filter-panel [data-fk="genres"]')];
  R.genreRow1Count=gcs.filter(b=>Math.abs(b.getBoundingClientRect().top-gcs[0].getBoundingClientRect().top)<2).length;

  // 点地区：面板不消失，计数更新，不触发 query
  const gridBefore=document.querySelector('#discover-grid')?.innerHTML;
  const qBefore=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length;
  rcs[0]?.click(); await sleep(600);
  R.overlayStillOn=document.querySelector('#filter-overlay')?.classList.contains('on');
  R.gridUnchanged=document.querySelector('#discover-grid')?.innerHTML===gridBefore;
  R.countAfterRegion=document.querySelector('#fd-count')?.textContent;
  R.countReqUsed=window.__reqs.some(u=>u.includes('/v1/filter/count'));
  R.queryNotFiredByClick=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length===qBefore;

  // 双滑块：下限 2010，上限 2020
  const lo=document.querySelector('#year-lo'), hi=document.querySelector('#year-hi');
  if(lo){lo.value='2010';lo.dispatchEvent(new Event('input',{bubbles:true}));}
  await sleep(200);
  if(hi){hi.value='2020';hi.dispatchEvent(new Event('input',{bubbles:true}));}
  await sleep(600);
  R.yearLabelAfter=document.querySelector('#year-range-label')?.textContent;
  // 下限越过上限应被夹回
  lo.value='2025'; lo.dispatchEvent(new Event('input',{bubbles:true})); await sleep(200);
  R.clampedLo=lo.value;
  R.clampedHi=hi.value;

  // 提交
  const reqBefore=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length;
  document.querySelector('#fd-apply')?.click(); await sleep(700);
  R.overlayClosed=!document.querySelector('#filter-overlay')?.classList.contains('on');
  R.queryFiredOnApply=window.__reqs.filter(u=>u.includes('/v1/filter/query')).length>reqBefore;
  const lastBody=window.__bodies.filter(b=>b.yearRange&&b.yearRange.length).pop();
  R.submittedYearRange=lastBody?.yearRange;
  R.submittedRegions=lastBody?.regions;
  return R;
})()`);
console.log('COMPACT_FILTER', JSON.stringify(out, null, 2));
await ev("document.querySelector('#open-filter')?.click()"); await w(500);
const shot = await send('Page.captureScreenshot', { format: 'png' });
await import('node:fs').then(fs => fs.writeFileSync('compact_filter.png', Buffer.from(shot.result.data, 'base64')));
ws.close();
