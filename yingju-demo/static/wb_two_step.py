# -*- coding: utf-8 -*-
import io,sys
p='webapp.html'
s=io.open(p,encoding='utf-8').read()
R=[]
def rep(old,new,exp=1,label=''):
    R.append((old,new,exp,label))

# ---- 1. 箭头仅选中态显示 ----
rep(".card:hover .acts,.card.focused .acts{display:flex}",".card.selected .acts{display:flex}",1,'acts only selected')
rep("  .card .acts{display:flex;gap:4px;margin-top:5px;padding-top:5px}","  .card .acts{gap:4px;margin-top:5px;padding-top:5px}",1,'mobile acts not always')

# ---- 2. 选中缩略图放大 ----
rep(".card.selected{box-shadow:0 0 0 2px var(--accent),0 14px 30px rgba(33,230,193,.28)}",
    ".card.selected{box-shadow:0 0 0 2px var(--accent),0 14px 30px rgba(33,230,193,.28);z-index:5}\n"
    ".card.selected .poster img{transform:scale(1.06)}\n"
    ".card .poster img{transition:transform .18s}",1,'selected zoom')

# ---- 3. 两段式点击 ----
rep("  el.onclick=e=>{if(el._swiped){el._swiped=false;return}selectCard(el);openDetail(id)};",
    "  el.onclick=e=>{if(el._swiped){el._swiped=false;return}if(el.classList.contains('selected')){openDetail(id);return}selectCard(el);focusEl(el)};",
    1,'two-step click')

# ---- 4. 底部静态提示 ----
rep('<div id="hint">影视荐 &nbsp;|&nbsp; 方向键浏览 / 左右切栏目 &nbsp;|&nbsp; 选中卡片后：↑已看过 ←不喜欢 →想看 ↓一般 &nbsp;|&nbsp; Esc 退出 · / 搜索</div>',
    '<div id="hint">影视荐 &nbsp;|&nbsp; 方向键浏览 / 左右切栏目 &nbsp;|&nbsp; 单击选中后：↑已看过 ←不喜欢 →想看 ↓一般 · 再单击看简介 &nbsp;|&nbsp; Esc 退出 · / 搜索</div>',
    1,'static hint')

# ---- 5. HINTS.rec 源文本 ----
rep("const HINTS={rec:'四槽位混排 · 点击卡片看详情 · 表态后同槽位即时补位',filter:",
    "const HINTS={rec:'四槽位混排 · 单击选中 · 再单击看简介 · 表态后同槽位即时补位',filter:",1,'HINTS rec')

# ---- 6. HINTS.rec 四语映射（键+值）----
rep("'四槽位混排 · 点击卡片看详情 · 表态后同槽位即时补位':'四槽位混排 · 點擊卡片看詳情 · 表態後同槽位即時補位',",
    "'四槽位混排 · 单击选中 · 再单击看简介 · 表态后同槽位即时补位':'四槽位混排 · 單擊選中 · 再單擊看簡介 · 表態後同槽位即時補位',",1,'hints tw')
rep("'四槽位混排 · 点击卡片看详情 · 表态后同槽位即时补位':'4-slot mix · Tap a card for details · Instant same-slot replacement after feedback',",
    "'四槽位混排 · 单击选中 · 再单击看简介 · 表态后同槽位即时补位':'4-slot mix · Tap to select · Tap again for details · Instant same-slot replacement after feedback',",1,'hints en')
rep("'四槽位混排 · 点击卡片看详情 · 表态后同槽位即时补位':'4 スロット混在 · カードで詳細 · 反応すると同じ枠で即時補充',",
    "'四槽位混排 · 单击选中 · 再单击看简介 · 表态后同槽位即时补位':'4 スロット混在 · クリックで選択 · もう一度クリックで詳細 · 反応すると同じ枠で即時補充',",1,'hints ja')
rep("'四槽位混排 · 点击卡片看详情 · 表态后同槽位即时补位':'4슬롯 혼배 · 카드를 눌러 상세 보기 · 반응하면 같은 슬롯에서 즉시 교체',",
    "'四槽位混排 · 单击选中 · 再单击看简介 · 表态后同槽位即时补位':'4슬롯 혼배 · 클릭하여 선택 · 다시 클릭하면 상세 · 반응하면 같은 슬롯에서 즉시 교체',",1,'hints ko')

# ---- 7. 通用尾句：源+四语 ----
rep("+t('方向键浏览 · 选中后表态 · Esc 退出');","+t('单击选中 · 方向键表态 · 再单击看简介 · Esc 退出');",1,'suffix source')
rep("'方向键浏览 · 选中后表态 · Esc 退出':'方向鍵瀏覽 · 選中後表態 · Esc 退出',",
    "'单击选中 · 方向键表态 · 再单击看简介 · Esc 退出':'單擊選中 · 方向鍵表態 · 再單擊看簡介 · Esc 退出',",1,'suffix tw')
rep("'方向键浏览 · 选中后表态 · Esc 退出':'Arrows to browse · Select a card to react · Esc to exit',",
    "'单击选中 · 方向键表态 · 再单击看简介 · Esc 退出':'Click to select · Arrow keys to react · Click again for details · Esc exit',",1,'suffix en')
rep("'方向键浏览 · 选中后表态 · Esc 退出':'矢印で閲覧 · カード選択で反応 · Esc で終了',",
    "'单击选中 · 方向键表态 · 再单击看简介 · Esc 退出':'クリックで選択 · 矢印キーで反応 · もう一度クリックで詳細 · Esc 終了',",1,'suffix ja')
rep("'方向键浏览 · 选中后表态 · Esc 退出':'화살표로 탐색 · 카드 선택 후 반응 · Esc 종료',",
    "'单击选中 · 方向键表态 · 再单击看简介 · Esc 退出':'클릭하여 선택 · 화살표로 반응 · 다시 클릭하면 상세 · Esc 종료',",1,'suffix ko')

bad=[]
for old,new,exp,label in R:
    n=s.count(old)
    if n!=exp: bad.append((label,n,exp,old[:80]))
    else: s=s.replace(old,new)
if bad:
    print('MISMATCH:')
    for x in bad: print(x)
    sys.exit(1)
io.open(p,'w',encoding='utf-8',newline='').write(s)
print('OK: %d replacements applied'%len(R))
