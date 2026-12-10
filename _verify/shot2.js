const http = require('http');
const fs = require('fs');
const path = require('path');
const BASE = 'http://127.0.0.1:9224';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = []; for (let i = 0; i < 40; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300) }
  const ws = new WebSocket(targets.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j });
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id) } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })) });
  const ev = async expr => { const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true }); return r.result && r.result.exceptionDetails ? 'ERR ' + (r.result.exceptionDetails.exception.description || '').slice(0, 250) : r.result && r.result.result ? r.result.result.value : null };
  const meta = fs.readFileSync('_verify/meta.json', 'utf8');
  const facets = fs.readFileSync('_verify/facets.json', 'utf8');
  const fileUrl = 'file:///' + path.resolve('yingju-demo/static/index.html').replace(/\\/g, '/');
  await send('Page.enable'); await send('Runtime.enable');
  // 手机竖版 390x844
  await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true });
  await send('Page.navigate', { url: fileUrl }); await sleep(2200);
  const inject = `(()=>{
    document.body.classList.add('ready');
    ['#boot','#auth','#cold','#detail','#overlay'].forEach(s=>{const el=document.querySelector(s);if(el){el.style.display='none';el.classList.remove('on')}});
    document.querySelectorAll('.page').forEach(p=>p.classList.remove('on'));
    document.querySelector('#page-filter').classList.add('on');
    S.meta=${meta}; S.facets=${facets}; localStorage.clear(); S.open=new Set();
    renderFilter();
    return JSON.stringify({btns:document.querySelectorAll('#fpanel .fbtn').length,
      hideBtns:document.querySelectorAll('#fpanel .fchip').length,
      smalls:document.querySelectorAll('#fpanel .chip small').length,
      h:document.querySelector('#fpanel').getBoundingClientRect().height,
      text:document.querySelector('#fpanel').innerText.slice(0,220)});
  })()`;
  console.log('INJECT', await ev(inject));
  await sleep(400);
  let shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
  fs.writeFileSync('_verify/mobile-closed.png', Buffer.from(shot.result.data, 'base64'));
  // 打开靠右的「尺度」下拉，验证不越界、在最上层
  console.log('OPEN', await ev(`(()=>{const b=[...document.querySelectorAll('#fpanel .fbtn')].find(x=>x.textContent.includes('尺度'));if(!b)return 'NOTFOUND';b.click();const m=b.parentElement.querySelector('.fmenu');const r=m.getBoundingClientRect();return JSON.stringify({left:r.left,top:r.top,right:r.right,bottom:r.bottom,display:getComputedStyle(m).display,pos:getComputedStyle(m).position,z:getComputedStyle(m).zIndex,w:innerWidth,h:innerHeight})})()`));
  await sleep(400);
  shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
  fs.writeFileSync('_verify/mobile-open.png', Buffer.from(shot.result.data, 'base64'));
  console.log('SAVED');
  ws.close();
})().catch(e => { console.error(e); process.exit(1) });
