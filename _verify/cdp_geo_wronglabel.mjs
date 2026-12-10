import { spawn } from 'child_process';
const CHROME='C:/Program Files/Google/Chrome/Application/chrome.exe';const port=9347;
const proc=spawn(CHROME,['--headless=new','--disable-gpu','--no-sandbox','--disable-dev-shm-usage','--no-proxy-server',
  `--remote-debugging-port=${port}`,'--user-data-dir=C:/Users/wo92/AppData/Local/Temp/yj-cdp-wronglabel','about:blank'],{stdio:'ignore'});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));let t;
for(let i=0;i<40;i++){try{t=await (await fetch(`http://127.0.0.1:${port}/json`)).json();break}catch(e){await sleep(400)}}
if(!t){console.log('CDP_TIMEOUT');proc.kill();process.exit(1);}
const ws=new WebSocket(t.find(x=>x.type==='page').webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
let id=0;const w=new Map();
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&w.has(m.id)){w.get(m.id)(m);w.delete(m.id)}};
const s=(method,params={})=>new Promise(r=>{const n=++id;w.set(n,r);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>(await s('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true})).result?.result?.value;
await s('Runtime.enable');await s('Page.enable');
await s('Page.navigate',{url:'https://yingju-web.pages.dev/index.html'});await sleep(12000);
const base=await ev(`window.YJ_API_BASE||'https://api.truegrid.cc.cd'`);
console.log('API:',base);
const expr=`(async()=>{
  const cases={eu:[25,62],jp:[1362],us:[25,62,1362],latam:[1417,47576],sea:[10389],in:[783]};
  const o={};
  for(const [g,ids] of Object.entries(cases)){
    for(let a=0;a<3;a++){
      await new Promise(r=>setTimeout(r,1200));
      try{
        const r=await fetch('${base}/v1/filter/query',{method:'POST',headers:{'Content-Type':'application/json'},
          body:JSON.stringify({regions:[g],score_min:6,score_max:10,limit:20000})}).then(x=>x.json());
        const got=new Set((r.items||[]).map(x=>x.tmdb_id));
        o[g]={total:r.total,fetched:(r.items||[]).length,hit:ids.filter(i=>got.has(i))};break;
      }catch(e){o[g]={err:String(e)}}
    }
  }
  return o;
})()`;
console.log('线上错标复核:',JSON.stringify(await ev(expr)));
ws.close();proc.kill();
