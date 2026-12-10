# -*- coding: utf-8 -*-
"""专项：标记一部不在首页的影片为「看过」，验证标签相关的候选 match 是否变化。"""
import json, subprocess, time, sys
API="https://api.truegrid.cc.cd"; U="uee26b314fb"
D=r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_eval/"
def curl(a): return subprocess.run(["curl","-s","-m","35"]+a,capture_output=True,text=True).stdout
def grid():
    for i in range(6):
        o=curl([f"{API}/v1/home/grid?user_id={U}&lang=zh"])
        try:
            d=json.loads(o)
            if "items" in d: return d
        except Exception: pass
        time.sleep(1)
def mark(mid,st):
    b=json.dumps({"user_id":U,"movie_id":mid,"state":st,"scene":"detail"},ensure_ascii=False)
    return curl(["-X","POST",f"{API}/v1/marks","-H","Content-Type: application/json","-d",b])
def clear():
    o=curl([f"{API}/v1/user/marks?user_id={U}"])
    try: ms=json.loads(o)
    except Exception: return
    for m in ms: mark(m.get("movie_id") or m.get("mid") or m.get("id"),None)

clear(); time.sleep(2)
base=grid()
base_ids={x["id"] for x in base["items"]}
print("基线 match 分布:", {m:sum(1 for x in base['items'] if x['match']==m) for m in set(x['match'] for x in base['items'])})

# 选一部明确的日本动画(千与千寻 129)标记为 watched，它不在基线首页
TARGET=129
print(f"目标片 千与千寻(id={TARGET}) 是否在基线首页: {TARGET in base_ids}")
print("mark:",mark(TARGET,"watched")); time.sleep(1.5)
after=grid()
# 对比：同标签相关片（日本动画）的 match 是否变化
def match_of(d,mid):
    for x in d["items"]:
        if x["id"]==mid:return x["match"]
    return None
print("\n基线 vs 看过后的首页 match 变化:")
ba={x["id"]:x["match"] for x in base["items"]}; aa={x["id"]:x["match"] for x in after["items"]}
changed=[(x["title"][:10],ba.get(x["id"]),"->",x["match"]) for x in after["items"] if ba.get(x["id"])!=x["match"]]
print("  变化的卡片:",changed[:12])
print("  新进卡片:",[x["title"][:10] for x in after["items"] if x["id"] not in base_ids])
print("\n结论：若相关标签片 match 有变化，说明 watched 信号进入了画像；")
print("      若完全无变化，说明该片标签与当前首页重叠度高或信号不足以改变排序。")
clear(); print("标记已清理")
