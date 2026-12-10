const PORT='9351';
const list=await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const p=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list.find(t=>t.webSocketDebuggerUrl);
const ws=new WebSocket(p.webSocketDebuggerUrl);let id=0;const pend=new Map();const errs=[];
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}else if(m.method==='Runtime.exceptionThrown')errs.push((m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text||'').slice(0,180))});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(method,params={})=>new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});return r.result?.result?.value??(r.result?.exceptionDetails?'EXC:'+(r.result.exceptionDetails.exception?.description||'').slice(0,160):'')};
const w=ms=>new Promise(r=>setTimeout(r,ms));
async function waitFor(expr,pred,tries=60,gap=1000){for(let i=0;i<tries;i++){const v=await ev(expr);if(pred(v))return v;await w(gap)}return await ev(expr)}
await send('Runtime.enable');await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride',{width:412,height:915,deviceScaleFactor:1,mobile:true});
await send('Page.navigate',{url:'https://yingju-web.pages.dev/?mode=mobile'});
const R={};
R.ready=await waitFor("document.body.classList.contains('ready')",v=>v===true,90,1000);
R.mobile=await ev("document.body.classList.contains('mobile')");
await ev("document.querySelector('[data-nav=discover]')?.click()");
R.cards=await waitFor("document.querySelectorAll('.card').length",v=>typeof v==='number'&&v>0,60,1000);
// 时间 chips 验证（发现页没有，去榜单页）
await ev("document.querySelector('[data-nav=home]')?.click()");
await w(2000);
R.yearChips=await ev("document.querySelectorAll('[data-byear]').length");
R.clickedYear=await ev("(()=>{const b=[...document.querySelectorAll('[data-byear]')].find(x=>x.dataset.byear==='2026');if(!b)return false;b.click();return true})()");
await w(2500);
R.yearChipOn=await ev("[...document.querySelectorAll('[data-byear]')].find(x=>x.dataset.byear==='2026')?.classList.contains('on')");
// 打开详情
await ev("document.querySelector('[data-nav=discover]')?.click()");
await w(3000);
R.opened=await ev("(()=>{const c=document.querySelector('.card');if(!c)return false;c.click();return true})()");
await waitFor("document.getElementById('detail-overlay')?.classList.contains('on')",v=>v===true,20,500);
R.closeBtn=await ev("({text:document.getElementById('detail-close').innerText.trim(),svg:!!document.querySelector('#detail-close svg'),hist:!!(history.state&&history.state.yjDetail)})");
await ev("document.getElementById('detail-close').click()");
await w(900);
R.afterBtn=await ev("({on:document.getElementById('detail-overlay').classList.contains('on'),hist:!!(history.state&&history.state.yjDetail)})");
// 再开一次，模拟硬件返回
await ev("document.querySelector('.card')?.click()");
await waitFor("document.getElementById('detail-overlay')?.classList.contains('on')",v=>v===true,20,500);
await ev("history.back()");
await w(900);
R.afterBack=await ev("({on:document.getElementById('detail-overlay')?.classList.contains('on'),hist:!!(history.state&&history.state.yjDetail)})");
R.exceptions=errs;
console.log(JSON.stringify(R,null,2));
ws.close();
