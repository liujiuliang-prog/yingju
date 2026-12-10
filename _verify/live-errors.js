const http = require('http'); const fs = require('fs');
const BASE = 'http://127.0.0.1:9225';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = []; for (let i = 0; i < 40; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300) }
  const ws = new WebSocket(targets.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j });
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id) }
    if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') console.log('CONSOLE_ERR', JSON.stringify(m.params.args.map(a => a.value || a.description)).slice(0, 400));
    if (m.method === 'Runtime.exceptionThrown') console.log('EXCEPTION', JSON.stringify(m.params.exceptionDetails.exception && m.params.exceptionDetails.exception.description).slice(0, 500));
  };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })) });
  const ev = async expr => { const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true }); return r.result && r.result.exceptionDetails ? 'ERR ' + (r.result.exceptionDetails.exception.description || '').slice(0, 200) : r.result && r.result.result ? r.result.result.value : null };
  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: 'https://yingju-web.pages.dev/' }); await sleep(7000);
  console.log('STATE', await ev(`JSON.stringify({ready:document.body.className,scripts:[...document.scripts].map(s=>s.src||'inline').slice(0,5),typeofS:typeof window.S,globals:typeof window.goto})`));
  console.log('DOM', await ev(`JSON.stringify({boot:document.querySelector('#boot')?.className,grid:document.querySelector('#grid-rec')?.innerHTML.length,nav:getComputedStyle(document.querySelector('#nav')).display})`));
  ws.close();
})().catch(e => { console.error(e); process.exit(1) });
