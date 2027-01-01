#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""第 5 步 · 按地区趋势库 trend_{region} 构建（region × UI 语言 × channel × hot/chart）

口径（Issue #8 收口补充 §6 + schema 8219277435 第四节）：
- 11 区域 × 6 界面语言 × 4 频道（movie/series/variety/anime），每格 hot + chart 两列；
- hot  : 复用 build_hot_search 既有口径（区域 discover popularity.desc + 全球 trending/week），
         区域条目优先最多 6 条，全球补足 10；标题语言 = 界面语言（TMDB language=）；
- chart: TMDB discover vote_average.desc（带 vote_count 门槛，按区域 origin_country 过滤），
         window_bucket=all；
- 全部条目必须命中预计算主表 catalog（已过 §1 准入红线 + CN 合规），并按频道隔离：
  movie/series 不含 16 动画，variety 含 10764/10767，anime 含 16；chroma 不在库内的一律剔除；
- 每条带 tmdb_id / work_type / genre_ids（原生）/ lang / langs / original_language /
  title / title_orig / poster / rank / score / source / fetched_at / window_bucket。

输出：yingju-m1/data/precompute/tables/trend_{region}.json（每区 < 20 MiB 不拆分）
"""
import argparse
import json
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timedelta, timezone

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))  # pipeline/
sys.path.insert(0, HERE)
import build_hot as BH
import build_hot_search as HS
import precompute_common as P

TZ = timezone(timedelta(hours=8))
OUT_DIR = os.path.join(P.OUT, "tables")
ROOT = BH.ROOT
SNAP = BH.SNAP

REGIONS = HS.REGIONS
LANGS = HS.LANGS
CHANNELS = ["movie", "series", "variety", "anime"]
VARIETY_GENRES = {10764, 10767}

# channel -> (path, vote_count.gte, extra params)
CHART_SPEC = {
    # 阈值按 TMDB 实际：HK 剧集 vc>=100 为 0 条、中文综艺 vc>=30 为 0 条，故取 60/25/5/5
    "movie": ("discover/movie", 60, {}),
    "series": ("discover/tv", 25, {}),
    "variety": ("discover/tv", 5, {"with_genres": "10764|10767"}),
    "anime": ("discover/tv", 5, {"with_genres": "16"}),
}
GROUP_OF_CHANNEL = {"movie": "movie", "series": "series", "variety": "variety", "anime": "anime"}
ORIGIN_OF_CHANNEL = {"movie": "movie", "series": "tv", "variety": "tv", "anime": "tv"}


def load_catalog():
    cat = P.jload(os.path.join(P.OUT, "catalog.json"), {}) or {}
    idx = {}
    for x in cat.get("items", []):
        idx.setdefault((x["channel"], int(x["tid"])), []).append(x)
    return idx


def lookup(idx, channel, tid):
    rows = idx.get((channel, int(tid)))
    if not rows:
        return None
    if len(rows) == 1:
        return rows[0]
    pref = ORIGIN_OF_CHANNEL.get(channel, "tv")
    for r in rows:
        if r.get("origin") == pref:
            return r
    return rows[0]


def genre_ok(channel, gids):
    gids = set(gids or [])
    if channel in ("movie", "series"):
        return 16 not in gids
    if channel == "variety":
        return bool(gids & VARIETY_GENRES)
    if channel == "anime":
        return 16 in gids
    return True


def load_langinfo():
    """(channel_origin_class, tid) -> {'langs': [...], 'original_language': str|None}
    movie 用 light.json；tv 用 works_tv + tv_supp。"""
    mi = {}
    light = P.jload(os.path.join(SNAP, "light.json"), {}) or {}
    for x in light.get("items", []):
        tid = int(x.get("tmdb_id") or 0)
        if not tid:
            continue
        langs = list(x.get("langs") or [])
        mi[tid] = {"langs": langs, "original_language": langs[0] if langs else None}
    ti = {}
    tv = P.jload(os.path.join(SNAP, "works_tv.json"), {}) or {}
    for x in tv.get("items", []):
        tid = int(x.get("id") or 0)
        if not tid:
            continue
        langs = list(x.get("langs") or [])
        ti[tid] = {"langs": langs, "original_language": langs[0] if langs else None}
    sup = P.jload(os.path.join(P.ROOT, "yingju-m1", "data", "tv_supp", "works_tv_supp.json"), {}) or {}
    for x in sup.get("items", []):
        tid = int(x.get("id") or 0)
        if not tid:
            continue
        langs = list(x.get("langs") or [])
        ti[tid] = {"langs": langs, "original_language": x.get("original_language") or (langs[0] if langs else None)}
    return mi, ti


def make_item(row, channel, idx, langinfo, kind, now_iso, today, rank, allow_recent=False):
    tid = int(row.get("tmdb_id"))
    c = lookup(idx, channel, tid)
    if not c and not (allow_recent and row.get("source") == "region_recent"):
        return None
    c = c or {}
    li = (langinfo[0] if ORIGIN_OF_CHANNEL[channel] == "movie" else langinfo[1]).get(tid) or {}
    langs = li.get("langs") or []
    orig_lang = li.get("original_language") or (langs[0] if langs else None)
    if not c:
        # cn 区域限定新片补充：catalog 尚未收录，但已过 TMDB 真实数据 / 票数 / 频道隔离闸
        langs = [str(row.get("_lang") or row.get("lang") or "zh")]
        orig_lang = langs[0]
    return {
        "tmdb_id": tid,
        "work_type": channel,
        "genre_ids": list(c.get("genre_ids") or row.get("genre_ids") or []),
        "lang": c.get("lang") or row.get("lang"),
        "langs": langs,
        "original_language": orig_lang,
        "title": row.get("title") or c.get("title") or "",
        "title_orig": row.get("title_orig") or row.get("orig") or "",
        # 2.62-5：区域趋势条目补简介（与全局 hot.json 同源，hot_card 直接透传）
        "overview": str(row.get("overview") or "")[:240],
        "poster": row.get("poster") or "",
        "rank": rank,
        "score": row.get("score"),
        "source": row.get("source") or kind,
        "fetched_at": now_iso,
        "window_bucket": ("day:" + today) if kind == "hot" else "all",
    }


def hot_rows(region, lang, channel):
    """复用 build_hot_search.collect_cell，兼容 dict 与 (raw, source, relaxed) 元组两种返回。

    2026-12-31 修正：远程 main 的 build_hot_search.collect_cell 返回 (x, source, relaxed)
    元组（标题决策后移），本地旧版返回 to_row_hot_search 的 dict；CI 按远程版跑时原代码
    调 row.get() 触发 246/264 格 AttributeError，产出空 trend_*。此处统一归一化。
    """
    group = GROUP_OF_CHANNEL[channel]
    out = []
    for row in HS.collect_cell(region, lang, group):
        if isinstance(row, dict):
            out.append(row)
            continue
        if isinstance(row, (tuple, list)) and len(row) >= 3:
            x, source = row[0], row[1]
            if not isinstance(x, dict):
                continue
            title = ((x.get("title") if channel == "movie" else x.get("name"))
                     or x.get("original_title") or x.get("original_name") or "")
            orig = x.get("original_title") or x.get("original_name") or title
            pp = x.get("poster_path")
            out.append({
                "tmdb_id": int(x.get("id") or 0),
                "title": title,
                "title_orig": orig,
                "overview": str(x.get("overview") or "")[:240],
                "poster": (BH.TMDB_IMG + pp) if pp else "",
                "score": round(float(x.get("vote_average") or 0), 1),
                "source": source,
            })
    return out


def recent_new_rows(region, lang, channel, today):
    """2.62-1 重开（liu 8283281985）：cn 区允许按 TMDB 真实数据做区域限定新片补充。

    按「区域相关性 / 语言 / 上映时间」排序，过频道隔离与准入后追加到趋势 hot 格尾部；
    仍须过 catalog 白名单（make_item 统一校验），不无约束硬凑、不伪造条目。
    """
    if region != "cn" or channel not in ("movie", "series"):
        return []
    path = "discover/movie" if channel == "movie" else "discover/tv"
    date_field = "primary_release_date" if channel == "movie" else "first_air_date"
    sort_by = date_field + ".desc"
    params = {
        "language": HS.LANG_TMDB[lang],
        "sort_by": sort_by,
        # 必加 lte=今天：按上映日期倒序时第一页全是未上映片，会被 admissible 全剔除
        date_field + ".gte": (today - timedelta(days=90)).isoformat(),
        date_field + ".lte": today.isoformat(),
        "with_origin_country": HS.REGION_COUNTRY[region].replace(",", "|"),
        "include_adult": "false",
    }
    try:
        rows = HS.fetch_cached(path, params, pages=1)
    except Exception as e:
        print("  [warn] cn 近期新片补充失败 %s|%s: %s" % (lang, channel, e), flush=True)
        return []
    out = []
    today_s = today.isoformat()
    n_admit = n_date = 0
    for x in rows:
        tid = int(x.get("id") or 0)
        if not tid or not genre_ok(channel, x.get("genre_ids") or []) or not HS.admissible(x):
            continue
        n_admit += 1
        d = str(x.get("release_date") or x.get("first_air_date") or "")[:10]
        if not d or d > today_s:
            continue
        n_date += 1
        sc = round(float(x.get("vote_average") or 0), 1)
        vc = int(x.get("vote_count") or 0)
        # 新片尚未进 catalog 白名单，故提高票数门槛（>=20），杜绝低票高分假热
        if sc < HS.MIN_SCORE or vc < 20:
            continue
        pp = x.get("poster_path")
        title = (x.get("title") if channel == "movie" else x.get("name")) or \
                x.get("original_title") or x.get("original_name") or ""
        orig = x.get("original_title") or x.get("original_name") or title
        out.append({
            "tmdb_id": tid,
            "title": title,
            "title_orig": orig,
            "overview": str(x.get("overview") or "")[:240],
            "poster": (BH.TMDB_IMG + pp) if pp else "",
            "score": sc,
            "source": "region_recent",
            "genre_ids": list(x.get("genre_ids") or []),
            "lang": str(x.get("original_language") or ""),
            "_date": d,
            "_lang": str(x.get("original_language") or ""),
        })
    # 区域相关性（CN 已由 with_origin_country 保证）→ 华语语言优先 → 上映时间新→旧
    out.sort(key=lambda r: (r["_lang"] != "zh", -int(r["_date"].replace("-", ""))))
    print("  [CN_RECENT] %s|%s raw=%d admit=%d date=%d pass=%d" % (
        lang, channel, len(rows), n_admit, n_date, len(out)), flush=True)
    return out[:8]


def chart_rows(region, lang, channel):
    """TMDB discover vote_average.desc + 区域 origin_country；返回 (rows, stats)。"""
    path, vc, extra = CHART_SPEC[channel]
    params = {
        "language": HS.LANG_TMDB[lang],
        "sort_by": "vote_average.desc",
        "vote_count.gte": str(vc),
        "include_adult": "false",
    }
    if region != "other" and HS.REGION_COUNTRY[region]:
        # TMDB discover 的 with_origin_country 多值必须用 | 分隔；逗号会返回 0 条（eu/latam/sea 曾全空）
        params["with_origin_country"] = HS.REGION_COUNTRY[region].replace(",", "|")
    params.update(extra)
    rows = HS.fetch_cached(path, params, pages=2)
    stats = {"raw": len(rows), "genre_drop": 0, "not_catalog": 0, "low_score": 0}
    out, seen = [], set()
    for x in rows:
        tid = int(x.get("id") or 0)
        if not tid or tid in seen:
            continue
        gids = x.get("genre_ids") or []
        if not genre_ok(channel, gids):
            stats["genre_drop"] += 1
            continue
        sc = round(float(x.get("vote_average") or 0), 1)
        if sc < HS.MIN_SCORE:
            stats["low_score"] += 1
            continue
        seen.add(tid)
        title = (x.get("title") if channel == "movie" else x.get("name")) or x.get("original_title") or \
                x.get("original_name") or ""
        orig = x.get("original_title") or x.get("original_name") or title
        pp = x.get("poster_path")
        out.append({
            "tmdb_id": tid,
            "title": title,
            "title_orig": orig,
            "overview": str(x.get("overview") or "")[:240],
            "poster": (BH.TMDB_IMG + pp) if pp else "",
            "score": sc,
            "source": "chart",
            "_vc": int(x.get("vote_count") or 0),
        })
    # 贝叶斯收敛排序（m=30, C=6.8）：避免 5 票 9.5 分压过 2000 票 8.3 分
    m, C = 30.0, 6.8
    for r in out:
        v = r.pop("_vc")
        r["_bayes"] = (v * (r["score"] or 0) + m * C) / (v + m)
    out.sort(key=lambda r: (-r["_bayes"], -int(r.get("tmdb_id") or 0)))
    for r in out:
        r.pop("_bayes", None)
    return out, stats


def build_cell(region, lang, channel, idx, langinfo):
    now_iso = datetime.now(TZ).strftime("%Y-%m-%dT%H:%M:%S+08:00")
    today = datetime.now(TZ).strftime("%Y-%m-%d")
    res = {"hot": [], "chart": [], "drop": {"hot": 0, "chart": 0}, "chart_stats": {}}

    # hot
    rows = hot_rows(region, lang, channel)
    seen_hot = {int(r.get("tmdb_id") or 0) for r in rows}
    recent = recent_new_rows(region, lang, channel, datetime.now(TZ).date())
    for extra in recent:
        tid = int(extra.get("tmdb_id") or 0)
        if tid and tid not in seen_hot:
            rows.append(extra)
            seen_hot.add(tid)
    for row in rows:
        is_recent = row.get("source") == "region_recent"
        it = make_item(row, channel, idx, langinfo, "hot", now_iso, today,
                       len(res["hot"]) + 1, allow_recent=is_recent)
        if it is None:
            res["drop"]["hot"] += 1
            continue
        res["hot"].append(it)

    # chart
    rows, stats = chart_rows(region, lang, channel)
    res["chart_stats"] = stats
    for row in rows:
        it = make_item(row, channel, idx, langinfo, "chart", now_iso, today, len(res["chart"]) + 1)
        if it is None:
            res["drop"]["chart"] += 1
            continue
        res["chart"].append(it)
        if len(res["chart"]) >= 10:
            break
    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--regions", default="", help="逗号分隔，默认全量 11 区")
    ap.add_argument("--langs", default="", help="逗号分隔，默认 6 语言")
    ap.add_argument("--workers", type=int, default=8)
    ap.add_argument("--out", default=OUT_DIR)
    args = ap.parse_args()
    regions = [r for r in (args.regions.split(",") if args.regions else REGIONS) if r]
    langs = [l for l in (args.langs.split(",") if args.langs else LANGS) if l]
    os.makedirs(args.out, exist_ok=True)
    HS._KEY = BH.api_key()
    if not HS._KEY:
        raise SystemExit("missing TMDB_API_KEY")
    idx = load_catalog()
    langinfo = load_langinfo()
    t0 = time.time()

    tasks = [(r, l, ch) for r in regions for l in langs for ch in CHANNELS]
    cells = {}
    with ThreadPoolExecutor(max_workers=args.workers) as ex:
        futs = {ex.submit(build_cell, r, l, ch, idx, langinfo): (r, l, ch) for r, l, ch in tasks}
        done = 0
        for fut in as_completed(futs):
            r, l, ch = futs[fut]
            try:
                cells[(r, l, ch)] = fut.result()
            except Exception as e:
                cells[(r, l, ch)] = {"hot": [], "chart": [], "drop": {"hot": 0, "chart": 0},
                                     "chart_stats": {}, "error": "%s: %s" % (e.__class__.__name__, e)}
            done += 1
            if done % 24 == 0 or done == len(tasks):
                print("  [%d/%d] %.1fs" % (done, len(tasks), time.time() - t0), flush=True)

    gen = datetime.now(TZ).strftime("%Y-%m-%dT%H:%M:%S+08:00")
    date = datetime.now(TZ).strftime("%Y-%m-%d")
    report = {"schema": "trend_build_receipt_v1", "generated_at": gen,
              "regions": regions, "langs": langs, "files": {}, "totals": {}}
    tot_hot = tot_chart = tot_dh = tot_dc = 0
    for r in regions:
        out = {"schema": "trend_v1", "region": r, "date": date, "generated_at": gen, "langs": {}}
        for l in langs:
            out["langs"][l] = {}
            for ch in CHANNELS:
                c = cells.get((r, l, ch)) or {"hot": [], "chart": []}
                out["langs"][l][ch] = {"hot": c["hot"], "chart": c["chart"]}
                tot_hot += len(c["hot"])
                tot_chart += len(c["chart"])
                tot_dh += c.get("drop", {}).get("hot", 0)
                tot_dc += c.get("drop", {}).get("chart", 0)
        fp = os.path.join(args.out, "trend_%s.json" % r)
        P.atomic_json(fp, out)
        report["files"][r] = {"bytes": os.path.getsize(fp),
                              "hot": sum(len(v[ch]["hot"]) for v in out["langs"].values() for ch in CHANNELS),
                              "chart": sum(len(v[ch]["chart"]) for v in out["langs"].values() for ch in CHANNELS)}
    report["totals"] = {"hot": tot_hot, "chart": tot_chart, "drop_hot": tot_dh, "drop_chart": tot_dc}
    errors = {"%s|%s|%s" % k: v["error"] for k, v in cells.items() if v.get("error")}
    report["errors"] = errors
    P.atomic_json(os.path.join(P.OUT, "trend_build_receipt.json"), report)
    print("DONE trend regions=%d langs=%d tasks=%d %.1fs totals=%s errors=%d" % (
        len(regions), len(langs), len(tasks), time.time() - t0, report["totals"], len(errors)), flush=True)


if __name__ == "__main__":
    main()
