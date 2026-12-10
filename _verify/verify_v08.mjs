const PORT='9333';
const BASE='http://127.0.0.1:8766/index.html?lang=zh&v='+Date.now();
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
const errs=[];
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)} if(m.method==='Runtime.exceptionThrown')errs.push(m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text)});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value}
const w=ms=>new Promise(r=>setTimeout(r,ms));
let pass=0,fail=0;
const ck=(n,ok,info)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,'|',JSON.stringify(info))}};
await send('Runtime.enable');await send('Page.enable');
const MOCK=`(()=>{const o=window.fetch;const pool=Array.from({length:12},(_,i)=>({id:1000+i,title:'T'+i,year:2024,rating:9,work_type:'movie',regions:['US'],langs:['en'],genres:['剧情']}));window.fetch=async function(u){if(String(u).includes('/v1/'))return new Response(JSON.stringify({items:pool,total:12}),{status:200,headers:{'Content-Type':'application/json'}});return o.apply(this,arguments)};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});

// ---------- 横版 ----------
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:BASE+'&mode=tv'});
for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(300)}await w(700);
ck('横版就绪',await ev("document.body.classList.contains('ready')"));
const lv=s=>ev(`[...document.querySelectorAll('${s}')].filter(b=>getComputedStyle(b).display!=='none').map(b=>b.textContent.trim())`);
ck('推荐改名本站个性推荐',(await ev(`document.querySelector('#home-tree [data-mpath="recommend"]').textContent.trim()`))==='本站个性推荐',await ev(`document.querySelector('#home-tree [data-mpath="recommend"]').textContent.trim()`));
const click=async(p,box='#home-tree')=>{await ev(`document.querySelector('${box} [data-mpath="${p}"]')?.click()`);await w(250)};
await click('hot');
ck('热播三级=电影/电视剧/综艺',JSON.stringify(await lv('#home-tree [data-mbody="hot"] > .tree-node > [data-mpath]'))===JSON.stringify(['热播电影','热播电视剧','热播综艺']),await lv('#home-tree [data-mbody="hot"] > .tree-node > [data-mpath]'));
await click('hot/movie');
const hotKids=await lv('#home-tree [data-mbody="hot/movie"] > .tree-node > [data-mpath]');
ck('热播下级只有地区/排序',JSON.stringify(hotKids)===JSON.stringify(['地区筛选','排序']),hotKids);
await click('hot/movie/region');
const regs=await lv('#home-tree [data-mbody="hot/movie/region"] > .tree-node > [data-mpath]');
ck('地区首项为全部',regs[0]==='全部',regs);
await ev(`document.querySelector('#home-tree [data-mpath="chart"]').click()`);await w(250);
await click('chart/movie');
const movieCharts=await lv('#home-tree [data-mbody="chart/movie"] > .tree-node > [data-mpath]');
ck('榜单电影5项含Filmarks两榜',JSON.stringify(movieCharts)===JSON.stringify(['实时热门电影','一周口碑电影榜','豆瓣电影Top250','IMDb Top200','Filmarks热门榜 · トレンド','Filmarks热门榜 · おすすめ']),movieCharts);
await click('chart');await click('chart/tv');
const tvCharts=await lv('#home-tree [data-mbody="chart/tv"] > .tree-node > [data-mpath]');
ck('榜单电视剧含实时热门+中日韩美',tvCharts.length===6&&tvCharts[0]==='实时热门电视'&&tvCharts[1].includes('豆瓣')&&tvCharts[2].includes('Filmarks'),tvCharts);

// ---------- 竖版 ----------
await send('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:2,mobile:true});
await send('Page.navigate',{url:BASE+'&mode=mobile'});
for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(300)}await w(700);
ck('竖版就绪',await ev("document.body.classList.contains('mobile')&&document.body.classList.contains('ready')"));
ck('顶栏栏目按钮可见',await ev(`getComputedStyle(document.querySelector('#mobile-catalog')).display!=='none'`));
// 打开面板
await ev(`document.querySelector('#mobile-catalog').click()`);await w(350);
ck('面板已打开',await ev(`document.querySelector('#mobile-menu-overlay').classList.contains('on')`));
const mv=(box)=>ev(`[...document.querySelectorAll('${box} > .tree-node > [data-mpath]')].filter(b=>getComputedStyle(b).display!=='none').map(b=>b.textContent.trim())`);
ck('竖版一级三项=推荐/热播/榜单',JSON.stringify(await mv('#mobile-menu-tree'))===JSON.stringify(['本站个性推荐','热播','榜单']),await mv('#mobile-menu-tree'));
ck('竖版初始无子级展开',(await ev(`document.querySelectorAll('#mobile-menu-tree .tree-body:not(.hidden)').length`))===0);
const mclick=async(p)=>{await ev(`document.querySelector('#mobile-menu-tree [data-mpath="${p}"]')?.click()`);await w(300)};
await mclick('hot');
ck('点热播显示三级3项',JSON.stringify(await mv('#mobile-menu-tree [data-mbody="hot"]'))===JSON.stringify(['热播电影','热播电视剧','热播综艺']),await mv('#mobile-menu-tree [data-mbody="hot"]'));
ck('面包屑显示 主页›热播',(await ev(`document.querySelector('#mm-crumb').textContent`)).includes('热播'),await ev(`document.querySelector('#mm-crumb').textContent`));
await mclick('hot/movie');
ck('点电影出地区/排序',JSON.stringify(await mv('#mobile-menu-tree [data-mbody="hot/movie"]'))===JSON.stringify(['地区筛选','排序']),await mv('#mobile-menu-tree [data-mbody="hot/movie"]'));
await mclick('hot/movie/region');
ck('点地区出全部等选项',(await mv('#mobile-menu-tree [data-mbody="hot/movie/region"]'))[0]==='全部',await mv('#mobile-menu-tree [data-mbody="hot/movie/region"]'));
// 返回键关闭
await ev(`window.__pinweiBack()`);await w(200);
ck('返回键关闭面板',!(await ev(`document.querySelector('#mobile-menu-overlay').classList.contains('on')`)));
// 账户栏目
await ev(`document.querySelector('.bottom-tabs [data-nav="settings"]').click()`);await w(400);
await ev(`document.querySelector('#mobile-catalog').click()`);await w(350);
ck('竖版账户树含应用介绍/使用帮助',(await ev(`document.querySelector('#mobile-menu-tree').textContent`)).includes('应用介绍')&&(await ev(`document.querySelector('#mobile-menu-tree').textContent`)).includes('使用帮助'));

console.log('ERRORS',JSON.stringify(errs));
console.log('RESULT',pass+'/'+(pass+fail));
process.exitCode=fail?1:0;
