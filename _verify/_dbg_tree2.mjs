const PORT='9333';
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return{ERR:r.result.exceptionDetails.exception?.description};return r.result?.result?.value}
await send('Runtime.enable');
console.log('body',await ev(`document.body.className`));
console.log('state',await ev(`typeof state==='object'?JSON.stringify({page:state.page,navAcc:state.navAcc,menuOpen:state.menuOpen,mode:state.mode}):'NO'`));
console.log('btn',await ev(`(()=>{const b=document.querySelector('#home-tree [data-mpath="home/hot"]');return b?b.outerHTML.slice(0,200):'NULL'})()`));
console.log('clickRes',await ev(`(()=>{const b=document.querySelector('#home-tree [data-mpath="home/hot"]');if(!b)return 'NULL';b.click();return JSON.stringify({open:state.menuOpen,body:document.querySelector('#home-tree [data-mbody="home/hot"]')?.className})})()`));
await new Promise(r=>setTimeout(r,300));
console.log('after',await ev(`JSON.stringify({open:state.menuOpen,body:document.querySelector('#home-tree [data-mbody="home/hot"]')?.className,children:[...document.querySelectorAll('#home-tree [data-mbody="home/hot"] > .tree-node > [data-mpath]')].map(b=>b.textContent.trim())})`));
