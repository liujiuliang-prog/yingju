#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""B4 搜索热搜快照（hot_search.json）——按「区域桶 × 用户语言 × 分组」预制。

口径定稿（Issue #8 liu 8055297252 + 8055380512）：
- 四组 movie / series / variety / anime，各取前 10；某组当天无数据则不写该键（不空数组、不占位）。
- 排名由「区域」决定，标题语言由「用户语言」决定，两者解耦；TMDB language= 返回该语言译名。
- 区域相关条目优先（最多 6 条），其余用全球 trending 补足到 10；source 记 region / global，放宽门槛标 relaxed。
- 热搜词条 = 作品标题（无第三方搜索词榜）；带 work_type / tmdb_id 可跳详情。
- 复用 build_hot.py 的公开函数与常量，不改 build_hot.py、不改 hot.json。
"""
import json
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime

import requests

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_hot as BH

ROOT = BH.ROOT
OUT = os.path.join(BH.SNAP, "hot_search.json")
MIN_SCORE = BH.MIN_SCORE          # 6.0
RELAXED_SCORE = 5.0
REGION_MAX = 6                    # 区域相关条目最多 6 条
LIMIT = 10
VARIETY_GENRES = {10764, 10767}   # 真人秀 / 脱口秀，与 build_hot.py 一致
ANIME_GENRE = 16

REGIONS = ["cn", "hk", "tw", "jp", "kr", "us", "eu", "latam", "sea", "in", "other"]
LANGS = ["zh", "zh-Hant", "zh-HK", "ja", "ko", "en"]
GROUPS = ["movie", "series", "variety", "anime"]

# 区域桶 -> TMDB with_origin_country（照抄 liu 规格）
REGION_COUNTRY = {
    "cn": "CN",
    "hk": "HK",
    "tw": "TW",
    "jp": "JP",
    "kr": "KR",
    "us": "US",
    "eu": "GB,FR,DE,IT,ES,NL,SE,DK,FI,NO,IE,PT,PL,AT,BE,CH,CZ,GR,HU,RO",
    "latam": "BR,MX,AR,CL,CO,PE,VE,UY,EC,BO,PY",
    "sea": "ID,TH,PH,VN,MY,SG,KH,LA,MM,BN",
    "in": "IN",
    "other": "",
}

# 用户语言 -> TMDB language（照抄 liu 规格）
LANG_TMDB = {
    "zh": "zh-CN",
    "zh-Hant": "zh-TW",
    "zh-HK": "zh-HK",
    "ja": "ja-JP",
    "ko": "ko-KR",
    "en": "en-US",
}

# 分组 -> (discover path, trending path, 日期字段, 年份下限, 额外 discover 参数)
GROUP_SPEC = {
    "movie": ("discover/movie", "trending/movie/week", "primary_release_date.gte",
              BH.HOT_DATE_MIN, {}),
    "series": ("discover/tv", "trending/tv/week", "first_air_date.gte",
               BH.HOT_DATE_MIN, {}),
    "variety": ("discover/tv", "trending/tv/week", "first_air_date.gte",
                BH.VARIETY_DATE_MIN, {"with_genres": "10764|10767"}),
    "anime": ("discover/tv", "trending/tv/week", "first_air_date.gte",
              BH.HOT_DATE_MIN, {"with_genres": "16"}),
}

_SESSION = requests.Session()
_CACHE = {}
_KEY = ""


def _fetch_page(path, params, page, retries=4):
    q = {"api_key": _KEY, "page": page}
    q.update(params)
    cache_key = (path, tuple(sorted(q.items())))
    if cache_key in _CACHE:
        return _CACHE[cache_key]
    url = "https://api.themoviedb.org/3/" + path
    for attempt in range(retries):
        try:
            r = _SESSION.get(url, params=q, headers=BH.UA, timeout=25)
            if r.status_code in (429, 500, 502, 503, 504):
                time.sleep(min(2 ** attempt, 12))
                continue
            r.raise_for_status()
            rows = r.json().get("results") or []
            _CACHE[cache_key] = rows
            return rows
        except Exception:
            if attempt == retries - 1:
                _CACHE[cache_key] = []
                return []
            time.sleep(min(2 ** attempt, 12))
    return []


def fetch_cached(path, params, pages=1):
    """带缓存与 429/5xx 退避的 TMDB 列表请求；language 由 params 指定，覆盖 build_hot.fetch 默认。"""
    out, seen = [], set()
    for page in range(1, pages + 1):
        rows = _fetch_page(path, params, page)
        if not rows:
            break
        for x in rows:
            tid = int(x.get("id") or 0)
            if tid and tid not in seen:
                seen.add(tid)
                out.append(x)
    return out


def group_filter(group, x):
    gids = set(x.get("genre_ids") or [])
    if group == "variety":
        return bool(gids & VARIETY_GENRES)
    if group == "anime":
        return ANIME_GENRE in gids
    return True


def to_row_hot_search(x, group, lang, rank, source, relaxed, order):
    """只取本次 TMDB 按 language= 返回的译名，不查本地片库（避免覆盖多语言标题）。"""
    tid = int(x.get("id") or 0)
    if not tid:
        return None
    title = (x.get("title") if group == "movie" else x.get("name")) or \
            x.get("original_title") or x.get("original_name") or ""
    orig = x.get("original_title") or x.get("original_name") or ""
    if not orig:
        return None
    score = round(float(x.get("vote_average") or 0), 1)
    threshold = RELAXED_SCORE if relaxed else MIN_SCORE
    if score < threshold:
        return None
    pp = x.get("poster_path")
    gids = set(x.get("genre_ids") or [])
    src = source + ("+relaxed" if relaxed else "")
    return {
        "keyword": title,
        "title": title,
        "title_orig": orig,
        "work_type": group,
        "tmdb_id": tid,
        "id": tid if group == "movie" else -tid,
        "rank": rank,
        "score": score,
        "source": src,
        "poster": (BH.TMDB_IMG + pp) if pp else "",
        "genres": [BH.GENRE_CN.get(g) for g in sorted(gids) if BH.GENRE_CN.get(g)],
        "country_names": list(x.get("origin_country") or []),
        "_order": order,
        "_relaxed": relaxed,
    }


def collect_cell(region, lang, group):
    """产出 (region, lang, group) 一个格子的前 10 条；失败返回空列表。"""
    dpath, tpath, date_field, date_min, extra = GROUP_SPEC[group]
    tmdb_lang = LANG_TMDB[lang]
    base = {"language": tmdb_lang, "sort_by": "popularity.desc", date_field: date_min}
    if region != "other":
        base["with_origin_country"] = REGION_COUNTRY[region]
    base.update(extra)
    # discover 取 2 页扩大候选池，减少小区域/综艺/动画组因条数不足而少于 10 条；trending/week 仅 1 页
    region_rows = fetch_cached(dpath, base, pages=2)
    global_rows = fetch_cached(tpath, {"language": tmdb_lang}, pages=1)

    def pick(rows, source, max_n):
        out = []
        for x in rows:
            if not group_filter(group, x):
                continue
            sc = round(float(x.get("vote_average") or 0), 1)
            if sc < MIN_SCORE:
                continue
            out.append((x, source, False))
            if len(out) >= max_n:
                break
        return out

    picked = pick(region_rows, "region", REGION_MAX)
    picked += pick(global_rows, "global", LIMIT - len(picked))

    # 不足 10 条时放宽到 RELAXED_SCORE 再补（仍按区域优先、全球次之）
    if len(picked) < LIMIT:
        seen = {int(x.get("id") or 0) for x, _, _ in picked}
        for rows, source in ((region_rows, "region"), (global_rows, "global")):
            for x in rows:
                if len(picked) >= LIMIT:
                    break
                tid = int(x.get("id") or 0)
                if not tid or tid in seen or not group_filter(group, x):
                    continue
                sc = round(float(x.get("vote_average") or 0), 1)
                if sc < RELAXED_SCORE:
                    continue
                picked.append((x, source, True))
                seen.add(tid)
            if len(picked) >= LIMIT:
                break

    # 按来源顺序去重并定 rank
    items, seen = [], set()
    for x, source, relaxed in picked:
        tid = int(x.get("id") or 0)
        if tid in seen:
            continue
        row = to_row_hot_search(x, group, lang, len(items) + 1, source, relaxed, len(seen))
        if row:
            items.append(row)
            seen.add(tid)
        if len(items) >= LIMIT:
            break
    return [{k: v for k, v in it.items() if not k.startswith("_")} for it in items]


def main():
    global _KEY
    _KEY = BH.api_key()
    if not _KEY:
        raise SystemExit("缺少 TMDB_API_KEY（yingju-m1/config.env）")
    t0 = time.time()
    tasks = [(r, l, g) for r in REGIONS for l in LANGS for g in GROUPS]
    cells = {}
    done = 0
    with ThreadPoolExecutor(max_workers=5) as ex:
        futs = {ex.submit(collect_cell, r, l, g): (r, l, g) for r, l, g in tasks}
        for fut in as_completed(futs):
            r, l, g = futs[fut]
            try:
                items = fut.result()
            except Exception as e:
                print(f"  [WARN] {r}|{l}|{g} 失败：{e}", flush=True)
                items = []
            if items:
                cells[f"{r}|{l}|{g}"] = {
                    "region": r, "lang": l, "group": g, "total": len(items), "items": items,
                }
            done += 1
            if done % 60 == 0 or done == len(tasks):
                print(f"  [{done}/{len(tasks)}] 非空格 {len(cells)} | 请求缓存 {len(_CACHE)} | {time.time()-t0:.1f}s", flush=True)

    out = {
        "date": datetime.now().strftime("%Y-%m-%d %H:%M"),
        "ready": bool(cells),
        "version": 1,
        "regions": REGIONS,
        "langs": LANGS,
        "groups": GROUPS,
        "data": cells,
    }
    with open(OUT, "w", encoding="utf-8") as fh:
        json.dump(out, fh, ensure_ascii=False, separators=(",", ":"))
    size = os.path.getsize(OUT)
    print(f"DONE: {OUT} | {size/1048576:.2f} MiB | cells={len(cells)}/{len(tasks)} | {time.time()-t0:.1f}s", flush=True)
    if size >= 25 * 1024 * 1024:
        raise SystemExit("超过 KV 单值 25MiB 上限")


if __name__ == "__main__":
    main()
