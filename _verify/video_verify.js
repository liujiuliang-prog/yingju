const http = require('http');
const BASE = 'http://127.0.0.1:9335';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  let targets = [];
  for (let i = 0; i < 50; i++) {
    try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {}
    await sleep(300);
  }
  const page = targets.find(t => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let id = 0; const pend = new Map(); const errs = [];
  ws.onmessage = e => {
    const m = JSON.parse(e.data);
    if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); }
    if (m.method === 'Runtime.exceptionThrown') errs.push('EXC ' + String((m.params.exceptionDetails.exception || {}).description).slice(0, 200));
  };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.result && r.result.exceptionDetails) return 'ERR ' + String((r.result.exceptionDetails.exception || {}).description).slice(0, 200);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const waitFor = async (sel, ms = 25000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ev(`!!document.querySelector(${JSON.stringify(sel)})`)) return true;
      await sleep(400);
    }
    return false;
  };
  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: 'https://yingju-web.pages.dev/?mode=tv' });
  await waitFor('#taste-rail .card, #board-grid .card', 40000);

  // 搜索《隐入尘烟》（B 站快照里有影评）
  await ev(`document.querySelector('[data-nav="search"]')?.click()`);
  await waitFor('#q-page,#q-top', 8000);
  await ev(`['#q-page','#q-top'].forEach(function(s){var e=document.querySelector(s);if(e)e.value='隐入尘烟';});true`);
  await ev(`document.querySelector('#q-page-go,#q-top-go')?.click()`);
  const found = await waitFor('#search-result .card', 25000);
  console.log('搜索结果卡片:', found ? 'OK' : 'FAIL');
  await ev(`document.querySelector('#search-result .card')?.click()`);
  await waitFor('#detail-box #video-grid', 12000);

  // 等影评或兜底文案出现（接口慢，最多再等 25s）
  for (let i = 0; i < 60; i++) {
    if (await ev(`!!document.querySelector('#review-grid .vcard, #review-grid [style*="grid-column"]')`)) break;
    await sleep(500);
  }
  const info = JSON.parse(await ev(`JSON.stringify({
    title: document.querySelector('#detail-box h1,#detail-box h2')?.textContent||'',
    sub: [...document.querySelectorAll('#detail-videos .video-sub b')].map(e=>e.textContent),
    tc: document.querySelector('#trailer-count')?.textContent||'',
    rc: document.querySelector('#review-count')?.textContent||'',
    trailers: document.querySelectorAll('#video-grid .vcard').length,
    reviews: document.querySelectorAll('#review-grid .vcard').length,
    sources: [...document.querySelectorAll('#review-grid .vsrc')].map(e=>e.textContent),
    caps: [...document.querySelectorAll('#review-grid .vcap')].map(e=>e.textContent.slice(0,40)),
    empty: document.querySelector('#review-grid [style*="grid-column"]')?.textContent||''
  })`));
  console.log('详情标题:', info.title);
  console.log('分区标题:', JSON.stringify(info.sub));
  console.log('片花:', info.trailers, info.tc, '| 影评:', info.reviews, info.rc);
  console.log('影评来源:', JSON.stringify(info.sources));
  console.log('影评标题:', JSON.stringify(info.caps));
  console.log('影评判定:', info.reviews > 0 ? 'OK' : 'FAIL ' + info.empty);

  // 点第一张影评卡，确认内嵌播放器出现
  await ev(`document.querySelector('#review-grid .vcard')?.click()`);
  await sleep(900);
  const framed = await ev(`!!document.querySelector('#review-grid iframe')`);
  console.log('点击播放:', framed ? 'OK' : 'FAIL');

  const shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
  require('fs').writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/detail_reviews.png', Buffer.from(shot.result.data, 'base64'));
  console.log('截图已保存 detail_reviews.png');
  console.log('JS 异常:', errs.length ? errs.join('\n') : '无');
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
