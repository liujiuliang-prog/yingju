// 详情页：标记就地更新不跳顶 + 顶部留白减少 + 返回按钮对齐内容区右侧
const http = require('http');
const BASE = 'http://127.0.0.1:9336';
const URL = process.argv[2] || 'https://yingju-web.pages.dev/index.html?lang=zh&v=detailverify';
const fs = require('fs');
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
  await send('Page.enable'); await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: URL + '&mode=tv' });
  for (let i = 0; i < 60; i++) { await sleep(500); if (await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')`) === true) { await sleep(1200); break; } }
  await ev(`localStorage.clear();true`);
  await send('Page.navigate', { url: URL + '&mode=tv' });
  for (let i = 0; i < 60; i++) { await sleep(500); if (await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')&&document.querySelector('.card')`) === true) { await sleep(1000); break; } }

  // 打开一张卡片详情
  await ev(`document.querySelector('.card')?.click();true`); await sleep(900);
  let s = await ev(`(()=>{const b=document.querySelector('#detail-box'),o=document.querySelector('#detail-overlay'),hero=document.querySelector('.detail-hero'),close=document.querySelector('#detail-close'),body=document.querySelector('.detail-body');return JSON.stringify({open:o?.classList.contains('on'),heroH:getComputedStyle(hero).height,closeRight:getComputedStyle(close).right,closeTop:getComputedStyle(close).top,bodyPad:getComputedStyle(body).paddingLeft,acts:document.querySelectorAll('#detail-box [data-act]').length})})()`);
  console.log('snap:', s);
  let d = JSON.parse(s);
  check('详情浮层已打开', d.open === true, JSON.stringify(d));
  check('顶部 hero 高度已压缩到 150px', d.heroH === '150px', d.heroH);
  check('返回按钮对齐内容区右内边距 28px', d.closeRight === '28px', d.closeRight);
  check('四个标记按钮存在', d.acts === 4, d.acts);

  // 滚动到标记按钮，点「已观看」，断言：位置不变、不回顶、选中态变化
  await ev(`(()=>{const b=document.querySelector('#detail-box [data-act="watched"]');b.scrollIntoView({block:'center'});return true})()`); await sleep(300);
  const before = await ev(`(()=>{const b=document.querySelector('#detail-box [data-act="watched"]'),s=document.querySelector('#detail-scroll');return JSON.stringify({scrollTop:Math.round(s.scrollTop),btnTop:Math.round(b.getBoundingClientRect().top),on:b.classList.contains('on')})})()`);
  await ev(`document.querySelector('#detail-box [data-act="watched"]')?.click()`); await sleep(400);
  const after = await ev(`(()=>{const b=document.querySelector('#detail-box [data-act="watched"]'),s=document.querySelector('#detail-scroll');return JSON.stringify({scrollTop:Math.round(s.scrollTop),btnTop:Math.round(b.getBoundingClientRect().top),on:b.classList.contains('on'),aria:b.getAttribute('aria-pressed')})})()`);
  console.log('before:', before, 'after:', after);
  const bf = JSON.parse(before), af = JSON.parse(after);
  check('点标记后不回顶（滚动位置不变）', Math.abs(af.scrollTop - bf.scrollTop) <= 2, `${bf.scrollTop} -> ${af.scrollTop}`);
  check('点标记后按钮位置不变', Math.abs(af.btnTop - bf.btnTop) <= 2, `${bf.btnTop} -> ${af.btnTop}`);
  check('点标记后选中态改变', af.on !== bf.on && af.on === true, JSON.stringify({ before: bf.on, after: af.on }));

  // 再点一次取消
  await ev(`document.querySelector('#detail-box [data-act="watched"]')?.click()`); await sleep(300);
  check('再点取消选中态', await ev(`!document.querySelector('#detail-box [data-act="watched"]').classList.contains('on')`), 'toggle off');

  // 手机端布局
  await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
  await send('Page.navigate', { url: URL + '&mode=mobile' });
  for (let i = 0; i < 60; i++) { await sleep(500); if (await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')&&document.querySelector('.card')`) === true) { await sleep(1000); break; } }
  await ev(`document.querySelector('.card')?.click();true`); await sleep(900);
  const mob = await ev(`(()=>{const h=document.querySelector('.detail-hero'),c=document.querySelector('#detail-close');return JSON.stringify({heroH:getComputedStyle(h).height,closeRight:getComputedStyle(c).right,open:document.querySelector('#detail-overlay').classList.contains('on')})})()`);
  const md = JSON.parse(mob);
  check('手机 hero 压缩到 112px', md.heroH === '112px', md.heroH);
  check('手机返回按钮对齐 16px', md.closeRight === '16px', md.closeRight);

  const shot = await send('Page.captureScreenshot', { format: 'png' });
  fs.writeFileSync(require('path').join(__dirname, 'detail_layout_mobile.png'), Buffer.from(shot.result.data, 'base64'));
  console.log('\n通过 ' + results.filter(r => r.ok).length + ' / ' + results.length);
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
