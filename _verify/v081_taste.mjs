const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
const page=list.find(t=>t.type==='page'&&t.url.includes('8766'))||list[0];
const ws=new WebSocket(page.webSocketDebuggerUrl);let id=0;const p=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&p.has(m.id)){p.get(m.id)(m);p.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,params={})=>new Promise(res=>{const n=++id;p.set(n,res);ws.send(JSON.stringify({id:n,method:m,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});return r.result?.result?.value??('ERR:'+JSON.stringify(r.result?.exceptionDetails?.exception?.description))};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
// mock taste options + profile(空) + token
const MOCK="(()=>{const o=window.fetch;const genres=[{id:28,name:'动作'},{id:18,name:'剧情'},{id:35,name:'喜剧'},{id:10770,name:'电视电影'},{id:878,name:'科幻'}];window.fetch=async function(u,opt){const x=String(u);if(x.includes('/v1/taste/options'))return new Response(JSON.stringify({genres,age_bands:[{value:'25-34',name:'25-34'}],genders:[{value:'m',name:'男'},{value:'f',name:'女'},{value:'undisclosed',name:'不愿透露'}],strengths:[],coverages:[],countries:[{value:'cn',name:'华语'}]}),{status:200,headers:{'Content-Type':'application/json'}});if(x.includes('/v1/taste/profile'))return new Response(JSON.stringify({profile:null}),{status:200,headers:{'Content-Type':'application/json'}});return o.apply(this,arguments)};localStorage.setItem('yj_auth_token','testtoken');})();";
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
await send('Page.navigate',{url:'http://127.0.0.1:8766/taste-test.html?v='+Date.now()});
for(let i=0;i<40;i++){if(await ev("document.querySelector('#stage')?.textContent.includes('先花十秒')||document.querySelector('#stage')?.textContent.includes('认识一下')"))break;await w(300)}
await w(600);
let pass=0,fail=0;const ck=(n,ok,info)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,'|',JSON.stringify(info))}};
// 直接进第3步看题材
await ev("document.querySelectorAll('#dots i')[2]&&0");
// 用内部 go 不可访问，改点 next 两次
await ev("document.querySelector('[data-age=\"25-34\"]')?.click()");
await w(100);
await ev("document.querySelector('#next').click()");
await w(150);
await ev("document.querySelector('#next').click()");
await w(200);
const g=JSON.parse(await ev("JSON.stringify({title:document.querySelector('.step-head h1')?.textContent,genres:[...document.querySelectorAll('[data-genre]')].map(b=>b.textContent.trim()),hasTV:[...document.querySelectorAll('[data-genre]')].some(b=>b.textContent.includes('电视电影'))})"));
console.log('GENRES',JSON.stringify(g));
ck('题材含剧情片·Drama',g.genres.some(x=>x.includes('剧情片')&&x.includes('Drama')),g.genres);
ck('题材已去电视电影',!g.hasTV,g.genres);
// 进第4步看产地文案
await ev("document.querySelector('#next').click()");await w(200);
const c=JSON.parse(await ev("JSON.stringify({h1:document.querySelector('.step-head h1')?.textContent,note:document.querySelector('.step-head p.sub-note')?.textContent||''})"));
console.log('COUNTRY',JSON.stringify(c));
ck('产地大标题',c.h1==='你喜欢看哪里的故事？',c.h1);
ck('产地说明含可跳过',c.note.includes('可以跳过'),c.note);
console.log('RESULT',pass+'/'+(pass+fail));
process.exit(0);
