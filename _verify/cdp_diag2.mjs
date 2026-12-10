const PORT = '9231';
const NAV = process.argv[2] || 'http://127.0.0.1:8766/?mode=tv';
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page = list.find(t => t.webSocketDebuggerUrl) || list[0];
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function ev(expr) { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return { error: r.result.exceptionDetails.text, detail: r.result.exceptionDetails.exception?.description }; return r.result?.result?.value; }
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable'); await send('Log.enable');
await send('Page.navigate', { url: NAV });
await w(5000);
console.log('STATE', JSON.stringify(await ev("({href:location.href,title:document.title,cls:document.body.className,readyState:document.readyState,bodyLen:document.body.innerHTML.length,cards:document.querySelectorAll('.card').length,mainHtml:document.querySelector('#main')?.innerHTML.slice(0,200)})"), null, 2));
console.log('API_TEST', JSON.stringify(await ev("(async()=>{try{const r=await fetch('https://api.truegrid.cc.cd/v1/meta/filter-options');return {status:r.status,text:(await r.text()).slice(0,120)}}catch(e){return {error:String(e)}}})()"), null, 2));
ws.close();
