// v0.9.2 竖版：底部一级导航 + 顶栏常驻搜索 + ☰ 快捷工具 + 页面内 Tabs + 85% 底部筛选抽屉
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

await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?mode=mobile&v=' + Date.now() });
for (let i = 0; i < 80; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(200); }
await w(800);

// 1. 底部一级导航 + 顶栏常驻搜索
const nav = JSON.parse(await ev(`JSON.stringify((()=>{
  const b=document.querySelector('#bottom-tabs').getBoundingClientRect();
  const q=document.querySelector('#q-top').getBoundingClientRect();
  return {bodyMobile:document.body.classList.contains('mobile'),bt:b.top,bottom:b.bottom,h:b.height,qt:q.top,qw:q.width,qvis:getComputedStyle(document.querySelector('.top-search')).display};
})())`));
console.log('NAV', JSON.stringify(nav));
ck('竖版模式生效', nav.bodyMobile === true);
ck('一级导航固定在底部', Math.abs(nav.bottom - 844) < 3 && nav.bt > 760, nav);
ck('顶栏搜索框任何页面可见', nav.qvis !== 'none' && nav.qt < 60 && nav.qw > 100, nav);

// 2. 主页二级 Tabs
const ht = JSON.parse(await ev(`JSON.stringify({
  n:document.querySelectorAll('#mobile-home-tabs button').length,
  labels:[...document.querySelectorAll('#mobile-home-tabs button')].map(x=>x.textContent),
  active:document.querySelector('#mobile-home-tabs button.on')?.textContent
})`));
console.log('HOME_TABS', JSON.stringify(ht));
ck('主页二级 Tabs 四项', ht.n === 4 && ht.active === '推荐', ht);
await ev(`document.querySelectorAll('#mobile-home-tabs button')[1].click()`);
await w(700);
ck('点「电影」页内切换', (await ev(`!!document.querySelector('[data-rail="rank_movie"]')`)) === true);

// 3. ☰ 快捷工具（不是底栏子菜单）
await ev(`document.querySelector('#mobile-catalog').click()`);
await w(200);
const qt = JSON.parse(await ev(`JSON.stringify({
  on:document.querySelector('#quick-tools').classList.contains('on'),
  tools:document.querySelectorAll('#quick-tools [data-qt]').length,
  menu:document.querySelector('#mobile-menu-overlay').classList.contains('on'),
  navBottom:Math.round(document.querySelector('#bottom-tabs').getBoundingClientRect().bottom)
})`));
console.log('QUICK', JSON.stringify(qt));
ck('☰ 打开全局快捷工具', qt.on === true && qt.tools === 6, qt);
ck('☰ 不展开底栏栏目抽屉', qt.menu === false && qt.navBottom > 840, qt);
await ev(`document.querySelector('[data-qt="compact"]').click()`);
await w(200);
ck('工具项生效并自动收起', (await ev(`document.body.classList.contains('compact') && !document.querySelector('#quick-tools').classList.contains('on')`)) === true);

// 4. 发现页状态栏 + 底部筛选抽屉
await ev(`document.querySelector('#bottom-tabs [data-nav="discover"]').click()`);
await w(900);
const ds = JSON.parse(await ev(`JSON.stringify((()=>{const r=document.querySelector('#discover-side').getBoundingClientRect();return {top:r.top,visible:r.height>30};})())`));
ck('发现页状态栏吸顶', ds.visible && Math.abs(ds.top - 56) < 3, ds);
await ev(`document.querySelector('#open-filter').click()`);
await w(500);
const fd = JSON.parse(await ev(`JSON.stringify((()=>{
  const d=document.querySelector('#filter-drawer'), r=d.getBoundingClientRect();
  return {on:d.classList.contains('on'),bottom:Math.round(r.bottom),h:Math.round(r.height),
    groups:[...d.querySelectorAll('.acc-group')].map(x=>x.dataset.acc),
    foot:!!d.querySelector('#fd-apply')};
})())`));
console.log('FILTER', JSON.stringify(fd));
ck('筛选抽屉从底部弹出且约 85%', fd.on && Math.abs(fd.bottom - 844) < 3 && fd.h > 650 && fd.h < 760, fd);
ck('筛选分组顺序正确', JSON.stringify(fd.groups) === JSON.stringify(['type','regions','langTags','genres','year','sort']), fd.groups);
ck('底部固定查看结果按钮', fd.foot === true);
await ev(`document.querySelector('#filter-overlay').click()`);
await w(300);

// 5. 库页横向 Tabs
await ev(`document.querySelector('#bottom-tabs [data-nav="library"]').click()`);
await w(500);
const lb = JSON.parse(await ev(`JSON.stringify({n:document.querySelectorAll('#page-library .library-tabs button').length,top:Math.round(document.querySelector('#page-library .library-tabs').getBoundingClientRect().top)})`));
ck('库页二级 Tabs 吸顶', lb.n === 4 && lb.top < 120, lb);
await ev(`document.querySelectorAll('#page-library .library-tabs button')[2].click()`);
await w(300);
ck('库页 Tab 可切换', (await ev(`document.querySelectorAll('#page-library .library-tabs button')[2].classList.contains('on')`)) === true);

// 6. 我的页
await ev(`document.querySelector('#bottom-tabs [data-nav="settings"]').click()`);
await w(400);
ck('底部导航可切换我的', (await ev(`document.querySelector('#page-settings').classList.contains('on') && document.querySelector('#bottom-tabs [data-nav="settings"]').classList.contains('on')`)) === true);

ck('无 JS 运行时异常', errors.length === 0, errors.slice(0, 3));
console.log('\nRESULT ' + pass + '/' + (pass + fail));
process.exit(fail ? 1 : 0);
