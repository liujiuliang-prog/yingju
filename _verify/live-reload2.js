const http = require('http'); const fs = require('fs');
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
  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: 'https://yingju-web.pages.dev/' }); await sleep(4000);
  console.log('LOAD', await ev(`JSON.stringify({title:document.title,body:document.body.className,boot:document.querySelector('#boot')?.className,page:goto && document.querySelector(".page.on")?.id.replace("page-",""),on:document.querySelector('.page.on')?.id})`));
  console.log('GOTO', await ev(`(()=>{goto('filter');saveUIState();return JSON.stringify({page:goto && document.querySelector(".page.on")?.id.replace("page-",""),stored:localStorage.getItem('yj_ui_state')})})()`));
  await sleep(1500);
  console.log('BEFORE', await ev(`JSON.stringify({page:goto && document.querySelector(".page.on")?.id.replace("page-",""),on:document.querySelector('.page.on')?.id})`));
  await send('Page.reload', { ignoreCache: false }); await sleep(5000);
  console.log('AFTER', await ev(`JSON.stringify({page:goto && document.querySelector(".page.on")?.id.replace("page-",""),on:document.querySelector('.page.on')?.id,stored:localStorage.getItem('yj_ui_state'),body:document.body.className,boot:document.querySelector('#boot')?.className})`));
  await sleep(2000);
  console.log('LATER', await ev(`JSON.stringify({page:goto && document.querySelector(".page.on")?.id.replace("page-",""),on:document.querySelector('.page.on')?.id})`));
  ws.close();
})().catch(e => { console.error(e); process.exit(1) });
