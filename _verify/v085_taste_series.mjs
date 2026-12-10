// v0.8.5 验证：偏好测试第2步可填电视剧
const list=await(await fetch('http://127.0.0.1:9333/json/list')).json();
for(const t of list){if(t.type==='page'&&/8766|8900|taste-test/.test(t.url))await fetch('http://127.0.0.1:9333/json/close/'+t.id);}
const np=await(await fetch('http://127.0.0.1:9333/json/new?about:blank',{method:'PUT'})).json();
const ws=new WebSocket(np.webSocketDebuggerUrl);let id=0;const pm=new Map();
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pm.has(m.id)){pm.get(m.id)(m);pm.delete(m.id)}});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(m,p={})=>new Promise(res=>{const n=++id;pm.set(n,res);ws.send(JSON.stringify({id:n,method:m,params:p}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});if(r.result?.exceptionDetails)return 'ERR:'+(r.result.exceptionDetails.exception?.description||'');return r.result?.result?.value};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
let pass=0,fail=0;const ck=(n,ok,i)=>{if(ok){pass++;console.log('PASS',n)}else{fail++;console.log('FAIL',n,JSON.stringify(i))}};

// 注入登录 token + mock 选项/档案（搜片走真实接口）
const MOCK=`(()=>{const o=window.fetch;
  window.fetch=async function(u,opt){const x=String(u);
    if(x.includes('/v1/taste/options'))return new Response(JSON.stringify({genres:[{id:28,name:'动作'},{id:18,name:'剧情'}],age_bands:[{value:'25-34',name:'25-34'}],genders:[{value:'m',name:'男'},{value:'f',name:'女'},{value:'undisclosed',name:'不愿透露'}],strengths:[],coverages:[],countries:[]}),{status:200,headers:{'Content-Type':'application/json'}});
    if(x.includes('/v1/taste/profile'))return new Response(JSON.stringify({profile:null}),{status:200,headers:{'Content-Type':'application/json'}});
    return o.apply(this,arguments)};
  localStorage.setItem('yj_auth_token','testtoken');localStorage.removeItem('yj_taste_draft_v1_1');localStorage.removeItem('yj_taste_draft_v1');})();`;
await send('Page.addScriptToEvaluateOnNewDocument',{source:MOCK});
await send('Emulation.setDeviceMetricsOverride',{width:1280,height:900,deviceScaleFactor:1,mobile:false});
await send('Page.navigate',{url:'http://127.0.0.1:8900/taste-test.html?edit=new&v='+Date.now()});
for(let i=0;i<60;i++){if(await ev("!!document.querySelector('#stage .step-head')"))break;await w(200)}
await w(800);

// 第1步选年龄 → 下一步 → 第2步(电影组) → 跳过进入电视剧组
await ev(`(function(){var b=document.querySelector('#stage [data-age]');if(b)b.click();})()`);
await w(200);
await ev("document.querySelector('#next').click()");
await w(400);
let r=JSON.parse(await ev(`(function(){
  var txt=document.querySelector('#stage')?.innerText||'';
  var prog=[...document.querySelectorAll('#stage .speak-progress span')].map(x=>x.textContent);
  return JSON.stringify({head:(txt.match(/喜欢的电影、电视剧/)||[])[0]||'',prog});
})()`));
console.log('STEP2',JSON.stringify(r));
ck('第2步含电视剧组',r.prog.includes('电视剧')&&r.prog.includes('电影')&&r.prog.includes('演员'),r);
// 跳过电影组进入电视剧组
await ev("document.querySelector('#speak-skip')?.click()");
await w(400);
r=JSON.parse(await ev(`(function(){
  var h=document.querySelector('#stage .speak-head h2')?.textContent||'';
  var inp=document.querySelector('#stage [data-input]');
  return JSON.stringify({h,kind:inp?.dataset.input||'',ph:inp?.placeholder||''});
})()`));
console.log('GROUP',JSON.stringify(r));
ck('进入电视剧输入组',r.kind==='tv'&&r.ph.includes('电视剧'),r);

// 检查内部 SPEAK_GROUPS（若可访问）——通过搜索框占位符判断
r=JSON.parse(await ev(`(function(){
  var ins=[...document.querySelectorAll('#stage input')].map(x=>x.placeholder||'');
  return JSON.stringify({placeholders:ins});
})()`));
console.log('INPUTS',JSON.stringify(r));

// 模拟：直接调用内部 S.spoken.series.push 不可行（闭包），改用 UI 搜索
// 找到电视剧组的输入框并输入关键词
const typed=await ev(`(function(){
  var ins=[...document.querySelectorAll('#stage input[type=search],#stage input')];
  var tv=ins.find(x=>(x.placeholder||'').includes('电视剧'));
  if(!tv)return 'NO_TV_INPUT';
  tv.value='绝命律师';tv.dispatchEvent(new Event('input',{bubbles:true}));
  return 'TYPED';
})()`);
console.log('TYPED',typed);
await w(5000);
r=JSON.parse(await ev(`(function(){
  var box=document.querySelector('#stage');
  var picks=[...box.querySelectorAll('[data-pick]')].map(b=>b.dataset.pick);
  var res=[...box.querySelectorAll('.res b')].map(x=>x.textContent);
  return JSON.stringify({picks,res,txt:box.innerText.slice(-400)});
})()`));
console.log('SEARCH',JSON.stringify(r).slice(0,400));
ck('电视剧搜索有结果且可点选',r.picks.includes('series')&&r.res.length>0,{picks:r.picks,res:r.res.slice(0,3)});

// 点选第一条电视剧
await ev(`(function(){var b=document.querySelector('#stage [data-pick="series"]');if(b)b.click();})()`);
await w(500);
// 检查草稿里的 series
r=JSON.parse(await ev(`(function(){
  var d=JSON.parse(localStorage.getItem('yj_taste_draft_v1_1')||'{}');
  return JSON.stringify({series:d.spoken?.series||[],stage:d.spokenStage});
})()`));
console.log('DRAFT',JSON.stringify(r));
ck('选中的电视剧写入series',r.series.length>=1&&r.series[0].id>0,r);

console.log('RESULT pass='+pass+' fail='+fail);
process.exit(fail?1:0);
