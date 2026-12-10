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

const MOCK = `(()=>{const orig=window.fetch;window.__reqs=[];
function mk(i){return {id:1000+i,title:'测试'+(i+1),year:2020+i%6,rating:9-i*0.2,vote_avg:9-i*0.2,vote_count:1000-i*20,popularity:1000-i*20,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情'],synopsis:'测试'};}
const pool=Array.from({length:30},(_,i)=>mk(i));
window.fetch=async function(url,opts){const u=String(url);window.__reqs.push(u);
if(u.includes('/v1/')){let d={};
if(u.includes('/v1/hot'))d={items:pool.slice(0,12),total:12};
else if(u.includes('/v1/charts')){
 if(u.includes('key='))d={key:'x',title:'mock chart',count:12,note:'mock note',items:pool.slice(0,12)};
 else d={charts:{'hot_movie':{title:'实时热门电影',count:49},'rank_tv_filmarks':{title:'Filmarksおすすめ',count:14}}};}
else if(u.includes('/v1/home/grid'))d={items:pool.slice(0,12)};
else if(u.includes('/v1/works/options'))d={movie:{genres:[]},series:{genres:[]},variety:{genres:[]}};
else if(u.includes('/v1/meta/filter-options'))d={genres:[]};
return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}});}
return orig.apply(this,arguments);};})();`;
await send('Page.addScriptToEvaluateOnNewDocument', { source: MOCK });
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 60; i++) { if (await ev("document.body.classList.contains('ready')")) break; await w(500); }
await w(900);

const out = await ev(`(async()=>{
  const sleep=ms=>new Promise(r=>setTimeout(r,ms));
  const R={ready:document.body.classList.contains('ready')};
  const scope=()=>document.querySelector('.page.on')||document;
  const tabs=()=>[...scope().querySelectorAll('[data-board-tab]')];
  const onTabs=()=>tabs().filter(b=>b.classList.contains('on')).map(b=>b.dataset.boardTab);
  const picks=()=>[...scope().querySelectorAll('[data-pick]')];
  const onPicks=()=>picks().filter(b=>b.classList.contains('on')).map(b=>b.dataset.pick);
  const clickTab=k=>{const b=document.querySelector('[data-board-tab="'+k+'"]');if(b)b.click();};
  const reqs=()=>window.__reqs.slice();

  // 1. 六个标签页，初始单选
  R.tabCount=tabs().length;
  R.tabLabels=tabs().map(b=>b.textContent.trim());
  R.tabsOnInitial=onTabs();
  R.regionChips=document.querySelectorAll('[data-bf="region"]').length;
  R.regionLabels=[...document.querySelectorAll('[data-bf="region"]')].map(b=>b.textContent.trim());
  R.regionDefault=document.querySelector('[data-bf="region"].on')?.dataset.bfv;
  R.sortChips=document.querySelectorAll('[data-bf="sort"]').length;
  R.sortLabels=[...document.querySelectorAll('[data-bf="sort"]')].map(b=>b.textContent.trim());
  R.sortDefault=document.querySelector('[data-bf="sort"].on')?.dataset.bfv;

  // 2. 切电影榜单：仍只有一个标签高亮，子榜单 4 项且首项缺省
  clickTab('chart_movie'); await sleep(700);
  R.tabsOnMovie=onTabs();
  R.moviePicks=picks().map(b=>b.textContent.trim());
  R.moviePickOn=onPicks();
  R.movieReq=reqs().filter(u=>u.includes('/v1/charts?key=')).pop();

  // 3. 切电视剧榜单：zh 缺省实时热门电视
  clickTab('chart_tv'); await sleep(700);
  R.tabsOnTv=onTabs();
  R.tvPicks=picks().map(b=>b.textContent.trim());
  R.tvPickOn=onPicks();
  R.tvReq=reqs().filter(u=>u.includes('/v1/charts?key=')).pop();

  // 4. 手动切子榜单：仍只有一个子项高亮
  const global=document.querySelector('[data-pick="rank_tv_global"]'); global?.click(); await sleep(700);
  R.tvPickAfterManual=onPicks();
  R.tabsAfterManual=onTabs();
  R.manualReq=reqs().filter(u=>u.includes('/v1/charts?key=')).pop();

  // 5. 综艺榜单：zh 缺省国内口碑综艺榜
  clickTab('chart_variety'); await sleep(700);
  R.tabsOnVariety=onTabs();
  R.varietyPicks=picks().map(b=>b.textContent.trim());
  R.varietyPickOn=onPicks();

  // 6. 回到热播，测地区与排序参数
  clickTab('hot_movie'); await sleep(400);
  document.querySelector('[data-bf="region"][data-bfv="west"]')?.click(); await sleep(700);
  R.hotReqWest=reqs().filter(u=>u.includes('/v1/hot')).pop();
  document.querySelector('[data-bf="sort"][data-bfv="rating"]')?.click(); await sleep(700);
  R.hotReqRating=reqs().filter(u=>u.includes('/v1/hot')).pop();
  R.tabsAfterHot=onTabs();

  // 7. 语言切换缺省值：日语 → Filmarks；英语 → 全球口碑 + 国外口碑
  document.querySelector('#lang-btn')?.click?.();
  document.querySelector('#lang-menu [data-code="ja"]')?.click(); await sleep(900);
  clickTab('chart_tv'); await sleep(800);
  R.jaTvPick=onPicks();
  clickTab('chart_variety'); await sleep(800);
  R.jaVarietyPick=onPicks();
  document.querySelector('#lang-menu [data-code="en"]')?.click(); await sleep(900);
  clickTab('chart_tv'); await sleep(800);
  R.enTvPick=onPicks();
  clickTab('chart_variety'); await sleep(800);
  R.enVarietyPick=onPicks();
  R.tabsFinal=onTabs();

  // 8. board 页同样六标签单选
  document.querySelector('#lang-menu [data-code="zh"]')?.click(); await sleep(600);
  document.querySelector('#board-more')?.click(); await sleep(900);
  R.boardPageTabs=tabs().length;
  R.boardPageOn=onTabs();
  return R;
})()`);
console.log('SIX_TABS', JSON.stringify(out, null, 2));
const shot = await send('Page.captureScreenshot', { format: 'png' });
const fs = await import('node:fs');
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/six_tabs.png', Buffer.from(shot.result.data, 'base64'));
ws.close();
