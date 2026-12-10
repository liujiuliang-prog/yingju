const PORT = process.argv[2] || '9231';
const NAV = process.argv[3] || 'https://yingju-web.pages.dev/?mode=tv&ff=1';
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
await w(800);

const out = await evalJS(`(async()=>{
  const w=ms=>new Promise(r=>setTimeout(r,ms));
  const R={};
  document.querySelector('[data-nav="discover"]').click(); await w(1500);
  const panel=document.querySelector('#filter-panel');
  R.panelGroups=panel?panel.querySelectorAll('.filter-group').length:0;
  R.groupTitles=panel?[...panel.querySelectorAll('h4')].map(h=>h.textContent):[];
  R.hasLanguage=R.groupTitles.some(x=>x.includes('语言'));
  const count=()=>{const c=document.querySelector('#discover-count');return c?c.textContent:''};
  document.querySelector('#open-filter').click(); await w(300);
  R.panelOpenAfterClick=!panel.classList.contains('hidden');
  const sci=[...panel.querySelectorAll('[data-fk="genres"]')].find(b=>b.textContent.includes('科幻'));
  if(sci){
    sci.click(); await w(1600);
    R.genreHighlightOn=sci.classList.contains('on');
    R.afterGenreCount=count();
    R.chipsAfterGenre=document.querySelector('#active-chips').textContent.trim();
    R.panelStillOpen=!panel.classList.contains('hidden');
    sci.click(); await w(1600);
    R.genreHighlightOff=!sci.classList.contains('on');
    R.afterCancelCount=count();
    R.chipsAfterCancel=document.querySelector('#active-chips').textContent.trim();
  }
  // 语言取反：日语
  const ja=[...panel.querySelectorAll('[data-fk="languages"]')].find(b=>b.textContent.includes('日语'));
  if(ja){
    ja.click(); await w(1600);
    R.langHighlightOn=ja.classList.contains('on');
    R.langCount=count();
    R.langChips=document.querySelector('#active-chips').textContent.trim();
    ja.click(); await w(1600);
    R.langHighlightOff=!ja.classList.contains('on');
    R.langCancelCount=count();
  }
  return R;
})()`);
console.log(JSON.stringify(out, null, 2));
console.log('EXCEPTIONS:', JSON.stringify(errs));
ws.close();
