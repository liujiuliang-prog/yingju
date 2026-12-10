#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 M1 · 冷启动题库 v3：IMDb Top200 + 豆瓣 Top200。

两者都是“人人都可能看过”的公认片单，适合做口味测试。
- IMDb：imdb_top250_source.json 前 200，通过 raw/*.json 的 imdb_id 映射到 tmdb_id
- 豆瓣：douban_top250_movies.csv 前 200，通过片名+年份映射到 tmdb_id
- 六域至少 8 部，不足时用原有 SUPPLEMENT 补齐
- 只写入 coldstart_item / coldstart_pool.csv，不改动 movie/tag
"""
import csv
import json
import os
import sqlite3
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from build_coldstart_top100 import DOMAIN_NAME, MIN_PER_DOMAIN, SUPPLEMENT, build_index, find_id  # noqa: E402

DATA = os.path.join(os.path.dirname(HERE), "data")
MIRROR = os.path.join(DATA, "mirror.db")
IMDB_SRC = os.path.join(DATA, "imdb_top250_source.json")
IMDB_MAP = os.path.join(DATA, "imdb_to_tmdb.json")
DOUBAN_TOP = os.path.join(DATA, "douban_top250_movies.csv")
RAW = os.path.join(DATA, "raw")


def load_imdb_map():
    if os.path.isfile(IMDB_MAP):
        return {str(k): int(v) for k, v in json.load(open(IMDB_MAP, encoding="utf-8")).items()}
    src = json.load(open(IMDB_SRC, encoding="utf-8"))[:200]
    want = {x["imdb"].lstrip("/") for x in src}
    found = {}
    for fn in os.listdir(RAW):
        if not fn.endswith(".json"):
            continue
        try:
            d = json.load(open(os.path.join(RAW, fn), encoding="utf-8"))
        except Exception:
            continue
        iid = d.get("imdb_id")
        if iid in want:
            found[iid] = int(d["id"])
    json.dump(found, open(IMDB_MAP, "w", encoding="utf-8"), indent=0)
    return found


def main():
    db = sqlite3.connect(MIRROR)
    db.execute("PRAGMA journal_mode=WAL")
    build_index(db)

    src = json.load(open(IMDB_SRC, encoding="utf-8"))[:200]
    imdb_map = load_imdb_map()
    picked, miss = {}, []
    for row in src:
        rank = int(row.get("order") or 0)
        iid = row.get("imdb", "").lstrip("/")
        tid = imdb_map.get(iid)
        if not tid:
            miss.append((rank, iid, row.get("name")))
            continue
        if not db.execute("SELECT 1 FROM movie WHERE tmdb_id=?", (tid,)).fetchone():
            miss.append((rank, iid, row.get("name") + " (not in library)"))
            continue
        picked[tid] = {"source": f"IMDb #{rank}", "rank": rank, "douban": None}
    print(f"IMDb Top200 命中：{len(picked)}；未命中 {len(miss)}，示例 {miss[:5]}")

    rows = list(csv.DictReader(open(DOUBAN_TOP, encoding="utf-8-sig")))
    rows = [{(k.lstrip("\ufeff")): v for k, v in r.items()} for r in rows][:200]
    douban_hit = 0
    for i, r in enumerate(rows, 1):
        year = (r.get("release_date") or "")[:4]
        tid = find_id(db, r.get("title"), year)
        if not tid:
            continue
        douban_hit += 1
        if tid in picked:
            # 两个榜单都收录：标注双榜，提升“人人看过”置信度
            picked[tid]["source"] += f" + 豆瓣#{i}"
        else:
            picked[tid] = {"source": f"豆瓣#{i}", "rank": 1000 + i,
                           "douban": float(r["rating"] or 0)}
    print(f"豆瓣 Top200 命中：{douban_hit}；合并题库：{len(picked)}")

    # 六域保底
    by_domain = {}
    for tid in picked:
        row = db.execute("SELECT domain FROM movie WHERE tmdb_id=?", (tid,)).fetchone()
        if row:
            by_domain.setdefault(row[0], []).append(tid)
    for dom, names in SUPPLEMENT.items():
        if len(by_domain.get(dom, [])) >= MIN_PER_DOMAIN:
            continue
        for name in names:
            if len(by_domain.get(dom, [])) >= MIN_PER_DOMAIN:
                break
            tid = find_id(db, name, None)
            if not tid or tid in picked:
                continue
            row = db.execute("SELECT domain FROM movie WHERE tmdb_id=?", (tid,)).fetchone()
            if not row or row[0] != dom:
                continue
            picked[tid] = {"source": "AI补齐", "rank": 9999, "douban": None}
            by_domain.setdefault(dom, []).append(tid)

    db.execute("DROP TABLE IF EXISTS coldstart_item")
    db.execute("""CREATE TABLE coldstart_item (
      tmdb_id INTEGER PRIMARY KEY, batch_no INTEGER, slot TEXT,
      title TEXT, year INTEGER, domain INTEGER, genres TEXT,
      vote_avg REAL, douban_score REAL, source TEXT)""")

    order = sorted(picked.items(), key=lambda kv: kv[1]["rank"])
    per_domain, result = {}, []
    for tid, meta in order:
        m = db.execute("SELECT title_cn,year,domain,genres,vote_avg,douban_score FROM movie WHERE tmdb_id=?",
                       (tid,)).fetchone()
        if not m:
            continue
        dom = m[2]
        n = per_domain.get(dom, 0)
        per_domain[dom] = n + 1
        batch = 1 if n < 10 else 2
        result.append((tid, batch, f"域{dom}-第{batch}批", m[0], m[1], dom, m[3], m[4],
                       m[5] if m[5] is not None else meta["douban"], meta["source"]))
    db.executemany("INSERT OR REPLACE INTO coldstart_item VALUES (?,?,?,?,?,?,?,?,?,?)", result)
    db.commit()

    with open(os.path.join(DATA, "coldstart_pool.csv"), "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["批", "tmdb_id", "片名", "年份", "域", "题材", "TMDB评分", "豆瓣评分", "来源"])
        for r in result:
            w.writerow([r[1], r[0], r[3], r[4], DOMAIN_NAME.get(r[5]), r[6], r[7], r[8], r[9]])
    print("冷启动题库落库：", len(result), "部")
    for d in sorted(per_domain):
        print(f"  {DOMAIN_NAME.get(d, d)}: {per_domain[d]} 部")


if __name__ == "__main__":
    main()
