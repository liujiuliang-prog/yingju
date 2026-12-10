import fs from 'fs';

const BASE = 'https://yingju-web.pages.dev/';
const widths = [320, 360, 375, 390, 414, 430];
const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
for (const t of list) {
  if (t.type === 'page' && /yingju-web\.pages\.dev/.test(t.url)) {
    await fetch('http://127.0.0.1:9333/json/close/' + t.id);
  }
}
const np = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(np.webSocketDebuggerUrl);
let id = 0;
const pm = new Map();
const errs = [];
ws.addEventListener('message', e => {
  const m = JSON.parse(e.data);
  if (m.id && pm.has(m.id)) { pm.get(m.id)(m); pm.delete(m.id); }
  if (m.method === 'Runtime.exceptionThrown') errs.push(m.params.exceptionDetails.text);
});
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (method, params = {}) => new Promise(res => {
  const n = ++id; pm.set(n, res); ws.send(JSON.stringify({ id: n, method, params }));
});
const ev = async x => {
  const r = await send('Runtime.evaluate', { expression: x, returnByValue: true });
  return r.result?.result?.value;
};

await send('Runtime.enable');
await send('Page.enable');

const measureExpr = `JSON.stringify((()=>{
  const q=document.querySelector('#q-top'), lang=document.querySelector('#lang-btn'), menu=document.querySelector('#mobile-catalog'), nav=document.querySelector('#bottom-tabs'), top=document.querySelector('.topbar');
  if(!q||!lang||!menu||!nav||!top) return {error:'missing',q:!!q,lang:!!lang,menu:!!menu,nav:!!nav,top:!!top};
  const qr=q.getBoundingClientRect(),lr=lang.getBoundingClientRect(),mr=menu.getBoundingClientRect(),nr=nav.getBoundingClientRect(),tr=top.getBoundingClientRect();
  const btns=[...nav.querySelectorAll('button')].map(b=>{const r=b.getBoundingClientRect();return {t:b.textContent.trim().replace(/\\s+/g,''),x:Math.round(r.left),w:Math.round(r.width),r:Math.round(r.right),h:Math.round(r.height),d:getComputedStyle(b).display};});
  return {
    vw:innerWidth,vh:innerHeight,ready:document.body.classList.contains('ready'),mobile:document.body.classList.contains('mobile'),
    scrollW:document.documentElement.scrollWidth,
    top:{h:Math.round(tr.height)},
    search:{x:Math.round(qr.left),w:Math.round(qr.width),right:Math.round(qr.right),h:Math.round(qr.height),ph:q.placeholder||q.textContent.trim().slice(0,20)},
    lang:{x:Math.round(lr.left),w:Math.round(lr.width),right:Math.round(lr.right)},
    menu:{x:Math.round(mr.left),w:Math.round(mr.width),right:Math.round(mr.right)},
    nav:{x:Math.round(nr.left),w:Math.round(nr.width),top:Math.round(nr.top),bottom:Math.round(nr.bottom),h:Math.round(nr.height)},
    btns,
    overlapSearchLang:qr.right>lr.left+1,
    overlapLangMenu:lr.right>mr.left+1,
    navOverflow:nr.right>innerWidth+1||nr.left<-1,
    btnWrap:btns.some(b=>b.h>60||b.w<45)
  };
})())`;

const results = [];
for (const w of widths) {
  await send('Emulation.setDeviceMetricsOverride', { width: w, height: 844, deviceScaleFactor: 1, mobile: true });
  await send('Page.navigate', { url: BASE + '?lang=zh&mode=mobile&v=' + Date.now() + '_' + w });
  for (let i = 0; i < 100; i++) {
    if (await ev("document.body.classList.contains('ready')") === true) break;
    await new Promise(r => setTimeout(r, 200));
  }
  await new Promise(r => setTimeout(r, 800));
  // 二次确认 emulation 仍生效（某些导航会重置）
  await send('Emulation.setDeviceMetricsOverride', { width: w, height: 844, deviceScaleFactor: 1, mobile: true });
  await new Promise(r => setTimeout(r, 250));
  const r = JSON.parse(await ev(measureExpr));
  results.push({ width: w, ...r });
  if (w === 390) {
    const shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false });
    fs.writeFileSync('C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/output/prod_v092_force_reload.png', Buffer.from(shot.result.data, 'base64'));
  }
}
console.log('JS_ERRORS', errs.length, errs.slice(0, 3));
for (const r of results) {
  console.log(`\nW=${r.width} vw=${r.vw} vh=${r.vh} ready=${r.ready} mobile=${r.mobile} scrollW=${r.scrollW} top.h=${r.top?.h}`);
  console.log('  search', JSON.stringify(r.search), 'lang', JSON.stringify(r.lang), 'menu', JSON.stringify(r.menu));
  console.log('  nav', JSON.stringify(r.nav));
  console.log('  btns', (r.btns || []).map(b => `${b.t}:${b.w}x${b.h}@${b.x}`).join(' | '));
  console.log('  flags', JSON.stringify({ overlapSearchLang: r.overlapSearchLang, overlapLangMenu: r.overlapLangMenu, navOverflow: r.navOverflow, btnWrap: r.btnWrap }));
}
ws.close();
