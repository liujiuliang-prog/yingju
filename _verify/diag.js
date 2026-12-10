const http=require('http');
const get=p=>new Promise((res,rej)=>http.get('http://127.0.0.1:9333'+p,r=>{let d='';r.on('data',c=>d+=c);r.on('end',()=>res(JSON.parse(d)))}).on('error',rej));
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
(async()=>{
 const tabs=await get('/json/list');const tab=tabs.find(x=>x.type==='page')||tabs[0];
 const ws=new WebSocket(tab.webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
 let i=0;const p=new Map();ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&p.has(m.id)){p.get(m.id)(m);p.delete(m.id)}};
 const send=(method,params={})=>new Promise(r=>{const id=++i;p.set(id,r);ws.send(JSON.stringify({id,method,params}))});
 const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true});return r.result?.exceptionDetails?'ERR:'+String(r.result.exceptionDetails.exception?.description||'').slice(0,400):r.result?.result?.value};
 ws.onmessage2=null;
 await send('Runtime.enable');await send('Page.enable');
 // 捕获 console / exception
 ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.method==='Runtime.exceptionThrown')console.log('EXC:',JSON.stringify(m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text).slice(0,500));});
 await send('Page.navigate',{url:'http://127.0.0.1:8900/?v='+Date.now()});
 await sleep(11000);
 console.log('BOOT STATE',await ev(`({off:document.querySelector('#boot')?.classList.contains('off'),seen:localStorage.getItem('yj_boot_seen'),ready:document.body.classList.contains('ready'),goBound:!!document.querySelector('#boot-go')?.onclick})`));
 console.log('CLICK RESULT',await ev(`(()=>{document.querySelector('#boot-go')?.click();return document.querySelector('#boot')?.classList.contains('off')})()`));
 ws.close();
})().catch(e=>{console.error(e);process.exit(1)});
