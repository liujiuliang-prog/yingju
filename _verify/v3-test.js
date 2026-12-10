const http = require('http');
const BASE = 'http://127.0.0.1:9227';
const get = p => new Promise((res, rej) => http.get(BASE + p, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = []; for (let i = 0; i < 40; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300) }
  const ws = new WebSocket(targets.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j });
  let id = 0; const pend = new Map(); const errs = [];
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id) }
    if (m.method === 'Runtime.exceptionThrown') errs.push((m.params.exceptionDetails.exception?.description||'').slice(0,200));
    if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') errs.push('console:'+(m.params.args||[]).map(a=>a.value).join(' ').slice(0,200));
  };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })) });
  const ev = async expr => { const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true }); return r.result && r.result.exceptionDetails ? 'ERR ' + (r.result.exceptionDetails.exception.description || '').slice(0, 200) : r.result && r.result.result ? r.result.result.value : null };
  await send('Page.enable'); await send('Runtime.enable');
  await send('Page.navigate', { url: 'https://yingju-web.pages.dev/?v='+Date.now() });
  // 等 ready
  for (let i = 0; i < 60; i++) { const ok = await ev(`!!document.body && document.body.classList.contains('ready')`); if (ok===true) break; await sleep(500) }
  console.log('READY  ', await ev(`!!document.body && document.body.classList.contains('ready')`), 'url', await ev('location.href'));

  // 进入热播电视剧
  await ev(`(()=>{const c=[...document.querySelectorAll('#cat-nav .cat')].find(x=>x.dataset.page==='hotseries');if(c)c.click();return c?'clicked':'NO'})()`);
  await sleep(3500);
  const s1 = await ev(`JSON.stringify({page:document.querySelector('.page.on')?.id,cards:document.querySelectorAll('#flat-grid .card').length,regions:[...document.querySelectorAll('#flat-regions .rchip')].map(x=>x.textContent.trim()),regionOn:document.querySelector('#flat-regions .rchip.on')?.textContent.trim(),acts:[...document.querySelectorAll('#flat-grid .card:first-child .act')].map(x=>x.textContent.trim()),sub:document.querySelector('#flat-sub')?.textContent})`);
  console.log('HOTSER ', s1);

  // 点日本热播
  await ev(`(()=>{const c=[...document.querySelectorAll('#flat-regions .rchip')].find(x=>x.dataset.region==='ja');if(c)c.click();return c?'clicked':'NO'})()`);
  await sleep(800);
  console.log('JAPAN  ', await ev(`JSON.stringify({cards:document.querySelectorAll('#flat-grid .card').length,sub:document.querySelector('#flat-sub')?.textContent,first:document.querySelector('#flat-grid .card .t')?.textContent.trim()})`));

  // 点欧美热播
  await ev(`(()=>{const c=[...document.querySelectorAll('#flat-regions .rchip')].find(x=>x.dataset.region==='en');if(c)c.click();return c?'clicked':'NO'})()`);
  await sleep(800);
  console.log('WESTERN', await ev(`JSON.stringify({cards:document.querySelectorAll('#flat-grid .card').length,sub:document.querySelector('#flat-sub')?.textContent,first:document.querySelector('#flat-grid .card .t')?.textContent.trim()})`));

  // 切回全部，检查四键表态 + 滚动
  await ev(`(()=>{const c=[...document.querySelectorAll('#flat-regions .rchip')].find(x=>x.dataset.region==='all');if(c)c.click();return 'ok'})()`);
  await sleep(600);
  console.log('ACTS   ', await ev(`JSON.stringify({acts:[...document.querySelectorAll('#flat-grid .card:first-child .act')].map(x=>x.textContent.trim()).join('/'),swipeBound:!!window.enableCardSwipe})`));

  // 滚动能力：上下手势（touch-action）与键盘方向键
  console.log('SCROLL ', await ev(`(()=>{const m=document.querySelector('#main');const card=document.querySelector('#flat-grid .card');const ta=getComputedStyle(card).touchAction;m.scrollTop=200;const before=m.scrollTop;return JSON.stringify({touchAction:ta,scrollTop:before,scrollHeight:m.scrollHeight,clientHeight:m.clientHeight})})()`));
  await send('Input.dispatchKeyEvent',{type:'keyDown',key:'ArrowDown',code:'ArrowDown',windowsVirtualKeyCode:40});
  await sleep(500);
  console.log('KEYDOWN', await ev(`JSON.stringify({scrollTop:document.querySelector('#main').scrollTop,sel:!!document.querySelector('.card.selected')})`));

  // 点四键表态（游客应提示登录）
  console.log('MARK   ', await ev(`(()=>{const b=document.querySelector('#flat-grid .card:first-child .act[data-act="want_watch"]');if(!b)return 'NO-BTN';b.click();return 'clicked'})()`));
  await sleep(600);
  console.log('MARKRS ', await ev(`JSON.stringify({toast:document.querySelector('#toast')?.textContent})`));

  console.log('ERRORS ', JSON.stringify(errs));
  ws.close();
})().catch(e => { console.error(e); process.exit(1) });
