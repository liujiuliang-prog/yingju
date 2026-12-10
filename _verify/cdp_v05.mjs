import fs from 'node:fs';

const port = process.argv[2] || '9224';
const out = process.argv[3] || 'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/v05_tv.png';
const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
const page = targets.find(t => t.type === 'page' && t.webSocketDebuggerUrl);
if (!page) throw new Error('no page target');

const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0;
const pending = new Map();
const logs = [];
ws.addEventListener('message', ev => {
  const msg = JSON.parse(ev.data);
  if (msg.id && pending.has(msg.id)) {
    pending.get(msg.id)(msg);
    pending.delete(msg.id);
  } else if (msg.method === 'Runtime.consoleAPICalled' && ['error','warning'].includes(msg.params.type)) {
    logs.push(msg.params.type + ': ' + msg.params.args.map(a => a.value || a.description || '').join(' '));
  } else if (msg.method === 'Runtime.exceptionThrown') {
    logs.push('exception: ' + (msg.params.exceptionDetails.exception?.description || msg.params.exceptionDetails.text));
  }
});
await new Promise(r => ws.addEventListener('open', r, {once:true}));
function send(method, params={}) {
  const n = ++id;
  return new Promise(resolve => { pending.set(n, resolve); ws.send(JSON.stringify({id:n, method, params})); });
}
await send('Runtime.enable');
await send('Page.enable');
const navUrl = process.argv[4] || page.url || 'http://127.0.0.1:8766/?mode=mobile';
await send('Page.navigate', {url: navUrl});
for (let i=0;i<20;i++) {
  const r = await send('Runtime.evaluate', {expression:"document.body.classList.contains('ready')", returnByValue:true});
  if (r.result?.result?.value) break;
  await new Promise(r => setTimeout(r, 1000));
}
await new Promise(r => setTimeout(r, 4000));
const expr = `(() => {
  const app = document.querySelector('#app');
  return {
    ready: document.body.classList.contains('ready'),
    mode: app ? (app.classList.contains('tv') ? 'tv' : app.classList.contains('mobile') ? 'mobile' : 'none') : 'no-app',
    title: document.title,
    topTitle: document.querySelector('#top-title')?.textContent,
    support: document.querySelector('#support-btn')?.textContent,
    login: document.querySelector('#login-btn')?.textContent,
    lang: document.querySelector('#lang-label')?.textContent,
    navCount: document.querySelectorAll('.sidebar [data-nav]').length,
    bottomTabs: getComputedStyle(document.querySelector('#bottom-tabs')).display,
    sidebarDisplay: getComputedStyle(document.querySelector('#sidebar')).display,
    cards: document.querySelectorAll('#page-home .card').length,
    boardChips: document.querySelectorAll('#board-selector .board-chip').length,
    rails: document.querySelectorAll('#mobile-rows .rail').length,
    errors: window.__v05errors || []
  };
})()`;
const res = await send('Runtime.evaluate', {expression: expr, returnByValue: true});
console.log(JSON.stringify(res.result?.result?.value || res, null, 2));
if (logs.length) console.log('LOGS', JSON.stringify(logs, null, 2));
const shot = await send('Page.captureScreenshot', {format:'png', captureBeyondViewport:false});
if (shot.result?.data) fs.writeFileSync(out, Buffer.from(shot.result.data, 'base64'));
ws.close();
