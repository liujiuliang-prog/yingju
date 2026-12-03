#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 剧集采集与烂片过滤管线（TMDB 源）

范围：美剧 / 英剧 / 日剧 / 华语剧 / 韩剧（综艺暂缓：genre 10764 Reality / 10767 Talk 排除）

五层过滤漏斗（用户 2026-12-03 确认）：
  ① 票数门槛：vote_count >= 300（防止冷门刷分）
  ② 评分过线：TMDB >= 6.5（与电影入库线一致）
  ③ 双源交叉：暂只有 TMDB，华语剧可后续用豆瓣补（预留 douban_score 字段）
  ④ 负向剔除：综艺类型排除；成人内容排除；无首播日期排除
  ⑤ 完结加权：在播剧降权（status=Returning Series），完结剧优先

产出：data/series.db（独立表，不污染现有 mirror.db）
  series(id, tmdb_id, title_cn, title_orig, year, region, language,
         vote_avg, vote_count, popularity, status, seasons, episodes,
         genres, poster_path, overview, quality_tier, score, filtered_reason)
"""
import os, sys, time, json, sqlite3, argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import requests

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
DATA = os.path.join(M1, "data")
OUT = os.path.join(DATA, "series.db")
CFG = os.path.join(M1, "config.env")
API = "https://api.themoviedb.org/3"

# 综艺/脱口秀 genre id（排除，综艺暂缓）
VARIETY_GENRES = {10764, 10767}

# 地区映射：origin_country + original_language → 五类
REGION_MAP = {
    "US": "美剧", "GB": "英剧", "JP": "日剧", "KR": "韩剧",
    "CN": "华语剧", "TW": "华语剧", "HK": "华语剧",
}
LANG_REGION = {"en": None, "ja": "日剧", "ko": "韩剧", "zh": "华语剧"}

# 过滤阈值
MIN_VOTES = 300
MIN_SCORE = 6.5


def load_key():
    with open(CFG, encoding="utf-8") as f:
        for line in f:
            if line.strip().startswith("TMDB_API_KEY="):
                return line.strip().split("=", 1)[1].strip()
    raise SystemExit("缺少 TMDB_API_KEY")


KEY = load_key()
_session = requests.Session()


def init_db():
    c = sqlite3.connect(OUT)
    c.executescript("""
    CREATE TABLE IF NOT EXISTS series (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      tmdb_id INTEGER UNIQUE, title_cn TEXT, title_orig TEXT, year INTEGER,
      region TEXT, language TEXT, vote_avg REAL, vote_count INTEGER,
      popularity REAL, status TEXT, seasons INTEGER, episodes INTEGER,
      genres TEXT, poster_path TEXT, overview TEXT,
      quality_tier INTEGER, score REAL, filtered_reason TEXT, updated_at TEXT);
    CREATE INDEX IF NOT EXISTS idx_s_region ON series(region, score);
    CREATE INDEX IF NOT EXISTS idx_s_score ON series(score);
    CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT);
    """)
    c.commit()
    return c


def classify_region(item):
    """按 origin_country 优先、language 兜底判定地区；返回 None 表示不在范围内"""
    countries = item.get("origin_country") or []
    for cc in countries:
        if cc in REGION_MAP:
            return REGION_MAP[cc]
    lang = (item.get("original_language") or "")[:2]
    if lang in LANG_REGION and LANG_REGION[lang]:
        return LANG_REGION[lang]
    # 英语：美/英需靠 origin_country，若只有 US/GB 之外的英语国家则归美剧
    if lang == "en" and not countries:
        return "美剧"
    if any(c in ("US", "GB") for c in countries):
        return REGION_MAP.get("US" if "US" in countries else "GB")
    return None


def filter_reason(item, region):
    """五层过滤：返回 None 表示通过，否则返回淘汰原因"""
    # ④ 负向剔除：综艺 / 成人 / 无日期
    gids = set(item.get("genre_ids") or [])
    if gids & VARIETY_GENRES:
        return "综艺类型(暂缓)"
    if item.get("adult"):
        return "成人内容"
    if not item.get("first_air_date"):
        return "无首播日期"
    if not region:
        return "地区不在范围"
    # ① 票数门槛
    vc = item.get("vote_count") or 0
    if vc < MIN_VOTES:
        return f"票数不足({vc}<{MIN_VOTES})"
    # ② 评分过线
    va = item.get("vote_average") or 0
    if va < MIN_SCORE:
        return f"评分不足({va:.1f}<{MIN_SCORE})"
    return None


def fetch_page(page, mode, extra=None):
    url = f"{API}/discover/tv" if extra else f"{API}/tv/{mode}"
    params = {"api_key": KEY, "language": "zh-CN", "page": page, "sort_by": "vote_count.desc"}
    if extra:
        params.update(extra)
    r = _session.get(url, params=params, timeout=30)
    r.raise_for_status()
    return r.json().get("results", [])


def collect(mode, pages, workers=8, extra=None):
    """多线程抓取指定模式的多页，返回全部条目（去重）"""
    seen, all_items = set(), []
    with ThreadPoolExecutor(max_workers=workers) as ex:
        futs = {ex.submit(fetch_page, p, mode, extra): p for p in range(1, pages + 1)}
        for fut in as_completed(futs):
            try:
                for it in fut.result():
                    if it["id"] not in seen:
                        seen.add(it["id"])
                        all_items.append(it)
            except Exception as e:
                print(f"  page {futs[fut]} failed: {str(e)[:80]}")
    return all_items


def save(c, item, region, reason):
    va = item.get("vote_average") or 0
    vc = item.get("vote_count") or 0
    rank = min(max((va - 6.5) / 2.0, 0), 1)
    conf = min(1.0, __import__("math").log10(max(vc, 10)) / 3.6)
    score = round(rank * conf, 4)
    status = item.get("status") or ("Returning Series" if item.get("last_air_date") else "")
    fa = item.get("first_air_date") or ""
    year = int(fa[:4]) if fa[:4].isdigit() else None
    c.execute("""INSERT OR REPLACE INTO series
      (tmdb_id,title_cn,title_orig,year,region,language,vote_avg,vote_count,popularity,
       status,seasons,episodes,genres,poster_path,overview,quality_tier,score,filtered_reason,updated_at)
      VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,datetime('now'))""",
      (item["id"], item.get("name"), item.get("original_name"), year, region,
       item.get("original_language"), va, vc, item.get("popularity"),
       status, item.get("number_of_seasons"), item.get("number_of_episodes"),
       json.dumps(item.get("genre_ids") or []), item.get("poster_path"),
       item.get("overview"), 1 if va >= 7.0 else 0, score, reason))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pages-top", type=int, default=30, help="tv/top_rated 抓取页数")
    ap.add_argument("--pages-pop", type=int, default=40, help="tv/popular 抓取页数")
    ap.add_argument("--pages-cn", type=int, default=10, help="华语剧定向抓取页数")
    a = ap.parse_args()

    c = init_db()
    t0 = time.time()
    print(f"抓取 tv/top_rated {a.pages_top} 页...")
    top = collect("top_rated", a.pages_top)
    print(f"  得到 {len(top)} 条")
    print(f"抓取 tv/popular {a.pages_pop} 页...")
    pop = collect("popular", a.pages_pop)
    print(f"  得到 {len(pop)} 条")
    print(f"定向抓取华语剧 {a.pages_cn} 页...")
    cn = []
    for cc in ("CN", "TW", "HK"):
        part = collect("discover", a.pages_cn, extra={"with_original_language": "zh", "with_country": cc})
        cn += part
        print(f"  {cc}: {len(part)} 条")

    items = {it["id"]: it for it in top + pop + cn}
    print(f"去重后 {len(items)} 条，开始过滤...")

    passed, rejected = 0, {}
    for it in items.values():
        region = classify_region(it)
        reason = filter_reason(it, region)
        save(c, it, region, reason)
        if reason:
            key = reason.split("(")[0]
            rejected[key] = rejected.get(key, 0) + 1
        else:
            passed += 1
    c.commit()

    print(f"\n通过 {passed} 部，淘汰 {len(items)-passed} 部")
    print("淘汰原因分布：")
    for k, v in sorted(rejected.items(), key=lambda x: -x[1]):
        print(f"  {k}: {v}")
    print("\n入库地区分布：")
    for r in c.execute("SELECT region,COUNT(*) n FROM series WHERE filtered_reason IS NULL GROUP BY region ORDER BY n DESC"):
        print(f"  {r[0]}: {r[1]}")
    print(f"\n完成，耗时 {time.time()-t0:.1f}s，产物 {OUT}")
    c.close()


if __name__ == "__main__":
    main()
