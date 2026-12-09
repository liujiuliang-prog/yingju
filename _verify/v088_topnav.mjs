// v0.8.8 验证：竖版主导航移到顶部，抽屉从主导航下方展开；横版不受影响
const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
for (const t of list) { if (t.type === 'page' && /8900/.test(t.url)) await fetch('http://127.0.0.1:9333/json/close/' + t.id); }
const np = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(np.webSocketDebuggerUrl);
let id = 0; const pm = new Map();
ws.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id && pm.has(m.id)) { pm.get(m.id)(m); pm.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (m, p = {}) => new Promise(res => { const n = ++id; pm.set(n, res); ws.send(JSON.stringify({ id: n, method: m, params: p })); });
const ev = async x => { const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return 'ERR:' + (r.result.exceptionDetails.exception?.description || ''); return r.result?.result?.value; };
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');
let pass = 0, fail = 0;
const ck = (name, ok, info) => { (ok ? pass++ : fail++); console.log((ok ? 'PASS ' : 'FAIL ') + name, info !== undefined ? JSON.stringify(info) : ''); };
async function load(mode, ww, hh) {
  await send('Emulation.setDeviceMetricsOverride', { width: ww, height: hh, deviceScaleFactor: 1, mobile: mode === 'mobile' });
  await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?mode=' + mode + '&v=' + Date.now() });
  for (let i = 0; i < 60; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(200); }
  await w(600);
}

// 竖版：主导航在顶栏正下方，底部无导航
await load('mobile', 390, 844);
let r = JSON.parse(await ev(`JSON.stringify({
  topbar:document.querySelector('.topbar')?.getBoundingClientRect().toJSON(),
  nav:document.querySelector('#bottom-tabs')?.getBoundingClientRect().toJSON(),
  navDisplay:getComputedStyle(document.querySelector('#bottom-tabs')).display,
  main:document.querySelector('#main')?.getBoundingClientRect().toJSON(),
  navBtns:[...document.querySelectorAll('#bottom-tabs button')].map(b=>({nav:b.dataset.nav,txt:b.textContent.trim(),top:Math.round(b.getBoundingClientRect().top)}))
})`));
ck('竖版主导航可见且在顶部', r.navDisplay === 'grid' && r.nav.top === 56 && r.nav.bottom === 108, { nav: r.nav && [r.nav.top, r.nav.bottom], display: r.navDisplay });
ck('主导航四项齐全且同行', r.navBtns.length === 4 && r.navBtns.every(b => b.top === r.navBtns[0].top) && r.navBtns.map(b => b.nav).join(',') === 'home,discover,library,settings', r.navBtns);
ck('内容区从主导航下方开始', r.main.top >= 108, { mainTop: r.main.top });
ck('底部无导航残留', await ev(`document.querySelectorAll('#bottom-tabs').length`) === 1 && await ev(`document.querySelector('#bottom-tabs').getBoundingClientRect().top`) === 56, true);

// 点☰：抽屉紧贴主导航下沿展开
await ev(`document.querySelector('#mobile-catalog')?.click()`); await w(500);
r = JSON.parse(await ev(`JSON.stringify({
  on:document.querySelector('#mobile-menu-overlay')?.classList.contains('on'),
  sheet:document.querySelector('.mobile-menu-sheet')?.getBoundingClientRect().toJSON(),
  navBottom:document.querySelector('#bottom-tabs')?.getBoundingClientRect().bottom,
  nodes:[...document.querySelectorAll('#mobile-menu-tree [data-mpath]')].map(b=>b.dataset.mpath)
})`));
ck('抽屉打开且紧贴主导航下沿', r.on === true && Math.abs(r.sheet.top - r.navBottom) < 2, { sheetTop: r.sheet.top, navBottom: r.navBottom });
ck('抽屉菜单树有内容', r.nodes.length >= 3, r.nodes);

// 逐级展开：点父级后子菜单仍在抽屉内
await ev(`(function(){var b=document.querySelector('#mobile-menu-tree [data-mpath="movie"]')||document.querySelector('#mobile-menu-tree [data-mpath^="chart"]');if(b)b.click();})()`); await w(350);
r = JSON.parse(await ev(`JSON.stringify({
  expanded:[...document.querySelectorAll('#mobile-menu-tree [aria-expanded="true"]')].map(b=>b.dataset.mpath),
  sheetTop:document.querySelector('.mobile-menu-sheet')?.getBoundingClientRect().top,
  bodyScrollable:(function(){var e=document.querySelector('.mm-body');return e&&e.scrollHeight>=e.clientHeight})()
})`));
ck('逐级展开仍在抽屉内且起点不变', r.sheetTop === 108 && r.expanded.length >= 1, r);

// 返回键关闭抽屉
await send('Input.dispatchKeyEvent',{type:'keyDown',key:'Escape',code:'Escape',windowsVirtualKeyCode:27,nativeVirtualKeyCode:27}); await send('Input.dispatchKeyEvent',{type:'keyUp',key:'Escape',code:'Escape',windowsVirtualKeyCode:27,nativeVirtualKeyCode:27}); await w(300);
r = JSON.parse(await ev(`JSON.stringify({on:document.querySelector('#mobile-menu-overlay')?.classList.contains('on')})`));
ck('返回键可关闭抽屉', r.on === false, r);

// 点主导航切换页面
await ev(`document.querySelector('#bottom-tabs [data-nav="discover"]')?.click()`); await w(1200);
r = JSON.parse(await ev(`JSON.stringify({
  active:document.querySelector('#bottom-tabs button.on')?.dataset.nav,
  title:document.querySelector('#top-title')?.textContent,
  page:[...document.querySelectorAll('.page.on')].map(p=>p.id)
})`));
ck('点顶部主导航可切换到发现页', r.active === 'discover' && r.page.includes('page-discover'), r);

// 切到发现后再开抽屉：起点仍是 108
await ev(`document.querySelector('#mobile-catalog')?.click()`); await w(400);
r = JSON.parse(await ev(`JSON.stringify({top:document.querySelector('.mobile-menu-sheet')?.getBoundingClientRect().top,crumb:document.querySelector('#mm-crumb')?.textContent.trim()})`));
ck('发现页抽屉仍从主导航下方展开', r.top === 108, r);
await ev(`document.querySelector('#mm-close')?.click()`); await w(250);

// 横版不受影响：无底部/顶部导航，左栏仍在
await load('tv', 1440, 900);
r = JSON.parse(await ev(`JSON.stringify({
  navDisplay:getComputedStyle(document.querySelector('#bottom-tabs')).display,
  sidebarDisplay:getComputedStyle(document.querySelector('.sidebar')).display,
  sidebarLeft:document.querySelector('.sidebar')?.getBoundingClientRect().left,
  topbarH:document.querySelector('.topbar')?.getBoundingClientRect().height
})`));
ck('横版主导航隐藏、左栏保留', r.navDisplay === 'none' && r.sidebarDisplay !== 'none' && r.sidebarLeft === 0 && r.topbarH === 64, r);

console.log('\nRESULT ' + pass + '/' + (pass + fail));
process.exit(fail ? 1 : 0);
