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
const charts={hot_movie:{title:'实时热门电影',count:5},week_movie:{title:'一周口碑电影',count:5},douban_top250:{title:'豆瓣电影Top250',count:5},imdb_top250:{title:'IMDb Top250',count:5},hot_tv:{title:'实时热门剧集',count:5},rank_tv_global:{title:'全球口碑剧集',count:5},rank_tv_cn:{title:'华语口碑剧集',count:5},hot_variety:{title:'实时热门综艺',count:5},rank_variety_cn:{title:'国内口碑综艺',count:5},rank_variety_world:{title:'国外口碑综艺',count:5},rank_movie:{title:'电影口碑榜',count:5},rank_tv:{title:'剧集口碑榜',count:5},rank_variety:{title:'综艺口碑榜',count:5}};
function mk(i,lang,score,count,year){return {id:1000+i,title:'测试'+(i+1),year:year,rating:score,vote_avg:score,vote_count:count,popularity:count,lang:lang,country_names:lang==='ja'?['JP']:lang==='ko'?['KR']:lang==='zh'?['CN']:['US'],work_type:'movie',synopsis:'测试'};}
const pool=[mk(0,'zh',9.0,100,2024),mk(1,'ja',8.5,500,2023),mk(2,'ko',7.5,900,2022),mk(3,'en',6.5,200,2021),mk(4,'fr',5.5,300,2020)];
window.fetch=async function(url,opts){const u=String(url);window.__reqs.push(u);
if(u.includes('/v1/')){let d={};
if(u.includes('/v1/charts')&&!u.includes('key='))d={charts:charts};
else if(u.includes('/v1/charts'))d={key:'x',title:'榜单标题',count:5,note:'测试榜单说明',items:pool};
else if(u.includes('/v1/hot')){let items=pool.slice();const m=u.match(/region=([^&]+)/);if(m&&m[1]!=='all')items=items.filter(x=>x.lang===m[1]);const s=u.match(/sort=([^&]+)/);if(s&&s[1]==='rating')items=items.slice().sort((a,b)=>b.rating-a.rating);if(s&&s[1]==='hot')items=items.slice().sort((a,b)=>b.vote_count-a.vote_count);if(s&&s[1]==='year')items=items.slice().sort((a,b)=>b.year-a.year);d={items:items,total:items.length};}
else if(u.includes('/v1/meta/filter-options'))d={genres:['剧情']};
else if(u.includes('/v1/works/options'))d={genres:['剧情']};
return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}});}
return orig.apply(this,arguments);};})();`;
await send('Page.addScriptToEvaluateOnNewDocument', { source: MOCK });
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 60; i++) { if (await ev("document.body.classList.contains('ready')")) break; await w(500); }
console.log('DIAG', JSON.stringify(await ev("({cls:document.body.className,reqs:window.__reqs?.length,grid:document.querySelector('#board-grid')?.innerHTML.slice(0,60)})")));
await w(2500);

const out = await ev(`(async()=>{
  const sleep=ms=>new Promise(r=>setTimeout(r,ms));
  const R={ready:document.body.classList.contains('ready')};
  R.boardChips=document.querySelectorAll('#board-selector .board-chip').length;
  R.filterRows=document.querySelectorAll('#board-filter-slot .bf-row').length;
  R.regionChips=document.querySelectorAll('#board-filter-slot [data-bf="region"]').length;
  R.sortChips=document.querySelectorAll('#board-filter-slot [data-bf="sort"]').length;
  R.baseCards=document.querySelectorAll('#board-grid .card').length;
  const ja=[...document.querySelectorAll('[data-bf="region"]')].find(b=>b.dataset.bfv==='ja');
  ja?.click(); await sleep(700);
  R.afterJaCards=document.querySelectorAll('#board-grid .card').length;
  R.jaChipOnAfter=document.querySelector('[data-bf="region"].on')?.dataset.bfv;
  R.jaReq=window.__reqs.filter(u=>u.includes('region=ja')).pop();
  const rating=[...document.querySelectorAll('[data-bf="sort"]')].find(b=>b.dataset.bfv==='rating');
  rating?.click(); await sleep(700);
  R.ratingChipOnAfter=document.querySelector('[data-bf="sort"].on')?.dataset.bfv;
  R.ratingReq=window.__reqs.filter(u=>u.includes('sort=rating')).pop();
  const all=[...document.querySelectorAll('[data-bf="region"]')].find(b=>b.dataset.bfv==='all');
  all?.click(); await sleep(700);
  R.firstAfterRating=document.querySelector('#board-grid .card .title')?.textContent;
  const chartBtn=[...document.querySelectorAll('#board-selector [data-chart-board]')].find(b=>b.textContent.includes('一周'));
  chartBtn?.click(); await sleep(800);
  R.boardTitle=document.querySelector('#board-title')?.textContent;
  R.chartReq=window.__reqs.filter(u=>u.includes('/v1/charts?key=')).pop();
  document.querySelector('#board-more')?.click(); await sleep(900);
  R.boardPageTitle=document.querySelector('#page-board h1')?.textContent;
  R.boardNote=document.querySelector('#chart-note')?.textContent;
  R.boardChartChips=document.querySelectorAll('#page-board [data-chart]').length;
  R.boardFilterRows=document.querySelectorAll('#page-board .bf-row').length;
  return R;
})()`);
console.log('BOARD_FILTER', JSON.stringify(out, null, 2));
ws.close();
