import { spawn } from 'child_process';
const CHROME='C:/Program Files/Google/Chrome/Application/chrome.exe';const port=9336;
const proc=spawn(CHROME,['--headless=new','--disable-gpu','--no-sandbox','--disable-dev-shm-usage','--no-proxy-server',
  `--remote-debugging-port=${port}`,'--user-data-dir=C:/Users/wo92/AppData/Local/Temp/yj-cdp-online','about:blank'],{stdio:'ignore'});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));let t;
for(let i=0;i<40;i++){try{t=await (await fetch(`http://127.0.0.1:${port}/json`)).json();break}catch(e){await sleep(300)}}
const ws=new WebSocket(t.find(x=>x.type==='page').webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
let id=0;const w=new Map();
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&w.has(m.id)){w.get(m.id)(m);w.delete(m.id)}};
const s=(method,params={})=>new Promise(r=>{const n=++id;w.set(n,r);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>(await s('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true})).result?.result?.value;
await s('Runtime.enable');await s('Page.enable');
await s('Page.navigate',{url:'https://yingju-web.pages.dev/index.html'});await sleep(12000);
const expr=`(async()=>{
  const cases={us:{regions:['us'],score_min:6,score_max:10},hk:{regions:['hk'],score_min:6,score_max:10},
    fr:{languages:['fr'],score_min:6,score_max:10},ja:{languages:['ja'],score_min:6,score_max:10},
    usEn:{regions:['us'],languages:['en'],score_min:6,score_max:10}};
  const out={};
  for(const [k,f] of Object.entries(cases)){
    await new Promise(r=>setTimeout(r,900));
    const opt={method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(f)};
    try{
      const base=window.YJ_API_BASE||'';
      const ra=await fetch(base+'/v1/filter/count',opt); const ta=await ra.text();
      const rb=await fetch(base+'/v1/filter/query',{...opt,body:JSON.stringify({...f,limit:3})}); const tb=await rb.text();
      out[k]={s1:ra.status,s2:rb.status,a:ta.slice(0,160),b:tb.slice(0,160)};
      try{out[k].count=JSON.parse(ta).total;out[k].query=JSON.parse(tb).total}catch(e){out[k].perr=String(e)}
    }catch(e){out[k]={err:String(e)}}
  }
  return JSON.stringify(out);
})()`;
console.log('线上筛选:',await ev(expr));
ws.close();proc.kill();
