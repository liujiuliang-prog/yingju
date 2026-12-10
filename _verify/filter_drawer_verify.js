const http = require('http');
const BASE = 'http://127.0.0.1:9336';
const TEST_URL = process.env.TEST_URL || 'http://127.0.0.1:9338/index.html?lang=zh';
const get = p => new Promise((r, j) => http.get(BASE + p, x => {
  let d = ''; x.on('data', c => d += c); x.on('end', () => r(JSON.parse(d)));
}).on('error', j));
const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  let tabs = await get('/json/list');
  let tab = tabs.find(x => x.type === 'page');
  if (!tab) { await get('/json/new?about:blank').catch(() => {}); tabs = await get('/json/list'); tab = tabs.find(x => x.type === 'page'); }
  const ws = new WebSocket(tab.webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r);
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.result?.exceptionDetails) return 'ERR ' + String(r.result.exceptionDetails.exception?.description).slice(0, 180);
    return r.result?.result?.value;
  };
  const nav = async url => {
    await send('Page.navigate', { url });
    let ready = false;
    for (let i = 0; i < 60; i++) {
      await sleep(500);
      const r = await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')`);
      if (r === true) { ready = true; break; }
    }
    await sleep(1600);
    return ready;
  };
  await send('Page.enable'); await send('Runtime.enable'); await send('Network.enable'); await send('Network.setCacheDisabled', { cacheDisabled: true });
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=tv');
  await ev(`localStorage.removeItem('yj_ui_lang');true`);

  const results = [];
  const check = (name, cond, detail) => { results.push({ name, ok: !!cond, detail }); console.log((cond ? 'PASS ' : 'FAIL ') + name + ' — ' + detail); };
  const clickSel = sel => ev(`(()=>{const e=document.querySelector(${JSON.stringify(sel)});if(!e)return false;e.click();return true;})()`);

  const snap = `({
    drawer: !!document.querySelector('#filter-drawer.on'),
    panelInDrawer: !!document.querySelector('#filter-drawer #filter-panel'),
    panelInSide: !!document.querySelector('#discover-side #filter-panel'),
    overlayOpen: !!document.querySelector('#filter-overlay.on'),
    accGroups: document.querySelectorAll('.acc-group').length,
    accOpen: [...document.querySelectorAll('.acc-group.open')].map(e=>e.dataset.acc).join(','),
    chips: (document.querySelector('#active-chips')||{}).textContent||'',
    firstRegion: (()=>{const e=document.querySelector('[data-fk="regions"]');if(!e)return null;const r=e.getBoundingClientRect();const cs=getComputedStyle(e);return {w:Math.round(r.width),h:Math.round(r.height),fs:cs.fontSize,border:cs.borderTopWidth,radius:cs.borderTopLeftRadius,pressed:e.getAttribute('aria-pressed'),on:e.classList.contains('on'),text:e.textContent.trim()};})(),
    boxes: document.querySelectorAll('.fd-check .box').length,
    regionTexts: [...document.querySelectorAll('[data-fk="regions"]')].map(e=>e.textContent.trim()).join(','),
    langCount: document.querySelectorAll('[data-fk="langTags"]').length,
    footBottom: (()=>{const e=document.querySelector('#fd-apply');return e?Math.round(e.getBoundingClientRect().bottom):-1;})(),
    drawerTop: (()=>{const e=document.querySelector('#filter-drawer');return e?Math.round(e.getBoundingClientRect().top):-1;})(),
    innerH: window.innerHeight,
    overflow: document.documentElement.scrollWidth-window.innerWidth
  })`;

  // 横版 / TV：筛选常驻左栏控制台，默认只展开题材，无抽屉无遮罩。
  await send('Emulation.setDeviceMetricsOverride', { width: 1920, height: 1080, deviceScaleFactor: 1, mobile: false });
  const ready = await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=tv');
  check('页面就绪', ready, 'ready=' + ready);
  await clickSel('[data-nav-root="discover"]');
  for (let i = 0; i < 30; i++) { if (await ev(`!!document.querySelector('#discover-side #filter-panel')`)) break; await sleep(300); }
  let s = await ev(snap);
  check('横版筛选常驻左栏控制台', s.panelInSide && !s.drawer && !s.overlayOpen, JSON.stringify({panelInSide:s.panelInSide,drawer:s.drawer,overlay:s.overlayOpen}));
  check('默认仅展开题材', s.accGroups === 6 && s.accOpen === 'genres', JSON.stringify({groups:s.accGroups,open:s.accOpen}));
  check('地区 6 组 + 语言 10 项', s.regionTexts === '华语,美加,欧洲,日本,韩国,其它' && s.langCount === 10, JSON.stringify({region:s.regionTexts,lang:s.langCount}));
  check('胶囊无边框且圆角', s.firstRegion && s.firstRegion.border === '0px' && parseFloat(s.firstRegion.radius) >= 18, JSON.stringify(s.firstRegion));
  check('按钮文字清晰（≥12px）', s.firstRegion && parseFloat(s.firstRegion.fs) >= 12, JSON.stringify(s.firstRegion));
  check('去掉方框勾选控件', s.boxes === 0, 'boxes=' + s.boxes);

  // 点选即时生效：展开地区 → 点华语 → chips 更新，右侧重算，无抽屉。
  await clickSel('[data-acc-toggle="regions"]'); await sleep(200);
  await clickSel('[data-fk="regions"][data-fv="\\"huayu\\""]'); await sleep(1100);
  s = await ev(snap);
  check('点选即时生效并高亮', s.firstRegion.on === true && s.firstRegion.pressed === 'true' && /华语/.test(s.chips), JSON.stringify({on:s.firstRegion.on,pressed:s.firstRegion.pressed,chips:s.chips}));
  check('无抽屉弹出', s.drawer === false, JSON.stringify({drawer:s.drawer}));
  const cnt = await ev(`document.querySelector('#discover-count')?.textContent||''`);
  check('右侧计数已更新', /部/.test(cnt) && !/加载中/.test(cnt), cnt);

  // 取消勾选再点一次即移除 chip。
  await clickSel('[data-fk="regions"][data-fv="\\"huayu\\""]'); await sleep(900);
  s = await ev(snap);
  check('再点一次取消选择', !/华语/.test(s.chips), s.chips);

  // 手机竖屏：顶部状态栏点击 → 顶部下拉面板，底部查看结果可见，无横向溢出。
  await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=mobile');
  await clickSel('#bottom-tabs [data-nav="discover"]');
  for (let i = 0; i < 30; i++) { if (await ev(`!!document.querySelector('#page-discover.on #open-filter')`)) break; await sleep(400); }
  let m = await ev(snap);
  check('手机顶部状态栏常在', m.panelInDrawer && !m.drawer && m.accGroups === 6, JSON.stringify(m));
  check('手机状态栏按钮可见', await ev(`getComputedStyle(document.querySelector('#open-filter')).display !== 'none'`), 'open-filter');
  await clickSel('#open-filter'); await sleep(600);
  m = await ev(snap);
  check('手机顶部下拉面板展开', m.drawer === true && m.overlayOpen === true, JSON.stringify({drawer:m.drawer,overlay:m.overlayOpen}));
  check('面板从顶部下拉（drawerTop≈102）', m.drawerTop >= 90 && m.drawerTop <= 130, 'drawerTop=' + m.drawerTop);
  check('手机按钮文字≥14px', m.firstRegion && parseFloat(m.firstRegion.fs) >= 14, JSON.stringify(m.firstRegion));
  check('手机查看结果按钮可见', m.footBottom <= m.innerH + 2, JSON.stringify({ footBottom: m.footBottom, innerH: m.innerH }));
  check('手机无横向溢出', m.overflow <= 2, 'overflow=' + m.overflow);

  // 草稿：手机上点选只改 draft，收起后放弃。
  await clickSel('[data-acc-toggle="regions"]'); await sleep(200);
  await clickSel('#filter-drawer [data-fk="regions"][data-fv="\\"huayu\\""]'); await sleep(350);
  check('草稿写入 chips', /华语/.test((await ev(snap)).chips), 'draft chips');
  await clickSel('#fd-close'); await sleep(400);
  check('收起放弃草稿', !/华语/.test((await ev(snap)).chips), 'discarded');

  const errs = await ev(`window.__verifyErrors||[]`);
  check('无运行时异常', Array.isArray(errs) && errs.length === 0, JSON.stringify(errs));

  console.log('\n=== 汇总 ===');
  console.log('通过', results.filter(r => r.ok).length, '/', results.length);
  ws.close();
  process.exit(results.every(r => r.ok) ? 0 : 1);
})().catch(e => { console.error(e); process.exit(1); });
