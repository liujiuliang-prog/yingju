const PORT = process.argv[2] || '9231';
const NAV = process.argv[3] || 'http://127.0.0.1:8766/?mode=tv&v=' + Date.now();
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page = list.find(t => t.webSocketDebuggerUrl) || list[0];
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
function send(method, params = {}) { return new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); }); }
async function ev(expr) { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return { error: r.result.exceptionDetails.text, detail: r.result.exceptionDetails.exception?.description }; return r.result?.result?.value; }
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');
// 本地 API 不可达，注入 mock：返回足够多的卡片以验证焦点牵引
const MOCK = `(()=>{const orig=window.fetch;
const items=Array.from({length:30},(_,i)=>({id:1000+i,title:'测试影片 '+(i+1),year:2019+i%7,rating:7+(i%3),work_type:'movie',genres:['剧情'],regions:['美国'],synopsis:'测试简介',popularity:100-i}));
window.fetch=async function(url,opts){const u=String(url);
if(u.includes('/v1/')){let d={};
if(u.includes('/v1/home/grid')||u.includes('/v1/hot')||u.includes('/v1/charts'))d={items};
else if(u.includes('/v1/meta/filter-options'))d={genres:['剧情','喜剧']};
else if(u.includes('/v1/works/options'))d={genres:['剧情']};
return new Response(JSON.stringify(d),{status:200,headers:{'Content-Type':'application/json'}});}
return orig.apply(this,arguments);};})();`;
await send('Page.addScriptToEvaluateOnNewDocument', { source: MOCK });
await send('Page.navigate', { url: NAV });
for (let i = 0; i < 40; i++) { if (await ev("document.body.classList.contains('ready')")) break; await w(500); }

const out = await ev(`(async()=>{
  const sleep=ms=>new Promise(r=>setTimeout(r,ms));
  const key=(type,k)=>document.dispatchEvent(new KeyboardEvent(type,{key:k,bubbles:true,cancelable:true}));
  const R={ready:document.body.classList.contains('ready')};

  // ---- 1. 详情浮层：关闭按钮固定可见 ----
  const card=document.querySelector('#page-home .card')||document.querySelector('.card');
  R.cardFound=!!card;
  if(card){card.click();await sleep(700);}
  R.detailOn=document.querySelector('#detail-overlay')?.classList.contains('on');
  R.detailScrollExists=!!document.querySelector('#detail-scroll');
  const close=document.querySelector('#detail-close');
  const cr=close?.getBoundingClientRect();
  R.closeVisible=!!cr && cr.top>=0 && cr.right<=innerWidth && cr.width>60;
  R.closeText=close?.textContent.trim();
  const sc=document.querySelector('#detail-scroll');
  if(sc){sc.scrollTop=600;R.scrollWorks=sc.scrollTop>0;
    const cr2=close.getBoundingClientRect();
    R.closeStableAfterScroll=Math.abs(cr2.top-cr.top)<2 && Math.abs(cr2.left-cr.left)<2;
  }
  close?.click(); await sleep(250);
  R.detailClosed=!document.querySelector('#detail-overlay')?.classList.contains('on');

  // ---- 2. 焦点牵引：按住高速滑动，松手吸附中心 ----
  const cards=[...document.querySelectorAll('#page-home .card')];
  R.cardCount=cards.length;
  cards[0]?.focus(); await sleep(120);
  R.focusedOnInit=!!document.querySelector('.card.focused');
  R.diagActive=document.activeElement?.className;
  R.diagIsFirst=document.activeElement===cards[0];
  key('keydown','ArrowRight'); await sleep(340); key('keyup','ArrowRight'); await sleep(220);
  const fc=document.querySelector('.card.focused');
  R.snapHasFocused=!!fc;
  if(fc){
    const r=fc.getBoundingClientRect(), mr=document.querySelector('#main').getBoundingClientRect();
    R.snapIsActive=document.activeElement===fc;
    R.snapNearCenter=Math.abs((r.left+r.width/2)-(mr.left+mr.width/2))<mr.width/2
      && Math.abs((r.top+r.height/2)-(mr.top+mr.height/2))<mr.height/2;
  }

  // ---- 3. 快速翻页中按 ≡：不弹菜单，提示先选中 ----
  key('keydown','ArrowRight'); await sleep(130);
  key('keydown','ContextMenu'); await sleep(130);
  R.menuDuringFast=document.querySelector('#menu-overlay')?.classList.contains('on');
  R.toastDuringFast=document.querySelector('#toast')?.textContent||'';
  key('keyup','ArrowRight'); await sleep(720); // 松手并稳定 > 0.5s

  // ---- 4. 稳定后按 ≡：弹四宫格，DPAD 可选 ----
  key('keydown','ContextMenu'); await sleep(220);
  R.menuAfterStable=document.querySelector('#menu-overlay')?.classList.contains('on');
  R.menuItems=[...document.querySelectorAll('#menu-box .mi')].map(b=>b.textContent.trim());
  R.menuHasFocus=document.activeElement?.classList?.contains('mi');
  const before=document.activeElement?.textContent?.trim();
  key('keydown','ArrowDown'); await sleep(120); // 初始落在「喜欢→」，换用 ↓ 验证 DPAD 切换
  R.menuDpadMoved=document.activeElement?.textContent?.trim()!==before;
  key('keydown','Escape'); await sleep(220);
  R.menuClosed=!document.querySelector('#menu-overlay')?.classList.contains('on');

  // ---- 5. 长按 OK 0.8s：呼出四宫格，且不打开详情 ----
  key('keydown','Enter'); await sleep(980);
  R.menuAfterLongOk=document.querySelector('#menu-overlay')?.classList.contains('on');
  key('keyup','Enter'); await sleep(180);
  R.detailAfterLongOk=document.querySelector('#detail-overlay')?.classList.contains('on');

  // ---- 6. 短按 OK：打开详情 ----
  if(document.querySelector('#menu-overlay')?.classList.contains('on')){key('keydown','Escape');await sleep(220);}
  if(document.querySelector('#detail-overlay')?.classList.contains('on')){document.querySelector('#detail-close')?.click();await sleep(200);}
  key('keydown','Enter'); await sleep(90); key('keyup','Enter'); await sleep(450);
  R.detailAfterShortOk=document.querySelector('#detail-overlay')?.classList.contains('on');
  return R;
})()`);
console.log('FOCUS_TRACK', JSON.stringify(out, null, 2));
ws.close();
