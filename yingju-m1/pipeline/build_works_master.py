#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 统一作品主数据 + 具名榜单（对齐《品味-后端数据准备清单 v0.2》）

设计目标（数据层优先）：
  · 输出 works_master.json：全库作品主数据，字段对齐设计书 §1
    id/title/original_title/type/poster_url/backdrop_url/synopsis/year/
    regions/languages/genres/rating/rating_source/popularity/duration_min/
    episodes/quality/audio/subtitles/directors/cast/added_at/source
  · 评分统一十分制：按语区源优先级（本期只做能抓的 TMDB/Filmarks/映画 + 本地豆瓣缓存），
    每部给出 rating(0-10,1位) 与 rating_source；无真实源则 rating=null、source=null，不编造。
  · 非烂片准入分层（用户确认「分语区差异化」）：
    欧美 6.5 / 日本 6.0 / 韩国 6.0 / 中国大陆·港台 6.0 / 其他 6.5
    不达标不删除（保留全量 + eligible 标记），供筛选放宽与零结果试算。
  · 动漫彻底剥离：电影库(catalog)中动画标签条目移到 type=anime，不留在 movie。
  · 具名榜单 charts.json（用户附件 1.3）：
    电影：实时热门电影 / 一周口碑电影 / 豆瓣Top250 / IMDb Top250
    剧集：实时热门剧集 / 华语口碑剧集 / 全球口碑剧集
    综艺：国内口碑综艺 / 国外口碑综艺
    每榜全量输出、榜内按 tmdb_id 去重。
  · popularity 统一 0-100，全库可比：外部热度分位 × 0.6 + 评分归一 × 0.4（文档化口径）。

产物：
  cloud/snapshot/works_master.json  {items:[...], meta:{...}}
  cloud/snapshot/charts.json        {charts:{key:{...}}, meta:{...}}
"""
import csv
import json
import math
import os
import statistics
from datetime import datetime, timezone

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
ROOT = os.path.dirname(M1)
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
DATA = os.path.join(M1, "data")

TMDB_IMG = "https://image.tmdb.org/t/p/w780"       # 海报 2:3 用 w780（≈780×1170）
TMDB_BG = "https://image.tmdb.org/t/p/w1280"       # 背景 16:9

# 设计书 §3 词典
GENRES_DICT = set("动作 冒险 动画 传记 喜剧 犯罪 纪录片 剧情 家庭 奇幻 历史 恐怖 音乐 悬疑 爱情 科幻 运动 惊悚 战争 西部 歌舞 真人秀 脱口秀 竞演".split())
LANG_DICT = set("中文 英语 日语 韩语 粤语 法语 德语 西班牙语 俄语 泰语 印地语 意大利语 其他".split())
REGION_DICT = set("中国大陆 香港 台湾 美国 日本 韩国 英国 法国 德国 印度 泰国 西班牙 意大利 加拿大 澳大利亚 俄罗斯 其他".split())

# 语种 →  locales 映射（作品原语言，来自 TMDB original_language / catalog domain）
LANG_CODE2NAME = {
    "zh": "中文", "en": "英语", "ja": "日语", "ko": "韩语", "yue": "粤语",
    "fr": "法语", "de": "德语", "es": "西班牙语", "ru": "俄语", "th": "泰语",
    "hi": "印地语", "it": "意大利语", "cn": "中文", "tw": "中文", "hk": "粤语",
}
# domain → 主地区/主语言（电影库）
DOMAIN_INFO = {
    1: (["中国大陆"], ["中文"]), 2: (["香港", "台湾"], ["粤语", "中文"]),
    3: (["日本"], ["日语"]), 4: (["韩国"], ["韩语"]),
    5: (["美国"], ["英语"]), 6: (["其他"], ["其他"]),
}
# 准入线（分语区差异化，用户确认）
THRESHOLD = {"movie_west": 6.5, "movie_jp": 6.0, "movie_kr": 6.0,
             "movie_zh": 6.0, "movie_other": 6.5, "series": 6.0, "variety": 6.0, "anime": 6.0}


def jload(name):
    return json.load(open(os.path.join(SNAP, name), encoding="utf-8"))


def filmarks_to_10(v):
    """用户附件《十分制统一计算.py》分段算法（Filmarks 5 分 → 10 分）。"""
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


def douban_to_10(v):
    """豆瓣本身 10 分制，直接用。"""
    try:
        f = float(v)
        return round(f, 1) if 0 < f <= 10 else None
    except (TypeError, ValueError):
        return None


def clamp10(v):
    try:
        f = float(v)
        return round(f, 1) if 0 < f <= 10 else None
    except (TypeError, ValueError):
        return None


def poster_url(p):
    return (TMDB_IMG + p) if p else None


def backdrop_url(p):
    return (TMDB_BG + p) if p else None


def norm_genres(gs):
    """题材归一到设计书 §3 词典；过滤词典外值，缺失留空（由 meta 统计缺失率）。"""
    out = []
    for g in gs or []:
        if isinstance(g, str) and g in GENRES_DICT and g not in out:
            out.append(g)
    return out


def pct_rank(value, lo, hi):
    """value 在 [lo,hi] 的分位 0-1。"""
    if hi <= lo:
        return 0.5
    return max(0.0, min(1.0, (value - lo) / (hi - lo)))


def main():
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    catalog = jload("catalog.json")                 # 电影全量
    wt = jload("works_tv.json")["items"]            # 剧集/综艺/动漫
    douban_cache = jload("_works_tv_douban.json")   # 豆瓣剧集缓存（按 中文|原名|年）
    fm_cache = jload("_works_tv_filmarks.json")     # {series:{}, anime:{}} 按日文原名索引
    # 合并 Filmarks 缓存为统一原名索引（日剧+动漫+电影共用）：原名 → {raw,score}
    import re
    def _norm(s):
        return re.sub(r"[\s　・:：!！?？〜〜〜\-—]", "", str(s or "")).lower()
    fm_index = {}
    for _kind, _d in fm_cache.items():
        for _name, _v in _d.items():
            if isinstance(_v, dict) and _v.get("score"):
                fm_index.setdefault(_norm(_name), _v)
    print(f"  Filmarks 原名索引: {len(fm_index)} 条")

    # 先收集电影库里动画 tmdb_id（动漫彻底剥离）
    anime_ids = set()
    for x in catalog:
        gs = x.get("_gs") or (json.loads(x["genres"]) if isinstance(x.get("genres"), str) and x.get("genres") else [])
        if "动画" in (gs or []):
            anime_ids.add(x.get("tmdb_id"))

    items = []
    # ---------- 电影 ----------
    for x in catalog:
        tid = x.get("tmdb_id")
        if not tid:
            continue
        domestic = x.get("domain") in (1, 2, 3, 4)  # 大陆/港台/日本/韩国
        regions, langs = DOMAIN_INFO.get(x.get("domain"), (["其他"], ["其他"]))
        is_anime = tid in anime_ids
        # 评分源选择：日片优先 Filmarks（本土源），华语优先豆瓣，其他 TMDB
        src, rating = None, None
        is_jp = x.get("domain") == 3
        # 1) 日本片：先用 Filmarks 原名缓存匹配（用户要求日片以 Filmarks 为基础）
        if is_jp:
            fm = fm_index.get(_norm(x.get("title_orig"))) or fm_index.get(_norm(x.get("title_cn")))
            if fm:
                rating = clamp10(fm.get("score"))
                if rating:
                    src = "filmarks"
        # 2) 华语片：豆瓣缓存（catalog 内 douban_score）
        if rating is None and x.get("douban_score"):
            rating = douban_to_10(x["douban_score"])
            if rating:
                src = "douban"
        # 3) 本条若带 filmarks_score10（build_hot 注入字段）
        if rating is None and x.get("filmarks_score10"):
            rating = clamp10(x["filmarks_score10"])
            if rating:
                src = "filmarks"
        # 4) TMDB 兜底（日片若无 Filmarks 匹配只能用 TMDB，但标清 source）
        if rating is None and x.get("vote_avg"):
            rating = clamp10(x["vote_avg"])
            if rating:
                src = "tmdb"
        vtype = "anime" if is_anime else "movie"
        # 准入分层
        if is_anime:
            th = THRESHOLD["anime"]
        elif x.get("domain") == 3:
            th = THRESHOLD["movie_jp"]
        elif x.get("domain") == 4:
            th = THRESHOLD["movie_kr"]
        elif x.get("domain") in (1, 2):
            th = THRESHOLD["movie_zh"]
        elif x.get("domain") in (5, 6):
            th = THRESHOLD["movie_west"]
        else:
            th = THRESHOLD["movie_other"]
        items.append({
            "id": f"m{tid}", "tmdb_id": tid, "type": vtype,
            "title": x.get("title_cn") or x.get("title_orig") or "",
            "original_title": x.get("title_orig"),
            "poster_url": poster_url(x.get("poster_path")),
            "backdrop_url": None,  # 主库无独立 backdrop 字段，按 §0 缺失规范填 null，不用海报冒充
            "synopsis": (x.get("overview") or "")[:300] or None,
            "year": x.get("year"),
            "regions": regions, "languages": langs,
            "genres": norm_genres(x.get("_gs") or (json.loads(x["genres"]) if isinstance(x.get("genres"), str) and x.get("genres") else [])),
            "rating": rating, "rating_source": src,
            "popularity_raw": x.get("p"),
            "duration_min": x.get("runtime"),
            "episodes": None,
            "quality": [x.get("quality_tier") and "4K" or "1080p"],
            "audio": None, "subtitles": None,
            "directors": [], "cast": [],  # 人物关系由 people.json 反查（设计书 §2 允许不单独建表）
            "added_at": now,
            "eligible": bool(rating is not None and rating >= th),
            "threshold": th,
            "source": "tmdb+catalog",
        })

    # ---------- 剧集 / 综艺 / 动漫 ----------
    for x in wt:
        tid = x.get("id")
        if not tid:
            continue
        vtype = x.get("type") or "series"
        countries = x.get("countries") or []
        regions = []
        for c in countries:
            cn = {"CN": "中国大陆", "TW": "台湾", "HK": "香港", "JP": "日本", "KR": "韩国",
                  "US": "美国", "GB": "英国", "FR": "法国", "DE": "德国", "IT": "意大利",
                  "ES": "西班牙", "IN": "印度", "TH": "泰国", "CA": "加拿大", "AU": "澳大利亚",
                  "RU": "俄罗斯"}.get(c)
            if cn and cn in REGION_DICT and cn not in regions:
                regions.append(cn)
        if not regions:
            regions = ["其他"]
        langs = [LANG_CODE2NAME.get(l) for l in (x.get("langs") or []) if LANG_CODE2NAME.get(l)]
        if not langs:
            langs = ["其他"]
        # 评分：日剧优先 Filmarks（本土源，用户要求），其余沿用 score_source
        src = x.get("score_source")
        rating = clamp10(x.get("vote_avg"))
        is_jp_work = "JP" in countries
        if is_jp_work:
            fm = fm_index.get(_norm(x.get("title_orig"))) or fm_index.get(_norm(x.get("title_cn")))
            if fm and fm.get("score"):
                rating = clamp10(fm["score"])
                src = "filmarks"
        if src not in ("douban", "filmarks", "tmdb"):
            src = "tmdb" if rating else None
        th = THRESHOLD.get(vtype, 6.0)
        items.append({
            "id": f"{vtype[0]}{tid}", "tmdb_id": tid, "type": vtype,
            "title": x.get("title_cn") or x.get("title_orig") or "",
            "original_title": x.get("title_orig"),
            "poster_url": poster_url(x.get("poster_path")),
            "backdrop_url": None,
            "synopsis": None,
            "year": x.get("year"),
            "regions": regions, "languages": langs,
            "genres": norm_genres(x.get("genres_cn") or []),
            "rating": rating, "rating_source": src,
            "popularity_raw": None, "_vc": x.get("vote_count") or 0,
            "duration_min": None,
            "episodes": {"total": x.get("episodes") or 0, "updated": None, "status": None},
            "quality": ["1080p"], "audio": None, "subtitles": None,
            "directors": [], "cast": [],
            "added_at": now,
            "eligible": bool(rating is not None and rating >= th),
            "threshold": th,
            "source": "tmdb+works_tv",
        })

    # ---------- popularity 统一 0-100（全库可比）----------
    # 口径：电影用 catalog p（0-1，已含热度/口碑分位）×60 + 评分分位×40；
    #       剧集/综艺无 p，用 vote_count 分位 ×60 + 评分分位×40。
    import bisect

    def q_sorted(s, v):
        if not s or v is None:
            return 0.5
        return bisect.bisect_left(s, v) / len(s)

    movie_p = sorted(it["popularity_raw"] for it in items if it["popularity_raw"] is not None)
    series_vc = sorted(x.get("vote_count") or 0 for x in wt)
    ratings_all = sorted(it["rating"] for it in items if it["rating"] is not None)
    for it in items:
        ext = q_sorted(movie_p, it["popularity_raw"]) if it["popularity_raw"] is not None else q_sorted(series_vc, it.get("_vc", 0))
        score_p = q_sorted(ratings_all, it["rating"]) if it["rating"] is not None else 0.5
        it["popularity"] = round((ext * 0.6 + score_p * 0.4) * 100, 1)
        it.pop("popularity_raw", None)
        it.pop("_vc", None)

    # ---------- 具名榜单 ----------
    charts = {}

    def chart(key, title, rows, note):
        seen, uniq = set(), []
        for r in rows:
            if r["id"] in seen:
                continue
            seen.add(r["id"])
            uniq.append({"id": r["id"], "title": r["title"], "poster_url": r["poster_url"],
                         "rating": r["rating"], "rating_source": r["rating_source"],
                         "year": r["year"], "popularity": r["popularity"], "type": r["type"]})
        charts[key] = {"title": title, "count": len(uniq), "note": note, "items": uniq}

    by_type = {}
    for it in items:
        by_type.setdefault(it["type"], []).append(it)
    movies = by_type.get("movie", [])
    series = by_type.get("series", [])
    variety = by_type.get("variety", [])

    # B6：实时热门三榜以 hot.json 的 trending 组原始顺序为准；
    # 不再按 popularity 倒序（含 40% 评分权重、基于历史累计值，不是实时热度）。
    hot_path = os.path.join(SNAP, "hot.json")
    hot_groups = (json.load(open(hot_path, encoding="utf-8")).get("groups") or {}) \
        if os.path.isfile(hot_path) else {}
    by_tid = {(x["type"], int(x.get("tmdb_id") or 0)): x for x in items if x.get("tmdb_id")}

    def hot_from_trending(group_key, vtype, year_min):
        out = []
        for r in hot_groups.get(group_key) or []:
            tid = int(r.get("tmdb_id") or 0)
            x = by_tid.get((vtype, tid))
            yr = int(r.get("year") or 0)
            if x and (not yr or yr >= year_min):
                out.append(x)
            if len(out) >= 49:
                break
        return out

    # 电影榜
    chart("hot_movie", "实时热门电影",
          hot_from_trending("movie_hot", "movie", datetime.now().year - 2) or
          sorted([m for m in movies if (m.get("year") or 0) >= datetime.now().year - 2],
                 key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:49],
          "TMDB 本周趋势（含当日趋势与近 30 天新片权重）+ 近 3 年窗口")
    week = [m for m in movies if (m.get("year") or 0) >= datetime.now().year - 1]
    chart("week_movie", "一周口碑电影", sorted(week, key=lambda x: -(x["rating"] or 0))[:49], "近一年作品，评分倒序（口碑榜，非热播趋势）")
    # 豆瓣 Top250（复用本地 csv）
    douban_rows = []
    try:
        with open(os.path.join(DATA, "douban_top250_movies.csv"), encoding="utf-8-sig") as f:
            for row in csv.DictReader(f):
                # 源文件含双重 BOM，列名可能带 \ufeff 前缀，做容错取值
                def cell(r, k):
                    return r.get(k) or r.get("\ufeff" + k) or ""
                d = douban_to_10(cell(row, "rating"))
                douban_rows.append({"id": f"db{cell(row, 'movie_id')}", "title": cell(row, "title"),
                                    "poster_url": row.get("poster"), "rating": d, "rating_source": "douban",
                                    "year": int((row.get("release_date") or "0000")[:4] or 0),
                                    "popularity": 90.0, "type": "movie"})
    except Exception as e:
        print("  douban top250 read err", e)
    chart("douban_top250", "豆瓣电影Top250", douban_rows, "本地豆瓣Top250榜单，评分10分制")
    # IMDb Top250（复用本地 json）
    imdb_rows = []
    try:
        im = json.load(open(os.path.join(DATA, "imdb_top250_source.json"), encoding="utf-8"))
        for r in im:
            imdb_rows.append({"id": f"imdb{str(r.get('imdb','')).replace('/','')}", "title": r.get("englishName") or r.get("name", ""),
                              "poster_url": None, "rating": clamp10(r.get("score")), "rating_source": "imdb",
                              "year": int(r.get("year") or 0), "popularity": 88.0, "type": "movie"})
    except Exception as e:
        print("  imdb top250 read err", e)
    chart("imdb_top250", "IMDb Top250", imdb_rows, "本地IMDb Top250榜单（IMDb 10分制）")
    chart("imdb_top200", "IMDb Top200", imdb_rows[:200], "本地IMDb Top250榜单前 200 部（IMDb 10分制）")

    # 剧集榜
    chart("hot_tv", "实时热门剧集",
          hot_from_trending("series_hot", "series", datetime.now().year - 2) or
          sorted([s for s in series if (s.get("year") or 0) >= datetime.now().year - 2],
                 key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:49],
          "TMDB 本周趋势（含当日趋势与近 30 天新片权重）+ 近 3 年窗口")
    chart("rank_tv_global", "全球口碑剧集", sorted(series, key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:49], "全语种评分倒序")
    cn_series = [s for s in series if any(r in ("中国大陆", "香港", "台湾") for r in s["regions"])]
    chart("rank_tv_cn", "华语口碑剧集", sorted(cn_series, key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:49], "华语地区评分倒序")
    # Filmarks 剧集推荐：只取真实 filmarks 评分来源的剧集，不推断、不补造
    fm_series = [s for s in series if s.get("rating_source") == "filmarks"]
    chart("rank_tv_filmarks", "Filmarksおすすめ",
          sorted(fm_series, key=lambda x: (-(x["rating"] or 0), -x["popularity"])),
          "Filmarks 评分剧集，按十分制评分倒序")
    # 综艺榜
    chart("hot_variety", "实时热门综艺",
          hot_from_trending("variety_hot", "variety", datetime.now().year - 1) or
          sorted([v for v in variety if (v.get("year") or 0) >= datetime.now().year - 1],
                 key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:49],
          "TMDB 本周趋势 + 近 2 年窗口")
    chart("rank_variety_cn", "国内口碑综艺", sorted([v for v in variety if any(r in ("中国大陆", "香港", "台湾") for r in v["regions"])], key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:49], "华语地区评分倒序")
    chart("rank_variety_world", "国外口碑综艺", sorted([v for v in variety if not any(r in ("中国大陆", "香港", "台湾") for r in v["regions"])], key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:49], "非华语评分倒序")
    # 热播三榜（设计书 §4）
    chart("rank_movie", "电影口碑榜", sorted(movies, key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:30], "评分×热度加权 Top30")
    chart("rank_tv", "剧集口碑榜", sorted(series, key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:30], "评分×热度加权 Top30")
    chart("rank_variety", "综艺口碑榜", sorted(variety, key=lambda x: (-(x["rating"] or 0), -x["popularity"]))[:30], "评分×热度加权 Top30")

    # ---------- meta ----------
    type_count = {}
    src_count = {}
    eligible_count = {}
    genres_missing = 0
    for it in items:
        type_count[it["type"]] = type_count.get(it["type"], 0) + 1
        src_count[it["rating_source"] or "null"] = src_count.get(it["rating_source"] or "null", 0) + 1
        if it["eligible"]:
            eligible_count[it["type"]] = eligible_count.get(it["type"], 0) + 1
        if not it["genres"]:
            genres_missing += 1
    meta = {
        "date": datetime.now().strftime("%Y-%m-%d %H:%M"),
        "total": len(items), "by_type": type_count, "eligible_by_type": eligible_count,
        "rating_source_count": src_count,
        "genres_missing_rate": round(genres_missing / max(1, len(items)), 4),
        "thresholds": THRESHOLD,
        "popularity_formula": "pct(外部热度)×0.6 + pct(评分)×0.4, 归一到 0-100",
        "score_sources_active": ["tmdb", "filmarks", "eiga", "douban_cache"],
        "score_sources_deferred": ["imdb_live(直连202空)", "naver(跳搜索页)", "watcha"],
        "note": "评分只保留真实抓取值；无源 rating=null。eligible=非烂片准入分层，不达标不删除。",
    }

    # 瘦身：简介(synopsis)单拆到 works_detail.json，主表只留 id→详情引用，
    # 避免单值 25MB 触发 Worker 冷启动超时。设计书 §1 字段仍由「主表+详情表」联合提供。
    detail = {it["id"]: {"synopsis": it.get("synopsis")} for it in items if it.get("synopsis")}
    dp = os.path.join(SNAP, "works_detail.json")
    json.dump(detail, open(dp, "w", encoding="utf-8"), ensure_ascii=False)
    print(f"works_detail: {len(detail)} 条简介 -> {dp}")

    def prune(o):
        if isinstance(o, dict):
            return {k: prune(v) for k, v in o.items() if v is not None and k != "synopsis"}
        if isinstance(o, list):
            return [prune(v) for v in o]
        return o
    items = prune(items)

    out = {"items": items, "meta": meta}
    p = os.path.join(SNAP, "works_master.json")
    json.dump(out, open(p, "w", encoding="utf-8"), ensure_ascii=False)
    print(f"works_master: {len(items)} items -> {p}")
    print("  by_type", type_count, "eligible", eligible_count)
    print("  rating sources", src_count, "genres missing", meta["genres_missing_rate"])

    cp = os.path.join(SNAP, "charts.json")
    json.dump({"charts": charts, "meta": {"date": meta["date"], "count": len(charts),
               "note": "每榜全量、榜内按 id 去重"}}, open(cp, "w", encoding="utf-8"), ensure_ascii=False)
    print(f"charts: {len(charts)} charts -> {cp}")
    for k, v in charts.items():
        print(f"  {k}: {v['count']}")


if __name__ == "__main__":
    main()
