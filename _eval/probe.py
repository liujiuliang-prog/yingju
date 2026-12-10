# -*- coding: utf-8 -*-
"""用 curl 做 HTTP（规避本机 urllib 代理 403），Python 只做编排与分析。"""
import json, subprocess, time, sys

API = "https://api.truegrid.cc.cd"
U = "uee26b314fb"
D = r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_eval/"

def curl(args):
    r = subprocess.run(["curl", "-s", "-m", "30"] + args, capture_output=True, text=True)
    return r.stdout

def grid(lang="zh", retries=4):
    url = f"{API}/v1/home/grid?user_id={U}&lang={lang}"
    for i in range(retries):
        out = curl([url])
        try:
            d = json.loads(out)
            if "items" in d:
                return d, i + 1
        except Exception:
            pass
        print(f"  [retry {i+1}] non-JSON response: {out[:60]!r}", file=sys.stderr)
        time.sleep(0.6)
    return None, retries

def mark(mid, state):
    body = json.dumps({"user_id": U, "movie_id": mid, "state": state, "scene": "detail"}, ensure_ascii=False)
    return curl(["-X", "POST", f"{API}/v1/marks", "-H", "Content-Type: application/json", "-d", body])

def clear_all():
    out = curl([f"{API}/v1/user/marks?user_id={U}"])
    try:
        marks = json.loads(out)
    except Exception:
        print("  marks parse failed:", out[:80], file=sys.stderr)
        return
    for m in marks:
        mid = m.get("movie_id") or m.get("mid") or m.get("id")
        if mid:
            print("  clear mark", mid, mark(mid, None))
    print("  remaining:", curl([f"{API}/v1/user/marks?user_id={U}"])[:200])

def summarize(d):
    lines = []
    for i, x in enumerate(d.get("items", []), 1):
        lines.append(f"{i:2d}. {x['title'][:14]:14s} d{x['domain']} {x['slot_key'][:4]} match={x['match']}")
    return "\n".join(lines)

def ids(d):
    return [x["id"] for x in d.get("items", [])]

def diff(a, b, label):
    ia, ib = ids(a), ids(b)
    print(f"\n--- {label} ---")
    print("消失:", [x["title"] for x in a["items"] if x["id"] not in ib])
    print("新进:", [x["title"] for x in b["items"] if x["id"] not in ia])
    moved = []
    for x in b["items"]:
        if x["id"] in ia:
            o, n = ia.index(x["id"]) + 1, ib.index(x["id"]) + 1
            if o != n:
                moved.append(f"{x['title'][:8]}:{o}->{n}")
    print("位次变化:", moved)

print("=== 0. 清理已有标记，恢复原始状态 ===")
clear_all()

print("\n=== 1. 基线（无标记）===")
base, r = grid()
print("retries:", r)
print(summarize(base))
json.dump(base, open(D + "grid_zh_before_mark.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)

like = next((x for x in base["items"] if "蓦然" in x["title"]), base["items"][4])
dis = next((x for x in base["items"] if "八恶人" in x["title"]), base["items"][6])
print(f"\n测试对象: 喜欢={like['title']}(id={like['id']}, d{like['domain']}) / 不喜欢={dis['title']}(id={dis['id']}, d{dis['domain']})")

print("\n=== 2. 标记喜欢 ===")
print(" mark:", mark(like["id"], "want_watch"))
after_like, r2 = grid()
print("retries:", r2)
if after_like:
    print(summarize(after_like))
    json.dump(after_like, open(D + "grid_zh_after_like.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)
else:
    print(" !! 喜欢后推荐持续 1102，未能取得数据")

print("\n=== 3. 再标记不喜欢 ===")
print(" mark:", mark(dis["id"], "not_watch"))
after_both, r3 = grid()
print("retries:", r3)
if after_both:
    print(summarize(after_both))
    json.dump(after_both, open(D + "grid_zh_after_both.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)
else:
    print(" !! 两者后推荐持续 1102")

if after_like and after_both:
    diff(base, after_like, "喜欢前后")
    diff(after_like, after_both, "不喜欢前后")
    diff(base, after_both, "净变化")

for name, d in [("基线", base), ("喜欢后", after_like), ("两者后", after_both)]:
    if d:
        ms = [x["match"] for x in d["items"]]
        print(f"match {name}: min={min(ms)} max={max(ms)} avg={sum(ms)/len(ms):.1f} unique={sorted(set(ms))}")

print("\n=== 4. 清理标记，恢复账号原始状态 ===")
clear_all()
