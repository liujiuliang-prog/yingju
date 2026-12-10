// v0.8.4 验证：横版去掉内容区重复大标题 / 账号卡片移到最下面 / 竖版不受影响
const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
for(const t of list){if(t.type==='page'&&/8766|8900/.test(t.url))await fetch('http://127.0.0.1:9333/json/close/'+t.id);}
const np=await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json();
const ws=new WebSocket(np.webSocketDebuggerUrl);let id=0;const pm=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pm.has(m.id)){pm.get(m.id)(m);pm.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,p={})=>new Promise(res=>{const n=++id;pm.set(n,res);ws.send(JSON.stringify({id:n,method:m,params:p}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
const wait=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
let pass=0,fail=0;const ck=(n,ok,i)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,JSON.stringify(i))}};

async function load(mode,ww,hh){
  await send('Emulation.setDeviceMetricsOverride',{width:ww,height:hh,deviceScaleFactor:1,mobile:mode==='mobile'});
  await send('Page.navigate',{url:'http://127.0.0.1:8900/index.html?lang=zh&mode='+mode+'&v='+Date.now()});
  for(let i=0;i<60;i++){
    const ok=await ev("document.body.classList.contains('ready')&&!!document.querySelector('#page-home .page-head h1')&&document.querySelector('#top-title')?.textContent!==''");
    if(ok===true)break;
    await w(200);
  }
  await w(400);
  await ev("localStorage.removeItem('yj_ui_lang')");
}

// ===== 横版 =====
await load('tv',1440,900);

// 主页：顶栏有"主页"，内容区 h1 应隐藏
let r=JSON.parse(await ev(`(function(){var h=document.querySelector('#page-home .page-head h1');var top=document.querySelector('#top-title');return JSON.stringify({top:top.textContent,h1:h?h.textContent:'NO',disp:h?getComputedStyle(h).display:'NO',sub:!!document.querySelector('#page-home .page-head .sub')})})()`));
console.log('HOME',JSON.stringify(r));
ck('横版主页内容区大标题隐藏',r.disp==='none'&&r.top==='主页',r);
ck('横版主页副标题保留',r.sub===true,r);

// 发现页
await ev("document.querySelector('[data-nav=discover]').click()");await w(900);
r=JSON.parse(await ev(`(function(){var h=document.querySelector('#page-discover .page-head h1');var top=document.querySelector('#top-title');return JSON.stringify({top:top.textContent,h1:h?h.textContent:'NO',disp:h?getComputedStyle(h).display:'NO'})})()`));
console.log('DISCOVER',JSON.stringify(r));
ck('横版发现页大标题隐藏',r.disp==='none'&&r.top==='发现',r);

// 搜索页
await ev("document.querySelector('[data-nav=search]').click()");await w(700);
r=JSON.parse(await ev(`(function(){var h=document.querySelector('#page-search .page-head h1');var top=document.querySelector('#top-title');return JSON.stringify({top:top.textContent,h1:h?h.textContent:'NO',disp:h?getComputedStyle(h).display:'NO',sub:!!document.querySelector('#page-search .page-head .sub')})})()`));
console.log('SEARCH',JSON.stringify(r));
ck('横版搜索页大标题隐藏+副标题保留',r.disp==='none'&&r.top==='搜索'&&r.sub===true,r);

// 榜单页：具体榜单名用 .keep 保留（先回主页，再逐级展开榜单树）
await ev("document.querySelector('[data-nav=home]').click()");await w(900);
for(const p of ['chart','chart/movie','chart/movie/pick_hot_movie']){
  await ev(`(function(){var b=document.querySelector('#home-tree [data-mpath="${p}"]');if(!b)return;var ae=b.getAttribute('aria-expanded');if(ae===null||ae==='false')b.click();})()`);
  await w(150);
}
await w(1200);
r=JSON.parse(await ev(`(function(){var h=document.querySelector('#page-home .page-head h1.keep');return JSON.stringify({txt:h?h.textContent:'NO',disp:h?getComputedStyle(h).display:'NO'})})()`));
console.log('CHART',JSON.stringify(r));
ck('榜单具体名称保留',r.txt!=='NO'&&r.disp!=='none'&&r.txt.length>0,r);

// 账户面板：账号卡片在最下面
await ev("document.querySelector('[data-nav-root=account]').click()");await w(400);
r=JSON.parse(await ev(`(function(){var s=document.querySelector('#account-side');var kart=document.querySelector('#side-user');var tree=document.querySelector('#account-tree');var kr=kart.getBoundingClientRect(),tr=tree.getBoundingClientRect();return JSON.stringify({kartY:Math.round(kr.y),treeY:Math.round(tr.y),treeBottom:Math.round(tr.bottom),order:[...s.children].map(c=>c.id||c.className)})})()`));
console.log('ACCOUNT',JSON.stringify(r));
ck('账号卡片在菜单列表下方',r.kartY>r.treeBottom&&r.treeY<r.kartY,r);
ck('side-user 为面板最后一项',/side-user$/.test(r.order[r.order.length-1]||''),r);

// ===== 竖版不受影响 =====
await load('mobile',390,844);
r=JSON.parse(await ev(`(function(){var h=document.querySelector('#page-home .page-head h1');var top=document.querySelector('#top-title');return JSON.stringify({topDisp:getComputedStyle(top).display,h1Disp:h?getComputedStyle(h).display:'NO'})})()`));
console.log('MOBILE',JSON.stringify(r));
ck('竖版顶栏标题隐藏',r.topDisp==='none',r);
ck('竖版内容区大标题保留',r.h1Disp!=='none'&&r.h1Disp!=='NO',r);

console.log('RESULT pass='+pass+' fail='+fail);
process.exit(fail?1:0);
