# -*- coding: utf-8 -*-
"""按《菜单构造.xlsx》把侧栏改为逐级展开的多层菜单（v0.7.9）。"""
import re

P = 'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/static/index.html'
s = open(P, encoding='utf-8').read()


def sub_once(old, new, label):
    global s
    n = s.count(old)
    if n != 1:
        raise SystemExit(f'{label}: anchor count={n}')
    s = s.replace(old, new, 1)
    print('ok', label)


# ---------- 1. HTML：一级栏目改为 主页/发现/搜索/库/账户与帮助，底部区并入账户 ----------
a = s.index('    <div class="nav-main">')
b = s.index('  </aside>', a)
new_nav = '''    <div class="nav-main">
      <div class="nav-group" data-group="home">
        <button class="nav-item focusable" data-nav="home" data-nav-root="home" aria-expanded="false"><span class="nav-ico">⌂</span><span data-i18n="主页">主页</span><span class="nav-caret">›</span></button>
        <div class="nav-sub" id="home-side">
          <div class="sp-head"><span data-i18n="栏目">栏目</span></div>
          <div id="home-tree"></div>
        </div>
      </div>
      <div class="nav-group" data-group="discover">
        <button class="nav-item focusable" data-nav="discover" data-nav-root="discover" aria-expanded="false"><span class="nav-ico">◇</span><span data-i18n="发现">发现</span><span class="nav-caret">›</span></button>
        <div class="nav-sub hidden" id="discover-side">
          <div class="sp-head"><span data-i18n="筛选">筛选</span><button class="sp-toggle focusable" id="clear-filters-side" data-i18n="清空全部">清空全部</button><button class="sp-toggle focusable" id="open-filter" aria-expanded="false" data-i18n="筛选">筛选</button></div>
          <div id="filter-panel"></div>
          <div id="active-chips" class="chips"></div>
        </div>
      </div>
      <div class="nav-group" data-group="search">
        <button class="nav-item focusable" data-nav="search" data-nav-root="search" aria-expanded="false"><span class="nav-ico">⌕</span><span data-i18n="搜索">搜索</span><span class="nav-caret">›</span></button>
        <div class="nav-sub hidden" id="search-side">
          <div class="side-search"><input id="q-side" type="search" autocomplete="off" data-i18n="您可以搜索一切…" aria-label="搜索" placeholder="搜片名、演员或导演"><button class="focusable" id="q-side-go" data-i18n="搜索">搜索</button></div>
          <div class="side-btns" id="search-scope"></div>
          <div class="suggest hidden" id="sug-side"></div>
        </div>
      </div>
      <div class="nav-group" data-group="library">
        <button class="nav-item focusable" data-nav="library" data-nav-root="library" aria-expanded="false"><span class="nav-ico">▣</span><span data-i18n="库">库</span><span class="nav-caret">›</span></button>
        <div class="nav-sub hidden" id="library-side">
          <div class="sp-head"><span data-i18n="筛选">筛选</span></div>
          <div class="side-seg" id="library-view"></div>
        </div>
      </div>
      <div class="nav-group" data-group="account">
        <button class="nav-item focusable" data-nav="account" data-nav-root="account" aria-expanded="false"><span class="nav-ico">◉</span><span data-i18n="账户与帮助">账户与帮助</span><span class="nav-caret">›</span></button>
        <div class="nav-sub hidden" id="account-side">
          <button class="side-user focusable" id="side-user" aria-haspopup="true"><span class="ua">◎</span><span class="un">点击登录</span><span class="uc"></span></button>
          <div id="account-tree"></div>
          <div class="sponsor-line"><b data-i18n="赞助品味">赞助品味</b> · <span data-i18n="支持者账号与二维码即将开放">支持者账号与二维码即将开放</span></div>
          <div class="side-foot" data-input-hint>方向键移动焦点 · OK 确认 · ≡ 快捷菜单</div>
        </div>
      </div>
      <div class="flyout hidden" id="flyout-home"></div>
      <div class="flyout hidden" id="flyout-discover"></div>
    </div>
'''
s = s[:a] + new_nav + s[b:]
print('ok nav skeleton')

# ---------- 2. CSS：账户树内用户块间距 ----------
sub_once(
'.tree-body .side-btns{grid-template-columns:1fr 1fr}',
'.tree-body .side-btns{grid-template-columns:1fr 1fr}\n'
'#account-side .side-user{margin:0 2px 8px}\n'
'#account-tree .tree-act::after{content:none}',
'css account tree')

# ---------- 3. state ----------
sub_once(
"""  navAcc:{home:true,discover:false,library:false,search:false}, // v0.7.8 栏目手风琴：当前栏目子菜单展开，切栏目互斥（初始在 home）
  homeSub:'recommend', // v0.7.8 主页三级：recommend|hot|chart
  homeTree:{recommend:true,hot:false,chart:false}, // 三级动作区展开状态""",
"""  navAcc:{home:true,discover:false,library:false,search:false,account:false}, // v0.7.9 一级栏目：账户与帮助也在其中，切栏目互斥
  homeSub:'recommend', // 当前主页内容：recommend|hot|chart
  menuOpen:{}, menuReg:{home:{},account:{}}, // v0.7.9 多层菜单：只有点击父级才展开对应子级，同级互斥""",
'state')

# ---------- 4. goto：切页收起账户栏目 ----------
sub_once(
"""  state.navRoot=opts.navRoot||page;
  state.subKey=opts.subKey||null;""",
"""  state.navAcc.account=false; // 账户与帮助是菜单栏目，不占页面；切页即收起
  state.navRoot=opts.navRoot||page;
  state.subKey=opts.subKey||null;""",
'goto close account')

# ---------- 5. navBindings：账户是纯菜单，不触发页面跳转 ----------
sub_once(
"""    const p=b.dataset.nav;
    const isAccordion=['home','discover','search','library'].includes(p);""",
"""    const p=b.dataset.nav;
    if(p==='account'){ if(state.mode!=='mobile')toggleAccordion('account'); else openUserSheet(); return; }
    const isAccordion=['home','discover','search','library'].includes(p);""",
'nav account')

# ---------- 6. 各处 roots 数组加入 account ----------
s = s.replace("['home','discover','search','library']", "['home','discover','search','library','account']")
print('ok roots arrays', s.count("['home','discover','search','library','account']"))

# mountSidePanels：账户栏目不依赖当前页
sub_once(
"""    const open=state.navAcc[root] && state.page===root; // 只有当前栏目能展开，杜绝跨页残留""",
"""    const open=(root==='account')?!!state.navAcc[root]:(state.navAcc[root] && state.page===root); // 账户是菜单栏目，不依赖页面""",
'mount account')

sub_once(
"""  if(state.page==='search'&&state.navAcc.search)renderSearchSide();
  if(state.page==='library'&&state.navAcc.library)renderLibrarySide();""",
"""  if(state.page==='search'&&state.navAcc.search)renderSearchSide();
  if(state.page==='library'&&state.navAcc.library)renderLibrarySide();
  renderAccountTree();""",
'mount render account')

# ---------- 7. 通用多层树 + 主页树 + 账户树 ----------
a = s.index('// v0.7.8 分级菜单：主页 → 推荐 / 热播 / 榜单 三级手风琴，动作全在左栏，右侧只留影片。')
b = s.index('// 搜索左栏：范围（全部/电影/电视剧/人名）+ 输入框；右侧只显示结果。', a)
new_tree = r'''/* ---------- v0.7.9 多层菜单：点父级才显示下一级，同级互斥（附件《菜单构造》） ---------- */
const HOT_REGIONS=[['all','全部'],['zh','华语区'],['en','美加'],['ja','日本'],['ko','韩国']];
function menuTreeHTML(nodes,parent,reg){
  return nodes.map(n=>{
    const path=parent?parent+'/'+n.id:n.id;
    reg[path]=n;
    const has=!!(n.children&&n.children.length), open=!!state.menuOpen[path];
    return `<div class="tree-node">
      <button class="tree-${has?'head':'act'} focusable ${n.active?'on':''}" data-mpath="${esc(path)}" ${has?`aria-expanded="${open}"`:''}>${esc(t(n.label))}</button>
      ${has?`<div class="tree-body ${open?'':'hidden'}" data-mbody="${esc(path)}">${menuTreeHTML(n.children,path,reg)}</div>`:''}
    </div>`;
  }).join('');
}
function bindMenuTree(box,reg){
  if(!box)return;
  box.onclick=e=>{
    const b=e.target.closest('[data-mpath]'); if(!b)return;
    const path=b.dataset.mpath, node=reg[path]; if(!node)return;
    const has=!!(node.children&&node.children.length);
    if(has){
      const parts=path.split('/'), depth=parts.length, parent=parts.slice(0,-1).join('/');
      Object.keys(state.menuOpen).forEach(k=>{
        const kp=k.split('/');
        if(kp.length===depth && kp.slice(0,-1).join('/')===parent)state.menuOpen[k]=false;
      });
      state.menuOpen[path]=!state.menuOpen[path];
      if(node.act)node.act();
      refreshSideTrees();
      if(state.input==='dpad'){
        const again=[...box.querySelectorAll('[data-mpath]')].find(x=>x.dataset.mpath===path);
        if(again)again.focus({preventScroll:true});
      }
      return;
    }
    if(node.act)node.act();
  };
}
function refreshSideTrees(){
  if(state.page==='home')renderHomeTree();
  renderAccountTree();
  if(state.page==='search')renderSearchSide();
}
function menuOptsNode(id,label,key,opts,cur){
  return {id,label,children:opts.map(([v,l])=>({
    id:key+'_'+String(v),label:l,active:String(cur)===String(v),act:()=>{
      const d=boardFilterCurrent(); d[key]=v; commitBoardValues(d);
      track('filter_change',0,'home',{[key]:v},'home:'+state.boardTab+':'+key);
      renderHome(); refreshSideTrees();
    }
  }))};
}
function hotChildren(){
  const cur=boardFilterCurrent();
  return [
    menuOptsNode('region','地区筛选','region',HOT_REGIONS,cur.region),
    menuOptsNode('sort','排序','sort',BOARD_SORTS,cur.sort),
    menuOptsNode('time','时间','yearFrom',BOARD_YEARS,cur.yearFrom),
    menuOptsNode('score','评分','minScore',BOARD_SCORES,cur.minScore)
  ];
}
function renderHomeTree(){
  const box=$('#home-tree'); if(!box)return;
  const reg=state.menuReg.home={};
  const tb=boardTab(), sub=state.homeSub||'recommend';
  const setSub=(s,board)=>{state.homeSub=s;if(board)state.boardTab=board;state.boardCache={};renderHome();};
  const hotBoard=board=>()=>setSub('hot',board);
  const chartBoard=(board,pick)=>()=>{setSub('chart',board);if(pick)setBoardFocus(pick);};
  const nodes=[
    {id:'recommend',label:'推荐',active:sub==='recommend',act:()=>setSub('recommend'),children:[
      {id:'refresh',label:'换一批',act:()=>{state.boardCache={};state.recPage=(state.recPage||0)+1;renderHome();}},
      {id:'taste',label:'开始测试',act:()=>{if(!isAuthed()){openAuthModal();return;}location.href='taste-test.html?from=account';}}
    ]},
    {id:'hot',label:'热播',active:sub==='hot',children:[
      {id:'movie',label:'热播电影',active:state.boardTab==='hot_movie',act:hotBoard('hot_movie'),children:hotChildren()},
      {id:'tv',label:'热播电视剧',active:state.boardTab==='hot_tv',act:hotBoard('hot_tv'),children:hotChildren()},
      {id:'variety',label:'热播综艺',active:state.boardTab==='hot_variety',act:hotBoard('hot_variety'),children:hotChildren()}
    ]},
    {id:'chart',label:'榜单',active:sub==='chart',children:[
      {id:'movie',label:'电影榜单',active:state.boardTab==='chart_movie',act:chartBoard('chart_movie'),children:
        (CHART_PICKS.chart_movie||[]).map(([k,l])=>({id:'pick_'+k,label:l,
          active:(state.chartPick.chart_movie||boardFilterDefaults().chart)===k,
          act:()=>{chartBoard('chart_movie',k)();refreshSideTrees();}}))},
      {id:'tv',label:'电视剧榜单',active:state.boardTab==='chart_tv',act:chartBoard('chart_tv'),children:
        (CHART_PICKS.chart_tv||[]).map(([k,l])=>({id:'pick_'+k,label:l,
          active:(state.chartPick.chart_tv||boardFilterDefaults().chart)===k,
          act:()=>{chartBoard('chart_tv',k)();refreshSideTrees();}}))},
      {id:'variety',label:'综艺榜单',active:state.boardTab==='chart_variety',act:chartBoard('chart_variety'),children:
        (CHART_PICKS.chart_variety||[]).map(([k,l])=>({id:'pick_'+k,label:l,
          active:(state.chartPick.chart_variety||boardFilterDefaults().chart)===k,
          act:()=>{chartBoard('chart_variety',k)();refreshSideTrees();}}))}
    ]}
  ];
  box.innerHTML=menuTreeHTML(nodes,'',reg);
  bindMenuTree(box,reg);
}
function renderAccountTree(){
  const box=$('#account-tree'); if(!box)return;
  const reg=state.menuReg.account={};
  const nodes=[
    {id:'login',label:isAuthed()?'快速切换账号':'登入/注册',act:()=>openAuthModal()},
    {id:'taste',label:'偏好测试',act:()=>{if(!isAuthed()){openAuthModal();return;}location.href='taste-test.html?from=account';}},
    {id:'app',label:'应用介绍',act:()=>openHelpDoc('about')},
    {id:'help',label:'使用帮助',act:()=>openHelpDoc('guide')},
    {id:'logout',label:'登出',act:()=>logoutAccount(),hidden:!isAuthed()},
    {id:'account',label:'账号管理',act:()=>goto('settings')},
    {id:'download',label:'App 下载',act:()=>openAppDownload()},
    {id:'lang',label:'界面语言',children:LANGS.map(l=>({id:'lang_'+l.code,label:l.label,
      active:l.code===state.lang.code,act:()=>setLang(l.code)}))}
  ].filter(n=>!n.hidden);
  box.innerHTML=menuTreeHTML(nodes,'',reg);
  bindMenuTree(box,reg);
}
'''
s = s[:a] + new_tree + s[b:]
print('ok tree renderer')

# ---------- 8. 发现筛选：只展开一个下级 ----------
sub_once(
"""  if(!state.accOpen)state.accOpen={genres:true}; // 默认展开题材，其余收起（v0.6.0 §2.2）""",
"""  if(!state.accOpen)state.accOpen={};
  Object.keys(state.accOpen).forEach(k=>state.accOpen[k]=(k==='genres')); // 发现只展开一个下级，点谁开谁（v0.7.9）""",
'discover single open')

sub_once(
"""    const key=h.dataset.accToggle, g=h.closest('.acc-group'), open=!g.classList.contains('open');
    g.classList.toggle('open',open); h.setAttribute('aria-expanded',open?'true':'false'); state.accOpen[key]=open;""",
"""    const key=h.dataset.accToggle, g=h.closest('.acc-group'), open=!g.classList.contains('open');
    if(open)$$('.acc-group.open',panel).forEach(x=>{
      if(x===g)return;
      x.classList.remove('open'); const hk=x.getAttribute('data-acc'); if(hk)state.accOpen[hk]=false;
      const hh=x.querySelector('.acc-head'); if(hh)hh.setAttribute('aria-expanded','false');
    });
    g.classList.toggle('open',open); h.setAttribute('aria-expanded',open?'true':'false'); state.accOpen[key]=open;""",
'discover exclusive toggle')

# ---------- 9. 用户面板支持入口 → 帮助弹窗 ----------
sub_once("if(act==='support')return $('#side-support')?.click();",
         "if(act==='support')return openHelpDoc();", 'user sheet support')

# ---------- 10. 抽出帮助弹窗为全局函数 ----------
a = s.index('  const support=()=>openModal(`<h3>${esc(t(\'帮助与更新\'))}</h3>')
b = s.index("  document.addEventListener('click',e=>{if(e.target.id==='support-ok')closeOverlays();});", a)
old_help = s[a:b]
# 提取原模板正文复用
m = re.search(r'const support=\(\)=>openModal\(`(.*?)`\);\s*\$\(\'#side-support\'\)\.onclick=support;\s*', old_help, re.S)
if not m:
    raise SystemExit('help block parse failed')
tpl = m.group(1)
help_fn = '''/* 帮助弹窗：应用介绍 / 使用帮助共用，section 指定滚动定位 */
function openHelpDoc(section){
  openModal(`''' + tpl + '''`);
  if(section){
    const heads=[...document.querySelectorAll('#modal-overlay .help-doc h3')];
    const hit=heads.find(h=>h.textContent.includes(section==='about'?t('关于品味'):t('网站与 App 操作指南')));
    if(hit)hit.scrollIntoView({block:'nearest'});
  }
}
'''
s = s[:a] + help_fn + s[b:]
print('ok help doc extract')

# ---------- 11. 五语补 key ----------
add = {
'zh': "'账户与帮助': '账户与帮助',\n    '应用介绍': '应用介绍',\n    '使用帮助': '使用帮助',\n    '界面语言': '界面语言',\n    '地区筛选': '地区筛选',\n    '电影榜单': '电影榜单',\n    '电视剧榜单': '电视剧榜单',\n    '综艺榜单': '综艺榜单',\n    '登入/注册': '登入/注册',\n    '偏好测试': '偏好测试',\n    '登出': '登出',\n",
'hant': "'账户与帮助': '帳戶與說明',\n    '应用介绍': '應用介紹',\n    '使用帮助': '使用說明',\n    '界面语言': '介面語言',\n    '地区筛选': '地區篩選',\n    '电影榜单': '電影榜單',\n    '电视剧榜单': '電視劇榜單',\n    '综艺榜单': '綜藝榜單',\n    '登入/注册': '登入/註冊',\n    '偏好测试': '偏好測試',\n    '登出': '登出',\n",
'en': "'账户与帮助': 'Account & Help',\n    '应用介绍': 'About the App',\n    '使用帮助': 'User Guide',\n    '界面语言': 'Interface Language',\n    '地区筛选': 'Region',\n    '电影榜单': 'Movie Charts',\n    '电视剧榜单': 'TV Charts',\n    '综艺榜单': 'Variety Charts',\n    '登入/注册': 'Sign In / Sign Up',\n    '偏好测试': 'Taste Test',\n    '登出': 'Sign Out',\n",
'ja': "'账户与帮助': 'アカウントとヘルプ',\n    '应用介绍': 'アプリ紹介',\n    '使用帮助': '使い方',\n    '界面语言': '表示言語',\n    '地区筛选': '地域絞り込み',\n    '电影榜单': '映画ランキング',\n    '电视剧榜单': 'ドラマランキング',\n    '综艺榜单': 'バラエティランキング',\n    '登入/注册': 'ログイン / 登録',\n    '偏好测试': '好み診断',\n    '登出': 'ログアウト',\n",
'ko': "'账户与帮助': '계정 및 도움말',\n    '应用介绍': '앱 소개',\n    '使用帮助': '사용 가이드',\n    '界面语言': '인터페이스 언어',\n    '地区筛选': '지역 필터',\n    '电影榜单': '영화 랭킹',\n    '电视剧榜单': '드라마 랭킹',\n    '综艺榜单': '예능 랭킹',\n    '登入/注册': '로그인 / 가입',\n    '偏好测试': '취향 테스트',\n    '登出': '로그아웃',\n",
}
anchor = "    '当前前端 v0.7.8：分级手风琴菜单、右侧纯影片区、搜索范围切换、正版观看渠道准备中。播放功能本版本暂不开放。': "
for code, block in add.items():
    hits = [m.start() for m in re.finditer(re.escape(anchor), s)]
    # 每段只在该语言的字典块里插入：用语言块起点定位
    mlang = re.search(r'^  '+code+r':\s*\{', s, re.M)
    if not mlang:
        raise SystemExit('lang block missing '+code)
    pos = s.index(anchor, mlang.start())
    s = s[:pos] + '    ' + block + s[pos:]
    print('ok i18n', code)

open(P, 'w', encoding='utf-8').write(s)
print('WRITTEN', len(s))
