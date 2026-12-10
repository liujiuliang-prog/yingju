const PORT = process.argv[2] || '9231';
const NAV = process.argv[3] || 'https://yingju-web.pages.dev/?mode=tv&ff=2';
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
async function evalJS(expr) { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return { error: r.result.exceptionDetails.text }; return r.result?.result?.value; }
const w = ms => new Promise(r => setTimeout(r, ms));

await send('Runtime.enable'); await send('Page.enable');
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 40; i++) { if (await evalJS("document.body.classList.contains('ready')")) break; await w(500); }
await w(1000);

const out = await evalJS(`(async()=>{
  const sleep=ms=>new Promise(r=>setTimeout(r,ms));
  const waitCount=async()=>{for(let i=0;i<20;i++){const c=document.querySelector('#discover-count');if(c&&c.textContent&&!c.textContent.includes('加载'))return c.textContent;await sleep(400);}return document.querySelector('#discover-count')?.textContent;};
  const R={};
  document.querySelector('[data-nav="discover"]').click(); await sleep(2200);
  R.initialCount=await waitCount();
  const panel=document.querySelector('#filter-panel');
  document.querySelector('#open-filter').click(); await sleep(300);
  R.panelOpen=!panel.classList.contains('hidden');
  const genreBtns=[...panel.querySelectorAll('[data-fk="genres"]')];
  R.genreSample=genreBtns.slice(0,6).map(b=>b.textContent);
  const sci=genreBtns.find(b=>b.textContent.includes('科幻'));
  if(sci){
    sci.click(); R.afterClickImmediate=document.querySelector('#discover-count').textContent;
    R.afterGenreCount=await waitCount();
    R.genreOn=sci.classList.contains('on');
    R.chips1=document.querySelector('#active-chips').textContent.trim();
    sci.click();
    R.afterCancelCount=await waitCount();
    R.genreOff=!sci.classList.contains('on');
    R.chips2=document.querySelector('#active-chips').textContent.trim();
  }
  return R;
})()`);
console.log(JSON.stringify(out, null, 2));
console.log('EXCEPTIONS:', JSON.stringify(errs));
ws.close();
