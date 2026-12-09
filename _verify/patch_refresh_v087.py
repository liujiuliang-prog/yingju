#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.7：换一批每次全新，曝光历史跨会话持久化并下推 exclude。"""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FILES = [os.path.join(ROOT, "yingju-demo", "static", "index.html"),
         os.path.join(ROOT, "yingju-demo", "static", "webapp.html")]

OLD_HELPERS = """function savePrefsLocal(p){
  try{localStorage.setItem('yj_prefs',JSON.stringify(p));}catch(e){}
}"""
NEW_HELPERS = """function savePrefsLocal(p){
  try{localStorage.setItem('yj_prefs',JSON.stringify(p));}catch(e){}
}
// v0.8.7：推荐曝光历史跨会话保留，换一批/重进主页都用真实历史参与排除。
function loadRecSeen(){
  try{const a=JSON.parse(localStorage.getItem('yj_rec_seen_v1')||'[]');
    return Array.isArray(a)?a.map(Number).filter(x=>x>0).slice(-160):[];
  }catch(e){ return []; }
}
function saveRecSeen(ids){
  try{localStorage.setItem('yj_rec_seen_v1',JSON.stringify((ids||[]).slice(-160)));}catch(e){}
}"""

OLD_EXCLUDE = """      // v0.8.1：累积所有已展示批次，保证每次「换一批」都是全新的 10 部。
      // 后端 recommend_v2 未使用 offset（已确认），只靠 exclude 生效；上限 60。
      const prev=[...(state.recShownIds||[]),...(state.lastRecIds||[])];
      const exclude=[...new Set([...marked,...prev])].slice(0,60);"""
NEW_EXCLUDE = """      // v0.8.7：换一批＝当前这批没有想看的/看过/不感兴趣，必须换成全新的。
      // 曝光历史跨会话保存，重新进入画面也排除；exclude 取最近的 160 部（后端上限 200）。
      const prev=[...(state.recSeen||[]),...(state.recShownIds||[]),...(state.lastRecIds||[])];
      const exclude=[...new Set([...marked,...prev])].filter(x=>x>0).slice(-160);"""

OLD_AFTER = """      state.lastRecIds=items.map(c=>backendWorkId(c)).filter(x=>x>0).slice(0,12);
      // 记录已展示批次（最多 60），换批时全部排除，避免后端忽略 offset 导致"点了没换"。
      state.recShownIds=[...new Set([...(state.recShownIds||[]),...state.lastRecIds])].slice(-60);"""
NEW_AFTER = """      // 与已曝光批次去交集：后端偶有缓存/并列打分导致重复时，前端兜底剔除。
      const fresh=items.filter(c=>!exclude.includes(backendWorkId(c)));
      if(items.length-fresh.length>=3){
        // 重复过多时用更大 offset 再拉一次，保证「换一批」确实换满。
        let qs2=qs.replace(/offset=\\d+/,'offset='+(offset+37));
        try{
          const d2=await api('/v1/recommend?'+qs2);
          const more=(d2?.items||[]).map(normCard).filter(c=>!markState(c)
            &&!exclude.includes(backendWorkId(c))&&!fresh.some(f=>backendWorkId(f)===backendWorkId(c)));
          fresh.push(...more.slice(0,10-fresh.length));
        }catch(e){}
      }
      items=fresh.slice(0,10);
      state.lastRecIds=items.map(c=>backendWorkId(c)).filter(x=>x>0).slice(0,12);
      // 曝光历史写本地，下次进入同一画面仍然排除（最多 160 部）。
      state.recShownIds=[...new Set([...(state.recShownIds||[]),...state.lastRecIds])].slice(-160);
      state.recSeen=[...new Set([...(state.recSeen||[]),...state.lastRecIds])].slice(-160);
      saveRecSeen(state.recSeen);"""


def patch(path):
    s = open(path, encoding="utf-8").read()
    for old, new, label in ((OLD_HELPERS, NEW_HELPERS, "helpers"),
                            (OLD_EXCLUDE, NEW_EXCLUDE, "exclude"),
                            (OLD_AFTER, NEW_AFTER, "after")):
        assert old in s, label + " missing: " + path
        s = s.replace(old, new, 1)
    s = s.replace("  prefs:loadPrefs(), // v0.8.7 账号偏好：strict|loose + hide_watched",
                  "  prefs:loadPrefs(), // v0.8.7 账号偏好：strict|loose + hide_watched\n  recSeen:loadRecSeen(), // v0.8.7 推荐曝光历史（跨会话换批去重）", 1)
    open(path, "w", encoding="utf-8", newline="").write(s)
    print("patched", path, len(s))


if __name__ == "__main__":
    for f in FILES:
        patch(f)
    # 后端 exclude 上限 60 → 200
    p = os.path.join(ROOT, "yingju-demo", "cloud", "src", "worker_entry.py")
    s = open(p, encoding="utf-8").read()
    old = "excluded = [int(x) for x in re.findall(r\"\\d+\", g(\"exclude\", \"\"))][:60]"
    assert old in s
    s = s.replace(old, old[:-5] + "[:200]", 1)
    open(p, "w", encoding="utf-8", newline="").write(s)
    print("patched backend exclude cap")
