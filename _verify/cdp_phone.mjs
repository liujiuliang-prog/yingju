import { spawn } from 'child_process';
const CHROME='C:/Program Files/Google/Chrome/Application/chrome.exe';
const port=9335;
const proc=spawn(CHROME,['--headless=new','--disable-gpu','--no-sandbox','--disable-dev-shm-usage','--no-proxy-server',
  `--remote-debugging-port=${port}`,'--user-data-dir=C:/Users/wo92/AppData/Local/Temp/yj-cdp-phone','about:blank'],{stdio:'ignore'});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
let t;for(let i=0;i<30;i++){try{t=await (await fetch(`http://127.0.0.1:${port}/json`)).json();break}catch(e){await sleep(300)}}
const ws=new WebSocket(t.find(x=>x.type==='page').webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
let id=0;const w=new Map();const errs=[];
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&w.has(m.id)){w.get(m.id)(m);w.delete(m.id)}else if(m.method==='Runtime.exceptionThrown')errs.push(m.params.exceptionDetails.text)};
const s=(method,params={})=>new Promise(r=>{const n=++id;w.set(n,r);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>(await s('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true})).result?.result?.value;
await s('Runtime.enable');await s('Page.enable');
await s('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
await s('Page.navigate',{url:'http://127.0.0.1:8899/index.html'});
await sleep(12000);
console.log('手机初始:',await ev(`JSON.stringify({body:document.body.className,hrails:document.querySelectorAll('#home-rails .hrail').length,btn:document.querySelector('#btn-layout')?.textContent,navItems:document.querySelectorAll('#nav .item').length})`));
// 直接进入搜索页
await ev(`goto('search')`);await sleep(300);
await ev(`(()=>{const q=document.querySelector('#q');q.value='欢迎来龙餐馆';q.dispatchEvent(new Event('input',{bubbles:true}));})()`);await sleep(4000);
console.log('搜索:',await ev(`JSON.stringify({page:document.querySelector('.page.on')?.id,groups:[...document.querySelectorAll('#results .rgroup h3')].map(h=>h.textContent),cards:document.querySelectorAll('#results .card').length,titles:[...document.querySelectorAll('#results .card .t')].slice(0,6).map(x=>x.textContent)})`));
console.log('异常:',errs.length);
ws.close();proc.kill();
