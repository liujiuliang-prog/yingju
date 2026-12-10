const PORT='9333';
const BASE='http://127.0.0.1:8766/index.html?lang=zh&v=';
const list=await(await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
let page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
function send(method,params={}){return new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))})}
async function ev(expr){const r=await send('Runtime.evaluate',{expression:expr,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return {__err:r.result.exceptionDetails.exception?.description};return r.result?.result?.value;}
const w=ms=>new Promise(r=>setTimeout(r,ms));await send('Runtime.enable');await send('Page.enable');

// 单一注入脚本：参数从 URL hash 读取（#cfg=<base64 json>），每次导航覆盖，不累积。
const INJECT = `(()=>{
  let cfg={};try{cfg=JSON.parse(decodeURIComponent(escape(atob(location.hash.replace(/^#cfg=/,'')))))}catch(e){cfg={}}
  const navLangs=cfg.nav||['zh-CN'], geo=cfg.geo||'';
  Object.defineProperty(navigator,'language',{get:()=>navLangs[0]||'',configurable:true});
  Object.defineProperty(navigator,'languages',{get:()=>navLangs,configurable:true});
  try{ if(cfg.stored===null||cfg.stored===undefined)localStorage.removeItem('yj_ui_lang'); else localStorage.setItem('yj_ui_lang',cfg.stored); }catch(e){}
  const orig=window.fetch;
  window.fetch=async function(url,opts){const u=String(url);
    if(u.includes('/v1/geo'))return new Response(JSON.stringify({country:geo}),{status:200,headers:{'Content-Type':'application/json'}});
    if(u.includes('/v1/'))return new Response(JSON.stringify({items:[],total:0,groups:[],genres:[]}),{status:200,headers:{'Content-Type':'application/json'}});
    return orig.apply(this,arguments);};
})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:INJECT});

const results=[];
function check(name,cond,extra=''){results.push(!!cond);console.log((cond?'PASS':'FAIL')+' '+name+(extra?' :: '+extra:''))}
function htmlLangOf(code){return code==='hant'?'zh-Hant':code}
const b64=o=>Buffer.from(JSON.stringify(o),'utf8').toString('base64');

async function run(name,cfg){
  await send('Page.navigate',{url:BASE+Date.now()+'#cfg='+b64(cfg)});
  for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(150)}
  await w(200);
  const got=await ev(`(()=>({htmlLang:document.documentElement.lang,label:(document.querySelector('.side-lang-label')?.textContent||''),stored:localStorage.getItem('yj_ui_lang')}))()`);
  check(name, got.htmlLang===htmlLangOf(cfg.expect), JSON.stringify(got)+' expect='+cfg.expect);
  return got;
}

await run('①手动最高：存储 en 覆盖设备 ja + IP JP',{stored:'en',nav:['ja-JP'],geo:'JP',expect:'en'});
await run('②设备 zh-CN→中文',{stored:null,nav:['zh-CN'],geo:'US',expect:'zh'});
await run('②设备 zh-TW→繁中',{stored:null,nav:['zh-TW'],geo:'US',expect:'hant'});
await run('②设备 zh-HK→繁中',{stored:null,nav:['zh-HK'],geo:'US',expect:'hant'});
await run('②设备 en-US→English',{stored:null,nav:['en-US'],geo:'CN',expect:'en'});
await run('②设备 ja-JP→日本語',{stored:null,nav:['ja-JP'],geo:'US',expect:'ja'});
await run('②设备 ko-KR→한국어',{stored:null,nav:['ko-KR'],geo:'US',expect:'ko'});
await run('②多语言优先级 fr,ja→日文',{stored:null,nav:['fr-FR','ja-JP'],geo:'US',expect:'ja'});
await run('③IP JP→日文',{stored:null,nav:['fr-FR'],geo:'JP',expect:'ja'});
await run('③IP KR→韩文',{stored:null,nav:['ru-RU'],geo:'KR',expect:'ko'});
await run('③IP CN→中文',{stored:null,nav:['de-DE'],geo:'CN',expect:'zh'});
await run('③IP 其它→英文',{stored:null,nav:['fr-FR'],geo:'US',expect:'en'});
await run('④默认：设备/IP都不识别→中文',{stored:null,nav:['fr-FR'],geo:'',expect:'zh'});
const g=await run('自动判定不写 localStorage（设备 ja）',{stored:null,nav:['ja-JP'],geo:'',expect:'ja'});
check('自动判定后 localStorage 仍为空', g.stored===null||g.stored==='', 'stored='+g.stored);

const pass=results.filter(Boolean).length;
console.log(`\n=== ${pass}/${results.length} PASS ===`);
ws.close();
process.exit(pass===results.length?0:1);
