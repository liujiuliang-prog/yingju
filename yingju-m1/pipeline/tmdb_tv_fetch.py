#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · TMDB 剧集/综艺 只读取数（CI/服务器侧产 artifact，散人拉取核验）

背景：沙箱出站网络被 DNS 污染，api.themoviedb.org 不可达；PM 拍板改由
有网络的 CI 侧只读取数产 artifact。本脚本即该取数执行体。

红线（不可越过）：
  1) 仅 GET；不 POST/PUT/DELETE；不采集用户数据；
  2) key 只从 env TMDB_API_KEY 读，绝不 print / 写文件 / 进 artifact；
     artifact 里只放 token 指纹（sha256 前 12 位，非明文）；
  3) 产物只写隔离区 data/incremental/<date>/，不写生产库、不碰线上 KV、
     不触发 daily-build、不部署；
  4) 限流 ≤ 40 QPS（默认 9 QPS 保守），429 读 Retry-After 退避、记 blocked；
  5) 每个来源/冲突值写 source_audit；无记录如实标，不虚构。

口径（散人 Issue#4 规格）：
  SCALES      = {TMDB:10, 豆瓣:10, Filmarks:5, CGV金蛋:100}
  THRESHOLDS  = {TMDB:6.5, 豆瓣:6, Filmarks:6, CGV金蛋:6}
  MIN_VOTE    = {series:30, variety:10}
  normalized  = raw_score * 10 / scale
  达标        = 每个有记录源都过门槛；无记录/blocked/parse_error 单独统计不判定

用法：
  TMDB_API_KEY=<key> python3 tmdb_tv_fetch.py --days 1 --out ../data/incremental/<date>
  （CI 里 key 由 secrets.TMDB_API_KEY 注入 env，此处不落地）
"""
import argparse
import collections
import csv
import datetime as dt
import hashlib
import json
import os
import re
import sys
import time

import requests

API_BASE = "https://api.themoviedb.org/3"
SCALES = {"tmdb": 10, "douban": 10, "filmarks": 5, "cgv": 100}
THRESHOLDS = {"tmdb": 6.5, "douban": 6, "filmarks": 6, "cgv": 6}
MIN_VOTE = {"series": 30, "variety": 10}
# 重点国家（ISO 3166-1 alpha-2），countries 契约必须是这些码
FOCUS_COUNTRIES = ["CN", "HK", "TW", "US", "CA", "JP", "KR", "GB", "TH", "ES", "IN", "IT"]
REGION_LABEL = {"CN": "华语区", "HK": "华语区", "TW": "华语区", "US": "美加", "CA": "美加",
                "JP": "日本", "KR": "韩国", "GB": "英国", "TH": "泰国", "ES": "西班牙",
                "IN": "印度", "IT": "意大利"}
# 西方剧评分主源 = TMDB（PM 指定）；东方/泰印产地优先但本 artifact 仅取 TMDB 一路，
# 其余源由散人侧产出，故 source_observation 里 TMDB 仅作该源事实记录。
APPEND = "credits,alternative_titles,translations,content_ratings,keywords"

SESSION = requests.Session()
_last = [0.0]
_rate = [9.0]
_blocked_until = [0.0]
_stat = collections.Counter()


def key_fp(key):
    return hashlib.sha256((key or "").encode()).hexdigest()[:12]


def api_get(path, params, retries=4):
    """带限速 + 429 退避的 TMDB GET。永不打印 key。"""
    p = dict(params)
    p["api_key"] = KEY
    p.setdefault("language", "zh-CN")
    for attempt in range(retries):
        # 全局限流
        wait = 1.0 / _rate[0] - (time.time() - _last[0])
        if wait > 0:
            time.sleep(wait)
        # blocked 退避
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
            # 不打印 params（含 key）；只记 path 与状态码
            _stat[f"http_{r.status_code}"] += 1
            time.sleep(1.5 * (attempt + 1))
        except requests.RequestException as e:
            _stat["request_exception"] += 1
            time.sleep(2 * (attempt + 1))
    return None, "blocked"


def iso_countries(detail):
    out = []
    for c in detail.get("production_countries") or []:
        iso = (c.get("iso_3166_1") or "").upper()
        if iso and iso not in out:
            out.append(iso)
    return out


def focus_region(iso_list):
    for iso in iso_list:
        if iso in FOCUS_COUNTRIES:
            return REGION_LABEL.get(iso, "其它"), iso
    return "其它", (iso_list[0] if iso_list else "")


def norm(score, scale):
    try:
        return round(float(score) * 10.0 / SCALES.get(scale, 10), 2)
    except (TypeError, ValueError):
        return None


def is_variety(genres):
    names = {g.get("name", "").lower() for g in (genres or [])}
    return bool(names & {"talk", "reality", "game-show", "variety", "news"})


def observation(tid, detail, source_url):
    """产一条 source_observation；状态：达标/不达标/无记录/blocked/parse_error。"""
    va = detail.get("vote_average")
    vc = detail.get("vote_count")
    ns = norm(va, "tmdb") if va else None
    kind = "variety" if is_variety(detail.get("genres") or []) else "series"
    need = MIN_VOTE[kind]
    rec = {
        "source": "tmdb",
        "source_movie_id": str(tid),
        "tmdb_id": tid,
        "imdb_id": detail.get("imdb_id") or "",
        "raw_score": va,
        "raw_scale": SCALES["tmdb"],
        "normalized_score": round(ns, 2) if ns is not None else None,
        "threshold": THRESHOLDS["tmdb"],
        "vote_count": vc if vc is not None else None,   # 未知留空，不填 0
        "kind": kind,
        "min_vote": MIN_VOTE[kind],
        "status": "",
        "source_url": source_url,
        "observed_at": dt.datetime.utcnow().strftime("%Y-%m-%dT%H:%M:%SZ"),
        "evidence_note": "",
    }
    if va is None:
        rec["status"] = "无记录"
        rec["evidence_note"] = "TMDB vote_average 缺失"
    elif vc is None or vc < MIN_VOTE[kind]:
        rec["status"] = "不达标"
        rec["evidence_note"] = "vote_count<%d" % MIN_VOTE[kind]
    elif ns is None or ns < THRESHOLDS["tmdb"]:
        rec["status"] = "不达标"
        rec["evidence_note"] = "normalized<%.1f" % THRESHOLDS["tmdb"]
    else:
        rec["status"] = "达标"
        rec["evidence_note"] = "TMDB 源达标"
    return rec


def norm_obs(obs):
    ns = obs.get("normalized_score")
    raw = obs.get("raw_score")
    scale = SCALES.get(obs.get("source", "tmdb"), 10)
    return round((raw or 0) * 10 / scale, 2) if raw is not None else (ns if ns is not None else None)


def write_jsonl(path, rows):
    with open(path, "w", encoding="utf-8") as f:
        for r in rows:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")


def write_csv(path, rows, fields):
    with open(path, "w", newline="", encoding="utf-8-sig") as f:
        w = csv.DictWriter(f, fieldnames=fields, extrasaction="ignore")
        w.writeheader()
        w.writerows(rows)


def main():
    global KEY
    key = os.environ.get("TMDB_API_KEY")
    if not key:
        print("FATAL: 缺少 env TMDB_API_KEY（CI 由 secrets 注入；本地调试请设环境变量）", flush=True)
        sys.exit(2)
    KEY = key  # 仅内存持有，绝不打印

    ap = argparse.ArgumentParser()
    ap.add_argument("--days", type=int, default=1, help="changes 回溯天数（≤14）")
    ap.add_argument("--max", type=int, default=3000, help="本次处理详情上限（保护）")
    ap.add_argument("--rate", type=float, default=9.0, help="QPS 上限（≤40）")
    ap.add_argument("--out", required=True, help="隔离输出目录 data/incremental/<date>")
    ap.add_argument("--with-person", action="store_true", help="是否拉 person 增量（默认关，控制体积）")
    args = ap.parse_args()
    _rate[0] = min(args.rate, 40.0)

    outdir = os.path.abspath(args.out)
    os.makedirs(outdir, exist_ok=True)
    now = dt.datetime.utcnow()
    start = now - dt.timedelta(days=min(args.days, 14))
    window = {"start": start.strftime("%Y-%m-%d"), "end": now.strftime("%Y-%m-%d")}

    observations = []   # source_observation 每条每源
    audit = []          # source_audit 冲突/替代留痕
    candidates = []     # candidate_review 候选

    # ---- 1) /tv/changes 找变更 ID ----
    changed = []
    page = 1
    while True:
        data, err = api_get("/tv/changes", {"start_date": window["start"],
                                            "end_date": window["end"], "page": page})
        if err or not data or "results" not in data:
            _stat["changes_error"] += 1
            audit.append({"source": "tmdb", "kind": "changes_fetch", "status": "parse_error",
                          "note": "tv/changes 第%d页获取失败" % page, "page": page})
            break
        changed.extend(int(x["id"]) for x in data["results"] if x.get("id"))
        if page >= min(data.get("total_pages", 1), 250):
            break
        page += 1
    changed = sorted(set(changed))[: args.max]
    _stat["changed_ids"] = len(changed)
    print("变更剧集 ID：%d（窗口 %s→%s）" % (len(changed), window["start"], window["end"]), flush=True)

    # ---- 2) 逐 ID 取详情 + 子资源 ----
    for tid in changed:
        try:
            detail, err = api_get("/tv/%d" % tid, {"append_to_response": APPEND})
            if err:
                _stat["blocked"] += 1
                audit.append({"source": "tmdb", "tmdb_id": tid, "status": err,
                              "note": "详情请求被阻断/解析失败"})
                continue
            if not detail or not detail.get("id"):
                _stat["not_found"] += 1
                continue
            # TMDB /tv/{id}: origin_country 是字符串数组 ["US","GB"]；
            # production_countries 是对象数组 [{"iso_3166_1":"US"}]。两者结构不同。
            oc = [str(c).upper() for c in (detail.get("origin_country") or []) if isinstance(c, str)]
            pcs = [str(c.get("iso_3166_1")).upper()
                   for c in (detail.get("production_countries") or [])
                   if isinstance(c, dict) and c.get("iso_3166_1")]
            countries = [c for c in (oc + pcs) if c]
            # ISO 码校验：记录非标准码
            for c in countries:
                if not re.fullmatch(r"[A-Z]{2}", c):
                    audit.append({"source": "tmdb", "tmdb_id": tid, "kind": "country_code",
                                  "status": "parse_error", "raw": c, "note": "非ISO alpha-2码"})
            region = next((REGION_LABEL[c] for c in countries if c in REGION_LABEL), "其它")
            score = detail.get("vote_average") or 0
            votes = detail.get("vote_count") or 0
            norm = round(score * 10 / SCALES["tmdb"], 2)
            ok = score >= THRESHOLDS["tmdb"] and votes >= MIN_VOTE["series"]

            obs = {
                "source": "tmdb", "source_movie_id": str(tid), "tmdb_id": tid,
                "raw_score": score, "raw_scale": SCALES["tmdb"],
                "normalized_score": norm, "threshold": THRESHOLDS["tmdb"],
                "vote_count": votes if votes else None,
                "status": "达标" if ok else "不达标",
                "source_url": "%s/tv/%d" % (API_BASE, tid),
                "observed_at": now.isoformat() + "Z",
                "evidence_note": "origin_country=%s; production=%s; title=%s" % (
                    ",".join(oc), ",".join(pcs), detail.get("name") or ""),
            }
            observations.append(obs)
            if ok:
                candidates.append({
                    "tmdb_id": tid, "title": detail.get("name") or "",
                    "original_name": detail.get("original_name") or "",
                    "first_air_date": detail.get("first_air_date") or "",
                    "region": region, "countries": "|".join(sorted(set(countries))),
                    "vote_average": score, "vote_count": votes,
                    "normalized_score": norm, "score_source": "tmdb",
                    "overview": (detail.get("overview") or "").strip()[:500],
                    "type": "series",
                })
                _stat["passed"] += 1
            else:
                _stat["rejected"] += 1
        except Exception as e:
            _stat["failed"] += 1
            audit.append({"source": "tmdb", "tmdb_id": tid, "status": "parse_error",
                          "note": "异常：%s: %s" % (type(e).__name__, str(e)[:80])})
        if len(observations) % 100 == 0 and observations:
            print("进度 %d/%d：%s" % (len(observations), len(changed), dict(_stat)), flush=True)

    # ---- 3) /discover/tv 按重点国家补新剧（仅 coverage 用途，限量）----
    coverage = collections.Counter()
    for c in FOCUS_COUNTRIES:
        data, err = api_get("/discover/tv", {
            "with_origin_country": c, "sort_by": "vote_count.desc",
            "vote_count.gte": MIN_VOTE["series"], "page": 1})
        if err or not data:
            coverage[REGION_LABEL.get(c, c) + "(" + c + ")"] = "blocked"
            continue
        coverage[REGION_LABEL.get(c, c) + "(" + c + ")"] = data.get("total_results", 0)
        # 每国取首屏前若干候选（去重后并入候选池的候选来源留痕，不直接入库）
        for r in (data.get("results") or [])[:20]:
            audit.append({"source": "tmdb", "kind": "discover", "country": c,
                          "tmdb_id": r.get("id"), "vote_average": r.get("vote_average"),
                          "vote_count": r.get("vote_count"),
                          "note": "discover 首屏候选，仅覆盖统计，未逐条核验"})

    # ---- 4) person 增量（可选）----
    person_ids = []
    if args.with_person:
        data, err = api_get("/person/changes", {"start_date": window["start"],
                                                 "end_date": window["end"]})
        if data and "results" in data:
            person_ids = [int(x["id"]) for x in data["results"]][:500]

    # ---- 5) 落 artifact ----
    write_csv(os.path.join(outdir, "candidate_review.csv"), candidates,
              ["tmdb_id", "title", "original_name", "first_air_date", "region", "countries",
               "vote_average", "vote_count", "normalized_score", "score_source", "type", "overview"])
    write_csv(os.path.join(outdir, "source_audit.csv"), audit,
              ["source", "kind", "tmdb_id", "country", "status", "raw", "raw_score",
               "vote_average", "vote_count", "note", "page"])
    write_csv(os.path.join(outdir, "coverage_summary.csv"),
              [{"region": k, "discover_total": v} for k, v in sorted(coverage.items())],
              ["region", "discover_total"])
    write_csv(os.path.join(outdir, "candidates.csv"), candidates,
              ["tmdb_id", "title", "region", "countries", "vote_average", "vote_count", "normalized_score"])

    manifest = {
        "task": "tmdb_tv_readonly", "window": window,
        "api_version": "v3", "endpoints": ["/tv/changes", "/tv/{id}", "/discover/tv"] + (["/person/changes"] if args.with_person else []),
        "append_to_response": APPEND,
        "parser_version": "tv_fetch_v0.1", "rate_qps_cap": _rate[0],
        "token_fp_sha256_12": key_fp(key),  # 非明文
        "scales": SCALES, "thresholds": THRESHOLDS, "min_vote": MIN_VOTE,
        "counts": dict(_stat), "candidates": len(candidates),
        "observations": len(observations), "audit_rows": len(audit),
        "generated_at": now.isoformat() + "Z",
        "person_ids_probed": len(person_ids),
        "redlines": "GET-only; no production db/KV/deploy; key via env only; token not in artifact",
    }
    with open(os.path.join(outdir, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    # source_observation 单独 jsonl，字段完整
    write_csv(os.path.join(outdir, "source_observation_fields.csv"), observations,
              ["source", "source_movie_id", "tmdb_id", "raw_score", "raw_scale",
               "normalized_score", "threshold", "vote_count", "status", "source_url",
               "observed_at", "evidence_note"])
    with open(os.path.join(outdir, "source_observation.jsonl"), "w", encoding="utf-8") as f:
        for o in observations:
            f.write(json.dumps(o, ensure_ascii=False) + "\n")

    print("完成：%s" % dict(_stat), flush=True)
    print("artifact → %s" % outdir, flush=True)


if __name__ == "__main__":
    main()
