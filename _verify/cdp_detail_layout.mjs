const PORT = process.argv[2] || '9340';
const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const p = list.find(t => t.type === 'page' && t.webSocketDebuggerUrl) || list.find(t => t.webSocketDebuggerUrl);
const ws = new WebSocket(p.webSocketDebuggerUrl);
let id = 0; const pend = new Map();
ws.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (method, params = {}) => new Promise(res => { const n = ++id; pend.set(n, res); ws.send(JSON.stringify({ id: n, method, params })); });
const ev = async x => { const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true }); return r.result?.result?.value ?? (r.result?.exceptionDetails ? 'EXC:' + (r.result.exceptionDetails.exception?.description || '').slice(0, 200) : ''); };
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Page.enable');

const mockDetail = `<div class="detail-hero" style="--hero:linear-gradient(135deg,#3a2a1a,#1a2430)"></div>
<div class="detail-body"><div class="detail-info">
  <div class="detail-headline">
    <div class="detail-poster"><div style="width:100%;height:100%;background:linear-gradient(160deg,#8b2b2b,#2a1a1a);display:flex;align-items:center;justify-content:center;color:#fff;font-size:11px">海报</div></div>
    <div class="detail-titlewrap"><h2>火遮眼</h2><div class="detail-meta"><span>2026</span><span class="sep">·</span><span class="score">★ 8.2</span><span class="sep">·</span><span>电影</span><span class="sep">·</span><span class="src">douban</span></div></div>
  </div>
  <div class="detail-synopsis">重案组督察追查连环凶案，过程中逐渐发现案件背后隐藏着一段尘封多年的恩怨情仇，真相令人唏嘘。</div>
  <div class="detail-tags"><span>动作</span><span>犯罪</span><span>惊悚</span></div>
  <div class="detail-crew"><div class="line"><span class="k">发行时间</span><span class="v">2026</span></div><div class="line"><span class="k">导演</span><span class="v pills"><span class="pill">谷垣健治</span></span></div><div class="line"><span class="k">主演</span><span class="v pills"><span class="pill">古天乐</span><span class="pill">张智霖</span><span class="pill">宣萱</span></span></div></div>
  <div class="actions"><button class="action-btn">喜欢</button><button class="action-btn">一般般</button><button class="action-btn">不喜欢</button><button class="action-btn">已观看</button></div>
  <div class="detail-videos"><h3>片花 / 影评</h3><div class="video-grid"></div></div>
</div></div>`;

async function test(label, width, height, mobile) {
  await send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile });
  await send('Page.navigate', { url: 'file:///C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/static/index.html' });
  await w(2500);
  await ev(`(()=>{document.body.classList.toggle('mobile',${mobile});document.body.classList.toggle('tv',${!mobile});const app=document.getElementById('app');app.classList.toggle('mobile',${mobile});app.classList.toggle('tv',${!mobile});const sc=document.getElementById('detail-scroll');sc.innerHTML=${JSON.stringify(mockDetail)};document.getElementById('detail-overlay').classList.add('on');})()`);
  await w(400);
  const r = await ev(`(()=>{const q=s=>document.querySelector('#detail-box '+s);const h2=q('.detail-info h2');const cs=getComputedStyle;const body=q('.detail-body');const post=q('.detail-poster');const pills=document.querySelectorAll('#detail-box .v.pills .pill');return {
    bodyMobile:document.body.classList.contains('mobile'),
    bodyDisplay:cs(body).display,
    h2Text:h2.textContent, h2W:Math.round(h2.getBoundingClientRect().width), h2H:Math.round(h2.getBoundingClientRect().height), h2Font:cs(h2).fontSize,
    posterW:Math.round(post.getBoundingClientRect().width),
    pillCount:pills.length, pillDisplay:pills.length?cs(pills[0]).display:'', pillFont:pills.length?cs(pills[0]).fontSize:'',
    overlayW:Math.round(document.getElementById('detail-box').getBoundingClientRect().width),
    viewport:innerWidth+'x'+innerHeight
  };})()`);
  console.log(label, JSON.stringify(r));
  const shot = await send('Page.captureScreenshot', { format: 'png' });
  const fs = await import('fs');
  const fp = `C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/detail_${label}.png`;
  fs.writeFileSync(fp, Buffer.from(shot.result.data, 'base64'));
  console.log('  screenshot:', fp);
  await send('Emulation.clearDeviceMetricsOverride');
}
await test('mobile', 412, 915, true);
await test('desktop', 1280, 800, false);
ws.close();
