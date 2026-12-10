const http=require('http');const BASE='http://127.0.0.1:9231';
const get=p=>new Promise((res,rej)=>http.get(BASE+p,r=>{let d='';r.on('data',c=>d+=c);r.on('end',()=>res(d))}).on('error',rej));
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
(async()=>{
  let t=JSON.parse(await get('/json/list'));
  let p=t.find(x=>x.type==='page'&&x.url.includes('yingju'));
  if(!p){await get('/json/new?about:blank');await sleep(500);t=JSON.parse(await get('/json/list'));p=t.find(x=>x.type==='page')}
  const ws=new WebSocket(p.webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
  let id=0;const pend=new Map();const errs=[];
  ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}if(m.method==='Runtime.exceptionThrown')errs.push((m.params.exceptionDetails.exception?.description||'').slice(0,150))};
  const send=(me,pa={})=>new Promise(r=>{const i=++id;pend.set(i,r);ws.send(JSON.stringify({id:i,method:me,params:pa}))});
  const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true});return r.result?.result?.value??r.result?.exceptionDetails?.exception?.description?.slice(0,200)};
  await send('Emulation.setDeviceMetricsOverride',{width:1600,height:900,deviceScaleFactor:1,mobile:false});
  await send('Page.navigate',{url:'https://yingju-web.pages.dev/?audit='+Date.now()});
  for(let i=0;i<80;i++){const ok=await ev('!!document.body && document.body.classList.contains("ready")');if(ok===true)break;await sleep(400)}
  console.log('READY',await ev('!!document.body&&document.body.classList.contains("ready")'));

  // 顶栏栏目清单
  console.log('CATS',await ev('[...document.querySelectorAll("#cat-nav .cat")].map(x=>x.dataset.page).join(",")'));

  // 翻页后顶栏是否固定：滚动 main 后检查 hdr 的 top 与可见性
  const hdrBefore=await ev('(()=>{const h=document.querySelector("#hdr"),r=h.getBoundingClientRect();return JSON.stringify({top:r.top,pos:getComputedStyle(h).position,display:getComputedStyle(h).display})})()');
  console.log('HDR_BEFORE',hdrBefore);
  // 进入热播电视剧
  await ev('goto("hotseries")');await sleep(1800);
  const pageState=await ev('(()=>{const h=document.querySelector("#hdr"),r=h.getBoundingClientRect();const m=document.querySelector("#main");m.scrollTop=400;return JSON.stringify({hdrTop:r.top,hdrDisplay:getComputedStyle(h).display,mainSH:m.scrollHeight,mainCH:m.clientHeight,scrollTop:m.scrollTop})})()');
  await sleep(300);
  console.log('AFTER_SCROLL',pageState,'hdrTopNow',await ev('document.querySelector("#hdr").getBoundingClientRect().top'));

  // 栏目高亮
  console.log('HIGHLIGHT',await ev('(()=>{const on=document.querySelector("#cat-nav .cat.on");if(!on)return "NONE";const s=getComputedStyle(on);return JSON.stringify({page:on.dataset.page,color:s.color,bg:s.backgroundColor,weight:s.fontWeight})})()'));

  // 漏斗标识：标题后是否有筛选图标
  console.log('FUNNEL',await ev('JSON.stringify({flatTitleHtml:document.querySelector("#flat-title")?.outerHTML,hasFunnel:!!document.querySelector("#flat-title .funnel,#flat-title svg,#page-flat .funnel,#cat-nav .cat.on .funnel")})'));

  // 热播页排序按钮（评分/上映/热度）
  console.log('FLAT_SORT',await ev('JSON.stringify({regionBar:!!document.querySelector("#flat-regions"),sortBtns:[...document.querySelectorAll("#page-flat .sbtn,[data-sort]")].filter(x=>x.closest("#page-flat")).map(x=>x.dataset.sort)})'));

  // 地区筛选是否生效
  await ev('(()=>{const c=[...document.querySelectorAll("#flat-regions .rchip")].find(x=>x.dataset.region==="ja");if(c)c.click()})()');await sleep(400);
  console.log('REGION_JA',await ev('JSON.stringify({cards:document.querySelectorAll("#flat-grid .card").length,sub:document.querySelector("#flat-sub")?.textContent})'));

  // 榜单栏目与具名榜
  console.log('RANKS',await ev('JSON.stringify({rankCats:[...document.querySelectorAll("#cat-nav .cat")].filter(x=>x.dataset.page.includes("rank")).map(x=>x.textContent.trim()),sub:document.querySelector("#flat-sub")?.textContent})'));

  console.log('ERRS',JSON.stringify(errs));
  ws.close();
})().catch(e=>console.log('FATAL',e.message));
