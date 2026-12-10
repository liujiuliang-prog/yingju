const PORT = process.argv[2] || '9341';
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const p = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl) || list.find(t => t.webSocketDebuggerUrl);
const ws = new WebSocket(p.webSocketDebuggerUrl);
let id = 0; const pend = new Map(); const errs = [];
ws.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } else if (m.method === 'Runtime.exceptionThrown') errs.push((m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text || '').slice(0, 200)); });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (method, params = {}) => new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); });
const ev = async x => { const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true }); return r.result?.result?.value ?? (r.result?.exceptionDetails ? 'EXC:' + (r.result.exceptionDetails.exception?.description || '').slice(0, 150) : ''); };
const w = ms => new Promise(r => setTimeout(r, ms));
async function waitFor(expr, pred, tries = 40, gap = 500) { for (let i = 0; i < tries; i++) { const v = await ev(expr); if (pred(v)) return v; await w(gap); } return await ev(expr); }
await send('Runtime.enable'); await send('Page.enable');
const R = {};
await send('Emulation.setDeviceMetricsOverride', { width: 412, height: 915, deviceScaleFactor: 1, mobile: true });
await send('Page.navigate', { url: 'https://yingju-web.pages.dev/?mode=mobile' });
R.bodyReady = await waitFor("document.body.classList.contains('ready')", v => v === true, 40, 500);
R.bodyMobile = await ev("document.body.classList.contains('mobile')");
// 去发现页
await ev("document.querySelector('[data-nav=discover]')?.click()");
R.cardCount = await waitFor("document.querySelectorAll('.card').length", v => typeof v === 'number' && v > 0, 40, 500);
R.clicked = await ev("(()=>{const c=document.querySelector('.card');if(!c)return false;c.click();return true;})()");
R.detailOpen = await waitFor("document.getElementById('detail-overlay').classList.contains('on')", v => v === true, 20, 400);
R.detail = await ev(`(()=>{const q=s=>document.querySelector('#detail-box '+s);if(!q('.detail-info'))return {empty:true};const h2=q('.detail-info h2');const cs=getComputedStyle;return {
  title:h2?.textContent, titleW:Math.round(h2?.getBoundingClientRect().width||0), titleH:Math.round(h2?.getBoundingClientRect().height||0), titleFont:cs(h2).fontSize,
  bodyDisplay:cs(q('.detail-body')).display,
  posterW:Math.round(q('.detail-poster')?.getBoundingClientRect().width||0),
  meta:q('.detail-meta')?.textContent.trim(),
  directorPills:q('#crew-directors')?.querySelectorAll('.pill').length,
  castPills:q('#crew-cast')?.querySelectorAll('.pill').length,
  synopsisLen:(q('.detail-synopsis')?.textContent||'').length,
  actionBtns:document.querySelectorAll('#detail-box .action-btn').length
};})()`);
const fs = await import('fs');
const shot = await send('Page.captureScreenshot', { format: 'png' });
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/detail_live_mobile.png', Buffer.from(shot.result.data, 'base64'));
R.exceptions = errs;
console.log('DETAIL LIVE:', JSON.stringify(R, null, 2));
ws.close();
