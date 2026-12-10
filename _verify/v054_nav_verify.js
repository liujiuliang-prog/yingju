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
    for (let i = 0; i < 60; i++) {
      await sleep(500);
      const r = await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')&&!!document.querySelector('[data-nav-root="home"]')`);
      if (r === true) { await sleep(1400); return true; }
    }
    return false;
  };
  const click = sel => ev(`(()=>{const e=document.querySelector(${JSON.stringify(sel)});if(!e)return false;e.click();return true;})()`);
  const key = async (k, code) => {
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key: k, code: k, windowsVirtualKeyCode: code });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code: k, windowsVirtualKeyCode: code });
  };
  await send('Page.enable'); await send('Runtime.enable');
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=tv');
  await ev(`localStorage.clear();true`);
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=tv');
  const results = [];
  const check = (name, cond, detail) => { results.push({ name, ok: !!cond, detail }); console.log((cond ? 'PASS ' : 'FAIL ') + name + ' — ' + detail); };

  const snap = `({
    topActions: getComputedStyle(document.querySelector('.top-actions')).display,
    homeRootOn: document.querySelector('[data-nav-root="home"]').classList.contains('on'),
    discRootOn: document.querySelector('[data-nav-root="discover"]').classList.contains('on'),
    page: [...document.querySelectorAll('.page.on')].map(e=>e.id).join(','),
    title: document.querySelector('#top-title').textContent,
    drawer: !!document.querySelector('#filter-drawer.on'),
    accGroups: document.querySelectorAll('#discover-side .acc-group').length,
    accOpen: [...document.querySelectorAll('#discover-side .acc-group.open')].map(e=>e.dataset.acc).join(','),
    panelInSide: !!document.querySelector('#discover-side #filter-panel'),
    regionBtns: [...document.querySelectorAll('#discover-side [data-fk="regions"]')].map(e=>e.textContent.trim()).join(','),
    langBtns: document.querySelectorAll('#discover-side [data-fk="langTags"]').length,
    homeSide: !document.querySelector('#home-side').classList.contains('hidden'),
    discSide: !document.querySelector('#discover-side').classList.contains('hidden'),
    homeViews: document.querySelectorAll('#home-view [data-hv]').length,
    miniBtns: document.querySelectorAll('#home-mini [data-hk]').length,
    boardTitle: (document.querySelector('#board-title')||{}).textContent||'',
    sortOn: [...document.querySelectorAll('#filter-panel [data-fk="sort"].on')].map(e=>e.dataset.fv).join(','),
    sheet: document.querySelector('#user-sheet-overlay').classList.contains('on'),
    modal: document.querySelector('#modal-overlay').classList.contains('on'),
    cards: document.querySelectorAll('#modal-box .dl-card').length,
    bottom: [...document.querySelectorAll('#bottom-tabs button')].map(e=>e.textContent.trim()).join('|')
  })`;

  // 横版：右上角入口移除，用户模块/设置/支持/语言在侧边栏底部。
  let s = await ev(snap);
  check('横版顶栏全局入口隐藏', s.topActions === 'none', JSON.stringify({ topActions: s.topActions }));
  check('横版侧边栏用户模块存在', await ev(`!!document.querySelector('#side-user')`), 'side-user');
  check('主页极简筛选常驻左侧栏', s.homeSide && !s.discSide && s.homeViews >= 6 && s.miniBtns >= 6, JSON.stringify(s));

  // 主页：左侧栏切换热播/榜单即改变右侧网格内容，极简筛选只留语言与排序。
  await click('#home-view [data-hv="chart_movie"]'); await sleep(900);
  s = await ev(snap);
  check('主页榜单切换生效', /电影榜单/.test(s.boardTitle) && s.homeSide, JSON.stringify(s));
  check('榜单极简筛选＝榜单+排序', await ev(`[...document.querySelectorAll('#home-mini [data-hk]')].map(e=>e.dataset.hk).join(',')`), 'chart,sort');
  await click('#home-view [data-hv="hot_movie"]'); await sleep(900);
  check('热播极简筛选＝时间+语言+排序', await ev(`[...document.querySelectorAll('#home-mini [data-hk]')].map(e=>e.dataset.hk).join(',')`), 'yearFrom,region,sort');

  // 点击「发现」：高亮发现，筛选 Accordion 常驻左栏（默认仅展开题材），点选即时刷新右侧。
  await click('[data-nav-root="discover"]'); await sleep(900);
  s = await ev(snap);
  check('发现高亮且筛选常驻左栏', s.discRootOn && s.discSide && !s.homeSide && s.panelInSide && s.accGroups === 6 && s.accOpen === 'genres', JSON.stringify(s));
  check('地区 6 组 + 语言 10 项', s.regionBtns === '华语,美加,欧洲,日本,韩国,其它' && s.langBtns === 10, JSON.stringify({region:s.regionBtns,lang:s.langBtns}));
  // 展开地区 Accordion 并点华语：即时生效写 chips，不打开抽屉。
  await click('[data-acc-toggle="regions"]'); await sleep(200);
  await click('#discover-side [data-fk="regions"][data-fv="\\"huayu\\""]'); await sleep(1100);
  check('点选地区即时刷新（无抽屉）', await ev(`/华语/.test(document.querySelector('#active-chips').textContent)&&!document.querySelector('#filter-drawer.on')`), 'instant');
  s = await ev(snap);
  check('发现排序即时生效', /year|rating|hot/.test(s.sortOn), JSON.stringify(s.sortOn));

  // TV DPAD：OK 进入发现页，方向键从侧栏跨越到海报墙。
  await ev(`document.querySelector('[data-nav-root="discover"]').focus();true`);
  await key('Enter', 13); await sleep(300);
  s = await ev(snap);
  check('OK 进入发现页', s.page === 'page-discover' && !s.drawer, JSON.stringify(s));
  await ev(`[...document.querySelectorAll('#discover-side [data-fk]')][0].focus();true`);
  await key('ArrowRight', 39); await sleep(200);
  const crossDiag = await ev(`(()=>{const g=document.querySelector('#discover-grid');return JSON.stringify({body:document.body.className,cards:g?g.querySelectorAll('.card').length:-1,active:(document.activeElement?.outerHTML||'').slice(0,100),inSide:!!document.activeElement?.closest?.('#sidebar')});})()`);
  check('方向键可从侧栏跨到海报墙', await ev(`document.activeElement?.classList?.contains('card')||!!document.activeElement?.closest?.('#discover-grid')`), 'dpad-cross '+crossDiag);

  // 用户面板：横版侧边栏入口 → App 下载 → 四个平台卡。
  await click('#side-user'); await sleep(300);
  s = await ev(snap);
  check('侧边栏用户模块呼出面板', s.sheet, JSON.stringify({ sheet: s.sheet }));
  await click('[data-us="download"]'); await sleep(300);
  s = await ev(snap);
  check('用户面板打开 App 下载', s.modal && s.cards === 4, JSON.stringify({ modal: s.modal, cards: s.cards }));
  await click('#dl-close'); await sleep(200);

  // 竖版：底部我的 + 顶栏头像 Bottom Sheet + 点击遮罩关闭 + 搜索入口。
  await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=mobile');
  await ev(`localStorage.removeItem('yj_ui_lang');true`);
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=mobile');
  s = await ev(snap);
  check('竖版底部四项含我的', /我的/.test(s.bottom) && s.bottom.split('|').length === 4, s.bottom);
  await click('#bottom-tabs [data-nav="settings"]'); await sleep(500);
  s = await ev(snap);
  check('我的页标题正确', /我的/.test(s.title), s.title);
  await click('#mobile-avatar'); await sleep(300);
  s = await ev(snap);
  check('竖版头像呼出 Bottom Sheet', s.sheet, JSON.stringify({ sheet: s.sheet }));
  await click('#user-sheet-overlay'); await sleep(250);
  s = await ev(snap);
  check('点击遮罩关闭 Bottom Sheet', !s.sheet, JSON.stringify({ sheet: s.sheet }));
  await ev(`document.querySelector('#q-top').dispatchEvent(new Event('focus'));true`); await sleep(500);
  s = await ev(snap);
  check('竖版顶栏搜索进搜索页', s.page === 'page-search', JSON.stringify({ page: s.page }));

  const errs = await ev(`window.__verifyErrors||[]`);
  check('无运行时异常', Array.isArray(errs) && errs.length === 0, JSON.stringify(errs));
  console.log('\n=== 汇总 ===');
  console.log('通过', results.filter(r => r.ok).length, '/', results.length);
  ws.close();
  process.exit(results.every(r => r.ok) ? 0 : 1);
})().catch(e => { console.error(e); process.exit(1); });
