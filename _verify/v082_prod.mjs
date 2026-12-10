// 生产线上最终验证：生产页面 + 线上 API 真实数据
const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
for(const t of list){if(t.type==='page'&&/yingju-web|localhost|127\.0\.0\.1/.test(t.url))await fetch('http://127.0.0.1:9333/json/close/'+t.id);}
const np=await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json();
const ws=new WebSocket(np.webSocketDebuggerUrl);let id=0;const pm=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pm.has(m.id)){pm.get(m.id)(m);pm.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,p={})=>new Promise(res=>{const n=++id;pm.set(n,res);ws.send(JSON.stringify({id:n,method:m,params:p}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
let pass=0,fail=0;const ck=(n,ok,i)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,JSON.stringify(i))}};

await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'https://yingju-web.pages.dev/index.html?lang=zh&mode=tv&prod='+Date.now()});
for(let i=0;i<80;i++){if(await ev("!!document.querySelector('#home-tree [data-mpath=chart]')&&document.body.classList.contains('ready')"))break;await w(250)}
await w(1500);

// 语言按钮位置
const lang=JSON.parse(await ev("JSON.stringify({vis:getComputedStyle(document.querySelector('#lang-btn')).display!=='none',x:Math.round(document.querySelector('#lang-btn').getBoundingClientRect().x),dock:getComputedStyle(document.querySelector('.side-lang-dock')).display})"));
ck('生产语言按钮右上角',lang.vis&&lang.x>1000&&lang.dock==='none',lang);

// 菜单 toggle
const tg=JSON.parse(await ev(`(function(){var t=document.querySelector('#home-tree');function hid(p){var x=t.querySelector('[data-mbody="'+p+'"]');return x?x.classList.contains('hidden'):'X';}var a=hid('chart');t.querySelector('[data-mpath="chart"]').click();var b=hid('chart');t.querySelector('[data-mpath="chart"]').click();return JSON.stringify({a,b,c:hid('chart')});})()`));
ck('生产菜单展开↔收起',tg.a===true&&tg.b===false&&tg.c===true,tg);

// 榜单：逐个选，验证卡片
async function pick(pathArr){
  for(const p of pathArr){await ev(`(function(){var b=document.querySelector('#home-tree [data-mpath="${p}"]');if(!b)return;var ae=b.getAttribute('aria-expanded');if(ae===null||ae==='false')b.click();})()`);await w(140);}
  await w(1200);
  return JSON.parse(await ev("JSON.stringify({cards:[...document.querySelectorAll('#page-home .card .title')].slice(0,6).map(e=>e.textContent),note:document.querySelector('#page-home .chart-note')?.textContent||''})"));
}
let r=await pick(['chart','chart/tv','chart/tv/pick_hot_tv']);
console.log('hot_tv',JSON.stringify(r.cards));
ck('生产实时热门电视=近年真剧集',r.cards.length>0&&!r.cards.some(x=>x.includes('大明王朝')),r);
r=await pick(['chart','chart/movie','chart/movie/pick_filmarks_trend_movie']);
console.log('fm',JSON.stringify(r.cards));
ck('生产Filmarks电影榜非空真电影',r.cards.length>0&&r.cards.some(x=>/小偷家族|驾驶我的车|东京物语|怪物|花火|砂之女/.test(x)),r);
r=await pick(['chart','chart/tv','chart/tv/pick_rank_tv_filmarks']);
console.log('jp',JSON.stringify(r.cards));
ck('生产日文榜=真剧集无电影',r.cards.length>0&&!r.cards.some(x=>x.includes('永遠の0')||x.includes('永远的0')),r);

// 搜索页
await ev("document.querySelector('[data-nav=search]')?.click()");await w(300);
const s=JSON.parse(await ev("JSON.stringify({on:document.querySelector('#page-search').classList.contains('on'),q:!!document.querySelector('#q-side'),res:!!document.querySelector('#search-result')})"));
ck('生产搜索页左输入右结果',s.on&&s.q&&s.res,s);

console.log('RESULT',pass+'/'+(pass+fail));
process.exitCode=fail?1:0;process.exit(0);
