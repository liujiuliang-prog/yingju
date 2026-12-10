// 偏好测试「逐个填写 + 跳过」端到端验证（v1.2）。
// 沿用 v1.1 的 CDP Fetch 代发方案，规避无头浏览器代理跨域 POST 偶发挂起。
import fs from 'node:fs';
const API = process.env.TEST_API || 'https://api.truegrid.cc.cd';
const SITE = process.env.TEST_SITE || 'https://yingju-web.pages.dev';
const PORT = process.argv[2] || '9336';
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl) || list.find(t => t.webSocketDebuggerUrl);
if (!page) throw new Error('no CDP page');
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map(); const errs = []; const results = []; const paused = [];
ws.addEventListener('message', ev => {
  const m = JSON.parse(ev.data);
  if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); }
  else if (m.method === 'Runtime.exceptionThrown') errs.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
  else if (m.method === 'Fetch.requestPaused') handlePaused(m.params);
});
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function rawEval(expr) {
  const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true });
  if (r.result?.exceptionDetails) return { _exc: r.result.exceptionDetails.exception?.description || r.result.exceptionDetails.text };
  return r.result?.result?.value;
}
const w = ms => new Promise(r => setTimeout(r, ms));
async function waitFor(expr, ok, tries = 50, gap = 350) {
  for (let i = 0; i < tries; i++) { const v = await rawEval(expr); if (v?._exc) return v; if (ok(v)) return v; await w(gap); }
  return { _timeout: true, last: await rawEval(expr) };
}
function check(name, pass, detail) { results.push({ name, pass: pass === true, detail }); console.log((pass === true ? 'PASS ' : 'FAIL ') + name + (pass === true ? '' : ' :: ' + JSON.stringify(detail))); }
const b64 = s => Buffer.from(s, 'utf8').toString('base64');
const CORS = [
  { name: 'Access-Control-Allow-Origin', value: '*' },
  { name: 'Access-Control-Allow-Methods', value: 'GET,POST,OPTIONS' },
  { name: 'Access-Control-Allow-Headers', value: '*' },
  { name: 'Access-Control-Max-Age', value: '86400' }
];
async function handlePaused(p) {
  const { requestId, request } = p;
  const url = request.url || '';
  if (request.method === 'OPTIONS') {
    await send('Fetch.fulfillRequest', { requestId, responseCode: 200, responseHeaders: [...CORS, { name: 'Content-Length', value: '0' }] }); return;
  }
  if (!url.includes('api.truegrid.cc.cd')) { await send('Fetch.continueRequest', { requestId }); return; }
  paused.push(request.method + ' ' + url.replace(API, ''));
  try {
    const init = { method: request.method, headers: { 'Content-Type': 'application/json' }, timeout: 60000 };
    if (request.postData) init.body = request.postData;
    let r = null, txt = '';
    for (let a = 0; a < 5; a++) {
      try { r = await fetch(API + url.slice(API.length), init); txt = await r.text(); if (r.status === 200 || r.status === 404 || r.status === 400) break; } catch (e) { txt = String(e); }
      await w(400);
    }
    paused[paused.length - 1] += ' -> ' + (r?.status || 'ERR') + ' ' + txt.slice(0, 60);
    await send('Fetch.fulfillRequest', { requestId, responseCode: r?.status || 502,
      responseHeaders: [...CORS, { name: 'Content-Type', value: 'application/json; charset=utf-8' }], body: b64(txt) });
  } catch (e) {
    await send('Fetch.fulfillRequest', { requestId, responseCode: 502, responseHeaders: CORS, body: b64(JSON.stringify({ error: String(e) })) });
  }
}
await send('Fetch.enable', { patterns: [{ urlPattern: '*api.truegrid.cc.cd*' }] });
await send('Runtime.enable'); await send('Page.enable');

const name = 'pw' + Date.now().toString(36).slice(-8);
const reg = await (await fetch(API + '/v1/auth/register', { method: 'POST', headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ username: name, password: 'test123456', password2: 'test123456', email: name + '@example.com' }) })).json();
if (!reg.token) throw new Error('register failed: ' + JSON.stringify(reg));

await send('Page.navigate', { url: SITE + '/' });
await waitFor("document.body.classList.contains('ready')", v => v === true, 60, 400);
await rawEval(`localStorage.setItem('yj_auth_token', ${JSON.stringify(reg.token)});
  localStorage.setItem('yj_auth_user', ${JSON.stringify(JSON.stringify(reg.user || { username: name }))});
  localStorage.removeItem('yj_taste_draft_v1_1');`);
await send('Page.navigate', { url: SITE + '/taste-test.html?from=register&v=stepwise' });
await waitFor("!!document.querySelector('[data-age]')", v => v === true, 60, 500);
await rawEval("document.querySelector('[data-age=\"25-34\"]')?.click()");
await rawEval("document.querySelector('#next')?.click()"); await w(500);

// --- Step 2：一次一个框（电影 → 电视剧 → 演员 → 导演）---
const snap = `({
  title: document.querySelector('.speak-head h2')?.textContent||'',
  inputs: document.querySelectorAll('[data-input]').length,
  chipCount: document.querySelectorAll('.speak-card .chip').length,
  chips: [...document.querySelectorAll('.speak-card .chip')].map(e=>e.textContent.replace('×','').trim()).join('|'),
  skips: document.querySelectorAll('#speak-skip').length,
  skipText: document.querySelector('#speak-skip')?.textContent||'',
  hasBack: !!document.querySelector('#speak-back'),
  covBlock: !!document.querySelector('.coverage-block'),
  covBtns: document.querySelectorAll('[data-cov]').length,
  progress: document.querySelector('.speak-progress')?.textContent||'',
  step: document.querySelector('.step-head .kicker')?.textContent||''
})`;
let s = await rawEval(snap);
check('第二步只出现一个输入框', s.inputs === 1, s);
check('右侧有下一项按钮', s.skips === 1 && s.skipText === '下一项', s);
check('当前从电影开始', /喜欢的电影/.test(s.title), s);
check('四组进度含剧集', /电影.*剧集.*演员.*导演/.test(s.progress), s);
check('无必填文案', !/必填|至少 1 部|最多/.test(await rawEval(`document.querySelector('.step-head p')?.textContent||''`)), await rawEval(`document.querySelector('.step-head p')?.textContent||''`));
const shot = await send('Page.captureScreenshot', { format: 'png' });
fs.writeFileSync(new URL('./taste_stepwise.png', import.meta.url), Buffer.from(shot.result.data, 'base64'));

async function fillAndPick(q, expectedChip, label) {
  await rawEval(`(()=>{const i=document.querySelector('[data-input]');i.value=${JSON.stringify(q)};i.dispatchEvent(new Event('input',{bubbles:true}));})()`);
  const n = await waitFor("document.querySelectorAll('.results [data-pick]').length", v => typeof v === 'number' && v > 0, 50, 350);
  check(label + '：搜到候选', typeof n === 'number' && n > 0, { n, box: await rawEval(`document.querySelector('.results')?.textContent?.slice(0,120)||''`), paused: paused.slice(-6) });
  await rawEval("document.querySelector('.results [data-pick]')?.click()"); await w(400);
  const after = await rawEval(snap);
  check(label + '：确认后仍只有一个空框', after.inputs === 1, after);
  check(label + '：已加入标签 ' + expectedChip, after.chips.includes(expectedChip), after);
}
await fillAndPick('无间道', '无间道', '电影 1');
await fillAndPick('罗汉', '十一罗汉', '电影模糊搜索');
s = await rawEval(snap);
check('电影可超过旧上限 5 之外的继续填写（当前 2 枚）', s.chipCount === 2, s);

await rawEval("document.querySelector('#speak-skip')?.click()"); await w(350);
s = await rawEval(snap);
check('下一项进入电视剧', /喜欢的电视剧/.test(s.title), s);
check('剧集阶段显示返回上一种', s.hasBack === true, s);
await fillAndPick('权力的游戏', '权力的游戏', '电视剧 1');
await rawEval("document.querySelector('#speak-skip')?.click()"); await w(350);
s = await rawEval(snap);
check('下一项进入演员', /喜欢的演员/.test(s.title), s);
await fillAndPick('梁朝伟', '梁朝伟', '演员 1');
s = await rawEval(snap);
check('演员确认后出现熟悉程度选择', s.covBlock === true && s.covBtns >= 5, s);
await rawEval("document.querySelector('[data-cov]')?.click()"); await w(200);
await rawEval("document.querySelector('#speak-skip')?.click()"); await w(350);
s = await rawEval(snap);
check('下一项进入导演', /喜欢的导演/.test(s.title), s);
await fillAndPick('Christopher Nolan', '克里斯托弗·诺兰', '英文名导演');
await rawEval("document.querySelector('#speak-skip')?.click()"); await w(500);
s = await rawEval(snap);
check('导演填完进入第三步', /③/.test(s.step), s);

// --- Step 3-6：最短路径保存 ---
check('第三步题材点选即喜欢（无强度按钮）', await rawEval("!document.querySelector('[data-st]')"), await rawEval("document.querySelectorAll('[data-st]').length"));
await rawEval("document.querySelector('[data-genre=\"878\"]')?.click()"); await w(150);
await rawEval("document.querySelector('#next')?.click()"); await w(400);
await rawEval("document.querySelector('[data-country=\"jp\"]')?.click()"); await w(150);
await rawEval("document.querySelector('#next')?.click()"); await w(700);
const cand = await waitFor("document.querySelectorAll('[data-v]').length", v => typeof v === 'number' && v > 0, 60, 400);
check('候选片可加载', typeof cand === 'number' && cand > 0, cand);
for (let i = 0; i < 3; i++) { await rawEval("document.querySelector('[data-v]')?.click()"); await w(450); }
await rawEval("document.querySelector('#next')?.click()"); await w(500);
check('进入第六步', /⑥/.test(await rawEval(`document.querySelector('.step-head .kicker')?.textContent||''`)), await rawEval(`document.querySelector('.step-head .kicker')?.textContent||''`));
await rawEval("document.querySelector('#save-taste')?.click()");
const saved = await waitFor("document.querySelector('#save-taste')?.textContent", v => v === '已保存', 40, 400);
check('画像保存成功', saved === '已保存', { saved, err: await rawEval(`document.querySelector('#save-err')?.textContent||''`) });

const prof = await (await fetch(API + '/v1/taste/profile?token=' + encodeURIComponent(reg.token))).json();
check('落库电影 2 部', prof.profile?.spoken_likes?.movies?.length === 2, prof.profile?.spoken_likes);
check('落库电视剧 1 部', prof.profile?.spoken_likes?.series?.length === 1, prof.profile?.spoken_likes);
check('落库演员 1 位', prof.profile?.spoken_likes?.actors?.length === 1, prof.profile?.spoken_likes);
check('落库导演 1 位', prof.profile?.spoken_likes?.directors?.length === 1, prof.profile?.spoken_likes);
check('无运行时异常', errs.length === 0, errs);

console.log('\nSUMMARY', JSON.stringify({ pass: results.filter(r => r.pass).length, total: results.length, errs }, null, 2));
ws.close();
