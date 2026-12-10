const PORT=process.argv[2]||'9231';
const NAV=process.argv[3]||'http://127.0.0.1:8766/?mode=tv';
const SHOT=process.argv[4]||'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/detail_tv.png';
const list=await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page=list.find(t=>t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);
let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id);}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}));});}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});return r.result?.result?.value;}
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
await send('Page.navigate',{url:NAV});
for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(500);}
await ev(`(async()=>{const s=ms=>new Promise(r=>setTimeout(r,ms));
 document.querySelector('[data-nav="home"]')?.click();await s(1500);
 const c=document.querySelector('.page.on .card')||document.querySelector('.card');if(c)c.click();
 await s(4000);return true;})()`);
const shot=await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
const fs=await import('fs');
fs.writeFileSync(SHOT,Buffer.from(shot.result.data,'base64'));
console.log('saved',SHOT);
ws.close();
