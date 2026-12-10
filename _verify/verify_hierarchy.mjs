const PORT='9333';
const BASE='http://127.0.0.1:8766/index.html?lang=zh&v='+Date.now();
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return{error:r.result.exceptionDetails.exception?.description};return r.result?.result?.value}
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
const MOCK=`(()=>{const orig=window.fetch;function mk(i){return{id:1000+i,title:'测试影片'+(i+1),year:2020+i%6,rating:9-i*.5,vote_avg:9-i*.5,vote_count:1000-i*100,popularity:1000-i*100,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情'],synopsis:'测试简介'};}const pool=Array.from({length:30},(_,i)=>mk(i));window.fetch=async function(url,opts){const u=String(url);if(u.includes('/v1/')){let d={};if(u.includes('/v1/filter/query')||u.includes('/v1/recommend')||u.includes('/v1/hot')||u.includes('/v1/charts'))d={items:pool.slice(0,12),total:12,has_more:true};else if(u.includes('/v1/filter/count'))d={total:60};else if(u.includes('/v1/works/options'))d={movie:{genres:[]},series:{genres:[]},variety:{genres:[]}};else if(u.includes('/v1/meta/filter-options'))d={genres:['动作','科幻']};else d={items:[],total:0,groups:[]};return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}})}return orig.apply(this,arguments)};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
const results=[];function check(name,cond,extra=''){results.push({name,ok:!!cond});console.log((cond?'PASS':'FAIL')+' '+name+(extra?' :: '+extra:''))}
async function load(mode){await send('Emulation.setDeviceMetricsOverride',mode==='mobile'?{width:390,height:844,deviceScaleFactor:2,mobile:true}:{width:1440,height:900,deviceScaleFactor:1,mobile:false});await send('Page.navigate',{url:BASE+'&mode='+mode});for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(400)}await w(1500)}

// ---------- 横版：三级菜单 ----------
await load('tv');
let s=await ev(`(()=>{
  const tree=[...document.querySelectorAll('#home-tree .tree-head')].map(b=>b.textContent.trim());
  const sec=[...document.querySelectorAll('#home-tree [data-tree-body]')].map(b=>({k:b.dataset.treeBody,hidden:b.classList.contains('hidden')}));
  const bottomOrder=[...document.querySelector('.nav-bottom').children].map(e=>e.id||e.className.split(' ')[0]);
  return {tree,sec,bottomOrder,
    searchNav:!!document.querySelector('.nav-group[data-group="search"] [data-nav-root]'),
    qside:!!document.querySelector('#q-side'),
    scopeBtns:[...document.querySelectorAll('#search-scope button')].map(b=>b.textContent.trim()),
    helpText:document.querySelector('#side-support')?.textContent.trim(),
    account末:document.querySelector('.nav-bottom').lastElementChild?.className,
    homeActionsInRight:!!document.querySelector('#page-home #board-more, #page-home .board-open-filter, #page-home [data-board="taste"], #page-home .board-filter-bar'),
  };
})()`);
check('主页三级菜单=推荐/热播/榜单', JSON.stringify(s?.tree)===JSON.stringify(['推荐','热播','榜单']), JSON.stringify(s?.tree));
check('推荐默认展开', s?.sec?.find(x=>x.k==='recommend')?.hidden===false);
check('热播/榜单默认收起', s?.sec?.filter(x=>x.k!=='recommend').every(x=>x.hidden===true), JSON.stringify(s?.sec));
check('账户在最下方(按DOM顺序)', s?.bottomOrder?.slice(-2).join(',')==='side-user,sponsor-line', JSON.stringify(s?.bottomOrder));
check('搜索栏目在左侧', s?.searchNav && s?.qside);
// 搜索范围在进入搜索页后校验
check('帮助文案含帮助', (s?.helpText||'').includes('帮助'), s?.helpText);
check('右侧无任何动作控件', s?.homeActionsInRight===false);

// 点击热播 → 展开地区+排序+榜名(榜单)
await ev(`document.querySelector('#home-tree [data-tree="hot"]').click()`);await w(1000);
s=await ev(`(()=>({hidden:document.querySelector('[data-tree-body="hot"]').classList.contains('hidden'),
 keys:[...document.querySelectorAll('[data-tree-body="hot"] [data-hk]')].map(b=>b.dataset.hk),
 rightActions:!!document.querySelector('#page-home #board-more, #page-home .board-open-filter, #page-home .board-filter-bar')}))()`);
check('热播展开且含地区/排序', s?.hidden===false && s?.keys?.includes('region') && s?.keys?.includes('sort'), JSON.stringify(s));
check('热播右侧无筛选条', s?.rightActions===false);

await ev(`document.querySelector('#home-tree [data-tree="chart"]').click()`);await w(700);
s=await ev(`(()=>({hidden:document.querySelector('[data-tree-body="chart"]').classList.contains('hidden'),
 keys:[...document.querySelectorAll('[data-tree-body="chart"] [data-hk]')].map(b=>b.dataset.hk),
 cards:document.querySelectorAll('#page-home #board-grid .card').length}))()`);
check('榜单展开且含榜名/排序', s?.hidden===false && s?.keys?.includes('chart') && s?.keys?.includes('sort'), JSON.stringify(s));
check('榜单右侧仍有影片卡片', s?.cards>0, 'cards='+s?.cards);

// 帮助弹窗含赞助
await ev(`document.querySelector('#side-support').click()`);await w(200);
s=await ev(`document.querySelector('#modal-box')?.textContent||''`);
check('帮助含完整指南与赞助', s?.includes('操作指南')&&s?.includes('账户操作')&&s?.includes('赞助品味')&&s?.includes('版本与更新'), (s||'').slice(0,80));
await ev(`document.querySelector('#support-ok')?.click()`);await w(150);

// 搜索范围切换
await ev(`document.querySelector('[data-nav="search"]').click()`);await w(700);
await ev(`document.querySelector('[data-search-scope="person"]').click()`);await w(200);
s=await ev(`(()=>({scope:(window.state?.searchScope)||document.querySelector('[data-search-scope="person"]')?.classList.contains('on'),
 rightInput:!!document.querySelector('#page-search input, #page-search .search-hero')}))()`);
check('人名搜索选中且右侧无搜索框', s?.scope===true||s?.scope==='person' && s?.rightInput===false, JSON.stringify(s));

// ---------- 竖版回归 ----------
await load('mobile');
s=await ev(`(()=>({bodyMobile:document.body.classList.contains('mobile'),
 bodyTV:document.body.classList.contains('tv'),
 pageHome:!!document.querySelector('#page-home'),
 cards:document.querySelectorAll('#page-home .card').length,
 rightActions:!!document.querySelector('#page-home #board-more, #page-home .board-open-filter'),
 discoverBar:!!document.querySelector('#discover-side')}))()`);
check('竖版 body.mobile 生效', s?.bodyMobile===true && s?.bodyTV===false, JSON.stringify(s));
check('竖版主页无动作按钮', s?.rightActions===false);
check('竖版发现吸顶条保留', s?.discoverBar===true);

const pass=results.filter(r=>r.ok).length;
console.log(`\n==== ${pass}/${results.length} PASS ====`);
if(pass!==results.length)process.exitCode=1;
