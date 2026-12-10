const PORT='9350';
const list=await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const p=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list.find(t=>t.webSocketDebuggerUrl);
const ws=new WebSocket(p.webSocketDebuggerUrl);let id=0;const pend=new Map();const errs=[];
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}else if(m.method==='Runtime.exceptionThrown')errs.push((m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text||'').slice(0,160))});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(method,params={})=>new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});return r.result?.result?.value??(r.result?.exceptionDetails?'EXC:'+(r.result.exceptionDetails.exception?.description||'').slice(0,160):'')};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
const R={};
for(const [label,width,height,mobile] of [['mobile',412,915,true],['desktop',1280,800,false]]){
  await send('Emulation.setDeviceMetricsOverride',{width,height,deviceScaleFactor:1,mobile});
  await send('Page.navigate',{url:'file:///C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/static/index.html'});
  await w(5500);
  R[label+'Ready']=await ev(`({state:document.readyState,body:document.body.className,homeLen:document.getElementById('page-home')?.innerHTML.length||0})`);
  R[label]=await ev(`(()=>{const b=document.getElementById('rec-note-taste');if(!b)return {exists:false};const r=b.getBoundingClientRect();return {exists:true,text:b.textContent.trim(),w:Math.round(r.width),h:Math.round(r.height),visible:r.width>0&&r.height>0&&r.top>=0&&r.bottom<=innerHeight,bodyMobile:document.body.classList.contains('mobile')};})()`);
  if(label==='mobile'){
    await ev(`document.getElementById('rec-note-taste').click()`);
    await w(500);
    R.clickResult=await ev(`({modal:!!document.getElementById('modal-overlay')?.classList.contains('on'),title:document.getElementById('auth-title')?.textContent||''})`);
  }
}
R.exceptions=errs;
console.log(JSON.stringify(R,null,2));
ws.close();
