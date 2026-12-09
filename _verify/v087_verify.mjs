// v0.8.7 验证：发现页筛选顺序 / 年份两端刻度 / 账号偏好设置 UI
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
const clickVisible = sel => ev(`(function(){var b=[...document.querySelectorAll('${sel}')].find(x=>x.offsetParent!==null);if(b)b.click();return !!b;})()`);
let pass = 0, fail = 0; const ck = (n, ok, i) => { if (ok === true) { pass++; console.log('PASS', n); } else { fail++; console.log('FAIL', n, JSON.stringify(i)); } };

await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?mode=tv&v=' + Date.now() });
for (let i = 0; i < 80; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(200); }
await w(600);

// 发现页与筛选面板
await clickVisible('[data-nav=discover]'); await w(1400);
let r = JSON.parse(await ev(`(function(){
  var out={panel:!!document.querySelector('#filter-panel'),keys:[]};
  document.querySelectorAll('[data-acc-toggle]').forEach(b=>out.keys.push(b.dataset.accToggle));
  return JSON.stringify(out);})()`));
console.log('ACC_ORDER', JSON.stringify(r));
const want = ['type', 'regions', 'langTags', 'genres', 'year', 'sort'];
ck('筛选分组顺序正确', JSON.stringify(r.keys) === JSON.stringify(want), r.keys);

// 年份刻度：只显示两端，拖动后更新
r = JSON.parse(await ev(`(function(){var t=document.querySelectorAll('.yr-ticks span');
  return JSON.stringify({n:t.length,a:t[0]?.textContent,b:t[1]?.textContent});})()`));
console.log('TICKS', JSON.stringify(r));
ck('年份刻度仅两端两个', r.n === 2 && !!r.a && !!r.b, r);

await ev(`(function(){var hi=document.querySelector('#year-hi');if(!hi)return;hi.value=10;hi.dispatchEvent(new Event('input',{bubbles:true}));})()`);
await w(350);
r = JSON.parse(await ev(`(function(){var t=document.querySelectorAll('.yr-ticks span');
  return JSON.stringify({n:t.length,b:t[1]?.textContent,label:document.querySelector('#year-range-label')?.textContent});})()`));
console.log('TICKS_AFTER', JSON.stringify(r));
ck('拖动后只更新右端刻度', r.n === 2 && r.b !== '' && r.b !== '2026' && String(r.label).includes(r.b), r);

// 语言标题不带「字幕」
r = await ev(`(function(){var b=[...document.querySelectorAll('[data-acc-toggle]')].find(x=>x.dataset.accToggle==='langTags');return b?b.textContent.trim():'';})()`);
console.log('LANG_TITLE', r);
ck('语言标题不含字幕', !!r && !String(r).includes('字幕') && !String(r).includes('字幕墙'), r);

// 账号偏好 UI（一次性测试账号）
const tu = JSON.parse(await (await import('node:fs/promises')).readFile('_verify/_tmp_test_user.json', 'utf8'));
await ev(`localStorage.setItem('yj_auth_token',${JSON.stringify(tu.token)});localStorage.setItem('yj_auth_user',${JSON.stringify(JSON.stringify({id:tu.user_id,username:tu.username}))});`);
await send('Page.reload', { ignoreCache: true });
for (let i = 0; i < 80; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(200); }
await w(600);
await ev(`[...document.querySelectorAll('[data-nav=settings]')].forEach(b=>b.click())`); await w(9500);
r = JSON.parse(await ev(`(function(){var out={modes:[],watch:[],save:!!document.querySelector('#ac-pref-save')};
  document.querySelectorAll('.ac-rec-mode').forEach(b=>out.modes.push(b.dataset.recMode));
  document.querySelectorAll('.ac-watched-show').forEach(b=>out.watch.push(b.dataset.hideWatched));
  return JSON.stringify(out);})()`));
console.log('PREFS_UI', JSON.stringify(r));
ck('严格/宽松按钮存在', r.modes.includes('strict') && r.modes.includes('loose'), r);
ck('已看显示/不显示按钮存在', r.watch.includes('0') && r.watch.includes('1') && r.save, r);

await ev(`(function(){var b=document.querySelector('.ac-rec-mode[data-rec-mode="strict"]');if(b)b.click();
  var h=document.querySelector('.ac-watched-show[data-hide-watched="1"]');if(h)h.click();
  var s=document.querySelector('#ac-pref-save');if(s)s.click();})()`);
await w(500);
r = JSON.parse(await ev(`localStorage.getItem('yj_prefs')||'{}'`));
console.log('PREFS_SAVED', JSON.stringify(r));
ck('偏好写入本地缓存', r.rec_mode === 'strict' && r.hide_watched === true, r);

console.log('RESULT pass=' + pass + ' fail=' + fail);
process.exit(fail ? 1 : 0);
