const fs = require('fs');
for (const h of ['yingju-web.pages.dev', 'truegrid.cc.cd']) {
  const s = fs.readFileSync('_verify/' + h + 'f.html', 'utf8');
  const checks = {
    '方案C顶栏品类': s.includes('id="cat-nav"') && s.includes('data-cat="series"'),
    '顶栏搜索框': s.includes('id="q-top"'),
    '侧栏精简': !s.includes('data-page="filter" tabindex'),
    '底部指南13px': s.includes('font-size:13px;color:var(--dim)'),
    '推荐6列': s.includes('repeat(6,minmax(0,1fr))'),
    '筛选吸顶': s.includes('#fpanel{width:100%;position:sticky;top:0'),
    '评分下限6': s.includes('id="smin" min="6"'),
    '视频卡片': s.includes('class="vcard"') && s.includes('async function loadVideoCards'),
    '缩略图双背景兜底': s.includes('esc(thumb)') && s.includes('esc(fb)'),
    'TMDB视频源': fs.readFileSync('yingju-demo/cloud/src/worker_entry.py','utf8').includes('async def _tmdb_videos(env, mid, lang')
  };
  let bad = 0;
  for (const [k, v] of Object.entries(checks)) { if (v) console.log(' OK  ', k); else { console.log(' FAIL', k); bad++; } }
  console.log(h, bad ? 'FAILED ' + bad : 'ALL PASS');
}
