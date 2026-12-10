const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
let page=list.find(t=>t.type==='page'&&t.url.includes('8766'));
if(!page)page=(await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json());
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pm=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pm.has(m.id)){pm.get(m.id)(m);pm.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,params={})=>new Promise(res=>{const n=++id;pm.set(n,res);ws.send(JSON.stringify({id:n,method:m,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');

let pass=0,fail=0;
const ck=(n,ok,info)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,'|',JSON.stringify(info))}};

// ===== 横版 =====
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8766/index.html?lang=zh&mode=tv&v='+Date.now()});
for(let i=0;i<50;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(200)}
await w(800);

// 语言按钮位置
const lang=JSON.parse(await ev("JSON.stringify({vis:!!document.querySelector('#lang-btn')&&getComputedStyle(document.querySelector('#lang-btn')).display!=='none',x:document.querySelector('#lang-btn')?.getBoundingClientRect().x,dock:getComputedStyle(document.querySelector('.side-lang-dock')).display,topAct:getComputedStyle(document.querySelector('.top-actions')).display})"));
ck('横版语言按钮在右上角可见',lang.vis&&lang.x>1000,{lang});
ck('左栏dock已隐藏',lang.dock==='none',lang);

// 菜单 toggle：榜单第一次点展开，第二次点收起
const t1=await ev(`(()=>{const tree=document.querySelector('#home-tree');const b=tree.querySelector('[data-mpath="chart"]');if(!b)return 'NOBTN';const body=()=>tree.querySelector('[data-mbody="chart"]');const s0=body()?body().classList.contains('hidden'):null;return JSON.stringify({s0,btn:!!b})})()`);
console.log('T1raw',t1);
// 更稳妥的实现（避免语法问题）
const toggleR=await ev(`(function(){
 const tree=document.querySelector('#home-tree');
 var b=tree?tree.querySelector('[data-mpath="chart"]'):null;
 if(!b)return JSON.stringify({err:'NOBTN'});
 function hid(){var x=tree.querySelector('[data-mbody="chart"]');return x?x.classList.contains('hidden'):'NOBODY';}
 var s0=hid();
 b.click(); var s1=hid();
 b=tree.querySelector('[data-mpath="chart"]'); b.click(); var s2=hid();
 return JSON.stringify({s0,s1,s2});
})()`);
console.log('TOGGLE',toggleR);
try{const t=JSON.parse(toggleR);ck('菜单第一次展开',t.s0===true&&t.s1===false,t);ck('菜单第二次收起',t.s2===true,t);}catch(e){ck('菜单toggle解析',false,toggleR)}

// 收起时回收子项：展开 chart→movie，再收起 chart，再展开 chart，movie 应仍收起
const recur=await ev(`(function(){
 const tree=document.querySelector('#home-tree');
 function q(p){return tree.querySelector('[data-mpath="'+p+'"]');}
 function hid(p){var x=tree.querySelector('[data-mbody="'+p+'"]');return x?x.classList.contains('hidden'):'NOBODY';}
 q('chart').click(); q('chart/movie').click();
 var before=hid('chart/movie');
 q('chart').click(); // 收起 chart
 q('chart').click(); // 再展开 chart
 var after=hid('chart/movie');
 return JSON.stringify({before,after});
})()`);
console.log('RECUR',recur);
try{const r=JSON.parse(recur);ck('收起父栏回收子项',r.before===false&&r.after===true,r);}catch(e){ck('回收解析',false,recur)}

// ===== 搜索页 =====
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await ev("document.querySelector('[data-nav=\"search\"]')?.click()");
await w(400);
const searchDOM=JSON.parse(await ev("JSON.stringify({page:document.querySelector('#page-search')?.classList.contains('on'),head:document.querySelector('#page-search .page-head')?.innerText||'',side:!!document.querySelector('#q-side'),result:!!document.querySelector('#search-result')})"));
console.log('SEARCHDOM',JSON.stringify(searchDOM));
ck('搜索页存在',searchDOM.page&&searchDOM.result,searchDOM);

process.exitCode=fail?1:0;
console.log('RESULT',pass+'/'+(pass+fail));
process.exit(0);
