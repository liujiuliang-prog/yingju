const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
const page=list.find(t=>t.type==='page'&&t.url.includes('8766'))||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const p=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&p.has(m.id)){p.get(m.id)(m);p.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,params={})=>new Promise(res=>{const n=++id;p.set(n,res);ws.send(JSON.stringify({id:n,method:m,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,returnByValue:true});return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');
// 手动 fetch 看 mock 是否命中
await send('Page.navigate',{url:'http://127.0.0.1:8766/taste-test.html?from=account&v='+Date.now()});
await w(800);
console.log('fetchTest',await ev("fetch('/v1/taste/profile?token=x').then(r=>r.json()).then(d=>JSON.stringify(d).slice(0,200)).catch(e=>'ERR:'+e.message)"));
console.log('draftNow',await ev("localStorage.getItem('yj_taste_draft_v1_1')?.slice(0,120)||'NONE'"));
process.exit(0);
