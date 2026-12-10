const PORT='9333';const fs=await import('fs');
const BASE='http://127.0.0.1:8766/index.html?lang=zh&v='+Date.now();
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(x){const r=await send('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true});return r.result?.result?.value}
const w=ms=>new Promise(r=>setTimeout(r,ms));await send('Runtime.enable');await send('Page.enable');
const MOCK=`(()=>{const o=window.fetch;window.fetch=async function(u,opt){const s=String(u);if(s.includes('/v1/movies/'))return new Response(JSON.stringify({id:1001,title:'花样年华',overview:'测试简介',genres:['剧情','爱情'],directors:['王家卫'],cast:['梁朝伟','张曼玉'],watch_options:[{region:'CN',platform:'iqiyi',label:'爱奇艺',cps_url:'https://iqiyi.example/x'},{region:'CN',platform:'tx',label:'腾讯视频',cps_url:'https://v.example/x'}]}),{status:200,headers:{'Content-Type':'application/json'}});if(s.includes('/v1/filter/query'))return new Response(JSON.stringify({items:[{id:1001,title:'花样年华',year:2000,rating:9,work_type:'movie',genres:['剧情']}],total:1,has_more:false}),{status:200,headers:{'Content-Type':'application/json'}});if(s.includes('/v1/'))return new Response(JSON.stringify({items:[],total:0,groups:[]}),{status:200,headers:{'Content-Type':'application/json'}});return o.apply(this,arguments)};})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
await send('Emulation.setDeviceMetricsOverride',{width:1440,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:BASE+'&mode=tv'});for(let i=0;i<40;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(350)}await w(600);
await ev("document.querySelector('.nav-item[data-nav=\\\"discover\\\"]')?.click()");await w(700);
await ev("document.querySelector('#discover-grid .card')?.click()");await w(1200);
// 滚到 actions 区
await ev("document.querySelector('#watch-options')?.scrollIntoView({block:'center'})");await w(300);
const shot=await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/shot_cps_detail.png',Buffer.from(shot.result.data,'base64'));
console.log('saved, watch=',await ev("document.querySelector('#watch-options')?.innerText.trim()"));
ws.close();
