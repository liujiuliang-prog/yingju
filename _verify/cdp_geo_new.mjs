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
await s('Emulation.setDeviceMetricsOverride',{width:1600,height:900,deviceScaleFactor:1,mobile:false});
await s('Page.navigate',{url:'https://yingju-web.pages.dev/index.html'});await sleep(12000);
console.log('入口:',await ev(`JSON.stringify({api:window.YJ_API_BASE,hasNew:document.body.innerHTML.includes('美加')&&document.body.innerHTML.includes('拉美')})`));
await ev(`document.querySelector('[data-nav=discover]').click()`);await sleep(2500);
await ev(`document.querySelector('#open-filter').click()`);await sleep(1200);
console.log('弹窗:',await ev(`(()=>{const p=document.querySelector('#filter-panel');const bs=[...p.querySelectorAll('[data-fk=regions]')].map(b=>b.textContent.trim());const d=p.querySelector('.fd-cols>div:first-child .fd-checks').getBoundingClientRect();return JSON.stringify({regions:bs,count:bs.length,dialogH:Math.round(p.getBoundingClientRect().height),bodyScroll:p.querySelector('.fd-body').scrollHeight-p.querySelector('.fd-body').clientHeight,regionRows:Math.round(d.height/30)})})()`));
const expr=`(async()=>{
  const cases={latam:{regions:['latam'],score_min:6,score_max:10},sea:{regions:['sea'],score_min:6,score_max:10},in:{regions:['in'],score_min:6,score_max:10},us:{regions:['us'],score_min:6,score_max:10}};
  const out={};
  for(const [k,f] of Object.entries(cases)){
    const opt={method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(f)};
    for(let attempt=0;attempt<3;attempt++){
      await new Promise(r=>setTimeout(r,1200));
      try{
        const a=await fetch((window.YJ_API_BASE||'')+'/v1/filter/count',opt).then(r=>r.json());
        const b=await fetch((window.YJ_API_BASE||'')+'/v1/filter/query',{...opt,body:JSON.stringify({...f,limit:2})}).then(r=>r.json());
        out[k]={count:a.total,query:b.total};break;
      }catch(e){out[k]={err:String(e)}}
    }
  }
  return JSON.stringify(out);
})()`;
console.log('线上计数:',await ev(expr));
ws.close();proc.kill();
