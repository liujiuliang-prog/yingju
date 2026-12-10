const http = require('http');
const fs = require('fs');
const BASE = 'http://127.0.0.1:9336';
const URL = 'http://127.0.0.1:9338/index.html?lang=zh';
const get = p => new Promise((r, j) => http.get(BASE + p, x => {
  let d = ''; x.on('data', c => d += c); x.on('end', () => r(JSON.parse(d)));
}).on('error', j));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const tabs = await get('/json/list');
  const tab = tabs.find(x => x.type === 'page');
  const ws = new WebSocket(tab.webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r);
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.result?.exceptionDetails) return 'ERR ' + String(r.result.exceptionDetails.exception?.description).slice(0, 200);
    return r.result?.result?.value;
  };
  const nav = async url => {
    await send('Page.navigate', { url });
    for (let i = 0; i < 60; i++) { await sleep(400); if (await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')`)) break; }
    await sleep(2800);
  };
  const shot = async name => {
    const r = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
    fs.writeFileSync(__dirname + '/' + name, Buffer.from(r.result.data, 'base64'));
    console.log('shot', name);
  };
  await send('Page.enable'); await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: 1500, height: 950, deviceScaleFactor: 1, mobile: false });
  await nav(URL + '&mode=tv');
  await shot('v056_home.png');
  await ev(`document.querySelector('[data-nav-root="discover"]').click();true`);
  await sleep(1800);
  await shot('v056_discover.png');
  console.log('discover default', await ev(`({page:(document.querySelector('.page.on')||{}).id,drawer:!!document.querySelector('#filter-drawer.on'),overlay:!!document.querySelector('#filter-overlay.on'),core:document.querySelectorAll('#discover-core [data-core]').length,chips:document.querySelector('#active-chips').textContent.trim(),count:document.querySelector('#discover-count').textContent.trim(),cards:document.querySelectorAll('#page-discover .card').length})`));
  await ev(`document.querySelector('#open-filter').click();true`);
  await sleep(700);
  await shot('v056_drawer.png');
  console.log('drawer open', await ev(`({drawer:!!document.querySelector('#filter-drawer.on'),overlay:!!document.querySelector('#filter-overlay.on'),panelW:Math.round(document.querySelector('#filter-panel').getBoundingClientRect().width),regionW:Math.round(document.querySelector('#filter-panel [data-fk="regions"]').getBoundingClientRect().width),fs:getComputedStyle(document.querySelector('#filter-panel [data-fk="regions"]')).fontSize,border:getComputedStyle(document.querySelector('#filter-panel [data-fk="regions"]')).borderTopWidth,layers:document.querySelectorAll('#filter-panel .filter-layer').length})`));

  await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
  await nav(URL + '&mode=mobile');
  await ev(`document.querySelector('#bottom-tabs [data-nav="discover"]').click();true`);
  await sleep(1800);
  await shot('v056_mobile.png');
  console.log('mobile default', await ev(`({drawer:!!document.querySelector('#filter-drawer.on'),core:document.querySelectorAll('#discover-core [data-core]').length,barTop:Math.round(document.querySelector('#discover-side').getBoundingClientRect().top),overflow:document.documentElement.scrollWidth-window.innerWidth})`));
  await ev(`document.querySelector('#open-filter').click();true`);
  await sleep(700);
  await shot('v056_mobile_drawer.png');
  console.log('mobile drawer', await ev(`({drawer:!!document.querySelector('#filter-drawer.on'),overlay:!!document.querySelector('#filter-overlay.on'),overflow:document.documentElement.scrollWidth-window.innerWidth})`));
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
