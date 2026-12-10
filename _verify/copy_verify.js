const http = require('http');
const BASE = 'http://127.0.0.1:9331';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = [];
  for (let i = 0; i < 40; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300); }
  const ws = new WebSocket(targets.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let id = 0; const pend = new Map(); const errs = [];
  ws.onmessage = e => {
    const m = JSON.parse(e.data);
    if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); }
    if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') errs.push('CONSOLE ' + JSON.stringify(m.params.args.map(a => a.value || a.description)).slice(0, 300));
    if (m.method === 'Runtime.exceptionThrown') errs.push('EXC ' + JSON.stringify((m.params.exceptionDetails.exception || {}).description).slice(0, 300));
  };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => { const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true }); if (r.result && r.result.exceptionDetails) return 'ERR ' + (r.result.exceptionDetails.exception || {}).description; return r.result && r.result.result ? r.result.result.value : null; };
  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: 'http://127.0.0.1:8791/index.html' });
  await sleep(4500);

  console.log('title:', await ev('document.title'));
  const cases = [
    ['zh', '搜索', '你可以搜任何想看的…', '品味 · 懂你的影视发现指南', '搜片名、演员或导演', '品味'],
    ['hant', '搜索', '你可以搜任何想看的…', '品味 · 懂你的影視發現指南', '搜片名、演員或導演', '品味'],
    ['en', 'Search', 'Search anything you want to watch…', 'Pinwei · Movie & TV Discovery That Gets You', 'Search titles, cast, or directors', 'Pinwei'],
    ['ja', '検索', '観たい作品を自由に検索…', '品味 · あなたの好みがわかる映画・ドラマガイド', '作品名・俳優・監督を検索', '品味'],
    ['ko', '검색', '보고 싶은 작품을 자유롭게 검색…', '품위 · 내 취향을 아는 영화·드라마 가이드', '작품명, 배우, 감독 검색', '품위'],
  ];
  console.log('\n=== 五语切换（点击菜单）===');
  for (const [code, navTxt, qTop, title, qPage, brand] of cases) {
    await ev(`document.querySelector('#lang-menu button[data-code="${code}"]')?.click()`);
    await sleep(450);
    const got = await ev(`JSON.stringify({
      nav:document.querySelector('[data-nav=search] [data-i18n]')?.textContent,
      qtop:document.querySelector('#q-top')?.placeholder,
      qpage:document.querySelector('#q-page')?.placeholder,
      title:document.title,
      brand:document.querySelector('.brand [data-i18n]')?.textContent,
      lang:document.documentElement.lang
    })`);
    const g = JSON.parse(got);
    const ok = g.nav === navTxt && g.qtop === qTop && g.title === title && g.qpage === qPage && g.brand === brand;
    console.log(ok ? 'OK  ' : 'FAIL', code, JSON.stringify(g));
  }

  // 深入界面：打开详情页看订正文案渲染
  console.log('\n=== 详情/菜单文案抽查 ===');
  await ev(`document.querySelector('#lang-menu button[data-code="en"]')?.click()`); await sleep(400);
  // 打开快捷菜单（模拟点 support 弹窗看"知道了"）
  await ev(`document.querySelector('#support-btn')?.click()`); await sleep(400);
  console.log('支持弹窗含 Got it:', await ev(`document.querySelector('#modal-root,#modal-box,.modal')?.textContent.includes('Got it')`));
  console.log('支持弹窗播放文案:', await ev(`document.querySelector('#modal-root,#modal-box,.modal')?.textContent.slice(0,180)`));

  await ev(`document.querySelector('#lang-menu button[data-code="zh"]')?.click()`); await sleep(400);
  console.log('\n异常:', errs.length ? errs.join('\n') : '无 JS 异常');
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
