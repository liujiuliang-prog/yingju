# -*- coding: utf-8 -*-
"""v0.8.1 修复：语言入口回左栏、去栏目表头、推荐改网格、换一批真正换批。"""
import io

P = r'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/static/index.html'
s = io.open(P, encoding='utf-8').read()


def rep(old, new, label, count=1):
    global s
    n = s.count(old)
    assert n == count, (label, 'expected', count, 'got', n)
    s = s.replace(old, new, count)
    print('OK', label)


# 1) 主页子菜单里删掉「栏目」表头（用户指出的表格表头误入内容）
rep('''        <div class="nav-sub" id="home-side">
          <div class="sp-head"><span data-i18n="栏目">栏目</span></div>
          <div id="home-tree"></div>
        </div>''',
    '''        <div class="nav-sub" id="home-side">
          <div id="home-tree"></div>
        </div>''',
    '删主页栏目表头')

# 2) 语言切换回到左侧栏：在 account 栏目按钮之前插入常驻语言块（横版可见）
rep('''      <div class="nav-group" data-group="account">
        <button class="nav-item focusable" data-nav="account"''',
    '''      <div class="side-lang-dock lang-wrap">
        <button class="lang-btn focusable" id="side-lang-btn" aria-haspopup="true"><span aria-hidden="true">◎</span><span class="side-lang-label">中文</span><span>⌄</span></button>
        <div class="lang-menu hidden" id="side-lang-menu"></div>
      </div>
      <div class="nav-group" data-group="account">
        <button class="nav-item focusable" data-nav="account"''',
    '左栏加语言入口')

# 3) 竖版不要重复语言入口（顶栏已有），隐藏侧栏 dock
rep('''.mobile .sidebar>.brand,.mobile .sidebar>.nav-bottom{display:none}''',
    '''.mobile .sidebar>.brand,.mobile .sidebar>.nav-bottom{display:none}
.mobile .side-lang-dock{display:none}''',
    '竖版隐藏侧栏语言')

# 4) 侧栏语言块样式：菜单向上弹出（底部区域），不超出屏幕
rep('''.nav-bottom{position:static;margin-top:auto;flex:none}''',
    '''.nav-bottom{position:static;margin-top:auto;flex:none}
.side-lang-dock{padding:10px 0 6px}
.side-lang-dock .lang-btn{width:100%}
.side-lang-dock .lang-menu{top:auto;bottom:calc(100% + 6px);left:0;right:auto}''',
    '侧栏语言样式')

# 5) 换一批真正换：累积已展示批次进 exclude（后端 exclude 上限 60），offset 也递增
rep('''      const prev=state.lastRecIds||[];
      const exclude=[...new Set([...marked,...prev])].slice(0,40);''',
    '''      // v0.8.1：累积所有已展示批次，保证每次「换一批」都是全新的 10 部。
      // 后端 recommend_v2 未使用 offset（已确认），只靠 exclude 生效；上限 60。
      const prev=[...(state.recShownIds||[]),...(state.lastRecIds||[])];
      const exclude=[...new Set([...marked,...prev])].slice(0,60);''',
    '换批累积 exclude')

rep('''      state.lastRecIds=items.map(c=>backendWorkId(c)).filter(x=>x>0).slice(0,12);''',
    '''      state.lastRecIds=items.map(c=>backendWorkId(c)).filter(x=>x>0).slice(0,12);
      // 记录已展示批次（最多 60），换批时全部排除，避免后端忽略 offset 导致"点了没换"。
      state.recShownIds=[...new Set([...(state.recShownIds||[]),...state.lastRecIds])].slice(-60);''',
    '记录已展示批次')

# 6) 换一批动作：强制清 taste 缓存 + 递增页码 + 拉新（不再依赖 goto 的隐式递增）
rep('''      {id:'refresh',label:'换一批',act:()=>{state.boardCache={};state.recPage=(state.recPage||0)+1;renderHome();}},''',
    '''      {id:'refresh',label:'换一批',act:()=>{
        // 只清 taste 相关缓存，避免误清热播/榜单；exclude 由 recShownIds 累积保证换批。
        Object.keys(state.boardCache||{}).filter(k=>k.startsWith('taste')).forEach(k=>delete state.boardCache[k]);
        state.recPage=(state.recPage||0)+1;
        track('filter_change',0,'home',{action:'refresh_rec'},'home:recommend:refresh');
        renderHome();
      }},''',
    '换批动作强化')

# 7) 首页推荐区：横向 rail 改为 4 列网格（与下方热播宽度一致），保留美好回忆 rail
rep('''        <div class="section"><div class="section-head"><h2>${t('猜你口味')}</h2></div><div id="taste-rail" class="rail"><div class="rail-track"></div></div></div>
        <div id="nostalgia-rail" class="rail-section hidden"><div class="section-head"><h2>${t('美好回忆 · 你的品味基石')}</h2></div><div class="rail"><div class="rail-track"></div></div></div>`;''',
    '''        <div class="section"><div class="section-head"><h2>${t('本站个性推荐')}</h2></div><div class="grid taste-grid" id="taste-grid"><div class="skeleton"></div></div></div>
        <div id="nostalgia-rail" class="rail-section hidden"><div class="section-head"><h2>${t('美好回忆 · 你的品味基石')}</h2></div><div class="rail"><div class="rail-track"></div></div></div>`;''',
    '推荐区改网格')

rep('''      const tr=root.querySelector('#taste-rail .rail-track');
      if(tr){
        if(!taste.length)tr.innerHTML=`<div class="empty rec-empty">${t('你已经把适合的都看完了，去发现页逛逛吧。')}</div>`;
        else{tr.innerHTML=taste.slice(0,10).map(c=>cardHTML(c)).join('');bindCards(tr,'taste');trackExposure(taste.slice(0,10),'home_taste');}
      }''',
    '''      const tr=root.querySelector('#taste-grid');
      if(tr){
        if(!taste.length)tr.innerHTML=`<div class="empty rec-empty">${t('你已经把适合的都看完了，去发现页逛逛吧。')}</div>`;
        else{tr.innerHTML=taste.slice(0,12).map(c=>cardHTML(c)).join('');bindCards(tr,'taste');trackExposure(taste.slice(0,12),'home_taste');}
      }''',
    '推荐网格填充')

# 8) 推荐网格 4 列（与热播同宽），窄屏仍 3 列
rep('''.grid{display:grid;grid-template-columns:repeat(6,minmax(0,1fr));gap:20px}''',
    '''.grid{display:grid;grid-template-columns:repeat(6,minmax(0,1fr));gap:20px}
.taste-grid{grid-template-columns:repeat(4,minmax(0,1fr))}
@media (max-width:1100px) and (min-width:761px){.taste-grid{grid-template-columns:repeat(3,minmax(0,1fr))}}''',
    '推荐网格列数')

# 9) recNote 定位兼容新网格
rep('''    const first=root.querySelector('#taste-rail .card,[data-rail="taste"] .card');''',
    '''    const first=root.querySelector('#taste-grid .card,#taste-rail .card,[data-rail="taste"] .card');''',
    'recNote 兼容')

# 10) 语言切换绑定：已存在 #side-lang-btn，保持不变；补 URL lang 参数不覆盖设备语言的注释已在位
# 确认 state 初始化含 recShownIds（在 recPage 附近加）
rep('''  previewSeq:0, previewTimer:null, sortSeq:0,''',
    '''  previewSeq:0, previewTimer:null, sortSeq:0, recShownIds:[],''',
    'state 增 recShownIds')

io.open(P, 'w', encoding='utf-8', newline='\n').write(s)
print('DONE index.html', len(s))
