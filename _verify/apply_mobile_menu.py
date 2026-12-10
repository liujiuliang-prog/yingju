# -*- coding: utf-8 -*-
"""v0.8.0 竖版多级手风琴：底栏 tab 触发，从底部向上逐级展开；横竖共用菜单节点。"""
import io, os, re

P = os.path.join(os.path.dirname(__file__), '..', 'yingju-demo', 'static', 'index.html')
s = io.open(P, encoding='utf-8').read()

def sub_once(old, new, tag):
    global s
    n = s.count(old)
    if n != 1:
        raise SystemExit('ANCHOR FAIL %s count=%d' % (tag, n))
    s = s.replace(old, new, 1)
    print('OK', tag)

# 1) CSS：竖版手风琴 sheet（在 tree 样式后追加）
css_anchor = "/* 账户与帮助永远在侧栏最下方：去掉 sticky，随上方菜单展开自然下移，不遮挡内容 */"
css_add = """/* v0.8.0 竖版多级手风琴：底栏触发，从底部向上逐级展开；点父级才显示下一级 */
.mobile-catalog-btn{display:none}
.mobile .mobile-catalog-btn{display:grid;place-items:center;width:38px;height:38px;border-radius:10px;border:1px solid var(--line);background:var(--panel2);color:var(--accent2);font-size:18px;font-weight:900;flex:none;outline:none}
.mobile-menu-sheet{max-height:80dvh;display:flex;flex-direction:column;padding:0 0 env(safe-area-inset-bottom)}
.mobile-menu-sheet .mm-head{display:flex;align-items:center;gap:8px;padding:14px 16px 10px;border-bottom:1px solid var(--line);flex:none}
.mobile-menu-sheet .mm-title{font-size:15px;font-weight:900;color:var(--accent2);letter-spacing:.04em}
.mobile-menu-sheet .mm-level{margin-left:auto;font-size:11px;color:var(--dim2)}
.mobile-menu-sheet .mm-close{border:0;background:#1C1F26;color:var(--dim);border-radius:999px;padding:8px 14px;font-size:12px;font-weight:800;outline:none}
.mobile-menu-sheet .mm-body{overflow-y:auto;flex:1 1 auto;min-height:0;padding:6px 10px 18px}
.mobile-menu-sheet .tree-head{min-height:48px;font-size:15px}
.mobile-menu-sheet .tree-act{min-height:46px;font-size:14px;padding:10px 12px}
.mobile-menu-sheet .tree-body{padding-left:12px}
.mobile-menu-sheet .tree-node + .tree-node{border-top:1px solid rgba(255,255,255,.07)}
.mobile-menu-sheet .mm-crumb{display:flex;align-items:center;gap:6px;flex-wrap:wrap;padding:8px 16px;color:var(--dim2);font-size:12px;flex:none}
.mobile-menu-sheet .mm-crumb button{border:0;background:transparent;color:var(--accent2);font-size:12px;font-weight:800;padding:4px 2px}
"""
sub_once(css_anchor, css_add + css_anchor, 'css-mobile-menu')

# 2) DOM：新增竖版菜单 overlay（放在 user-sheet-overlay 之后）
dom_anchor = '<div class="overlay sheet-overlay" id="user-sheet-overlay"><div class="sheet" id="user-sheet"></div></div>'
dom_add = dom_anchor + '\n<div class="overlay sheet-overlay" id="mobile-menu-overlay"><div class="sheet mobile-menu-sheet"><div class="mm-head"><span class="mm-title" data-i18n="栏目">栏目</span><span class="mm-level" id="mm-level"></span><button class="mm-close focusable" id="mm-close" data-i18n="收起">收起</button></div><div class="mm-crumb" id="mm-crumb"></div><div class="mm-body" id="mobile-menu-tree"></div></div></div>'
sub_once(dom_anchor, dom_add, 'dom-mobile-menu')

# 3) 顶栏加竖版栏目入口按钮（头像前）
top_anchor = '      <button class="avatar-btn focusable" id="mobile-avatar" aria-haspopup="true">◎</button>'
top_new = '      <button class="mobile-catalog-btn focusable" id="mobile-catalog" aria-haspopup="true" aria-label="栏目" data-i18n="栏目">☰</button>\n' + top_anchor
sub_once(top_anchor, top_new, 'top-catalog-btn')

# 4) 抽出可复用的菜单节点：home
old_home_head = """function renderHomeTree(){
  const box=$('#home-tree'); if(!box)return;
  const reg=state.menuReg.home={};
  const tb=boardTab(), sub=state.homeSub||'recommend';"""
new_home_head = """// v0.8.0：菜单节点构造与渲染分离，横版左栏与竖版 sheet 共用同一棵树。
function homeMenuNodes(){
  const tb=boardTab(), sub=state.homeSub||'recommend';"""
sub_once(old_home_head, new_home_head, 'home-nodes-head')

old_home_tail = """  ];
  box.innerHTML=menuTreeHTML(nodes,'',reg);
  bindMenuTree(box,reg);
}
function renderAccountTree(){"""
new_home_tail = """  ];
  return nodes;
}
function renderHomeTree(){
  const box=$('#home-tree'); if(!box)return;
  const reg=state.menuReg.home={};
  box.innerHTML=menuTreeHTML(homeMenuNodes(),'',reg);
  bindMenuTree(box,reg);
}
function renderAccountTree(){"""
sub_once(old_home_tail, new_home_tail, 'home-nodes-tail')

# 5) 抽出可复用的菜单节点：account
old_acc_head = """function renderAccountTree(){
  const box=$('#account-tree'); if(!box)return;
  const reg=state.menuReg.account={};
  const nodes=["""
new_acc_head = """function accountMenuNodes(){
  const nodes=["""
sub_once(old_acc_head, new_acc_head, 'account-nodes-head')

old_acc_tail = """  ].filter(n=>!n.hidden);
  box.innerHTML=menuTreeHTML(nodes,'',reg);
  bindMenuTree(box,reg);
}
// 搜索左栏"""
new_acc_tail = """  ].filter(n=>!n.hidden);
  return nodes;
}
function renderAccountTree(){
  const box=$('#account-tree'); if(!box)return;
  const reg=state.menuReg.account={};
  box.innerHTML=menuTreeHTML(accountMenuNodes(),'',reg);
  bindMenuTree(box,reg);
}
// 搜索左栏"""
sub_once(old_acc_tail, new_acc_tail, 'account-nodes-tail')

# 6) 在 bindMenuTree 前插入竖版 sheet 的渲染/开关逻辑
tree_anchor = "function menuTreeHTML(nodes,parent,reg){"
mobile_js = r"""/* ---------- v0.8.0 竖版多级手风琴：底栏/顶栏入口 → 底部 sheet 逐级展开 ---------- */
// 竖版一级栏目 = 主页 / 发现 / 搜索 / 库 / 账户与帮助；点开只显示该栏目一层，再点父级才显示下一层。
function mobileMenuRootNodes(root){
  if(root==='home')return homeMenuNodes();
  if(root==='account')return accountMenuNodes();
  if(root==='discover'){
    const go=()=>{goto('discover',{navRoot:'discover',subKey:'filter'});setTimeout(()=>openFilterDrawer(),120);};
    return [
      {id:'type',label:'类型',act:go},{id:'region',label:'地区',act:go},{id:'lang',label:'语言',act:go},
      {id:'genre',label:'题材',act:go},{id:'year',label:'年代',act:go},{id:'sort',label:'排序',act:go}
    ];
  }
  if(root==='search'){
    return [
      {id:'all',label:'全部',act:()=>{goto('search');setTimeout(()=>$('#q-top')?.focus(),80);}},
      {id:'movie',label:'电影',act:()=>{state.searchScope='movie';goto('search');renderSearchSide();}},
      {id:'tv',label:'电视剧',act:()=>{state.searchScope='tv';goto('search');renderSearchSide();}},
      {id:'person',label:'人名搜索',act:()=>{state.searchScope='person';goto('search');renderSearchSide();}}
    ];
  }
  if(root==='library'){
    const tabs=[['all','全部'],['watched','已观看'],['like','喜欢'],['dislike','不喜欢']];
    return tabs.map(([k,l])=>({id:k,label:l,act:()=>{goto('library');setTimeout(()=>setLibTab(k),80);}}));
  }
  return [];
}
function renderMobileMenuTree(root){
  const box=$('#mobile-menu-tree'); if(!box)return;
  const reg=state.menuReg.mobile={};
  const nodes=mobileMenuRootNodes(root);
  // 竖版菜单的叶子动作执行后自动收起面板（筛选/测试类除外，由动作自行决定）。
  const wrapActions=ns=>ns.map(n=>{
    const o={...n};
    if(n.children){o.children=wrapActions(n.children);}
    else if(typeof n.act==='function'){o.act=()=>{const r=n.act();if(r!=='keep')closeMobileMenu();};}
    return o;
  });
  box.innerHTML=menuTreeHTML(wrapActions(nodes),'',reg);
  bindMenuTree(box,reg);
  const lv=$('#mm-level'); if(lv)lv.textContent=t('逐级展开');
  renderMobileMenuCrumb(root);
}
function renderMobileMenuCrumb(root,path){
  const el=$('#mm-crumb'); if(!el)return;
  const names={home:'主页',discover:'发现',search:'搜索',library:'库',account:'账户与帮助'};
  let html=`<button data-mcrumb="${esc(root)}">${esc(t(names[root]||'栏目'))}</button>`;
  const parts=path?path.split('/'):[];
  parts.forEach((p,i)=>{
    html+=' <span>›</span> ';
    const cur=parts.slice(0,i+1).join('/');
    html+=`<button data-mcrumb="${esc(cur)}">${esc(t((state.menuReg.mobile[cur]||{}).label||p))}</button>`;
  });
  el.innerHTML=html;
  $$('[data-mcrumb]',el).forEach(b=>b.onclick=()=>{
    const p=b.dataset.mcrumb;
    Object.keys(state.menuOpen).forEach(k=>{if(k.startsWith(mobileMenuRoot+'/'))delete state.menuOpen[k];});
    if(p===mobileMenuRoot){renderMobileMenuTree(mobileMenuRoot);return;}
    // 展开到指定路径
    const segs=p.split('/'); let acc=mobileMenuRoot;
    segs.forEach(seg=>{acc+='/'+seg;state.menuOpen[acc]=true;});
    renderMobileMenuTree(mobileMenuRoot);
  });
}
let mobileMenuRoot='home';
function openMobileMenu(root){
  if(state.mode!=='mobile')return;
  mobileMenuRoot=root||state.page||'home';
  if(mobileMenuRoot==='settings')mobileMenuRoot='account';
  const ov=$('#mobile-menu-overlay'); if(!ov)return;
  renderMobileMenuTree(mobileMenuRoot);
  ov.classList.add('on');
}
function closeMobileMenu(){ $('#mobile-menu-overlay')?.classList.remove('on'); }
"""
sub_once(tree_anchor, mobile_js + tree_anchor, 'mobile-menu-js')

# 7) bindMenuTree 展开时同步面包屑（仅竖版 sheet）
old_bmt = """      state.menuOpen[path]=!state.menuOpen[path];
      if(node.act)node.act();
      refreshSideTrees();"""
new_bmt = """      state.menuOpen[path]=!state.menuOpen[path];
      if(node.act)node.act();
      if(box.id==='mobile-menu-tree'){ renderMobileMenuCrumb(mobileMenuRoot, state.menuOpen[path]?path:parts.slice(0,-1).join('/')||''); return; }
      refreshSideTrees();"""
sub_once(old_bmt, new_bmt, 'bindMenuTree-crumb')

# 8) 顶栏栏目按钮绑定 + 底栏触发（在 navBindings 内追加）
nb_anchor = "  const brand=$('#brand-home');"
nb_add = """  const catalog=$('#mobile-catalog');
  if(catalog)catalog.addEventListener('click',()=>{
    if($('#mobile-menu-overlay').classList.contains('on'))closeMobileMenu();
    else openMobileMenu(state.page==='settings'?'account':state.page);
  });
"""
sub_once(nb_anchor, nb_add + nb_anchor, 'nav-catalog-binding')

# 9) closeOverlays 加竖版菜单优先关闭
co_anchor = "function closeOverlays(){\n  if($('#user-sheet-overlay').classList.contains('on')){closeUserSheet();return;}"
co_new = "function closeOverlays(){\n  if($('#mobile-menu-overlay')?.classList.contains('on')){closeMobileMenu();return;}\n  if($('#user-sheet-overlay').classList.contains('on')){closeUserSheet();return;}"
sub_once(co_anchor, co_new, 'closeOverlays')

# 10) __pinweiBack 纳入竖版菜单
pb_anchor = "  const ids=['person-overlay','detail-overlay','menu-overlay','modal-overlay','board-filter-overlay'];\n  if(state.filterOpen||$('#user-sheet-overlay').classList.contains('on')"
pb_new = "  const ids=['person-overlay','detail-overlay','menu-overlay','modal-overlay','board-filter-overlay'];\n  if($('#mobile-menu-overlay')?.classList.contains('on')){closeMobileMenu();return true;}\n  if(state.filterOpen||$('#user-sheet-overlay').classList.contains('on')"
sub_once(pb_anchor, pb_new, 'pinweiBack')

# 11) anyOverlay 纳入竖版菜单
ao_anchor = "  const anyOverlay=()=>state.filterOpen||$('#user-sheet-overlay').classList.contains('on')"
ao_new = "  const anyOverlay=()=>$('#mobile-menu-overlay')?.classList.contains('on')||state.filterOpen||$('#user-sheet-overlay').classList.contains('on')"
sub_once(ao_anchor, ao_new, 'anyOverlay')

# 12) 切页收起竖版菜单（goto 末尾，page.on 切换后）
goto_anchor = "  if(page==='search')setTimeout(()=>{const el=state.mode==='mobile'?$('#q-top'):$('#q-side');el&&el.focus();},40);\n}"
goto_new = "  if(page==='search')setTimeout(()=>{const el=state.mode==='mobile'?$('#q-top'):$('#q-side');el&&el.focus();},40);\n  closeMobileMenu();\n}"
sub_once(goto_anchor, goto_new, 'goto-close-menu')

# 13) 遮罩点击关闭：在 mobile-menu-overlay 上绑定
bind_anchor = "  const ft=$('#open-filter');"
bind_add = """  const mmOv=$('#mobile-menu-overlay');
  if(mmOv)mmOv.addEventListener('click',e=>{if(e.target===mmOv)closeMobileMenu();});
"""
sub_once(bind_anchor, bind_add + bind_anchor, 'overlay-click')

# 14) I18N 新 key（主字典 zh 块：逐级展开；其它语言 t() 回退中文亦可，但补齐）
for lang, val in [('zh','逐级展开'),('hant','逐級展開'),('en','Step by step'),('ja','段階的に展開'),('ko','단계별 펼치기')]:
    anchor = "    '交叉筛选提示': {"  # placeholder, not used
# 用更稳的方式：在每个语言块 '栏目' key 后插入
pairs = [
    ("    '栏目': '栏目',", "    '栏目': '栏目',\n    '逐级展开': '逐级展开',"),
    ("    '栏目': '欄目',", "    '栏目': '欄目',\n    '逐级展开': '逐級展開',"),
    ("    '栏目': 'Sections',", "    '栏目': 'Sections',\n    '逐级展开': 'Step by step',"),
    ("    '栏目': 'セクション',", "    '栏目': 'セクション',\n    '逐级展开': '段階的に展開',"),
    ("    '栏目': '섹션',", "    '栏目': '섹션',\n    '逐级展开': '단계별 펼치기',"),
]
for old,new in pairs:
    n=s.count(old)
    if n==1:
        s=s.replace(old,new,1); print('OK i18n',old[:18])
    else:
        print('WARN i18n count',n,old[:18])

io.open(P,'w',encoding='utf-8').write(s)
print('DONE', len(s))
