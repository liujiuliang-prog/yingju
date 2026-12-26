#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""电视剧 eligible 兜底误杀补录：拆分主补录包并并入本地 works_tv.json。

只取「兜底命中」条目（eligibility_reason != base>=6.5），即被 6.5 总均分
误杀但命中年度票数 Top50 / 近 2 年热度 Top50 / 东亚热度 Top50 / 单季高分
的热门剧与经典老剧；base>=6.5 的库外高分剧属采集覆盖问题，另存全集供参考，
不一次性并入。

安全边界：先备份再写入；不上传 KV、不部署、不改 liu 的实现代码。
"""
import concurrent.futures as cf
import csv
import datetime as dt
import os
import sys
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.dirname(HERE))
import inc_common as C
import build_works_tv as W

OUT_DIR = os.path.join(C.DATA, "tv_eligibility")
RESCUE_FULL = os.path.join(OUT_DIR, "tv_eligibility_rescue.json")
FB_JSON = os.path.join(OUT_DIR, "tv_eligibility_fallback_rescue.json")
FB_CSV = os.path.join(OUT_DIR, "tv_eligibility_fallback_rescue.csv")
SETS_JSON = os.path.join(OUT_DIR, "eligibility_sets.json")
WORKS_TV = os.path.join(C.SNAP, "works_tv.json")
RECEIPT = os.path.join(OUT_DIR, "tv_eligibility_merge_receipt.json")


def main():
    full = C.jload(RESCUE_FULL, {})
    items = full.get("items") or []
    fb = [dict(x) for x in items if x.get("eligibility_reason") != "base>=6.5"]
    fb.sort(key=lambda x: -float(x.get("popularity") or 0))
    print("兜底误杀补录 %d 部 / 全集 %d 部" % (len(fb), len(items)), flush=True)

    # 补抓缺失关键词，保证题材 ID 与 works_tv 口径一致
    kwmap = {}
    try:
        kwmap = {int(k): v for k, v in C.jload(W.KW_CACHE, {}).items()}
    except Exception:
        pass
    todo = [int(x["id"]) for x in fb if int(x["id"]) not in kwmap]
    if todo:
        print("补抓关键词 %d 部…" % len(todo), flush=True)
        with cf.ThreadPoolExecutor(max_workers=10) as ex:
            futs = {ex.submit(W.fetch_keywords, C.load_key(), tid): tid for tid in todo}
            for fut in cf.as_completed(futs):
                tid = futs[fut]
                try:
                    kwmap[tid] = fut.result()
                except Exception:
                    kwmap[tid] = []
        C.atomic_json(W.KW_CACHE, kwmap)
    for x in fb:
        x["source"] = "tmdb_discover_tv_eligibility_fallback"
        if not x.get("genre_ids"):
            tid = int(x["id"])
            kind = x["type"]
            gids = W.assign_genres(kind, [], kwmap.get(tid, []))
            table = W.SHOWS[kind]
            x["genre_ids"] = gids
            x["genres_cn"] = [table[g][0] for g in gids if g in table]

    C.atomic_json(FB_JSON, {
        "count": len(fb), "generated_at": C.now_iso(),
        "by_type": dict(Counter(x["type"] for x in fb)),
        "by_reason": dict(Counter(x["eligibility_reason"] for x in fb)),
        "items": fb,
    })
    cols = ["id", "type", "title_cn", "title_orig", "year", "first_air_date",
            "countries", "country_names", "langs", "vote_avg", "vote_count",
            "popularity", "eligibility_reason", "max_season_rating", "genre_ids", "genres_cn"]
    with open(FB_CSV, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=cols)
        w.writeheader()
        for x in fb:
            w.writerow({k: ("|".join(map(str, x[k])) if isinstance(x.get(k), list) else x.get(k, ""))
                        for k in cols})
    print("写出主补录包 %s (%d B) / %s" %
          (FB_JSON, os.path.getsize(FB_JSON), FB_CSV), flush=True)

    # 备份 + 合并
    wtv = C.jload(WORKS_TV, {})
    before = wtv.get("items") or []
    known = {int(x.get("id") or 0) for x in before}
    add = [x for x in fb if int(x["id"]) not in known]
    stamp = dt.datetime.now().strftime("%Y%m%d_%H%M%S")
    bdir = os.path.join(OUT_DIR, "backup_" + stamp)
    os.makedirs(bdir, exist_ok=True)
    import shutil
    shutil.copy2(WORKS_TV, os.path.join(bdir, "works_tv.json"))

    merged = list(before) + add
    wtv["items"] = merged
    meta = wtv.setdefault("meta", {})
    meta["total"] = len(merged)
    meta["eligibility_rescue"] = {
        "date": C.today(), "added": len(add),
        "rule": "user eligibility.py.txt: base>=6.5 ∪ [5.8,6.5)&vc>=50∩(yearly_vote_top50|recent_pop_top50|asia_pop_top50|season_peak>=7.0)",
        "by_type": dict(Counter(x["type"] for x in add)),
    }
    C.atomic_json(WORKS_TV, wtv)

    # 校验
    after = C.jload(WORKS_TV, {}).get("items") or []
    after_ids = [int(x.get("id") or 0) for x in after]
    dup = {k: v for k, v in Counter(after_ids).items() if v > 1}
    added_ids = {int(x["id"]) for x in add}
    checks = {
        "fallback_count": len(fb),
        "added": len(add),
        "already_in_lib": len(fb) - len(add),
        "all_fallback_in_works_tv": sum(1 for t in added_ids if t in set(after_ids)) == len(add),
        "works_tv_before": len(before),
        "works_tv_after": len(after),
        "duplicate_ids_after": sum(v - 1 for v in dup.values()),
        "duplicate_ids_new": len({t for t in added_ids if dup.get(t, 0) > 1}),
        "by_type_after": dict(Counter(x.get("type") for x in after)),
        "backup": os.path.join(bdir, "works_tv.json"),
        "works_tv_size": os.path.getsize(WORKS_TV),
    }
    # 历史重复数（备份中）
    b_items = C.jload(os.path.join(bdir, "works_tv.json"), {}).get("items") or []
    b_dup = Counter(int(x.get("id") or 0) for x in b_items)
    checks["duplicate_ids_before"] = sum(v - 1 for v in b_dup.values() if v > 1)
    checks["pass"] = (
        checks["all_fallback_in_works_tv"]
        and checks["duplicate_ids_new"] == 0
        and checks["duplicate_ids_after"] == checks["duplicate_ids_before"]
        and checks["works_tv_after"] == checks["works_tv_before"] + checks["added"]
    )
    C.atomic_json(RECEIPT, {"generated_at": C.now_iso(), "checks": checks})
    print("校验:", C.receipt("inc_tv_eligibility_merge", **checks), flush=True)
    print("JSON:", __import__("json").dumps(checks, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
