const http = require('http');
const BASE = 'http://127.0.0.1:9333';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => {
  let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } });
}).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = [];
  for (let i = 0; i < 50; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300); }
  const page = targets.find(t => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    return r.result && r.result.exceptionDetails ? 'ERR ' + (r.result.exceptionDetails.exception.description || '').slice(0, 200)
      : r.result && r.result.result ? r.result.result.value : null;
  };
  const state = `JSON.stringify({page:document.querySelector('.page.on')?.id,
    cats:[...document.querySelectorAll('#cat-nav .cat')].map(x=>x.textContent.trim()),
    soon:document.querySelectorAll('#cat-nav .cat small').length,
    fbtns:[...document.querySelectorAll('#fpanel .fbtn')].map(x=>x.textContent.trim()),
    labels:[...document.querySelectorAll('#fpanel .fslabel')].map(x=>x.textContent.trim()),
    count:document.querySelector('#f-count')?.textContent.trim(),
    cards:document.querySelectorAll('#f-grid .card').length,
    wrapHost:document.querySelector('#filter-wrap')?.parentElement?.id || document.querySelector('#filter-wrap')?.parentElement?.className})`;
  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: 'http://127.0.0.1:8900/' });
  await sleep(9000);
  console.log('BOOT   ', await ev(`document.querySelector('#boot-langs')?.children.length`));
  await ev(`document.querySelector('#boot-go')?.click()`);
  await sleep(600);
  console.log('CATS   ', await ev(`JSON.stringify([...document.querySelectorAll('#cat-nav .cat')].map(x=>x.textContent.trim()))`));
  await ev(`[...document.querySelectorAll('#cat-nav .cat')].find(x=>x.dataset.cat==='series')?.click()`);
  await sleep(5000);
  console.log('SERIES ', await ev(state));
  await ev(`document.querySelector('#fpanel .fsel[data-g="wgenres"] .fbtn')?.click()`);
  await sleep(300);
  console.log('GENRES ', await ev(`JSON.stringify([...document.querySelectorAll('#fpanel .fsel[data-g="wgenres"] .chip')].map(x=>x.textContent.trim()))`));
  await ev(`(()=>{const c=[...document.querySelectorAll('#fpanel .fsel[data-g="wgenres"] .chip')];c[0]?.click();return c.length})()`);
  await sleep(2500);
  console.log('PICK1  ', await ev(state));
  await ev(`document.querySelector('#fpanel .fsel[data-g="wcountries"] .fbtn')?.click()`);
  await sleep(300);
  console.log('COUNTRY', await ev(`JSON.stringify([...document.querySelectorAll('#fpanel .fsel[data-g="wcountries"] .chip')].slice(0,8).map(x=>x.textContent.trim()))`));
  await ev(`[...document.querySelectorAll('#cat-nav .cat')].find(x=>x.dataset.cat==='variety')?.click()`);
  await sleep(5000);
  console.log('VARIETY', await ev(state));
  await ev(`localStorage.setItem('yj_lang','zh-HK');location.reload()`);
  await sleep(9000);
  await ev(`document.querySelector('#boot-go')?.click()`);
  await sleep(500);
  console.log('HKBOOT ', await ev(`JSON.stringify([...document.querySelectorAll('#boot-langs .bl')].map(x=>x.textContent.trim()))`));
  await ev(`[...document.querySelectorAll('#cat-nav .cat')].find(x=>x.dataset.cat==='series')?.click()`);
  await sleep(4000);
  console.log('HKSERIES', await ev(state));
  console.log('HKTEXT ', await ev(`JSON.stringify({filter:document.querySelector('#btn-filter-pop')?.textContent.trim(),search:document.querySelector('#q-top')?.placeholder,lang:document.querySelector('#lang-sel')?.value})`));
  await send('Page.captureScreenshot', { format: 'png' }).then(r => {
    require('fs').writeFileSync('_verify/hk-series.png', Buffer.from(r.result.data, 'base64'));
  });
  process.exit(0);
})();
