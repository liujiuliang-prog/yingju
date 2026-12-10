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
  const R={ready:document.body.classList.contains('ready')};
  // 主页：猜你口味行 / 口碑榜 / 推荐说明
  const heads=[...document.querySelectorAll('#page-home .section-head h2')].map(x=>x.textContent.trim());
  R.homeSections=heads;
  R.homeHasTaste=heads.some(h=>h.includes('猜你口味')||h.includes('口味'));
  R.recNote=document.querySelector('#page-home .rec-note')?.textContent?.slice(0,80)||null;
  // 发现页筛选组
  document.querySelector('[data-nav="discover"]')?.click(); await sleep(2200);
  for(let i=0;i<20 && !document.querySelector('#open-filter');i++) await sleep(400);
  document.querySelector('#open-filter')?.click(); await sleep(400);
  const panel=document.querySelector('#filter-panel');
  if(!panel)return {error:'no filter panel',ready:document.body.classList.contains('ready'),discoverExists:!!document.querySelector('#page-discover'),openFilter:!!document.querySelector('#open-filter')};
  R.filterGroups=[...panel.querySelectorAll('h4')].map(x=>x.textContent.trim());
  // 排序组选项
  const sortGroup=[...panel.querySelectorAll('.filter-group')].find(g=>g.querySelector('h4')?.textContent.includes('排序'));
  R.sortOpts=sortGroup?[...sortGroup.querySelectorAll('[data-fk]')].map(b=>b.textContent.trim()):[];
  // 类型选 movie，看 chip 文案（关闭面板后测）
  const typeMovie=[...panel.querySelectorAll('[data-fk="type"]')].find(b=>b.dataset.fv==='"movie"');
  if(typeMovie){typeMovie.click();await sleep(200);}
  const sortRating=[...panel.querySelectorAll('[data-fk="sort"]')].find(b=>b.dataset.fv==='"rating"');
  if(sortRating){sortRating.click();await sleep(200);}
  R.chipsText=document.querySelector('#active-chips')?.textContent?.trim();
  document.querySelector('#apply-filter')?.click(); await sleep(1200);
  R.chipsAfterApply=document.querySelector('#active-chips')?.textContent?.trim();
  // 海报：抽前几张的 alt/src，看是否 TMDB 图
  const imgs=[...document.querySelectorAll('#discover-grid img')].slice(0,3).map(i=>({alt:i.alt,src:(i.src||'').slice(-60)}));
  R.posters=imgs;
  // 卡片标记入口：检查是否有 data-act 或长按菜单线索
  R.cardActions=document.querySelector('#discover-grid [data-act]')?.outerHTML?.slice(0,120)||null;
  return R;
})()`);
console.log(JSON.stringify(out,null,2));
ws.close();
