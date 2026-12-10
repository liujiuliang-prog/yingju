// v0.6.0 布局截图：横版发现左栏 Accordion + 竖版顶部下拉 + 主页左栏时间组
const http=require('http');
const BASE='http://127.0.0.1:9336';
const URL='http://127.0.0.1:9338/index.html?lang=zh';
const fs=require('fs');
const get=p=>new Promise((r,j)=>http.get(BASE+p,x=>{let d='';x.on('data',c=>d+=c);x.on('end',()=>r(JSON.parse(d)))}).on('error',j));
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
(async()=>{
  let tabs=await get('/json/list'); let tab=tabs.find(x=>x.type==='page');
  const ws=new WebSocket(tab.webSocketDebuggerUrl); await new Promise(r=>ws.onopen=r);
  let id=0; const pend=new Map();
  ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id);}};
  const send=(method,params={})=>new Promise(r=>{const i=++id;pend.set(i,r);ws.send(JSON.stringify({id:i,method,params}))});
  const ev=async expr=>{const r=await send('Runtime.evaluate',{expression:expr,returnByValue:true,awaitPromise:true});if(r.result?.exceptionDetails)return 'ERR '+String(r.result.exceptionDetails.exception?.description).slice(0,200);return r.result?.result?.value};
  await send('Page.enable'); await send('Runtime.enable'); await send('Network.enable'); await send('Network.setCacheDisabled',{cacheDisabled:true});
  const nav=async u=>{await send('Page.navigate',{url:u});for(let i=0;i<60;i++){await sleep(400);if(await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')`))break;}await sleep(1200);};
  const shot=async name=>{const r=await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/'+name+'.png',Buffer.from(r.result.data,'base64'));};
  const click=async s=>ev(`(()=>{const e=document.querySelector(${JSON.stringify(s)});if(!e)return false;e.click();return true})()`);

  // 横版发现
  await send('Emulation.setDeviceMetricsOverride',{width:1600,height:1000,deviceScaleFactor:1,mobile:false});
  await nav(URL+'&mode=tv');
  await ev(`localStorage.removeItem('yj_ui_lang');true`);
  await nav(URL+'&mode=tv');
  await click('[data-nav="discover"]'); await sleep(1600);
  console.log('TV DISCOVER', JSON.stringify(await ev(`({acc:document.querySelectorAll('#discover-side .acc-group').length,open:[...document.querySelectorAll('#discover-side .acc-group.open')].map(e=>e.dataset.acc),reg:[...document.querySelectorAll('#discover-side [data-fk="regions"]')].map(e=>e.textContent.trim()),lang:[...document.querySelectorAll('#discover-side [data-fk="langTags"]')].map(e=>e.textContent.trim()),sidebarW:Math.round(document.querySelector('.sidebar').getBoundingClientRect().width),panelInSide:!!document.querySelector('#discover-side #filter-panel'),overflow:document.documentElement.scrollWidth-window.innerWidth,errs:window.__verifyErrors||[]})`)));
  await shot('v060_tv_discover');

  // 点开地区 Accordion + 选华语即时刷新
  await click('[data-acc-toggle="regions"]'); await sleep(200);
  await click('#discover-side [data-fk="regions"][data-fv="\\"huayu\\""]'); await sleep(1200);
  console.log('TV AFTER PICK', JSON.stringify(await ev(`({chips:document.querySelector('#active-chips').textContent.trim(),drawer:!!document.querySelector('#filter-drawer.on'),cards:document.querySelectorAll('#discover-grid .card').length,count:document.querySelector('#discover-count')?.textContent})`)));
  await shot('v060_tv_pick');

  // 竖版发现状态栏
  await send('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:2,mobile:true});
  await nav(URL+'&mode=mobile');
  await click('#bottom-tabs [data-nav="discover"]'); await sleep(1600);
  console.log('MOBILE DISCOVER', JSON.stringify(await ev(`({bar:!!document.querySelector('#page-discover.on'),openFilter:!!document.querySelector('#open-filter'),drawer:!!document.querySelector('#filter-drawer.on'),overflow:document.documentElement.scrollWidth-window.innerWidth})`)));
  await shot('v060_mobile_discover');
  await click('#open-filter'); await sleep(600);
  console.log('MOBILE DRAWER', JSON.stringify(await ev(`(()=>{const ov=document.querySelector('#filter-overlay'),dr=document.querySelector('#filter-drawer');return {drawer:dr.classList.contains('on'),overlay:ov.classList.contains('on'),footTop:Math.round(document.querySelector('#fd-apply').getBoundingClientRect().top),footBottom:Math.round(document.querySelector('#fd-apply').getBoundingClientRect().bottom),innerH:window.innerHeight,drawerTop:Math.round(dr.getBoundingClientRect().top),align:getComputedStyle(ov).alignItems,padTop:getComputedStyle(ov).paddingTop,acc:document.querySelectorAll('#filter-drawer .acc-group').length}})()`)));
  await shot('v060_mobile_drawer');
  ws.close(); process.exit(0);
})().catch(e=>{console.error(e);process.exit(1)});
