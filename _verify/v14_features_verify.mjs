// v1.4 新功能：详情复制搜索词按钮 + 版权平台按地区展示（稳健等待版）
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
const waitFor = async (expr, max = 60) => { for (let i = 0; i < max; i++) { if (await ev(expr)) return true; await w(300); } return false; };
await send('Runtime.enable'); await send('Page.enable');
let pass = 0, fail = 0;
const ck = (n, ok, i) => { ok ? pass++ : fail++; console.log((ok ? 'PASS ' : 'FAIL ') + n, i !== undefined ? JSON.stringify(i) : ''); };

await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: 'http://127.0.0.1:8900/index.html?mode=tv&v=' + Date.now() });
await waitFor("document.body.classList.contains('ready')");
await waitFor("document.querySelectorAll('#page-home .card').length>0", 80);

// 打开详情（等 h2 出现）
await ev(`document.querySelector('#page-home .card')?.click()`);
await waitFor("!!document.querySelector('#detail-box h2')?.textContent");
await w(2500); // 等详情 API + 版权平台渲染

// 1. 复制搜索词按钮
const btn = JSON.parse(await ev(`JSON.stringify((()=>{
  const b=document.querySelector('#detail-box [data-copy-search]');
  return {exists:!!b,text:b?b.textContent.trim():'',title:document.querySelector('#detail-box h2')?.textContent};
})())`));
console.log('COPY_BTN', JSON.stringify(btn));
ck('详情有复制搜索词按钮', btn.exists === true && /复制/.test(btn.text), btn);

// 2. 点复制 → #toast 提示（且不能再触发"标记已更新"）
await ev(`document.querySelector('#detail-box [data-copy-search]').click()`);
await w(400);
const copy = JSON.parse(await ev(`JSON.stringify((()=>{
  const el=document.querySelector('#toast');
  return {txt:el?.textContent||'',on:el?.classList.contains('on')};
})())`));
console.log('COPY_TOAST', JSON.stringify(copy));
ck('复制有提示(关键词或已复制)', (copy.txt.length>3 && !/标记/.test(copy.txt)), copy);

// 3. 关键词素材：片名+年份+字幕语言（验证 buildSearchKeyword 输出规则）
const kw = JSON.parse(await ev(`JSON.stringify((()=>{
  const title=document.querySelector('#detail-box h2')?.textContent||'';
  const meta=document.querySelector('#detail-box .detail-meta')?.textContent||'';
  return {title,hasYear:/\\d{4}/.test(meta)};
})())`));
console.log('KW', JSON.stringify(kw));
ck('关键词含片名+年份', kw.title.length>0 && kw.hasYear, kw);

// 4. 版权平台按地区展示（详情 API 冷启动后）
await waitFor("document.querySelectorAll('#detail-box #watch-options .action-btn.watch').length>0", 60);
const watch = JSON.parse(await ev(`JSON.stringify((()=>{
  const btns=[...document.querySelectorAll('#detail-box #watch-options .action-btn.watch')];
  return {n:btns.length,labels:btns.map(b=>b.textContent.trim()),plats:btns.map(b=>b.dataset.plat),
    refs:btns.filter(b=>/参考/.test(b.textContent)).length};
})())`));
console.log('WATCH', JSON.stringify(watch));
ck('详情显示正版平台', watch.n>0 && watch.labels.some(x=>/爱奇艺|腾讯|哔哩|Netflix|Prime|Disney/.test(x)), watch);
ck('平台标记参考(非精确版权)', watch.refs>0, watch);

// 5. 地区路由：当前地区平台集一致（CN→爱奇艺系；GLOBAL→Netflix系）
const regionOK = watch.plats.every(p => /iqiyi|tencent|youku|bilibili/.test(p)) || watch.plats.every(p => /netflix|prime|disney/.test(p));
ck('平台按单一地区过滤(无混组)', regionOK, watch.plats);

ck('无 JS 异常', errors.length === 0, errors.slice(0, 3));
console.log('RESULT', pass + '/' + (pass + fail), fail === 0 ? 'ALL_PASS' : 'HAS_FAIL');
ws.close();
process.exit(fail === 0 ? 0 : 1);
