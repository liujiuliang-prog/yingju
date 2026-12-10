# -*- coding: utf-8 -*-
"""部署后回归：与旧版相同的连续行为序列，验证单次行为影响是否变温和。"""
import json, subprocess, time, math, collections, sys
API = "https://api.truegrid.cc.cd"; U = "uee26b314fb"
D = r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_eval/"

def curl(a): return subprocess.run(["curl","-s","-m","35"]+a,capture_output=True,text=True).stdout
def grid():
    for i in range(6):
        out=curl([f"{API}/v1/home/grid?user_id={U}&lang=zh"])
        try:
            d=json.loads(out)
            if "items" in d: return d
        except Exception: pass
        time.sleep(1)
    raise RuntimeError("grid failed")
def mark(mid,state):
    b=json.dumps({"user_id":U,"movie_id":mid,"state":state,"scene":"detail"},ensure_ascii=False)
    return curl(["-X","POST",f"{API}/v1/marks","-H","Content-Type: application/json","-d",b])
def clear():
    out=curl([f"{API}/v1/user/marks?user_id={U}"])
    try: ms=json.loads(out)
    except Exception: return
    for m in ms:
        mid=m.get("movie_id") or m.get("mid") or m.get("id")
        if mid: mark(mid,None)
def metrics(d):
    items=d["items"]
    gen=collections.Counter(g for x in items for g in x["genres"][:3])
    n=sum(gen.values()) or 1
    h=-sum((c/n)*math.log(c/n,2) for c in gen.values())
    hn=h/math.log(len(gen),2) if len(gen)>1 else 0
    return {"genres":len(gen),"H":round(h,2),"Hnorm":round(hn,2),
            "match":dict(collections.Counter(x["match"] for x in items)),
            "regions":len(set(x["domain_name"] for x in items)),
            "ids":[x["id"] for x in items],"titles":[x["title"] for x in items]}

clear(); time.sleep(2)
# 确认干净基线
for _ in range(5):
    g=grid()
    if all(x["match"]==50 for x in g["items"]): break
    clear(); time.sleep(2)

SEQ=[("基线",None,None),
     ("喜欢日漫1",1244492,"want_watch"),("喜欢日漫2",372058,"want_watch"),("喜欢日漫3",129,"want_watch"),
     ("喜欢韩片",496243,"want_watch"),("不喜欢北美",273248,"not_watch"),
     ("喜欢华语",10775,"want_watch"),("看过欧洲",490,"watched"),("反悔日漫",372058,"not_watch")]
rows=[]
for label,mid,state in SEQ:
    if mid:
        mark(mid,state); time.sleep(1.2)
    g=grid(); m=metrics(g); rows.append((label,m))
    print(f"{label:10s} 类型数={m['genres']:2d} H={m['H']:4.2f} Hnorm={m['Hnorm']:4.2f} match={m['match']} 地域数={m['regions']}")

print("\n=== 关键对比：喜欢华语前后（步骤5→6）===")
b=rows[5][1]; a=rows[6][1]
print(f"类型熵 H: {b['H']} → {a['H']} (旧版 3.03→2.59, 跌 0.44)")
print(f"归一化 Hnorm: {b['Hnorm']} → {a['Hnorm']}")
print(f"match=100 张数: {b['match'].get(100,0)} → {a['match'].get(100,0)} (旧版 4→10)")
json.dump([{"step":l,"metrics":m} for l,m in rows],open(D+"regression_snapshots.json","w",encoding="utf-8"),ensure_ascii=False,indent=1)
clear()
print("\n标记已清理")
