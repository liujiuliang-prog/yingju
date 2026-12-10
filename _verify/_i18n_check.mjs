const PORT='9333';
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,returnByValue:true});return r.result?.result?.value}
await send('Runtime.enable');
// 从各语言块静态文本里检查新 key 是否有非中文值
for(const code of ['zh','hant','en','ja','ko']){
  const r=await ev(`(()=>{const seg=document.querySelectorAll('script')[1]?.textContent||'';return seg})()`);
}
