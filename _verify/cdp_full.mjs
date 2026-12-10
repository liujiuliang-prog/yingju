import { spawn } from 'child_process';
const CHROME='C:/Program Files/Google/Chrome/Application/chrome.exe';
const port=9334;
const proc=spawn(CHROME,['--headless=new','--disable-gpu','--no-sandbox','--disable-dev-shm-usage','--no-proxy-server',
  `--remote-debugging-port=${port}`,'--user-data-dir=C:/Users/wo92/AppData/Local/Temp/yj-cdp-full','about:blank'],{stdio:'ignore'});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
let targets;
for(let i=0;i<30;i++){try{targets=await (await fetch(`http://127.0.0.1:${port}/json`)).json();break}catch(e){await sleep(300)}}
const page=targets.find(t=>t.type==='page');
const ws=new WebSocket(page.webSocketDebuggerUrl);
await new Promise(r=>ws.onopen=r);
let id=0;const waits=new Map();const errors=[];
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&waits.has(m.id)){waits.get(m.id)(m);waits.delete(m.id)}
  else if(m.method==='Runtime.exceptionThrown')errors.push(m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text)};
const send=(method,params={})=>new Promise(r=>{const n=++id;waits.set(n,r);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async expr=>(await send('Runtime.evaluate',{expression:expr,returnByValue:true,awaitPromise:true})).result?.result?.value;
await send('Runtime.enable');await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride',{width:1600,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8899/index.html'});
await sleep(12000);
const snap=async()=>ev(`JSON.stringify({body:document.body.className,hrails:document.querySelectorAll('#home-rails .hrail').length,items:document.querySelectorAll('#home-rails .rail-item').length,btn:document.querySelector('#btn-layout')?.textContent,page:[...document.querySelectorAll('.page.on')].map(p=>p.id),recCards:document.querySelectorAll('#grid-rec .card').length})`);
console.log('1 初始宽屏:',await snap());
// 点击布局切换
await ev(`document.querySelector('#btn-layout').click()`);await sleep(600);
console.log('2 切换后:',await snap());
// 切回电视
await ev(`document.querySelector('#btn-layout').click()`);await sleep(600);
console.log('3 切回电视:',await snap());
// 手机窄屏自动判断（新页面、清 localStorage）
await ev(`localStorage.removeItem('yj_layout')`);
await send('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
await sleep(400);
// 手机模式下点击搜索导航
await ev(`document.querySelector('#nav .item[data-page="search"]').click()`);await sleep(500);
console.log('4 手机切搜索页:',await snap());
// 输入搜索词
await ev(`(()=>{const q=document.querySelector('#q');q.value='欢迎来龙餐馆';q.dispatchEvent(new Event('input',{bubbles:true}));})()`);await sleep(3500);
console.log('5 搜索结果:',await ev(`JSON.stringify({groups:[...document.querySelectorAll('#results .rgroup h3')].map(h=>h.textContent),cards:document.querySelectorAll('#results .card').length,titles:[...document.querySelectorAll('#results .card .t')].slice(0,5).map(x=>x.textContent)})`));
console.log('JS 异常数:',errors.length,errors.slice(0,3));
ws.close();proc.kill();
