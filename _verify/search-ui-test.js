const http=require('http');
const get=p=>new Promise((res,rej)=>http.get('http://127.0.0.1:9333'+p,r=>{let d='';r.on('data',c=>d+=c);r.on('end',()=>{try{res(JSON.parse(d))}catch(e){rej(e)}})}).on('error',rej));
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
(async()=>{
  const tabs=await get('/json/list');
  const tab=tabs.find(x=>x.type==='page');
  const ws=new WebSocket(tab.webSocketDebuggerUrl);
  await new Promise(r=>ws.onopen=r);
  let i=0;const pending=new Map();
  ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&pending.has(m.id)){pending.get(m.id)(m);pending.delete(m.id)}};
  const send=(method,params={})=>new Promise(r=>{const id=++i;pending.set(id,r);ws.send(JSON.stringify({id,method,params}))});
  const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true});
    return r.result?.exceptionDetails?'ERR '+String(r.result.exceptionDetails.exception?.description||'').slice(0,300):r.result?.result?.value};

  await send('Page.enable');await send('Runtime.enable');await send('Network.enable');
  await send('Network.setCacheDisabled',{cacheDisabled:true});
  await send('Page.navigate',{url:'http://127.0.0.1:8900/?v='+Date.now()});
  await sleep(1200);
  await ev('localStorage.clear()');                 // 必须在目标 origin 上清，否则上轮状态会串进来
  await send('Page.reload',{ignoreCache:true});
  await sleep(9000);
  await ev("document.querySelector('#boot-go')?.click()");
  await sleep(400);
  await ev(`[...document.querySelectorAll('#q-types .qtype')].find(x=>x.dataset.type==='all')?.click()`); // 确保从「全部」开始

  console.log('CHIPS:',await ev(`[...document.querySelectorAll('#q-types .qtype')].map(x=>x.textContent.trim()).join('|')`));
  await ev(`(()=>{const i=document.querySelector('#q-top');i.value='Running Man';document.querySelector('#q-top-go').click();return true})()`);
  await sleep(12000);
  console.log('ALL:',JSON.stringify(await ev(`({page:document.querySelector('#page-search')?.classList.contains('on'),cards:document.querySelectorAll('#results .card').length,badges:[...new Set([...document.querySelectorAll('#results .badge')].map(x=>x.textContent.trim()))].slice(0,8),groups:[...document.querySelectorAll('#results .rgroup h3')].map(x=>x.textContent.trim())})`)));
  await ev(`[...document.querySelectorAll('#q-types .qtype')].find(x=>x.dataset.type==='variety')?.click()`);
  await sleep(600);
  console.log('VARIETY:',JSON.stringify(await ev(`({on:document.querySelector('#q-types .qtype.on')?.dataset.type,cards:document.querySelectorAll('#results .card').length,badges:[...new Set([...document.querySelectorAll('#results .badge')].map(x=>x.textContent.trim()))].slice(0,5),qt:JSON.parse(localStorage.getItem('yj_ui_state')||'{}').qt})`)));
  await send('Page.reload',{ignoreCache:true});
  await sleep(9000);
  console.log('RELOAD:',JSON.stringify(await ev(`({page:document.querySelector('#page-search')?.classList.contains('on'),on:document.querySelector('#q-types .qtype.on')?.dataset.type,q:document.querySelector('#q')?.value,cards:document.querySelectorAll('#results .card').length,boot:!document.querySelector('#boot').classList.contains('off')})`)));
  ws.close();
})().catch(e=>{console.error(e);process.exit(1)});
