// 无头浏览器实测：交集合集切换 + 剧集题材多选 + 刷新保持
const http = require('http');
const CDP = 'http://127.0.0.1:9333';
function get(path){return new Promise((res,rej)=>{http.get(CDP+path,r=>{let d='';r.on('data',c=>d+=c);r.on('end',()=>res(JSON.parse(d)))}).on('error',rej)})}
function sleep(ms){return new Promise(r=>setTimeout(r,ms))}
(async()=>{
  const tabs=await get('/json/list');
  const tab=tabs.find(x=>x.type==='page')||tabs[0];
  const ws=new WebSocket(tab.webSocketDebuggerUrl);
  await new Promise(r=>ws.onopen=r);
  let id=0;const pend=new Map();
  ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}};
  const send=(method,params={})=>new Promise(r=>{const i=++id;pend.set(i,r);ws.send(JSON.stringify({id:i,method,params}))});
  const ev=async expr=>{const r=await send('Runtime.evaluate',{expression:expr,returnByValue:true,awaitPromise:true});return r.result&&r.result.result&&r.result.result.value};

  await send('Page.enable');await send('Runtime.enable');await send('Network.enable');
  await send('Network.setCacheDisabled',{cacheDisabled:true});
  await send('Page.navigate',{url:'http://127.0.0.1:8900/?v='+Date.now()});
  await sleep(1000);await ev('localStorage.clear()');await send('Page.reload',{ignoreCache:true});
  await sleep(10000);
  await ev("document.querySelector('#boot-go')?.click()");
  await sleep(800);
  console.log('BOOT',await ev(`({exists:!!document.querySelector('#boot'),off:document.querySelector('#boot')?.classList.contains('off')})`));

  // 进入电视剧筛选页
  await ev(`[...document.querySelectorAll('#cat-nav .cat')].find(x=>x.dataset.cat==='series')?.click()`);
  await sleep(5500);
  console.log('CATS',await ev(`[...document.querySelectorAll('#cat-nav .cat')].map(x=>x.dataset.cat).join('|')`));
  console.log('PAGE',await ev('document.querySelector(".page.on")?.id'),'CH',await ev('JSON.parse(localStorage.getItem("yj_ui_state")||"{}").channel'));

  // 题材下拉里的交集/合集按钮
  const modes=await ev(`[...document.querySelectorAll('#fpanel .mode-switch .ms-btn')].map(x=>x.textContent.trim()).join('|')`);
  console.log('MODES',modes);

  // 默认合集(or)
  let state=await ev(`JSON.parse(localStorage.getItem('yj_ui_state')||'{}').filter`);
  console.log('DEFAULT genre_mode',state&&state.genre_mode,'country_mode',state&&state.country_mode);

  // 点交集
  await ev(`document.querySelector('#fpanel .mode-switch .ms-btn[data-mv="and"]')?.click()`);
  await sleep(2500);
  state=await ev(`JSON.parse(localStorage.getItem('yj_ui_state')||'{}').filter`);
  console.log('AFTER AND genre_mode',state&&state.genre_mode);
  const andOn=await ev(`document.querySelector('#fpanel .mode-switch .ms-btn[data-mv="and"]')?.classList.contains('on')`);
  console.log('AND BUTTON ON',andOn);

  // 选题材：点开题材下拉，选两个 chip
  await ev(`document.querySelector('#fpanel .fsel[data-g="wgenres"] .fbtn')?.click()`);
  await sleep(400);
  await ev(`document.querySelectorAll('#fpanel .chip[data-k="wgenre"]')[1]?.click()`);
  await sleep(800);
  await ev(`document.querySelectorAll('#fpanel .chip[data-k="wgenre"]')[2]?.click()`);
  await sleep(2500);
  state=await ev(`JSON.parse(localStorage.getItem('yj_ui_state')||'{}').filter`);
  console.log('GENRES SELECTED',state&&state.wgenres,'mode',state&&state.genre_mode);
  console.log('FCOUNT',await ev(`document.querySelector('#f-count')?.textContent`));

  // 取消交集 → 合集
  await ev(`document.querySelector('#fpanel .mode-switch .ms-btn[data-mv="or"]')?.click()`);
  await sleep(2500);
  state=await ev(`JSON.parse(localStorage.getItem('yj_ui_state')||'{}').filter`);
  console.log('AFTER OR genre_mode',state&&state.genre_mode,'count',await ev(`document.querySelector('#f-count')?.textContent`));

  // 刷新保持
  await send('Page.reload',{});
  await sleep(9000);
  await ev("document.querySelector('#boot-go')?.click()");
  await sleep(500);
  console.log('AFTER RELOAD page',await ev('document.querySelector(".page.on")?.id'));
  state=await ev(`JSON.parse(localStorage.getItem('yj_ui_state')||'{}').filter`);
  console.log('AFTER RELOAD genres',state&&state.wgenres,'mode',state&&state.genre_mode);

  ws.close();
})().catch(e=>{console.error('TEST ERR',e);process.exit(1)});
