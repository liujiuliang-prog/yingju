const fs = require('fs');
const s = fs.readFileSync('yingju-demo/static/webapp.html', 'utf8');
const idx = fs.readFileSync('yingju-demo/static/index.html', 'utf8');
const py = fs.readFileSync('yingju-demo/cloud/src/worker_entry.py', 'utf8');
const must = [
  ['loadUIState();\n  restoring=true;\n  goto(S.page);', '刷新状态提前到 await 之前'],
  ['backdrop-filter:blur(10px);z-index:30}', '顶栏层级提高'],
  ['position:fixed;top:0;left:0;z-index:70', '下拉 fixed 定位'],
  ['const placeMenu=()=>', '下拉定位函数'],
  ['data-hs="${k}"', '标记开关渲染'],
  ['toggle(f.hide_states,x.dataset.hs)', '标记开关绑定'],
  ['{...S.filter,uid:S.uid}', '筛选带 uid'],
  ["hide_states:[],sort:'mix'", '状态默认值含 hide_states'],
  ['隐藏标记', '五语新键'],
  ["$('#main').addEventListener('scroll'", '滚动跟随下拉'],
  ['applyLang();                         // i18n 字典到位后再翻译一次', 'i18n 到位后重译'],
];
let bad = 0;
for (const [k, d] of must) { if (s.includes(k)) console.log('OK  ', d); else { console.log('FAIL', d); bad++; } }
if (s.includes('<small>${n}</small>')) { console.log('FAIL 数字角标残留'); bad++; } else console.log('OK   数字角标已移除');
for (const [k, d] of [['f.get("hide_states")', '后端隐藏状态参数'], ['rec.get("state") in hide', '后端按标记过滤'], ['m["id"] not in hidden', '后端排除已标记影片']]) {
  if (py.includes(k)) console.log('OK  ', d); else { console.log('FAIL', d); bad++; }
}
if (s !== idx) { console.log('FAIL 两文件不一致'); bad++; } else console.log('OK   两文件同步');
console.log(bad ? 'FAILED ' + bad : 'ALL PASS');
process.exit(bad ? 1 : 0);
