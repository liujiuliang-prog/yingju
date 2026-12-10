const http = require('http');
const BASE = 'http://127.0.0.1:9225';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = []; for (let i = 0; i < 40; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300) }
  const ws = new WebSocket(targets.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j });
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id) } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })) });
  const ev = async expr => { const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true }); return r.result && r.result.exceptionDetails ? 'ERR ' + (r.result.exceptionDetails.exception.description || '').slice(0, 200) : r.result && r.result.result ? r.result.result.value : null };
  const state = `JSON.stringify({on:document.querySelector('.page.on')?.id,stored:localStorage.getItem('yj_ui_state'),navOn:[...document.querySelectorAll('#nav .item.on')].map(x=>x.dataset.page)})`;
  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: 'https://yingju-web.pages.dev/' }); await sleep(6000);
  console.log('LOAD', await ev(state));
  // 点导航"精确筛选"
  console.log('CLICK', await ev(`(()=>{const n=[...document.querySelectorAll('#nav .item')].find(x=>x.dataset.page==='filter');if(!n)return 'NO';n.click();return n.dataset.page})()`));
  await sleep(2500);
  console.log('FILTER', await ev(state));
  // 刷新
  await send('Page.reload', { ignoreCache: false }); await sleep(6500);
  console.log('RELOAD', await ev(state));
  await sleep(2500);
  console.log('LATER', await ev(state));
  ws.close();
})().catch(e => { console.error(e); process.exit(1) });
