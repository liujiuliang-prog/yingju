// v0.8.3 验证：竖版栏目菜单改为「从顶部栏下拉的抽屉」+ 收起按钮绑定 + 逐级展开/面包屑 + 横版不回归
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

// ===== 竖版（手机 390x844）=====
await send('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
await send('Page.navigate',{url:'http://127.0.0.1:8900/index.html?lang=zh&mode=mobile&v='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')&&!!document.querySelector('#mobile-catalog')"))break;await w(200)}
await w(1000);
await ev("localStorage.removeItem('yj_ui_lang');");
await send('Page.reload',{ignoreCache:true});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')&&!!document.querySelector('#mobile-catalog')"))break;await w(200)}
await w(1000);

ck('竖版模式命中', await ev("document.body.classList.contains('mobile')")===true, '');

// 触发 ☰ 打开菜单
await ev("document.querySelector('#mobile-catalog').click()");
await w(400);
const geo=JSON.parse(await ev(`(function(){
  var ov=document.querySelector('#mobile-menu-overlay');
  var sh=document.querySelector('.mobile-menu-sheet');
  var r=sh.getBoundingClientRect();
  var cs=getComputedStyle(ov);
  return JSON.stringify({on:ov.classList.contains('on'), y:Math.round(r.y), w:Math.round(r.width), h:Math.round(r.height),
    align:cs.alignItems, padTop:cs.paddingTop, radius:getComputedStyle(sh).borderBottomLeftRadius+'/'+getComputedStyle(sh).borderTopLeftRadius});
})()`));
console.log('GEO',JSON.stringify(geo));
ck('菜单已打开', geo.on===true, geo);
ck('从顶部主导航下方展开(y≈108)', geo.y>=104&&geo.y<=112, geo); // v0.8.8：主导航移顶部，抽屉起点=56顶栏+52导航
ck('全宽抽屉', geo.w>=380, geo);
ck('顶部对齐+顶栏与主导航留白', (geo.align==='flex-start'||geo.align==='flow-start')&&geo.padTop==='108px', geo);
ck('圆角翻转(底圆顶方)', geo.radius.startsWith('18px')&&geo.radius.endsWith('0px'), geo);

// 逐级展开：点主页 → 看子项出现
const lv=JSON.parse(await ev(`(function(){
  var box=document.querySelector('#mobile-menu-tree');
  var rootBtns=[...box.querySelectorAll('[data-mpath]')].map(b=>b.dataset.mpath);
  var nd=box.querySelector('[data-mpath="chart"]');
  var before=box.querySelector('[data-mbody="chart"]')?.classList.contains('hidden');
  nd.click();
  // 竖版点击后整棵树重渲染，需重新取节点
  var after=box.querySelector('[data-mbody="chart"]')?.classList.contains('hidden');
  var exp=box.querySelector('[data-mpath="chart"]').getAttribute('aria-expanded');
  return JSON.stringify({rootBtns:rootBtns.length,before,after,exp});
})()`));
console.log('LEVEL',JSON.stringify(lv));
ck('逐级展开生效', lv.before===true&&lv.after===false&&lv.exp==='true', lv);

// 收起按钮绑定
await ev("document.querySelector('#mm-close').click()");
await w(250);
ck('收起按钮可关闭', await ev("!document.querySelector('#mobile-menu-overlay').classList.contains('on')")===true,'');

// 再打开：点叶子动作后自动收起（点底部 tab 无关的菜单叶子：搜索）
await ev("document.querySelector('#mobile-catalog').click()");
await w(300);
const leaf=await ev(`(function(){
  var box=document.querySelector('#mobile-menu-tree');
  var b=box.querySelector('[data-mpath="chart/movie/pick_hot_movie"]')||box.querySelector('[data-mpath="recommend/refresh"]');
  if(!b)return 'NOLEAF';
  b.click();return 'CLICKED';
})()`);
await w(350);
const closed=await ev("!document.querySelector('#mobile-menu-overlay').classList.contains('on')");
console.log('LEAF',leaf,closed);
ck('叶子动作后自动收起', leaf==='CLICKED'&&closed===true, {leaf,closed});

// 面包屑存在且可点（展开两级后）
await ev("document.querySelector('#mobile-catalog').click()");
await w(250);
await ev(`(function(){var box=document.querySelector('#mobile-menu-tree');
  var h=box.querySelector('[data-mpath="chart"]'); if(h&&h.getAttribute('aria-expanded')==='false')h.click();})()`);
await w(200);
const crumb=JSON.parse(await ev(`(function(){
  var el=document.querySelector('#mm-crumb');
  return JSON.stringify({html:el.innerHTML.slice(0,200),btns:[...el.querySelectorAll('[data-mcrumb]')].map(b=>b.dataset.mcrumb)});
})()`));
console.log('CRUMB',JSON.stringify(crumb));
ck('面包屑可用', crumb.btns&&crumb.btns.length>=1, crumb);
await ev("document.querySelector('#mm-close').click()");await w(200);

// ===== 横版回归：侧栏手风琴仍在、顶部抽屉样式不误伤 =====
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8900/index.html?lang=zh&mode=tv&v='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')&&!!document.querySelector('#home-tree [data-mpath=chart]')"))break;await w(200)}
await w(1000);
const tv=JSON.parse(await ev(`(function(){
  var t=document.querySelector('#home-tree');
  var before=t.querySelector('[data-mbody="chart"]').classList.contains('hidden');
  t.querySelector('[data-mpath="chart"]').click();
  var after=t.querySelector('[data-mbody="chart"]').classList.contains('hidden');
  t.querySelector('[data-mpath="chart"]').click(); // 重渲染后重新取
  var back=t.querySelector('[data-mbody="chart"]').classList.contains('hidden');
  return JSON.stringify({before,after,back,sideVisible:getComputedStyle(document.querySelector('#sidebar')).display!=='none'});
})()`));
console.log('TV',JSON.stringify(tv));
ck('横版侧栏手风琴展开↔收起正常', tv.before===true&&tv.after===false&&tv.back===true&&tv.sideVisible, tv);

console.log('RESULT pass='+pass+' fail='+fail);
process.exit(fail?1:0);
