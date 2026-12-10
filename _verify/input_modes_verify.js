const http = require('http');
const BASE = 'http://127.0.0.1:9336';
const TEST_URL = process.env.TEST_URL || 'https://yingju-web.pages.dev/?lang=zh';
const get = p => new Promise((r, j) => http.get(BASE + p, x => {
  let d = ''; x.on('data', c => d += c); x.on('end', () => r(JSON.parse(d)));
}).on('error', j));
const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
  let tabs = await get('/json/list');
  let tab = tabs.find(x => x.type === 'page');
  if (!tab) { await get('/json/new?about:blank').catch(() => {}); tabs = await get('/json/list'); tab = tabs.find(x => x.type === 'page'); }
  const ws = new WebSocket(tab.webSocketDebuggerUrl);
  await new Promise(r => ws.onopen = r);
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
  const ev = async expr => {
    const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true });
    if (r.result?.exceptionDetails) return 'ERR ' + String(r.result.exceptionDetails.exception?.description).slice(0, 160);
    return r.result?.result?.value;
  };
  const nav = async url => {
    await send('Page.navigate', { url });
    let ready = false;
    for (let i = 0; i < 50; i++) {
      await sleep(500);
      const r = await ev(`document.readyState==='complete'&&!!document.body&&document.body.classList.length>0`);
      if (r === true) { ready = true; break; }
    }
    await sleep(1500);
    console.log('  [nav] ready=' + ready);
  };
  await send('Page.enable'); await send('Runtime.enable');

  const results = [];
  const check = (name, cond, detail) => { results.push({ name, ok: !!cond, detail }); console.log((cond ? 'PASS ' : 'FAIL ') + name + ' — ' + detail); };
  const key = async k => {
    const code = k === 'ArrowRight' ? 39 : k === 'ArrowDown' ? 40 : 37;
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key: k, code: k, windowsVirtualKeyCode: code });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code: k, windowsVirtualKeyCode: code });
  };
  const click = async (x, y, button) => {
    const buttons = button === 'right' ? 2 : 1;
    await send('Input.dispatchMouseEvent', { type: 'mousePressed', x, y, button, buttons, clickCount: 1 });
    await send('Input.dispatchMouseEvent', { type: 'mouseReleased', x, y, button, buttons: 0, clickCount: 1 });
  };

  const snap = `({
    device: document.body.classList.contains('mobile')?'mobile':(document.body.classList.contains('tv')?'tv':'?'),
    orient: document.body.classList.contains('portrait')?'portrait':(document.body.classList.contains('landscape')?'landscape':'?'),
    input: document.body.dataset.input||'?',
    hidden: document.body.classList.contains('pointer-hidden'),
    hint: (document.querySelector('.side-foot,[data-input-hint]')||{}).textContent||''
  })`;

  // 场景1：手机竖屏 URL 注入 → device=mobile, orient=portrait, input=touch
  await send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
  await nav(TEST_URL + '&mode=mobile');
  let s = await ev(snap);
  check('手机竖屏 device=mobile', s.device === 'mobile', JSON.stringify(s));
  check('手机竖屏 orient=portrait', s.orient === 'portrait', JSON.stringify(s));
  check('手机竖屏 input=touch', s.input === 'touch', JSON.stringify(s));

  // 场景2：旋转成横屏 → orient 变 landscape，但 device/input 不变
  await send('Emulation.setDeviceMetricsOverride', { width: 844, height: 390, deviceScaleFactor: 2, mobile: true });
  await send('Runtime.evaluate', { expression: `window.dispatchEvent(new Event('resize'))` });
  await sleep(600);
  let s2 = await ev(snap);
  check('旋转后 device 仍 mobile', s2.device === 'mobile', JSON.stringify(s2));
  check('旋转后 orient 变 landscape', s2.orient === 'landscape', JSON.stringify(s2));
  check('旋转后 input 仍 touch', s2.input === 'touch', JSON.stringify(s2));

  // 场景3：TV URL 注入 → device=tv, orient=landscape, input=dpad
  await send('Emulation.setDeviceMetricsOverride', { width: 1920, height: 1080, deviceScaleFactor: 1, mobile: false });
  await nav(TEST_URL + '&mode=tv');
  let s3 = await ev(snap);
  check('TV device=tv', s3.device === 'tv', JSON.stringify(s3));
  check('TV input=dpad', s3.input === 'dpad', JSON.stringify(s3));

  // 场景4：模拟鼠标移动 → input 切 pointer，光标常驻
  await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: 600, y: 400 });
  await sleep(300);
  let s4 = await ev(snap);
  check('鼠标移动切 pointer', s4.input === 'pointer', JSON.stringify(s4));
  check('pointer 态光标常驻（无 hidden）', s4.hidden === false, JSON.stringify(s4));

  // 场景5：按方向键 → 切回 dpad
  await key('ArrowRight');
  await sleep(300);
  let s5 = await ev(snap);
  check('方向键切回 dpad', s5.input === 'dpad', JSON.stringify(s5));

  // 场景6：遥控器 + 蓝牙鼠标共存：鼠标静止后直接左键点击，也应切 pointer
  await click(8, 8, 'left');
  await sleep(300);
  let s6 = await ev(snap);
  check('静止鼠标直接点击切 pointer', s6.input === 'pointer', JSON.stringify(s6));
  check('提示文案跟随输入切换', s6.hint !== s5.hint, JSON.stringify({ dpad: s5.hint, pointer: s6.hint }));

  // 场景7：鼠标右键 = 返回；保持 pointer 态，且不出现浏览器右键菜单异常
  await click(600, 400, 'right');
  await sleep(300);
  let s7 = await ev(snap);
  check('鼠标右键保持 pointer 态', s7.input === 'pointer', JSON.stringify(s7));

  // 场景8：视觉状态互不残留。dpad 的 .focused 在 pointer 态清掉；pointer 的 .hovered 在 dpad 态清掉。
  await key('ArrowDown');
  await sleep(250);
  const visual0 = await ev(`(()=>{let c=document.querySelector('.card');if(!c){c=document.createElement('div');c.id='__input_probe_card';c.className='card focusable';c.tabIndex=0;c.style.cssText='position:fixed;left:400px;top:300px;width:140px;height:180px;z-index:9999';document.body.appendChild(c);}c.focus();return {input:document.body.dataset.input,focused:document.querySelectorAll('.card.focused').length,hovered:document.querySelectorAll('.card.hovered').length};})()`);
  await sleep(250);
  check('dpad 态卡片进入焦点环', visual0.focused > 0, JSON.stringify(visual0));
  await send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: 650, y: 420 });
  await sleep(250);
  const visual1 = await ev(`({input:document.body.dataset.input,focused:document.querySelectorAll('.card.focused').length,hovered:document.querySelectorAll('.card.hovered').length})`);
  check('切 pointer 清掉 dpad 焦点环', visual1.input === 'pointer' && visual1.focused === 0, JSON.stringify(visual1));
  await key('ArrowRight');
  await sleep(250);
  const visual2 = await ev(`({input:document.body.dataset.input,focused:document.querySelectorAll('.card.focused').length,hovered:document.querySelectorAll('.card.hovered').length})`);
  check('切回 dpad 清掉鼠标悬停环', visual2.input === 'dpad' && visual2.hovered === 0, JSON.stringify(visual2));

  // 场景9：JS 无异常
  const errs = await ev(`window.__verifyErrors||[]`);
  check('无运行时异常', Array.isArray(errs) && errs.length === 0, JSON.stringify(errs));

  console.log('\n=== 汇总 ===');
  console.log('通过', results.filter(r => r.ok).length, '/', results.length);
  ws.close();
  process.exit(results.every(r => r.ok) ? 0 : 1);
})().catch(e => { console.error(e); process.exit(1); });
