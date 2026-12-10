#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""增量补入新地区域影片（不动现有 movie/tag 行）。

背景：mirror.db 里已有 hy4 / psych_v2 等衍生标签，整表重建会丢失。
本脚本只把 raw/ 中属于新域（拉美/东南亚/印度）且未入库的高分影片补进去，
并写入与 build_mirror.py 一致的结构层标签；已有影片与原标签一律不碰。
"""
import collections
import json
import os
import sqlite3
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from build_mirror import (DATA_DIR, RAW_DIR, DOMAIN_MAP, GENRE_MAP,  # noqa: E402
                          decade, runtime_tag, heat_tag)

NEW_DOMAINS = {7, 8, 9}


def main():
    db = sqlite3.connect(os.path.join(DATA_DIR, "mirror.db"))
    existing = {int(r[0]) for r in db.execute("SELECT tmdb_id FROM movie")}
    movies, tags = [], []
    stats = collections.Counter()

    for fn in os.listdir(RAW_DIR):
        if not fn.endswith(".json"):
            continue
        try:
            with open(os.path.join(RAW_DIR, fn), encoding="utf-8") as f:
                d = json.load(f)
        except Exception:
            stats["parse_fail"] += 1
            continue
        tid = d.get("id")
        if not tid or int(tid) in existing:
            continue
        origin = d.get("origin_country") or []
        pcs = d.get("production_countries") or []
        domain = None
        for cc in origin:
            domain = DOMAIN_MAP.get(str(cc).upper())
            if domain in NEW_DOMAINS:
                break
            domain = None
        if domain is None:
            for pc in pcs:
                domain = DOMAIN_MAP.get(str((pc or {}).get("iso_3166_1") or "").upper())
                if domain in NEW_DOMAINS:
                    break
                domain = None
        if domain is None:
            continue
        va, vc = d.get("vote_average") or 0, d.get("vote_count") or 0
        if va < 6.5 or vc < 50:
            stats["threshold_excluded"] += 1
            continue
        year = int((d.get("release_date") or "0000")[:4] or 0)
        qtier = 1 if va >= 7.0 else 0
        genres = []
        for g in d.get("genres") or []:
            name = GENRE_MAP.get(g["id"])
            if name and name not in genres:
                genres.append(name)
        movies.append((tid, tid, d.get("title"), d.get("original_title"), year or None,
                       d.get("release_date"), domain, d.get("runtime") or 0,
                       va, vc, None, None, qtier,
                       (d.get("overview") or d.get("overview_en") or "").strip(),
                       d.get("poster_path"), json.dumps(genres, ensure_ascii=False)))
        for g in genres:
            tags.append((tid, "题材", g, 1.0, "rule"))
        dec = decade(year)
        if dec:
            tags.append((tid, "年代", dec, 1.0, "rule"))
        rt = runtime_tag(d.get("runtime"))
        if rt:
            tags.append((tid, "片长", rt, 1.0, "rule"))
        tags.append((tid, "热度", heat_tag(vc), 1.0, "rule"))
        stats["domain_" + str(domain)] += 1
        existing.add(int(tid))

    if movies:
        db.executemany("""INSERT OR IGNORE INTO movie VALUES
          (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,datetime('now'))""", movies)
    if tags:
        db.executemany("INSERT OR IGNORE INTO tag VALUES (?,?,?,?,?)", tags)
    db.commit()
    print("新增影片:", len(movies), dict(stats))
    for dom, n in db.execute("SELECT domain, COUNT(*) FROM movie WHERE domain>=7 GROUP BY domain"):
        print(f"  域{dom}: {n} 部")
    db.close()


if __name__ == "__main__":
    main()
