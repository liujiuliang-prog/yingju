const port = process.argv[2] || '9224';
const navUrl = process.argv[3] || 'http://127.0.0.1:8766/?mode=tv';
const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
const target = targets.find(t => t.type === 'page' && t.webSocketDebuggerUrl);
if (!target) throw new Error('no page');
const ws = new WebSocket(target.webSocketDebuggerUrl);
let id=0; const pending=new Map(); const logs=[];
ws.addEventListener('message', ev => {
  const m=JSON.parse(ev.data);
  if(m.id&&pending.has(m.id)){pending.get(m.id)(m);pending.delete(m.id);}
  else if(m.method==='Runtime.exceptionThrown')logs.push(m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text);
});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){const n=++id;return new Promise(res=>{pending.set(n,res);ws.send(JSON.stringify({id:n,method,params}));});}
await send('Runtime.enable'); await send('Page.enable');
await send('Page.navigate',{url:navUrl});
for(let i=0;i<20;i++){
  const r=await send('Runtime.evaluate',{expression:"document.body.classList.contains('ready')",returnByValue:true});
  if(r.result?.result?.value)break;
  await new Promise(r=>setTimeout(r,1000));
}
await new Promise(r=>setTimeout(r,3500));
const expr=`(async()=>{
  const out={};
  const w=ms=>new Promise(r=>setTimeout(r,ms));
  out.ready=document.body.classList.contains('ready');
  out.recNote={on:!!document.querySelector('.rec-note'),text:(document.querySelector('.rec-note')?.textContent||'').slice(0,60),cta:document.querySelector('#rec-note-cta')?.textContent||''};
  if(out.recNote.on){
    document.querySelector('#rec-note-cta').click(); await w(200);
    out.recNote.modal=document.querySelector('#modal-overlay').classList.contains('on')&&!!document.querySelector('#auth-form');
    document.querySelector('#modal-overlay').click(); await w(100);
  }
  document.querySelector('[data-nav="discover"]').click(); await w(5500);
  document.querySelector('#open-filter').click(); await w(200);
  out.filter={
    groups:[...document.querySelectorAll('#filter-panel .filter-group h4')].map(x=>x.textContent.trim()),
    sort:[...document.querySelectorAll('#filter-panel [data-fk="sort"]')].map(x=>x.textContent.trim()),
    cards:document.querySelectorAll('#discover-grid .card').length
  };
  return out;
})()`;
const res=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});
console.log(JSON.stringify(res.result?.result?.value||res,null,2));
if(logs.length)console.log('EXCEPTIONS',JSON.stringify(logs,null,2));
ws.close();
