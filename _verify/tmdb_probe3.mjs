import http from 'node:http';
import fs from 'node:fs';
const BASE='http://127.0.0.1:9333';
const get=p=>new Promise((res,rej)=>http.get(BASE+p,r=>{let d='';r.on('data',c=>d+=c);r.on('end',()=>{try{res(JSON.parse(d))}catch(e){rej(e)}})}).on('error',rej));
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const page=(await get('/json/list')).find(t=>t.type==='page');
const ws=new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r,j)=>{ws.onopen=r;ws.onerror=j});
let id=0;const pend=new Map();
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}};
const send=(method,params={})=>new Promise(r=>{const i=++id;pend.set(i,r);ws.send(JSON.stringify({id:i,method,params}))});
const ev=async expr=>{const r=await send('Runtime.evaluate',{expression:expr,returnByValue:true,awaitPromise:true});if(r.result?.exceptionDetails)return 'ERR '+(r.result.exceptionDetails.exception||{}).description;return r.result?.result?.value};
await send('Page.enable');await send('Runtime.enable');
// 关 cookie 条
await ev(`document.querySelectorAll('button').forEach(b=>{if(/接受所有|Accept all/i.test(b.textContent||''))b.click()})`);
await sleep(800);
// 展开类型区
const r=await ev(`(()=>{
  const els=[...document.querySelectorAll('*')].filter(e=>e.children.length===0 && /^类型$/.test((e.textContent||'').trim()));
  const out=[];
  for(const e of els.slice(0,3)){
    let p=e; for(let i=0;i<4&&p;i++){p=p.parentElement; if(p) out.push({lvl:i,tag:p.tagName,cls:(p.className||'').toString().slice(0,120),html:p.outerHTML.slice(0,1500)})}
  }
  return JSON.stringify(out);
})()`);
console.log('=== 类型区 DOM 结构 ===');
console.log(r);
// 全文搜 and/or 切换相关
const r2=await ev(`JSON.stringify({
  radios:[...document.querySelectorAll('input[type=radio]')].map(e=>({name:e.name,value:e.value,checked:e.checked,label:e.closest('label')?.innerText?.trim().slice(0,80)})).slice(0,40),
  selects:[...document.querySelectorAll('select')].map(e=>({name:e.name,options:[...e.options].map(o=>o.text+'='+o.value).slice(0,10)})).slice(0,20),
  filterText:[...document.querySelectorAll('*')].filter(e=>e.children.length===0&&/任意|全部|任一|AND|OR|匹配|包含/.test(e.textContent||'')).map(e=>e.textContent.trim()).slice(0,40)
})`);
console.log('=== 单选/下拉/逻辑词 ===');
console.log(r2);
// 滚动到类型区截图
await ev(`(()=>{const e=[...document.querySelectorAll('*')].find(x=>x.children.length===0&&/^类型$/.test((x.textContent||'').trim()));if(e){e.scrollIntoView({block:'center'});}return !!e})()`);
await sleep(600);
const shot=await send('Page.captureScreenshot',{format:'png',captureBeyondViewport:false});
fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/tmdb_genre.png',Buffer.from(shot.result.data,'base64'));
console.log('截图已保存 tmdb_genre.png');
ws.close();
