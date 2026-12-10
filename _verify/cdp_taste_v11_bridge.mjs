// 偏好测试 v1.1 完整 UI 流程验证（注入式 bridge）。
// 无头浏览器经本机代理跨域 POST 会挂起，CDP Fetch 回填也会让 promise pending。
// 这里用 Page.addScriptToEvaluateOnNewDocument 注入 window.fetch 包装：
// 所有 api.truegrid.cc.cd 请求转成 bridge 队列，由 Node 侧代发真实 API 后回填，
// 从而完整验证前端六步流程 + 保存 + 账号入口，数据全部来自真实后端。
const API = 'https://api.truegrid.cc.cd';
const SITE = 'https://yingju-web.pages.dev';
const PORT = process.argv[2] || '9334';
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl) || list.find(t => t.webSocketDebuggerUrl);
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map(); const errs = [];
ws.addEventListener('message', ev => {
  const m = JSON.parse(ev.data);
  if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); }
  else if (m.method === 'Runtime.exceptionThrown') errs.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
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
async function waitFor(expr, ok, tries = 60, gap = 350) {
  for (let i = 0; i < tries; i++) { const v = await rawEval(expr); if (v?._exc) return v; if (ok(v)) return v; await w(gap); }
  return { _timeout: true, last: await rawEval(expr) };
}

await send('Runtime.enable'); await send('Page.enable');
// 注入 fetch 包装：API 请求进入 bridge 队列
await send('Page.addScriptToEvaluateOnNewDocument', { source: `
  (function(){
    window.__bridge = { reqs: [], resp: {}, seq: 0 };
    var realFetch = window.fetch.bind(window);
    window.fetch = function(url, opt){
      var u = String(url || '');
      if (u.indexOf('api.truegrid.cc.cd') < 0) return realFetch(url, opt);
      var id = ++window.__bridge.seq;
      window.__bridge.reqs.push({ id: id, url: u, method: (opt && opt.method) || 'GET', body: (opt && opt.body) || '' });
      return new Promise(function(resolve, reject){
        var n = 0;
        var timer = setInterval(function(){
          var r = window.__bridge.resp[id];
          if (r){ clearInterval(timer); delete window.__bridge.resp[id];
            resolve(new Response(r.body, { status: r.status, headers: { 'Content-Type': 'application/json' } }));
          } else if (++n > 400){ clearInterval(timer); reject(new Error('bridge timeout')); }
        }, 50);
      });
    };
  })();
` });

// Node 侧 bridge 泵：轮询队列，代发真实 API，回填
let pumping = true;
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36';
async function pump() {
  while (pumping) {
    const reqs = await rawEval("window.__bridge ? window.__bridge.reqs.splice(0) : []");
    if (Array.isArray(reqs)) {
      for (const q of reqs) {
        try {
          let txt = '{}', status = 200;
          for (let a = 0; a < 4; a++) {
            const init = { method: q.method, headers: { 'Content-Type': 'application/json', 'User-Agent': UA } };
            if (q.body) init.body = q.body;
            const r = await fetch(q.url, init);
            txt = await r.text(); status = r.status;
            if (status === 200) break;
            await w(300);
          }
          await rawEval(`window.__bridge.resp[${q.id}] = ${JSON.stringify({ status, body: txt })};`);
        } catch (e) {
          await rawEval(`window.__bridge.resp[${q.id}] = ${JSON.stringify({ status: 502, body: '{"error":"' + String(e).slice(0,60) + '"}' })};`);
        }
      }
    }
    await w(120);
  }
}
pump();

const R = {};
const name = 'bridge_' + Date.now().toString(36);
const reg = await (await fetch(API + '/v1/auth/register', {
  method: 'POST', headers: { 'Content-Type': 'application/json', 'User-Agent': UA },
  body: JSON.stringify({ username: name, password: 'test123456', password2: 'test123456', email: name + '@example.com' })
})).json();
if (!reg.token) throw new Error('register failed');

await send('Page.navigate', { url: SITE + '/' });
await waitFor("document.body.classList.contains('ready')", v => v === true, 60, 400);
await rawEval(`localStorage.setItem('yj_auth_token', ${JSON.stringify(reg.token)});
  localStorage.setItem('yj_auth_user', ${JSON.stringify(JSON.stringify(reg.user || { username: name }))});
  localStorage.removeItem('yj_taste_draft_v1_1');`);
await send('Page.navigate', { url: SITE + '/taste-test.html?from=register' });
await waitFor("!!document.querySelector('[data-age]')", v => v === true, 60, 400);

R.step1 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
await rawEval("document.querySelector('[data-age=\"25-34\"]')?.click()");
await rawEval("document.querySelector('[data-gender=\"undisclosed\"]')?.click()");
await rawEval("document.querySelector('#next')?.click()"); await w(300);

R.step2 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
await rawEval(`(()=>{const i=document.querySelector('[data-input="movie"]');if(i){i.value='无间道';i.dispatchEvent(new Event('input',{bubbles:true}));}})()`);
R.movieResults = await waitFor("document.querySelectorAll('#res-movies [data-pick]').length", v => typeof v === 'number' && v > 0, 40, 350);
await rawEval("document.querySelector('#res-movies [data-pick]')?.click()"); await w(250);
R.movieChips = await ev("document.querySelectorAll('#chips-movies .chip').length", 0);
await rawEval(`(()=>{const i=document.querySelector('[data-input="actor"]');if(i){i.value='梁朝伟';i.dispatchEvent(new Event('input',{bubbles:true}));}})()`);
R.actorResults = await waitFor("document.querySelectorAll('#res-actors [data-pick]').length", v => typeof v === 'number' && v > 0, 40, 350);
await rawEval("document.querySelector('#res-actors [data-pick]')?.click()"); await w(250);
R.actorChips = await ev("document.querySelectorAll('#chips-actors .chip').length", 0);
await rawEval("document.querySelector('#next')?.click()"); await w(300);

R.step3 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
await rawEval("document.querySelector('[data-genre=\"878\"]')?.click()"); await w(150);
await rawEval("document.querySelector('[data-st=\"878|love\"]')?.click()"); await w(150);
R.genreOn = await ev("!!document.querySelector('[data-st=\"878|love\"].on')", false);
await rawEval("document.querySelector('#next')?.click()"); await w(300);

R.step4 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
await rawEval("document.querySelector('[data-country=\"jp\"]')?.click()"); await w(150);
R.countryOn = await ev("!!document.querySelector('[data-country=\"jp\"].on')", false);
await rawEval("document.querySelector('#next')?.click()"); await w(400);

R.step5 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
R.candidatesReady = await waitFor("document.querySelectorAll('[data-v]').length", v => typeof v === 'number' && v > 0, 50, 400);
R.candHead = await ev("document.querySelector('.step-head h1')?.textContent || ''", '');
for (let i = 0; i < 3; i++) { await rawEval("document.querySelector('[data-v]')?.click()"); await w(450); }
R.footNote = await ev("document.querySelector('#foot-note')?.textContent || ''", '');
await rawEval("document.querySelector('#next')?.click()"); await w(400);

R.step6 = await ev("document.querySelector('.step-head .kicker')?.textContent || ''", '');
R.summary = ((await ev("document.querySelector('.summary')?.textContent || ''", '')) || '').replace(/\s+/g, ' ').slice(0, 200);
await rawEval("document.querySelector('#save-taste')?.click()");
R.saved = await waitFor("document.querySelector('#save-taste')?.textContent", v => v === '已保存', 40, 350);
R.saveError = await ev("document.querySelector('#save-err')?.textContent || ''", '');

// 账号管理入口
await send('Page.navigate', { url: SITE + '/index.html' });
await waitFor("document.body.classList.contains('ready')", v => v === true, 60, 400);
await rawEval("document.querySelector('[data-nav=\"settings\"]')?.click()");
const ac = await waitFor("document.querySelector('#ac-taste')?.textContent || ''", v => typeof v === 'string' && v.length > 0, 40, 350);
R.acEntry = ac?.last !== undefined ? '' : ac;
R.acRow = await ev("document.querySelector('#ac-taste')?.closest('.ac-row')?.textContent.replace(/\\s+/g,' ').trim() || ''", '');

pumping = false;
console.log('TASTE V1.1 BRIDGE CHECK:', JSON.stringify(R, null, 2));
console.log('EXCEPTIONS:', JSON.stringify(errs.slice(0, 10)));
ws.close();
