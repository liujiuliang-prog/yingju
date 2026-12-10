const fs = require('fs');
const P = 'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/';
const html = fs.readFileSync(P + 'yingju-demo/static/index.html', 'utf8');

function extractConst(name) {
  const start = html.indexOf('const ' + name + ' = {');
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
  return eval('(' + html.slice(brace, end) + ')');
}

const LANGS = ['zh', 'hant', 'en', 'ja', 'ko'];
const groups = [
  ['主界面', extractConst('I18N')],
  ['登录/注册', extractConst('AUTH_TEXT')],
  ['账号管理', extractConst('ACC')],
];

const rows = [];
const seen = new Map();
function addRow(group, key, values) {
  const signature = values.join('\u0001');
  const prev = seen.get(key);
  if (prev) {
    if (prev.signature === signature) { prev.source += ' + ' + group; return; }
    rows.push({ group, key, values, note: prev.note ? '同名重复' : '' });
    seen.set(key + '#' + group, { signature });
    return;
  }
  const row = { group, key, values, note: '' };
  rows.push(row);
  seen.set(key, { signature, row });
}
for (const [group, dict] of groups) {
  for (const key of Object.keys(dict.zh || {})) {
    addRow(group, key, LANGS.map(l => (dict[l] && dict[l][key]) || ''));
  }
}

// 字典缺失、但界面实际调用的 key（回退简体，待补其余四语）
const missing = [...new Set([...html.matchAll(/\b(?:t|at|atc)\('([^']+)'\)/g)].map(m => m[1]))]
  .filter(k => !seen.has(k) && /[\u4e00-\u9fff]/.test(k));
for (const k of missing) {
  rows.push({ group: '补漏（缺四语）', key: k, values: [k, '', '', '', ''], note: '⚠ 缺四语，界面回退简体' });
}

// 写死在 HTML 模板里的可见文案
const hardcoded = [
  ['浏览器标题', '品味 · Stremio 风格双端网页版'],
  ['品牌名', '品味'],
  ['搜索框占位', '片名 / 演员 / 导演'],
  ['菜单底部（竖版）', '点按选择 · 返回键关闭'],
  ['菜单底部（横版）', '↑↓←→ 选择 · OK 确认 · Esc 返回'],
  ['题材兜底', '动作 / 剧情 / 喜剧 / 科幻 / 悬疑 / 爱情 / 犯罪 / 恐怖 / 纪录片'],
  ['注册成功提示', '注册成功，接下来认识你的观影口味'],
  ['库页菜单标题', '库 tabs'],
];
for (const [where, txt] of hardcoded) {
  rows.push({ group: '写死文案（待补多语）', key: where, values: [txt, '', '', '', ''], note: '界面直接写死' });
}

fs.writeFileSync(P + '_verify/ui_text_raw.json', JSON.stringify(rows, null, 2), 'utf8');

const esc = s => String(s).replace(/\|/g, '\\|').replace(/\n/g, '<br>');
let md = '# 品味 · 前端界面文案五语对照表\n\n';
md += '> 源：`yingju-demo/static/index.html` 的 I18N / AUTH_TEXT / ACC 三张字典 + 界面写死文案。共 ' + rows.length + ' 条。\n\n';
md += '## 使用方式\n\n';
md += '1. 直接在「简体中文（请在此润色）」列改文字；\n';
md += '2. 其余四语对照着改，保持同一语气与温度；\n';
md += '3. 标 ⚠ 的是目前缺四语、界面会回退简体的条目，建议一并补齐；\n';
md += '4. 改完把这份表发回给我，我写回代码并部署。\n\n';
md += '> 措辞红线：面向用户统一写「国家/地区」，不单独写「国家」；中国香港 / 中国台湾 按各语种既有写法保留。\n\n';
md += '| # | 模块 | 键/位置 | 简体中文（请在此润色） | 繁體中文 | English | 日本語 | 한국어 | 备注 |\n';
md += '|---:|---|---|---|---|---|---|---|---|\n';
rows.forEach((r, i) => {
  md += `| ${i + 1} | ${esc(r.group)} | ${esc(r.key)} | ${esc(r.values[0])} | ${esc(r.values[1])} | ${esc(r.values[2])} | ${esc(r.values[3])} | ${esc(r.values[4])} | ${esc(r.note)} |\n`;
});
fs.writeFileSync(P + 'docs/品味-前端界面文案五语对照表.md', md, 'utf8');

// 纯简体 CSV，方便用 Excel 打开逐行润色
let csv = '\uFEFF模块,键/位置,简体中文,繁體中文,English,日本語,한국어,备注\n';
const q = s => '"' + String(s).replace(/"/g, '""') + '"';
rows.forEach(r => csv += [r.group, r.key, ...r.values, r.note].map(q).join(',') + '\n');
fs.writeFileSync(P + 'docs/品味-前端界面文案五语对照表.csv', csv, 'utf8');

console.log('rows:', rows.length, 'missing keys:', missing.length);
console.log('sources:', groups.map(g => g[0] + '=' + Object.keys(g[1].zh).length).join(', '));
