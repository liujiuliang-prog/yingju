const PORT='9333';
const BASE='http://127.0.0.1:8766/index.html?lang=zh&v='+Date.now();
const fs=await import('fs');
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return{error:r.result.exceptionDetails.exception?.description};return r.result?.result?.value}
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
const MOCK=`(()=>{const orig=window.fetch;function mk(i){return{id:1000+i,title:'测试影片'+(i+1),year:2020+i%6,rating:9-i*.5,vote_avg:9-i*.5,vote_count:1000-i*100,popularity:1000-i*100,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情'],synopsis:'测试简介'};}const pool=Array.from({length:30},(_,i)=>mk(i));window.fetch=async function(url,opts){const u=String(url);if(u.includes('/v1/')){let d={};if(u.includes('/v1/filter/query'))d={items:pool.slice(0,12),total:12,has_more:true};else if(u.includes('/v1/filter/count'))d={total:60};else if(u.includes('/v1/works/options'))d={movie:{genres:[]},series:{genres:[]},variety:{genres:[]}};else if(u.includes('/v1/meta/filter-options'))d={genres:['动作','科幻','惊悚','剧情','喜剧','爱情','犯罪','冒险','动画','奇幻']};else d={items:[],total:0,groups:[]};return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}})}return orig.apply(this,arguments)};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
const results=[];function check(name,cond,extra=''){results.push({name,ok:!!cond});console.log((cond?'PASS':'FAIL')+' '+name+(extra?' :: '+extra:''))}
async function load(mode){await send('Emulation.setDeviceMetricsOverride',mode==='mobile'?{width:390,height:844,deviceScaleFactor:2,mobile:true}:{width:1440,height:900,deviceScaleFactor:1,mobile:false});await send('Page.navigate',{url:BASE+'&mode='+mode});for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(400)}await w(900)}

// ---------- 横版：DOM 嵌套层级 ----------
await load('tv');
let s=await ev(`(()=>{
  const roots=['home','discover','library'];
  return roots.map(r=>{
    const g=document.querySelector('.nav-group[data-group="'+r+'"]');
    const btn=g?.querySelector('.nav-item[data-nav-root]');
    const sub=g?.querySelector('.nav-sub');
    return {root:r,hasGroup:!!g,hasBtn:!!btn,subIsNextSibling:btn&&sub?btn.nextElementSibling===sub:false,subId:sub?.id};
  });
})()`);
console.log('DOM:',JSON.stringify(s));
check('三栏都有 nav-group 包裹',s.every(x=>x.hasGroup&&x.hasBtn));
check('子菜单紧跟在栏目按钮正下方',s.every(x=>x.subIsNextSibling));

// 进发现页：库按钮应在筛选子菜单下方（视觉 y 坐标）
await ev("document.querySelector('.nav-item[data-nav=\"discover\"]')?.click()");await w(900);
s=await ev(`(()=>{
  const disc=document.querySelector('.nav-group[data-group="discover"] .nav-sub');
  const libBtn=document.querySelector('.nav-group[data-group="library"] .nav-item');
  const open=disc&&!disc.classList.contains('hidden');
  return {open, discOn:disc?getComputedStyle(disc).display!=='none':false,
    order:disc&&libBtn?(disc.getBoundingClientRect().top < libBtn.getBoundingClientRect().top):false,
    discHidden:disc?.classList.contains('hidden'), libHidden:document.querySelector('#library-side')?.classList.contains('hidden')};
})()`);
check('点发现→筛选子菜单展开',s.open&&s.discOn,JSON.stringify(s));
check('库按钮被推到筛选子菜单下方',s.order);
check('切到发现时库子菜单自动收起',s.libHidden===true);
let shot=await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/shot_nest_discover_tv.png',Buffer.from(shot.result.data,'base64'));

// 再点发现＝收起
await ev("document.querySelector('.nav-item[data-nav=\"discover\"]')?.click()");await w(400);
s=await ev(`(()=>({folded:document.querySelector('#discover-side')?.classList.contains('folded'),hidden:document.querySelector('#discover-side')?.classList.contains('hidden')}))()`);
check('再点发现→整组收起（子菜单隐藏）',s.folded&&s.hidden,JSON.stringify(s));

// 点主页：主页子菜单展开、发现子菜单收起
await ev("document.querySelector('.nav-item[data-nav=\"home\"]')?.click()");await w(700);
s=await ev(`(()=>({
  homeOpen:!document.querySelector('#home-side')?.classList.contains('hidden'),
  discHidden:document.querySelector('#discover-side')?.classList.contains('hidden'),
  homeSegTop:document.querySelector('#home-side')?.getBoundingClientRect().top,
  discBtnTop:document.querySelector('.nav-item[data-nav="discover"]')?.getBoundingClientRect().top
}))()`);
check('点主页→主页子菜单展开',s.homeOpen);
check('主页子菜单在发现按钮上方（层级正确）',s.homeSegTop<s.discBtnTop);
check('切到主页时发现子菜单收起',s.discHidden===true);

// 点库：库子菜单展开且有 tabs
await ev("document.querySelector('.nav-item[data-nav=\"library\"]')?.click()");await w(700);
s=await ev(`(()=>({
  libOpen:!document.querySelector('#library-side')?.classList.contains('hidden'),
  tabs:document.querySelectorAll('#library-side [data-libtab]').length,
  homeHidden:document.querySelector('#home-side')?.classList.contains('hidden'),
  pageOn:document.querySelector('#page-library')?.classList.contains('on')
}))()`);
check('点库→库子菜单展开',s.libOpen,JSON.stringify(s));
check('库子菜单含4个筛选tab',s.tabs===4);
check('库页正常显示',s.pageOn===true);
shot=await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/shot_nest_library_tv.png',Buffer.from(shot.result.data,'base64'));

// ---------- 竖版：吸顶条仍正常 ----------
await load('mobile');
await ev("document.querySelector('[data-nav=\"discover\"]')?.click()");await w(900);
s=await ev(`(()=>{
  const bar=document.querySelector('#discover-side');
  const r=bar?.getBoundingClientRect();
  return {visible:bar?getComputedStyle(bar).display!=='none':false, top:Math.round(r?.top??-1),
    left:Math.round(r?.left??-1), height:Math.round(r?.height??0),
    drawerOn:document.querySelector('#filter-overlay')?.classList.contains('on')};
})()`);
check('竖版发现吸顶条仍显示',s.visible,JSON.stringify(s));
check('竖版吸顶条位于顶部56px',s.top===56);
check('竖版吸顶条通栏',s.left===0);
check('竖版进入发现抽屉默认关闭',s.drawerOn===false);
await ev("(()=>{const h=document.querySelector('#discover-side .sp-head');if(!h)return;const r=h.getBoundingClientRect();h.dispatchEvent(new MouseEvent('click',{bubbles:true,clientX:r.left+2,clientY:r.top+2}));})()");await w(400);
s=await ev(`(()=>({drawerOn:document.querySelector('#filter-overlay')?.classList.contains('on')}))()`);
check('竖版点吸顶条→抽屉打开',s.drawerOn===true);

const pass=results.filter(r=>r.ok).length;
console.log(`\n=== ${pass}/${results.length} PASS ===`);
ws.close();process.exit(pass===results.length?0:1);
