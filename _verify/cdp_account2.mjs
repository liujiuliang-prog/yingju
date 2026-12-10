import fs from 'fs';
const PORT='9334';
const acct=JSON.parse(fs.readFileSync('yingju/_verify/_acct_token.json','utf8'));
const errs=[];
const list=await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page=list.find(t=>t.type==='page'&&t.webSocketDebuggerUrl);
const ws=new WebSocket(page.webSocketDebuggerUrl);
let id=0;const pend=new Map();
ws.addEventListener('message',ev=>{const m=JSON.parse(ev.data);if(m.id&&pend.has(m.id)){pend.get(m.id)(m);pend.delete(m.id);}else if(m.method==='Runtime.exceptionThrown')errs.push(m.params.exceptionDetails.exception?.description||m.params.exceptionDetails.text);});
await new Promise(r=>ws.addEventListener('open',r,{once:true}));
const send=(method,params={})=>new Promise(res=>{const n=++id;pend.set(n,res);ws.send(JSON.stringify({id:n,method,params}));});
const ev=async x=>{const r=await send('Runtime.evaluate',{expression:x,returnByValue:true,awaitPromise:true});return r.result?.result?.value??('EXC:'+r.result?.exceptionDetails?.exception?.description);};
const w=ms=>new Promise(r=>setTimeout(r,ms));
await send('Runtime.enable');await send('Page.enable');

// clean auth, navigate once, wait ready
await send('Page.navigate',{url:'http://127.0.0.1:8899/index.html?clean='+Date.now()});
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(250);}
await ev(`localStorage.removeItem('yj_auth_token');localStorage.removeItem('yj_auth_user');'ok'`);
await send('Page.reload');
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(250);}
await w(500);

// 1) NOT logged in
await ev("document.querySelector('[data-nav=\"settings\"]').click()");await w(350);
console.log('NOT LOGGED:',JSON.stringify(await ev(`({tabs:document.querySelectorAll('.ac-tab').length,
  cta:document.querySelector('#ac-signin')?.textContent.trim()||'',
  text:document.querySelector('#page-settings').innerText.slice(0,120)})`)));

// 2) inject token + reload + go to settings
await ev(`localStorage.setItem('yj_auth_token',${JSON.stringify(acct.token)});
  localStorage.setItem('yj_auth_user',JSON.stringify({username:${JSON.stringify(acct.username)}}));'ok'`);
await send('Page.reload');
for(let i=0;i<60;i++){if(await ev("document.body.classList.contains('ready')"))break;await w(250);}
await w(400);
await ev("document.querySelector('[data-nav=\"settings\"]').click()");await w(2500);
console.log('LOGGED TABS:',JSON.stringify(await ev("[...document.querySelectorAll('.ac-tab')].map(x=>x.textContent.trim())")));

// 3) profile content (wait for body fill)
await w(2500);
console.log('PROFILE:',JSON.stringify(await ev(`({text:document.querySelector('#ac-body')?.innerText.slice(0,320),
  nick:document.querySelector('#ac-nick')?.value,avatars:document.querySelectorAll('.ac-av').length,
  save:!!document.querySelector('#ac-save'),pw:!!document.querySelector('#ac-pw')})`)));

// 4) privacy
await ev("document.querySelector('[data-ac-tab=\"privacy\"]').click()");await w(2500);
console.log('PRIVACY:',JSON.stringify(await ev(`({text:document.querySelector('#ac-body')?.innerText.slice(0,320),
  opt:!!document.querySelector('#ac-opt'),exp:!!document.querySelector('#ac-export'),
  clear:!!document.querySelector('#ac-clear')})`)));

// 5) clear modal guard
await ev("document.querySelector('#ac-clear')?.click()");await w(200);
console.log('CLEAR MODAL:',JSON.stringify(await ev(`({title:document.querySelector('#modal-box h3')?.textContent,
  warn:document.querySelector('#modal-box .auth-note')?.textContent.slice(0,50),
  pw:!!document.querySelector('#clr-pw'),check:!!document.querySelector('#clr-ok')})`)));
await ev("document.querySelector('#clr-go')?.click()");await w(150);
console.log('CLEAR GUARD:',await ev("document.querySelector('#clr-err')?.textContent"));

// 6) devices + TV code
await ev("document.querySelector('#modal-overlay').click();document.querySelector('[data-ac-tab=\"devices\"]').click()");await w(2500);
console.log('DEVICES:',JSON.stringify(await ev(`({text:document.querySelector('#ac-body')?.innerText.slice(0,240),
  tvbtn:!!document.querySelector('#ac-tvcode')})`)));
await ev("document.querySelector('#ac-tvcode')?.click()");await w(1500);
console.log('TV CODE:',JSON.stringify(await ev(`({code:document.querySelector('#ac-code-num')?.textContent,
  left:document.querySelector('#ac-code-left')?.textContent})`)));

console.log('EXCEPTIONS:',JSON.stringify(errs));
ws.close();
