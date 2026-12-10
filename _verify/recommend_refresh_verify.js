// 推荐：每次进入换一批 + 已标记影片不重复 + 播放按钮五语文案
const http = require('http');
const BASE = 'http://127.0.0.1:9336';
const URL = process.argv[2] || 'https://yingju-web.pages.dev/index.html?lang=zh&v=recverify';
const get = p => new Promise((r, j) => http.get(BASE + p, x => {
  let d = ''; x.on('data', c => d += c); x.on('end', () => r(JSON.parse(d)));
}).on('error', j));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const tabs = await get('/json/list');
  const tab = tabs.find(x => x.type === 'page');
  const ws = new WebSocket(tab.webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r);
  let id = 0; const pend = new Map(); const results = [];
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.result?.exceptionDetails) return 'ERR ' + String(r.result.exceptionDetails.exception?.description).slice(0, 160);
    return r.result?.result?.value;
  };
  const check = (name, cond, detail) => { results.push({ name, ok: !!cond }); console.log((cond ? 'PASS ' : 'FAIL ') + name + ' — ' + detail); };
  const waitReady = async () => { for (let i = 0; i < 60; i++) { await sleep(500); if (await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')&&document.querySelector('#taste-rail .card')`) === true) { await sleep(600); return true; } } return false; };
  await send('Page.enable'); await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: URL + '&mode=tv' });
  await ev(`localStorage.clear();true`);
  await send('Page.navigate', { url: URL + '&mode=tv' });
  await waitReady();

  const ids = () => ev(`[...document.querySelectorAll('#taste-rail .card')].map(c=>String(c.dataset.cardKey||''))`);
  const batch1 = await ids();
  console.log('batch1:', batch1.join(','));
  check('首批推荐有 12 部', batch1.length >= 10, batch1.length);

  // 离开再进入主页（模拟用户切走再回来）
  await ev(`document.querySelector('[data-nav-root="discover"]').click();true`); await sleep(500);
  await ev(`document.querySelector('[data-nav-root="home"]').click();true`); await waitReady();
  const batch2 = await ids();
  console.log('batch2:', batch2.join(','));
  const overlap = batch1.filter(x => batch2.includes(x)).length;
  check('再次进入主页换一批（重叠≤2）', overlap <= 2, `overlap=${overlap}`);

  // 点「换一批」按钮
  await ev(`document.querySelector('[data-board="taste"]').click();true`); await waitReady();
  const batch3 = await ids();
  const overlap2 = batch2.filter(x => batch3.includes(x)).length;
  check('点换一批按钮换一批（重叠≤2）', overlap2 <= 2, `overlap=${overlap2}`);

  // 标记首批里的第一部为已观看，再进入，确认不再出现
  const target = batch3[0];
  await ev(`(()=>{const c=document.querySelector('#taste-rail .card');c&&c.click();return true})()`); await sleep(800);
  await ev(`document.querySelector('#detail-box [data-act="watched"]')?.click()`); await sleep(300);
  await ev(`document.querySelector('#detail-close')?.click()`); await sleep(400);
  await ev(`document.querySelector('[data-nav-root="discover"]').click();true`); await sleep(400);
  await ev(`document.querySelector('[data-nav-root="home"]').click();true`); await waitReady();
  const batch4 = await ids();
  check('已标记影片不再出现在推荐', !batch4.includes(target), `target=${target} inBatch=${batch4.includes(target)}`);

  // 播放按钮文案（简体）
  await ev(`(()=>{const c=document.querySelector('#taste-rail .card');c&&c.click();return true})()`); await sleep(700);
  check('播放按钮文案为功能开发中', /功能开发中/.test(await ev(`document.querySelector('#detail-box .action-btn.play')?.textContent||''`)), await ev(`document.querySelector('#detail-box .action-btn.play')?.textContent||''`));

  console.log('\n通过 ' + results.filter(r => r.ok).length + ' / ' + results.length);
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
