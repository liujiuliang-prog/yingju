// v0.8.2 端到端验证：菜单toggle / 榜单内容 / 语言按钮 / 搜索页 / 竖版
const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
for(const t of list){if(t.type==='page'&&/8766|8900/.test(t.url))await fetch('http://127.0.0.1:9333/json/close/'+t.id);}
const np=await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json();
const ws=new WebSocket(np.webSocketDebuggerUrl);let id=0;const pm=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pm.has(m.id)){pm.get(m.id)(m);pm.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,p={})=>new Promise(res=>{const n=++id;pm.set(n,res);ws.send(JSON.stringify({id:n,method:m,params:p}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
let pass=0,fail=0;const ck=(n,ok,i)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,JSON.stringify(i))}};

// ===== 横版 =====
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8900/index.html?lang=zh&mode=tv&v='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(200)}
await w(1200);

// 清 localStorage 语言残留，强制 zh
await ev("localStorage.removeItem('yj_ui_lang');");
await send('Page.reload',{ignoreCache:true});
for(let i=0;i<60;i++){if(await ev("!!document.querySelector('#home-tree [data-mpath=chart]')&&document.body.classList.contains('ready')"))break;await w(200)}
await w(1500);

const lang=JSON.parse(await ev("JSON.stringify({vis:getComputedStyle(document.querySelector('#lang-btn')).display!=='none',x:Math.round(document.querySelector('#lang-btn').getBoundingClientRect().x),dock:getComputedStyle(document.querySelector('.side-lang-dock')).display})"));
ck('横版语言按钮右上角小尺寸',lang.vis&&lang.x>1000&&lang.dock==='none',lang);

const tg=JSON.parse(await ev(`(function(){var t=document.querySelector('#home-tree');function hid(p){var x=t.querySelector('[data-mbody="'+p+'"]');return x?x.classList.contains('hidden'):'X';}var a=hid('chart');t.querySelector('[data-mpath="chart"]').click();var b=hid('chart');t.querySelector('[data-mpath="chart"]').click();return JSON.stringify({a,b,c:hid('chart')});})()`));
ck('菜单点击展开↔收起',tg.a===true&&tg.b===false&&tg.c===true,tg);
const rc=JSON.parse(await ev(`(function(){var t=document.querySelector('#home-tree');function hid(p){var x=t.querySelector('[data-mbody="'+p+'"]');return x?x.classList.contains('hidden'):'X';}t.querySelector('[data-mpath="chart"]').click();t.querySelector('[data-mpath="chart/movie"]').click();var b=hid('chart/movie');t.querySelector('[data-mpath="chart"]').click();t.querySelector('[data-mpath="chart"]').click();return JSON.stringify({b,a:hid('chart/movie')});})()`));
ck('收起父栏回收全部子项',rc.b===false&&rc.a===true,rc);

// 榜单内容：直接用 left menu 点击路径
async function pick(pathArr){
  for(const p of pathArr){await ev(`(function(){var b=document.querySelector('#home-tree [data-mpath="${p}"]');if(!b)return;var ae=b.getAttribute('aria-expanded');if(ae===null||ae==='false')b.click();})()`);await w(150);}
  await w(800);
  return JSON.parse(await ev("JSON.stringify({cards:[...document.querySelectorAll('#page-home .card .title')].slice(0,6).map(e=>e.textContent),note:[...document.querySelectorAll('#page-home .chart-note,.chart-note')].map(e=>e.textContent).slice(0,1)})"));
}
let r=await pick(['chart','chart/tv','chart/tv/pick_hot_tv']);
console.log('hot_tv cards',JSON.stringify(r.cards));
ck('实时热门电视=近年真剧集',r.cards.some(x=>x.includes('MobLand')||x.includes('豺狼'))&&!r.cards.some(x=>x.includes('大明王朝')),r);
r=await pick(['chart','chart/tv','chart/tv/pick_rank_tv_filmarks']);
console.log('jp cards',JSON.stringify(r.cards));
ck('日文榜=日本真剧集无电影',r.cards.some(x=>x.includes('重启人生')||x.includes('白色巨塔'))&&!r.cards.some(x=>x.includes('永遠の0')||x.includes('永远的0')),r);
r=await pick(['chart','chart/movie','chart/movie/pick_filmarks_trend_movie']);
console.log('fm trend cards',JSON.stringify(r.cards));
ck('Filmarks电影榜非空且是真电影',r.cards.length>0&&r.cards.some(x=>x.includes('小偷家族')||x.includes('驾驶我的车')||x.includes('东京物语')),r);
r=await pick(['chart','chart/movie','chart/movie/pick_filmarks_rec_movie']);
ck('Filmarks口碑电影榜非空',r.cards.length>0,r);
r=await pick(['chart','chart/tv','chart/tv/pick_rank_tv_kr']);
ck('韩剧榜非空真剧集',r.cards.length>0&&!r.cards.some(x=>x.includes('永远的0')),r);

// 搜索页
await ev("document.querySelector('[data-nav=search]')?.click()");await w(300);
const s=JSON.parse(await ev("JSON.stringify({on:document.querySelector('#page-search').classList.contains('on'),q:!!document.querySelector('#q-side'),res:!!document.querySelector('#search-result')})"));
ck('搜索页左输入右结果',s.on&&s.q&&s.res,s);

// ===== 竖版 =====
await send('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:2,mobile:true});
await send('Page.navigate',{url:'http://127.0.0.1:8900/index.html?lang=zh&mode=mobile&v='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(200)}
await w(1000);
const mob=JSON.parse(await ev("JSON.stringify({mode:document.body.className,cat:!!document.querySelector('#mobile-catalog'),tabs:getComputedStyle(document.querySelector('#bottom-tabs')).display})"));
ck('竖版底栏与栏目入口',/mobile/.test(mob.mode)&&mob.cat&&mob.tabs!=='none',mob);
// 打开底部菜单，验证多级 toggle
await ev("document.querySelector('#mobile-catalog').click()");await w(300);
const mt=JSON.parse(await ev(`(function(){var t=document.querySelector('#mobile-menu-tree');var b=t.querySelector('[data-mpath="home"]');return JSON.stringify({open:document.querySelector('#mobile-menu-overlay').classList.contains('on'),nodes:t.querySelectorAll('[data-mpath]').length,hasHome:!!b});})()`));
ck('竖版底部菜单可打开',mt.open&&mt.nodes>0,mt);

console.log('RESULT',pass+'/'+(pass+fail));
process.exitCode=fail?1:0;process.exit(0);
