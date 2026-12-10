const fs = require('fs');
const path = require('path');
const P = 'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/';
const FILE = P + 'yingju-demo/static/index.html';
let html = fs.readFileSync(FILE, 'utf8');
const final = JSON.parse(fs.readFileSync(P + '_verify/ui_text_final.json', 'utf8'));
const LANGS = ['zh', 'hant', 'en', 'ja', 'ko'];

const q = s => "'" + String(s ?? '').replace(/\\/g, '\\\\').replace(/'/g, "\\'") + "'";

function locate(name) {
  const start = html.indexOf('const ' + name + ' = {');
  if (start < 0) throw new Error('not found ' + name);
  const brace = html.indexOf('{', start);
  let depth = 0, inStr = false, quote = '', esc = false, end = -1;
  for (let i = brace; i < html.length; i++) {
    const c = html[i];
    if (inStr) {
      if (esc) esc = false;
      else if (c === '\\') esc = true;
      else if (c === quote) inStr = false;
      continue;
    }
    if (c === "'" || c === '"' || c === '`') { inStr = true; quote = c; continue; }
    if (c === '{') depth++;
    else if (c === '}') { depth--; if (depth === 0) { end = i + 1; break; } }
  }
  return { start, brace, end };
}
function extract(name) {
  const { brace, end } = locate(name);
  return eval('(' + html.slice(brace, end) + ')');
}
function replaceDict(name, obj) {
  const { brace, end } = locate(name);
  let s = '{\n';
  for (const lang of LANGS) {
    s += '  ' + lang + ': {\n';
    for (const [k, v] of Object.entries(obj[lang] || {})) s += '    ' + q(k) + ': ' + q(v) + ',\n';
    s += '  },\n';
  }
  s += '}';
  html = html.slice(0, brace) + s + html.slice(end);
}

const I18N = extract('I18N');
const AUTH_TEXT = extract('AUTH_TEXT');
const ACC = extract('ACC');
const byKey = new Map();
for (const r of final) byKey.set(r.key, r);

let updated = 0, added = 0;
for (const dict of [I18N, AUTH_TEXT, ACC]) {
  for (const lang of LANGS) {
    dict[lang] = dict[lang] || {};
    for (const k of Object.keys(dict[lang])) {
      const r = byKey.get(k);
      if (!r) continue;
      dict[lang][k] = r[lang] || r.zh;
      if (lang === 'zh') updated++;
    }
  }
}

// 补漏 8 条 + 新增「没看过说不好」→ I18N
const missingKeys = ['方向键移动焦点 · OK确认 · ≡快捷菜单', '类型', '题材交集 · 地区/语言/年代合集 · 筛选不放宽',
  '服务端放宽的结果不会展示，请选择放宽建议。', '有任意标记的作品', '已更新标记', '快捷菜单', '知道了', '没看过说不好'];
for (const k of missingKeys) {
  const r = byKey.get(k);
  if (!r) { console.warn('缺数据:', k); continue; }
  for (const lang of LANGS) {
    if (!I18N[lang][k]) { I18N[lang][k] = r[lang] || r.zh; if (lang === 'zh') added++; }
    else I18N[lang][k] = r[lang] || r.zh;
  }
}

// 写死文案 → 新字典 key
const hardI18n = ['浏览器标题', '品牌名', '搜索框占位', '菜单底部（竖版）', '菜单底部（横版）', '题材兜底', '库页菜单标题'];
for (const k of hardI18n) {
  const r = byKey.get(k);
  if (!r) { console.warn('缺数据:', k); continue; }
  for (const lang of LANGS) I18N[lang][k] = r[lang] || r.zh;
  added++;
}
const regRow = byKey.get('注册成功提示');
if (regRow) for (const lang of LANGS) AUTH_TEXT[lang]['注册成功提示'] = regRow[lang] || regRow.zh;

replaceDict('I18N', I18N);
replaceDict('AUTH_TEXT', AUTH_TEXT);
replaceDict('ACC', ACC);
console.log('字典更新', updated, '新增', added);

// ---- 写死文案接入 ----
const reps = [
  ['<title>品味 · Stremio 风格双端网页版</title>', '<title>品味 · 懂你的影视发现指南</title>', '浏览器标题'],
  ['<div class="brand"><span class="brand-mark">品</span><span>品味</span></div>', '<div class="brand"><span class="brand-mark">品</span><span data-i18n="品牌名">品味</span></div>', '品牌名 sidebar'],
  ['<div class="brand-mobile">品味</div>', '<div class="brand-mobile" data-i18n="品牌名">品味</div>', '品牌名 mobile'],
  ['<input id="q-top" type="search" autocomplete="off" data-no-i18n aria-label="搜索" placeholder="您可以搜索一切…">', '<input id="q-top" type="search" autocomplete="off" data-i18n="您可以搜索一切…" aria-label="搜索" placeholder="您可以搜索一切…">', 'q-top 占位'],
  ['<input id="q-page" type="search" autocomplete="off" data-no-i18n aria-label="搜索" placeholder="片名 / 演员 / 导演">', '<input id="q-page" type="search" autocomplete="off" data-i18n="搜索框占位" aria-label="搜索" placeholder="搜片名、演员或导演">', 'q-page 占位'],
  ["${state.mode==='tv'?'↑↓←→ 选择 · OK 确认 · Esc 返回':'点按选择 · 返回键关闭'}", "${state.mode==='tv'?t('菜单底部（横版）'):t('菜单底部（竖版）')}", '菜单底部'],
  ["state.genreOptions.movie=['动作','剧情','喜剧','科幻','悬疑','爱情','犯罪','恐怖','纪录片'].map(x=>({name:x}));", "state.genreOptions.movie=t('题材兜底').split(' / ').map(x=>({name:x}));", '题材兜底'],
  ["'注册成功，接下来认识你的观影口味'", "'注册成功提示'", '注册成功提示'],
  ["{title:t('库')+' tabs',grid:true,anchor:f}", "{title:t('库页菜单标题'),grid:true,anchor:f}", '库页菜单标题'],
];
for (const [from, to, label] of reps) {
  if (!html.includes(from)) { console.warn('未命中:', label); continue; }
  html = html.replace(from, to);
  console.log('已替换:', label);
}

// setLang 中同步浏览器标题
const anchor = "  $('#lang-label').textContent=l.label;\n  $$('#lang-menu button')";
if (html.includes(anchor)) {
  html = html.replace(anchor, "  $('#lang-label').textContent=l.label;\n  document.title=t('浏览器标题');\n  $$('#lang-menu button')");
  console.log('已注入: document.title 五语');
} else console.warn('未命中: document.title 注入点');

fs.writeFileSync(FILE, html, 'utf8');
fs.writeFileSync(P + 'yingju-demo/static/webapp.html', html, 'utf8');
console.log('已写入 index.html 与 webapp.html');
