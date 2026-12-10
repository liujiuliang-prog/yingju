const PORT = '9333';
const NAV = 'http://127.0.0.1:8899/index.html';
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
await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 720, deviceScaleFactor: 1, mobile: false });
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 40; i++) { if (await evalJS("document.body.classList.contains('ready')")) break; await w(300); }
await w(500);

const out = await evalJS(`(async()=>{
  const w=ms=>new Promise(r=>setTimeout(r,ms));
  const R={};
  window.__reqs=[];
  const of=window.fetch;
  window.fetch=function(u,o){ if(String(u).includes('/v1/filter/')) window.__reqs.push({u:String(u),b:(o&&o.body)?String(o.body):''}); return of.apply(this,arguments); };
  document.querySelector('[data-nav="discover"]').click(); await w(500);
  document.querySelector('#open-filter').click(); await w(300);
  const panel=document.querySelector('#filter-panel');
  R.open=!!panel && document.querySelector('#filter-overlay').classList.contains('on');
  R.regionCount=panel.querySelectorAll('[data-fk="regions"]').length;
  R.regionLabels=[...panel.querySelectorAll('[data-fk="regions"]')].map(b=>b.textContent.trim());
  R.yearInputs=panel.querySelectorAll('.yr-slider input[type=range]').length;
  R.yearTicks=[...panel.querySelectorAll('.yr-ticks span')].map(s=>s.textContent.trim());
  R.yearLabel=panel.querySelector('#year-range-label').textContent.trim();
  R.fillBg=getComputedStyle(panel.querySelector('#yr-fill')).backgroundColor;
  R.trackBg=getComputedStyle(panel.querySelector('.yr-track')).backgroundColor;
  const setV=(el,v)=>{const s=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;s.call(el,String(v));el.dispatchEvent(new Event('input',{bubbles:true}));};
  const lo=panel.querySelector('#year-lo'), hi=panel.querySelector('#year-hi');
  window.__reqs=[];
  setV(hi,4); setV(lo,3); await w(350);
  R.afterYearLabel=panel.querySelector('#year-range-label').textContent.trim();
  R.afterChips=document.querySelector('#active-chips').textContent.trim();
  R.lastBody=window.__reqs.length?window.__reqs[window.__reqs.length-1].b:'';
  R.fillLeft=panel.querySelector('#yr-fill').style.left;
  R.fillWidth=panel.querySelector('#yr-fill').style.width;
  setV(hi,12); await w(250);
  R.rightDragLabel=panel.querySelector('#year-range-label').textContent.trim();
  R.rightDragChips=document.querySelector('#active-chips').textContent.trim();
  setV(lo,0); setV(hi,13); await w(250);
  R.allLabel=panel.querySelector('#year-range-label').textContent.trim();
  R.allChips=document.querySelector('#active-chips').textContent.trim();
  // 点中国香港 + 中国台湾
  const hk=[...panel.querySelectorAll('[data-fk="regions"]')].find(b=>b.textContent.includes('中国香港'));
  const tw=[...panel.querySelectorAll('[data-fk="regions"]')].find(b=>b.textContent.includes('中国台湾'));
  if(hk&&tw){hk.click();tw.click(); await w(350);}
  R.regionChips=document.querySelector('#active-chips').textContent.trim();
  R.regionBody=window.__reqs.length?window.__reqs[window.__reqs.length-1].b:'';
  return R;
})()`);
console.log('DOM CHECK:', JSON.stringify(out, null, 2));

await send('Emulation.setDeviceMetricsOverride', { width: 900, height: 520, deviceScaleFactor: 1, mobile: false });
await send('Emulation.setPageScaleFactor', { pageScaleFactor: 1.2 });
const scroll = await evalJS(`(async()=>{
  await new Promise(r=>setTimeout(r,200));
  const b=document.querySelector('.fd-body'), d=document.querySelector('.filter-dialog');
  const apply=document.querySelector('#fd-apply');
  b.scrollTop=b.scrollHeight;
  const ar=apply.getBoundingClientRect(), dr=d.getBoundingClientRect();
  return {overflowY:getComputedStyle(b).overflowY, scrollHeight:b.scrollHeight, clientHeight:b.clientHeight,
    scrolled:b.scrollTop, dialogH:Math.round(dr.height), applyTop:Math.round(ar.top), applyBottom:Math.round(ar.bottom),
    applyVisible: ar.top>=dr.top-1 && ar.bottom<=dr.bottom+1 && ar.bottom<=innerHeight+1};
})()`);
console.log('SCROLL CHECK:', JSON.stringify(scroll, null, 2));

await send('Emulation.setPageScaleFactor', { pageScaleFactor: 1 });
await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 720, deviceScaleFactor: 1, mobile: false });
const en = await evalJS(`(async()=>{
  document.querySelector('#lang-btn').click();
  const b=document.querySelector('#lang-menu button[data-code="en"]');
  if(b)b.click();
  await new Promise(r=>setTimeout(r,300));
  document.querySelector('#open-filter').click(); await new Promise(r=>setTimeout(r,350));
  const p=document.querySelector('#filter-panel');
  return {regions:[...p.querySelectorAll('[data-fk="regions"]')].map(x=>x.textContent.trim()),
          yearTicks:[...p.querySelectorAll('.yr-ticks span')].map(x=>x.textContent.trim())};
})()`);
console.log('EN CHECK:', JSON.stringify(en, null, 2));
console.log('EXCEPTIONS:', JSON.stringify(errs));
ws.close();
