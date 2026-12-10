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

const results=[];function check(name,cond,extra=''){results.push({name,ok:!!cond});console.log((cond?'PASS':'FAIL')+' '+name+(extra?' :: '+extra:''))}

// watch_options mock：电影 1001 同时有 CN + GLOBAL 渠道；1002 无任何渠道
const WATCH_OPTS=[
  {region:'CN',platform:'iqiyi',label:'爱奇艺',cps_url:'https://iqiyi.example/1001?from=truegrid'},
  {region:'CN',platform:'tx',label:'腾讯视频',cps_url:'https://v.example/1001?from=truegrid'},
  {region:'GLOBAL',platform:'prime_video',label:'Prime Video',cps_url:'https://amazon.com/prime?tag=US',onelink_url:'https://amazon.com/prime?tag=MAIN&linkCode=OneLink'}
];
const MOCK=`(()=>{const o=window.fetch;window.__cpsEvents=[];
try{Object.defineProperty(navigator,'language',{get:()=>(location.search.match(/devLang=([^&]+)/)||[])[1]||'zh-CN',configurable:true});Object.defineProperty(navigator,'languages',{get:()=>[(location.search.match(/devLang=([^&]+)/)||[])[1]||'zh-CN'],configurable:true});}catch(e){}
try{localStorage.clear();}catch(e){}
function card(id,title){return{id:id,title:title,year:2021,rating:8,vote_avg:8,vote_count:500,popularity:500,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情'],synopsis:'测试',poster:'',backdrop:''};}
window.fetch=async function(u,opt){const s=String(u);
if(s.includes('/v1/movies/1001'))return new Response(JSON.stringify({id:1001,title:'渠道测试片',overview:'测试',genres:[],directors:[],cast:[],watch_options:${JSON.stringify(WATCH_OPTS)}}),{status:200,headers:{'Content-Type':'application/json'}});
if(s.includes('/v1/movies/1002'))return new Response(JSON.stringify({id:1002,title:'无渠道片',overview:'测试',genres:[],directors:[],cast:[],watch_options:[]}),{status:200,headers:{'Content-Type':'application/json'}});
if(s.includes('/v1/user/event')){try{window.__cpsEvents.push(JSON.parse(opt.body));}catch(e){}return new Response('{}',{status:200,headers:{'Content-Type':'application/json'}});}
if(s.includes('/v1/filter/query')){const tid=window.__targetId||1001;return new Response(JSON.stringify({items:[card(tid,'目标影片')],total:1,has_more:false}),{status:200,headers:{'Content-Type':'application/json'}})}
if(s.includes('/v1/filter/count'))return new Response(JSON.stringify({total:2}),{status:200,headers:{'Content-Type':'application/json'}});
if(s.includes('/v1/works/options'))return new Response(JSON.stringify({movie:{genres:[]},series:{genres:[]},variety:{genres:[]}}),{status:200,headers:{'Content-Type':'application/json'}});
if(s.includes('/v1/meta/filter-options'))return new Response(JSON.stringify({genres:['剧情']}),{status:200,headers:{'Content-Type':'application/json'}});
if(s.includes('/v1/videos/embed'))return new Response(JSON.stringify({videos:[]}),{status:200,headers:{'Content-Type':'application/json'}});
if(s.includes('/v1/geo')){const gg=(location.search.match(/geo=([^&]+)/)||[])[1]||'';return new Response(JSON.stringify({country:gg,region:gg==='US'?'GLOBAL':(gg==='CN'?'CN':'')}),{status:200,headers:{'Content-Type':'application/json'}})}
if(s.includes('/v1/'))return new Response(JSON.stringify({items:[],total:0,groups:[]}),{status:200,headers:{'Content-Type':'application/json'}});
return o.apply(this,arguments)};
window.open=(u)=>{window.__lastOpen=u;return null};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});

const LANGMAP={zh:'zh-CN',hant:'zh-TW',en:'en-US',ja:'ja-JP',ko:'ko-KR'};
async function load(lang,geo){
  const dl=encodeURIComponent(LANGMAP[lang]||'zh-CN');
  await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
  await send('Page.navigate',{url:BASE+'&mode=tv&devLang='+dl+'&geo='+geo+'&u='+Date.now()});
  for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(350)}
  await w(700);
}
// 打开指定 id 的详情（直接构造卡片走 openDetail）
async function openCard(id,title){
  await ev(`window.__targetId=${id}`);
  // 进发现页触发 query，拿到该 id 的卡片后点击打开详情
  await ev(`document.querySelector('.nav-item[data-nav=\"discover\"]')?.click()`);
  await w(900);
  await ev(`document.querySelector('#discover-grid .card')?.click()`);
  await w(1000);
}

// ---------- CN 用户 ----------
await load('zh','CN');
await openCard(1001,'渠道测试片');
let s=await ev(`(()=>{const box=document.querySelector('#watch-options');return{
  text:box?.innerText.replace(/\\s+/g,' ').trim(),
  btns:Array.from(box?.querySelectorAll('[data-watch]')||[]).map(b=>({label:b.dataset.label,plat:b.dataset.plat,url:b.dataset.url}))
}})()`);
console.log('CN:',JSON.stringify(s));
check('CN用户看到2个国内渠道',s.btns.length===2&&s.btns.every(b=>['iqiyi','tx'].includes(b.plat)),JSON.stringify(s.btns));
check('CN用户不看到Prime Video',!s.btns.some(b=>b.plat==='prime_video'));
// 点击埋点 + 跳转
await ev(`document.querySelector('#watch-options [data-watch]')?.click()`);await w(300);
s=await ev(`(()=>({opened:window.__lastOpen||'',events:window.__cpsEvents.filter(e=>e.kind==='cps_click')}))()`);
check('点击跳转CPS链接',/iqiyi\.example/.test(s.opened),s.opened);
check('点击上报cps_click埋点',s.events.length===1&&s.events[0].payload?.user_region==='CN'&&s.events[0].payload?.movie_id===1001,JSON.stringify(s.events[0]));

// 无渠道降级
await openCard(1002,'无渠道片');
s=await ev(`(()=>({text:document.querySelector('#watch-options')?.innerText.trim(),btns:document.querySelectorAll('#watch-options [data-watch]').length}))()`);
check('无渠道片显示降级文案',/暂无正版观看渠道/.test(s.text)&&s.btns===0,JSON.stringify(s));

// ---------- GLOBAL 用户 ----------
await load('en','US');
await openCard(1001,'渠道测试片');
s=await ev(`(()=>{const box=document.querySelector('#watch-options');return{
  btns:Array.from(box?.querySelectorAll('[data-watch]')||[]).map(b=>({plat:b.dataset.plat,url:b.dataset.url})),
  text:box?.innerText.replace(/\\s+/g,' ').trim()
}})()`);
console.log('GLOBAL:',JSON.stringify(s));
check('海外用户只看到Prime Video',s.btns.length===1&&s.btns[0].plat==='prime_video',JSON.stringify(s.btns));
check('海外用户用OneLink链接',/linkCode=OneLink/.test(s.btns[0]?.url||''),s.btns[0]?.url);
check('海外文案为英文',/Watch Legally|Prime Video/.test(s.text),s.text);
await ev(`document.querySelector('#watch-options [data-watch]')?.click()`);await w(300);
s=await ev(`(()=>({opened:window.__lastOpen||'',events:window.__cpsEvents.filter(e=>e.kind==='cps_click')}))()`);
check('海外点击埋点user_region=GLOBAL',s.events.length===1&&s.events[0].payload?.user_region==='GLOBAL',JSON.stringify(s.events[0]));

// ---------- 无 geo 时按语言兜底 ----------
await load('ja','US');
await openCard(1001,'渠道测试片');
s=await ev(`(()=>Array.from(document.querySelectorAll('#watch-options [data-watch]')).map(b=>b.dataset.plat))()`);
check('日语界面+美国IP→GLOBAL(地区按IP不受UI语言影响)',s.length===1&&s[0]==='prime_video',JSON.stringify(s));

// ---------- 五语文案 ----------
// 五语文案：静态解析 I18N 各语种最终值（避免 mock 多次注入导致的语言串扰）
const fs2=await import('fs');
const html=fs2.readFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/static/index.html','utf8');
const i18nBlock=html.match(/const I18N = \{[\s\S]*?\n\};/)?.[0]||'';
function langValue(lang,key){
  const re=new RegExp('\\b'+lang+': \\{([\\s\\S]*?)\\n  \\},','g');let mm,last='';
  while((mm=re.exec(i18nBlock)))last=mm[1];
  return (last.match(new RegExp("'"+key+"': '([^']*)'"))||[])[1]||'';
}
check('繁中文案正确',langValue('hant','暂无正版观看渠道').includes('暫無'),langValue('hant','暂无正版观看渠道'));
check('日文文案正确',langValue('ja','暂无正版观看渠道').includes('正版視聴'),langValue('ja','暂无正版观看渠道'));
check('韩文文案正确',langValue('ko','暂无正版观看渠道').includes('정식 시청'),langValue('ko','暂无正版观看渠道'));
check('英文文案正确',/No legal/.test(langValue('en','暂无正版观看渠道')),langValue('en','暂无正版观看渠道'));

const pass=results.filter(r=>r.ok).length;
console.log(`\n=== ${pass}/${results.length} PASS ===`);
ws.close();process.exit(pass===results.length?0:1);
