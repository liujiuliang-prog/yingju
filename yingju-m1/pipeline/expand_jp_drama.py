#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 日剧真人扩容（Filmarks 缓存 → TMDB 补全元数据）

背景：works_tv 里日本条目 1516 部中 1406 部是动漫，真人日剧仅约 96 部，
      而 _works_tv_filmarks.json 缓存了 359 部当季 Filmarks 日剧（日文原名+真实评分），
      与库内老剧零重叠。本脚本用 TMDB 精确匹配这些日文名，补全为完整真人日剧条目，
      评分以 Filmarks 为基础（用户要求），并入 works_tv.json 的 series。

产物：works_tv.json（追加真人日剧，按 tmdb_id 去重，不重复）
"""
import concurrent.futures as cf
import json
import os
import re
import time
import requests

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
ROOT = os.path.dirname(M1)
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
CFG = os.path.join(M1, "config.env")
API = "https://api.themoviedb.org/3"
UA = {"User-Agent": "Mozilla/5.0 Chrome/124"}


def load_key():
    for line in open(CFG, encoding="utf-8"):
        if line.strip().startswith("TMDB_API_KEY="):
            return line.strip().split("=", 1)[1].strip().strip('"').strip("'")
    raise SystemExit("no key")


def filmarks_to_10(v):
    if v is None:
        return None
    s = max(0.0, min(5.0, float(v)))
    if s >= 4.0:
        r = s * 2.0
    elif s >= 3.0:
        r = s * 1.8 + 0.8
    elif s >= 2.0:
        r = s * 1.6 + 1.4
    else:
        r = s * 1.5 + 1.6
    return round(min(10.0, max(0.0, r)), 1)


def norm(s):
    return re.sub(r"[\s　・:：!！?？〜〜〜\-—]", "", str(s or "")).lower()


def match_one(name, score10, key, sess):
    """按日文原名精确匹配日本真人剧。"""
    try:
        r = sess.get(API + "/search/tv",
                     params={"api_key": key, "language": "ja-JP", "query": name},
                     timeout=12).json().get("results") or []
    except Exception:
        return None
    # 严格原名精确匹配（张冠李戴会污染可信数据，宁缺毋滥）；日本真人、非动画
    cands = [x for x in r if ("JP" in (x.get("origin_country") or []) or x.get("original_language") == "ja")
             and 16 not in (x.get("genre_ids") or [])]
    hit = next((x for x in cands if norm(x.get("name")) == norm(name) or norm(x.get("original_name")) == norm(name)), None)
    if not hit:
        return None
    yr = int((hit.get("first_air_date") or "0000")[:4] or 0)
    if yr < 2010:
        return None
    return {
        "id": hit["id"], "type": "series",
        "title_cn": hit.get("name") or name, "title_orig": hit.get("original_name") or name,
        "year": yr, "first_air_date": hit.get("first_air_date"),
        "countries": ["JP"], "country_names": ["日本"], "langs": ["ja"],
        "vote_avg": score10, "vote_count": hit.get("vote_count") or 0,
        "popularity": hit.get("popularity") or 0,
        "poster_path": hit.get("poster_path"),
        "seasons": 0, "episodes": 0,
        "score_source": "filmarks",
        "ratings": [{"source": "filmarks", "score": score10, "count": 0}],
        "genre_ids": [g for g in (hit.get("genre_ids") or []) if g != 16],
        "genres_cn": [],  # 后续 mapping 由下游处理；这里留空由 meta 统计
        "_filmarks_name": name,
    }


def main():
    key = load_key()
    fm = json.load(open(os.path.join(SNAP, "_works_tv_filmarks.json"), encoding="utf-8"))["series"]
    w = json.load(open(os.path.join(SNAP, "works_tv.json"), encoding="utf-8"))
    items = w["items"]
    existing = {x.get("id") for x in items}
    # 也排除已在库中的日文名
    existing_names = {norm(x.get("title_orig")) for x in items if x.get("type") == "series"}

    tasks = []
    for name, v in fm.items():
        if not isinstance(v, dict):
            continue
        # 缓存 score 已是十分制（filmarks_to_10 的结果），raw 才是 5 分制
        s10 = v.get("score")
        if not s10:
            raw = v.get("raw")
            s10 = filmarks_to_10(raw) if raw else None
        if not s10:
            continue
        if norm(name) in existing_names:
            continue
        tasks.append((name, s10))

    print(f"  待匹配日剧 {len(tasks)} 部（缓存 {len(fm)}，已排除库内重复）", flush=True)
    sess = requests.Session()
    sess.headers.update(UA)
    added = []
    # 并发 8 路
    with cf.ThreadPoolExecutor(max_workers=8) as ex:
        futs = {ex.submit(match_one, n, s, key, sess): (n, s) for n, s in tasks}
        for fut in cf.as_completed(futs):
            try:
                r = fut.result()
                if r and r["id"] not in existing:
                    existing.add(r["id"])
                    added.append(r)
            except Exception:
                pass

    # 补 genres_cn（TMDB genre id → 中文，设计书 §3 词典）
    G = {18: "剧情", 35: "喜剧", 80: "犯罪", 9648: "悬疑", 10749: "爱情", 10765: "科幻",
         10766: "奇幻", 10768: "历史", 10759: "动作", 10751: "家庭", 36: "历史", 37: "西部",
         14: "奇幻", 27: "恐怖", 53: "惊悚", 10762: "儿童"}
    for r in added:
        r["genres_cn"] = [G[g] for g in r["genre_ids"] if g in G] or ["剧情"]

    items.extend(added)
    w["items"] = items
    # 更新 meta
    if "meta" in w and isinstance(w["meta"], dict):
        w["meta"]["date"] = time.strftime("%Y-%m-%d %H:%M")
        w["meta"]["jp_drama_expanded"] = len(added)
    json.dump(w, open(os.path.join(SNAP, "works_tv.json"), "w", encoding="utf-8"), ensure_ascii=False)
    print(f"  新增真人日剧 {len(added)} 部 → works_tv.json 共 {len(items)} 条", flush=True)
    for r in added[:8]:
        print(f"    {r['title_cn'][:18]} {r['year']} {r['vote_avg']} (filmarks) id={r['id']}")


if __name__ == "__main__":
    main()
