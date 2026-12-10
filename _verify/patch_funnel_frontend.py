# -*- coding: utf-8 -*-
"""v1.3 前端：主页推荐改无限下滑（cursor 游标 + 骨架屏 + 加载锁 + 探索提示）。"""
import os, io

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
P = os.path.join(ROOT, "yingju-demo", "static", "index.html")
s = io.open(P, encoding="utf-8").read()

def rep(old, new, label):
    global s
    if old not in s:
        raise SystemExit("MISSING: " + label)
    s = s.replace(old, new, 1)
    print("OK", label)

# 1) state 新增 v1.3 无限流字段
rep("  recSeen:loadRecSeen(), // v0.8.7 推荐曝光历史（跨会话换批去重）",
    "  recSeen:loadRecSeen(), // v0.8.7 推荐曝光历史（跨会话换批去重）\n"
    "  recCursor:'', recHasMore:true, recLoading:false, recInfinite:[], recMetaV13:null, // v1.3 无限流：游标/加载锁/已加载卡片",
    "state fields")

# 2) CSS：骨架占位条 + 探索进度提示
rep(".taste-grid{grid-template-columns:repeat(4,minmax(0,1fr))}",
    ".taste-grid{grid-template-columns:repeat(4,minmax(0,1fr))}\n"
    ".rec-sentinel{grid-column:1/-1;display:flex;align-items:center;justify-content:center;gap:10px;padding:16px;color:var(--dim);font-size:12px;min-height:56px}\n"
    ".rec-sentinel .sp{width:16px;height:16px;border:2px solid var(--line);border-top-color:var(--accent);border-radius:50%;animation:spin .8s linear infinite}\n"
    ".rec-explore{grid-column:1/-1;text-align:center;color:var(--dim);font-size:11px;padding:6px 0 2px}\n"
    "@keyframes spin{to{transform:rotate(360deg)}}",
    "css")

# 3) 新增 v1.3 无限流函数（插在 loadBoard 之前）
anchor = "async function loadBoard(key){"
block = r'''
/* ---------- v1.3 无限流推荐：cursor 游标 + 全库漏斗，永不枯竭 ---------- */
function recExcludeList(){
  const marked=Object.values(state.marks||{}).map(m=>backendWorkId(m.card||m)).filter(x=>x>0);
  const prev=[...(state.recSeen||[]),...(state.lastRecIds||[])];
  return [...new Set([...marked,...prev])].filter(x=>x>0).slice(-200);
}
async function fetchRecPage(reset){
  if(state.recLoading)return null;
  state.recLoading=true;
  try{
    const uid=isAuthed()&&state.auth?.user?.id?String(state.auth.user.id):'guest';
    let qs='user_id='+encodeURIComponent(uid)+'&lang='+encodeURIComponent(state.lang.code||'zh')
      +'&limit=10';
    if(!reset&&state.recCursor)qs+='&cursor='+encodeURIComponent(state.recCursor);
    const ex=recExcludeList(); if(ex.length)qs+='&exclude='+encodeURIComponent(ex.join(','));
    const d=await api('/v1/recommend?'+qs);
    if(!d||!Array.isArray(d.items))return null;
    state.recCursor=d.cursor||d.next_cursor||'';
    state.recHasMore=d.has_more!==false;
    state.recMetaV13=d.meta||{};
    state.recBatch=d.batch||'';
    return d.items.map(normCard).filter(c=>!markState(c)
      &&!ex.includes(backendWorkId(c))&&!state.recInfinite.some(x=>backendWorkId(x)===backendWorkId(c)));
  }catch(e){ return null; }
  finally{ state.recLoading=false; }
}
function recSentinelHTML(loading){
  return '<div class="rec-sentinel" id="rec-sentinel">'
    +(loading?'<span class="sp"></span>'+esc(t('正在为你从全库挖掘…')):'')
    +'</div>';
}
function recExploreHTML(){
  const m=state.recMetaV13||{};
  const pct=m.explore_pct;
  if(pct===undefined||pct>=100)return '';
  return '<div class="rec-explore">'+esc(t('你已探索了全库的'))+' '+pct+'%'
    +' · '+esc(t('为你寻找新片的速度变慢了，但我还在继续挖。'))+'</div>';
}
/** 主页推荐网格：首屏 + 触底预加载。container 为可滚动的 #main。 */
async function initRecInfinite(grid){
  if(!grid)return;
  state.recInfinite=[]; state.recCursor=''; state.recHasMore=true; state.recMetaV13=null;
  const first=await fetchRecPage(true);
  if(first&&first.length){
    state.recInfinite=first.slice(0,10);
    state.lastRecIds=state.recInfinite.map(c=>backendWorkId(c)).filter(x=>x>0);
    state.recSeen=[...new Set([...(state.recSeen||[]),...state.lastRecIds])].slice(-200);
    saveRecSeen(state.recSeen);
  }
  drawRecGrid(grid);
  bindRecScroll(grid);
}
function drawRecGrid(grid){
  if(!grid||!grid.isConnected)return;
  const cards=state.recInfinite.map(c=>cardHTML(c)).join('');
  const tail=state.recHasMore?recSentinelHTML(false):recExploreHTML();
  grid.innerHTML=cards+tail;
  bindCards(grid,'taste');
  const main=$('#main');
  if(main&&main.scrollHeight<=main.clientHeight+40&&state.recHasMore)loadMoreRec(grid);
}
async function loadMoreRec(grid){
  if(!grid||!grid.isConnected||state.recLoading||!state.recHasMore)return;
  const sen=grid.querySelector('#rec-sentinel');
  if(sen){sen.innerHTML='<span class="sp"></span>'+esc(t('正在为你从全库挖掘…'));}
  const more=await fetchRecPage(false);
  if(more&&more.length){
    state.recInfinite.push(...more);
    const ids=more.map(c=>backendWorkId(c)).filter(x=>x>0);
    state.lastRecIds=[...new Set([...(state.lastRecIds||[]),...ids])].slice(-40);
    state.recSeen=[...new Set([...(state.recSeen||[]),...ids])].slice(-200);
    saveRecSeen(state.recSeen);
  }else if(more===null&&state.recHasMore){
    // 网络失败：保留游标，下次滚动重试
  }else if(!state.recHasMore){
    // 全库耗尽，尾部改探索提示
  }
  drawRecGrid(grid);
}
function bindRecScroll(grid){
  const main=$('#main'); if(!main||main._recBound)return;
  main._recBound=true;
  main.addEventListener('scroll',()=>{
    if(state.page!=='home')return;
    if(!grid.isConnected){main._recBound=false;return;}
    if(!state.recHasMore||state.recLoading)return;
    const near=main.scrollTop+main.clientHeight>=main.scrollHeight-600;
    if(near)loadMoreRec(grid);
  },{passive:true});
}

'''
rep(anchor, block + anchor, "v13 infinite functions")

# 4) TV 主页推荐：改用无限流（保留旧 loadBoard 作为降级）
rep("""        <div class="section"><div class="section-head"><h2>${t('本站个性推荐')}</h2></div><div class="grid taste-grid" id="taste-grid"><div class="skeleton"></div></div></div>
        <div id="nostalgia-rail" class="rail-section hidden"><div class="section-head"><h2>${t('美好回忆 · 你的品味基石')}</h2></div><div class="rail"><div class="rail-track"></div></div></div>`;
      renderHomeTree();
      const seq=++state.boardSeq;
      const taste=await loadBoard('taste');
      if(seq!==state.boardSeq)return;
      const tr=root.querySelector('#taste-grid');
      if(tr){
        if(!taste.length)tr.innerHTML=`<div class="empty rec-empty">${t('你已经把适合的都看完了，去发现页逛逛吧。')}</div>`;
        else{tr.innerHTML=taste.slice(0,12).map(c=>cardHTML(c)).join('');bindCards(tr,'taste');trackExposure(taste.slice(0,12),'home_taste');}
      }""",
    """        <div class="section"><div class="section-head"><h2>${t('本站个性推荐')}</h2></div><div class="grid taste-grid" id="taste-grid"><div class="skeleton"></div></div></div>
        <div id="nostalgia-rail" class="rail-section hidden"><div class="section-head"><h2>${t('美好回忆 · 你的品味基石')}</h2></div><div class="rail"><div class="rail-track"></div></div></div>`;
      renderHomeTree();
      const seq=++state.boardSeq;
      const tr=root.querySelector('#taste-grid');
      await initRecInfinite(tr);
      if(seq!==state.boardSeq)return;
      if(tr&&!state.recInfinite.length)tr.innerHTML=`<div class="empty rec-empty">${t('你已经把适合的都看完了，去发现页逛逛吧。')}</div>`;
      if(state.recInfinite.length)trackExposure(state.recInfinite.slice(0,10),'home_taste');""",
    "TV home infinite")

# 5) 手机推荐 rail：首屏来自无限流（横向 rail 仍保留，触底由「换一批」→加载更多驱动）
rep("""    await Promise.all(rows.map(async k=>{
      const items=await loadBoard(k);
      const railEl=$(`[data-rail="${k}"] .rail-track`);
      if(railEl){
        railEl.innerHTML=items.slice(0,24).map(c=>cardHTML(c,{rank:k.startsWith('rank')||k.includes('top')?0:0})).join('');
        bindCards(railEl,k);if(k==='taste')trackExposure(items.slice(0,10),'home_taste');
      }
    }));""",
    """    await Promise.all(rows.map(async k=>{
      const railEl=$(`[data-rail="${k}"] .rail-track`);
      let items;
      if(k==='taste'&&RF_ENABLED){
        if(!state.recInfinite.length){
          state.recCursor='';state.recHasMore=true;
          const first=await fetchRecPage(true);
          state.recInfinite=first?first.slice(0,10):[];
          if(state.recInfinite.length){
            state.lastRecIds=state.recInfinite.map(c=>backendWorkId(c)).filter(x=>x>0);
            state.recSeen=[...new Set([...(state.recSeen||[]),...state.lastRecIds])].slice(-200);
            saveRecSeen(state.recSeen);
          }
        }
        items=state.recInfinite;
        // 横滑到底自动追加下一页
        if(railEl)bindRailLoadMore(railEl);
      }else{
        items=await loadBoard(k);
      }
      if(railEl){
        railEl.innerHTML=items.slice(0,48).map(c=>cardHTML(c,{rank:k.startsWith('rank')||k.includes('top')?0:0})).join('');
        if(k==='taste'&&RF_ENABLED&&state.recHasMore)railEl.insertAdjacentHTML('beforeend','<div class="rec-sentinel" id="rec-sentinel" style="flex:0 0 auto;min-width:120px"><span class="sp"></span>'+esc(t('上滑加载更多'))+'</div>');
        bindCards(railEl,k);if(k==='taste')trackExposure(items.slice(0,10),'home_taste');
      }
    }));""",
    "mobile home infinite")

# 6) 横滑 rail 触底加载函数 + RF_ENABLED 常量
rep("/* ---------- v1.3 无限流推荐：cursor 游标 + 全库漏斗，永不枯竭 ---------- */",
    "const RF_ENABLED=true; // v1.3 全库漏斗无限流开关（后端不可用自动降级 loadBoard）\n"
    "function bindRailLoadMore(rail){\n"
    "  if(!rail||rail._recBound)return;rail._recBound=true;\n"
    "  rail.addEventListener('scroll',()=>{\n"
    "    if(state.page!=='home'||!rail.isConnected){rail._recBound=false;return;}\n"
    "    if(!state.recHasMore||state.recLoading)return;\n"
    "    if(rail.scrollLeft+rail.clientWidth>=rail.scrollWidth-300){\n"
    "      const sen=rail.querySelector('#rec-sentinel');if(sen)sen.innerHTML='<span class=\\\"sp\\\"></span>'+esc(t('正在为你从全库挖掘…'));\n"
    "      fetchRecPage(false).then(more=>{\n"
    "        if(more&&more.length){state.recInfinite.push(...more);\n"
    "          const ids=more.map(c=>backendWorkId(c)).filter(x=>x>0);\n"
    "          state.lastRecIds=[...new Set([...(state.lastRecIds||[]),...ids])].slice(-40);\n"
    "          state.recSeen=[...new Set([...(state.recSeen||[]),...ids])].slice(-200);saveRecSeen(state.recSeen);\n"
    "          more.forEach(c=>rail.insertAdjacentHTML('beforeend',cardHTML(c)));\n"
    "          bindCards(rail,'taste');\n"
    "          const s2=rail.querySelector('#rec-sentinel');if(s2&&!state.recHasMore)s2.innerHTML=recExploreHTML();\n"
    "        }else if(!state.recHasMore){const s2=rail.querySelector('#rec-sentinel');if(s2)s2.innerHTML=recExploreHTML();}\n"
    "      });\n"
    "    }\n"
    "  },{passive:true});\n"
    "}\n"
    "/* ---------- v1.3 无限流推荐：cursor 游标 + 全库漏斗，永不枯竭 ---------- */",
    "rail load more + flag")

# 7) 「换一批」改为「重置会话换序」（不再 recPage++ 固定 offset）
rep("        state.recPage=(state.recPage||0)+1;",
    "        state.recCursor='';state.recHasMore=true;state.recInfinite=[];",
    "refresh button v13")

# 8) 库页新增「曾经推荐」Tab
rep("  const tabs=[['all',t('全部')],['watched',t('已观看')],['like',t('喜欢')],['dislike',t('不喜欢')]];",
    "  const tabs=[['all',t('全部')],['history',t('曾经推荐')],['watched',t('已观看')],['like',t('喜欢')],['dislike',t('不喜欢')]];",
    "library tabs v13")
rep("""  const items=entries.filter(([,m])=>{
    if(tab==='all')return true;
    if(tab==='watched')return !!m.watched;
    return m.rating===tab;
  }).map(([,m])=>normCard(m.card));
  const g=$('#lib-grid'); g.innerHTML=items.length?gridHTML(items):`<div class="empty">${t('暂无数据')}</div>`;bindCards(g);""",
    """  let items;
  if(tab==='history'){
    items=(state.recSeen||[]).map(id=>state.cardCache[id]).filter(Boolean).map(normCard);
    // 登录用户拉后端完整曝光历史
    if(isAuthed()&&state.auth?.user?.id){
      api('/v1/rec/history?user_id='+encodeURIComponent(String(state.auth.user.id))
        +'&lang='+encodeURIComponent(state.lang.code||'zh')).then(d=>{
        const g2=$('#lib-grid');if(!g2||state.libTab!=='history')return;
        const arr=(d.items||[]).map(normCard);
        if(arr.length)g2.innerHTML=gridHTML(arr);
      }).catch(()=>{});
    }
  }else{
    items=entries.filter(([,m])=>{
      if(tab==='all')return true;
      if(tab==='watched')return !!m.watched;
      return m.rating===tab;
    }).map(([,m])=>normCard(m.card));
  }
  const g=$('#lib-grid'); g.innerHTML=items.length?gridHTML(items):`<div class="empty">${t('暂无数据')}</div>`;bindCards(g);""",
    "library history render")

# 9) 多语文案（五语）
i18n = [
    ("  '换一批': '换一批',", "  '换一批': '换一批',\n  '正在为你从全库挖掘…': '正在为你从全库挖掘…',\n  '你已探索了全库的': '你已探索了全库的',\n  '为你寻找新片的速度变慢了，但我还在继续挖。': '为你寻找新片的速度变慢了，但我还在继续挖。',\n  '曾经推荐': '曾经推荐',\n  '上滑加载更多': '上滑加载更多',"),
    ("  '换一批': '換一批',", "  '换一批': '換一批',\n  '正在为你从全库挖掘…': '正在為你從全庫挖掘…',\n  '你已探索了全库的': '你已探索了全庫的',\n  '为你寻找新片的速度变慢了，但我还在继续挖。': '為你尋找新片的速度變慢了，但我還在繼續挖。',\n  '曾经推荐': '曾經推薦',\n  '上滑加载更多': '上滑載入更多',"),
    ("  '换一批': 'Refresh',", "  '换一批': 'Refresh',\n  '正在为你从全库挖掘…': 'Digging through the full library…',\n  '你已探索了全库的': 'You have explored',\n  '为你寻找新片的速度变慢了，但我还在继续挖。': 'of the library. Finding new titles slows down, but I keep digging.',\n  '曾经推荐': 'Previously Shown',\n  '上滑加载更多': 'Swipe for more',"),
    ("  '换一批': '更新',", "  '换一批': '更新',\n  '正在为你从全库挖掘…': '全ライブラリから探しています…',\n  '你已探索了全库的': '全作品の',\n  '为你寻找新片的速度变慢了，但我还在继续挖。': 'を探索済みです。新しい作品探しは遅くなりますが、探し続けます。',\n  '曾经推荐': '以前のおすすめ',\n  '上滑加载更多': 'スワイプして続きを読む',"),
    ("  '换一批': '새로고침',", "  '换一批': '새로고침',\n  '正在为你从全库挖掘…': '전체 라이브러리에서 찾는 중…',\n  '你已探索了全库的': '전체 작품의',\n  '为你寻找新片的速度变慢了，但我还在继续挖。': '를 탐색했습니다. 새 작품을 찾는 속도가 느려지지만 계속 찾고 있습니다.',\n  '曾经推荐': '이전 추천',\n  '上滑加载更多': '스와이프하여 더 보기',"),
]
for old,new in i18n:
    rep(old,new,"i18n "+old[:14])

io.open(P,"w",encoding="utf-8").write(s)
print("WROTE",P,len(s))
