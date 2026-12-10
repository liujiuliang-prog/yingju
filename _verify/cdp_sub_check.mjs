import { spawn } from 'child_process';
const CHROME='C:/Program Files/Google/Chrome/Application/chrome.exe';const port=9338;
const proc=spawn(CHROME,['--headless=new','--disable-gpu','--no-sandbox','--disable-dev-shm-usage','--no-proxy-server',
  `--remote-debugging-port=${port}`,'--user-data-dir=C:/Users/wo92/AppData/Local/Temp/yj-cdp-subchk','about:blank'],{stdio:'ignore'});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));let t;
for(let i=0;i<30;i++){try{t=await (await fetch(`http://127.0.0.1:${port}/json`)).json();break}catch(e){await sleep(300)}}
const ws=new WebSocket(t.find(x=>x.type==='page').webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
let id=0;const w=new Map();ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&w.has(m.id)){w.get(m.id)(m);w.delete(m.id)}};
const s=(method,params={})=>new Promise(r=>{const n=++id;w.set(n,r);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>(await s('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true})).result?.result?.value;
await s('Runtime.enable');await s('Page.enable');
await s('Page.navigate',{url:'https://yingju-web.pages.dev/yj_sources.json'});await sleep(3000);
console.log('订阅:',await ev(`(()=>{try{const d=JSON.parse(document.body.innerText);return JSON.stringify({sites:d.sites.length,keys:d.sites.map(s=>s.key),kept:d._stats.kept})}catch(e){return 'ERR '+e.message+' body:'+document.body.innerText.slice(0,200)}})()`));
await s('Page.navigate',{url:'https://yingju-web.pages.dev/sources_guide.md'});await sleep(2000);
console.log('说明页:',await ev(`document.body.innerText.slice(0,120)`));
ws.close();proc.kill();
