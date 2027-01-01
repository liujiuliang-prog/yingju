#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""每日热播趋势 + 口碑榜单快照（hot.json）。

热播口径（2026-12-08 重做）：热播不是经典口碑榜，而是「最近正在被 watched 的作品」。
主源：TMDB trending/*/week（一周趋势）+ 美 en / 日 ja / 华 zh / 韩 ko 四个语区的
discover/*?sort_by=popularity.desc（近年份窗口）；日剧趋势额外用 Filmarks trend 对齐。
辅助：本地 light.json / works_tv.json 对齐中文片名与豆瓣/本地统一评分。
输出：cloud/snapshot/hot.json；Worker 通过 /v1/hot?group= 提供给网站与 TV 端 Spider。

口碑榜（movie_rank / series_rank / variety_rank）保留原来的高分经典逻辑，
不与热播混用，避免《霸王别姬》《火线》这类老片进入「热播」。

注意：豆瓣实时榜近年只覆盖华语市场且大量未评分新片，作为唯一热播源会导致
「热播电影只有 7 部、电视剧只有中国 4 部」。本版以 TMDB 全球趋势为主，
豆瓣只作为本地评分补充，不再决定条目数量。
"""
import json
import os
import re
import html as html_mod
import time
from datetime import datetime, timedelta

import requests

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
OUT = os.path.join(SNAP, "hot.json")
CFG = os.path.join(ROOT, "yingju-m1", "config.env")
TMDB_IMG = "https://image.tmdb.org/t/p/w342"
UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124 Safari/537.36"}

GENRE_CN = {28: "动作", 12: "冒险", 16: "动画", 35: "喜剧", 80: "犯罪", 99: "纪录片",
            18: "剧情", 10751: "家庭", 14: "奇幻", 36: "历史", 27: "恐怖", 10402: "音乐",
            9648: "悬疑", 10749: "爱情", 878: "科幻", 10770: "电视电影", 53: "惊悚",
            10752: "战争", 37: "西部", 10759: "动作冒险", 10762: "儿童", 10763: "新闻",
            10764: "真人秀", 10765: "科幻奇幻", 10766: "肥皂剧", 10767: "脱口秀",
            10768: "战争政治"}

# 热播窗口：以「最近」为硬约束， trending/week 也要过年份闸。
# 电影/剧集放宽到近 3 年（含当年），综艺只取近 2 年，避免老综艺靠长尾热度混进来。
NOW_YEAR = datetime.now().year
HOT_YEAR_MIN = NOW_YEAR - 2
VARIETY_YEAR_MIN = NOW_YEAR - 1
HOT_DATE_MIN = f"{HOT_YEAR_MIN}-01-01"
VARIETY_DATE_MIN = f"{VARIETY_YEAR_MIN}-01-01"

# group -> 一组 (path, extra_params, channel, 限制类型, 页数)
# 热播只用 trending/week 与分语区 popularity/discover；不再用 popular（会带老片）。
# 口碑榜 movie_rank/series_rank/variety_rank 仍保留高分经典逻辑，与热播彻底分开。
GROUPS = {
    "movie_hot": [
        ("trending/movie/week", {}, "movie", None, 2),
        # 2.62-1 重开 / liu 8283281985 方案 (c)：week 之外引入当日趋势，
        # 与近 30 天新片权重叠加，解决「每天重拉但前 20 仍是上周旧批」。
        ("trending/movie/day", {}, "movie", None, 2),
        # 美 / 日 / 华 / 韩四语区趋势合集；每个语区独立配额，防止英语片占满整页。
        ("discover/movie", {"with_original_language": "en", "sort_by": "popularity.desc",
                            "primary_release_date.gte": HOT_DATE_MIN}, "movie", None, 3),
        ("discover/movie", {"with_original_language": "ja", "sort_by": "popularity.desc",
                            "primary_release_date.gte": HOT_DATE_MIN}, "movie", None, 3),
        ("discover/movie", {"with_original_language": "zh", "sort_by": "popularity.desc",
                            "primary_release_date.gte": HOT_DATE_MIN}, "movie", None, 3),
        ("discover/movie", {"with_original_language": "ko", "sort_by": "popularity.desc",
                            "primary_release_date.gte": HOT_DATE_MIN}, "movie", None, 3),
    ],
    "series_hot": [
        ("trending/tv/week", {}, "series", "no_anime", 2),
        ("trending/tv/day", {}, "series", "no_anime", 2),
        ("discover/tv", {"with_original_language": "en", "sort_by": "popularity.desc",
                         "first_air_date.gte": HOT_DATE_MIN}, "series", "no_anime", 3),
        ("discover/tv", {"with_original_language": "ja", "sort_by": "popularity.desc",
                         "first_air_date.gte": HOT_DATE_MIN}, "series", "no_anime", 3),
        ("discover/tv", {"with_original_language": "ko", "sort_by": "popularity.desc",
                         "first_air_date.gte": HOT_DATE_MIN}, "series", "no_anime", 3),
        ("discover/tv", {"with_original_language": "zh", "sort_by": "popularity.desc",
                         "first_air_date.gte": HOT_DATE_MIN}, "series", "no_anime", 3),
    ],
    "variety_hot": [
        # 综艺没有独立 trending 接口，用 trending/tv/week 过滤真人秀/脱口秀 + 近两年窗口。
        ("trending/tv/week", {}, "variety", "variety_only", 5),
        ("discover/tv", {"with_original_language": "en", "with_genres": "10764|10767",
                         "sort_by": "popularity.desc", "first_air_date.gte": VARIETY_DATE_MIN}, "variety", None, 3),
        ("discover/tv", {"with_original_language": "ja", "with_genres": "10764|10767",
                         "sort_by": "popularity.desc", "first_air_date.gte": VARIETY_DATE_MIN}, "variety", None, 3),
        ("discover/tv", {"with_original_language": "zh", "with_genres": "10764|10767",
                         "sort_by": "popularity.desc", "first_air_date.gte": VARIETY_DATE_MIN}, "variety", None, 3),
        ("discover/tv", {"with_original_language": "ko", "with_genres": "10764|10767",
                         "sort_by": "popularity.desc", "first_air_date.gte": VARIETY_DATE_MIN}, "variety", None, 3),
    ],
    "movie_rank": [
        ("discover/movie", {"sort_by": "vote_average.desc", "vote_count.gte": "2000"}, "movie", None, 2),
    ],
    "series_rank": [
        ("discover/tv", {"sort_by": "vote_average.desc", "vote_count.gte": "2000"}, "series", "no_anime", 2),
    ],
    "variety_rank": [
        ("discover/tv", {"with_genres": "10764|10767", "sort_by": "vote_average.desc",
                         "vote_count.gte": "500"}, "variety", None, 2),
    ],
    "anime_hot": [
        ("discover/tv", {"with_genres": "16", "sort_by": "popularity.desc",
                         "first_air_date.gte": HOT_DATE_MIN}, "anime", None, 2),
        ("trending/tv/week", {}, "anime", "anime_only", 1),
    ],
    "filmarks_hot": [
        ("discover/movie", {"with_original_language": "ja", "sort_by": "popularity.desc",
                            "primary_release_date.gte": HOT_DATE_MIN}, "movie", None, 2),
    ],
}
MAX_ROWS = 60      # 每组上限，避免 TV 端翻页过长
MIN_SCORE = 6.0


def api_key():
    if not os.path.isfile(CFG):
        return ""
    for line in open(CFG, encoding="utf-8"):
        if line.strip().startswith("TMDB_API_KEY="):
            return line.strip().split("=", 1)[1].strip().strip('"').strip("'")
    return ""


FILMARKS_TREND_URL = "https://filmarks.com/list-drama/trend"


def filmarks_to_10(score_5):
    """Filmarks 5 分制 → 十分制（用户附件《十分制统一计算.py》原算法，与 build_works_tv.py 一致）。

    ≥4×2、3–3.9×1.8+0.8、2–2.9×1.6+1.4、<2×1.5+1.6。
    注意：Filmarks 3 分即算不错 → 换算 6.2 分，正好过本站 6 分准入门槛。
    """
    if score_5 is None:
        return None
    s = max(0.0, min(5.0, float(score_5)))
    if s >= 4.0:
        result = s * 2.0
    elif s >= 3.0:
        result = s * 1.8 + 0.8
    elif s >= 2.0:
        result = s * 1.6 + 1.4
    else:
        result = s * 1.5 + 1.6
    return round(min(10.0, max(0.0, result)), 1)


def filmarks_scores(html):
    """从 trend 页每个 cassette 解析 {标题: (5分制评分, 是否日本制作)}。"""
    out = {}
    for b in html.split('class="p-content-cassette"')[1:]:
        hm = re.search(r"<h[1-4][^>]*>(.*?)</h[1-4]>", b, re.S)
        if not hm:
            continue
        title = html_mod.unescape(re.sub(r"<[^>]+>", "", hm.group(1)).strip())
        if not title:
            continue
        rm = re.search(r"p-content-cassette__rate.*?c-rating__score[^>]*>([^<]+)<", b, re.S)
        try:
            score = float(rm.group(1).strip()) if rm else None
        except (ValueError, AttributeError):
            score = None
        jp = "/country/144" in b
        out[title] = (score, jp)
    return out


def split_season(name):
    """把 Filmarks 榜单标题拆成 (主剧名, 季号, 展示标题)。

    Filmarks 用「VIVANT 第2シーズン」「ロキ シーズン2」标注续季，而 TMDB 里这些
    多半不是独立剧集（VIVANT 本体 218038 下挂 season 2）。旧逻辑整名精确匹配失败
    就直接丢弃，导致「今年最热的 VIVANT 2」缺席。这里拆出主剧名回退匹配主剧，
    再用季信息补全年份/海报，保证续季作品能上榜。
    """
    m = re.search(r"^(.*?)\s*第\s*(\d+)\s*シーズン\s*$", name)
    if m:
        base, season = m.group(1).strip(), int(m.group(2))
        return base, season, f"{base} 第{season}季"
    m = re.search(r"^(.*?)\s*シーズン\s*(\d+)\s*$", name)
    if m:
        base, season = m.group(1).strip(), int(m.group(2))
        return base, season, f"{base} 第{season}季"
    return name, 0, name


def season_meta(key, tmdb_id, season):
    """查 TMDB /tv/{id}/season/{n} 拿该季首播日期与海报；失败返回空 dict。"""
    if not season:
        return {}
    try:
        d = requests.get(f"https://api.themoviedb.org/3/tv/{tmdb_id}/season/{season}",
                         params={"api_key": key, "language": "ja-JP"},
                         headers=UA, timeout=12).json()
        return d if isinstance(d, dict) else {}
    except Exception:
        return {}


def filmarks_trend(key, year_min=None):
    """抓取 Filmarks「今話題のおすすめドラマ」榜，按名次返回日本剧 TMDB 条目。

    Filmarks 是日本本土最权威的剧集口碑/热度榜，TMDB 全球 popularity 榜被美韩剧
    与动画占据，无法代表「今年日本热播剧」。这里以 Filmarks JSON-LD ItemList 为准，
    用 TMDB search/tv 把日文原名对齐到 tmdb_id，再拉详情补全海报/简介/评分/国别。
    只保留首播年份 >= year_min 的剧（默认今年），保证「今年」语义。
    续季（VIVANT 第2シーズン等）拆主剧名匹配 + 季接口补年份/海报，不再漏掉。
    """
    if year_min is None:
        year_min = datetime.now().year
    out = []
    try:
        r = requests.get(FILMARKS_TREND_URL, headers=UA, timeout=20)
        r.raise_for_status()
        blocks = re.findall(r'<script type="application/ld\+json">(.*?)</script>', r.text, re.S)
        listing = []
        for b in blocks:
            try:
                d = json.loads(b)
            except Exception:
                continue
            if d.get("@type") == "ItemList" and d.get("itemListElement"):
                listing = d["itemListElement"]
                break
    except Exception as e:
        print(f"  Filmarks 榜单抓取失败: {str(e)[:70]}", flush=True)
        return out
    # 解析榜单页每部剧的 Filmarks 5 分制评分（作品分，非用户单条评价）
    fm_scores = filmarks_scores(r.text)
    for e in listing:
        name = str(e.get("name") or "").strip()
        pos = int(e.get("position") or 0)
        if not name or not pos:
            continue
        base, season, disp = split_season(name)
        try:
            q = requests.get("https://api.themoviedb.org/3/search/tv",
                             params={"api_key": key, "language": "ja-JP", "query": base},
                             headers=UA, timeout=12).json().get("results") or []
        except Exception:
            continue
        # 必须日语原名精确匹配：Filmarks 是日剧榜，search 兜底会把韩国/美国同名剧
        # （如「完璧な嘘」命中韩剧 라이어、「9時から6時」命中韩剧 나인 투 식스）混进来。
        hit = next((x for x in q if (x.get("name") == base or x.get("original_name") == base)
                    and ("JP" in (x.get("origin_country") or [])
                         or str(x.get("original_language") or "") == "ja")), None)
        if not hit:
            continue
        # 必须是日本产：Filmarks 榜也收录在日播出的韩剧/美剧（ロキ、ライアー等），
        # 它们的 TMDB 日语译名恰好等于日文名，但原产国不是日本，需硬过滤。
        origin = hit.get("origin_country") or []
        if "JP" not in origin and str(hit.get("original_language") or "") != "ja":
            continue
        # 首播年份：续季用该季 air_date（VIVANT 本体 2023，但第2季 2026），
        # 只有季首播落在今年才算「今年热播」，本体老剧不混入。
        yr = int((hit.get("first_air_date") or "0000")[:4] or 0)
        sd = season_meta(key, hit.get("id"), season) if season else {}
        poster = hit.get("poster_path")
        if season:
            air = str(sd.get("air_date") or "")[:4]
            yr = int(air) if air.isdigit() else 0
            if sd.get("poster_path"):
                poster = sd["poster_path"]
        if yr < year_min:
            continue  # 老剧（VIVANT1/最愛/アンナチュラル等）不混入
        # search/tv 已含 origin_country / vote_average / overview / genre_ids，
        # 不再逐部拉详情（36 部串行详情会让构建超过 5 分钟且易触发超时）。
        d = dict(hit)
        d["name"] = disp
        d["first_air_date"] = (sd.get("air_date") or hit.get("first_air_date") or "")
        if poster:
            d["poster_path"] = poster
        # 评分统一十分制：用 Filmarks 真实 5 分按用户附件《十分制统一计算.py》分段换算
        # （≥4×2、3–3.9×1.8+0.8、2–2.9×1.6+1.4、<2×1.5+1.6）。Filmarks 3 分=不错=6.2 分。
        # 不用 TMDB 分（东亚新片常 0 分/失真），也不拍脑袋保底。
        raw5, _jp_flag = fm_scores.get(name, (None, False))
        if raw5 is None:  # 标题可能有全角空格/空白差异，尝试归一化后再匹配
            norm_name = re.sub(r"\s+", "", name)
            for k, v in fm_scores.items():
                if re.sub(r"\s+", "", k) == norm_name:
                    raw5, _jp_flag = v
                    break
        s10 = filmarks_to_10(raw5)
        if s10 is not None:
            d["vote_average"] = s10
            d["_filmarks_raw5"] = raw5
            d["_filmarks_score10"] = s10
            d["_score_source"] = "filmarks"
        d["_filmarks_rank"] = pos       # 保留 Filmarks 名次用于排序/角标
        d["_filmarks_name"] = name
        d["_filmarks_disp"] = disp      # 含季号的展示名（VIVANT 第2季），覆盖本地同名老条目
        out.append(d)
        time.sleep(0.08)
    print(f"  Filmarks trend 命中今年日剧 {len(out)} 部", flush=True)
    return out


def norm(s):
    return re.sub(r"[\s\W_]+", "", str(s or "")).lower()


def load_local():
    """tmdb_id -> 本地中文名 / 统一评分 / 来源。"""
    out = {}
    for fn in ("light.json", "works_tv.json"):
        p = os.path.join(SNAP, fn)
        if not os.path.isfile(p):
            continue
        try:
            for m in json.load(open(p, encoding="utf-8")).get("items", []):
                tid = int(m.get("tmdb_id") or m.get("id") or 0)
                if not tid:
                    continue
                sc = float(m.get("_score") or m.get("vote_avg") or m.get("douban") or 0)
                prev = out.get(tid)
                if not prev or sc > prev.get("score", 0):
                    out[tid] = {"title": m.get("title_cn") or m.get("title") or "",
                                "score": round(sc, 1),
                                "source": m.get("score_src") or m.get("source") or "douban"}
        except Exception as e:
            print(f"  {fn} 读取失败: {e}", flush=True)
    return out


def fetch(path, params, key, page):
    q = {"api_key": key, "language": "zh-CN", "page": page}
    q.update(params)
    r = requests.get("https://api.themoviedb.org/3/" + path, params=q, headers=UA, timeout=20)
    r.raise_for_status()
    return r.json().get("results") or []


def _year_of(x):
    s = str(x.get("release_date") or x.get("first_air_date") or "")[:4]
    return int(s) if s.isdigit() else 0


def to_row(x, channel, order, local):
    tid = int(x.get("id") or 0)
    if not tid:
        return None
    genres = [GENRE_CN.get(g) for g in (x.get("genre_ids") or []) if GENRE_CN.get(g)]
    year = _year_of(x)
    hit = local.get(tid) or {}
    # Filmarks 剧：优先用其真实 5 分→十分制换算分（多源权威评分，用户指定算法）
    score = float(x.get("_filmarks_score10") or 0) or \
            float(hit.get("score") or 0) or round(float(x.get("vote_average") or 0), 1)
    if score < MIN_SCORE:
        return None
    pp = x.get("poster_path")
    countries = list(x.get("origin_country") or [])
    if not countries:
        fallback = {"en": "US", "ja": "JP", "ko": "KR", "zh": "CN", "fr": "FR", "de": "DE",
                    "hi": "IN", "th": "TH", "es": "ES", "it": "IT", "ru": "RU"}.get(
            str(x.get("original_language") or ""), "")
        countries = [fallback] if fallback else []
    # 续季作品用含季号的展示名（VIVANT 第2季），否则会被本地本体中文名覆盖成「VIVANT」
    title = x.get("_filmarks_disp") or hit.get("title") or x.get("title") or x.get("name") or ""
    return {
        "title": title,
        "title_orig": x.get("original_title") or x.get("original_name") or "",
        # 原语言：前端「地区筛选」（华语/日语/韩语/英语…）据此过滤，实现热播分区域
        "lang": str(x.get("original_language") or ""),
        "year": year,
        # 真实上映/首播日期（YYYY-MM-DD）：供「本周／本月／本年」时间段筛选判定，
        # 周档另用 trend_source=trending_week / filmarks_trend，月/年档只用这个真实日期。
        "release_date": str(x.get("release_date") or x.get("first_air_date") or "")[:10],
        "tmdb_id": tid, "channel": channel,
        # 来源优先级：Filmarks 榜单注入条目即使被本地同名库命中 douban 分，也应标 filmarks
        "score": score, "source": x.get("_score_source") or hit.get("source") or "tmdb",
        # 趋势来源：区分 trending/week 与各语区 discover，便于审计「热播是否真趋势」
        "trend_source": x.get("_feed") or "",
        # 多源评分并列：Filmarks 5 分原值 + 统一十分制换算值，主分 source 标明来源
        "filmarks_raw5": x.get("_filmarks_raw5"),
        "filmarks_score10": x.get("_filmarks_score10"),
        "count": int(x.get("vote_count") or 0),
        "poster": (TMDB_IMG + pp) if pp else "",
        "rank": order,
        "overview": x.get("overview") or "",
        "genres": genres,
        # TMDB 电影榜不带 origin_country，用原语言兜底，保证卡片能显示国别。
        "country_names": countries,
        # Filmarks 日本剧热度名次（来自榜单注入，越小越热）；普通条目不带此字段。
        "filmarks_rank": int(x.get("_filmarks_rank") or 0) or None,
        "filmarks_name": x.get("_filmarks_name") or "",
    }


def build_group(specs, key, local, group=""):
    rows, seen = [], set()
    # 热播组一律过年份闸：trending/week 也可能是去年甚至更早的作品，不能例外。
    # 口碑榜（*_rank）不设年份下限，保留经典高分片。
    if group == "variety_hot":
        min_year = VARIETY_YEAR_MIN
    elif group.endswith("_hot"):
        min_year = HOT_YEAR_MIN
    else:
        min_year = 0
    # 全球趋势榜极易被好莱坞占满：给主榜设上限，给美/日/华/韩四语区留位置。
    caps = {}
    if group == "movie_hot":
        caps = {("trending/movie/week", ""): 12, ("trending/movie/day", ""): 20,
                ("discover/movie", "en"): 12, ("discover/movie", "ja"): 12,
                ("discover/movie", "zh"): 12, ("discover/movie", "ko"): 12}
    elif group == "series_hot":
        caps = {("trending/tv/week", ""): 12, ("trending/tv/day", ""): 20,
                ("discover/tv", "en"): 12, ("discover/tv", "ja"): 12,
                ("discover/tv", "zh"): 12, ("discover/tv", "ko"): 12}
    elif group == "variety_hot":
        caps = {("trending/tv/week", ""): 10,
                ("discover/tv", "en"): 12, ("discover/tv", "ja"): 12,
                ("discover/tv", "zh"): 12, ("discover/tv", "ko"): 12}
    for path, params, channel, limit, pages in specs:
        if len(rows) >= MAX_ROWS:
            break
        lang = str(params.get("with_original_language") or "")
        cap = caps.get((path, lang), 999)
        # 2027-01-01：区分 trending/day 与 week，便于审计新增的当日趋势来源
        feed = ("trending_day" if path.endswith("/day") else "trending_week") \
               if path.startswith("trending/") else ("discover_" + lang if lang else "discover")
        ep_count = 0
        for page in range(1, pages + 1):
            try:
                batch = fetch(path, params, key, page)
            except Exception as e:
                print(f"    {path} p{page} 失败: {str(e)[:70]}", flush=True)
                continue
            for x in batch:
                yr = _year_of(x)
                if min_year and (not yr or yr < min_year):
                    continue
                gids = set(x.get("genre_ids") or [])
                if limit == "no_anime" and 16 in gids:
                    continue
                if limit == "anime_only" and 16 not in gids:
                    continue
                if limit == "variety_only" and not (gids & {10764, 10767}):
                    continue
                x = dict(x)
                x["_feed"] = feed
                r = to_row(x, channel, len(rows) + 1, local)
                if not r or r["tmdb_id"] in seen:
                    continue
                seen.add(r["tmdb_id"])
                rows.append(r)
                ep_count += 1
                if ep_count >= cap or len(rows) >= MAX_ROWS:
                    break
            time.sleep(0.12)
            if ep_count >= cap or len(rows) >= MAX_ROWS:
                break
    return rows


def apply_freshness(rows, today=None, recent_days=30, target=7, cap=20):
    """2.62-1 重开（liu 8283281985 方案 c）：trending/day + week 融合后的近 30 天新片权重。

    目标：前 20 中留 6~8 席给近 30 天新片（参考目标，不硬凑）；原前 20 中非新片
    不删除、不推翻，顺延到 21~60 或更靠后位置。排序综合「趋势源原始顺序 + 来源权重
    + 上映时间衰减」，新片在前列均匀分布而非扎堆。
    """
    if not rows:
        return rows
    from datetime import date as _date
    today = today or datetime.now().date()
    if isinstance(today, str):
        today = _date.fromisoformat(today[:10])
    cutoff = today - timedelta(days=recent_days)
    n = len(rows)
    feed_w = {"trending_day": 1.12, "trending_week": 1.08, "filmarks_trend": 1.05}

    def age_bonus(r):
        try:
            d = _date.fromisoformat(str(r.get("release_date") or "")[:10])
        except ValueError:
            return 0.0, False
        if d > today:
            return 0.0, False
        if d >= cutoff:
            # 越新权重越高（0.55 ~ 0.90）
            frac = (d - cutoff).days / max(1, recent_days)
            return 0.55 + 0.35 * frac, True
        delta = (today - d).days
        if delta <= 60:
            return 0.35, False
        if delta <= 90:
            return 0.15, False
        if delta <= 180:
            return 0.05, False
        return 0.0, False

    scored = []
    for i, r in enumerate(rows):
        base = 1.0 - 0.40 * (i / max(1, n - 1))
        bonus, is_recent = age_bonus(r)
        w = feed_w.get(r.get("trend_source") or "", 1.0)
        scored.append((base * w + bonus, is_recent, r))
    scored.sort(key=lambda t: -t[0])
    recent = [r for _, is_r, r in scored if is_r]
    others = [r for _, is_r, r in scored if not is_r]
    # 6~8 席参考目标：真实近 30 天新片不足 6 席时全部上，不无约束硬凑
    n_recent = min(len(recent), 8 if len(recent) >= 8 else target)
    recent = recent[:n_recent]
    k = min(cap, len(scored))
    head = []
    ri = oi = 0
    for pos in range(k):
        want = int((pos + 1) * n_recent / k)
        if ri < n_recent and ri < want:
            head.append(recent[ri])
            ri += 1
        else:
            head.append(others[oi])
            oi += 1
    used = {int(r.get("tmdb_id") or 0) for r in head}
    out = head + [r for _, _, r in scored if int(r.get("tmdb_id") or 0) not in used]
    for i, r in enumerate(out, 1):
        r["rank"] = i
    return out


def main():
    key = api_key()
    if not key:
        raise SystemExit("缺少 TMDB_API_KEY（yingju-m1/config.env）")
    local = load_local()
    groups = {}
    # Filmarks 今年日本热播剧：以日本本土权威榜单为准，注入 series_hot 最前面。
    # 先抓一次供 series_hot 使用；失效时不影响其它分组。
    fm_series = filmarks_trend(key, datetime.now().year)
    for name, specs in GROUPS.items():
        rows = build_group(specs, key, local, name)
        if name == "series_hot" and fm_series:
            seen = {r["tmdb_id"] for r in rows}
            head = []
            # Filmarks 日本剧只作为「日语」配额取前 8 部，VIVANT 2 等据此上榜；
            # 不再把十几部日剧全塞在最前导致「任何语言都是日本剧」。
            for i, x in enumerate(fm_series[:8], 1):
                fx = dict(x)
                fx["_feed"] = "filmarks_trend"
                r = to_row(fx, "series", i, local)
                if not r or r["tmdb_id"] in seen:
                    continue
                seen.add(r["tmdb_id"])
                head.append(r)
            # Filmarks 名次在前，TMDB 全球/韩/华语/英语剧随后；统一重排 rank
            rows = head + rows
            for i, r in enumerate(rows, 1):
                r["rank"] = i
        # 2.62-1 重开：movie_hot / series_hot 引入当日趋势 + 近 30 天新片权重
        if name in ("movie_hot", "series_hot") and rows:
            before = [(r["title"], r.get("release_date"), r.get("trend_source")) for r in rows[:20]]
            rows = apply_freshness(rows)
            after = [(r["title"], r.get("release_date"), r.get("trend_source")) for r in rows[:20]]
            new_in = sum(1 for x in after if x not in before)
            recent_n = sum(1 for r in rows[:20]
                           if (str(r.get("release_date") or "")[:10] >=
                               (datetime.now().date() - timedelta(days=30)).isoformat())
                           and str(r.get("release_date") or "")[:10] <= datetime.now().date().isoformat())
            print(f"    [FRESHNESS] {name} 前20 新进 {new_in} 部，近30天新片 {recent_n} 席", flush=True)
        groups[name] = rows
        print(f"  {name}: {len(rows)} 部（{','.join(s[0] for s in specs)}）", flush=True)
    payload = {"date": datetime.now().strftime("%Y-%m-%d %H:%M"),
               "sources": ["tmdb", "douban", "filmarks"],
               "algorithm": {
                   "hot": "trending/day + trending/week + en/ja/zh/ko popularity in recent years, with 30-day new-release boost",
                   "movie_series_year_min": HOT_YEAR_MIN,
                   "variety_year_min": VARIETY_YEAR_MIN,
                   "recent_days": 30,
                   "recent_target_top20": "6~8 (reference, no hard fill)",
                   "note": "口碑榜与热播分离；热播融合 trending/day 与 week 并叠加近 30 天新片权重（liu 8283281985 方案 c）；年份区间交给筛选，不伪造月/年趋势榜"
               },
               "groups": groups}
    json.dump(payload, open(OUT, "w", encoding="utf-8"), ensure_ascii=False)
    print(f"\n写出 {OUT}（{sum(len(v) for v in groups.values())} 条）", flush=True)


if __name__ == "__main__":
    main()
