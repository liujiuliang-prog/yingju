const PORT=process.argv[2]||'9231';
const NAV=process.argv[3]||'http://127.0.0.1:8766/?mode=tv';
const list=await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page=list.find(t=>t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);
let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id);}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}));});}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return {error:r.result.exceptionDetails.text};return r.result?.result?.value;}
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
await send('Page.navigate',{url:NAV});
for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(500);}

const out=await ev(`(async()=>{
  const sleep=ms=>new Promise(r=>setTimeout(r,ms));
  const waitCount=async()=>{for(let i=0;i<20;i++){const c=document.querySelector('#discover-count');if(c&&c.textContent&&!c.textContent.includes('加载'))return c.textContent;await sleep(400);}return document.querySelector('#discover-count')?.textContent;};
  const R={ready:document.body.classList.contains('ready')};
  // ---- 筛选：完成按钮 ----
  document.querySelector('[data-nav="discover"]')?.click(); await sleep(1800);
  R.baseCount=await waitCount();
  document.querySelector('#open-filter')?.click(); await sleep(300);
  const panel=document.querySelector('#filter-panel');
  R.hasApplyBtn=!!document.querySelector('#apply-filter');
  R.hasCancelBtn=!!document.querySelector('#cancel-filter');
  R.hint=panel?.querySelector('.filter-hint')?.textContent;
  const sci=[...panel.querySelectorAll('[data-fk="genres"]')].find(b=>b.textContent.includes('科幻'));
  if(sci){
    sci.click(); await sleep(400);
    R.afterClickChips=document.querySelector('#active-chips')?.textContent?.trim();
    R.panelStillOpen=!panel.classList.contains('hidden');
    R.countBeforeApply=await waitCount(); // 应仍为全量（未重算）
    R.countUnchanged=(R.countBeforeApply===R.baseCount);
    // 取消场景：先验证收起放弃
    document.querySelector('#cancel-filter')?.click(); await sleep(300);
    R.afterCancelChips=document.querySelector('#active-chips')?.textContent?.trim();
    R.afterCancelCount=await waitCount();
  }
  // 再选一次并点完成
  document.querySelector('#open-filter')?.click(); await sleep(250);
  const sci2=[...document.querySelectorAll('#filter-panel [data-fk="genres"]')].find(b=>b.textContent.includes('科幻'));
  if(sci2){sci2.click();await sleep(200);}
  document.querySelector('#apply-filter')?.click();
  R.afterApplyCount=await waitCount();
  R.panelClosedAfterApply=document.querySelector('#filter-panel')?.classList.contains('hidden');
  R.applyChips=document.querySelector('#active-chips')?.textContent?.trim();
  return R;
})()`);
console.log('FILTER',JSON.stringify(out,null,2));

// ---- 详情：演职员 + 视频 ----
const det=await ev(`(async()=>{
  const sleep=ms=>new Promise(r=>setTimeout(r,ms));
  const R={};
  document.querySelector('[data-nav="home"]')?.click(); await sleep(1200);
  const card=document.querySelector('.page.on .card')||document.querySelector('.card');
  R.cardFound=!!card;
  if(card){card.click(); await sleep(600);}
  R.overlayOn=document.querySelector('#detail-overlay')?.classList.contains('on');
  await sleep(3500); // 等 enrichDetail 拉详情+视频
  R.release=document.querySelector('#crew-release')?.textContent;
  R.directors=document.querySelector('#crew-directors')?.textContent;
  R.cast=document.querySelector('#crew-cast')?.textContent;
  R.videosTitle=document.querySelector('#detail-videos h3')?.textContent;
  R.videoCards=document.querySelectorAll('#video-grid .vcard').length;
  R.videoLinks=[...document.querySelectorAll('#video-links a')].map(a=>a.textContent.trim());
  R.actBtns=[...document.querySelectorAll('#detail-box [data-act]')].map(b=>b.textContent.trim());
  return R;
})()`);
console.log('DETAIL',JSON.stringify(det,null,2));
ws.close();
