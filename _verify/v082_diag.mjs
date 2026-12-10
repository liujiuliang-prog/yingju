const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
let page=list.find(t=>t.type==='page'&&t.url.includes('8766'));
if(!page)page=(await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json());
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const p=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&p.has(m.id)){p.get(m.id)(m);p.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,params={})=>new Promise(res=>{const n=++id;p.set(n,res);ws.send(JSON.stringify({id:n,method:m,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||r.result.exceptionDetails.text);return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');await send('Log.enable');
const errs=[];ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.method==='Runtime.exceptionThrown')errs.push(m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text);});
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8766/index.html?lang=zh&mode=tv&diag='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(200)}
await w(1500);
console.log('ERRS',JSON.stringify(errs.slice(0,5)));
console.log('READY',await ev("document.body.className"));
console.log('TREE',await ev("document.querySelector('#home-tree')?.innerHTML.slice(0,1200)||'NO TREE'"));
process.exit(0);
