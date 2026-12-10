const PORT='9333';
const URL='http://127.0.0.1:8766/index.html?lang=zh&mode=tv&v='+Date.now();
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value}
const w=ms=>new Promise(r=>setTimeout(r,ms));
let pass=0,fail=0;
function ck(name,ok,info){if(ok){pass++;console.log('PASS',name)}else{fail++;console.log('FAIL',name,'|',JSON.stringify(info))}}
await send('Runtime.enable');await send('Page.enable');
const MOCK=`(()=>{const o=window.fetch;const pool=Array.from({length:12},(_,i)=>({id:1000+i,title:'T'+i,year:2024,rating:9,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情']}));window.fetch=async function(u){if(String(u).includes('/v1/'))return new Response(JSON.stringify({items:pool,total:12}),{status:200,headers:{'Content-Type':'application/json'}});return o.apply(this,arguments)};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:URL});
for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(300)}await w(700);
ck('页面就绪',await ev("document.body.classList.contains('ready')"));
ck('一级栏目=主页/发现/搜索/库/账户与帮助',JSON.stringify(await ev(`[...document.querySelectorAll('.nav-main [data-nav-root]')].map(b=>b.dataset.navRoot)`))===JSON.stringify(['home','discover','search','library','account']),await ev(`[...document.querySelectorAll('.nav-main [data-nav-root]')].map(b=>b.dataset.navRoot)`));
const lv=async p=>ev(`[...document.querySelectorAll('${p}')].filter(b=>getComputedStyle(b).display!=='none').map(b=>b.textContent.trim())`);
// 初始：主页只显示 推荐/热播/榜单，热播子级隐藏
ck('初始只显示3个二级项',JSON.stringify(await lv('#home-tree > .tree-node > [data-mpath]'))===JSON.stringify(['推荐','热播','榜单']));
ck('初始无三级展开',(await ev(`document.querySelectorAll('#home-tree .tree-body:not(.hidden)').length`))===0);
// 点热播 → 只出 热播电影/电视剧/综艺
await ev(`document.querySelector('#home-tree [data-mpath="home/hot"]').click()`);await w(400);
ck('点热播显示三级3项',JSON.stringify(await lv('#home-tree [data-mbody="home/hot"] > .tree-node > [data-mpath]'))===JSON.stringify(['热播电影','热播电视剧','热播综艺']),await lv('#home-tree [data-mbody="home/hot"] > .tree-node > [data-mpath]'));
// 点电影 → 出 地区筛选/排序/时间/评分
await ev(`document.querySelector('#home-tree [data-mpath="home/hot/movie"]').click()`);await w(400);
ck('点热播电影出4个筛选组',JSON.stringify(await lv('#home-tree [data-mbody="home/hot/movie"] > .tree-node > [data-mpath]'))===JSON.stringify(['地区筛选','排序','时间','评分']),await lv('#home-tree [data-mbody="home/hot/movie"] > .tree-node > [data-mpath]'));
// 点地区筛选 → 出选项
await ev(`document.querySelector('#home-tree [data-mpath="home/hot/movie/region"]').click()`);await w(400);
ck('点地区筛选出选项',JSON.stringify(await lv('#home-tree [data-mbody="home/hot/movie/region"] > .tree-node > [data-mpath]'))===JSON.stringify(['全部','华语区','美加','日本','韩国']),await lv('#home-tree [data-mbody="home/hot/movie/region"] > .tree-node > [data-mpath]'));
// 同级互斥：点榜单后热播整支收起
await ev(`document.querySelector('#home-tree [data-mpath="home/chart"]').click()`);await w(400);
ck('点榜单后热播收起',(await ev(`document.querySelector('#home-tree [data-mbody="home/hot"]').classList.contains('hidden')`))===true);
// 账户栏目
await ev(`document.querySelector('.nav-item[data-nav="account"]').click()`);await w(400);
ck('账户与帮助可展开',(await ev(`document.querySelector('#account-side').classList.contains('hidden')`))===false);
ck('账户含5项+界面语言',JSON.stringify(await lv('#account-tree > .tree-node > [data-mpath]'))===JSON.stringify(['登入/注册','偏好测试','应用介绍','使用帮助','账号管理','App 下载','界面语言']),await lv('#account-tree > .tree-node > [data-mpath]'));
// 右侧无动作按钮
ck('右侧无换一批/查看全部',(await ev(`document.querySelectorAll('#page-home .link-btn, #page-home .board-chip').length`))===0);
// JS 错误
console.log('RESULT',pass+'/'+ (pass+fail));
process.exitCode=fail?1:0;
