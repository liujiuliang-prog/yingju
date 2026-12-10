#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v1.3 漏斗引擎本地回归：全库连续翻页不枯竭、不重复、跨层补位。"""
import json, os, sys, collections

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "yingju-demo", "cloud", "src")
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
sys.path.insert(0, SRC)
import rec_engine as RE
import rec_funnel as RF

def load(p):
    with open(os.path.join(SNAP, p), encoding="utf-8") as f:
        return json.load(f)

def make_ctx():
    light = load("light.json")
    tags = load("tags.json")
    graph = load("rec_graph.json")
    pools = load("pools.json")
    hot = load("hot.json")
    by_id = {m["tmdb_id"]: m for m in light["items"]}
    hot_ids = {int(x.get("tmdb_id") or 0) for x in (hot.get("groups") or {}).get("movie_hot", []) if x.get("tmdb_id")}
    return {"by_id": by_id, "graph": graph, "tags": tags, "pools": [x for b in pools.values() for x in b],
            "th": graph.get("th") or {}, "name_idx": {n: i for i, n in enumerate(graph.get("pn") or [])},
            "hot_ids": hot_ids, "seeds": (load("seed_talents.json") or {}).get("talents", {})}

def brief(m, dn, lang):
    return {"id": m["tmdb_id"], "title": m.get("title_cn") or m.get("title_orig")}

def main():
    ctx = make_ctx()
    sig = RE.Signals(profile={}, taste={}, marks={}, feedback={}, excluded=[], lang="zh", year=2026)
    sig.uid = "test-user-1"
    seen = set()
    cursor = None
    dup_total = 0
    empties = 0
    funnel_seen = collections.Counter()
    pages = 40
    for i in range(pages):
        r = RF.next_page(ctx, sig, cursor=cursor, limit=10)
        items = RF.briefs(r["items"], ctx, brief, {}, "zh")
        ids = [x["id"] for x in items]
        dups = [x for x in ids if x in seen]
        dup_total += len(dups)
        seen.update(ids)
        funnel_seen.update(x[1] for x in r["items"])
        if not items:
            empties += 1
        if i < 6 or i in (19, 39):
            print(f"page {i+1:2d}: n={len(items):2d} dup={len(dups)} funnel={dict(collections.Counter(x[1] for x in r['items']))} cursor_idx={r['meta']['cursor_index']}/{r['meta']['pool_size']} more={r['meta']['has_more']}")
        cursor = r["next_cursor"]
    print("\nRESULT pages=%d unique=%d dup=%d empty_pages=%d" % (pages, len(seen), dup_total, empties))
    print("FUNNEL_COVERAGE", dict(funnel_seen))
    ok = empties == 0 and dup_total == 0 and len(seen) >= pages * 9
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1

if __name__ == "__main__":
    sys.exit(main())
