# -*- coding: utf-8 -*-
"""A/B/C 三组不同顺序的连续行为测试：验证系统是在积累偏好还是依赖最近行为。"""
import json,subprocess,time,math,collections
API="https://api.truegrid.cc.cd"; U="uee26b314fb"
D=r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_eval/"
def curl(a):return subprocess.run(["curl","-s","-m","35"]+a,capture_output=True,text=True).stdout
def grid():
    for i in range(6):
        o=curl([f"{API}/v1/home/grid?user_id={U}&lang=zh"])
        try:
            d=json.loads(o)
            if "items" in d:return d
        except Exception:pass
        time.sleep(1)
    raise RuntimeError("grid fail")
def mark(mid,st):
    b=json.dumps({"user_id":U,"movie_id":mid,"state":st,"scene":"detail"},ensure_ascii=False)
    return curl(["-X","POST",f"{API}/v1/marks","-H","Content-Type: application/json","-d",b])
def clear():
    o=curl([f"{API}/v1/user/marks?user_id={U}"])
    try:ms=json.loads(o)
    except Exception:return
    for m in ms:mark(m.get("movie_id") or m.get("mid") or m.get("id"),None)
def met(d):
    items=d["items"]
    g=collections.Counter(x for it in items for x in it["genres"][:3])
    n=sum(g.values()) or 1
    h=-sum((c/n)*math.log(c/n,2) for c in g.values())
    dom=collections.Counter(it["domain_name"] for it in items)
    # 各类卡片计数
    anime=sum(1 for it in items if "动画" in it["genres"])
    kr=sum(1 for it in items if it["domain"]==4)
    zhc=sum(1 for it in items if it["domain"] in (1,2))
    return {"H":round(h,2),"Hn":round(h/math.log(len(g),2),2) if len(g)>1 else 0,
            "regions":len(dom),"anime":anime,"kr":kr,"zh":zhc,
            "match100":sum(1 for it in items if it["match"]>=90),
            "titles":[it["title"][:8] for it in items]}

# A: 先连续同类(3日漫)再跨类(韩片、华语)
A=[("A0基线",None,None),("A1日漫1",1244492,"want_watch"),("A2日漫2",372058,"want_watch"),
   ("A3日漫3",129,"want_watch"),("A4韩片",496243,"want_watch"),("A5华语",10775,"want_watch")]
# B: 先跨类(韩片、华语)再连续同类(3日漫)
B=[("B0基线",None,None),("B1韩片",496243,"want_watch"),("B2华语",10775,"want_watch"),
   ("B3日漫1",1244492,"want_watch"),("B4日漫2",372058,"want_watch"),("B5日漫3",129,"want_watch")]
# C: 多次正向后连续负反馈+反悔
C=[("C0基线",None,None),("C1日漫1",1244492,"want_watch"),("C2日漫2",372058,"want_watch"),
   ("C3韩片",496243,"want_watch"),("C4不喜欢日漫1",1244492,"not_watch"),
   ("C5不喜欢日漫2",372058,"not_watch"),("C6反悔→喜欢日漫1",1244492,"want_watch")]

allrows={}
for name,seq in [("A",A),("B",B),("C",C)]:
    clear();time.sleep(2)
    for _ in range(5):
        g=grid()
        if all(x["match"]==50 for x in g["items"]):break
        clear();time.sleep(2)
    rows=[]
    print(f"\n===== {name} 组 =====")
    for label,mid,st in seq:
        if mid:mark(mid,st);time.sleep(1.2)
        m=met(grid());rows.append((label,m))
        print(f"{label:16s} H={m['H']:4.2f} Hn={m['Hn']:4.2f} 地域={m['regions']} 动画={m['anime']} 韩={m['kr']} 华语={m['zh']} match90+={m['match100']}")
    allrows[name]=[{"step":l,"metrics":m} for l,m in rows]
json.dump(allrows,open(D+"abc_snapshots.json","w",encoding="utf-8"),ensure_ascii=False,indent=1)
clear();print("\n标记已清理")

print("\n===== 序贯效应分析 =====")
# A 末尾(跨类后) vs B 末尾(同类后)：若系统依赖最近行为，B末尾应比A末尾更"日漫化"
a_end=allrows["A"][-1]["metrics"]; b_end=allrows["B"][-1]["metrics"]
print(f"A 末尾(先同类后跨类): 动画={a_end['anime']} 韩={a_end['kr']} 华语={a_end['zh']} H={a_end['H']}")
print(f"B 末尾(先跨类后同类): 动画={b_end['anime']} 韩={b_end['kr']} 华语={b_end['zh']} H={b_end['H']}")
# C 反悔前后
c5=allrows["C"][5]["metrics"]; c6=allrows["C"][6]["metrics"]
print(f"C 连续负反馈后: 动画={c5['anime']} H={c5['H']} → 反悔后: 动画={c6['anime']} H={c6['H']}")
