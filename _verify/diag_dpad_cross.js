// 诊断 TV 侧栏 -> 海报墙方向键跨栏失败（本地 / 线上对比）
const http = require('http');
const BASE = 'http://127.0.0.1:9336';
const URL = process.argv[2] || 'http://127.0.0.1:9338/index.html?lang=zh&mode=tv';
const get = p => new Promise((r, j) => http.get(BASE + p, x => {
  let d = ''; x.on('data', c => d += c); x.on('end', () => r(JSON.parse(d)));
}).on('error', j));
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let tabs = await get('/json/list');
  let tab = tabs.find(x => x.type === 'page');
  const ws = new WebSocket(tab.webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r);
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.result?.exceptionDetails) return 'ERR ' + String(r.result.exceptionDetails.exception?.description).slice(0, 200);
    return r.result?.result?.value;
  };
  const nav = async url => {
    await send('Page.navigate', { url });
    for (let i = 0; i < 60; i++) {
      await sleep(500);
      if (await ev(`document.readyState==='complete'&&document.body.classList.contains('ready')&&!!document.querySelector('[data-nav-root="home"]')`) === true) {
        await sleep(1400); return true;
      }
    }
    return false;
  };
  const key = async (k, code) => {
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key: k, code: k, windowsVirtualKeyCode: code });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code: k, windowsVirtualKeyCode: code });
  };
  await send('Page.enable'); await send('Runtime.enable');
  console.log('URL:', URL);
  await nav(URL);
  // 完整复现导航验证流程：click 进发现 -> 展开地区 -> 点华语 -> OK 重进 -> 跨栏
  await ev(`document.querySelector('[data-nav-root="discover"]').click();true`); await sleep(1200);
  await ev(`(()=>{const b=document.querySelector('[data-acc-toggle="regions"]');if(b)b.click();return true;})()`); await sleep(300);
  await ev(`(()=>{const b=[...document.querySelectorAll('#discover-side [data-fk="regions"]')].find(x=>x.dataset.fv.includes('huayu'));if(b)b.click();return true;})()`); await sleep(1200);
  await ev(`document.querySelector('[data-nav-root="discover"]').focus();true`);
  await key('Enter', 13); await sleep(300);
  // 注入追踪：capture keydown + patch focus
  await ev(`(()=>{
    window.__crossLog={};
    document.addEventListener('keydown',e=>{
      if(e.key!=='ArrowRight')return;
      const g=document.querySelector('#discover-grid');
      window.__crossLog={active:(document.activeElement?.outerHTML||'').slice(0,140),inSide:!!document.activeElement?.closest?.('#sidebar'),grid:!!g,cards:g?g.querySelectorAll('.card').length:-1,body:document.body.className,input:document.body.dataset.input};
    },true);
    window.__focusLog=[];
    const orig=Element.prototype.focus;
    Element.prototype.focus=function(...a){window.__focusLog.push((this.tagName||'')+'.'+String(this.className||'').slice(0,40)+(this.id?'#'+this.id:''));return orig.apply(this,a);};
    return true;
  })()`);
  // 聚焦第一个筛选项并按右键
  await ev(`[...document.querySelectorAll('#discover-side [data-fk]')][0].focus();true`);
  console.log('before:', await ev(`(document.activeElement?.outerHTML||'').slice(0,140)`));
  await key('ArrowRight', 39);
  await sleep(300);
  console.log('crossLog:', await ev(`JSON.stringify(window.__crossLog)`));
  console.log('focusLog:', await ev(`JSON.stringify(window.__focusLog)`));
  console.log('after300:', await ev(`(document.activeElement?.outerHTML||'').slice(0,140)`));
  await sleep(1500);
  console.log('after1800:', await ev(`(document.activeElement?.outerHTML||'').slice(0,140)`));
  ws.close();
})().catch(e => { console.error(e); process.exit(1); });
