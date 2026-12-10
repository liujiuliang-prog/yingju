import { spawn } from 'child_process';
const CHROME='C:/Program Files/Google/Chrome/Application/chrome.exe';const port=9336;
const proc=spawn(CHROME,['--headless=new','--disable-gpu','--no-sandbox','--disable-dev-shm-usage','--no-proxy-server',
  `--remote-debugging-port=${port}`,'--user-data-dir=C:/Users/wo92/AppData/Local/Temp/yj-cdp-online','about:blank'],{stdio:'ignore'});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));let t;
for(let i=0;i<30;i++){try{t=await (await fetch(`http://127.0.0.1:${port}/json`)).json();break}catch(e){await sleep(300)}}
const ws=new WebSocket(t.find(x=>x.type==='page').webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
let id=0;const w=new Map();const errs=[];
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&w.has(m.id)){w.get(m.id)(m);w.delete(m.id)}else if(m.method==='Runtime.exceptionThrown')errs.push(m.params.exceptionDetails.text)};
const s=(method,params={})=>new Promise(r=>{const n=++id;w.set(n,r);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>(await s('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true})).result?.result?.value;
await s('Runtime.enable');await s('Page.enable');
await s('Emulation.setDeviceMetricsOverride',{width:1600,height:900,deviceScaleFactor:1,mobile:false});
await s('Page.navigate',{url:'https://yingju-web.pages.dev/index.html'});await sleep(14000);
console.log('线上 TV:',await ev(`JSON.stringify({url:location.href,body:document.body.className,hrails:document.querySelectorAll('#home-rails .hrail').length,items:document.querySelectorAll('#home-rails .rail-item').length,btn:document.querySelector('#btn-layout')?.textContent,recCards:document.querySelectorAll('#grid-rec .card').length})`));
console.log('异常:',errs.length,errs.slice(0,2));
ws.close();proc.kill();
