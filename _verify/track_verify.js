const http = require('http');
const BASE = 'http://127.0.0.1:9334';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  let targets = [];
  for (let i = 0; i < 50; i++) {
    try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {}
    await sleep(300);
  }
  const page = targets.find(t => t.type === 'page');
  if (!page) throw new Error('no page target');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let id = 0; const pend = new Map(); const errs = [];
  ws.onmessage = e => {
    const m = JSON.parse(e.data);
    if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); }
    if (m.method === 'Runtime.exceptionThrown') errs.push('EXC ' + String((m.params.exceptionDetails.exception || {}).description).slice(0, 200));
    if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') errs.push('CONSOLE ' + JSON.stringify(m.params.args.map(a => a.value || a.description)).slice(0, 200));
  };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.result && r.result.exceptionDetails) return 'ERR ' + String((r.result.exceptionDetails.exception || {}).description).slice(0, 200);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const waitFor = async (sel, ms = 30000) => {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (await ev(`!!document.querySelector(${JSON.stringify(sel)})`)) return true;
      await sleep(400);
    }
    return false;
  };

  await send('Page.enable'); await send('Runtime.enable');
  try { await send('Storage.clearDataForOrigin', { origin: 'https://yingju-web.pages.dev', storageTypes: 'local_storage' }); } catch (e) {}
  // 在页面脚本执行前 hook fetch，只拦截埋点请求，其它请求照常走线上 API
  await send('Page.addScriptToEvaluateOnNewDocument', {
    source: `
      window.__trackLog = [];
      (function(){
        var orig = window.fetch.bind(window);
        window.fetch = function(u, o){
          var url = typeof u === 'string' ? u : (u && u.url) || '';
          if (url.indexOf('/v1/user/event') >= 0) {
            try { window.__trackLog.push(JSON.parse((o && o.body) || '{}')); } catch(e) {}
            return Promise.resolve(new Response(JSON.stringify({ok:true, mocked:true}), {status:200, headers:{'Content-Type':'application/json'}}));
          }
          return orig(u, o);
        };
      })();
    `
  });
  await send('Page.navigate', { url: 'https://yingju-web.pages.dev/?mode=tv' });
  await sleep(2000);
  const homeReady = await waitFor('#taste-rail .card, #board-grid .card', 40000);
  console.log('首页卡片就绪:', homeReady ? 'OK' : 'FAIL');
  await sleep(1200);

  console.log('title:', await ev('document.title'));
  const anon = await ev(`localStorage.getItem('yj_anon_id')||''`);
  console.log('anon_id:', anon, /^a[0-9a-f]{16}$/i.test(anon || '') ? 'OK' : 'FAIL');

  const log = async () => JSON.parse(await ev(`JSON.stringify(window.__trackLog||[])`));
  const kinds = arr => arr.reduce((m, x) => (m[x.kind] = (m[x.kind] || 0) + 1, m), {});
  let all = await log();
  console.log('\n=== 首页初始曝光 ===', JSON.stringify(kinds(all)));
  console.log('rec_exposure:', (all.filter(x => x.kind === 'rec_exposure').length >= 6) ? 'OK' : 'FAIL');

  // 详情浏览
  await ev(`document.querySelector('#taste-rail .card, #board-grid .card')?.click()`);
  await sleep(900);
  all = await log();
  console.log('detail_view:', all.some(x => x.kind === 'detail_view' && x.source === 'taste') ? 'OK' : 'FAIL ' + JSON.stringify(all.slice(-3)));

  // 停留 + 返回 -> dwell
  await sleep(2600);
  await ev(`document.querySelector('#detail-close')?.click()`);
  await sleep(1200);
  all = await log();
  const dw = all.filter(x => x.kind === 'dwell').pop();
  console.log('dwell:', dw ? 'OK ' + dw.payload.seconds + 's' : 'FAIL');

  // 搜索词
  await ev(`document.querySelector('[data-nav="search"]')?.click()`);
  await waitFor('#q-page, #q-top', 8000);
  await ev(`(function(){['#q-page','#q-top'].forEach(function(s){var e=document.querySelector(s);if(e)e.value='星际穿越';});return true;})()`);
  await ev(`document.querySelector('#q-page-go,#q-top-go')?.click()`);
  await waitFor('#search-result .card', 20000);
  await sleep(600);
  all = await log();
  const sq = all.filter(x => x.kind === 'search_click' && x.source === 'search_query').pop();
  console.log('search_click(query):', sq ? 'OK ' + JSON.stringify(sq.payload) : 'FAIL');

  // 搜索结果点击
  await ev(`document.querySelector('#search-result .card')?.click()`);
  await sleep(800);
  all = await log();
  const sc = all.filter(x => x.kind === 'search_click' && x.source === 'card').pop();
  console.log('search_click(card):', sc ? 'OK ' + JSON.stringify(sc.payload) : 'FAIL');

  // 标记反馈
  await ev(`document.querySelector('#detail-box [data-act="like"]')?.click()`);
  await sleep(600);
  all = await log();
  const tf = all.filter(x => x.kind === 'tag_feedback').pop();
  console.log('tag_feedback:', tf ? 'OK ' + JSON.stringify(tf.payload) : 'FAIL');
  await ev(`document.querySelector('#detail-close')?.click()`);
  await sleep(1000);

  // 发现页筛选提交
  await ev(`document.querySelector('[data-nav="discover"]')?.click()`);
  await waitFor('#sort-live [data-sort]', 15000);
  await sleep(600);
  const sortClicked = await ev(`(function(){var b=document.querySelector('#sort-live [data-sort]:not(.on)')||document.querySelector('#sort-live [data-sort]');if(b){b.click();return b.dataset.sort;}return '';})()`);
  for (let i = 0; i < 30; i++) {
    all = await log();
    if (all.some(x => x.kind === 'filter_change')) break;
    await sleep(400);
  }
  const fc = all.filter(x => x.kind === 'filter_change').pop();
  console.log('filter_change:', fc ? 'OK ' + JSON.stringify(fc.payload) : 'FAIL sort=' + sortClicked);

  // 榜单 tab 切换
  await ev(`document.querySelector('[data-nav="board"],[data-nav="home"]')?.click()`);
  await waitFor('[data-board-tab]', 15000);
  await sleep(600);
  const tabClicked = await ev(`(function(){var b=document.querySelector('[data-board-tab]:not(.on)')||document.querySelector('[data-board-tab]');if(b){b.click();return b.dataset.boardTab;}return '';})()`);
  await sleep(700);
  all = await log();
  const bo = all.filter(x => x.kind === 'board_open').pop();
  console.log('board_open:', bo ? 'OK ' + JSON.stringify(bo.payload) : 'FAIL tab=' + tabClicked);

  console.log('\n=== 全部事件统计 ===', JSON.stringify(kinds(all)));
  console.log('anon_id 一致性:', all.every(x => x.anon_id === anon) ? 'OK' : 'FAIL');
  console.log('JS 异常:', errs.length ? errs.join('\n') : '无');
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
