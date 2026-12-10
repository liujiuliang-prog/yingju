// v1.4 架构重改：主页=纯推荐流；趋势一级栏目=热播+榜单（横版侧栏 + 竖版底栏）
const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
for (const t of list) { if (t.type === 'page' && /8900/.test(t.url)) await fetch('http://127.0.0.1:9333/json/close/' + t.id); }
const np = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(np.webSocketDebuggerUrl);
let id = 0; const pm = new Map(); const errors = [];
ws.addEventListener('message', e => {
  const m = JSON.parse(e.data);
  if (m.id && pm.has(m.id)) { pm.get(m.id)(m); pm.delete(m.id); }
  if (m.method === 'Runtime.exceptionThrown') errors.push(m.params.exceptionDetails.text);
});
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (method, params = {}) => new Promise(res => { const n = ++id; pm.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); });
const ev = async x => {
  const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true });
  if (r.result?.exceptionDetails) return 'ERR:' + (r.result.exceptionDetails.exception?.description || r.result.exceptionDetails.text);
  return r.result?.result?.value;
};
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');
let pass = 0, fail = 0;
const ck = (n, ok, i) => { ok ? pass++ : fail++; console.log((ok ? 'PASS ' : 'FAIL ') + n, i !== undefined ? JSON.stringify(i) : ''); };

// ---------- 横版 ----------
await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?v=' + Date.now() });
for (let i = 0; i < 100; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(200); }
for (let i = 0; i < 50; i++) { if ((await ev("document.querySelectorAll('#taste-grid .card').length")) >= 8) break; await w(300); }
await w(300);

// 1. 侧栏有「趋势」一级栏目，位于主页之后
const side = JSON.parse(await ev(`JSON.stringify((()=>{
  const navs=[...document.querySelectorAll('.nav-main .nav-item[data-nav]')].map(x=>x.dataset.nav);
  return {navs, trendIdx:navs.indexOf('trend'), homeIdx:navs.indexOf('home')};
})())`));
console.log('SIDE_NAV', JSON.stringify(side));
ck('侧栏含趋势一级栏目', side.navs.includes('trend'), side.navs);
ck('趋势位于主页之后', side.trendIdx === side.homeIdx + 1, side);

// 2. 主页纯推荐：home-tree 不含热播/榜单节点
const homeTree = JSON.parse(await ev(`JSON.stringify((()=>{
  const t=document.querySelector('#home-tree');
  const labels=t?[...t.querySelectorAll('[data-mpath]')].map(x=>x.textContent.trim()):[];
  return {labels, hasHot:labels.some(x=>/热播|榜单/.test(x))};
})())`));
console.log('HOME_TREE', JSON.stringify(homeTree));
ck('主页菜单不再有热播/榜单', homeTree.hasHot === false, homeTree.labels);

// 3. 点趋势 → 进入 board 页，展开趋势树，含热播/榜单
await ev(`document.querySelector('.nav-item[data-nav="trend"]').click()`);
for(let i=0;i<40;i++){if((await ev("document.querySelectorAll('#board-grid .card').length"))>0)break;await w(300);}
await w(300);
const trend = JSON.parse(await ev(`JSON.stringify((()=>{
  const t=document.querySelector('#trend-tree');
  const labels=t?[...t.querySelectorAll('[data-mpath]')].map(x=>x.textContent.trim()):[];
  return {pageOn:document.querySelector('.page.on')?.id, treeOpen:!!t&&!t.closest('.nav-sub').classList.contains('hidden'),
    labels, hasHot:labels.some(x=>/热播/.test(x)), hasChart:labels.some(x=>/榜单/.test(x)),
    cards:document.querySelectorAll('#board-grid .card').length,
    title:document.querySelector('#top-title')?.textContent};
})())`));
console.log('TREND', JSON.stringify(trend));
ck('趋势打开 board 页', trend.pageOn === 'page-board', trend.pageOn);
ck('趋势标题=趋势', trend.title === '趋势', trend.title);
ck('趋势树含热播+榜单', trend.hasHot && trend.hasChart, trend.labels);
ck('趋势页有榜单内容', trend.cards > 0, trend.cards);

// 4. 趋势树点「热播电影」→ boardTab 切换
await ev(`(()=>{const b=[...document.querySelectorAll('#trend-tree [data-mpath]')].find(x=>x.textContent.trim()==='热播电影');if(b)b.click();return !!b;})()`);
for(let i=0;i<40;i++){if((await ev("document.querySelectorAll('#board-grid .card').length"))>0)break;await w(300);}
await w(300);
const hot = JSON.parse(await ev(`JSON.stringify({title:document.querySelector('#page-board h1')?.textContent,cards:document.querySelectorAll('#board-grid .card').length})`));
console.log('TREND_HOT', JSON.stringify(hot));
ck('趋势切热播电影生效', /热播/.test(hot.title||'') && hot.cards > 0, hot);

// ---------- 竖版 ----------
await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?mode=mobile&v=' + Date.now() });
for (let i = 0; i < 100; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(200); }
await w(1200);

// 5. 底栏 5 项含趋势
const mob = JSON.parse(await ev(`JSON.stringify((()=>{
  const b=[...document.querySelectorAll('#bottom-tabs button')];
  return {n:b.length, labels:b.map(x=>x.textContent.trim()), cols:getComputedStyle(document.querySelector('#bottom-tabs')).gridTemplateColumns};
})())`));
console.log('MOBILE_TABS', JSON.stringify(mob));
ck('底栏 5 项', mob.n === 5, mob);
ck('底栏含趋势', mob.labels.some(x=>/趋势/.test(x)), mob.labels);

// 6. 竖版主页纯推荐：无热播/榜单横滑行
const mhome = JSON.parse(await ev(`JSON.stringify((()=>{
  const rails=[...document.querySelectorAll('#mobile-rows [data-rail]')].map(x=>x.dataset.rail);
  return {rails, tabs:[...document.querySelectorAll('#mobile-home-tabs button')].map(x=>x.textContent.trim())};
})())`));
console.log('MOBILE_HOME', JSON.stringify(mhome));
ck('主页无热播/榜单横滑行', !mhome.rails.some(r=>/hot|rank|top250/i.test(r)), mhome.rails);

// 7. 竖版点趋势底栏 → board 页
await ev(`document.querySelector('#bottom-tabs [data-nav="trend"]').click()`);
for(let i=0;i<40;i++){if((await ev("document.querySelectorAll('#board-grid .card').length"))>0)break;await w(300);}
await w(300);
const mtrend = JSON.parse(await ev(`JSON.stringify({pageOn:document.querySelector('.page.on')?.id,cards:document.querySelectorAll('#board-grid .card').length,title:document.querySelector('#top-title')?.textContent})`));
console.log('MOBILE_TREND', JSON.stringify(mtrend));
ck('竖版趋势打开 board 页', mtrend.pageOn === 'page-board', mtrend);
ck('竖版趋势有内容', mtrend.cards > 0, mtrend.cards);

ck('无 JS 异常', errors.length === 0, errors.slice(0, 3));
console.log('RESULT', pass + '/' + (pass + fail), fail === 0 ? 'ALL_PASS' : 'HAS_FAIL');
ws.close();
process.exit(fail === 0 ? 0 : 1);
