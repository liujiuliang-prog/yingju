#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""架构重改：主页=纯推荐流；新增一级栏目「趋势」=热播+榜单（复用 board page 机制）。"""
import io, os, sys
P = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                 "yingju-demo", "static", "index.html")
s = open(P, encoding="utf-8").read()
orig = s
def rep(old, new, tag, cnt=1):
    global s
    n = s.count(old)
    if n < 1:
        print("MISS", tag, "found", n); return False
    s = s.replace(old, new, cnt)
    print("OK  ", tag, "(occurrences", n, "replaced", min(cnt, n), ")")
    return True

# 1. 侧栏：home 组之后插入 trend 组
rep('''      <div class="nav-group" data-group="discover">''',
'''      <div class="nav-group" data-group="trend">
        <button class="nav-item focusable" data-nav="trend" data-nav-root="trend" aria-expanded="false"><span class="nav-ico">◈</span><span data-i18n="趋势">趋势</span><span class="nav-caret">›</span></button>
        <div class="nav-sub hidden" id="trend-side"><div id="trend-tree"></div></div>
      </div>
      <div class="nav-group" data-group="discover">''', 'sidebar trend group')

# 2. 竖版底栏 4→5，在「主页」后插入「趋势」
rep('''    <button class="focusable" data-nav="home"><span class="bi">⌂</span><span data-i18n="主页">主页</span></button>
    <button class="focusable" data-nav="discover"><span class="bi">◇</span><span data-i18n="发现">发现</span></button>''',
'''    <button class="focusable" data-nav="home"><span class="bi">⌂</span><span data-i18n="主页">主页</span></button>
    <button class="focusable" data-nav="trend"><span class="bi">◈</span><span data-i18n="趋势">趋势</span></button>
    <button class="focusable" data-nav="discover"><span class="bi">◇</span><span data-i18n="发现">发现</span></button>''', 'bottom tabs trend')
rep('grid-template-columns:repeat(4,1fr);border-top:1px solid var(--line)',
    'grid-template-columns:repeat(5,1fr);border-top:1px solid var(--line)', 'bottom grid 5 cols')

# 3. homeMenuNodes 精简为只留推荐；原 hot/chart 拆到 trendMenuNodes
old_nodes = '''    {id:'hot',label:'热播',active:sub==='hot',children:[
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
  return nodes;
}
function renderHomeTree(){'''
new_nodes = '''  ];
  return nodes;
}
// v1.4：趋势一级栏目＝热播 + 榜单（从主页剥离）。复用 board page 机制。
function trendMenuNodes(){
  const openBoard=(board,pick)=>{
    state.boardTab=board;
    if(pick)state.chartPick[board]=pick;
    goto('board',{navRoot:'trend',boardKey:board});
    refreshSideTrees();
  };
  return [
    {id:'hot',label:'热播',active:state.page==='board'&&state.boardTab.startsWith('hot'),children:[
      {id:'movie',label:'热播电影',active:state.boardTab==='hot_movie',act:()=>openBoard('hot_movie')},
      {id:'tv',label:'热播电视剧',active:state.boardTab==='hot_tv',act:()=>openBoard('hot_tv')},
      {id:'variety',label:'热播综艺',active:state.boardTab==='hot_variety',act:()=>openBoard('hot_variety')}
    ]},
    {id:'chart',label:'榜单',active:state.page==='board'&&state.boardTab.startsWith('chart'),children:[
      {id:'movie',label:'电影榜单',active:state.boardTab==='chart_movie',act:()=>openBoard('chart_movie'),children:
        (CHART_PICKS.chart_movie||[]).map(([k,l])=>({id:'pick_'+k,label:l,
          active:state.boardTab==='chart_movie'&&(state.chartPick.chart_movie||boardFilterDefaults().chart)===k,
          act:()=>openBoard('chart_movie',k)}))},
      {id:'tv',label:'电视剧榜单',active:state.boardTab==='chart_tv',act:()=>openBoard('chart_tv'),children:
        (CHART_PICKS.chart_tv||[]).map(([k,l])=>({id:'pick_'+k,label:l,
          active:state.boardTab==='chart_tv'&&(state.chartPick.chart_tv||boardFilterDefaults().chart)===k,
          act:()=>openBoard('chart_tv',k)}))},
      {id:'variety',label:'综艺榜单',active:state.boardTab==='chart_variety',act:()=>openBoard('chart_variety'),children:
        (CHART_PICKS.chart_variety||[]).map(([k,l])=>({id:'pick_'+k,label:l,
          active:state.boardTab==='chart_variety'&&(state.chartPick.chart_variety||boardFilterDefaults().chart)===k,
          act:()=>openBoard('chart_variety',k)}))}
    ]}
  ];
}
function renderTrendTree(){
  const box=$('#trend-tree'); if(!box)return;
  const reg=state.menuReg.trend={};
  box.innerHTML=menuTreeHTML(trendMenuNodes(),'',reg);
  bindMenuTree(box,reg);
}
function renderHomeTree(){'''
rep(old_nodes, new_nodes, 'home nodes trim + trend nodes')

# 4. renderHomeTree 里同时渲染 trend 树（横版）
rep('''  box.innerHTML=menuTreeHTML(homeMenuNodes(),'',reg);
  bindMenuTree(box,reg);
}
function accountMenuNodes(){''',
'''  box.innerHTML=menuTreeHTML(homeMenuNodes(),'',reg);
  bindMenuTree(box,reg);
  renderTrendTree();
}
function accountMenuNodes(){''', 'renderHomeTree calls trend')

# 5. roots 数组加 trend（4 处）
s = s.replace("['home','discover','search','library','account']",
              "['home','trend','discover','search','library','account']")
print("OK   roots arrays += trend (all occurrences)")
# 上面替换会误伤 goto 的 navAcc 数组与 mount 等，正是我们想要的；但 trend 的 open 判定需 page==='board'

# 6. mountSidePanels 的 open 判定：trend 依赖 page==='board'
rep("const open=(root==='account')?!!state.navAcc[root]:(state.navAcc[root] && state.page===root);",
    "const open=(root==='account')?!!state.navAcc[root]:root==='trend'?(state.navAcc[root] && state.page==='board'):(state.navAcc[root] && state.page===root);",
    'mount open trend')
rep("if(state.page==='home'&&state.navAcc.home)renderHomeTree();",
    "if(state.page==='home'&&state.navAcc.home)renderHomeTree();\n  if(state.page==='board'&&state.navAcc.trend)renderTrendTree();",
    'mount render trend tree')

# 7. goto: trend 点击映射 & title。navBindings 里 p==='trend' → goto board navRoot trend
rep("const titleMap={home:'主页',board:'榜单',discover:'发现',search:'搜索',library:'库',settings:state.mode==='mobile'?'我的':'设置'};",
    "const titleMap={home:'主页',trend:'趋势',board:'趋势',discover:'发现',search:'搜索',library:'库',settings:state.mode==='mobile'?'我的':'设置'};",
    'title map trend')
rep("""    if(p==='home')goto('home',{navRoot:'home'});
    else if(p==='discover')goto('discover',{navRoot:'discover',subKey:'filter'});
    else goto(p);""",
"""    if(p==='home')goto('home',{navRoot:'home'});
    else if(p==='trend')goto('board',{navRoot:'trend',boardKey:state.trendBoard||'hot_movie'});
    else if(p==='discover')goto('discover',{navRoot:'discover',subKey:'filter'});
    else goto(p);""", 'nav binding trend')

# 8. goto 里 navRoot 判定：board 由 trend 进入时 navRoot 保持 trend（已用 opts.navRoot）。
#    但 goto('board') 默认 navRoot='board'，sidebar 高亮用 data-nav===navRoot，故 trend 项高亮需 navRoot=trend（granted）。

# 9. 主页纯推荐：横版 renderHome 强制 recommend 分支（去掉 sub hot/chart 分支）
rep("    const tb=boardTab(), ck=activeChartKey(), sub=state.homeSub||'recommend';",
    "    const tb=boardTab(), ck=activeChartKey(), sub='recommend'; // v1.4 主页纯推荐，热播/榜单已移至趋势",
    'home force recommend')

# 10. 竖版主页：MOBILE_HOME_TABS 精简为只留推荐（纯推荐流）
rep("""const MOBILE_HOME_TABS = [
  ['recommend','推荐',['taste','hot_movie']],
  ['movie','电影',['hot_movie','rank_movie','douban_top250','imdb_top250']],
  ['tv','剧集',['hot_tv']],
  ['variety','综艺',['hot_variety']]
];""",
"""// v1.4：主页纯推荐流，热播/榜单已移至「趋势」一级栏目。
const MOBILE_HOME_TABS = [
  ['recommend','推荐',['taste']]
];""", 'mobile home tabs trim')

# 11. 五语文案加「趋势」：在每个 I18N 块的 '主页' 后插入
lang_vals = {"'主页': '主页',": "'主页': '主页',\n    '趋势': '趋势',",
             "'主页': '主頁',": "'主页': '主頁',\n    '趋势': '趨勢',",
             "'主页': 'Home',": "'主页': 'Home',\n    '趋势': 'Trending',",
             "'主页': 'ホーム',": "'主页': 'ホーム',\n    '趋势': 'トレンド',",
             "'主页': '홈',": "'主页': '홈',\n    '趋势': '트렌드',"}
for k, v in lang_vals.items():
    if k in s:
        s = s.replace(k, v, 1); print("OK   i18n", k.strip())
    else:
        print("MISS i18n", k.strip())

open(P, "w", encoding="utf-8").write(s)
print("WROTE", P, "changed", len(s) - len(orig), "chars")
