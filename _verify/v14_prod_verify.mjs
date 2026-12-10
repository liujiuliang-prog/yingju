// v1.4 生产环境实测：趋势栏目 + 主页纯推荐 + 详情复制/版权平台
const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
for (const t of list) { if (t.type === 'page' && /yingju-web/.test(t.url)) await fetch('http://127.0.0.1:9333/json/close/' + t.id); }
const np = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(np.webSocketDebuggerUrl);
let id = 0; const pm = new Map(); const errs = [];
ws.addEventListener('message', e => { const m = JSON.parse(e.data);
  if (m.id && pm.has(m.id)) { pm.get(m.id)(m); pm.delete(m.id); }
  if (m.method === 'Runtime.exceptionThrown') errs.push(m.params.exceptionDetails.text); });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (m, p = {}) => new Promise(res => { const n = ++id; pm.set(n, res); ws.send(JSON.stringify({ id: n, method: m, params: p })); });
const ev = async x => { const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true });
  if (r.result?.exceptionDetails) return 'ERR:' + (r.result.exceptionDetails.exception?.description || r.result.exceptionDetails.text);
  return r.result?.result?.value; };
const w = ms => new Promise(r => setTimeout(r, ms));
const wait = async (e, n = 90) => { for (let i = 0; i < n; i++) { if (await ev(e)) return true; await w(300); } return false; };
await send('Runtime.enable'); await send('Page.enable');
let pass = 0, fail = 0; const ck = (n, ok, i) => { ok ? pass++ : fail++; console.log((ok?'PASS ':'FAIL ')+n, i!==undefined?JSON.stringify(i):''); };

await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: 'https://yingju-web.pages.dev/index.html?lang=zh&v=' + Date.now() });
await wait("document.body.classList.contains('ready')");
await wait("document.querySelectorAll('#page-home .card').length>0", 120);

const nav = JSON.parse(await ev(`JSON.stringify({navs:[...document.querySelectorAll('.nav-main .nav-item[data-nav]')].map(x=>x.dataset.nav),cards:document.querySelectorAll('#page-home .card').length})`));
console.log('PROD_NAV', JSON.stringify(nav));
ck('生产侧栏含趋势', nav.navs.includes('trend'), nav.navs);
ck('生产主页有推荐', nav.cards>0, nav.cards);

// 点趋势
await ev(`document.querySelector('.nav-item[data-nav="trend"]').click()`);
await wait("document.querySelectorAll('#board-grid .card').length>0", 120);
const tr = JSON.parse(await ev(`JSON.stringify({page:document.querySelector('.page.on')?.id,title:document.querySelector('#top-title')?.textContent,cards:document.querySelectorAll('#board-grid .card').length})`));
console.log('PROD_TREND', JSON.stringify(tr));
ck('生产趋势页有内容', tr.page==='page-board'&&tr.cards>0, tr);

// 回主页开详情
await ev(`document.querySelector('.nav-item[data-nav="home"]').click()`);
await wait("document.querySelectorAll('#taste-grid .card').length>0", 120);
await ev(`document.querySelector('#page-home .card')?.click()`);
await wait("!!document.querySelector('#detail-box h2')?.textContent");
await w(2500);
const det = JSON.parse(await ev(`JSON.stringify({copy:!!document.querySelector('#detail-box [data-copy-search]'),watch:document.querySelectorAll('#detail-box #watch-options .action-btn.watch').length,watchLabels:[...document.querySelectorAll('#detail-box #watch-options .action-btn.watch')].map(b=>b.textContent.trim())})`));
console.log('PROD_DETAIL', JSON.stringify(det));
ck('生产详情有复制按钮', det.copy===true);
ck('生产详情有版权平台', det.watch>0, det.watchLabels);

ck('无 JS 异常', errs.length===0, errs.slice(0,3));
console.log('RESULT', pass+'/'+(pass+fail), fail===0?'ALL_PASS':'HAS_FAIL');
ws.close(); process.exit(fail===0?0:1);
