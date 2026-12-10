const fs=require('fs');
const s=fs.readFileSync('yingju-demo/static/webapp.html','utf8');
const i=fs.readFileSync('yingju-demo/static/index.html','utf8');
const py=fs.readFileSync('yingju-demo/cloud/src/worker_entry.py','utf8');
let bad=0;
const ok=(cond,label)=>{if(cond)console.log('OK  ',label);else{console.log('FAIL',label);bad++}};

console.log('=== 方案C导航 ===');
ok(s.includes('id="cat-nav"'),'顶栏品类导航');
ok(s.includes('data-cat="movie"')&&s.includes('data-cat="series"')&&s.includes('data-cat="variety"'),'电影/电视剧/综艺三品类');
ok(s.includes('id="q-top"'),'顶栏搜索框');
ok(s.includes('id="btn-filter-pop"'),'顶栏筛选按钮');
ok(/<nav id="nav">[\s\S]*?data-page="rec"[\s\S]*?data-page="want"[\s\S]*?data-page="hist"[\s\S]*?<\/nav>/.test(s),'侧栏仅推荐/想看/看过');
ok(!s.includes('data-page="filter" tabindex'),'侧栏已移除筛选入口');

console.log('=== 字号/缩略图/吸顶 ===');
ok(s.includes('--head-h:60px'),'顶栏加高');
ok(s.includes('#hint{flex:none;height:var(--hint-h);display:flex;align-items:center;padding:0 16px;font-size:13px'),'底部指南13px');
ok(s.includes('color:var(--dim);font-size:15px;cursor:pointer;white-space:nowrap}'),'侧栏15px');
ok(s.includes('#grid-rec{flex:none;display:grid;grid-template-columns:repeat(6,minmax(0,1fr))'),'推荐6列');
ok(s.includes('#fpanel{width:100%;position:sticky;top:0'),'筛选面板吸顶');

console.log('=== 评分下限6分 ===');
ok(s.includes('score_min:6,score_max:10'),'默认下限6');
ok(s.includes('id="smin" min="6"'),'滑块min=6');
ok(s.includes('if(lo<6)lo=6'),'syncRange钳制');

console.log('=== 刷新恢复 ===');
ok(s.includes('loadUIState();\n  restoring=true;\n  goto(S.page)'),'状态恢复在await前');

console.log('=== 详情视频卡片 ===');
ok(s.includes('class="vcard"'),'视频卡片');
ok(s.includes('async function loadVideoCards'),'异步加载视频卡片');
ok(s.includes('card._embed'),'点击才嵌入');
ok(s.includes('vcard.playing .vplay'),'播放态隐藏封面按钮');
ok(s.includes('id="d-videos"'),'视频容器');
ok(s.includes('background-image:url'),'缩略图背景');

console.log('=== 后端 ===');
ok(py.includes('async def _tmdb_videos(env, mid, lang'),'TMDB视频源函数');
ok(py.includes('"_tmdb_videos(env, mid, lang)"')||py.includes('await _tmdb_videos(env, mid, lang)'),'调用传env');
ok(py.includes('"videos": videos'),'返回videos数组');
ok(py.includes('"thumb": "https://i.ytimg.com/vi/"'),'缩略图URL');
ok(py.includes('if int(m.get("tmdb_id") or 0) not in hidden'),'hide_states按tmdb_id');
ok(!py.includes('_diag_hidden'),'诊断代码已清理');
ok(py.includes('/search/person?api_key='),'TMDB演职员搜索');

ok(s===i,'两份HTML同步');
console.log(bad?'FAILED '+bad:'ALL PASS');
process.exit(bad?1:0);
