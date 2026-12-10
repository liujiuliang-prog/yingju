const PORT='9360';
const list=await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const p=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl)||list.find(t=>t.webSocketDebuggerUrl);
const ws=new WebSocket(p.webSocketDebuggerUrl);let id=0;const pend=new Map();const errs=[];
ws.addEventListener('message',e=>{const m=JSON.parse(e.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id)}else if(m.method==='Runtime.exceptionThrown')errs.push((m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text||'').slice(0,180))});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(method,params={})=>new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}))});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,awaitPromise:true,returnByValue:true});return r.result?.result?.value??(r.result?.exceptionDetails?'EXC:'+(r.result.exceptionDetails.exception?.description||'').slice(0,180):'')};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');
const mock={id:3223,name:'小罗伯特·唐尼',profile:'',biography:'小罗伯特·唐尼（Robert Downey Jr.），1965年4月4日出生于美国纽约州纽约市，美国电影演员、制片人。\n\n1971年，5岁的他出演电影《狗》。1987年主演《泡妞专家》。1993年凭借《卓别林》获得奥斯卡最佳男主角提名。2023年凭借《奥本海默》获得奥斯卡最佳男配角。',birthday:'1965-04-04',place_of_birth:'New York City, New York, USA',gender:2,also_known_as:['Bob Downey','RDJ'],known_for_department:'Acting',source:'tmdb',credits:[{id:1726,title:'钢铁侠',year:2008,poster:'',vote_avg:7.9,vote_count:12000,genres:[],_type:'movie'},{id:299534,title:'复仇者联盟4：终局之战',year:2019,poster:'',vote_avg:8.5,vote_count:20000,genres:[],_type:'movie'},{id:872585,title:'奥本海默',year:2023,poster:'',vote_avg:8.2,vote_count:9000,genres:[],_type:'movie'}]};
const R={};
for(const [label,width,height,mobile] of [['mobile',412,915,true],['desktop',1280,800,false]]){
  await send('Emulation.setDeviceMetricsOverride',{width,height,deviceScaleFactor:1,mobile});
  await send('Page.navigate',{url:'file:///C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/static/_verify_person.html'});
  await w(3000);
  R[label+'Export']=await ev('typeof window.__p');
  await ev(`window.__p.personHTML && (document.getElementById('person-scroll').innerHTML=window.__p.personHTML(${JSON.stringify(mock)}),document.getElementById('person-overlay').classList.add('on'))`);
  await w(400);
  R[label]=await ev(`(()=>{const q=s=>document.querySelector('#person-box '+s);const cs=getComputedStyle;const bio=q('#person-bio');const h2=q('.person-ident h2');return {name:h2?.textContent,bioLen:(bio?.textContent||'').length,bioFold:bio?.classList.contains('fold'),infoLines:document.querySelectorAll('#person-box .person-info .line').length,creditCards:document.querySelectorAll('#person-box .person-credits .card').length,avatarW:Math.round(q('.person-avatar')?.getBoundingClientRect().width||0),h2W:Math.round(h2?.getBoundingClientRect().width||0),h2H:Math.round(h2?.getBoundingClientRect().height||0),bodyMobile:document.body.classList.contains('mobile'),overlayW:Math.round(document.getElementById('person-box').getBoundingClientRect().width)};})()`);
  const shot=await send('Page.captureScreenshot',{format:'png'});
  const fs=await import('fs');
  fs.writeFileSync(`C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/person_${label}.png`,Buffer.from(shot.result.data,'base64'));
}
R.exceptions=errs;
console.log(JSON.stringify(R,null,2));
ws.close();
