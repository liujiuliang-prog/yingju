/* 推荐算法 v2 线上回归：5 策略配额 / 标签 / 解释文案 / 换批 / 已看排除 / 空状态 */
const http = require('http');
const BASE = 'http://127.0.0.1:9336';
const TARGET = process.env.TEST_URL || 'https://yingju-web.pages.dev/index.html?lang=zh&v=recv2';
const get = p => new Promise((r, j) => http.get(BASE + p, x => {
  let d = ''; x.on('data', c => d += c); x.on('end', () => r(JSON.parse(d)));
}).on('error', j));
const sleep = ms => new Promise(r => setTimeout(r, ms));
let pass = 0, fail = 0;
function check(name, ok, detail) {
  if (ok) { pass++; console.log('PASS', name); }
  else { fail++; console.log('FAIL', name, JSON.stringify(detail || {})); }
}

(async () => {
  const tabs = await get('/json/list');
  const t = tabs.find(x => x.type === 'page');
  const ws = new WebSocket(t.webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r);
  let id = 0; const pending = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pending.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async e => (await send('Runtime.evaluate', { expression: e, returnByValue: true, awaitPromise: true })).result?.result?.value;
  const waitReady = async () => {
    for (let i = 0; i < 60; i++) {
      await sleep(300);
      if (await ev(`document.body.classList.contains('ready') && document.querySelectorAll('#taste-rail .rail-track .card').length>0`)) return;
    }
  };

  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: TARGET });
  await ev(`localStorage.removeItem('yj_marks_v3');true`);
  await send('Page.navigate', { url: TARGET + '&clean=1' }); await waitReady();

  const snap = await ev(`JSON.stringify({
    cards: document.querySelectorAll('#taste-rail .rail-track .card').length,
    adventures: document.querySelectorAll('#taste-rail .rail-track .card.rec-adventure').length,
    tags: [...document.querySelectorAll('#taste-rail .rail-track .card .tag.rec')].map(e=>e.textContent.trim()),
    reasons: [...document.querySelectorAll('#taste-rail .rail-track .card .rec-reason')].map(e=>e.textContent.trim()),
    nostalgia: !!document.querySelector('#nostalgia-rail:not(.hidden)'),
    noEmpty: !document.querySelector('#taste-rail .rec-empty'),
    title: document.querySelector('#taste-rail .card .title')?.textContent||''
  })`);
  const s = JSON.parse(snap);
  console.log('snapshot:', JSON.stringify(s).slice(0, 400));
  check('推荐约 10 部', s.cards >= 9 && s.cards <= 10, s);
  check('大冒险固定 2 部', s.adventures === 2, s);
  check('大冒险在第 3 / 第 7 位', await ev(`(()=>{const a=[...document.querySelectorAll('#taste-rail .rail-track .card')].map((e,i)=>e.classList.contains('rec-adventure')?i:-1).filter(i=>i>=0);return a.join(',')==='2,6'})()`), s);
  check('卡片带策略标签', s.tags.length >= 2, s);
  check('解释文案已渲染', s.reasons.filter(Boolean).length >= 2, s);
  check('游客无美好回忆专区', !s.nostalgia, s);
  check('游客不显示空状态', s.noEmpty, s);

  // 换一批：切走再回来
  await ev(`document.querySelector('[data-nav-root="discover"]').click();true`); await sleep(500);
  await ev(`document.querySelector('[data-nav-root="home"]').click();true`); await waitReady();
  const t2 = await ev(`[...document.querySelectorAll('#taste-rail .rail-track .card .title')].map(e=>e.textContent.trim()).join('|')`);
  check('每次进入换一批', t2 && t2 !== s.title, { before: s.title, after: t2.slice(0, 40) });

  // 已标记影片不再出现（标记第一部后换批）
  const firstName = await ev(`document.querySelector('#taste-rail .card .title')?.textContent?.trim()||''`);
  await ev(`(()=>{const c=document.querySelector('#taste-rail .card');const k=c?.dataset.cardKey;const s=JSON.parse(localStorage.getItem('yj_marks_v3')||'{}');if(k){s[k]={rating:'like',watched:true,updated_at:Date.now(),card:{id:k}};localStorage.setItem('yj_marks_v3',JSON.stringify(s));}return true})()`);
  await ev(`document.querySelector('[data-board="taste"]').click();true`); await waitReady();
  const stillThere = await ev(`([...document.querySelectorAll('#taste-rail .card .title')].some(e=>e.textContent.trim()===${JSON.stringify(firstName)}))`);
  check('已标记影片不再推荐', !stillThere, { firstName });

  ws.close();
  console.log(`\n通过 ${pass} / ${pass + fail}`);
  process.exit(fail ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
