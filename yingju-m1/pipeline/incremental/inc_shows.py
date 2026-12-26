#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""电视剧 / 综艺 / 动画片增量库更新（TMDB discover/tv + trending/tv/week）。

TMDB 无 /tv/changes 接口，因此用「首播/最近播出日期窗口 + 重点区域 + 周趋势」发现
候选，与现有 works_tv.json 做 ID 差集，只输出新条目；题材/评分门槛完全复用
build_works_tv.py，避免与线上筛选口径漂移。

用法：
  python inc_shows.py                      # 近 7 天窗口
  python inc_shows.py --days 14 --pages 3  # 扩大窗口与页数
  python inc_shows.py --dry-run
"""
import argparse
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import inc_common as C
import build_works_tv as W
import tv_eligibility as E

WORKS_TV = os.path.join(C.SNAP, "works_tv.json")
ELIG_DIR = os.path.join(C.DATA, "tv_eligibility")
SETS_JSON = os.path.join(ELIG_DIR, "eligibility_sets.json")
SEASON_CACHE = os.path.join(ELIG_DIR, "seasons_cache.json")
FOCUS_COUNTRIES = ["CN", "TW", "HK", "JP", "KR", "US", "GB"]


def known_show_ids():
    """现有 works_tv.json 三频道全部 ID。"""
    d = C.jload(WORKS_TV, {})
    return {int(x.get("id") or 0) for x in (d.get("items") or []) if x.get("id")}


def discover_window(cli, kind, start, end, pages, country=None,
                    sort_by="first_air_date.desc", min_rating=6.0):
    """按日期窗口翻页抓 discover/tv；返回 results 列表。"""
    out = []
    for page in range(1, pages + 1):
        p = {
            "language": "zh-CN", "with_type": W.WITH_TYPE[kind],
            "sort_by": sort_by, "page": page,
            "vote_average.gte": min_rating,
            "vote_count.gte": W.MIN_VOTE[kind],
        }
        if sort_by.startswith("first_air_date"):
            p["first_air_date.gte"] = start
            p["first_air_date.lte"] = end
        else:
            p["last_air_date.gte"] = start
            p["last_air_date.lte"] = end
        if country:
            p["with_origin_country"] = country
        d = cli.get("/discover/tv", p)
        rows = (d or {}).get("results") or []
        out.extend(rows)
        if not rows or page >= int((d or {}).get("total_pages") or 0):
            break
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--days", type=int, default=7)
    ap.add_argument("--pages", type=int, default=2, help="每个通道/区域翻页数（20/页）")
    ap.add_argument("--east-asia-relax", action="store_true",
                    help="东亚作品取消 TMDB 评分门槛（与 build_works_tv 补充通道一致）")
    ap.add_argument("--eligibility", dest="eligibility", action="store_true", default=True,
                    help="默认开启用户 eligibility.py.txt 判定（需 eligibility_sets.json 缓存）")
    ap.add_argument("--no-eligibility", dest="eligibility", action="store_false")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    sets = C.jload(SETS_JSON, {}) if args.eligibility else {}
    season_cache = C.jload(SEASON_CACHE, {}) if args.eligibility else {}
    elig_on = bool(sets)
    min_rating = 5.8 if elig_on else 6.0
    cli = C.TMDB()
    known = known_show_ids()
    meta = W.series_meta()
    kwmap = C.jload(W.KW_CACHE, {})
    try:
        kwmap = {int(k): v for k, v in kwmap.items()}
    except Exception:
        kwmap = {}

    import datetime as dt
    end = dt.date.today()
    start = end - dt.timedelta(days=max(1, args.days))
    s, e = start.isoformat(), end.isoformat()

    works, seen = {}, set()
    raw_calls = 0
    for kind in ("series", "variety"):
        for country in [None] + FOCUS_COUNTRIES:
            for sort_by in ("first_air_date.desc", "last_air_date.desc"):
                rows = discover_window(cli, kind, s, e, args.pages, country, sort_by,
                                       min_rating=min_rating)
                raw_calls += 1
                W.collect_rows(rows, kind, works, seen, meta)
        if args.east_asia_relax:
            for country in W.EAST_ASIA:
                for page in range(1, args.pages + 1):
                    p = {"language": "zh-CN", "with_type": W.WITH_TYPE[kind],
                         "sort_by": "popularity.desc", "page": page,
                         "with_origin_country": country}
                    d = cli.get("/discover/tv", p)
                    rows = (d or {}).get("results") or []
                    W.collect_rows(rows, kind, works, seen, meta)
                    if not rows:
                        break
    # 周趋势补充：按 TMDB 原生题材粗分频道（16=动画，10764/10767=综艺，其余=剧集）
    d = cli.get("/trending/tv/week", {"language": "zh-CN"})
    for x in ((d or {}).get("results") or []):
        gs = set(x.get("genre_ids") or [])
        kind = "variety" if (gs & {10764, 10767}) else "series"
        W.collect_rows([x], kind, works, seen, meta)

    n_anime = W.split_anime(works)
    # 只保留库外新增
    fresh = {tid: m for tid, m in works.items() if tid not in known}
    print(f"候选 {len(works)}（动画拆出 {n_anime}），库外新增 {len(fresh)}", flush=True)

    # eligibility 判定：复用全量落盘的 Top50 集合与单季分缓存，避免小候选池重算失真
    elig_rejected = 0
    if elig_on and fresh:
        def peak(v):
            return float(v) if isinstance(v, (int, float)) and v > 0 else None
        shows = [
            E.TVShow(tmdb_id=int(m["id"]),
                     first_air_year=int(m.get("year")) or None,
                     vote_average=float(m.get("vote_avg") or 0),
                     vote_count=int(m.get("vote_count") or 0),
                     popularity=float(m.get("popularity") or 0),
                     origin_country=list(m.get("countries") or []),
                     max_season_rating=peak(season_cache.get(str(m["id"]))))
            for m in fresh.values()
        ]
        detail = E.compute_tv_eligibility_detail(
            shows, current_year=int(sets.get("current_year") or 2026), top_sets=sets)
        for tid, m in list(fresh.items()):
            info = detail.get(tid) or {}
            if info.get("eligible"):
                m["eligible"] = True
                m["eligibility_reason"] = info.get("reason")
            else:
                fresh.pop(tid)
                elig_rejected += 1
        print(f"eligibility 判定：通过 {len(fresh)}，拒绝 {elig_rejected}", flush=True)

    todo_kw = [tid for tid in fresh if tid not in kwmap]
    if todo_kw:
        import concurrent.futures as cf
        with cf.ThreadPoolExecutor(max_workers=12) as ex:
            futs = {ex.submit(W.fetch_keywords, cli.key, tid): tid for tid in todo_kw}
            for fut in cf.as_completed(futs):
                tid = futs[fut]
                try:
                    kwmap[tid] = fut.result()
                except Exception:
                    kwmap[tid] = []
        if not args.dry_run:
            C.atomic_json(W.KW_CACHE, kwmap)

    for tid, m in fresh.items():
        gids = W.assign_genres(m["type"], m.pop("native_genres", []), kwmap.get(tid, []))
        table = W.SHOWS[m["type"]]
        m["genre_ids"] = gids
        m["genres_cn"] = [table[g][0] for g in gids if g in table]

    out = {"series": [], "variety": [], "anime": []}
    for m in fresh.values():
        out[m["type"]].append(m)
    for k in out:
        out[k].sort(key=lambda x: -float(x.get("popularity") or 0))

    summary = {
        "window_start": s, "window_end": e,
        "windows_per_channel": raw_calls,
        "candidates": len(works), "anime_split": n_anime,
        "added_series": len(out["series"]), "added_variety": len(out["variety"]),
        "added_anime": len(out["anime"]),
        "eligibility_on": elig_on, "eligibility_rejected": elig_rejected,
        "tmdb_calls": cli.calls, "tmdb_errors": cli.errors,
    }
    if not args.dry_run:
        path = os.path.join(C.INC_DIR, "shows_%s.json" % C.today())
        C.atomic_json(path, {"date": C.today(), "source": "TMDB discover/tv + trending/tv/week",
                             "summary": summary, "items": out})
        state = C.load_state("shows")
        state["last_sync"] = e
        state["last_counts"] = summary
        C.save_state("shows", state)
        print(f"写出 {path}（{os.path.getsize(path)} B）", flush=True)
    else:
        print("DRY-RUN：未写盘", flush=True)
    print("回执:", C.receipt("inc_shows", **summary), flush=True)


if __name__ == "__main__":
    main()
