#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v1.3 漏斗：带画像用户（点名影人+题材+地区）的跨层覆盖验证。"""
import os, sys, collections
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))
import rec_engine as RE
import rec_funnel as RF
from funnel_local_test import make_ctx, brief

def main():
    ctx = make_ctx()
    profile = {
        "spoken_likes": {
            "movies": [111, 238, 155],
            "actors": [{"name": "阿尔·帕西诺", "coverage": "saturated"},
                       {"name": "罗伯特·德尼罗", "coverage": "saturated"}],
            "directors": [{"name": "马丁·斯科塞斯", "coverage": "saturated"}],
        },
        "preferred_directions": {"genres": [{"genre_id": 80, "strength": "love"},
                                            {"genre_id": 18, "strength": "love"}],
                                 "countries": ["us"]},
        "demographics": {"age_band": "35-44", "gender": "female"},
    }
    sig = RE.Signals(profile=profile, taste={"preferred_langs": ["en"]},
                     marks={"111": {"state": "want_watch"}}, feedback={}, excluded=[], lang="zh", year=2026)
    sig.uid = "test-signals"
    # 预构建池以统计各层规模
    pools = RF._build_pools(ctx, sig, {})
    print("POOL_SIZES", {k: len(v) for k, v in pools.items()})

    seen, cursor, dup = set(), None, 0
    funnel = collections.Counter()
    reasons = collections.Counter()
    for i in range(20):
        r = RF.next_page(ctx, sig, cursor=cursor, limit=10)
        items = RF.briefs(r["items"], ctx, brief, {}, "zh")
        ids = [x["id"] for x in items]
        dup += len([x for x in ids if x in seen])
        seen.update(ids)
        funnel.update(x[1] for x in r["items"])
        reasons.update(x["tag"] for x in items)
        if i < 4:
            print(f"page {i+1}: {[(x['title'], x['tag']) for x in items[:4]]}")
        cursor = r["next_cursor"]
    print("RESULT unique=%d dup=%d funnel=%s tags=%s" % (len(seen), dup, dict(funnel), dict(reasons)))
    ok = dup == 0 and len(seen) >= 190 and funnel.get("L1", 0) > 0 and funnel.get("L4", 0) > 0
    print("PASS" if ok else "FAIL")
    return 0 if ok else 1

if __name__ == "__main__":
    sys.exit(main())
