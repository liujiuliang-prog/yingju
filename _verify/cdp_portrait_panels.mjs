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
await waitFor("document.body.classList.contains('ready')", v => v === true, 40, 500);
// 发现页
await ev("document.querySelector('[data-nav=discover]')?.click()");
await waitFor("document.querySelectorAll('.card').length", v => typeof v === 'number' && v > 0, 40, 500);
// 打开筛选弹窗
R.filterBtn = await ev("(()=>{const bs=[...document.querySelectorAll('button')];const b=bs.find(x=>x.textContent.trim()==='筛选');if(b){b.click();return true}return false})()");
await w(800);
R.filter = await ev(`(()=>{const ov=document.getElementById('filter-overlay');const dlg=document.getElementById('filter-panel');if(!ov.classList.contains('on'))return {open:false};const cs=getComputedStyle;const body=dlg.querySelector('.fd-body');return {
 open:true, dlgW:Math.round(dlg.getBoundingClientRect().width), vw:innerWidth,
 dlgRadius:cs(dlg).borderRadius, ovAlign:cs(ov).alignItems,
 bodyOverflow:body?cs(body).overflowY:'', bodyMaxH:body?cs(body).maxHeight:'',
 applyVisible:(()=>{const b=dlg.querySelector('#fd-apply')||[...dlg.querySelectorAll('button')].find(x=>x.textContent.includes('查看结果'));if(!b)return false;const r=b.getBoundingClientRect();return r.top>=0&&r.bottom<=innerHeight})()
};})()`);
// 截图筛选弹窗
const fs = await import('fs');
let shot = await send('Page.captureScreenshot', { format: 'png' });
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/portrait_filter.png', Buffer.from(shot.result.data, 'base64'));
// 关闭筛选，开菜单（支持/更多）
await ev("document.getElementById('filter-overlay').classList.remove('on')");
await w(300);
R.exceptions = errs;
console.log('PORTRAIT PANELS:', JSON.stringify(R, null, 2));
ws.close();
