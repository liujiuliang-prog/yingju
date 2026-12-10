const http = require('http');
const fs = require('fs');
const BASE = 'http://127.0.0.1:9223';
function get(path) {
  return new Promise((res, rej) => {
    http.get(BASE + path, r => {
      let d = '';
      r.on('data', c => d += c);
      r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } });
    }).on('error', rej);
  });
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = [];
  for (let i = 0; i < 40; i++) {
    try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {}
    await sleep(300);
  }
  const page = targets.find(t => t.type === 'page');
  if (!page) throw new Error('no chrome page target');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let id = 0;
  const pending = new Map();
  ws.onmessage = e => {
    const m = JSON.parse(e.data);
    if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
  };
  const send = (method, params = {}) => new Promise(r => {
    const i = ++id; pending.set(i, r); ws.send(JSON.stringify({ id: i, method, params }));
  });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    return r.result && r.result.result ? r.result.result.value : null;
  };
  await send('Page.enable');
  await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: 'https://yingju-web.pages.dev/' });
  for (let i = 0; i < 80; i++) {
    const st = await ev('document.readyState');
    if (st === 'complete') break;
    await sleep(500);
  }
  await sleep(2000);
  console.log('BODY', await ev('document.body.className'));
  console.log('NAV', await ev(`[...document.querySelectorAll('#nav .item')].map(x=>({p:x.dataset.page,t:x.textContent.trim()})).filter(x=>x.t).slice(0,8)`));
  // 进入筛选页：优先用 data-page，其次文字匹配
  console.log('CLICK', await ev(`(()=>{const a=[...document.querySelectorAll('#nav [data-page],#nav .item')];const t=a.find(x=>x.dataset.page==='filter')||a.find(x=>x.textContent.includes('精确筛选'));if(!t)return 'NOTFOUND';t.click();return t.textContent.trim()})()`));
  await sleep(3000);
  console.log('PANEL', await ev(`(()=>{const fp=document.querySelector('#fpanel');if(!fp)return 'NOFP';return JSON.stringify({len:fp.innerHTML.length,btns:fp.querySelectorAll('.fbtn').length,ranges:fp.querySelectorAll('input[type=range]').length,text:fp.innerText.slice(0,260)})})()`));
  console.log('PAGE', await ev(`document.querySelector('.page.on')?document.querySelector('.page.on').id:'none'`));
  const shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
  fs.writeFileSync('_verify/filter.png', Buffer.from(shot.result.data, 'base64'));
  console.log('SAVED _verify/filter.png');
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
