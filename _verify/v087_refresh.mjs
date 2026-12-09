// v0.8.7 验证：换一批每次全新，且刷新页面后仍排除历史曝光
const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
for (const t of list) if (t.type === 'page' && /8900/.test(t.url)) await fetch('http://127.0.0.1:9333/json/close/' + t.id);
const np = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(np.webSocketDebuggerUrl); let id = 0; const pm = new Map();
ws.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id && pm.has(m.id)) { pm.get(m.id)(m); pm.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (m, p = {}) => new Promise(res => { const n = ++id; pm.set(n, res); ws.send(JSON.stringify({ id: n, method: m, params: p })); });
const ev = async x => { const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return 'ERR:' + (r.result.exceptionDetails.exception?.description || ''); return r.result?.result?.value; };
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');
let pass = 0, fail = 0; const ck = (n, ok, i) => { if (ok === true) { pass++; console.log('PASS', n); } else { fail++; console.log('FAIL', n, JSON.stringify(i)); } };
const keys = async () => JSON.parse(await ev(`JSON.stringify([...document.querySelectorAll('#page-home .card')].map(c=>c.dataset.cardKey))`));
async function ready() {
  for (let i = 0; i < 80; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(250); }
  for(let i=0;i<40;i++){const n=await ev(`document.querySelectorAll('#page-home .card').length`);if(n>0)break;await w(250);}
  await w(500);
}
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?mode=tv&v=' + Date.now() });
await ready();
await ev(`localStorage.removeItem('yj_rec_seen_v1');localStorage.removeItem('yj_prefs');localStorage.removeItem('yj_auth_token');localStorage.removeItem('yj_auth_user')`);
await send('Page.reload', { ignoreCache: true }); await ready();

const a = await keys(); console.log('BATCH_A', JSON.stringify(a), 'MPATHS', await ev(`JSON.stringify([...document.querySelectorAll('[data-mpath]')].map(b=>b.dataset.mpath).slice(0,25))`));
ck('首批有卡片', a.length > 0, a);

// 逐级展开左侧主页 → 推荐，再点「换一批」
for (const p of ['recommend']) {
  await ev(`(function(){var b=document.querySelector('[data-mpath="${p}"]');if(b&&b.getAttribute('aria-expanded')!=='true')b.click();})()`);
  await w(220);
}
const clicked = await ev(`(function(){var b=document.querySelector('[data-mpath="recommend/refresh"]');if(b){b.click();return true;}return false;})()`);
console.log('REFRESH_CLICKED', clicked);
for(let i=0;i<40;i++){const n=await ev(`document.querySelectorAll('#page-home .card').length`);if(n>0)break;await w(250);}
await w(500);
const b = await keys(); console.log('BATCH_B', JSON.stringify(b));
const overlap = a.filter(x => b.includes(x));
ck('换一批与上一批无重复', clicked === true && b.length > 0 && overlap.length === 0, { overlap, a, b });

// 刷新页面（不清历史），推荐仍应换批
await send('Page.reload', { ignoreCache: true }); await ready();
const c = await keys(); console.log('BATCH_C', JSON.stringify(c));
const overlap2 = c.filter(x => a.includes(x) || b.includes(x));
ck('重新进入仍不重复历史批次', c.length > 0 && overlap2.length === 0, { overlap2, c });
const seen = JSON.parse(await ev(`localStorage.getItem('yj_rec_seen_v1')||'[]'`));
ck('曝光历史已持久化', seen.length >= a.length + b.length, seen.length);

console.log('RESULT pass=' + pass + ' fail=' + fail);
process.exit(fail ? 1 : 0);
