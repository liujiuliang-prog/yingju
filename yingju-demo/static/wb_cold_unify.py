# -*- coding: utf-8 -*-
import io,sys
p='webapp.html'
s=io.open(p,encoding='utf-8').read()
R=[]
def rep(old,new,exp=1,label=''):
    R.append((old,new,exp,label))

# ---- 1. CSS：箭头默认隐藏，选中态显示；选中时海报放大 ----
rep(".dir{position:absolute;display:flex;flex-direction:column;align-items:center;gap:5px;cursor:pointer;z-index:4;\n  transition:transform .18s cubic-bezier(.2,.8,.3,1)}",
    ".dir{position:absolute;display:flex;flex-direction:column;align-items:center;gap:5px;cursor:pointer;z-index:4;\n"
    "  opacity:0;visibility:hidden;pointer-events:none;transition:opacity .2s,visibility .2s,transform .18s cubic-bezier(.2,.8,.3,1)}\n"
    "#cold-stage.sel .dir{opacity:1;visibility:visible;pointer-events:auto}",1,'dir hidden default')
rep("#swipe-card img{width:100%;height:calc(100% - 48px);object-fit:cover;display:block;pointer-events:none}",
    "#swipe-card img{width:100%;height:calc(100% - 48px);object-fit:cover;display:block;pointer-events:none;transition:transform .18s}\n"
    "#cold-stage.sel #swipe-card img{transform:scale(1.06)}",1,'poster zoom')

# ---- 2. 状态变量 coldSel ----
rep("let answering=false,coldAnswering=false,stimer;","let answering=false,coldAnswering=false,coldSel=false,stimer;",1,'coldSel var')

# ---- 3. setColdSel 函数 + renderCold 重置 ----
rep("function renderCold(){\n  const c=S.cold,it=c.items[c.i];if(!it){finishCold();return}",
    "function setColdSel(on){coldSel=!!on;$('#cold-stage').classList.toggle('sel',coldSel);\n"
    "  if(!coldSel)$$('.dir.focused').forEach(x=>x.classList.remove('focused'))}\n"
    "function renderCold(){\n  setColdSel(false);\n  const c=S.cold,it=c.items[c.i];if(!it){finishCold();return}",1,'setColdSel + reset')

# ---- 4. answer 表态时清除选中（进入下一张）----
rep("  if(coldAnswering)return;coldAnswering=true;highlight(null);",
    "  if(coldAnswering)return;coldAnswering=true;setColdSel(false);highlight(null);",1,'answer clears sel')

# ---- 5. 单击卡片两段式：未选中→选中；已选中→看简介 ----
rep("  else if(!moved){const it=S.cold.items[S.cold.i];if(it)openDetail(it.id)}",
    "  else if(!moved){if(!coldSel){setColdSel(true);focusEl($('#swipe-card'))}else{const it=S.cold.items[S.cold.i];if(it)openDetail(it.id)}}",
    1,'tap two-step')

# ---- 6. 键盘 Enter 两段式；方向键表态保持 ----
rep("""      if(document.activeElement===$('#swipe-card')||document.activeElement===$('#c-info')){e.preventDefault();const it=S.cold.items[S.cold.i];if(it)openDetail(it.id);return}
      const k=document.querySelector('.dir.focused');if(k){e.preventDefault();answer(k.dataset.st)}""",
"""      const k=document.querySelector('.dir.focused');
      if(k&&coldSel){e.preventDefault();answer(k.dataset.st);return}
      if(coldSel){e.preventDefault();const it=S.cold.items[S.cold.i];if(it)openDetail(it.id);return}
      if(document.activeElement===$('#swipe-card')){e.preventDefault();setColdSel(true);return}""",1,'keyboard enter two-step')

# ---- 7. Esc 先取消选中，再退出校准 ----
rep("    if(e.key==='Escape'){e.preventDefault();quitCold();return}",
    "    if(e.key==='Escape'){e.preventDefault();if(coldSel){setColdSel(false);return}quitCold();return}",1,'esc deselect')

# ---- 8. 底部提示文案（中文源 + HTML + 四语）----
rep('<span>三大决策：喜欢 → / 不喜欢 ← / 没看过 ↓ · 一般 ↑ 为辅助 · 点击海报看简介</span>',
    '<span>单击选中 · 再单击看简介 · 选中后：↑一般 ↓没看过 ←不喜欢 →喜欢 · 或滑动/方向键表态</span>',1,'hint html')
rep("'三大决策：喜欢 → / 不喜欢 ← / 没看过 ↓ · 一般 ↑ 为辅助 · 点击海报看简介':'三大決策：喜歡 → / 不喜歡 ← / 沒看過 ↓ · 普通 ↑ 為輔助 · 點擊海報看簡介',",
    "'单击选中 · 再单击看简介 · 选中后：↑一般 ↓没看过 ←不喜欢 →喜欢 · 或滑动/方向键表态':'單擊選中 · 再單擊看簡介 · 選中後：↑普通 ↓沒看過 ←不喜歡 →喜歡 · 或滑動/方向鍵表態',",1,'hint tw')
rep("'三大决策：喜欢 → / 不喜欢 ← / 没看过 ↓ · 一般 ↑ 为辅助 · 点击海报看简介':'Three core calls: Like → / Dislike ← / Not seen ↓ · So-so ↑ is optional · Tap the poster for details',",
    "'单击选中 · 再单击看简介 · 选中后：↑一般 ↓没看过 ←不喜欢 →喜欢 · 或滑动/方向键表态':'Tap to select · Tap again for details · After select: ↑So-so ↓Not seen ←Dislike →Like · Or swipe / arrow keys',",1,'hint en')
rep("'三大决策：喜欢 → / 不喜欢 ← / 没看过 ↓ · 一般 ↑ 为辅助 · 点击海报看简介':'3 つの基本判断：好き → / 嫌い ← / 未見 ↓ · まあまあ ↑ は補助 · ポスターで詳細へ',",
    "'单击选中 · 再单击看简介 · 选中后：↑一般 ↓没看过 ←不喜欢 →喜欢 · 或滑动/方向键表态':'クリックで選択 · もう一度クリックで詳細 · 選択後：↑まあまあ ↓未視聴 ←嫌い →好き · スワイプ/矢印キーでも評価',",1,'hint ja')
rep("'三大决策：喜欢 → / 不喜欢 ← / 没看过 ↓ · 一般 ↑ 为辅助 · 点击海报看简介':'3가지 핵심 선택: 좋아요 → / 싫어요 ← / 안 봄 ↓ · 그저 그래 ↑은 보조 · 포스터를 눌러 상세 보기',",
    "'单击选中 · 再单击看简介 · 选中后：↑一般 ↓没看过 ←不喜欢 →喜欢 · 或滑动/方向键表态':'클릭하여 선택 · 다시 클릭하면 상세 · 선택 후: ↑그저 그래 ↓안 봄 ←싫음 →좋음 · 스와이프/화살표 키로도 반응',",1,'hint ko')

bad=[]
for old,new,exp,label in R:
    n=s.count(old)
    if n!=exp: bad.append((label,n,exp,old[:90]))
    else: s=s.replace(old,new)
if bad:
    print('MISMATCH:')
    for x in bad: print(x)
    sys.exit(1)
io.open(p,'w',encoding='utf-8',newline='').write(s)
print('OK: %d replacements applied'%len(R))
