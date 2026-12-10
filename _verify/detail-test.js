const http = require('http');
const BASE = 'http://127.0.0.1:9226';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = []; for (let i = 0; i < 40; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300) }
  const ws = new WebSocket(targets.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j });
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id) } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })) });
  const ev = async expr => { const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true }); return r.result && r.result.exceptionDetails ? 'ERR ' + (r.result.exceptionDetails.exception.description || '').slice(0, 160) : r.result && r.result.result ? r.result.result.value : null };
  const state = `JSON.stringify({detailOn:document.querySelector('#detail').classList.contains('on'),cards:document.querySelectorAll('#d-videos .vcard').length,withThumb:[...document.querySelectorAll('#d-videos .vcard')].filter(c=>(c.style.backgroundImage||'').includes('http')).length,playing:document.querySelectorAll('#d-videos .vcard.playing iframe').length,firstBg:(document.querySelector('#d-videos .vcard')?.style.backgroundImage||'').slice(0,60)})`;
  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: 'https://yingju-web.pages.dev/' }); await sleep(7000);
  // 用首张推荐卡点开详情
  console.log('OPEN   ', await ev(`(()=>{const c=document.querySelector('#grid-rec .card');if(!c)return 'NO-CARD';c.click();return 'opened'})()`));
  await sleep(4000);
  console.log('DETAIL ', await ev(state));
  // 点第一个视频卡片，检查只在卡内嵌 iframe，不黑屏
  console.log('CLICKVC', await ev(`(()=>{const c=document.querySelector('#d-videos .vcard');if(!c)return 'NO-VCARD';c.click();return 'clicked'})()`));
  await sleep(2500);
  console.log('PLAYING', await ev(state));
  ws.close();
})().catch(e => { console.error(e); process.exit(1) });
