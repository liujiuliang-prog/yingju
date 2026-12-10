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
await evalJS("localStorage.removeItem('yj_ui_lang')");
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 40; i++) { if (await evalJS("document.body.classList.contains('ready')")) break; await w(300); }
await w(400);

const out = await evalJS(`(async()=>{
  const w=ms=>new Promise(r=>setTimeout(r,ms));
  const R={};
  window.__urls=[]; const of=window.fetch;
  window.fetch=function(u,o){window.__urls.push(String(u));return of.apply(this,arguments)};
  document.querySelector('[data-nav="discover"]').click(); await w(400);
  document.querySelector('#open-filter').click(); await w(250);
  let p=document.querySelector('#filter-panel');
  const setV=(el,v)=>{const s=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;s.call(el,String(v));el.dispatchEvent(new Event('input',{bubbles:true}));};
  setV(p.querySelector('#year-hi'),4); setV(p.querySelector('#year-lo'),3); await w(300);
  R.zhYearLabel=p.querySelector('#year-range-label').textContent.trim();
  R.zhChips=document.querySelector('#active-chips').textContent.trim();
  R.zhLangLabels=[...p.querySelectorAll('[data-fk="langTags"]')].map(b=>b.textContent.trim());
  R.langMenu=[...document.querySelectorAll('#lang-menu button')].map(b=>b.textContent.trim());
  document.querySelector('#lang-btn').click();
  const hant=[...document.querySelectorAll('#lang-menu button')].find(b=>b.dataset.code==='hant');
  if(hant)hant.click(); else return {error:'hant option missing',R};
  await w(500);
  R.htmlLang=document.documentElement.lang;
  R.navText=[...document.querySelectorAll('[data-nav]')].map(b=>b.textContent.trim());
  document.querySelector('#open-filter').click(); await w(300);
  p=document.querySelector('#filter-panel');
  R.hantYearLabel=p.querySelector('#year-range-label').textContent.trim();
  R.hantLangLabels=[...p.querySelectorAll('[data-fk="langTags"]')].map(b=>b.textContent.trim());
  R.hantRegionLabels=[...p.querySelectorAll('[data-fk="regions"]')].map(b=>b.textContent.trim());
  R.hantApply=p.querySelector('#fd-apply').textContent.trim();
  R.apiLangs=[...new Set(window.__urls.filter(u=>u.includes('api.truegrid')).map(u=>new URL(u).searchParams.get('lang')))];
  return R;
})()`);
console.log('FINAL CHECK:', JSON.stringify(out, null, 2));
console.log('EXCEPTIONS:', JSON.stringify(errs));
ws.close();
