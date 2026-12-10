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
const urls=[
 'https://www.themoviedb.org/discover/movie?with_genres=12,28&language=zh-CN',
 'https://www.themoviedb.org/discover?language=zh-CN',
 'https://www.themoviedb.org/discover/movie?with_genres=12%7C28&language=en-US'
];
for(const u of urls){
 await send('Page.navigate',{url:u});await sleep(5000);
 console.log('\n=== ',u,' ===');
 console.log('final:',await ev('location.href'),'| title:',await ev('document.title'));
 console.log('genre filter:',await ev(`(()=>{const h=[...document.querySelectorAll('.filter')].find(e=>e.querySelector('h3')?.textContent.trim()==='类型');return h?h.outerHTML.slice(0,1800):'none'})()`));
 console.log('logic words:',await ev(`JSON.stringify([...document.querySelectorAll('*')].filter(e=>e.children.length===0&&/^(\\bAND\\b|\\bOR\\b|全部|任一|匹配所有|匹配任一|Match all|Match any)$/i.test((e.textContent||'').trim())).map(e=>({t:e.textContent.trim(),p:e.parentElement?.className||'',html:e.outerHTML.slice(0,160)})))`));
}
ws.close();
