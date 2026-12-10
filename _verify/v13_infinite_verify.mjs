// v1.3 全库漏斗无限流：首屏10部 + 触底游标加载 + 跨页去重 + cursor 生效 + 曾经推荐Tab
const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
for (const t of list) { if (t.type === 'page' && /8900/.test(t.url)) await fetch('http://127.0.0.1:9333/json/close/' + t.id); }
const np = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(np.webSocketDebuggerUrl);
let id = 0; const pm = new Map(); const errors = [];
ws.addEventListener('message', e => {
  const m = JSON.parse(e.data);
  if (m.id && pm.has(m.id)) { pm.get(m.id)(m); pm.delete(m.id); }
  if (m.method === 'Runtime.exceptionThrown') errors.push(m.params.exceptionDetails.text);
});
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (method, params = {}) => new Promise(res => { const n = ++id; pm.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); });
const ev = async x => {
  const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true });
  if (r.result?.exceptionDetails) return 'ERR:' + (r.result.exceptionDetails.exception?.description || r.result.exceptionDetails.text);
  return r.result?.result?.value;
};
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');
let pass = 0, fail = 0;
const ck = (n, ok, i) => { ok ? pass++ : fail++; console.log((ok ? 'PASS ' : 'FAIL ') + n, i !== undefined ? JSON.stringify(i) : ''); };

await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?v=' + Date.now() });
for (let i = 0; i < 100; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(200); }
// 等首屏推荐卡片真正渲染（真实 API 可能冷启动 2-5s）
for (let i = 0; i < 90; i++) { if ((await ev("document.querySelectorAll('#taste-grid .card').length")) >= 8) break; await w(300); }
await w(1200);

// 1. 首屏推荐加载（横版 tv 模式，主推荐区 #taste-grid）
const s0 = JSON.parse(await ev(`JSON.stringify((()=>{
  const g=document.querySelector('#taste-grid');
  return {mode:document.body.className,cards:g?g.querySelectorAll('.card').length:-1,
    sen:!!(g&&g.querySelector('#rec-sentinel')),
    keys:g?[...g.querySelectorAll('.card')].map(x=>x.dataset.cardKey):[]};
})())`));
console.log('FIRST', JSON.stringify({ mode: s0.mode, cards: s0.cards, sen: s0.sen }));
ck('首屏推荐约10部', s0.cards >= 8 && s0.cards <= 12, s0.cards);
ck('哨兵/加载提示存在（可继续加载）', s0.sen === true);

// 2. 触底滚动触发下一页（连续4次），验证无重复
let allKeys = new Set(s0.keys), rounds = [], dups = 0;
for (let r = 0; r < 4; r++) {
  await ev(`(()=>{const m=document.querySelector('#main');if(m){m.scrollTop=m.scrollHeight;m.dispatchEvent(new Event('scroll'));}return true;})()`);
  await w(1800);
  const st = JSON.parse(await ev(`JSON.stringify((()=>{
    const g=document.querySelector('#taste-grid');
    const keys=g?[...g.querySelectorAll('.card')].map(x=>x.dataset.cardKey):[];
    return {cards:keys.length,sen:!!(g&&g.querySelector('#rec-sentinel'))};
  })())`));
  const fresh = JSON.parse(await ev(`JSON.stringify([...document.querySelectorAll('#taste-grid .card')].map(x=>x.dataset.cardKey))`));
  const uniqFresh = [...new Set(fresh)];
  const add = uniqFresh.filter(k => !allKeys.has(k));
  // 重复＝DOM 中同一 cardKey 出现多次（渲染层重复），而非"与上一轮已存在的卡相同"
  dups += fresh.length - uniqFresh.length;
  uniqFresh.forEach(k => allKeys.add(k));
  rounds.push({ round: r + 1, cards: st.cards, add: add.length });
}
console.log('ROUNDS', JSON.stringify(rounds));
const lastCards = rounds[rounds.length - 1].cards;
ck('触底自动加载（卡片数增长）', lastCards > s0.cards, { first: s0.cards, last: lastCards });
ck('跨页无重复', dups === 0, { dups });
ck('连续加载累计≥30部', allKeys.size >= 30, allKeys.size);

// 3. 检查每批确有新片（至少一轮成功追加）
ck('至少一轮追加了新片', rounds.some(x => x.add > 0), rounds);

// 4. 库页「曾经推荐」Tab 存在且可切换
await ev(`(()=>{const b=document.querySelector('.nav-item[data-nav="library"]');if(b)b.click();return !!b;})()`);
await w(1200);
const lib = JSON.parse(await ev(`JSON.stringify((()=>{
  const tabs=[...document.querySelectorAll('[data-libtab]')].map(x=>x.textContent.trim());
  return {hasHistory:tabs.some(t=>t.includes('曾经推荐')),tabs};
})())`));
console.log('LIB', JSON.stringify(lib));
ck('库页含「曾经推荐」Tab', lib.hasHistory === true, lib.tabs);
if (lib.hasHistory) {
  await ev(`(()=>{const b=document.querySelector('[data-libtab="history"]');if(b)b.click();return true;})()`);
  await w(1200);
  const hist = JSON.parse(await ev(`JSON.stringify((()=>{
    const g=document.querySelector('#lib-grid')||document.querySelector('#board-grid')||document.querySelector('[id*=grid]');
    return {cards:g?g.querySelectorAll('.card').length:-1,empty:!!document.querySelector('.empty')};
  })())`));
  console.log('HISTORY', JSON.stringify(hist));
  ck('曾经推荐Tab有内容或空态', hist.cards > 0 || hist.empty === true, hist);
}

ck('无 JS 异常', errors.length === 0, errors.slice(0, 3));
console.log('RESULT', pass + '/' + (pass + fail), (fail === 0 ? 'ALL_PASS' : 'HAS_FAIL'));
ws.close();
process.exit(fail === 0 ? 0 : 1);
