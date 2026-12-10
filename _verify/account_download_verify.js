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
      const r = await ev(`document.readyState==='complete'&&!!document.querySelector('#side-user')`);
      if (r === true) { await sleep(1200); return true; }
    }
    return false;
  };
  await send('Page.enable'); await send('Runtime.enable');
  // 统一记录运行时错误，并把会话接口打桩，便于验证已登录菜单而不依赖真实账号。
  const stub = await send('Page.addScriptToEvaluateOnNewDocument', { source: `
    window.__verifyErrors=[];
    window.addEventListener('error',e=>window.__verifyErrors.push(String(e.message)));
    const __of=window.fetch.bind(window);
    window.fetch=function(u,o){
      if(String(u).includes('/v1/auth/session')){
        return Promise.resolve(new Response(JSON.stringify({username:'verify_user'}),{status:200,headers:{'Content-Type':'application/json'}}));
      }
      return __of(u,o);
    };
  ` });
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=tv');
  await ev(`localStorage.clear();true`);
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=tv');
  const results = [];
  const check = (name, cond, detail) => { results.push({ name, ok: !!cond, detail }); console.log((cond ? 'PASS ' : 'FAIL ') + name + ' — ' + detail); };
  const click = sel => ev(`(()=>{const e=document.querySelector(${JSON.stringify(sel)});if(!e)return false;e.click();return true;})()`);
  const snap = `({
    sheet: document.querySelector('#user-sheet-overlay').classList.contains('on'),
    text: (document.querySelector('#user-sheet')||{}).textContent||'',
    modal: document.querySelector('#modal-overlay').classList.contains('on'),
    cards: document.querySelectorAll('#modal-box .dl-card').length,
    cardText: (document.querySelector('#modal-box')||{}).textContent||'',
    disabled: [...document.querySelectorAll('#modal-box .dl-card button')].every(e=>e.disabled),
    sideName: (document.querySelector('#side-user .un')||{}).textContent||'',
    avatar: (document.querySelector('#mobile-avatar')||{}).textContent||''
  })`;

  let s = await ev(snap);
  check('初始用户面板收起', s.sheet === false, JSON.stringify(s));
  check('未登录显示点击登录', /点击登录/.test(s.sideName), s.sideName);
  await click('#side-user'); await sleep(300);
  s = await ev(snap);
  check('侧边栏用户模块呼出面板', s.sheet, JSON.stringify({ sheet: s.sheet }));
  check('面板含登录/口味/App 下载/清空数据', /登录/.test(s.text) && /口味/.test(s.text) && /App 下载/.test(s.text) && /清空本机数据/.test(s.text), s.text.slice(0, 160));
  await click('[data-us="download"]'); await sleep(300);
  s = await ev(snap);
  check('App 下载打开四平台面板', s.modal && s.cards === 4, JSON.stringify({ modal: s.modal, cards: s.cards }));
  check('四平台齐全且按钮禁用', /Android/.test(s.cardText) && /Windows/.test(s.cardText) && /macOS/.test(s.cardText) && /Linux/.test(s.cardText) && s.disabled, s.cardText.slice(0, 140));
  await click('#dl-close'); await sleep(200);

  // 清空本机数据：确认弹窗可取消，也可执行并保留语言/游客 ID。
  await click('#side-user'); await sleep(200);
  await click('[data-us="clear"]'); await sleep(200);
  check('清空数据需二次确认', await ev(`!!document.querySelector('#clear-confirm')`), 'confirm');
  await click('#clear-cancel'); await sleep(200);
  s = await ev(snap);
  check('取消清空后面板关闭', !s.modal, JSON.stringify({ modal: s.modal }));
  await ev(`localStorage.setItem('yj_ui_lang','zh');localStorage.setItem('yj_anon_id','a0123456789abcdef');localStorage.setItem('yj_marks_guest_v3','{"movie:1":{"rating":"like"}}');true`);
  await click('#side-user'); await sleep(200);
  await click('[data-us="clear"]'); await sleep(200);
  await click('#clear-confirm'); await sleep(400);
  const cleared = await ev(`({lang:localStorage.getItem('yj_ui_lang'),anon:localStorage.getItem('yj_anon_id'),marks:localStorage.getItem('yj_marks_guest_v3')})`);
  check('清空标记与草稿但保留语言/游客', cleared.lang === 'zh' && cleared.anon === 'a0123456789abcdef' && !cleared.marks, JSON.stringify(cleared));

  // 已登录态：面板出现账号管理与退出。
  await ev(`localStorage.setItem('yj_auth_token','verify-token');localStorage.setItem('yj_auth_user',JSON.stringify({username:'verify_user'}));true`);
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=tv');
  await click('#side-user'); await sleep(250);
  s = await ev(snap);
  check('已登录面板含账号管理与退出', /账号管理/.test(s.text) && /退出登录/.test(s.text), s.text.slice(0, 160));
  await click('[data-us="settings"]'); await sleep(400);
  check('账号管理进入设置/我的', await ev(`/设置|我的/.test(document.querySelector('#top-title').textContent)`), 'settings');

  // 竖版头像 Bottom Sheet。
  await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=mobile');
  await ev(`localStorage.removeItem('yj_auth_token');localStorage.removeItem('yj_auth_user');localStorage.removeItem('yj_ui_lang');true`);
  await nav(TEST_URL + (TEST_URL.includes('?') ? '&' : '?') + 'mode=mobile');
  await click('#mobile-avatar'); await sleep(250);
  s = await ev(snap);
  check('竖版头像呼出面板', s.sheet, JSON.stringify({ sheet: s.sheet }));
  await click('[data-us="download"]'); await sleep(300);
  const overflow = await ev(`document.documentElement.scrollWidth-window.innerWidth`);
  s = await ev(snap);
  check('竖版下载面板无溢出且四平台齐全', overflow <= 2 && s.cards === 4, JSON.stringify({ overflow, cards: s.cards }));

  const errs = await ev(`window.__verifyErrors||[]`);
  check('无运行时异常', Array.isArray(errs) && errs.length === 0, JSON.stringify(errs));
  if (stub?.result?.identifier) await send('Page.removeScriptToEvaluateOnNewDocument', { identifier: stub.result.identifier }).catch(() => {});
  console.log('\n=== 汇总 ===');
  console.log('通过', results.filter(r => r.ok).length, '/', results.length);
  ws.close();
  process.exit(results.every(r => r.ok) ? 0 : 1);
})().catch(e => { console.error(e); process.exit(1); });
