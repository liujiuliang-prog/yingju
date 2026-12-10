import { readFileSync } from 'fs';
const chartsDoc=JSON.parse(readFileSync('../yingju-demo/cloud/snapshot/charts.json','utf-8'));
const charts=chartsDoc.charts;

const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
let page=list.find(t=>t.type==='page'&&t.url.includes('8766'));
if(!page)page=(await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json());
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pm=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pm.has(m.id)){pm.get(m.id)(m);pm.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,p={})=>new Promise(res=>{const n=++id;pm.set(n,res);ws.send(JSON.stringify({id:n,method:m,params:p}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');

// Mock fetch：/v1/charts 用本地重建数据；其它 /v1/ 返回空，避免 CORS/网络干扰
const MOCK=`(function(){
  var charts=${JSON.stringify(charts)};
  var o=window.fetch;
  window.fetch=function(u,opt){
    var s=String(u);
    if(s.indexOf('/v1/charts')>=0){
      var m=s.match(/[?&]key=([^&]+)/); var key=m?decodeURIComponent(m[1]):'';
      if(!key){return Promise.resolve(new Response(JSON.stringify({charts:Object.fromEntries(Object.entries(charts).map(function(e){return [e[0],{title:e[1].title,count:e[1].count}];}))}),{status:200,headers:{'Content-Type':'application/json'}}));}
      var c=charts[key];
      if(!c)return Promise.resolve(new Response(JSON.stringify({error:'unknown chart'}),{status:404,headers:{'Content-Type':'application/json'}}));
      return Promise.resolve(new Response(JSON.stringify({key:key,title:c.title,count:c.count,note:c.note,items:c.items}),{status:200,headers:{'Content-Type':'application/json'}}));
    }
    if(s.indexOf('/v1/')>=0)return Promise.resolve(new Response(JSON.stringify({items:[],total:0,groups:{}}),{status:200,headers:{'Content-Type':'application/json'}}));
    return o.apply(this,arguments);
  };
})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});

let pass=0,fail=0;
const ck=(n,ok,info)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,'|',JSON.stringify(info))}};

// ===== 横版 =====
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8766/index.html?lang=zh&mode=tv&e2e='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(200)}
await w(1000);

// 语言按钮右上角
const lang=JSON.parse(await ev("JSON.stringify({vis:getComputedStyle(document.querySelector('#lang-btn')).display!=='none',x:document.querySelector('#lang-btn').getBoundingClientRect().x,dock:getComputedStyle(document.querySelector('.side-lang-dock')).display})"));
ck('语言按钮右上角小尺寸',lang.vis&&lang.x>1000&&lang.dock==='none',lang);

// 菜单 toggle
const tg=JSON.parse(await ev(`(function(){var tree=document.querySelector('#home-tree');function hid(p){var x=tree.querySelector('[data-mbody="'+p+'"]');return x?x.classList.contains('hidden'):'X';}var s0=hid('chart');tree.querySelector('[data-mpath="chart"]').click();var s1=hid('chart');tree.querySelector('[data-mpath="chart"]').click();var s2=hid('chart');return JSON.stringify({s0,s1,s2});})()`));
ck('菜单点击展开↔收起',tg.s0===true&&tg.s1===false&&tg.s2===true,tg);
const rc=JSON.parse(await ev(`(function(){var tree=document.querySelector('#home-tree');function hid(p){var x=tree.querySelector('[data-mbody="'+p+'"]');return x?x.classList.contains('hidden'):'X';}tree.querySelector('[data-mpath="chart"]').click();tree.querySelector('[data-mpath="chart/movie"]').click();var b=hid('chart/movie');tree.querySelector('[data-mpath="chart"]').click();tree.querySelector('[data-mpath="chart"]').click();return JSON.stringify({b,a:hid('chart/movie')});})()`));
ck('收起父栏回收全部子项',rc.b===false&&rc.a===true,rc);

// 榜单入口渲染：逐个点击 pick，检查卡片来自正确榜单
async function testPick(tab,pick,expectTitles){
  await ev(`(function(){var t=document.querySelector('#home-tree');function q(p){return t.querySelector('[data-mpath="'+p+'"]');}if(q('chart')?.getAttribute('aria-expanded')!=='true')q('chart').click();if(q('chart/'+tab)?.getAttribute('aria-expanded')!=='true')q('chart/'+tab).click();q('chart/'+tab+'/pick_'+${JSON.stringify(pick)}).click();})()`);
  await w(700);
  const got=JSON.parse(await ev("JSON.stringify([...document.querySelectorAll('#page-home .card .title')].slice(0,5).map(e=>e.textContent))"));
  const ok=expectTitles.every(x=>got.some(g=>g.includes(x)));
  ck('榜单 '+pick+' 内容正确',ok,{expect:expectTitles,got});
}
await testPick('tv','hot_tv',['MobLand','豺狼的日子']);
await testPick('tv','rank_tv_filmarks',['重启人生','白色巨塔']);
await testPick('movie','filmarks_trend_movie',['小偷家族','驾驶我的车']);
await testPick('movie','filmarks_rec_movie',['欢乐时光','国宝']);
await testPick('tv','rank_tv_kr',['苦尽柑来遇见你']);

// 搜索页
await ev("document.querySelector('[data-nav=search]')?.click()");await w(300);
const s=JSON.parse(await ev("JSON.stringify({on:document.querySelector('#page-search').classList.contains('on'),q:!!document.querySelector('#q-side'),res:!!document.querySelector('#search-result')})"));
ck('搜索页左侧输入框+右侧结果区',s.on&&s.q&&s.res,s);

console.log('RESULT',pass+'/'+(pass+fail));
process.exitCode=fail?1:0;
process.exit(0);
