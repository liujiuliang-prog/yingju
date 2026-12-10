// v0.9.0：详情渲染（真实头像/链接/地区/简介/心形）+ 推荐换批不耗尽 端到端
const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
for (const t of list) { if (t.type === 'page' && /8900/.test(t.url)) await fetch('http://127.0.0.1:9333/json/close/' + t.id); }
const np = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(np.webSocketDebuggerUrl);
let id = 0; const pm = new Map();
ws.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id && pm.has(m.id)) { pm.get(m.id)(m); pm.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (m, p = {}) => new Promise(res => { const n = ++id; pm.set(n, res); ws.send(JSON.stringify({ id: n, method: m, params: p })); });
const ev = async x => { const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return 'ERR:' + (r.result.exceptionDetails.exception?.description || ''); return r.result?.result?.value; };
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');
let pass = 0, fail = 0;
const ck = (n, ok, i) => { (ok ? pass++ : fail++); console.log((ok ? 'PASS ' : 'FAIL ') + n, i !== undefined ? JSON.stringify(i) : ''); };

await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?mode=tv&v=' + Date.now() });
for (let i = 0; i < 60; i++) { if (await ev("document.body.classList.contains('ready')") === true) break; await w(200); }
await ev(`localStorage.removeItem('yj_rec_seen_v1')`);
for (let i = 0; i < 60; i++) { if (await ev(`document.querySelectorAll('#page-home .card').length`) > 0) break; await w(300); }
await w(2800); // v1.3 详情 API 冷启动

// ===== 首页推荐首批 =====
const first = await ev(`document.querySelectorAll('#page-home .card').length`);
console.log('FIRST_BATCH', first);
ck('首页首批推荐约12部', first >= 10, first);

// ===== 详情：点首页第一张卡（肖申克，数据完整）=====
await ev(`document.querySelector('#page-home .card')?.click()`);
for (let i = 0; i < 15; i++) { if (await ev(`document.querySelectorAll('#crew-cast [data-crew-name]').length`) > 0) break; await w(300); }
const r = JSON.parse(await ev(`JSON.stringify({
  on:document.querySelector('#detail-overlay').classList.contains('on'),
  h2:document.querySelector('#detail-box h2')?.textContent,
  syn:(document.querySelector('#detail-box .detail-synopsis')?.textContent||'').slice(0,30),
  meta:document.querySelector('#detail-box .detail-meta')?.textContent,
  cast:document.querySelectorAll('#crew-cast [data-crew-name]').length,
  avatars:document.querySelectorAll('#crew-cast .crew-av img').length,
  links:document.querySelectorAll('#crew-cast [data-crew-open]').length,
  plains:document.querySelectorAll('#crew-cast .crew-name.plain').length,
  hearts:document.querySelectorAll('#crew-cast [data-crew-like]').length,
  noAbbr:[...document.querySelectorAll('#crew-cast .crew-av')].every(a=>a.querySelector('img'))
})`));
console.log('DETAIL', JSON.stringify(r));
ck('详情正常打开', r.on === true, r.on);
ck('演职员有内容(结构化)', r.cast >= 5, r.cast);
ck('演员显示真实头像而非缩写', r.avatars >= 5 && r.noAbbr, { avatars: r.avatars, noAbbr: r.noAbbr });
ck('有资料演员加链接', r.links >= 5, { links: r.links, plains: r.plains });
ck('详情显示地区', /·/.test(r.meta) && r.meta.length > 20, r.meta);
ck('详情显示简介', r.syn.length > 5 && !/简介/.test(r.syn.slice(0,6)), r.syn);
ck('种子库影人有心形', r.hearts >= 1, r.hearts);

// 关闭详情（返回键）
await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
await w(500);
ck('返回键关闭详情', await ev(`!document.querySelector('#detail-overlay').classList.contains('on')`), true);

// ===== 换一批连续 6 次，每次都有内容 =====
const counts = [];
for (let i = 0; i < 6; i++) {
  if (i > 0) {
    // 走 flyout 的换一批按钮
    await ev(`(function(){var b=document.querySelector('[data-mpath="recommend/refresh"]');if(b)b.click();})()`);
    await w(500);
    for (let k = 0; k < 20; k++) { if (await ev(`document.querySelectorAll('#page-home .card').length`) >= 8) break; await w(300); }
  }
  counts.push(await ev(`document.querySelectorAll('#page-home .card').length`));
}
console.log('REFRESH_COUNTS', JSON.stringify(counts));
ck('连续换批每批都有约12部', counts.every(n => n >= 8), counts);

console.log('\nRESULT ' + pass + '/' + (pass + fail));
process.exit(fail ? 1 : 0);
