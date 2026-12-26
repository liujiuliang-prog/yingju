#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""增量票房救援判定（2026-12-26 用户拍板口径）。

今后统计增量：
  年度 Top50 ∩ (TMDB[5.8, 6.5] ∪ IMDb[6.5, 10])
  · 年度 Top50 = /discover/movie?primary_release_year=Y&sort_by=revenue.desc
                 &vote_count.gte=100&include_adult=false&include_video=false，取前 50
  · 票房脏数据闸门：/movie/{id} 的 revenue >= 100000
  · IMDb 评分来自公开的 IMDb title.ratings.tsv.gz（缓存于 data/boxoffice/），
    缺失时明确停用 IMDb 救援分支并记录，绝不臆造分数。
"""
import gzip
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import inc_common as C

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(os.path.dirname(HERE))
BO_DIR = os.path.join(M1, "data", "boxoffice")
IMDB_RATINGS = os.path.join(BO_DIR, "title.ratings.tsv.gz")
MIN_RATING, MAX_RATING = 5.8, 6.5
IMDB_MIN, IMDB_MAX = 6.5, 10.0
MIN_VOTES, MIN_REVENUE, MAX_PAGES = 100, 100000, 5


def annual_top50(cli, year, min_votes=MIN_VOTES, max_pages=MAX_PAGES):
    """按用户算法取指定年份票房 Top50；缺年份返回空列表，不臆造。"""
    out = []
    for page in range(1, max_pages + 1):
        d = cli.get("/discover/movie", {
            "primary_release_year": year,
            "sort_by": "revenue.desc",
            "include_adult": "false",
            "include_video": "false",
            "vote_count.gte": min_votes,
            "page": page,
        })
        rows = (d or {}).get("results") or []
        if not rows:
            break
        for m in rows:
            out.append({"tmdb_id": int(m.get("id") or 0), "rank": len(out) + 1,
                        "vote_average": round(float(m.get("vote_average") or 0), 3),
                        "vote_count": int(m.get("vote_count") or 0),
                        "title": m.get("title"), "release_date": m.get("release_date")})
            if len(out) == 50:
                return out
    return out


def load_imdb_ratings(ids=None, path=IMDB_RATINGS):
    """只读本地缓存的 IMDb 官方公开评分；返回 {imdb_id: (rating, votes)}。"""
    if not os.path.isfile(path):
        return {}
    want = None
    if ids:
        want = {"tt%07d" % int(x[2:]) for x in ids if x and x.startswith("tt")}
    out = {}
    try:
        with gzip.open(path, "rt", encoding="utf-8") as f:
            next(f, None)
            for line in f:
                p = line.rstrip("\n").split("\t")
                if len(p) >= 3 and (want is None or p[0] in want):
                    try:
                        out[p[0]] = (float(p[1]), int(p[2]))
                    except ValueError:
                        pass
    except Exception:
        return {}
    return out


def evaluate(tid, detail, top50_rank, imdb_ratings=None):
    """返回 (是否救援, 救援原因, IMDb 评分或 None)。"""
    if not tid or not detail or top50_rank is None:
        return False, None, None
    revenue = int(detail.get("revenue") or 0)
    if revenue < MIN_REVENUE:
        return False, None, None
    va = float(detail.get("vote_average") or 0)
    imdb = (imdb_ratings or {}).get(detail.get("imdb_id"))
    im = imdb[0] if imdb else None
    hit_tmdb = MIN_RATING <= va <= MAX_RATING
    hit_imdb = im is not None and IMDB_MIN <= im <= IMDB_MAX
    if hit_tmdb and hit_imdb:
        return True, "Top50#%d∩TMDB[5.8,6.5]∩IMDb[6.5,10]" % top50_rank, im
    if hit_tmdb:
        return True, "Top50#%d∩TMDB[5.8,6.5]" % top50_rank, im
    if hit_imdb:
        return True, "Top50#%d∩IMDb[6.5,10]" % top50_rank, im
    return False, None, im
