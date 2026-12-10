const PORT = process.argv[2] || '9334';
const NAV = process.argv[3] || 'http://127.0.0.1:8899/index.html';
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl) || list.find(t => t.webSocketDebuggerUrl);
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map(); const errs = [];
ws.addEventListener('message', ev => {
  const m = JSON.parse(ev.data);
  if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); }
  else if (m.method === 'Runtime.exceptionThrown') errs.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
});
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function evalJS(expr) { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return { error: r.result.exceptionDetails.exception?.description || r.result.exceptionDetails.text }; return r.result?.result?.value; }
const w = ms => new Promise(r => setTimeout(r, ms));

await send('Runtime.enable'); await send('Page.enable');
await evalJS("localStorage.removeItem('yj_ui_lang')");
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 50; i++) { if (await evalJS("document.body.classList.contains('ready')")) break; await w(300); }
await w(500);

const out = await evalJS(`(async()=>{
  const w=ms=>new Promise(r=>setTimeout(r,ms));
  const R={};
  window.__urls=[]; const of=window.fetch;
  window.fetch=function(u,o){window.__urls.push(String(u));return of.apply(this,arguments)};
  const home=()=>document.querySelector('#page-home');

  // ---- 1. 热播筛选（首页 TV 模式）----
  R.mode=document.querySelector('#app').classList.contains('tv')?'tv':'mobile';
  R.homeBar=!!home().querySelector('.board-filter-bar');
  R.filterBtn=home().querySelector('.board-open-filter')?.textContent.trim();
  home().querySelector('.board-open-filter').click(); await w(200);
  R.overlayOn=document.querySelector('#board-filter-overlay').classList.contains('on');
  let p=document.querySelector('#board-filter-panel');
  R.hotGroups=[...p.querySelectorAll('.fd-sub')].map(x=>x.textContent.trim());
  R.hotLangOpts=[...p.querySelectorAll('[data-bfk="region"]')].map(b=>b.textContent.trim());
  R.hotScoreOpts=[...p.querySelectorAll('[data-bfk="minScore"]')].map(b=>b.textContent.trim());
  R.hotSortOpts=[...p.querySelectorAll('[data-bfk="sort"]')].map(b=>b.textContent.trim());
  R.applyText=p.querySelector('#board-fd-apply')?.textContent.trim();
  const ko=[...p.querySelectorAll('[data-bfk="region"]')].find(b=>b.dataset.bfv==='ko');
  ko.click(); await w(150);
  R.regionDraftKoOn=ko.classList.contains('on');
  const score8=[...p.querySelectorAll('[data-bfk="minScore"]')].find(b=>b.dataset.bfv==='8');
  if(score8){score8.click(); await w(150);}
  R.scoreDraft8On=score8?.classList.contains('on');
  R.chipsDraft=home().querySelector('.board-active-chips')?.textContent.trim();
  R.gridUnchangedWhileDraft=home().querySelectorAll('#board-grid .card').length;
  await w(350);
  R.previewCount=p.querySelector('#board-fd-count')?.textContent.trim();
  p.querySelector('#board-fd-apply').click(); await w(700);
  R.overlayOff=!document.querySelector('#board-filter-overlay').classList.contains('on');
  R.chipsAfter=home().querySelector('.board-active-chips')?.textContent.trim();
  R.barCount=home().querySelector('.board-bar-count')?.textContent.trim();
  R.hotUrls=[...new Set(window.__urls.filter(u=>u.includes('/v1/hot')).map(u=>{const q=new URL(u).searchParams;return q.get('region')+'|'+q.get('minScore')+'|'+q.get('sort')}))];

  // ---- 2. chips × 即时清除 ----
  const xchip=home().querySelector('.board-active-chips [data-bclear]');
  if(xchip){xchip.click(); await w(600); R.afterClearChips=home().querySelector('.board-active-chips')?.textContent.trim();}

  // ---- 3. 榜单页 ----
  home().querySelector('#board-more').click(); await w(500);
  document.querySelector('[data-board-tab="chart_movie"]').click(); await w(600);
  R.onBoardPage=document.querySelector('#page-board').classList.contains('on');
  const board=document.querySelector('#page-board');
  R.chartBar=!!board.querySelector('.board-filter-bar');
  R.chartBarCount=board.querySelector('.board-bar-count')?.textContent.trim();
  board.querySelector('.board-open-filter').click(); await w(200);
  p=document.querySelector('#board-filter-panel');
  R.chartGroups=[...p.querySelectorAll('.fd-sub')].map(x=>x.textContent.trim());
  R.chartSortOpts=[...p.querySelectorAll('[data-bfk="sort"]')].map(b=>b.textContent.trim());
  R.chartSortDefaultOn=p.querySelector('[data-bfk="sort"][data-bfv="default"]')?.classList.contains('on');
  const db=[...p.querySelectorAll('[data-bfk="chart"]')].find(b=>b.dataset.bfv==='douban_top250');
  if(db){db.click(); await w(120);}
  R.dbOn=db?.classList.contains('on');
  const rating=[...p.querySelectorAll('[data-bfk="sort"]')].find(b=>b.dataset.bfv==='rating');
  if(rating){rating.click(); await w(250);}
  R.ratingOn=rating?.classList.contains('on');
  await w(350);
  R.chartPreviewCount=p.querySelector('#board-fd-count')?.textContent.trim();
  p.querySelector('#board-fd-apply').click(); await w(800);
  R.chartChips=board.querySelector('.board-active-chips')?.textContent.trim();
  R.chartBarCountAfter=board.querySelector('.board-bar-count')?.textContent.trim();
  R.chartUrls=[...new Set(window.__urls.filter(u=>u.includes('/v1/charts')).map(u=>{const q=new URL(u).searchParams;return q.get('key')+'|'+q.get('sort')}))];
  R.chartCards=board.querySelectorAll('#board-grid .card').length;
  return R;
})()`);
console.log('BOARD FILTER CHECK:', JSON.stringify(out, null, 2));
console.log('EXCEPTIONS:', JSON.stringify(errs));
ws.close();
