const PORT = '9334';
const NAV = 'https://yingju-web.pages.dev/';
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl) || list.find(t => t.webSocketDebuggerUrl);
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map(); const errs = [];
ws.addEventListener('message', ev => {
  const m = JSON.parse(ev.data);
  if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); }
  else if (m.method === 'Runtime.exceptionThrown') errs.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
});
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function evalJS(expr) { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return { error: r.result.exceptionDetails.exception?.description || r.result.exceptionDetails.text }; return r.result?.result?.value; }
const w = ms => new Promise(r => setTimeout(r, ms));

await send('Runtime.enable'); await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 800, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 60; i++) { if (await evalJS("document.body.classList.contains('ready')")) break; await w(400); }
await w(800);

const out = await evalJS(`(async()=>{
  const w=ms=>new Promise(r=>setTimeout(r,ms));
  const R={ready:document.body.classList.contains('ready')};
  document.querySelector('[data-nav="discover"]').click(); await w(1500);
  document.querySelector('#open-filter').click(); await w(500);
  const p=document.querySelector('#filter-panel');
  R.regions=[...p.querySelectorAll('[data-fk="regions"]')].map(b=>b.textContent.trim());
  R.yearInputs=p.querySelectorAll('.yr-slider input[type=range]').length;
  const setV=(el,v)=>{const s=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;s.call(el,String(v));el.dispatchEvent(new Event('input',{bubbles:true}));};
  const lo=p.querySelector('#year-lo'), hi=p.querySelector('#year-hi');
  setV(hi,4); setV(lo,3); await w(1200);
  R.yearLabel=p.querySelector('#year-range-label').textContent.trim();
  const hk=[...p.querySelectorAll('[data-fk="regions"]')].find(b=>b.textContent.includes('中国香港'));
  if(hk){hk.click(); await w(1200);}
  R.chips=document.querySelector('#active-chips').textContent.trim();
  R.count=document.querySelector('#discover-count').textContent.trim();
  document.querySelector('#fd-apply').click(); await w(1800);
  R.afterApplyCount=document.querySelector('#discover-count').textContent.trim();
  R.cards=document.querySelectorAll('#discover-grid .card').length;
  R.extra=document.querySelector('#discover-extra')?document.querySelector('#discover-extra').textContent.trim():'';
  return R;
})()`);
console.log('ONLINE CHECK:', JSON.stringify(out, null, 2));
console.log('EXCEPTIONS:', JSON.stringify(errs));
ws.close();
