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
// 找到文本恰为 OR / 全部 的小节点，输出其父链
console.log('=== OR 节点定位 ===');
console.log(await ev(`JSON.stringify([...document.querySelectorAll('*')].filter(e=>e.children.length===0 && /^(OR|AND|全部|任一)$/.test((e.textContent||'').trim())).map(e=>{
  let p=e,chain=[];for(let i=0;i<5&&p;i++){chain.push(p.tagName+'.'+(p.className||'').toString().slice(0,60));p=p.parentElement}
  return {text:e.textContent.trim(),tag:e.tagName,html:e.outerHTML.slice(0,300),chain:chain.join(' < ')}
}))`));
// 完整类型 filter HTML（含隐藏的切换）
console.log('\n=== 类型 filter 完整 HTML ===');
console.log(await ev(`(()=>{const h=[...document.querySelectorAll('.filter')].find(e=>e.querySelector('h3')?.textContent.trim()==='类型');return h?h.outerHTML.slice(0,5000):'none'})()`));
// 点击两个类型后看 URL 和切换
await ev(`(()=>{const ul=document.querySelector('#with_genres');if(!ul)return;ul.querySelector('li[data-value="12"] a')?.click();return true})()`);
await sleep(2500);
console.log('\n=== 点1个类型后 ===');
console.log('url:',await ev('location.href'));
console.log(await ev(`JSON.stringify([...document.querySelectorAll('*')].filter(e=>e.children.length===0 && /^(OR|AND|全部|任一|Match|Any)$/i.test((e.textContent||'').trim())).map(e=>({t:e.textContent.trim(),html:e.outerHTML.slice(0,200)})))`));
ws.close();
