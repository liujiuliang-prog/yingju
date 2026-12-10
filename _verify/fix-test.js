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
    return r.result?.exceptionDetails?'ERR '+String(r.result.exceptionDetails.exception?.description||'').slice(0,200):r.result?.result?.value};

  await send('Page.enable');await send('Runtime.enable');await send('Network.enable');
  await send('Network.setCacheDisabled',{cacheDisabled:true});
  await ev('localStorage.clear()');
  await send('Page.navigate',{url:'http://127.0.0.1:8900/?v='+Date.now()});
  await sleep(9000);
  console.log('BOOT first visit visible:',await ev("!document.querySelector('#boot').classList.contains('off')"));
  await ev("document.querySelector('#boot-go')?.click()");
  await sleep(400);
  console.log('BOOT closed + seen flag:',await ev("document.querySelector('#boot').classList.contains('off')&&localStorage.getItem('yj_boot_seen')==='1'"));

  // 筛选按钮位置：在搜索框之前
  console.log('FILTER btn before search:',await ev("document.querySelector('#btn-filter-pop').compareDocumentPosition(document.querySelector('#hdr-search')) & 4 ? true:false"));
  // 右上角登录注册按钮存在
  console.log('LOGIN btn exists:',await ev("!!document.querySelector('#btn-login')"));

  // 进入电视剧频道
  await ev("[...document.querySelectorAll('#cat-nav .cat')].find(x=>x.dataset.cat==='series')?.click()");
  await sleep(5000);
  console.log('SERIES page active:',await ev("document.querySelector('#page-series')?.classList.contains('on')"));
  console.log('FILTER btn highlighted:',await ev("document.querySelector('#btn-filter-pop').classList.contains('on')"));
  // 题材选项
  console.log('GENRE options:',await ev("[...document.querySelectorAll('.fsel[data-g=\"wgenres\"] .chip')].map(x=>x.textContent.trim()).join(',')"));
  // 国别分组
  console.log('COUNTRY groups:',await ev("[...document.querySelectorAll('.fsel[data-g=\"wcountries\"] .fgrp')].map(x=>x.textContent.trim()).join(',')"));

  // 打开题材下拉，点第一个具体题材（跳过不限）
  await ev("document.querySelector('.fsel[data-g=\"wgenres\"] .fbtn')?.click()");
  await sleep(200);
  const chipSel=`.fsel[data-g="wgenres"] .chip[data-k="wgenre"]:not([data-v="__any__"])`;
  console.log('pick first genre:',await ev(`(()=>{const c=document.querySelector('${chipSel}');if(!c)return 'NO CHIP';c.click();return c.textContent.trim()})()`));
  await sleep(2500);
  console.log('after 1st pick - chip on:',await ev(`document.querySelector('${chipSel}')?.classList.contains('on')`));
  console.log('after 1st pick - wgenres:',await ev("JSON.stringify(S?S.filter.wgenres:JSON.parse(localStorage.getItem('yj_ui_state')).filter.wgenres)"));
  // 再点一次同一个 → 应取消
  await ev(`document.querySelector('${chipSel}')?.click()`);
  await sleep(2500);
  console.log('after 2nd pick - chip on:',await ev(`document.querySelector('${chipSel}')?.classList.contains('on')`));
  console.log('after 2nd pick - wgenres:',await ev("JSON.stringify(S?S.filter.wgenres:JSON.parse(localStorage.getItem('yj_ui_state')).filter.wgenres)"));

  // 筛选按钮 toggle 关闭
  await ev("document.querySelector('#btn-filter-pop')?.click()");
  await sleep(800);
  console.log('after filter toggle off - page:',await ev("S?S.page:JSON.parse(localStorage.getItem('yj_ui_state')).page"));
  console.log('after filter toggle off - btn on:',await ev("document.querySelector('#btn-filter-pop').classList.contains('on')"));

  // 刷新后应停留当前页且无引导页
  await ev("[...document.querySelectorAll('#cat-nav .cat')].find(x=>x.dataset.cat==='variety')?.click()");
  await sleep(4000);
  await send('Page.reload',{ignoreCache:true});
  await sleep(9000);
  console.log('after reload - boot hidden:',await ev("document.querySelector('#boot').classList.contains('off')"));
  console.log('after reload - page:',await ev("S?S.page:JSON.parse(localStorage.getItem('yj_ui_state')).page"));
  console.log('after reload - variety active:',await ev("document.querySelector('#page-variety')?.classList.contains('on')"));
  process.exit(0);
})().catch(e=>{console.error('FATAL',e);process.exit(1)});
