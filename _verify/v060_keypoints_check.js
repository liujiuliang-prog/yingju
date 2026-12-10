/* v0.6.0 / v0.6.1 关键修改核对：网站与 APP 共用同一份前端 */
const http = require('http');
const BASE = 'http://127.0.0.1:9336';
const url = process.env.TEST_URL || 'https://yingju-web.pages.dev/index.html?lang=zh&v=v06key';
const get = p => new Promise((r, j) => http.get(BASE + p, x => {
  let d = ''; x.on('data', c => d += c); x.on('end', () => r(JSON.parse(d)));
}).on('error', j));
const sleep = ms => new Promise(r => setTimeout(r, ms));
let pass = 0, fail = 0;
const check = (n, ok, d) => ok ? (pass++, console.log('PASS', n)) : (fail++, console.log('FAIL', n, JSON.stringify(d || {})));

(async () => {
  const tabs = await get('/json/list');
  const t = tabs.find(x => x.type === 'page');
  const ws = new WebSocket(t.webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r);
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async e => (await send('Runtime.evaluate', { expression: e, returnByValue: true })).result?.result?.value;
  await send('Page.enable'); await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url });
  for (let i = 0; i < 40; i++) { await sleep(300); if (await ev(`document.body.classList.contains('tv')||document.body.classList.contains('mobile')`)) break; }

  await ev(`document.querySelector('[data-nav-root="home"]').click();true`); await sleep(1200);
  const rec = await ev(`({recCards:document.querySelectorAll('#taste-rail .card').length,recAdventure:document.querySelectorAll('#taste-rail .card.rec-adventure').length})`);
  await ev(`document.querySelector('[data-nav-root="discover"]').click();true`); await sleep(900);
  const snap = await ev(`({
    sideWidth: getComputedStyle(document.querySelector('.app.tv')).gridTemplateColumns.split(' ')[0],
    homeCols: getComputedStyle(document.querySelector('#home-view')).gridTemplateColumns,
    homeBtns: document.querySelectorAll('#home-view button').length,
    accGroups: document.querySelectorAll('#discover-side .acc-group').length,
    langPills: document.querySelectorAll('#discover-side [data-fk="langTags"]').length,
    regionPills: document.querySelectorAll('#discover-side [data-fk="regions"]').length,
    langWrap: getComputedStyle(document.querySelector('.acc-row')).flexWrap,
    hasInfo: !!document.querySelector('#discover-side .acc-info')
  })`);
  Object.assign(snap, rec);
  console.log('snapshot:', JSON.stringify(snap));
  check('横版侧栏 300px', snap.sideWidth === '300px', snap);
  check('首页大类纵向单列', !/\s/.test(snap.homeCols) && snap.homeBtns === 6, snap);
  check('发现页 6 组 Accordion', snap.accGroups === 6, snap);
  check('地区 6 组', snap.regionPills === 6, snap);
  check('语言 10 项', snap.langPills === 10, snap);
  check('语言胶囊自动换行', snap.langWrap === 'wrap', snap);
  check('交叉筛选提示 (i)', snap.hasInfo, snap);

  await send('Emulation.clearDeviceMetricsOverride');
  ws.close();
  console.log(`\n通过 ${pass} / ${pass + fail}`);
  process.exit(fail ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
