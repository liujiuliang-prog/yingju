# -*- coding: utf-8 -*-
"""连续行为测试：每步标记后采集首页，观察画像收敛与多样性变化。"""
import json, subprocess, time, math, collections, sys

API = "https://api.truegrid.cc.cd"
U = "uee26b314fb"
D = r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_eval/"

def curl(args):
    r = subprocess.run(["curl", "-s", "-m", "35"] + args, capture_output=True, text=True)
    return r.stdout

def grid(retries=5):
    url = f"{API}/v1/home/grid?user_id={U}&lang=zh"
    for i in range(retries):
        out = curl([url])
        try:
            d = json.loads(out)
            if "items" in d:
                return d
        except Exception:
            pass
        print(f"    [retry {i+1}] {out[:50]!r}", file=sys.stderr)
        time.sleep(1.0)
    raise RuntimeError("grid failed after retries")

def mark(mid, state):
    body = json.dumps({"user_id": U, "movie_id": mid, "state": state, "scene": "detail"}, ensure_ascii=False)
    return curl(["-X", "POST", f"{API}/v1/marks", "-H", "Content-Type: application/json", "-d", body])

def clear_all():
    out = curl([f"{API}/v1/user/marks?user_id={U}"])
    try:
        marks = json.loads(out)
    except Exception:
        return
    for m in marks:
        mid = m.get("movie_id") or m.get("mid") or m.get("id")
        if mid:
            mark(mid, None)
    print("  cleared, remaining:", curl([f"{API}/v1/user/marks?user_id={U}"])[:120])

def metrics(d):
    items = d["items"]
    dom = collections.Counter(x["domain_name"] for x in items)
    gen = collections.Counter(g for x in items for g in x["genres"][:3])
    match = collections.Counter(x["match"] for x in items)
    slots = collections.Counter(x["slot_key"] for x in items)
    # 多样性：语区种类、类型种类、归一化类型熵
    n = sum(gen.values()) or 1
    entropy = -sum((c/n)*math.log(c/n, 2) for c in gen.values())
    max_ent = math.log(len(gen), 2) if len(gen) > 1 else 1
    return {
        "domains": len(dom), "dom_detail": dict(dom),
        "genres": len(gen), "gen_entropy": round(entropy, 2),
        "gen_top": gen.most_common(4),
        "match": dict(match), "slots": dict(slots),
        "recent_cnt": sum(1 for x in items if x["year"] >= 2020),
        "ids": [x["id"] for x in items],
        "titles": [x["title"] for x in items],
    }

def jaccard(a, b):
    # a/b 是 metrics 结果，含 ids
    sa, sb = set(a["ids"]), set(b["ids"])
    return len(sa & sb) / len(sa | sb) if sa | sb else 0

# 行为序列：(标签, 影片ID, 片名, 状态)
SEQ = [
    ("喜欢·日漫1", 1244492, "蓦然回首", "want_watch"),
    ("喜欢·日漫2", 372058,  "你的名字。", "want_watch"),
    ("喜欢·日漫3", 129,     "千与千寻", "want_watch"),
    ("喜欢·韩片",  496243,  "寄生虫", "want_watch"),
    ("不喜欢·北美", 273248,  "八恶人", "not_watch"),
    ("喜欢·华语",  10775,   "无间道", "want_watch"),
    ("看过·欧洲",  490,     "第七封印", "watched"),
    ("不喜欢·日漫", 372058,  "你的名字。", "not_watch"),  # 反悔：之前喜欢的改不喜欢
]

print("=== 0. 清理标记 ===")
clear_all()
time.sleep(2)
# 验证真正回到无画像基线：match 必须全为 50
for _ in range(5):
    _g = grid()
    _ms = [x["match"] for x in _g["items"]]
    if all(m == 50 for m in _ms):
        print("  基线确认干净 (all match=50)")
        break
    print(f"  基线仍被污染 match={set(_ms)}，再清理等待...")
    clear_all()
    time.sleep(2)
else:
    raise RuntimeError("无法回到干净基线")

print("\n=== Step 0: 基线（无标记）===")
snaps = [("基线", _g)]
time.sleep(1.5)

for i, (label, mid, name, state) in enumerate(SEQ, 1):
    print(f"\n=== Step {i}: {label} — {name} (id={mid}, {state}) ===")
    print("  mark:", mark(mid, state))
    time.sleep(1.5)
    g = grid()
    snaps.append((label + "·" + name, g))
    print(f"  collected {len(g['items'])} items")

print("\n\n########## 汇总分析 ##########")
rows = []
prev = None
for label, g in snaps:
    m = metrics(g)
    jac = jaccard(prev, m) if prev else 1.0
    rows.append((label, m, jac))
    print(f"\n--- {label} ---")
    print(f"  语区数={m['domains']} {m['dom_detail']}")
    print(f"  类型数={m['genres']} 熵={m['gen_entropy']} TOP={m['gen_top']}")
    print(f"  match={m['match']}  槽位={m['slots']}  近期片={m['recent_cnt']}/12")
    print(f"  与上一步重合度={jac:.2f}")
    print(f"  片单: {' | '.join(t[:8] for t in m['titles'])}")
    prev = m

# 保存全部快照
out = [{"step": label, "grid": g, "metrics": m, "jaccard": j} for (label, g), (_, m, j) in zip(snaps, rows)]
json.dump(out, open(D + "sequential_snapshots.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)

print("\n\n=== 趋势表 ===")
print("步骤 | 语区数 | 类型数 | 类型熵 | match档位 | 日漫相关 | 重合度")
for label, m, j in rows:
    jp_anime = sum(1 for t in m["titles"] if any(k in t for k in ["蓦然","名字","千与","龙珠","哆啦","猪头","刃牙","鬼灭","咒术","电锯","EVA","新世纪"]))
    print(f"{label[:12]:12s} | {m['domains']:2d} | {m['genres']:2d} | {m['gen_entropy']:4.2f} | {str(m['match']):18s} | {jp_anime:2d} | {j:.2f}")

print("\n=== 清理标记，恢复原始状态 ===")
clear_all()
