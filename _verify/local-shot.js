const http = require('http');
const fs = require('fs');
const path = require('path');
const BASE = 'http://127.0.0.1:9223';
function get(pathname) {
  return new Promise((res, rej) => {
    http.get(BASE + pathname, r => {
      let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } });
    }).on('error', rej);
  });
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = [];
  for (let i = 0; i < 40; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300); }
  const page = targets.find(t => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let id = 0; const pending = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pending.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.result && r.result.exceptionDetails) return 'ERR ' + JSON.stringify(r.result.exceptionDetails.exception.description).slice(0, 300);
    return r.result && r.result.result ? r.result.result.value : null;
  };
  const meta = fs.readFileSync('_verify/meta.json', 'utf8');
  const facets = fs.readFileSync('_verify/facets.json', 'utf8');
  const fileUrl = 'file:///' + path.resolve('_verify/yingju-web.pages.dev.html').replace(/\\/g, '/');
  await send('Page.enable'); await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: 1106, height: 625, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: fileUrl });
  await sleep(2500);
  const inject = `(()=>{
    document.body.classList.add('ready');
    ['#boot','#auth','#cold','#detail','#overlay'].forEach(s=>{const el=document.querySelector(s);if(el){el.style.display='none';el.classList.remove('on')}});
    document.querySelectorAll('.page').forEach(p=>p.classList.remove('on'));
    const fp=document.querySelector('#page-filter'); if(fp)fp.classList.add('on');
    S.meta=${meta}; S.facets=${facets};
    renderFilter();
    return JSON.stringify({btns:document.querySelectorAll('#fpanel .fbtn').length,
      ranges:document.querySelectorAll('#fpanel input[type=range]').length,
      h:document.querySelector('#fpanel').getBoundingClientRect().height,
      text:document.querySelector('#fpanel').innerText.slice(0,300)});
  })()`;
  console.log('INJECT', await ev(inject));
  await sleep(600);
  let shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
  fs.writeFileSync('_verify/filter-closed.png', Buffer.from(shot.result.data, 'base64'));
  // 展开一个细分题材按钮看下拉
  console.log('OPEN', await ev(`(()=>{const b=[...document.querySelectorAll('#fpanel .fbtn')].find(x=>x.textContent.includes('节奏'));if(!b)return 'NOTFOUND';b.click();return b.textContent.trim()})()`));
  await sleep(500);
  shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
  fs.writeFileSync('_verify/filter-open.png', Buffer.from(shot.result.data, 'base64'));
  console.log('SAVED 2 screenshots');
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
