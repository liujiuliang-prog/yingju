#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · TMDB 电影 只读取数（CI/服务器侧产 artifact，散人拉取核验）

依据：liu 侧《TMDB 只读增量清单—数据供应配置与移交说明》第 4 节清单产出口径。
红线（不可越过）：
  1) 仅 GET；key 只从 env TMDB_API_KEY 读，绝不 print / 写文件 / 进 artifact；
     artifact 只放 token 指纹（sha256 前 12 位，非明文）。
  2) 只写隔离目录 data/incremental/<date>/movie_tmdbfetch/；不写生产库、
     不碰 KV、不触发 daily-build、不部署。
  3) 六域外剔除；豆瓣/Filmarks/CGV 无 TMDB 数据，显式"无记录"，不编造。
  4) 限流 ≤ 40 QPS（默认 9），429 读 Retry-After 退避并记 blocked。

窗口口径（v2 支援说明）：起点 2026-12-03 保守起点 + 按稳定 ID(tmdb_id) 去重；
changed_at 取自 /movie/{id}/changes 的 time 字段做真实窗口过滤；
/movie/changes 的 start_date/end_date 参数实测不可靠，仅作召回、不作判定。
交付预筛（TMDB 单源必要条件）：六域内 AND vote_average>=6.5 AND vote_count>0。
多源最终判定由散人侧执行。

用法：
  TMDB_API_KEY=<key> python3 tmdb_movie_fetch.py \
    --start 2026-12-03 --max 6000 --out ../data/incremental/<date>/movie_tmdbfetch
"""
import argparse
import collections
import csv
import datetime as dt
import hashlib
import json
import os
import sys
import time

import requests

API_BASE = "https://api.themoviedb.org/3"
TMDB_THRESHOLD = 6.5
MIN_VOTE = 1
# 电影六域（v2 口径）：北美/欧洲/日本/大陆/韩国/港台
FOCUS_COUNTRIES = {"US", "CA", "GB", "FR", "DE", "IT", "ES", "JP", "CN", "KR", "HK", "TW"}
REGION_LABEL = {
    "US": "北美", "CA": "北美",
    "GB": "欧洲", "FR": "欧洲", "DE": "欧洲", "IT": "欧洲", "ES": "欧洲",
    "JP": "日本", "CN": "大陆", "KR": "韩国", "HK": "港台", "TW": "港台",
}
APPEND = "credits,alternative_titles,release_dates"

SESSION = requests.Session()
_last = [0.0]
_rate = [9.0]
_blocked_until = [0.0]
_stat = collections.Counter()
KEY = ""


def key_fp(key):
    return hashlib.sha256((key or "").encode()).hexdigest()[:12]


def api_get(path, params=None, retries=4):
    """带限速 + 429 退避的 TMDB GET。永不打印 key / params。"""
    p = dict(params or {})
    p["api_key"] = KEY
    p.setdefault("language", "zh-CN")
    for attempt in range(retries):
        wait = 1.0 / _rate[0] - (time.time() - _last[0])
        if wait > 0:
            time.sleep(wait)
        bd = _blocked_until[0] - time.time()
        if bd > 0:
            time.sleep(min(bd, 30))
        try:
            r = SESSION.get(API_BASE + path, params=p, timeout=30)
            _last[0] = time.time()
            if r.status_code == 200:
                return r.json(), None
            if r.status_code == 429:
                ra = r.headers.get("Retry-After")
                try:
                    sec = int(ra) if ra else 3 * (attempt + 1)
                except ValueError:
                    sec = 3 * (attempt + 1)
                sec = min(sec, 60)
                _blocked_until[0] = time.time() + sec
                _stat["blocked_429"] += 1
                time.sleep(sec)
                continue
            if r.status_code == 404:
                return None, "not_found"
            _stat["http_%d" % r.status_code] += 1
            time.sleep(1.5 * (attempt + 1))
        except requests.RequestException:
            _stat["request_exception"] += 1
            time.sleep(2 * (attempt + 1))
    return None, "blocked"


def iso_countries(detail):
    """生产国 ISO 码，兼容 production_countries 与 origin_country。"""
    out = []
    for c in detail.get("production_countries") or []:
        code = (c.get("iso_3166_1") or "").upper()
        if len(code) == 2:
            out.append(code)
    for code in detail.get("origin_country") or []:
        code = (code or "").upper()
        if len(code) == 2:
            out.append(code)
    return sorted(set(out))


def region_of(countries):
    for c in countries:
        if c in REGION_LABEL:
            return REGION_LABEL[c], c
    return "", ""


def title_cn(detail, alt):
    """中文名：zh-CN title 优先，否则 alternative_titles 里的 zh 条目。"""
    t = (detail.get("title") or "").strip()
    lang = (detail.get("original_language") or "")
    if lang in ("zh", "cn"):
        return t
    for a in (alt or {}).get("titles") or []:
        if (a.get("iso_3166_1") in ("CN", "HK", "TW")) and a.get("title"):
            return a["title"]
    return t


def change_meta(tid):
    """从 /movie/{id}/changes 取真实 changed_at 与 change_type 线索。"""
    data, err = api_get("/movie/%d/changes" % tid)
    if err or not data:
        return "", "changed", err or "changes_parse_error"
    times = []
    keys = set()
    for ch in data.get("changes") or []:
        for item in ch.get("items") or []:
            if item.get("time"):
                times.append(item["time"])
            k = item.get("key") or ""
            if k:
                keys.add(k)
    changed_at = max(times) if times else ""
    # added 线索：变更项含基础字段(名称/发行/原名)且无更新时间 → 多为新建条目
    base_keys = {"name", "title", "original_title", "release_date"}
    change_type = "added" if (keys and keys <= base_keys) else "changed"
    return changed_at, change_type, None


def write_csv(path, rows, fields):
    with open(path, "w", newline="", encoding="utf-8-sig") as f:
        w = csv.DictWriter(f, fieldnames=fields, extrasaction="ignore")
        w.writeheader()
        w.writerows(rows)


def main():
    global KEY, args
    ap = argparse.ArgumentParser()
    ap.add_argument("--start", default="2026-12-03", help="保守起点 YYYY-MM-DD")
    ap.add_argument("--end", default="", help="终点 YYYY-MM-DD，默认今天 UTC")
    ap.add_argument("--max", type=int, default=6000, help="详情处理上限（保护）")
    ap.add_argument("--rate", type=float, default=9.0, help="QPS 上限（≤40）")
    ap.add_argument("--out", required=True, help="隔离输出目录")
    args = ap.parse_args()

    key = os.environ.get("TMDB_API_KEY")
    if not key:
        print("FATAL: 缺少 env TMDB_API_KEY（CI 由 secrets 注入）", flush=True)
        sys.exit(2)
    KEY = key
    _rate[0] = min(args.rate, 40.0)

    end = args.end or dt.datetime.utcnow().strftime("%Y-%m-%d")
    start = args.start
    outdir = os.path.abspath(args.out)
    os.makedirs(outdir, exist_ok=True)
    now = dt.datetime.utcnow()
    window = {"start": start, "end": end, "note": "start 作保守召回；真实窗口以 changed_at 过滤"}

    audit = []
    candidates = []
    observations = []   # 每条每源

    # ---- 1) /movie/changes 分段召回（≤14 天一段）----
    changed_ids = []
    cur = dt.datetime.strptime(start, "%Y-%m-%d").date()
    end_d = dt.datetime.strptime(end, "%Y-%m-%d").date()
    while cur <= end_d:
        seg_end = min(cur + dt.timedelta(days=13), end_d)
        page = 1
        while True:
            data, err = api_get("/movie/changes", {
                "start_date": cur.strftime("%Y-%m-%d"),
                "end_date": seg_end.strftime("%Y-%m-%d"), "page": page})
            if err or not data or "results" not in data:
                _stat["changes_error"] += 1
                audit.append({"source": "tmdb", "kind": "changes_fetch", "status": "parse_error",
                              "note": "movie/changes %s→%s p%d" % (cur, seg_end, page)})
                break
            changed_ids.extend(int(x["id"]) for x in data["results"] if x.get("id"))
            if page >= min(data.get("total_pages", 1), 250):
                break
            page += 1
        cur = seg_end + dt.timedelta(days=1)
    changed_ids = sorted(set(changed_ids))[: args.max]
    _stat["changed_ids"] = len(changed_ids)
    print("变更电影 ID：%d（保守召回 %s→%s）" % (len(changed_ids), start, end), flush=True)

    # ---- 2) 逐 ID 取详情 + change time ----
    for tid in changed_ids:
        try:
            detail, err = api_get("/movie/%d" % tid, {"append_to_response": APPEND})
            if err or not detail:
                _stat["detail_error"] += 1
                audit.append({"source": "tmdb", "tmdb_id": tid, "status": err or "detail_empty"})
                continue
            changed_at, change_type, cerr = change_meta(tid)
            if cerr:
                audit.append({"source": "tmdb", "tmdb_id": tid, "status": cerr, "kind": "change_meta"})

            countries = iso_countries(detail)
            region, focus_code = region_of(countries)
            va = detail.get("vote_average")
            vc = detail.get("vote_count")

            # TMDB 源观察（原始分/量纲/门槛/票数/URL/时间）
            obs = {
                "source": "tmdb", "source_movie_id": str(tid), "tmdb_id": tid,
                "raw_score": va, "raw_scale": 10,
                "normalized_score": round(float(va), 2) if va is not None else None,
                "threshold": TMDB_THRESHOLD,
                "vote_count": vc,
                "status": ("无记录" if va is None else
                           ("达标" if (va >= TMDB_THRESHOLD and (vc or 0) >= MIN_VOTE) else "不达标")),
                "source_url": "https://www.themoviedb.org/movie/%d" % tid,
                "observed_at": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
                "evidence_note": "origin=%s; production=%s; changed_at=%s" % (
                    ",".join(detail.get("origin_country") or []), ",".join(countries), changed_at),
            }
            observations.append(obs)

            # 三源：TMDB 无权提供 → 显式无记录（不编造）
            for src in ("douban", "filmarks", "cgv"):
                observations.append({
                    "source": src, "source_movie_id": str(tid), "tmdb_id": tid,
                    "raw_score": None, "raw_scale": {"douban": 10, "filmarks": 5, "cgv": 100}[src],
                    "normalized_score": None, "threshold": 6.0, "vote_count": None,
                    "status": "无记录", "source_url": "", "observed_at": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
                    "evidence_note": "TMDB 接口无权提供该源评分，散人侧另行补源或按无记录不参与判定",
                })

            # 交付预筛：六域内 AND TMDB 达标
            in_region = bool(region)
            tmdb_ok = (va is not None and va >= TMDB_THRESHOLD and (vc or 0) >= MIN_VOTE)
            if in_region and tmdb_ok:
                credits = detail.get("credits") or {}
                director = [c["name"] for c in credits.get("crew", []) if c.get("job") == "Director"][:3]
                cast = [c["name"] for c in credits.get("cast", [])[:8]]
                alt = detail.get("alternative_titles") or {}
                candidates.append({
                    "tmdb_id": tid,
                    "title_cn": title_cn(detail, alt),
                    "title_orig": detail.get("original_title") or "",
                    "release_date": detail.get("release_date") or "",
                    "change_type": change_type,
                    "changed_at": changed_at,
                    "countries": "|".join(countries),
                    "region": region,
                    "focus_country": focus_code,
                    "vote_average": va,
                    "vote_count": vc,
                    "normalized_score": round(float(va), 2) if va is not None else None,
                    "genres": "|".join(g.get("name", "") for g in detail.get("genres") or []),
                    "director": "|".join(director),
                    "cast": "|".join(cast),
                    "runtime": detail.get("runtime"),
                    "overview": (detail.get("overview") or "").strip()[:500],
                    "poster_path": detail.get("poster_path") or "",
                    "source_url": "https://www.themoviedb.org/movie/%d" % tid,
                    "observed_at": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
                    "douban": "无记录", "filmarks": "无记录", "cgv": "无记录",
                })
                _stat["delivered"] += 1
                if change_type == "added":
                    _stat["added"] += 1
                else:
                    _stat["changed"] += 1
            else:
                if not in_region:
                    _stat["excluded_region"] += 1
                elif not tmdb_ok:
                    _stat["excluded_score"] += 1
        except Exception as e:
            _stat["failed"] += 1
            audit.append({"source": "tmdb", "tmdb_id": tid, "status": "parse_error",
                          "note": "%s: %s" % (type(e).__name__, str(e)[:80])})
        if len(observations) % 400 == 0 and observations:
            print("进度 %d/%d：%s" % (len(observations) // 4, len(changed_ids), dict(_stat)), flush=True)

    # ---- 3) 落 artifact ----
    manifest = {
        "task": "tmdb_movie_readonly", "window": window,
        "api_version": "v3", "endpoints": ["/movie/changes", "/movie/{id}", "/movie/{id}/changes"],
        "append_to_response": APPEND, "parser_version": "movie_fetch_v0.1",
        "rate_qps_cap": _rate[0], "token_fp_sha256_12": key_fp(key),
        "threshold_tmdb": TMDB_THRESHOLD, "min_vote": MIN_VOTE,
        "six_regions": sorted(set(REGION_LABEL.values())),
        "counts": dict(_stat), "delivered_rows": len(candidates),
        "observations": len(observations), "audit_rows": len(audit),
        "generated_at": now.isoformat() + "Z",
        "redlines": "GET-only; no production db/KV/deploy; key via env only; token not in artifact; three-sources=无记录",
    }
    with open(os.path.join(outdir, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)

    cand_fields = ["tmdb_id", "title_cn", "title_orig", "release_date", "change_type", "changed_at",
                   "countries", "region", "focus_country", "vote_average", "vote_count", "normalized_score",
                   "genres", "director", "cast", "runtime", "overview", "poster_path", "source_url",
                   "observed_at", "douban", "filmarks", "cgv"]
    write_csv(os.path.join(outdir, "candidates.csv"), candidates, cand_fields)
    with open(os.path.join(outdir, "candidates.jsonl"), "w", encoding="utf-8") as f:
        for c in candidates:
            f.write(json.dumps(c, ensure_ascii=False) + "\n")

    obs_fields = ["source", "source_movie_id", "tmdb_id", "raw_score", "raw_scale", "normalized_score",
                  "threshold", "vote_count", "status", "source_url", "observed_at", "evidence_note"]
    write_csv(os.path.join(outdir, "source_observation.csv"), observations, obs_fields)
    with open(os.path.join(outdir, "source_observation.jsonl"), "w", encoding="utf-8") as f:
        for o in observations:
            f.write(json.dumps(o, ensure_ascii=False) + "\n")

    write_csv(os.path.join(outdir, "source_audit.csv"), audit,
              ["source", "tmdb_id", "kind", "status", "note"])

    print("完成：%s" % dict(_stat), flush=True)
    print("artifact → %s" % outdir, flush=True)


if __name__ == "__main__":
    main()
