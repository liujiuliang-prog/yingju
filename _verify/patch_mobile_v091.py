#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.9.2 竖版布局回退：底部一级导航 + 顶栏常驻搜索 + ☰ 全局快捷工具 + 页面内 Tabs + 底部筛选抽屉。
   只改 index.html，完成后字节复制到 webapp.html。"""
import os, shutil

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
P = os.path.join(ROOT, 'yingju-demo', 'static', 'index.html')
s = open(P, encoding='utf-8').read()
orig = s
steps = []

def rep(old, new, tag, count=1):
    global s
    n = s.count(old)
    assert n == count, f'{tag}: expect {count} match, got {n}'
    s = s.replace(old, new)
    steps.append(tag)

# ---------- 1. 底部一级导航（原在顶栏下方） ----------
rep('''/* v0.8.8：竖版主导航由底部移到顶栏正下方，多级菜单抽屉从它下面展开，避免上下分离 */
.bottom-tabs{display:none}
.mobile .bottom-tabs{height:52px;flex:0 0 52px;display:grid;grid-template-columns:repeat(4,1fr);border-bottom:1px solid var(--line);border-top:0;background:rgba(14,17,22,.94);backdrop-filter:blur(12px);position:relative;z-index:19}''',
'''/* v0.9.2：竖版恢复底部一级导航；顶栏常驻搜索，☰ 改为全局快捷工具（见 quick-tools） */
.bottom-tabs{display:none}
.mobile .bottom-tabs{position:fixed;left:0;right:0;bottom:0;height:calc(56px + env(safe-area-inset-bottom));padding-bottom:env(safe-area-inset-bottom);display:grid;grid-template-columns:repeat(4,1fr);border-top:1px solid var(--line);border-bottom:0;background:rgba(14,17,22,.97);backdrop-filter:blur(12px);z-index:40}
.mobile .main{padding-bottom:calc(78px + env(safe-area-inset-bottom))}''', 'bottom-tabs-css')

# ---------- 2. 筛选抽屉：顶部下拉 → 85% 底部抽屉 ----------
rep('''/* v0.6.0 竖版：顶部状态栏点击 → 从顶部下拉筛选面板，底部固定「开始筛选」 */
.mobile .overlay.filter-overlay{align-items:flex-start;padding:calc(56px + 46px) 0 0}
.mobile .filter-dialog{width:100%;max-height:86dvh;border-radius:0 0 18px 18px}
.mobile .filter-drawer{width:100%;height:auto;max-height:calc(100dvh - 56px - 46px);border-left:0;border-bottom:1px solid rgba(255,255,255,.08);border-radius:0 0 18px 18px;background:#121720;transform:translateY(-103%)}''',
'''/* v0.9.2 竖版：点状态栏「筛选」→ 85% 底部抽屉；分组平铺，不做折叠树 */
.mobile .overlay.filter-overlay{align-items:flex-end;padding:0}
.mobile .filter-dialog{width:100%;max-height:86dvh;border-radius:18px 18px 0 0}
.mobile .filter-drawer{width:100%;height:85dvh;max-height:85dvh;border-left:0;border-top:1px solid rgba(255,255,255,.08);border-radius:18px 18px 0 0;background:#121720;transform:translateY(103%)}''', 'filter-sheet-css')

rep('.mobile .fd-foot{padding:12px 18px;position:sticky;bottom:0;background:#121720}',
    '.mobile .fd-foot{padding:12px 18px calc(12px + env(safe-area-inset-bottom));position:static;background:#121720}',
    'filter-foot-css')

# ---------- 3. 页面内二级 Tabs + 紧凑视图 ----------
rep('.library-tabs button.on{background:var(--accent);color:#201505;border-color:var(--accent)}',
'''.mobile .library-tabs button.on{background:var(--accent);color:#201505;border-color:var(--accent)}
/* v0.9.2：二级导航改为页面内横向 Tabs（主页 / 库），不依赖底栏展开 */
.mobile .page-tabs,.mobile .library-tabs{position:sticky;top:0;z-index:12;display:flex;gap:6px;flex-wrap:nowrap;overflow-x:auto;margin:0;padding:8px 12px;background:var(--bg);border-bottom:1px solid var(--line);scrollbar-width:none}
.mobile .page-tabs::-webkit-scrollbar,.mobile .library-tabs::-webkit-scrollbar{display:none}
.mobile .page-tabs button,.mobile .library-tabs button{flex:none;border:0;border-radius:0;background:transparent;color:var(--dim);padding:8px 12px;min-height:44px;font-size:14px;font-weight:800;white-space:nowrap;position:relative}
.mobile .page-tabs button.on,.mobile .library-tabs button.on{background:transparent;color:var(--text);border-color:transparent}
.mobile .page-tabs button.on::after,.mobile .library-tabs button.on::after{content:"";position:absolute;left:12px;right:12px;bottom:2px;height:3px;border-radius:3px;background:var(--accent)}
.mobile.compact .grid{gap:6px}
.mobile.compact .card .title{font-size:11px}
.mobile.hide-watched .card[data-watched="true"]{display:none}''', 'page-tabs-css')

# ---------- 4. ☰ 快捷工具浮层（不再展开栏目树） ----------
rep('@keyframes topSheetIn{from{transform:translateY(-16px);opacity:.5}to{transform:none;opacity:1}}',
'''@keyframes topSheetIn{from{transform:translateY(-16px);opacity:.5}to{transform:none;opacity:1}}
/* v0.9.2：☰ 不是底栏二级菜单，改为贴按钮的全局快捷工具 */
.mobile #mobile-menu-overlay{display:none}
.quick-tools{display:none}
.mobile .quick-tools{position:fixed;top:62px;right:10px;width:264px;z-index:85;background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:12px;box-shadow:0 18px 48px rgba(0,0,0,.7)}
.mobile .quick-tools.on{display:block;animation:qtIn .16s ease-out}
@keyframes qtIn{from{opacity:0;transform:translateY(-6px)}to{opacity:1;transform:none}}
.quick-tools .qt-title{margin:0 0 2px;font-size:14px;font-weight:900;color:var(--text)}
.quick-tools .qt-hint{font-size:11px;color:var(--dim);margin-bottom:10px;line-height:1.5}
.quick-tools .qt-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:8px}
.quick-tools .qt-grid button{min-height:62px;border:1px solid var(--line);background:#121922;border-radius:10px;color:var(--text);font-size:11px;font-weight:700;outline:none;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:5px;cursor:pointer}
.quick-tools .qt-grid button i{font-style:normal;font-size:18px;color:var(--accent)}''', 'quick-tools-css')

# ---------- 5. DOM：☰ 浮层 ----------
rep('''  </nav>

  <main class="main" id="main">''',
'''  </nav>

  <div class="quick-tools" id="quick-tools" aria-hidden="true">
    <div class="qt-title" data-i18n="快捷工具">快捷工具</div>
    <div class="qt-hint" data-i18n="全局操作 · 不属于底部导航的二级菜单">全局操作 · 不属于底部导航的二级菜单</div>
    <div class="qt-grid">
      <button class="focusable" data-qt="refresh"><i>↻</i><span data-i18n="换一批">换一批</span></button>
      <button class="focusable" data-qt="random"><i>◇</i><span data-i18n="随机一部">随机一部</span></button>
      <button class="focusable" data-qt="unwatched"><i>◎</i><span data-i18n="只看未看">只看未看</span></button>
      <button class="focusable" data-qt="compact"><i>▦</i><span data-i18n="紧凑视图">紧凑视图</span></button>
      <button class="focusable" data-qt="taste"><i>✎</i><span data-i18n="偏好测试">偏好测试</span></button>
      <button class="focusable" data-qt="help"><i>?</i><span data-i18n="帮助反馈">帮助反馈</span></button>
    </div>
  </div>

  <main class="main" id="main">''', 'quick-tools-dom')

rep('aria-haspopup="true" aria-label="栏目">☰</button>', 'aria-haspopup="true" aria-label="快捷工具">☰</button>', 'catalog-aria')

# ---------- 6. 状态 ----------
rep("  homeSub:'recommend', // 当前主页内容：recommend|hot|chart",
'''  homeSub:'recommend', // 当前主页内容：recommend|hot|chart
  mobileHomeTab:'recommend', // v0.9.2 竖版主页二级 Tabs：recommend|movie|tv|variety
  onlyUnwatched:false, // ☰「只看未看」视图状态，仅前端过滤已观看卡片''', 'state')

# ---------- 7. 主页 Tabs 数据 ----------
rep("const MOBILE_ROWS = ['taste','hot_movie','hot_tv','hot_variety','rank_movie','douban_top250','imdb_top250'];",
'''const MOBILE_ROWS = ['taste','hot_movie','hot_tv','hot_variety','rank_movie','douban_top250','imdb_top250'];
// v0.9.2：竖版主页二级 Tabs（设计书 §2.1），每个 Tab 决定展示哪些横滑行。
const MOBILE_HOME_TABS = [
  ['recommend','推荐',['taste','hot_movie']],
  ['movie','电影',['hot_movie','rank_movie','douban_top250','imdb_top250']],
  ['tv','剧集',['hot_tv']],
  ['variety','综艺',['hot_variety']]
];''', 'mobile-home-tabs-data')

# ---------- 8. renderHome 竖版分支 ----------
rep('''    root.innerHTML=`<div class="page-head"><h1>${t('主页')}</h1><div class="sub">${t('猜你口味')} · ${t('热播电影')}</div></div><div id="mobile-rows">${MOBILE_ROWS.map(k=>`<section class="rail" data-rail="${k}"><div class="section-head"><h2>${t(boardByKey(k).titleKey)}</h2></div><div class="rail-track"><div class="skeleton" style="width:150px;height:225px;flex:0 0 150px"></div></div></section>`).join('')}</div>`;
    await Promise.all(MOBILE_ROWS.map(async k=>{''',
'''    const mht=state.mobileHomeTab||'recommend';
    const rows=(MOBILE_HOME_TABS.find(x=>x[0]===mht)||MOBILE_HOME_TABS[0])[2];
    root.innerHTML=`<div class="page-head"><h1>${t('主页')}</h1><div class="sub">${t('猜你口味')} · ${t('热播电影')}</div></div>
      <div class="page-tabs" id="mobile-home-tabs">${MOBILE_HOME_TABS.map(([k,l])=>`<button class="focusable ${k===mht?'on':''}" data-mhtab="${k}">${t(l)}</button>`).join('')}</div>
      <div id="mobile-rows">${rows.map(k=>`<section class="rail" data-rail="${k}"><div class="section-head"><h2>${t(boardByKey(k).titleKey)}</h2></div><div class="rail-track"><div class="skeleton" style="width:150px;height:225px;flex:0 0 150px"></div></div></section>`).join('')}</div>`;
    $$('#mobile-home-tabs [data-mhtab]',root).forEach(b=>b.onclick=()=>{
      if(state.mobileHomeTab===b.dataset.mhtab)return;
      state.mobileHomeTab=b.dataset.mhtab; renderHome();
    });
    await Promise.all(rows.map(async k=>{''', 'render-home-tabs')

# ---------- 9. 卡片带已观看标记（供「只看未看」CSS 过滤） ----------
rep('''  return `<article class="card focusable ${recTag==='大冒险'?'rec-adventure':''}" tabindex="0" role="button" data-card-key="${esc(key)}" aria-label="${title}">''',
'''  return `<article class="card focusable ${recTag==='大冒险'?'rec-adventure':''}" tabindex="0" role="button" data-card-key="${esc(key)}" data-watched="${!!(state.marks[key]&&state.marks[key].watched)}" aria-label="${title}">''', 'card-watched-attr')

# ---------- 10. ☰ 绑定改为快捷工具 ----------
rep('''  const catalog=$('#mobile-catalog');
  if(catalog)catalog.addEventListener('click',()=>{
    if($('#mobile-menu-overlay').classList.contains('on'))closeMobileMenu();
    else openMobileMenu(state.page==='settings'?'account':state.page);
  });''',
'''  const catalog=$('#mobile-catalog');
  if(catalog)catalog.addEventListener('click',e=>{
    e.stopPropagation();
    toggleQuickTools();
  });''', 'catalog-handler')

# ---------- 11. 切页 / 返回统一收起快捷工具 ----------
rep('''  closeMobileMenu();
}
function navBindings(){''', '''  closeMobileMenu();
  closeQuickTools();
}
function navBindings(){''', 'goto-close-quick')

rep('''function closeOverlays(){
  if($('#mobile-menu-overlay')?.classList.contains('on')){closeMobileMenu();return;}''',
'''function closeOverlays(){
  if($('#quick-tools')?.classList.contains('on')){closeQuickTools();return;}
  if($('#mobile-menu-overlay')?.classList.contains('on')){closeMobileMenu();return;}''', 'close-overlays')

rep('''  if($('#mobile-menu-overlay')?.classList.contains('on')){closeMobileMenu();return true;}
  if(state.filterOpen''',
'''  if($('#quick-tools')?.classList.contains('on')){closeQuickTools();return true;}
  if($('#mobile-menu-overlay')?.classList.contains('on')){closeMobileMenu();return true;}
  if(state.filterOpen''', 'back-close-quick')

# ---------- 12. 快捷工具函数 ----------
rep('''/* ---------- 键盘 / 鼠标 ---------- */''',
'''/* ---------- v0.9.2：☰ 全局快捷工具（与底栏导航无父子关系） ---------- */
function toggleQuickTools(){
  const box=$('#quick-tools'); if(!box)return;
  const on=!box.classList.contains('on');
  box.classList.toggle('on',on);
  box.setAttribute('aria-hidden',on?'false':'true');
  $('#mobile-catalog')?.setAttribute('aria-expanded',on?'true':'false');
}
function closeQuickTools(){
  const box=$('#quick-tools'); if(!box)return;
  box.classList.remove('on'); box.setAttribute('aria-hidden','true');
  $('#mobile-catalog')?.setAttribute('aria-expanded','false');
}
function bindQuickTools(){
  const box=$('#quick-tools'); if(!box)return;
  box.addEventListener('click',e=>{
    const b=e.target.closest('[data-qt]'); if(!b)return;
    closeQuickTools();
    const k=b.dataset.qt;
    if(k==='refresh'){
      if(state.page!=='home')goto('home');
      Object.keys(state.boardCache||{}).filter(x=>x.startsWith('taste')).forEach(x=>delete state.boardCache[x]);
      state.recPage=(state.recPage||0)+1;
      track('filter_change',0,'home',{action:'refresh_rec'},'home:quick:refresh');
      renderHome(); toast(t('已换一批'));
    }else if(k==='random'){
      const pool=Object.values(state.cardCache||{});
      const c=pool[Math.floor(Math.random()*pool.length)];
      if(c)openDetail(c,'quick_random'); else toast(t('暂无可选作品'));
    }else if(k==='unwatched'){
      state.onlyUnwatched=!state.onlyUnwatched;
      document.body.classList.toggle('hide-watched',state.onlyUnwatched);
      toast(state.onlyUnwatched?t('只看未看'):t('显示全部'));
      if(state.page==='library')renderLibrary();
    }else if(k==='compact'){
      document.body.classList.toggle('compact');
      toast(document.body.classList.contains('compact')?t('紧凑视图'):t('舒适视图'));
    }else if(k==='taste'){
      if(!isAuthed())openAuthModal(); else location.href='taste-test.html?from=account';
    }else if(k==='help'){
      openHelpDoc();
    }
  });
  document.addEventListener('click',e=>{
    if(!e.target.closest('#quick-tools')&&!e.target.closest('#mobile-catalog'))closeQuickTools();
  });
}

/* ---------- 键盘 / 鼠标 ---------- */''', 'quick-tools-fns')

rep('  navBindings();bindSearch();bindTopActions();bindInputModes();',
    '  navBindings();bindQuickTools();bindSearch();bindTopActions();bindInputModes();', 'init-bind-quick')

# ---------- 13. 五语新增文案 + 帮助说明 ----------
I18N_ADD = {
    "'换一批': '换一批',": "'换一批': '换一批',\n    '快捷工具': '快捷工具',\n    '全局操作 · 不属于底部导航的二级菜单': '全局操作 · 不属于底部导航的二级菜单',\n    '随机一部': '随机一部',\n    '只看未看': '只看未看',\n    '紧凑视图': '紧凑视图',\n    '舒适视图': '舒适视图',\n    '已换一批': '已换一批',\n    '显示全部': '显示全部',\n    '暂无可选作品': '暂无可选作品',\n    '偏好测试': '偏好测试',\n    '帮助反馈': '帮助反馈',",
    "'换一批': '換一批',": "'换一批': '換一批',\n    '快捷工具': '快捷工具',\n    '全局操作 · 不属于底部导航的二级菜单': '全域操作 · 不屬於底部導覽的二級選單',\n    '随机一部': '隨機一部',\n    '只看未看': '只看未看',\n    '紧凑视图': '緊湊視圖',\n    '舒适视图': '舒適視圖',\n    '已换一批': '已換一批',\n    '显示全部': '顯示全部',\n    '暂无可选作品': '暫無可選作品',\n    '偏好测试': '偏好測試',\n    '帮助反馈': '幫助回饋',",
    "'换一批': 'Refresh',": "'换一批': 'Refresh',\n    '快捷工具': 'Quick tools',\n    '全局操作 · 不属于底部导航的二级菜单': 'Global actions, not a submenu of the bottom tabs',\n    '随机一部': 'Random title',\n    '只看未看': 'Unwatched only',\n    '紧凑视图': 'Compact view',\n    '舒适视图': 'Comfort view',\n    '已换一批': 'Refreshed',\n    '显示全部': 'Show all',\n    '暂无可选作品': 'No titles available',\n    '偏好测试': 'Taste test',\n    '帮助反馈': 'Help & feedback',",
    "'换一批': '更新',": "'换一批': '更新',\n    '快捷工具': 'クイックツール',\n    '全局操作 · 不属于底部导航的二级菜单': '全体操作 · 下部ナビのサブメニューではありません',\n    '随机一部': 'ランダム作品',\n    '只看未看': '未視聴のみ',\n    '紧凑视图': 'コンパクト表示',\n    '舒适视图': '快適表示',\n    '已换一批': '新しい作品に切り替え',\n    '显示全部': 'すべて表示',\n    '暂无可选作品': '候補がありません',\n    '偏好测试': '好みテスト',\n    '帮助反馈': 'ヘルプとフィードバック',",
    "'换一批': '새로고침',": "'换一批': '새로고침',\n    '快捷工具': '빠른 도구',\n    '全局操作 · 不属于底部导航的二级菜单': '전체 작업 · 하단 탭의 하위 메뉴가 아님',\n    '随机一部': '무작위 작품',\n    '只看未看': '안 본 작품만',\n    '紧凑视图': '간결한 보기',\n    '舒适视图': '편안한 보기',\n    '已换一批': '새 작품으로 교체',\n    '显示全部': '전체 보기',\n    '暂无可选作品': '선택할 작품 없음',\n    '偏好测试': '취향 테스트',\n    '帮助反馈': '도움말 및 피드백',"
}
for old, new in I18N_ADD.items():
    rep(old, new, 'i18n:' + old[:18])

rep('手机端点顶部状态栏下拉筛选。', '手机端点状态栏「筛选」打开底部抽屉。', 'help-mobile-filter', count=s.count('手机端点顶部状态栏下拉筛选。'))

open(P, 'w', encoding='utf-8').write(s)
shutil.copyfile(P, os.path.join(ROOT, 'yingju-demo', 'static', 'webapp.html'))
print('PATCHED', len(steps), 'steps')
for x in steps: print(' -', x)
print('CHARS', len(orig), '->', len(s))
