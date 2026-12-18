#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""B 方案 · TMDB 只读变更清单导出（供散人在沙箱内判定并产出增量库）

严格只读：不连接/不写 mirror.db、不更新 sync_meta、不碰线上 KV/Worker、不部署、不触发 daily-build。
仅通过服务端 CI 的 secrets.TMDB_API_KEY 调 /movie/changes 与 /person/changes，
把「窗口内变更 ID + 逐片关键字段」导出为 JSON/CSV，落到隔离目录，供下游判定。

字段口径参照：散人 Issue#3 清单规格（issuecomment-7831632397 / 7831924385 / 7831940619）
与既有增量库产物（movie_increment_20261217.db）格式。缺失一律留空/null，不虚构。

用法（CI 内）：
  python3 export_change_list.py --start 2026-12-03 --end 2026-12-18 \
      --out-dir ../data/incremental/change_list/20261203_20261218
"""
import argparse
import collections
import datetime as dt
import json
import os
import sys
import time

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
# 复用既有模块的常量/工具，避免口径漂移
import build_mirror as BM            # DOMAIN_MAP / GENRE_MAP
import daily_incremental as DI       # load_key / api_get 需 KEY；此处自建限速会话

API_BASE = "https://api.themoviedb.org/3"
RATE = 8.0                 # 每秒请求上限，留余量
MAX_SEG_DAYS = 13          # TMDB changes 单次窗口 <=14 天，留 1 天余量
MAX_MOVIES = 12000         # 与 daily_incremental 一致的上限保护
MAX_PEOPLE = 8000
TMDB_SITE = "https://www.themoviedb.org"

KEY = None
SESSION = requests.Session()
_last = [0.0]


def key_fp(key):
    """token 指纹（sha256 前12位），非明文，供核验用了有效 key。"""
    import hashlib
    return hashlib.sha256((key or "").encode()).hexdigest()[:12]


def api_get(path, params, retries=4):
    """带限速与 429 退避的 TMDB GET；只读。"""
    p = dict(params)
    p["api_key"] = KEY
    p.setdefault("language", "zh-CN")
    for attempt in range(retries):
        wait = 1.0 / RATE - (time.time() - _last[0])
        if wait > 0:
            time.sleep(wait)
        try:
            r = SESSION.get(API_BASE + path, params=p, timeout=30)
            _last[0] = time.time()
            if r.status_code == 200:
                return r.json()
            if r.status_code == 429:
                time.sleep(3 * (attempt + 1))
                continue
            if r.status_code in (404, 400):
                return None
            print(f"  HTTP {r.status_code} {path} params={params}", flush=True)
            time.sleep(1.5 * (attempt + 1))
        except requests.RequestException as e:
            print(f"  请求异常 {path}: {e}", flush=True)
            time.sleep(2 * (attempt + 1))
    return None


def split_range(start, end, max_days=MAX_SEG_DAYS):
    """把 [start,end] 切成若干 <=max_days 的闭区间段。"""
    cur = start
    segs = []
    while cur <= end:
        seg_end = min(cur + dt.timedelta(days=max_days), end)
        segs.append((cur, seg_end))
        cur = seg_end + dt.timedelta(days=1)
    return segs


def fetch_change_ids(kind, segments, cap):
    """拉 /{kind}/changes 的变更 ID 集合，合并去重。
    返回 {id: {"adult": bool, "window_end": "YYYY-MM-DD"}}。
    TMDB changes 不返回 change_type，仅给 id/adult；changed_at 用窗口末日近似并标注。"""
    out = {}
    for s, e in segments:
        page, seg_n = 1, 0
        while True:
            data = api_get(f"/{kind}/changes", {
                "start_date": s.strftime("%Y-%m-%d"),
                "end_date": e.strftime("%Y-%m-%d"),
                "page": page})
            if not data or "results" not in data:
                print(f"  {kind} 段 {s:%m-%d}~{e:%m-%d} 第{page}页获取失败，提前结束", flush=True)
                break
            for x in data["results"]:
                tid = x.get("id")
                if not tid:
                    continue
                tid = int(tid)
                if tid not in out:
                    out[tid] = {"adult": bool(x.get("adult")),
                                "window_end": e.strftime("%Y-%m-%d")}
            seg_n += len(data["results"])
            if page >= min(data.get("total_pages", 1), 500):
                break
            page += 1
        print(f"  {kind} 段 {s:%m-%d}~{e:%m-%d} 累计 {len(out)} 个唯一 ID", flush=True)
        if len(out) >= cap:
            print(f"  {kind} 达上限 {cap}，停止继续拉取", flush=True)
            break
    return dict(list(out.items())[:cap])


def domain_of(detail):
    for pc in detail.get("production_countries") or []:
        dom = BM.DOMAIN_MAP.get(pc.get("iso_3166_1"))
        if dom:
            return dom, pc.get("iso_3166_1")
    oc = detail.get("origin_country") or []
    for c in oc:
        dom = BM.DOMAIN_MAP.get(c)
        if dom:
            return dom, c
    return None, None


def genres_of(detail):
    out = []
    for g in detail.get("genres") or []:
        name = BM.GENRE_MAP.get(g.get("id")) or g.get("name")
        if name and name not in out:
            out.append(name)
    return out


def in_baseline(tid, baseline_ids):
    """该 tmdb_id 是否在基线库 -> changed；否则 added。口径在 metadata 标注。"""
    return "changed" if tid in baseline_ids else "added"


def movie_row(tid, meta, detail, baseline_ids, observed_at):
    dom, iso = domain_of(detail)
    va = detail.get("vote_average")
    vc = detail.get("vote_count")
    credits = detail.get("credits") or {}
    directors = [c.get("name") for c in credits.get("crew") or []
                 if c.get("job") == "Director" and c.get("name")][:3]
    cast = [{"name": c.get("name"), "person_id": c.get("id")}
            for c in credits.get("cast") or [] if c.get("name")][:8]
    sources = []
    if va is not None or vc is not None:
        sources.append({
            "source": "TMDB", "raw_score": va, "raw_scale": 10,
            "normalized_score": va, "vote_count": vc,
            "source_url": f"{TMDB_SITE}/movie/{tid}", "observed_at": observed_at})
    # 豆瓣/Filmarks/GCV：CI 侧无逐片可核验记录，显式标无记录，不虚构
    for src in ("豆瓣", "Filmarks", "CGV金蛋"):
        sources.append({"source": src, "raw_score": None, "raw_scale": None,
                        "normalized_score": None, "vote_count": None,
                        "source_url": None, "observed_at": None, "note": "无记录"})
    return {
        "tmdb_id": tid,
        "title_cn": detail.get("title"),
        "title_orig": detail.get("original_title"),
        "release_date": detail.get("release_date"),
        "year": int((detail.get("release_date") or "0000")[:4] or 0) or None,
        "change_type": in_baseline(tid, baseline_ids),
        "changed_at": meta.get("window_end"),
        "changed_at_note": "TMDB changes 不返回逐片变更时刻，取所在窗口末日近似",
        "origin_country": iso,
        "domain_code": dom,
        "tmdb_vote_average": va,
        "tmdb_vote_count": vc,
        "genres": genres_of(detail),
        "credits": {"directors": directors, "cast": cast},
        "runtime": detail.get("runtime"),
        "overview": (detail.get("overview") or "").strip() or None,
        "poster_path": detail.get("poster_path"),
        "sources": sources,
    }


def person_row(pid, meta, detail, observed_at):
    return {
        "person_id": pid,
        "name": detail.get("name"),
        "name_lower": (detail.get("name") or "").lower() or None,
        "role": detail.get("known_for_department"),
        "changed_at": meta.get("window_end"),
        "change_type": "changed_or_added",
        "change_type_note": "TMDB person/changes 不区分新增/变更",
        "popularity": detail.get("popularity"),
        "profile_path": detail.get("profile_path"),
        "source_url": f"{TMDB_SITE}/person/{pid}",
        "observed_at": observed_at,
    }


def load_baseline_ids(path):
    """从 bootstrap 解压的 mirror.db 读 movie 表 tmdb_id 集合（只读）。缺则空集。"""
    import sqlite3
    if not path or not os.path.isfile(path):
        return set()
    try:
        db = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
        ids = {r[0] for r in db.execute("SELECT tmdb_id FROM movie WHERE tmdb_id>0")}
        db.close()
        return ids
    except Exception as e:
        print(f"  基线库读取失败（按空集处理）: {e}", flush=True)
        return set()


def write_out(out_dir, movies, people, metadata):
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "movie_change_list.json"), "w", encoding="utf-8") as f:
        json.dump(movies, f, ensure_ascii=False, indent=2)
    with open(os.path.join(out_dir, "person_change_list.json"), "w", encoding="utf-8") as f:
        json.dump(people, f, ensure_ascii=False, indent=2)
    with open(os.path.join(out_dir, "metadata.json"), "w", encoding="utf-8") as f:
        json.dump(metadata, f, ensure_ascii=False, indent=2)
    # CSV 精简版（电影线），便于散人快速核阅
    import csv
    cols = ["tmdb_id", "title_cn", "title_orig", "release_date", "change_type",
            "changed_at", "origin_country", "domain_code", "tmdb_vote_average",
            "tmdb_vote_count", "genres", "source_url"]
    with open(os.path.join(out_dir, "movie_change_list.csv"), "w",
              encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=cols, extrasaction="ignore")
        w.writeheader()
        for m in movies:
            row = dict(m)
            row["genres"] = "/".join(m.get("genres") or [])
            row["source_url"] = f"{TMDB_SITE}/movie/{m['tmdb_id']}"
            w.writerow(row)


def main():
    global KEY
    ap = argparse.ArgumentParser()
    ap.add_argument("--start", required=True, help="窗口起 YYYY-MM-DD")
    ap.add_argument("--end", required=True, help="窗口止 YYYY-MM-DD")
    ap.add_argument("--out-dir", required=True)
    ap.add_argument("--baseline-db", default="", help="只读基线库路径（判 added/changed）")
    ap.add_argument("--max-movies", type=int, default=MAX_MOVIES)
    ap.add_argument("--max-people", type=int, default=MAX_PEOPLE)
    args = ap.parse_args()

    KEY = DI.load_key()
    start = dt.datetime.strptime(args.start, "%Y-%m-%d")
    end = dt.datetime.strptime(args.end, "%Y-%m-%d")
    observed_at = dt.datetime.utcnow().strftime("%Y-%m-%dT%H:%M:%SZ")
    segs = split_range(start, end)
    print(f"窗口 {args.start} → {args.end}，分 {len(segs)} 段："
          + ", ".join(f"{s:%m-%d}~{e:%m-%d}" for s, e in segs), flush=True)

    baseline_ids = load_baseline_ids(args.baseline_db)
    print(f"基线库 tmdb_id {len(baseline_ids)} 条（用于 added/changed 判定）", flush=True)

    print("拉取电影变更 ID …", flush=True)
    movie_ids = fetch_change_ids("movie", segs, args.max_movies)
    print(f"电影变更 ID {len(movie_ids)} 条，逐片拉详情 …", flush=True)
    movies = []
    for i, (tid, meta) in enumerate(movie_ids.items(), 1):
        detail = api_get(f"/movie/{tid}", {"append_to_response": "credits"})
        if not detail or not detail.get("id"):
            continue
        movies.append(movie_row(tid, meta, detail, baseline_ids, observed_at))
        if i % 200 == 0:
            print(f"  电影 {i}/{len(movie_ids)} 已处理", flush=True)

    print("拉取影人变更 ID …", flush=True)
    people_ids = fetch_change_ids("person", segs, args.max_people)
    print(f"影人变更 ID {len(people_ids)} 条，逐人拉详情 …", flush=True)
    people = []
    for i, (pid, meta) in enumerate(people_ids.items(), 1):
        detail = api_get(f"/person/{pid}", {})
        if not detail or not detail.get("id"):
            continue
        people.append(person_row(pid, meta, detail, observed_at))
        if i % 200 == 0:
            print(f"  影人 {i}/{len(people_ids)} 已处理", flush=True)

    metadata = {
        "generated_at_utc": observed_at,
        "window_start": args.start,
        "window_end": args.end,
        "segments": [{"start": f"{s:%Y-%m-%d}", "end": f"{e:%Y-%m-%d}"} for s, e in segs],
        "source": "TMDB /movie/changes + /person/changes（服务端 CI，secrets.TMDB_API_KEY）",
        "token_fp_sha256_12": key_fp(KEY),  # 非明文指纹
        "total_movies": len(movies),
        "total_people": len(people),
        "baseline_source": args.baseline_db or "无（change_type 全部标 added）",
        "change_type_rule": "tmdb_id 在基线库 movie 表=changed，否则=added",
        "limitations": [
            "TMDB changes 不返回逐片/逐人变更时刻，changed_at 取窗口末日近似",
            "TMDB person/changes 不区分新增/变更，change_type 标 changed_or_added",
            "豆瓣/Filmarks/GCV 无逐片可核验记录，显式标无记录，不虚构评分",
            f"受上限保护：电影<={args.max_movies}、影人<={args.max_people}；若达上限会在日志标注",
            "本清单仅供散人侧判定与产出，不代表入库许可",
        ],
        "redlines": "只读导出；未写生产库/镜像库、未更新 sync_meta、未碰 KV/Worker、未部署、未接触 key 明文",
    }
    write_out(args.out_dir, movies, people, metadata)
    print(f"完成：电影 {len(movies)}、影人 {len(people)} → {args.out_dir}", flush=True)


if __name__ == "__main__":
    main()
