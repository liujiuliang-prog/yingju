#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""2.62-14：从 light.json 生成电影 tmdb_id → 中文题材紧凑表（KV movie_genres）。

用途：剧集推荐跨媒介题材桥接——从用户口述喜欢的电影与 mark 正向电影提取题材，
作剧集召回的**软信号**（权重低于显式剧集题材，不写回档案、不破硬约束）。

输出：yingju-demo/cloud/snapshot/movie_genres.json
结构：{"<tmdb_id>": "剧情|爱情|犯罪", ...}
"""
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
sys.path.insert(0, os.path.join(ROOT, "yingju-m1", "pipeline", "incremental"))
import precompute_common as P


def main():
    src = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "light.json")
    dst = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "movie_genres.json")
    d = P.jload(src, {}) or {}
    out = {}
    for m in d.get("items") or []:
        tid = int(m.get("tmdb_id") or 0)
        if tid <= 0:
            continue
        gs = m.get("_gs")
        if not gs:
            try:
                gs = json.loads(m.get("genres") or "[]")
            except Exception:
                gs = []
        gs = [str(x).strip() for x in (gs or []) if str(x).strip()]
        if gs:
            out[str(tid)] = "|".join(list(dict.fromkeys(gs))[:8])
    P.atomic_json(dst, out)
    print("movie_genres: %d 部 | %.2f MB | %s" % (len(out), os.path.getsize(dst) / 1048576, dst))


if __name__ == "__main__":
    main()
