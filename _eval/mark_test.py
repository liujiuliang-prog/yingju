# -*- coding: utf-8 -*-
import json, urllib.request, urllib.parse

API = "https://api.truegrid.cc.cd"
U = "uee26b314fb"

def get(path):
    with urllib.request.urlopen(API + path, timeout=30) as r:
        return json.load(r)

def mark(mid, state):
    body = json.dumps({"user_id": U, "movie_id": mid, "state": state, "scene": "detail"}).encode()
    req = urllib.request.Request(API + "/v1/marks", data=body,
                                 headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)

def grid(lang="zh"):
    return get("/v1/home/grid?" + urllib.parse.urlencode({"user_id": U, "lang": lang}))

def summarize(d):
    out = []
    for i, x in enumerate(d.get("items", []), 1):
        out.append(f"{i:2d}. {x['title'][:14]:14s} d{x['domain']} {x['slot_key'][:4]} match={x['match']}")
    return "\n".join(out)

def ids(d):
    return [x["id"] for x in d.get("items", [])]

base = grid("zh")
open("grid_zh_before_mark.json", "w", encoding="utf-8").write(json.dumps(base, ensure_ascii=False, indent=1))
print("=== 基线（无标记）===")
print(summarize(base))
print("baseline ids:", ids(base))

# 选一部日本动画"蓦然回首"(id见基线)打喜欢，一部北美片打不喜欢
items = base["items"]
like_movie = next((x for x in items if "蓦然" in x["title"]), items[4])
dislike_movie = next((x for x in items if "八恶人" in x["title"]), items[6])
print(f"\n喜欢 -> {like_movie['title']} (id={like_movie['id']}, d{like_movie['domain']})")
print(f"不喜欢 -> {dislike_movie['title']} (id={dislike_movie['id']}, d{dislike_movie['domain']})")

mark(like_movie["id"], "want_watch")
after_like = grid("zh")
open("grid_zh_after_like.json","w",encoding="utf-8").write(json.dumps(after_like,ensure_ascii=False,indent=1))
print("\n=== 打喜欢后 ===")
print(summarize(after_like))
print("after-like ids:", ids(after_like))

mark(dislike_movie["id"], "not_watch")
after_both = grid("zh")
open("grid_zh_after_both.json","w",encoding="utf-8").write(json.dumps(after_both,ensure_ascii=False,indent=1))
print("\n=== 再打不喜欢后 ===")
print(summarize(after_both))
print("after-both ids:", ids(after_both))

# 变化分析
def diff(a, b, label):
    ia, ib = ids(a), ids(b)
    print(f"\n--- {label} ---")
    print("消失:", [x["title"] for x in a["items"] if x["id"] not in ib])
    print("新进:", [x["title"] for x in b["items"] if x["id"] not in ia])
    common = set(ia) & set(ib)
    moved = []
    for x in b["items"]:
        if x["id"] in common:
            old = ia.index(x["id"]) + 1
            new = ib.index(x["id"]) + 1
            if old != new:
                moved.append((x["title"][:10], old, new))
    print("位次变化:", moved)

diff(base, after_like, "喜欢前后")
diff(after_like, after_both, "不喜欢前后")
diff(base, after_both, "净变化")

# match 分数变化
print("\n=== match 分布对比 ===")
for name, d in [("基线",base),("喜欢后",after_like),("两者后",after_both)]:
    ms = [x["match"] for x in d["items"]]
    print(name, "min/max/avg:", min(ms), max(ms), round(sum(ms)/len(ms),1), "unique:", sorted(set(ms)))
