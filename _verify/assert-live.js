const fs = require('fs');
for (const h of ['yingju-web.pages.dev', 'truegrid.cc.cd']) {
  const s = fs.readFileSync('_verify/' + h + '2.html', 'utf8');
  const checks = {
    '状态恢复提前': 'loadUIState();\n  restoring=true;\n  goto(S.page);',
    '顶栏层级30': 'backdrop-filter:blur(10px);z-index:30}',
    '下拉fixed层级70': 'position:fixed;top:0;left:0;z-index:70',
    '下拉定位函数': 'const placeMenu=()=>',
    '标记开关': 'data-hs="${k}"',
    '带uid过滤': '{...S.filter,uid:S.uid}',
    '五语新键': '隐藏标记',
  };
  let bad = 0;
  for (const [k, v] of Object.entries(checks)) {
    if (s.includes(v)) console.log(' OK  ', k); else { console.log(' FAIL', k); bad++; }
  }
  if (s.includes('<small>${n}</small>')) { console.log(' FAIL 数字角标残留'); bad++; } else console.log(' OK   数字角标移除');
  console.log(h, bad ? 'FAILED ' + bad : 'ALL PASS');
}
