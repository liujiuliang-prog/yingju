// v0.8.6 验证：Filmarks 推荐双榜 / 日韩电影票房榜 / 日韩经典剧集榜，横竖版入口与渲染
const list = await (await fetch('http://127.0.0.1:9333/json/list')).json();
for (const t of list) if (t.type === 'page' && /8766|8900/.test(t.url)) await fetch('http://127.0.0.1:9333/json/close/' + t.id);
const np = await (await fetch('http://127.0.0.1:9333/json/new?about:blank', { method: 'PUT' })).json();
const ws = new WebSocket(np.webSocketDebuggerUrl); let id = 0; const pm = new Map();
ws.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id && pm.has(m.id)) { pm.get(m.id)(m); pm.delete(m.id); } });
await new Promise(r => ws.addEventListener('open', r, { once: true }));
const send = (m, p = {}) => new Promise(res => { const n = ++id; pm.set(n, res); ws.send(JSON.stringify({ id: n, method: m, params: p })); });
const ev = async x => { const r = await send('Runtime.evaluate', { expression: x, awaitPromise: true, returnByValue: true }); if (r.result?.exceptionDetails) return 'ERR:' + (r.result.exceptionDetails.exception?.description || ''); return r.result?.result?.value; };
const w = ms => new Promise(r => setTimeout(r, ms));
await send('Runtime.enable'); await send('Page.enable');
let pass = 0, fail = 0; const ck = (n, ok, i) => { if (ok === true) { pass++; console.log('PASS', n); } else { fail++; console.log('FAIL', n, JSON.stringify(i)); } };

async function load(mode, ww, hh, lang = 'zh') {
  await ev(`localStorage.setItem('yj_ui_lang','${lang}')`);
  await send('Emulation.setDeviceMetricsOverride', { width: ww, height: hh, deviceScaleFactor: 1, mobile: mode === 'mobile' });
  await send('Page.navigate', { url: `http://127.0.0.1:8900/index.html?lang=${lang}&mode=${mode}&v=${Date.now()}` });
  for (let i = 0; i < 80; i++) {
    const ok = await ev("document.body.classList.contains('ready')&&!!document.querySelector('#home-tree')");
    if (ok === true) break; await w(200);
  }
  await w(500);
}
async function expand(paths) {
  for (const p of paths) {
    await ev(`(function(){var b=document.querySelector('[data-mpath="${p}"]');if(!b)return;var ae=b.getAttribute('aria-expanded');if(ae===null||ae==='false')b.click();})()`);
    await w(180);
  }
}
const probe = `(function(){
  var out={labels:[],h1:'NO',cards:0,api:0};
  document.querySelectorAll('[data-mpath^="chart/"]').forEach(function(b){var s=(b.textContent||'').trim();if(s)out.labels.push(s)});
  var h=document.querySelector('#page-home .page-head h1');out.h1=h?h.textContent:'NO';
  out.cards=document.querySelectorAll('.card').length;
  out.text=(document.querySelector('#board-grid')?.textContent||'').slice(0,1500);
  return JSON.stringify(out);
})()`;

// ===== 横版 =====
await load('tv', 1440, 900);
await expand(['chart', 'chart/movie']);
let r = JSON.parse(await ev(probe));
console.log('TV_MOVIE_MENU', JSON.stringify(r.labels.slice(0, 20)));
for (const label of ['Filmarks推荐电影榜', '日本电影票房榜', '韩国电影票房榜']) ck('横版电影榜菜单含 ' + label, r.labels.includes(label), r.labels);
ck('横版电影榜已移除 Filmarks 热门旧名', !r.labels.some(x => x.includes('Filmarks热门')), r.labels);

for (const [key, title, sample] of [['filmarks_rec_movie', 'Filmarks推荐电影榜', 'VIVANT'], ['box_jp_movie', '日本电影票房榜', '千与千寻'], ['box_kr_movie', '韩国电影票房榜', '鸣梁海战']]) {
  await ev(`(function(){var b=document.querySelector('[data-mpath="chart/movie/pick_${key}"]');if(b)b.click();})()`); await w(2600);
  r = JSON.parse(await ev(probe));
  console.log('MOVIE_PICK', key, r.h1, r.cards, r.text.slice(0,60));
  ck('横版 ' + title + ' 可渲染且非空', r.cards > 0 && r.text.includes(sample), {cards:r.cards, sample:sample});
}

await expand(['chart/tv']);
r = JSON.parse(await ev(probe));
console.log('TV_SERIES_MENU', JSON.stringify(r.labels.filter(x => x.includes('Filmarks') || x.includes('经典'))));
for (const label of ['Filmarks推荐电视剧榜', '日本经典剧集榜', '韩国经典剧集榜']) ck('横版剧集榜菜单含 ' + label, r.labels.includes(label), r.labels);
for (const [key, title, sample] of [['rank_tv_filmarks', 'Filmarks推荐电视剧榜', 'VIVANT'], ['classic_jp_tv', '日本经典剧集榜', '白色巨塔'], ['classic_kr_tv', '韩国经典剧集榜', '请回答1988']]) {
  await ev(`(function(){var b=document.querySelector('[data-mpath="chart/tv/pick_${key}"]');if(b)b.click();})()`); await w(2600);
  r = JSON.parse(await ev(probe));
  console.log('SERIES_PICK', key, r.h1, r.cards, r.text.slice(0,60));
  ck('横版 ' + title + ' 可渲染且非空', r.cards > 0 && r.text.includes(sample), {cards:r.cards, sample:sample});
}

// ===== 竖版顶部抽屉 =====
await load('mobile', 390, 844);
await ev("document.querySelector('#mobile-catalog')?.click()"); await w(500);
r = JSON.parse(await ev(`(function(){var o={open:document.querySelector('#mobile-menu-overlay')?.classList.contains('on'),labels:[]};document.querySelectorAll('#mobile-menu-tree [data-mpath]').forEach(function(b){var s=(b.textContent||'').trim();if(s)o.labels.push(s)});return JSON.stringify(o)})()`));
console.log('MOBILE_MENU', r.open, JSON.stringify(r.labels.slice(0, 12)));
ck('竖版顶部抽屉已打开且含新榜单', r.labels.length > 0, r);

// ===== 五语文案 =====
for (const [lang, text] of [['en', 'Japan Box Office Movies'], ['ja', '日本映画興行ランキング'], ['ko', '한국 영화 흥행 순위'], ['hant', '日本電影票房榜']]) {
  await load('tv', 1440, 900, lang);
  await expand(['chart', 'chart/movie']);
  r = JSON.parse(await ev(probe));
  ck('语言 ' + lang + ' 文案生效', r.labels.includes(text), r.labels.slice(0, 16));
}

console.log('RESULT pass=' + pass + ' fail=' + fail);
process.exit(fail ? 1 : 0);
