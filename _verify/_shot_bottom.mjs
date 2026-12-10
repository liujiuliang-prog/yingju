const PORT='9333';import fs from 'fs';
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});return r.result?.result?.value}
const w=ms=>new Promise(r=>setTimeout(r,ms));
await ev(`document.querySelector('#sidebar').scrollTop=99999`);await w(300);
let r=await send('Page.captureScreenshot',{format:'png'});fs.writeFileSync('shot_bottom_tv.png',Buffer.from(r.result.data,'base64'));
console.log('saved');
