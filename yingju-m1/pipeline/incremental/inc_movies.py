#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""电影增量库更新（TMDB /movie/changes）。

与现有 works_master.json 的 movie 段 + light.json 做 ID 差集，只处理窗口内变化，
按电影库既有门槛（vote_average>=6.2 且 vote_count>=40，豆瓣对齐片豁免）产出增量条目。

用法：
  python inc_movies.py                    # 近 3 天增量
  python inc_movies.py --days 7           # 回溯 7 天
  python inc_movies.py --dry-run          # 只统计，不写增量文件
  python inc_movies.py --limit-ids 40     # 限制详情请求数（小样本自测）
"""
import argparse
import os
import sqlite3
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import inc_common as C
import inc_boxoffice_guard as G

IMG = "https://image.tmdb.org/t/p/"
DOUBAN_DB = os.path.join(C.DATA, "douban.db")
MASTER = os.path.join(C.SNAP, "works_master.json")
LIGHT = os.path.join(C.SNAP, "light.json")
TH_VA, TH_VC = 6.2, 40


def known_movie_ids():
    """现有片库已收录的电影 TMDB ID（works_master + light 并集）。"""
    ids = set()
    m = C.jload(MASTER, {})
    for x in (m.get("items") or []):
        if x.get("type") == "movie":
            try:
                ids.add(int(x.get("tmdb_id") or 0))
            except (TypeError, ValueError):
                pass
    l = C.jload(LIGHT, {})
    for x in (l.get("items") or []):
        try:
            ids.add(int(x.get("tmdb_id") or 0))
        except (TypeError, ValueError):
            pass
    ids.discard(0)
    return ids


def douban_aligned_ids():
    """豆瓣对齐片豁免 TMDB 评分门槛。"""
    if not os.path.isfile(DOUBAN_DB):
        return set()
    try:
        c = sqlite3.connect("file:" + DOUBAN_DB + "?mode=ro&immutable=1", uri=True)
        ids = {int(r[0]) for r in c.execute(
            "SELECT tmdb_id FROM douban_align WHERE tmdb_id>0 AND tier IN ('high','medium')")}
        c.close()
        return ids
    except Exception:
        return set()


def to_master_item(d, aligned=False, rescue=None):
    """把 TMDB 电影详情转成 works_master.json 的 movie 条目格式。"""
    tid = int(d.get("id") or 0)
    title = d.get("title") or d.get("original_title") or ""
    orig = d.get("original_title") or title
    rel = d.get("release_date") or ""
    va = round(float(d.get("vote_average") or 0), 1)
    vc = int(d.get("vote_count") or 0)
    gs = [g.get("name") for g in (d.get("genres") or []) if g.get("name")]
    countries = [c.get("iso_3166_1") for c in (d.get("production_countries") or []) if c.get("iso_3166_1")]
    langs = [l.get("iso_639_1") for l in (d.get("spoken_languages") or []) if l.get("iso_639_1")]
    credits = d.get("credits") or {}
    directors = [p.get("name") for p in (credits.get("crew") or [])
                 if p.get("job") == "Director" and p.get("name")][:8]
    cast = [p.get("name") for p in (credits.get("cast") or [])[:8] if p.get("name")]
    pp = d.get("poster_path")
    return {
        "id": "m%d" % tid,
        "tmdb_id": tid,
        "type": "movie",
        "title": title,
        "original_title": orig,
        "poster_url": (IMG + "w780" + pp) if pp else None,
        "year": int(rel[:4]) if rel[:4].isdigit() else 0,
        "regions": countries,
        "languages": langs,
        "genres": gs,
        "rating": va,
        "rating_source": "douban" if aligned else "tmdb",
        "duration_min": int(d.get("runtime") or 0),
        "quality": [],
        "directors": directors,
        "cast": cast,
        "added_at": C.now_iso(),
        "eligible": True,
        "threshold": 5.8 if rescue else TH_VA,
        "source": "tmdb+movie/changes+boxoffice_rescue" if rescue else "tmdb+movie/changes",
        "popularity": round(float(d.get("popularity") or 0), 2),
        "boxoffice_revenue": int(d.get("revenue") or 0),
        "imdb_id": d.get("imdb_id"),
        "imdb_rating": (rescue or {}).get("imdb_rating"),
        "rescue_reason": (rescue or {}).get("reason"),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--days", type=int, default=3, help="回溯天数（TMDB changes 单次<=14天）")
    ap.add_argument("--min-vote", type=float, default=TH_VA)
    ap.add_argument("--min-count", type=int, default=TH_VC)
    ap.add_argument("--limit-ids", type=int, default=1500,
                    help="最多拉多少条的详情（默认 1500 保护 TMDB 额度；0=不限）")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--no-boxoffice-rescue", action="store_true",
                    help="关闭年度票房 Top50 救援规则（默认开启）")
    args = ap.parse_args()

    cli = C.TMDB()
    state = C.load_state("movies")
    known = known_movie_ids()
    aligned = douban_aligned_ids()
    windows = C.date_windows(args.days)
    changed = []
    for s, e in windows:
        part = cli.changes("movie", s, e)
        print(f"  /movie/changes {s}..{e}: {len(part)} ids", flush=True)
        changed.extend(part)
    changed = list(dict.fromkeys(changed))
    new_ids = [i for i in changed if i not in known]
    unknown_total = len(new_ids)
    print(f"变更 ID {len(changed)}，其中库外新 ID {unknown_total}（已收录 {len(known)}）", flush=True)
    if args.limit_ids:
        new_ids = new_ids[:args.limit_ids]
    capped = unknown_total > len(new_ids)

    # 年度票房 Top50 救援（Top50 ∩ (TMDB[5.8,6.5] ∪ IMDb[6.5,10])）
    top50_cache = {}
    imdb_map = {} if args.no_boxoffice_rescue else G.load_imdb_ratings()
    rescued_cnt = 0

    def top50_rank(tid, year):
        """按影片发行年查票房 Top50 名次；缺年份返回 None，不臆造。"""
        if not year or year < 1980:
            return None
        for _ in range(3):
            if year in top50_cache:
                break
            rows = G.annual_top50(cli, year)
            top50_cache[year] = {r["tmdb_id"]: r["rank"] for r in rows}
            if len(top50_cache) >= 12:  # 保护 TMDB 额度
                break
        return (top50_cache.get(year) or {}).get(tid)

    items, skipped, failed = [], 0, 0
    for n, tid in enumerate(new_ids, 1):
        d = cli.get("/movie/%d" % tid, {"language": "zh-CN",
                                        "append_to_response": "credits,keywords"})
        if d is None:
            failed += 1
            continue
        va = float(d.get("vote_average") or 0)
        vc = int(d.get("vote_count") or 0)
        ok = (tid in aligned) or (va >= args.min_vote and vc >= args.min_count)
        rescue = None
        if not ok and not args.no_boxoffice_rescue:
            rel = d.get("release_date") or ""
            year = int(rel[:4]) if rel[:4].isdigit() else 0
            rank = top50_rank(tid, year)
            hit, reason, im = G.evaluate(tid, d, rank, imdb_map)
            if hit:
                ok, rescued_cnt = True, rescued_cnt + 1
                rescue = {"reason": reason, "imdb_rating": im, "rank": rank}
        if not ok:
            skipped += 1
        else:
            items.append(to_master_item(d, tid in aligned, rescue))
        if n % 100 == 0:
            print(f"  详情 {n}/{len(new_ids)}：入库 {len(items)}（票房救援 {rescued_cnt}）"
                  f" / 门槛淘汰 {skipped} / 失败 {failed}", flush=True)

    summary = {
        "window_start": windows[0][0], "window_end": windows[-1][1],
        "changed_ids": len(changed), "unknown_ids": unknown_total,
        "detail_capped": capped,
        "detail_calls": len(new_ids), "added": len(items),
        "boxoffice_rescued": rescued_cnt,
        "top50_years_cached": sorted(top50_cache),
        "imdb_ratings_loaded": len(imdb_map),
        "skipped": skipped, "failed": failed,
        "tmdb_calls": cli.calls, "tmdb_errors": cli.errors,
    }
    out = {"date": C.today(), "source": "TMDB /movie/changes", "summary": summary, "items": items}
    if not args.dry_run:
        path = os.path.join(C.INC_DIR, "movies_%s.json" % C.today())
        C.atomic_json(path, out)
        if not capped:
            state["last_sync"] = windows[-1][1]
        state["last_counts"] = summary
        C.save_state("movies", state)
        print(f"写出 {path}（{os.path.getsize(path)} B）", flush=True)
    else:
        print("DRY-RUN：未写盘", flush=True)
    print("回执:", C.receipt("inc_movies", **summary), flush=True)


if __name__ == "__main__":
    main()
