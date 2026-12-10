import { spawn } from 'node:child_process';
const CHROME='C:/Program Files/Google/Chrome/Application/chrome.exe';const port=9362;
const proc=spawn(CHROME,['--headless=new','--disable-gpu','--no-sandbox','--disable-dev-shm-usage','--no-proxy-server',
  `--remote-debugging-port=${port}`,'--user-data-dir=C:/Users/wo92/AppData/Local/Temp/yj-cdp-lm3','about:blank'],{stdio:'ignore'});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));let t;
for(let i=0;i<80;i++){try{t=await (await fetch(`http://127.0.0.1:${port}/json`)).json();break}catch(e){await sleep(500)}}
if(!t){console.log('CDP_TIMEOUT');proc.kill();process.exit(1);}
const ws=new WebSocket(t.find(x=>x.type==='page').webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
let id=0;const w=new Map();
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&w.has(m.id)){w.get(m.id)(m);w.delete(m.id)}};
const s=(method,params={})=>new Promise(r=>{const n=++id;w.set(n,r);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>(await s('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true})).result?.result?.value;
await s('Runtime.enable');await s('Page.enable');
await s('Emulation.setDeviceMetricsOverride',{width:1600,height:900,deviceScaleFactor:1,mobile:false});
await s('Page.navigate',{url:'https://yingju-web.pages.dev/index.html'});await sleep(12000);
await ev(`document.querySelector('[data-nav=discover]').click()`);await sleep(2500);
await ev(`document.querySelector('#open-filter').click()`);await sleep(1200);
console.log('弹窗:',await ev(`(()=>{
  const p=document.querySelector('#filter-panel');
  const langBtns=[...p.querySelectorAll('[data-fk=langTags]')].map(b=>b.textContent.trim());
  const regionBtns=p.querySelectorAll('[data-fk=regions]');
  const sliders=p.querySelectorAll('.fd-range input[type=range]');
  const label=p.querySelector('#year-range-label');
  return JSON.stringify({langCount:langBtns.length,langs:langBtns,regionCount:regionBtns.length,sliderCount:sliders.length,yearLabel:label?label.textContent:null,dialogH:Math.round(p.getBoundingClientRect().height),bodyScroll:p.querySelector('.fd-body').scrollHeight-p.querySelector('.fd-body').clientHeight});
})()`));
const expr=`(async()=>{
  const base=window.YJ_API_BASE||'https://api.truegrid.cc.cd';
  const cases={hans:{langTags:['hans'],score_min:6,score_max:10},yue:{langTags:['yue'],score_min:6,score_max:10},ja:{langTags:['ja'],score_min:6,score_max:10},es:{langTags:['es'],score_min:6,score_max:10},hi:{langTags:['hi'],score_min:6,score_max:10},enfr:{langTags:['en','fr'],score_min:6,score_max:10}};
  const out={};
  for(const [k,f] of Object.entries(cases)){
    const opt={method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(f)};
    for(let a=0;a<3;a++){
      await new Promise(r=>setTimeout(r,1200));
      try{
        const c=await fetch(base+'/v1/filter/count',opt).then(r=>r.json());
        const q=await fetch(base+'/v1/filter/query',{...opt,body:JSON.stringify({...f,limit:2})}).then(r=>r.json());
        out[k]={count:c.total,query:q.total,first:(q.items||[])[0]?.title};break;
      }catch(e){out[k]={err:String(e)}}
    }
  }
  return out;
})()`;
console.log('线上筛选:',JSON.stringify(await ev(expr)));
ws.close();proc.kill();
