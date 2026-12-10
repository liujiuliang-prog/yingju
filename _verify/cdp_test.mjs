import { spawn } from 'child_process';
const CHROME='C:/Program Files/Google/Chrome/Application/chrome.exe';
const port=9333;
const proc=spawn(CHROME,['--headless=new','--disable-gpu','--no-sandbox','--disable-dev-shm-usage','--no-proxy-server',
  `--remote-debugging-port=${port}`,'--user-data-dir=C:/Users/wo92/AppData/Local/Temp/yj-cdp-test','about:blank'],{stdio:'ignore'});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
let targets;
for(let i=0;i<30;i++){try{targets=await (await fetch(`http://127.0.0.1:${port}/json`)).json();break}catch(e){await sleep(300)}}
const page=targets.find(t=>t.type==='page');
const ws=new WebSocket(page.webSocketDebuggerUrl);
await new Promise(r=>ws.onopen=r);
let id=0;const waits=new Map();
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&waits.has(m.id)){waits.get(m.id)(m);waits.delete(m.id)}
  else if(m.method==='Runtime.consoleAPICalled')console.log('CONSOLE',m.params.type,m.params.args.map(a=>a.value||a.description).join(' '));
  else if(m.method==='Runtime.exceptionThrown')console.log('EXCEPTION',m.params.exceptionDetails.text,m.params.exceptionDetails.exception?.description||'');
  else if(m.method==='Network.loadingFailed')console.log('NETFAIL',m.params.errorText);
};
const send=(method,params={})=>new Promise(r=>{const n=++id;waits.set(n,r);ws.send(JSON.stringify({id:n,method,params}))});
await send('Runtime.enable');await send('Network.enable');await send('Page.enable');
await send('Emulation.setDeviceMetricsOverride',{width:1600,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8899/index.html'});
await sleep(15000);
const expr=`JSON.stringify({body:document.body.className,hrails:document.querySelectorAll('#home-rails .hrail').length,items:document.querySelectorAll('#home-rails .rail-item').length,msg:(document.querySelector('#home-rails .empty-tip')||{}).textContent||'',api:window.YJ_API_BASE})`;
const r=await send('Runtime.evaluate',{expression:expr,returnByValue:true});
console.log('RESULT',r.result?.result?.value);
ws.close();proc.kill();
