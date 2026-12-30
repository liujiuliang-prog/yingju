#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""电视剧 eligible 判定与误杀补录（用户提供 eligibility.py.txt 算法）。

采集 TMDB 候选全集 → 按 compute_tv_eligibility 判定 → 与 works_tv.json 差集
产出库外误杀补录包（字段对齐 works_tv.json）、判定明细与统计回执。

通道（全部缓存落盘，可断点续跑）：
  · yearly   : 1950–2026 每年按首播年份 vote_count.desc 前 3 页（覆盖年度 vote_count Top50）
  · recent   : 2024–2026 按 popularity.desc 前 5 页（覆盖近 2 年 popularity Top50）
  · asia     : JP/KR/CN/TW/HK 按 (年份, 国家) popularity.desc 前 3 页（覆盖东亚热度 Top50）
  · band     : 全球 [5.8, 6.5] 且 vote_count>=50 全页（兜底区间全集）
  · seasons  : 兜底区间候选的 /tv/{id}/seasons 最高单季均分（单季高分兜底）

安全边界：只读 TMDB，只写 yingju-m1/data/tv_eligibility/ 与增量目录，
不覆盖生产快照、不上传 KV、不部署、不改 liu 的实现代码。
"""
import argparse
import concurrent.futures as cf
import csv
import json
import os
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.dirname(HERE))
import inc_common as C
import build_works_tv as W
import tv_eligibility as E

OUT_DIR = os.path.join(C.DATA, "tv_eligibility")
DISCOVER_CACHE = os.path.join(OUT_DIR, "discover_cache.json")
SEASON_CACHE = os.path.join(OUT_DIR, "seasons_cache.json")
CANDIDATES = os.path.join(OUT_DIR, "tv_eligibility_candidates.json")
DETAIL = os.path.join(OUT_DIR, "tv_eligibility_detail.json")
RESCUE_JSON = os.path.join(OUT_DIR, "tv_eligibility_rescue.json")
RESCUE_CSV = os.path.join(OUT_DIR, "tv_eligibility_rescue.csv")
INLIB_JSON = os.path.join(OUT_DIR, "tv_eligibility_inlib_check.json")
RECEIPT = os.path.join(OUT_DIR, "tv_eligibility_receipt.json")
SETS_JSON = os.path.join(OUT_DIR, "eligibility_sets.json")
WORKS_TV = os.path.join(C.SNAP, "works_tv.json")
CURRENT_YEAR = 2026

_lock = threading.Lock()
_calls = [0]
_errors = [0]


def build_jobs(yearly_from=1950, yearly_to=2026, asia_from=1960,
               yearly_pages=3, asia_pages=3, recent_pages=5, variants=("series", "variety")):
    """生成 (channel, params) 采集任务列表。"""
    jobs = []
    for kind in variants:
        wt = W.WITH_TYPE[kind]
        # 1. 每年 vote_count Top50
        for y in range(yearly_from, yearly_to + 1):
            for page in range(1, yearly_pages + 1):
                jobs.append(("yearly:" + str(y), {
                    "language": "zh-CN", "with_type": wt,
                    "sort_by": "vote_count.desc", "page": page,
                    "first_air_date.gte": "%d-01-01" % y,
                    "first_air_date.lte": "%d-12-31" % y,
                }))
        # 2. 近 2 年 popularity Top50（2024-2026 合并）
        for page in range(1, recent_pages + 1):
            jobs.append(("recent", {
                "language": "zh-CN", "with_type": wt,
                "sort_by": "popularity.desc", "page": page,
                "first_air_date.gte": "%d-01-01" % (CURRENT_YEAR - 2),
            }))
        # 3. 东亚按 (年份, 国家) popularity Top50
        for country in ("JP", "KR", "CN", "TW", "HK"):
            for y in range(asia_from, CURRENT_YEAR + 1):
                npages = asia_pages if kind == "series" else 1
                for page in range(1, npages + 1):
                    jobs.append(("asia:%s:%d" % (country, y), {
                        "language": "zh-CN", "with_type": wt,
                        "sort_by": "popularity.desc", "page": page,
                        "with_origin_country": country,
                        "first_air_date.gte": "%d-01-01" % y,
                        "first_air_date.lte": "%d-12-31" % y,
                    }))
        # 4. 兜底区间全集
        p = {
            "language": "zh-CN", "with_type": wt,
            "sort_by": "vote_count.desc", "page": 1,
            "vote_average.gte": 5.8, "vote_average.lte": 6.5,
            "vote_count.gte": 50,
        }
        first = C.TMDB(rate=3.0).get("/discover/tv", p) or {}
        total_pages = min(30, int(first.get("total_pages") or 1))
        jobs.append(("band", p))
        for page in range(2, total_pages + 1):
            q = dict(p, page=page)
            jobs.append(("band", q))
    return jobs


def sig(params):
    return "&".join("%s=%s" % (k, params[k]) for k in sorted(params))


def collect_discover(jobs, cache, workers, save_every=80):
    todo = [(ch, p) for ch, p in jobs if sig(p) not in cache]
    print("discover 任务 %d，已缓存 %d，待抓 %d" % (len(jobs), len(jobs) - len(todo), len(todo)), flush=True)
    if not todo:
        return
    done = [0]

    def one(item):
        ch, p = item
        cli = C.TMDB(rate=3.0)
        d = cli.get("/discover/tv", p)
        with _lock:
            _calls[0] += cli.calls
            _errors[0] += cli.errors
        return sig(p), list((d or {}).get("results") or [])

    with cf.ThreadPoolExecutor(max_workers=workers) as ex:
        futs = [ex.submit(one, it) for it in todo]
        for fut in cf.as_completed(futs):
            try:
                key, rows = fut.result()
            except Exception as e:
                print("  ! job error", str(e)[:120], flush=True)
                continue
            with _lock:
                cache[key] = rows
                done[0] += 1
                if done[0] % save_every == 0 or done[0] == len(todo):
                    C.atomic_json(DISCOVER_CACHE, cache)
                    print("  discover %d/%d（累计 %d 条记录）" %
                          (done[0], len(todo), len(cache)), flush=True)
    C.atomic_json(DISCOVER_CACHE, cache)


def collect_seasons(ids, cache, workers, save_every=60):
    """取每个候选的最高单季均分（TMDB /tv/{id} 的 seasons 字段）。"""
    todo = [tid for tid in ids if cache.get(str(tid)) is None]
    print("seasons 任务 %d，已缓存 %d，待抓 %d" % (len(ids), len(ids) - len(todo), len(todo)), flush=True)
    if not todo:
        return
    done = [0]

    def one(tid):
        cli = C.TMDB(rate=3.0)
        d = cli.get("/tv/%d" % tid, {"language": "zh-CN"})
        with _lock:
            _calls[0] += cli.calls
            _errors[0] += cli.errors
        seasons = ((d or {}).get("seasons") or []) if isinstance(d, dict) else []
        scores = [float(s.get("vote_average") or 0) for s in seasons
                  if s.get("season_number", 0) >= 1 and (s.get("vote_average") or 0) > 0]
        return str(tid), round(max(scores), 3) if scores else "NONE"

    with cf.ThreadPoolExecutor(max_workers=workers) as ex:
        futs = [ex.submit(one, tid) for tid in todo]
        for fut in cf.as_completed(futs):
            try:
                k, v = fut.result()
            except Exception:
                continue
            with _lock:
                cache[k] = v
                done[0] += 1
                if done[0] % save_every == 0 or done[0] == len(todo):
                    C.atomic_json(SEASON_CACHE, cache)
                    print("  seasons %d/%d" % (done[0], len(todo)), flush=True)
    C.atomic_json(SEASON_CACHE, cache)


def season_peak(season_cache, tid):
    v = season_cache.get(str(tid))
    return float(v) if isinstance(v, (int, float)) and v > 0 else None


def to_show(raw, season_cache):
    tid = int(raw.get("id") or 0)
    fa = raw.get("first_air_date") or ""
    year = int(fa[:4]) if fa[:4].isdigit() else None
    return E.TVShow(
        tmdb_id=tid,
        first_air_year=year,
        vote_average=float(raw.get("vote_average") or 0),
        vote_count=int(raw.get("vote_count") or 0),
        popularity=float(raw.get("popularity") or 0),
        origin_country=[c for c in (raw.get("origin_country") or []) if c],
        max_season_rating=season_peak(season_cache, tid),
    )


def to_work_item(raw, kind, meta, kwmap):
    """按 works_tv.json 现有字段口径构造条目。"""
    tid = int(raw.get("id") or 0)
    native = [g for g in (raw.get("genre_ids") or [])]
    countries = [c for c in (raw.get("origin_country") or []) if c]
    lang = raw.get("original_language") or ""
    langs = [W.COUNTRY_LANG[c] for c in countries
             if c in W.COUNTRY_LANG and W.COUNTRY_LANG[c] != "zh"]
    if not langs and lang and lang not in ("zh", "cn"):
        langs = [lang]
    title = raw.get("name") or raw.get("original_name") or ""
    orig = raw.get("original_name") or title
    fa = raw.get("first_air_date") or ""
    sm = meta.get(tid, {})
    gids = W.assign_genres(kind, native, kwmap.get(tid, []))
    table = W.SHOWS[kind]
    return {
        "id": tid, "type": kind,
        "title_cn": title, "title_orig": orig,
        "year": int(fa[:4]) if fa[:4].isdigit() else 0,
        "first_air_date": fa,
        "countries": countries,
        "country_names": [W.COUNTRY_NAMES.get(c, c) for c in countries],
        "langs": langs,
        "vote_avg": round(float(raw.get("vote_average") or 0), 1),
        "vote_count": int(raw.get("vote_count") or 0),
        "popularity": round(float(raw.get("popularity") or 0), 2),
        "poster_path": raw.get("poster_path"),
        "seasons": int(sm.get("seasons") or 0),
        "episodes": int(sm.get("episodes") or 0),
        "score_source": "tmdb",
        "ratings": [{"source": "tmdb",
                     "score": round(float(raw.get("vote_average") or 0), 1),
                     "count": int(raw.get("vote_count") or 0)}],
        "genre_ids": gids,
        "genres_cn": [table[g][0] for g in gids if g in table],
        "lang_tags": langs,
    }


def guess_kind(raw):
    gs = set(raw.get("genre_ids") or [])
    if gs & {10764, 10767}:
        return "variety"
    return "series"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--workers", type=int, default=8)
    ap.add_argument("--yearly-from", type=int, default=1950)
    ap.add_argument("--yearly-to", type=int, default=CURRENT_YEAR)
    ap.add_argument("--asia-from", type=int, default=1960)
    ap.add_argument("--seasons-limit", type=int, default=0, help="仅调试用，限制单季分详情数")
    ap.add_argument("--no-seasons", action="store_true")
    args = ap.parse_args()

    os.makedirs(OUT_DIR, exist_ok=True)
    cache = C.jload(DISCOVER_CACHE, {})
    season_cache = C.jload(SEASON_CACHE, {})
    jobs = build_jobs(yearly_from=args.yearly_from, yearly_to=args.yearly_to,
                      asia_from=args.asia_from)
    t0 = time.time()
    collect_discover(jobs, cache, args.workers)
    print("discover 完成：%d 通道 / %d 请求 / %.1fs / TMDB %d 次 %d 错" %
          (len(jobs), len(cache), time.time() - t0, _calls[0], _errors[0]), flush=True)

    # 汇总唯一候选
    raws = {}
    for rows in cache.values():
        for x in rows:
            tid = int(x.get("id") or 0)
            if tid and (tid not in raws or float(x.get("vote_average") or 0) >
                        float(raws[tid].get("vote_average") or 0)):
                raws[tid] = x
    print("唯一候选 %d 部" % len(raws), flush=True)

    # 单季最高分：仅对兜底区间候选补查
    band_ids = [tid for tid, x in raws.items()
                if 5.8 <= float(x.get("vote_average") or 0) < 6.5
                and int(x.get("vote_count") or 0) >= 50]
    if not args.no_seasons:
        target = sorted(band_ids)[:args.seasons_limit] if args.seasons_limit else band_ids
        collect_seasons(target, season_cache, args.workers)
    print("单季分命中 %d / 兜底区间 %d" %
          (sum(1 for v in season_cache.values() if isinstance(v, (int, float)) and v > 0),
           len(band_ids)), flush=True)

    shows = [to_show(raws[tid], season_cache) for tid in sorted(raws)]
    detail = E.compute_tv_eligibility_detail(shows, current_year=CURRENT_YEAR)
    eligible_ids = {tid for tid, v in detail.items() if v["eligible"]}

    # 与现有 works_tv.json 对比
    wtv = C.jload(WORKS_TV, {})
    known = {int(x.get("id") or 0): x for x in (wtv.get("items") or []) if x.get("id")}
    outside = sorted(eligible_ids - set(known))
    inlib_band = sorted(tid for tid in known if 6.0 <= float(known[tid].get("vote_avg") or 0) < 6.5)
    inlib_fail = [tid for tid in inlib_band if tid in detail and not detail[tid]["eligible"]]

    meta = W.series_meta()
    kwmap = {}
    try:
        kwmap = {int(k): v for k, v in C.jload(W.KW_CACHE, {}).items()}
    except Exception:
        pass

    # 补录条目（带属性，动画按 16 分频道）
    from collections import Counter
    rescue_items = []
    for tid in outside:
        raw = raws[tid]
        kind = guess_kind(raw)
        item = to_work_item(raw, kind, meta, kwmap)
        if kind == "series" and 16 in set(raw.get("genre_ids") or []):
            item["type"] = "anime"
        item["eligible"] = True
        item["threshold"] = 5.8
        item["eligibility_reason"] = detail[tid]["reason"]
        item["max_season_rating"] = season_peak(season_cache, tid)
        item["boxoffice_year"] = None  # 剧集无票房口径
        item["source"] = "tmdb_discover_tv_eligibility"
        rescue_items.append(item)
    rescue_items.sort(key=lambda x: -float(x.get("popularity") or 0))

    # 落盘
    C.atomic_json(CANDIDATES, {
        "count": len(shows), "generated_at": C.now_iso(),
        "items": [{"tmdb_id": s.tmdb_id, "first_air_year": s.first_air_year,
                   "vote_average": s.vote_average, "vote_count": s.vote_count,
                   "popularity": s.popularity, "origin_country": s.origin_country,
                   "max_season_rating": s.max_season_rating}
                  for s in shows],
    })
    C.atomic_json(DETAIL, {"count": len(detail), "items": detail})
    C.atomic_json(RESCUE_JSON, {
        "count": len(rescue_items), "generated_at": C.now_iso(),
        "by_type": dict(Counter(x["type"] for x in rescue_items)),
        "by_reason": dict(Counter(x["eligibility_reason"] for x in rescue_items)),
        "items": rescue_items,
    })
    with open(RESCUE_CSV, "w", encoding="utf-8-sig", newline="") as f:
        cols = ["id", "type", "title_cn", "title_orig", "year", "first_air_date",
                "countries", "country_names", "langs", "vote_avg", "vote_count",
                "popularity", "eligibility_reason", "max_season_rating", "genre_ids", "genres_cn"]
        w = csv.DictWriter(f, fieldnames=cols)
        w.writeheader()
        for x in rescue_items:
            w.writerow({k: ("|".join(map(str, x[k])) if isinstance(x.get(k), list) else x.get(k, ""))
                        for k in cols})

    C.atomic_json(INLIB_JSON, {
        "count": len(inlib_band), "not_pass_detail": len(inlib_fail),
        "items": [{"id": tid, "title_cn": known[tid].get("title_cn"),
                   "vote_avg": known[tid].get("vote_avg"),
                   "reason": detail.get(tid, {}).get("reason", "absent_in_candidates")}
                  for tid in inlib_band],
    })

    counts = {
        "candidates": len(shows),
        "eligible_true": len(eligible_ids),
        "in_works_tv": len(known),
        "rescue_outside_lib": len(outside),
        "rescue_by_type": dict(Counter(x["type"] for x in rescue_items)),
        "rescue_by_reason": dict(Counter(x["eligibility_reason"] for x in rescue_items)),
        "inlib_band_60_65": len(inlib_band),
        "inlib_band_not_pass_detail": len(inlib_fail),
        "discover_channels": len(cache),
        "tmdb_calls_estimate": _calls[0],
        "tmdb_errors_estimate": _errors[0],
        "elapsed_sec": round(time.time() - t0, 1),
    }
    C.atomic_json(RECEIPT, {"generated_at": C.now_iso(), "counts": counts,
                            "files": {"candidates": CANDIDATES, "detail": DETAIL,
                                      "rescue_json": RESCUE_JSON, "rescue_csv": RESCUE_CSV,
                                      "inlib_check": INLIB_JSON}})
    # 落盘 top 集合快照，供 inc_shows.py 增量窗口复用（避免小候选池重算 Top50 失真）
    ys, rs, as_ = E._build_top_sets(shows, current_year=CURRENT_YEAR,
                                    yearly_top_n=50, recent_years_window=2,
                                    recent_pop_top_n=50, asia_pop_top_n=50)
    C.atomic_json(SETS_JSON, {
        "generated_at": C.now_iso(), "current_year": CURRENT_YEAR,
        "candidate_count": len(shows),
        "yearly_top_ids": sorted(ys), "recent_top_ids": sorted(rs),
        "asia_top_ids": sorted(as_),
    })

    print("回执:", C.receipt("inc_tv_eligibility", **counts), flush=True)
    print("JSON:", json.dumps(counts, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
