const http = require('http');
const fs = require('fs');
const path = require('path');
const BASE = 'http://127.0.0.1:9226';
function get(pathname) { return new Promise((res, rej) => { http.get(BASE + pathname, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej); }); }
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  let targets = []; for (let i = 0; i < 40; i++) { try { targets = await get('/json/list'); if (targets.length) break; } catch (e) {} await sleep(300) }
  const ws = new WebSocket(targets.find(t => t.type === 'page').webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j });
  let id = 0; const pend = new Map();
  ws.onmessage = e => { const m = JSON.parse(e.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m); pend.delete(m.id) } };
  const send = (method, params = {}) => new Promise(r => { const i = ++id; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params })) });
  const ev = async expr => { const r = await send('Runtime.evaluate', { expression: expr, returnByValue: true, awaitPromise: true }); return r.result && r.result.exceptionDetails ? 'ERR ' + (r.result.exceptionDetails.exception.description || '').slice(0, 200) : r.result && r.result.result ? r.result.result.value : null };
  const shot = async name => { const r = await send('Page.captureScreenshot', { format: 'png' }); fs.writeFileSync('_verify/' + name, Buffer.from(r.result.data, 'base64')); };
  const movie = fs.readFileSync('_verify/movie.json', 'utf8');
  const fileUrl = 'file:///' + path.resolve('_verify/detailpage.html').replace(/\\/g, '/');
  await send('Page.enable'); await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 800, deviceScaleFactor: 1, mobile: false });
  await send('Page.navigate', { url: fileUrl }); await sleep(2500);
  const inject = `(()=>{
    document.body.classList.add('ready');
    const b=document.querySelector('#boot');if(b)b.classList.add('off');
    const d=${movie};
    $('#d-player').classList.add('off');$('#d-right').classList.remove('with-player');
    $('#d-img').style.display=d.poster?'block':'none';if(d.poster)$('#d-img').src=d.poster;
    $('#d-title').textContent=d.title;
    $('#d-orig').textContent=[d.title_orig,d.year].filter(Boolean).join(' · ');
    $('#d-meta').innerHTML='<span class="pill hi">★8.8/10</span>';
    $('#d-tags').innerHTML='';
    $('#d-ov').textContent=d.overview||'';
    $('#d-people').innerHTML='导演 <b>克里斯托弗·诺兰</b>';
    const vlinks=videoLinksOf(d),fallbackImg=coverOf(d);
    $('#d-videos').innerHTML='<div class="vhead">片花 / 影评视频</div>'+vlinks.slice(0,6).map((v,i)=>'<div class="vcard" data-i="'+i+'" style="background-image:url(\\''+fallbackImg+'\\')" title="'+v.label+'"><span class="vplay">▶</span><span class="vcap">'+v.label+'</span></div>').join('');
    $('#detail').classList.add('on');
    return JSON.stringify({cards:document.querySelectorAll('.vcard').length,title:$('#d-title').textContent});
  })()`;
  console.log('INJECT', await ev(inject));
  await sleep(1200);
  await shot('detail-cards.png');
  // 注入视频数据并补缩略图（模拟 loadVideoCards 拿到的结果）
  const videos=JSON.parse(fs.readFileSync('_verify/e4.json','utf8')).videos;
  const apply=`(()=>{const vids=${JSON.stringify(videos)};const cards=[...document.querySelectorAll('#d-videos .vcard')];cards.forEach((c,i)=>{const v=vids[i];if(v){c.style.backgroundImage='url(\\''+v.thumb+'\\')';c._embed=v.embed;const cap=c.querySelector('.vcap');if(cap)cap.textContent=v.title;c.onclick=()=>{if(c.classList.contains('playing'))return;c.classList.add('playing');c.insertAdjacentHTML('beforeend','<iframe src="'+c._embed+'" style="position:absolute;inset:0;width:100%;height:100%;border:0;background:#111"></iframe>')}}});return JSON.stringify({thumbs:cards.filter(c=>c.style.backgroundImage.includes('ytimg')).length})})()`;
  console.log('THUMBS', await ev(apply));
  await sleep(1200);
  await shot('detail-thumbs.png');
  console.log('CLICK', await ev(`(()=>{const c=document.querySelector('.vcard');c.click();return JSON.stringify({playing:c.classList.contains('playing'),iframe:!!c.querySelector('iframe')})})()`));
  await sleep(800);
  await shot('detail-playing.png');
  ws.close();
})().catch(e => { console.error(e); process.exit(1) });
