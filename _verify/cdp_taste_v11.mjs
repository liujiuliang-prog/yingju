// 偏好测试 v1.1 端到端验证。
// 无头浏览器经本机代理的跨域 POST 会偶发挂起，故用 CDP Fetch 拦截 /v1/taste/*，
// 由 Node 侧代发真实 API（Node 走代理稳定），再把真实响应回填给页面，
// 这样能完整验证前端 UI 流程与真实后端数据，而不受浏览器代理不稳定影响。
const API = 'https://api.truegrid.cc.cd';
const SITE = 'https://yingju-web.pages.dev';
const PORT = process.argv[2] || '9334';
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl) || list.find(t => t.webSocketDebuggerUrl);
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map(); const errs = []; let pausedCount = 0; const pausedUrls = [];
ws.addEventListener('message', ev => {
  const m = JSON.parse(ev.data);
  if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); }
  else if (m.method === 'Runtime.exceptionThrown') errs.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
  else if (m.method === 'Fetch.requestPaused') { handlePaused(m.params); }
});
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function rawEval(expr) {
  const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true });
  if (r.result?.exceptionDetails) return { _exc: r.result.exceptionDetails.exception?.description || r.result.exceptionDetails.text };
  return r.result?.result?.value;
}
async function ev(expr, fallback) { const v = await rawEval(expr); return v === undefined ? fallback : v; }
const w = ms => new Promise(r => setTimeout(r, ms));
async function waitFor(expr, ok, tries = 60, gap = 400) {
  for (let i = 0; i < tries; i++) { const v = await rawEval(expr); if (v?._exc) return v; if (ok(v)) return v; await w(gap); }
  return { _timeout: true, last: await rawEval(expr) };
}

// ---- Fetch 拦截：Node 代发 /v1/taste/* ----
const CORS = [
  { name: 'Access-Control-Allow-Origin', value: '*' },
  { name: 'Access-Control-Allow-Methods', value: 'GET,POST,OPTIONS' },
  { name: 'Access-Control-Allow-Headers', value: '*' },
  { name: 'Access-Control-Max-Age', value: '86400' }
];
function b64(str) { return Buffer.from(str, 'utf8').toString('base64'); }
async function handlePaused(p) {
  const { requestId, request } = p;
  const url = request.url || '';
  pausedCount++; if (pausedUrls.length < 30) pausedUrls.push(request.method + ' ' + url);
  // 拦截所有本应用 API（含账号接口），静态资源放行
  const isApi = /\/(v1|api)\//.test(url) || url.includes('/v1/taste') || url.includes('/v1/auth');
  if (!isApi || !url.includes('api.truegrid.cc.cd')) {
    await send('Fetch.continueRequest', { requestId }); return;
  }
  if (request.method === 'OPTIONS') {
    await send('Fetch.fulfillRequest', { requestId, responseCode: 200, responseHeaders: [...CORS, { name: 'Content-Length', value: '0' }] }); return;
  }
  try {
    const init = { method: request.method, headers: {
      'Content-Type': 'application/json',
      'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'
    }, timeout: 60000 };
    if (request.postData) init.body = request.postData;
    // 本机代理偶发 503/挂起，重试最多 5 次
    let r = null, txt = '';
    for (let attempt = 0; attempt < 5; attempt++) {
      try {
        r = await fetch(API + url.slice(API.length), init);
        txt = await r.text();
        if (r.status === 200 || r.status === 404 || r.status === 400) break;
      } catch (e) { txt = String(e); }
      await w(400);
    }
    pausedUrls.push('  -> ' + (r?.status || 'ERR') + ' body=' + txt.slice(0, 80));
    await send('Fetch.fulfillRequest', {
      requestId, responseCode: r?.status || 502,
      responseHeaders: [...CORS, { name: 'Content-Type', value: 'application/json; charset=utf-8' }],
      body: b64(txt)
    });
  } catch (e) {
    await send('Fetch.fulfillRequest', {
      requestId, responseCode: 502, responseHeaders: CORS,
      body: b64(JSON.stringify({ error: String(e) }))
    });
  }
}
await send('Fetch.enable', {
  patterns: [{ urlPattern: '*api.truegrid.cc.cd*' }]
});

const R = {};
const name = 'cdp_taste_' + Date.now().toString(36);
const rr = await fetch(API + '/v1/auth/register', {
  method: 'POST', headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ username: name, password: 'test123456', password2: 'test123456', email: name + '@example.com' })
});
const reg = await rr.json();
if (!reg.token) throw new Error('register failed: ' + JSON.stringify(reg));

await send('Runtime.enable'); await send('Page.enable');
await send('Page.navigate', { url: SITE + '/' });
await waitFor("document.body.classList.contains('ready')", v => v === true, 60, 400);
await rawEval(`localStorage.setItem('yj_auth_token', ${JSON.stringify(reg.token)});
  localStorage.setItem('yj_auth_user', ${JSON.stringify(JSON.stringify(reg.user || { username: name }))});
  localStorage.removeItem('yj_taste_draft_v1_1');`);
await send('Page.navigate', { url: SITE + '/taste-test.html?from=register' });
await waitFor("!!document.querySelector('[data-age]')", v => v === true, 60, 500);

// Step 1
R.step1 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
await rawEval("document.querySelector('[data-age=\"25-34\"]')?.click()");
await rawEval("document.querySelector('[data-gender=\"undisclosed\"]')?.click()");
await rawEval("document.querySelector('#next')?.click()"); await w(400);

// Step 2
R.step2 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
await rawEval(`(()=>{const i=document.querySelector('[data-input="movie"]');if(i){i.value='无间道';i.dispatchEvent(new Event('input',{bubbles:true}));}})()`);
R.movieResults = await waitFor("document.querySelectorAll('#res-movies [data-pick]').length", v => typeof v === 'number' && v > 0, 40, 400);
R.movieBox = await ev("document.querySelector('#res-movies')?.textContent?.slice(0,80) || ''", '');
await rawEval("document.querySelector('#res-movies [data-pick]')?.click()"); await w(300);
R.movieChips = await ev("document.querySelectorAll('#chips-movies .chip').length", 0);

await rawEval(`(()=>{const i=document.querySelector('[data-input="actor"]');if(i){i.value='梁朝伟';i.dispatchEvent(new Event('input',{bubbles:true}));}})()`);
R.actorResults = await waitFor("document.querySelectorAll('#res-actors [data-pick]').length", v => typeof v === 'number' && v > 0, 40, 400);
await rawEval("document.querySelector('#res-actors [data-pick]')?.click()"); await w(300);
R.actorChips = await ev("document.querySelectorAll('#chips-actors .chip').length", 0);
await rawEval("document.querySelector('#next')?.click()"); await w(400);

// Step 3
R.step3 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
await rawEval("document.querySelector('[data-genre=\"878\"]')?.click()"); await w(200);
await rawEval("document.querySelector('[data-st=\"878|love\"]')?.click()"); await w(200);
R.genreOn = await ev("!!document.querySelector('[data-st=\"878|love\"].on')", false);
await rawEval("document.querySelector('#next')?.click()"); await w(400);

// Step 4
R.step4 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
await rawEval("document.querySelector('[data-country=\"jp\"]')?.click()"); await w(200);
R.countryOn = await ev("!!document.querySelector('[data-country=\"jp\"].on')", false);
await rawEval("document.querySelector('#next')?.click()"); await w(500);

// Step 5
R.step5 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
R.candidatesReady = await waitFor("document.querySelectorAll('[data-v]').length", v => typeof v === 'number' && v > 0, 60, 500);
R.candHead = await ev("document.querySelector('.step-head h1')?.textContent || ''", '');
for (let i = 0; i < 3; i++) { await rawEval("document.querySelector('[data-v]')?.click()"); await w(600); }
R.footNote = await ev("document.querySelector('#foot-note')?.textContent || ''", '');
R.nextDisabled5 = await ev("document.querySelector('#next')?.disabled", null);
await rawEval("document.querySelector('#next')?.click()"); await w(600);

// Step 6
R.step6 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
R.summary = ((await ev("document.querySelector('.summary')?.textContent || ''", '')) || '').replace(/\s+/g, ' ').slice(0, 220);
await rawEval("document.querySelector('#save-taste')?.click()");
R.saved = await waitFor("document.querySelector('#save-taste')?.textContent", v => v === '已保存', 40, 400);
R.saveError = await ev("document.querySelector('#save-err')?.textContent || ''", '');

// 账号管理入口（保持拦截，让 GET 也走稳定代发）
await send('Page.navigate', { url: SITE + '/index.html' });
await waitFor("document.body.classList.contains('ready')", v => v === true, 60, 400);
const ac = await rawEval(`(async()=>{
  const w=ms=>new Promise(r=>setTimeout(r,ms));
  document.querySelector('[data-nav="settings"]')?.click();
  for(let i=0;i<40;i++){if(document.querySelector('#ac-taste'))break;await w(250);}
  return {entry:document.querySelector('#ac-taste')?.textContent.trim()||'',
    row:document.querySelector('#ac-taste')?.closest('.ac-row')?.textContent.replace(/\\s+/g,' ').trim()||''};
})()`);
R.acEntry = ac?.entry || ''; R.acRow = ac?.row || '';

console.log('TASTE V1.1 CHECK:', JSON.stringify(R, null, 2));
console.log('PAUSED', pausedCount, JSON.stringify(pausedUrls));
console.log('EXCEPTIONS:', JSON.stringify(errs));
ws.close();
