#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""年度票房 Top50 × 评分救援（按用户 2026-12-26 提供算法实现）。

主算法（TMDB discover）：
  1) 逐年 1980..当前年 调 /discover/movie：
     primary_release_year=Y, sort_by=revenue.desc, include_adult=false,
     include_video=false, vote_count.gte=100，翻页至凑满 50 部（最多 5 页）；
  2) 救援区间：Top50 ∩ TMDB[5.8, 6.5]（min_rating=5.8，<=6.5），
     即「被 6.5 分门槛误杀、但 >=5.8 的商业片」；
  3) 并发/串行补详情 /movie/{id}，取 revenue / budget / imdb_id，
     过滤 revenue<100000 的脏票房（单独标记，不臆造）；
  4) 今后增量规则：年度 Top50 ∩ (TMDB[5.8, 6.5] ∪ IMDb[6.5, 10])；
  5) 对照本地库（works_master / light / mirror.db）标出「库外误杀」，
     输出 works_master 格式补录包。

产物目录：yingju-m1/data/boxoffice/
"""
import argparse
import csv
import gzip
import json
import os
import sqlite3
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import inc_common as C

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(os.path.dirname(HERE))
BO_DIR = os.path.join(M1, "data", "boxoffice")
DETAIL_DIR = os.path.join(BO_DIR, "tmdb_details")
IMDB_RATINGS = os.path.join(BO_DIR, "title.ratings.tsv.gz")
IMG = "https://image.tmdb.org/t/p/"
DOMAIN_MAP = {"CN": 1, "HK": 2, "TW": 2, "JP": 3, "KR": 4, "US": 5, "CA": 5}
EUROPE = {"AL","AD","AT","BY","BE","BA","BG","HR","CZ","DK","EE","FI","FR","DE","GR","HU",
          "IS","IE","IT","LV","LI","LT","LU","MT","MD","MC","ME","NL","MK","NO","PL","PT",
          "RO","RU","SM","RS","SK","SI","ES","SE","CH","UA","GB"}
for _c in EUROPE: DOMAIN_MAP.setdefault(_c, 6)
LATAM = {"MX","BR","AR","CL","CO","PE","VE","EC","BO","PY","UY","CU","DO","HT",
         "GT","HN","SV","NI","CR","PA","PR","BZ"}
SEA = {"TH","VN","ID","MY","SG","PH","MM","KH","LA","BN","TL"}
for _c in LATAM: DOMAIN_MAP.setdefault(_c, 7)
for _c in SEA: DOMAIN_MAP.setdefault(_c, 8)
DOMAIN_MAP.setdefault("IN", 9)
GENRE_MAP = {28:"动作", 12:"冒险", 16:"动画", 35:"喜剧", 80:"犯罪", 99:"纪录片", 18:"剧情",
             10751:"家庭", 14:"奇幻", 36:"历史", 27:"恐怖", 10402:"音乐歌舞",
             9648:"悬疑惊悚", 53:"悬疑惊悚", 10749:"爱情", 878:"科幻", 10752:"战争",
             10770:"剧情", 37:"剧情"}

os.makedirs(BO_DIR, exist_ok=True)
os.makedirs(DETAIL_DIR, exist_ok=True)


def fetch_top50(cli, year, min_rating=5.8, min_votes=100, max_pages=5):
    """用户算法：按 revenue.desc 取年度前 50 部有效电影。"""
    valid = []
    for page in range(1, max_pages + 1):
        d = cli.get("/discover/movie", {
            "primary_release_year": year,
            "sort_by": "revenue.desc",
            "include_adult": "false",
            "include_video": "false",
            "vote_count.gte": min_votes,
            "page": page,
        })
        results = (d or {}).get("results") or []
        if not results:
            break
        for m in results:
            valid.append({
                "year": year,
                "rank": len(valid) + 1,
                "tmdb_id": int(m.get("id") or 0),
                "title": m.get("title"),
                "original_title": m.get("original_title"),
                "release_date": m.get("release_date"),
                "vote_average": round(float(m.get("vote_average") or 0), 3),
                "vote_count": int(m.get("vote_count") or 0),
                "original_language": m.get("original_language"),
                "popularity": m.get("popularity"),
                "poster_path": m.get("poster_path"),
            })
            if len(valid) == 50:
                break
        if len(valid) >= 50:
            break
    rescued = [dict(m, _rescued=True) for m in valid if min_rating <= m["vote_average"] <= 6.5]
    return valid, rescued


def get_detail(cli, tid):
    """详情缓存，含 revenue/budget/imdb_id/credits 等。"""
    p = os.path.join(DETAIL_DIR, "%d.json" % tid)
    if os.path.isfile(p):
        d = C.jload(p, {})
        if d.get("id") == tid:
            return d
    d = cli.get("/movie/%d" % tid, {"language": "zh-CN",
                                    "append_to_response": "credits,keywords,external_ids"})
    if d and d.get("id") == tid:
        C.atomic_json(p, d)
    return d


def load_imdb_ratings(ids):
    if not os.path.isfile(IMDB_RATINGS):
        import requests
        print("下载 IMDb title.ratings.tsv.gz ...", flush=True)
        r = requests.get("https://datasets.imdbws.com/title.ratings.tsv.gz", timeout=60)
        r.raise_for_status()
        with open(IMDB_RATINGS, "wb") as f:
            f.write(r.content)
        print("  %d B" % len(r.content), flush=True)
    want = {"tt%07d" % int(x[2:]) for x in ids if x and x.startswith("tt")}
    out = {}
    with gzip.open(IMDB_RATINGS, "rt", encoding="utf-8") as f:
        next(f, None)
        for line in f:
            p = line.rstrip("\n").split("\t")
            if len(p) >= 3 and p[0] in want:
                try:
                    out[p[0]] = (float(p[1]), int(p[2]))
                except ValueError:
                    pass
    return out


def domain_of(d):
    for cc in (d.get("origin_country") or []):
        if cc in DOMAIN_MAP:
            return DOMAIN_MAP[cc]
    for pc in (d.get("production_countries") or []):
        cc = pc.get("iso_3166_1")
        if cc in DOMAIN_MAP:
            return DOMAIN_MAP[cc]
    return None


def to_item(d, r, reason):
    tid = int(d.get("id") or r["tmdb_id"])
    credits = d.get("credits") or {}
    va = round(float(d.get("vote_average") or 0), 3)
    vc = int(d.get("vote_count") or 0)
    pp = d.get("poster_path")
    genres = []
    for g in (d.get("genres") or []):
        nm = GENRE_MAP.get(g.get("id"))
        if nm and nm not in genres:
            genres.append(nm)
    return {
        "id": "m%d" % tid,
        "tmdb_id": tid,
        "type": "movie",
        "title": d.get("title") or r.get("title"),
        "original_title": d.get("original_title") or r.get("original_title"),
        "poster_url": (IMG + "w780" + pp) if pp else None,
        "year": int((d.get("release_date") or r.get("release_date") or str(r["year"]))[:4] or r["year"]),
        "release_date": d.get("release_date") or r.get("release_date"),
        "regions": [c.get("iso_3166_1") for c in (d.get("production_countries") or []) if c.get("iso_3166_1")],
        "languages": [l.get("iso_639_1") for l in (d.get("spoken_languages") or []) if l.get("iso_639_1")],
        "genres": genres,
        "rating": va,
        "rating_source": "tmdb",
        "vote_count": vc,
        "imdb_id": d.get("imdb_id"),
        "imdb_rating": r.get("imdb_rating"),
        "imdb_votes": r.get("imdb_votes"),
        "duration_min": int(d.get("runtime") or 0),
        "overview": (d.get("overview") or "").strip(),
        "quality": [],
        "directors": [p.get("name") for p in (credits.get("crew") or [])
                      if p.get("job") == "Director" and p.get("name")][:8],
        "cast": [p.get("name") for p in (credits.get("cast") or [])[:8] if p.get("name")],
        "domain": domain_of(d),
        "boxoffice_year": r["year"],
        "boxoffice_rank": r["rank"],
        "boxoffice_revenue": d.get("revenue") or 0,
        "budget": d.get("budget") or 0,
        "rescue_reason": reason,
        "added_at": C.now_iso(),
        "eligible": True,
        "threshold": 5.8,
        "source": "tmdb_discover_top50_rescue",
    }


def write_set(items, stem):
    jp = os.path.join(BO_DIR, stem + ".json")
    cp = os.path.join(BO_DIR, stem + ".csv")
    C.atomic_json(jp, {"date": C.today(), "source": "TMDB discover revenue.desc + IMDb",
                       "count": len(items), "items": items})
    fcols = ["tmdb_id", "title", "original_title", "boxoffice_year", "boxoffice_rank",
             "boxoffice_revenue", "budget", "year", "rating", "vote_count", "imdb_id",
             "imdb_rating", "imdb_votes", "genres", "regions", "languages",
             "directors", "cast", "poster_url", "domain", "rescue_reason"]
    with open(cp, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(fcols)
        for x in items:
            w.writerow([("|".join(x[k]) if isinstance(x.get(k), list) else x.get(k)) for k in fcols])
    return jp, cp


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--from", dest="y0", type=int, default=1980)
    ap.add_argument("--to", dest="y1", type=int, default=2026)
    ap.add_argument("--min-rating", type=float, default=5.8)
    ap.add_argument("--min-votes", type=int, default=100)
    ap.add_argument("--min-revenue", type=int, default=100000)
    ap.add_argument("--no-details", action="store_true", help="只跑 discover 与救援统计")
    args = ap.parse_args()

    cli = C.TMDB(rate=8.0)
    years, all_rows = {}, []
    for y in range(args.y0, args.y1 + 1):
        top50, rescued = fetch_top50(cli, y, args.min_rating, args.min_votes)
        years[str(y)] = {"top50": top50, "rescued": rescued}
        all_rows.extend(top50)
        print("  %d: Top %d，捞回 [%.1f,6.5] %d 部" % (y, len(top50), args.min_rating, len(rescued)), flush=True)
    discover_file = os.path.join(BO_DIR, "tmdb_discover_top50_%d_%d.json" % (args.y0, args.y1))
    C.atomic_json(discover_file, {"source": "TMDB /discover/movie sort_by=revenue.desc",
                                  "min_votes": args.min_votes, "years": years})
    print("写出 %s (%d B)" % (discover_file, os.path.getsize(discover_file)), flush=True)

    if args.no_details:
        print("已按 --no-details 停止", flush=True)
        return

    tids = sorted({r["tmdb_id"] for r in all_rows if r["tmdb_id"]})
    print("唯一 TMDB ID %d，拉详情补全 revenue/budget/imdb_id..." % len(tids), flush=True)
    details = {}
    for n, tid in enumerate(tids, 1):
        d = get_detail(cli, tid)
        if d:
            details[tid] = d
        if n % 100 == 0:
            print("  详情 %d/%d，成功 %d，errors %d" % (n, len(tids), len(details), cli.errors), flush=True)
    print("详情完成 %d/%d" % (len(details), len(tids)), flush=True)

    imdb_ids = {d.get("imdb_id") for d in details.values() if d.get("imdb_id")}
    imdb = load_imdb_ratings(imdb_ids)
    print("IMDb 评分命中 %d/%d" % (len(imdb), len(imdb_ids)), flush=True)

    # 库 ID 集合
    wm = C.jload(os.path.join(C.SNAP, "works_master.json"), {})
    wm_map = {int(x.get("tmdb_id") or 0): x for x in (wm.get("items") or []) if x.get("tmdb_id")}
    light = C.jload(os.path.join(C.SNAP, "light.json"), {})
    light_ids = {int(x.get("tmdb_id") or 0) for x in (light.get("items") or []) if x.get("tmdb_id")}
    db = os.path.join(M1, "data", "mirror.db")
    c = sqlite3.connect("file:" + db + "?mode=ro&immutable=1", uri=True)
    mirror_ids = {int(r[0]) for r in c.execute("SELECT tmdb_id FROM movie")}
    c.close()
    lib_ids = set(wm_map) | light_ids | mirror_ids

    # 标注
    for r in all_rows:
        tid = r["tmdb_id"]
        d = details.get(tid) or {}
        im = imdb.get(d.get("imdb_id"))
        r["revenue"] = int(d.get("revenue") or 0)
        r["budget"] = int(d.get("budget") or 0)
        r["imdb_id"] = d.get("imdb_id")
        r["imdb_rating"] = im[0] if im else None
        r["imdb_votes"] = im[1] if im else None
        r["clean_revenue"] = r["revenue"] >= args.min_revenue
        r["in_library"] = tid in lib_ids
        r["works_master_eligible"] = bool(wm_map[tid].get("eligible")) if tid in wm_map else None
        r["hit_58_65"] = args.min_rating <= r["vote_average"] <= 6.5
        r["hit_imdb_65_10"] = bool(r["imdb_rating"] is not None and 6.5 <= r["imdb_rating"] <= 10.0)
        r["hit_incremental"] = r["hit_58_65"] or r["hit_imdb_65_10"]

    map_file = os.path.join(BO_DIR, "tmdb_top50_annotated_%d_%d.json" % (args.y0, args.y1))
    C.atomic_json(map_file, {"date": C.today(), "rows": all_rows})
    ann_csv = os.path.join(BO_DIR, "tmdb_top50_annotated_%d_%d.csv" % (args.y0, args.y1))
    cols = ["year", "rank", "tmdb_id", "title", "original_title", "release_date", "vote_average",
            "vote_count", "revenue", "clean_revenue", "imdb_id", "imdb_rating", "imdb_votes",
            "in_library", "works_master_eligible", "hit_58_65", "hit_imdb_65_10", "hit_incremental"]
    with open(ann_csv, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(cols)
        for r in all_rows:
            w.writerow([r.get(k) for k in cols])

    # 按 ID 去重，取最高票房那一年
    by_id = {}
    for r in sorted(all_rows, key=lambda x: (-x["revenue"], x["year"], x["rank"])):
        by_id.setdefault(r["tmdb_id"], r)

    def collect(pred, reason, require_clean=True):
        out = []
        for tid, r in by_id.items():
            if r["in_library"] or not pred(r):
                continue
            if require_clean and not r["clean_revenue"]:
                continue
            d = details.get(tid)
            if not d:
                continue
            out.append(to_item(d, r, reason))
        return sorted(out, key=lambda x: (-x["boxoffice_revenue"], x["boxoffice_year"]))

    rescue_core = collect(lambda r: r["hit_58_65"], "TMDB Top50∩[5.8,6.5]")
    rescue_imdb = collect(lambda r: r["hit_imdb_65_10"] and not r["hit_58_65"],
                          "TMDB Top50∩IMDb[6.5,10]")
    rescue_inc = collect(lambda r: r["hit_incremental"], "TMDB Top50∩([5.8,6.5]∪IMDb[6.5,10])")
    # 已在库但被 eligible=False 判为烂片的
    inlib_misjudged = []
    for tid, r in by_id.items():
        if r["in_library"] and r["works_master_eligible"] is False and r["hit_58_65"] and r["clean_revenue"]:
            d = details.get(tid)
            if d:
                inlib_misjudged.append(to_item(d, r, "已在库但eligible=False，TMDB Top50∩[5.8,6.5]"))
    inlib_misjudged.sort(key=lambda x: (-x["boxoffice_revenue"], x["boxoffice_year"]))

    paths = {}
    for name, items in [("tmdb_boxoffice_rescue_core", rescue_core),
                        ("tmdb_boxoffice_rescue_imdb", rescue_imdb),
                        ("tmdb_boxoffice_rescue_incremental", rescue_inc),
                        ("tmdb_boxoffice_inlib_misjudged", inlib_misjudged)]:
        paths[name] = write_set(items, name)

    report = {
        "date": C.today(),
        "algorithm": "用户参考算法：/discover/movie sort_by=revenue.desc, primary_release_year=Y, "
                     "vote_count.gte=100, 最多5页取前50；救援 Top50∩TMDB[5.8,6.5]",
        "incremental_formula": "年度Top50 ∩ (TMDB[5.8,6.5] ∪ IMDb[6.5,10])",
        "range": [args.y0, args.y1],
        "min_votes": args.min_votes, "min_revenue": args.min_revenue,
        "top50_rows": len(all_rows),
        "years_with_50": sum(1 for y in years.values() if len(y["top50"]) == 50),
        "years_under_50": [y for y, v in years.items() if len(v["top50"]) < 50],
        "unique_tmdb_ids": len(by_id),
        "counts": {
            "rescue_core_58_65_outside_lib": len(rescue_core),
            "rescue_imdb_65_10_only_outside_lib": len(rescue_imdb),
            "rescue_incremental_rule_outside_lib": len(rescue_inc),
            "inlib_but_eligible_false_and_hit_58_65": len(inlib_misjudged),
            "top50_in_library_rows": sum(1 for r in all_rows if r["in_library"]),
            "top50_dirty_revenue_rows": sum(1 for r in all_rows if not r["clean_revenue"]),
            "top50_hit_58_65_rows": sum(1 for r in all_rows if r["hit_58_65"]),
            "top50_hit_58_65_outside_lib": sum(1 for r in all_rows if r["hit_58_65"] and not r["in_library"]),
        },
        "files": {k: {"json": {"path": v[0], "bytes": os.path.getsize(v[0])},
                      "csv": {"path": v[1], "bytes": os.path.getsize(v[1])}} for k, v in paths.items()},
        "annotated": {"json": {"path": map_file, "bytes": os.path.getsize(map_file)},
                      "csv": {"path": ann_csv, "bytes": os.path.getsize(ann_csv)}},
        "tmdb_calls": cli.calls, "tmdb_errors": cli.errors,
    }
    rp = os.path.join(BO_DIR, "tmdb_boxoffice_rescue_report.json")
    C.atomic_json(rp, report)
    print(json.dumps(report["counts"], ensure_ascii=False, indent=2), flush=True)
    print("报告:", rp, os.path.getsize(rp), "B", flush=True)


if __name__ == "__main__":
    main()
