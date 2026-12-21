#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 电视剧 / 综艺轻量快照（TMDB discover/tv）

遵循《影视筛选逻辑设计文档 v1.1》与本轮需求：
  · 电视剧 with_type=4（Scripted），综艺 with_type=3|5（Reality / Talk）
  · 评分下限 6.0，票数门槛：剧集 >=30，综艺 >=10
  · 题材：TMDB 原生 16 类 + 关键词补细分（爱情/武侠/古装/恐怖/惊悚/灾难/传记/音乐/歌舞），
    统一映射为「展示题材」ID，支持「其它」兜底；「不限」= 清空题材筛选（前端语义）
  · 国别：扩展到全球主要国家并按洲分级；中港台美日韩单列置顶
  · 日韩中按国家深抓更多页，扩大覆盖（本地无 filmarks/naver/收视率源，仍以 TMDB+门槛为准）
  · 默认按 popularity 排序

产物：cloud/snapshot/works_tv.json（单 key）
"""
import argparse
import concurrent.futures as cf
import json
import os
import re
from html import unescape
import sqlite3
import time

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
ROOT = os.path.dirname(M1)
CFG = os.path.join(M1, "config.env")
SERIES_DB = os.path.join(M1, "data", "series.db")
OUT = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "works_tv.json")
API = "https://api.themoviedb.org/3"

# ---------------- 展示题材体系 ----------------
# 展示题材 ID 从 10001 起，避免与 TMDB 原生 genre id 冲突。
# 每个题材 = 中文名 + 原生 genre id 集合 + 关键词子串集合（命中任一即可）。
# 「其它」为兜底：一部作品若未命中任何其它展示题材，则归入其它。
SHOW_SERIES = {
    10001: ("动作",   {10759}, {"martial arts", "kung fu", "action", "fight"}),
    10002: ("冒险",   {10759}, {"adventure", "journey", "quest", "expedition"}),
    10003: ("动画",   {16},    set()),
    10004: ("喜剧",   {35},    set()),
    10005: ("犯罪",   {80},    {"crime", "detective", "police"}),
    10006: ("家庭",   {10751}, {"family", "parent", "children"}),
    10007: ("悬疑",   {9648},  {"mystery", "suspense", "investigation"}),
    10008: ("科幻",   {10765}, {"science fiction", "sci-fi", "space", "future", "cyber"}),
    10009: ("奇幻",   {10765}, {"fantasy", "magic", "supernatural", "dragon", "kingdom"}),
    10010: ("历史",   {10768}, {"history", "historical", "dynasty", "ancient"}),
    10011: ("战争",   {10768}, {"war", "military", "battle", "soldier"}),
    10012: ("剧情",   {18},    set()),
    10013: ("爱情",   set(),   {"romance", "love story", "true love", "fall in love", "dating", "romantic"}),
    10014: ("武侠",   set(),   {"wuxia", "martial arts", "kung fu", "swordsman", "sword fighting"}),
    10015: ("古装",   set(),   {"period drama", "ancient china", "dynasty", "imperial court",
                                "qing dynasty", "ming dynasty", "tang dynasty", "costume drama"}),
    10016: ("恐怖",   set(),   {"horror", "ghost", "haunted", "zombie", "vampire"}),
    10017: ("惊悚",   set(),   {"thriller", "suspense", "serial killer", "psychological"}),
    10018: ("灾难",   set(),   {"disaster", "apocalypse", "post-apocalyptic", "epidemic", "catastrophe", "earthquake"}),
    10019: ("传记",   set(),   {"biography", "biographical", "true story", "based on real life", "autobiography"}),
    10020: ("音乐",   set(),   {"music", "musician", "singer", "idol", "band", "rock music"}),
    10021: ("歌舞",   set(),   {"musical", "singing and dancing", "song and dance", "dance drama"}),
    10022: ("其它",   set(),   set()),
}
SHOW_VARIETY = {
    20001: ("喜剧",   {35},    set()),
    20002: ("真人秀", {10764}, {"reality show", "reality tv", "competition show"}),
    20003: ("脱口秀", {10767}, {"talk show", "variety show", "late night show"}),
    20004: ("音乐",   set(),   {"music", "musician", "singer", "idol", "band", "singing competition"}),
    20005: ("歌舞",   set(),   {"dance", "dancing", "musical", "song and dance", "dance competition"}),
    20006: ("其它",   set(),   set()),
}
SHOWS = {"series": SHOW_SERIES, "variety": SHOW_VARIETY, "anime": SHOW_SERIES}

# ---------------- 国别与洲分级 ----------------
COUNTRY_NAMES = {
    "CN": "中国大陆", "TW": "中国台湾", "HK": "中国香港", "JP": "日本",
    "KR": "韩国", "US": "美国", "GB": "英国", "CA": "加拿大", "DE": "德国",
    "FR": "法国", "ES": "西班牙", "IT": "意大利", "AU": "澳大利亚",
    "TH": "泰国", "IN": "印度", "SG": "新加坡", "MY": "马来西亚",
    "AT": "奥地利", "BE": "比利时", "BR": "巴西", "CH": "瑞士", "NL": "荷兰",
    "SE": "瑞典", "NO": "挪威", "DK": "丹麦", "FI": "芬兰", "PL": "波兰",
    "RU": "俄罗斯", "TR": "土耳其", "MX": "墨西哥", "AR": "阿根廷",
    "ID": "印尼", "PH": "菲律宾", "VN": "越南", "ZA": "南非", "IE": "爱尔兰",
    "NZ": "新西兰", "PT": "葡萄牙", "GR": "希腊", "CZ": "捷克", "HU": "匈牙利",
    "IL": "以色列", "EG": "埃及", "CL": "智利", "CO": "哥伦比亚", "PE": "秘鲁",
    "UA": "乌克兰", "RO": "罗马尼亚", "SK": "斯洛伐克", "SI": "斯洛文尼亚",
    "HR": "克罗地亚", "RS": "塞尔维亚", "BG": "保加利亚", "EE": "爱沙尼亚",
    "LV": "拉脱维亚", "LT": "立陶宛", "IS": "冰岛", "LU": "卢森堡",
}
CONTINENTS = {
    "亚洲": ["CN", "TW", "HK", "JP", "KR", "TH", "IN", "SG", "MY", "ID", "PH", "VN", "TR", "IL"],
    "欧洲": ["GB", "DE", "FR", "ES", "IT", "AT", "BE", "CH", "NL", "SE", "NO", "DK", "FI", "PL",
             "RU", "PT", "GR", "CZ", "HU", "IE", "UA", "RO", "SK", "SI", "HR", "RS", "BG", "EE", "LV", "LT", "IS", "LU"],
    "北美洲": ["US", "CA", "MX"],
    "南美洲": ["BR", "AR", "CL", "CO", "PE"],
    "大洋洲": ["AU", "NZ"],
    "非洲": ["ZA", "EG"],
}
FEATURED = ["CN", "TW", "HK", "US", "JP", "KR"]  # 中港台美日韩单列置顶
COUNTRIES = list(dict.fromkeys(FEATURED + [c for cs in CONTINENTS.values() for c in cs]))
# 国别 → 派生原声语言（HK 不传语言，以国别为准；华语多选同样不传）
COUNTRY_LANG = {"CN": "zh", "TW": "zh", "JP": "ja", "KR": "ko",
                "US": "en", "GB": "en", "CA": "en", "AU": "en", "DE": "de",
                "FR": "fr", "ES": "es", "IT": "it", "TH": "th", "IN": "hi"}
# 2026-12-21 收全校正：欧美深抓原来只有 2 倍、且无无门槛补抓通道，
# 导致线上 KV 2112 部剧里欧美仅 1263 部（美国 207/英国 157/法国 47…），
# 远低于 TMDB 实际存量。本轮把欧美深抓拉满并加无门槛通道，务求收全。
MIN_SCORE = 5.5   # 2026-12-21 收全：评分下限 6.0→5.5
MIN_VOTE = {"series": 15, "variety": 10, "anime": 30}   # 剧集票数门槛 30→15，纳入冷门欧美剧
WITH_TYPE = {"series": "4", "variety": "3|5", "anime": "4"}
# 深抓倍数：欧美(US/GB/FR/IT/ES/DE) 2→20，与日本同级，覆盖 TMDB 该国全集。
DEEP = {"CN": 3, "TW": 3, "HK": 3, "JP": 20, "KR": 7,
        "US": 20, "GB": 20, "FR": 20, "IT": 20, "ES": 20, "DE": 20}

# ---------------- 多源评分（2026-12-06 用户方案）----------------
# TMDB 对东亚影视评分覆盖/稳定性不足：只把它当主索引，不再用它的评分一票否决。
# 2026-12-21：无评分门槛补抓通道从东亚扩展到欧美，收全冷门/新剧。
EAST_ASIA = ("CN", "TW", "HK", "JP", "KR")
WEST = ("US", "GB", "FR", "IT", "ES", "DE", "CA", "AU")
EXTRA_PAGES = {  # 无评分门槛的补抓页数（20/页），按热度优先
    "series": {"JP": 60, "KR": 40, "CN": 30, "TW": 20, "HK": 20,
               "US": 60, "GB": 60, "FR": 40, "IT": 40, "ES": 40, "DE": 40},
    "variety": {"JP": 20, "KR": 25, "CN": 15, "TW": 8, "HK": 12,
                "US": 30, "GB": 30},
    "anime": {"JP": 60, "KR": 10, "CN": 5, "TW": 3, "HK": 3},
}
DOUBAN_LOOKUP_LIMIT = 60           # 每国/类型最多补查多少部（控制请求量与封禁风险）
DOUBAN_SUGGEST = "https://movie.douban.com/j/subject_suggest"
DOUBAN_MOBILE = "https://m.douban.com/rexxar/api/v2/{typ}/{sid}"
DOUBAN_UA = {"User-Agent": "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) "
                          "AppleWebKit/605.1.15 Mobile/15E148", "Referer": "https://m.douban.com/"}
DOUBAN_CACHE = os.path.join(os.path.dirname(OUT), "_works_tv_douban.json")
REGION_CODE = {"华语剧": "CN", "大陆剧": "CN", "国产剧": "CN", "港剧": "HK",
               "台剧": "TW", "日剧": "JP", "韩剧": "KR"}
# Filmarks：只取日本相关（详情页/卡片含 /list/country/144 日本），剧集 genre 8 / 动画 genre 61。
# 5 分制原样保留并标 source，不换算成 10 分参与准入，避免评价群体差异被抹平。
FILMARKS_BASE = "https://filmarks.com"
FILMARKS_UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"}
FILMARKS_GENRE = {"series": 8, "anime": 61}
FILMARKS_PAGES = {"series": 25, "anime": 25}   # 每页 36 条，串行 + 1s 间隔降低封禁风险
FILMARKS_CACHE = os.path.join(os.path.dirname(OUT), "_works_tv_filmarks.json")


def filmarks_to_10(score_5):
    """Filmarks 5 分制 → 十分制（用户提供附件《十分制统一计算.py》原算法）。"""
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


def load_key():
    for line in open(CFG, encoding="utf-8"):
        if line.strip().startswith("TMDB_API_KEY="):
            return line.strip().split("=", 1)[1].strip().strip('"').strip("'")
    raise SystemExit("缺少 TMDB_API_KEY：" + CFG)


def fetch(session, key, kind, country, page, require_score=True):
    p = {
        "api_key": key, "language": "zh-CN", "with_type": WITH_TYPE[kind],
        "sort_by": "popularity.desc", "page": page,
    }
    if require_score:
        p["vote_average.gte"] = MIN_SCORE
        p["vote_count.gte"] = MIN_VOTE[kind]
    if country:
        p["with_origin_country"] = country
    for attempt in range(3):
        try:
            r = session.get(API + "/discover/tv", params=p, timeout=30)
            if r.status_code == 200:
                return r.json()
            if r.status_code == 429:
                time.sleep(2 + attempt * 2)
                continue
            print("  ! HTTP", r.status_code, r.text[:120], flush=True)
            return {}
        except Exception as e:
            print("  ! retry", e, flush=True)
            time.sleep(1 + attempt)
    return {}


KW_CACHE = os.path.join(os.path.dirname(OUT), "_works_tv_kwcache.json")


def fetch_keywords(key, mid):
    """抓单部剧关键词；失败返回空列表（不影响主流程）。"""
    s = requests.Session()
    for attempt in range(2):
        try:
            r = s.get(API + "/tv/" + str(mid),
                      params={"api_key": key, "append_to_response": "keywords"}, timeout=25)
            if r.status_code == 200:
                return [k.get("name", "").lower() for k in
                        ((r.json().get("keywords") or {}).get("results") or [])]
            if r.status_code == 429:
                time.sleep(2 + attempt * 2)
                continue
            return []
        except Exception:
            time.sleep(1)
    return []


def assign_genres(kind, native_ids, keywords):
    """根据原生题材 + 关键词计算展示题材 ID 列表。"""
    table = SHOWS[kind]
    hit = []
    native = set(native_ids or [])
    for gid, (name, natives, kws) in table.items():
        if gid in (10022, 20006):  # 其它：兜底，最后处理
            continue
        if native & natives:
            hit.append(gid)
            continue
        if kws and any(any(w in kw for kw in keywords) for w in kws):
            hit.append(gid)
    if not hit:
        hit.append(10022 if kind == "series" else 20006)
    return hit


def series_meta():
    """从既有 series.db 补 seasons/episodes；不依赖其过滤口径。"""
    out = {}
    if not os.path.isfile(SERIES_DB):
        return out
    c = sqlite3.connect("file:" + SERIES_DB + "?mode=ro&immutable=1", uri=True)
    c.row_factory = sqlite3.Row
    for r in c.execute("SELECT tmdb_id, seasons, episodes, region, language, vote_avg, vote_count, title_cn, title_orig, year FROM series"):
        out[int(r["tmdb_id"])] = {"seasons": r["seasons"] or 0,
                                   "episodes": r["episodes"] or 0,
                                   "region": r["region"], "language": r["language"],
                                   "rating": {"source": "douban", "score": float(r["vote_avg"] or 0),
                                              "count": int(r["vote_count"] or 0)},
                                   "title_cn": r["title_cn"] or "", "title_orig": r["title_orig"] or "",
                                   "year": int(r["year"] or 0)}
    c.close()
    return out


def collect_rows(rows, kind, works, seen, meta):
    """把 TMDB discover 的一页结果并入 works（按 tmdb_id 去重）。"""
    for x in rows:
        tid = int(x.get("id") or 0)
        if not tid or tid in seen:
            continue
        native = [g for g in (x.get("genre_ids") or [])]
        if not native:
            continue
        countries = [c for c in (x.get("origin_country") or []) if c]
        lang = x.get("original_language") or ""
        langs = [COUNTRY_LANG[c] for c in countries
                 if c in COUNTRY_LANG and COUNTRY_LANG[c] != "zh"]
        if not langs and lang and lang not in ("zh", "cn"):
            langs = [lang]
        title = x.get("name") or x.get("original_name") or ""
        orig = x.get("original_name") or title
        fa = x.get("first_air_date") or ""
        sm = meta.get(tid, {})
        works[tid] = {
            "id": tid, "type": kind,
            "title_cn": title, "title_orig": orig,
            "year": int(fa[:4]) if fa[:4].isdigit() else 0,
            "first_air_date": fa,
            "countries": countries,
            "country_names": [COUNTRY_NAMES.get(c, c) for c in countries],
            "langs": langs, "native_genres": native,
            "vote_avg": round(float(x.get("vote_average") or 0), 1),
            "vote_count": int(x.get("vote_count") or 0),
            "popularity": round(float(x.get("popularity") or 0), 2),
            "poster_path": x.get("poster_path"),
            "seasons": int(sm.get("seasons") or 0),
            "episodes": int(sm.get("episodes") or 0),
        }
        seen.add(tid)


def split_anime(works):
    """动画单列：TMDB Scripted 里的 Animation(16) 全部迁入 anime 频道，剧/漫不再混排。"""
    n = 0
    for m in works.values():
        gs = set(m.get("native_genres") or []) | set(m.get("genre_ids") or [])
        if m.get("type") == "series" and 16 in gs:
            m["type"] = "anime"
            n += 1
    return n


def norm_title(s):
    return re.sub(r"[\s\W_]+", "", str(s or "")).lower()


def db_rating(m, meta, title_index):
    """本地 series.db（豆瓣系）评分：零网络请求，优先按 tmdb_id，再按标题+年份。"""
    hit = meta.get(int(m.get("id") or 0)) or {}
    r = hit.get("rating") or {}
    if r.get("score", 0) >= MIN_SCORE and r.get("count", 0) >= MIN_VOTE[m["type"]]:
        return dict(r)
    r = title_index.get(norm_title(m.get("title_cn")) + "|" + str(m.get("year"))) or {}
    if r.get("score", 0) >= MIN_SCORE and r.get("count", 0) >= MIN_VOTE[m["type"]]:
        return dict(r)
    return None


def load_douban_cache():
    if os.path.isfile(DOUBAN_CACHE):
        try:
            return {str(k): v for k, v in json.load(open(DOUBAN_CACHE, encoding="utf-8")).items()}
        except Exception:
            pass
    return {}


def douban_lookup(session, m, cache):
    """豆瓣移动端适配器：subject_suggest 找 ID → rexxar 取本土评分；失败静默降级。"""
    key = norm_title(m.get("title_cn")) + "|" + norm_title(m.get("title_orig")) + "|" + str(m.get("year"))
    if key in cache:
        return cache[key]
    out = None
    for q in (m.get("title_cn"), m.get("title_orig")):
        if not q:
            continue
        try:
            r = session.get(DOUBAN_SUGGEST, params={"q": q}, headers=DOUBAN_UA, timeout=8)
            suggestions = r.json() or []
        except Exception:
            suggestions = []
        for s in suggestions[:4]:
            sy = int(s.get("year") or 0)
            if m.get("year") and sy and abs(sy - m["year"]) > 2:
                continue
            sid, typ = s.get("id"), s.get("type") or "movie"
            if not sid:
                continue
            try:
                d = session.get(DOUBAN_MOBILE.format(typ=typ, sid=sid),
                                headers=DOUBAN_UA, timeout=8).json()
            except Exception:
                continue
            rt = d.get("rating") or {}
            val = float(rt.get("value") or 0)
            if val >= MIN_SCORE:
                out = {"source": "douban", "score": round(val, 1),
                       "count": int(rt.get("count") or 0), "id": str(sid)}
                break
        if out:
            break
        time.sleep(0.12)
    cache[key] = out
    return out


def apply_ratings(works, meta, douban_cache, filmarks_cache=None):
    """东亚作品以本土评分修正/补足 TMDB 失效评分；各源十分制并列，返回准入列表。"""
    rows = sorted(works.values(), key=lambda x: -(x.get("popularity") or 0))
    title_index = {}
    for rec in meta.values():
        k = norm_title(rec.get("title_cn")) + "|" + str(rec.get("year"))
        if k not in title_index:
            title_index[k] = rec.get("rating") or {}
    budget = {}
    kept = []
    ds = requests.Session()
    ds.headers.update(DOUBAN_UA)
    for m in rows:
        kind = m["type"]
        east = bool(set(m.get("countries") or []) & set(EAST_ASIA))
        ts, tc = float(m.get("vote_avg") or 0), int(m.get("vote_count") or 0)
        tmdb_valid = ts >= MIN_SCORE and tc >= MIN_VOTE[kind]
        ratings = [{"source": "tmdb", "score": round(ts, 1), "count": tc}]
        alt = db_rating(m, meta, title_index) if east else None
        if east and not alt:
            primary = next((c for c in (m.get("countries") or []) if c in EAST_ASIA), "")
            bkey = (kind, primary)
            limit = EXTRA_PAGES[kind].get(primary, 0) and DOUBAN_LOOKUP_LIMIT
            used = budget.get(bkey, 0)
            if limit and used < limit:
                budget[bkey] = used + 1
                alt = douban_lookup(ds, m, douban_cache)
                time.sleep(0.08)
                if budget[bkey] % 50 == 0:
                    print(f"  豆瓣补查 {bkey}: {budget[bkey]}/{limit}", flush=True)
                    try:
                        json.dump(douban_cache, open(DOUBAN_CACHE, "w", encoding="utf-8"), ensure_ascii=False)
                    except Exception:
                        pass
        # Filmarks：日本作品补充评分，5 分制已按附件算法统一到十分制（并列展示）
        fm = None
        if not alt and "JP" in (m.get("countries") or []) and "ja" in (m.get("langs") or []) \
                and kind in FILMARKS_GENRE and filmarks_cache:
            table = filmarks_cache.get(kind) or {}
            for k in (norm_title(m.get("title_orig")), norm_title(m.get("title_cn"))):
                if k in table:
                    f = table[k]
                    fs = float(f.get("score") or 0)
                    if fs >= MIN_SCORE:
                        fm = {"source": "filmarks", "score": fs,
                              "raw_5": f.get("raw"), "count": 0}
                    break
        if fm:
            ratings.append({"source": "filmarks", "score": fm["score"],
                            "raw_5": fm["raw_5"], "count": 0})
        if alt:
            ratings.append({"source": "douban", "score": alt["score"], "count": alt["count"]})
            m["vote_avg"], m["vote_count"] = alt["score"], alt["count"]
            m["score_source"] = "douban"
            m["ratings"] = ratings
            kept.append(m)
        elif fm:
            m["vote_avg"], m["vote_count"] = fm["score"], 0
            m["score_source"] = "filmarks"
            m["ratings"] = ratings
            kept.append(m)
        elif tmdb_valid:
            m["score_source"] = "tmdb"
            m["ratings"] = ratings
            kept.append(m)
    return kept


def load_filmarks():
    """Filmarks 日本内容评分缓存：genre 8=剧集 / 61=动画，5 分制原样保留。"""
    if os.path.isfile(FILMARKS_CACHE):
        try:
            return json.load(open(FILMARKS_CACHE, encoding="utf-8"))
        except Exception:
            pass
    out = {}
    s = requests.Session()
    s.headers.update(FILMARKS_UA)
    for kind, gid in FILMARKS_GENRE.items():
        table = {}
        for page in range(1, FILMARKS_PAGES[kind] + 1):
            try:
                r = s.get(f"{FILMARKS_BASE}/list/genre/{gid}?page={page}", timeout=20)
            except Exception:
                continue
            if r.status_code != 200:
                continue
            for chunk in r.text.split("p-content-cassette__info-main")[1:]:
                if '/list/country/144">日本' not in chunk:   # 只取日本相关作品
                    continue
                tm = re.search(r'p-content-cassette__title">([^<]+)', chunk)
                sm = re.search(r'c-rating__score">([^<]+)', chunk)
                if not tm:
                    continue
                title = unescape(tm.group(1)).strip()
                try:
                    score = float(sm.group(1).strip()) if sm and sm.group(1).strip() not in ("", "-") else None
                except ValueError:
                    score = None
                if title and score is not None:
                    table.setdefault(norm_title(title),
                                     {"raw": score, "score": filmarks_to_10(score), "count": 0})
            time.sleep(1)   # 社区方案：串行 + 1s 间隔，降低封禁风险
        out[kind] = table
        print(f"  Filmarks {kind}: {len(table)} 部日本作品", flush=True)
    try:
        json.dump(out, open(FILMARKS_CACHE, "w", encoding="utf-8"), ensure_ascii=False)
    except Exception:
        pass
    return out


def attach_filmarks(works, cache):
    """按日文原名/中文标题匹配，给日本作品补 Filmarks 5 分制评分（不参与准入门槛）。"""
    n = 0
    for m in works:
        if m.get("type") not in FILMARKS_GENRE:
            continue
        if "JP" not in (m.get("countries") or []) or "ja" not in (m.get("langs") or []):
            continue
        table = cache.get(m["type"]) or {}
        hit = None
        for k in (norm_title(m.get("title_orig")), norm_title(m.get("title_cn"))):
            if k in table:
                hit = table[k]
                break
        if hit:
            m.setdefault("ratings", []).append({"source": "filmarks", "score": hit["score"], "scale": 5})
            n += 1
    return n


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pages", type=int, default=5, help="每个国家拉取页数基数（20/页）")
    args = ap.parse_args()
    key = load_key()
    session = requests.Session()
    meta = series_meta()
    works = {}

    for kind in ("series", "variety"):
        seen = set()
        # 主通道：TMDB 评分达标的全球内容
        for country in [None] + COUNTRIES:
            pages = args.pages * DEEP.get(country, 1)
            for page in range(1, pages + 1):
                d = fetch(session, key, kind, country, page)
                rows = d.get("results") or []
                if not rows:
                    break
                before = len(seen)
                collect_rows(rows, kind, works, seen, meta)
                time.sleep(0.08)
            print(f"  {kind:8s} {country or 'global':4s}: 累计 {len(seen)}（+{len(seen)-before}）", flush=True)

        # 补充通道：东亚作品取消 TMDB 评分门槛，后续用本土评分准入
        for country in EAST_ASIA:
            pages = EXTRA_PAGES[kind][country]
            for page in range(1, pages + 1):
                d = fetch(session, key, kind, country, page, require_score=False)
                rows = d.get("results") or []
                if not rows:
                    break
                before = len(seen)
                collect_rows(rows, kind, works, seen, meta)
                time.sleep(0.08)
            print(f"  {kind:8s} {country:4s} 无评分门槛: 累计 {len(seen)}（+{len(seen)-before}）", flush=True)

    # 动画从电视剧中拆出（避免日剧频道混入日漫），再走多源评分准入
    n_anime = split_anime(works)
    print(f"\n动画单列：{n_anime} 部从电视剧迁到 anime 频道", flush=True)

    # Filmarks 只取日本内容；附件《十分制统一计算.py》算法已内置，5→10 统一后参与准入
    try:
        fm_cache = load_filmarks()
    except Exception as e:
        print(f"Filmarks 适配器失败（已隔离）：{e}", flush=True)
        fm_cache = {}

    # 多源评分归一化 + 准入：东亚用本土评分修正 TMDB 失效评分
    douban_cache = load_douban_cache()
    kept = apply_ratings(works, meta, douban_cache, fm_cache)
    works = {m["id"]: m for m in kept}
    try:
        json.dump(douban_cache, open(DOUBAN_CACHE, "w", encoding="utf-8"), ensure_ascii=False)
    except Exception:
        pass
    src = {}
    for m in kept:
        src[m["score_source"]] = src.get(m["score_source"], 0) + 1
    print(f"\n多源评分准入：{len(kept)} 部（来源 {src}）", flush=True)

    n_fm = sum(1 for m in kept if any(r.get("source") == "filmarks" for r in m.get("ratings") or []))
    print(f"Filmarks 日本十分制评分命中：{n_fm} 部", flush=True)

    # 并发抓关键词 → 计算展示题材（结果落盘缓存，重跑不重复抓）
    ids = list(works.keys())
    kwmap = {}
    if os.path.isfile(KW_CACHE):
        try:
            kwmap = {int(k): v for k, v in json.load(open(KW_CACHE, encoding="utf-8")).items()}
        except Exception:
            kwmap = {}
    todo = [mid for mid in ids if mid not in kwmap]
    print(f"\n关键词：共 {len(ids)} 部，缓存 {len(kwmap)}，待抓 {len(todo)}…", flush=True)
    if todo:
        with cf.ThreadPoolExecutor(max_workers=16) as ex:
            futs = {ex.submit(fetch_keywords, key, mid): mid for mid in todo}
            for i, fut in enumerate(cf.as_completed(futs), 1):
                mid = futs[fut]
                try:
                    kwmap[mid] = fut.result()
                except Exception:
                    kwmap[mid] = []
                if i % 200 == 0:
                    print(f"  keywords {i}/{len(todo)}", flush=True)
        try:
            json.dump(kwmap, open(KW_CACHE, "w", encoding="utf-8"), ensure_ascii=False)
        except Exception:
            pass

    for mid, w in works.items():
        gids = assign_genres(w["type"], w.pop("native_genres"), kwmap.get(mid, []))
        table = SHOWS[w["type"]]
        w["genre_ids"] = gids
        w["genres_cn"] = [table[g][0] for g in gids if g in table]

    items = sorted(works.values(), key=lambda x: -x["popularity"])
    all_names = {}
    for tbl in SHOWS.values():
        for gid, (name, _, _) in tbl.items():
            all_names[str(gid)] = name
    out = {
        "items": items,
        "meta": {
            "total": len(items),
            "genres": {k: list(v.keys()) for k, v in SHOWS.items()},
            "genre_names": all_names,
            "countries": COUNTRY_NAMES,
            "continents": CONTINENTS,
            "featured_countries": FEATURED,
            "rules": {"series": {"with_type": "4", "vote_count_min": 30,
                                 "score_sources": ["tmdb", "douban"],
                                 "east_asia_priority": "douban"},
                      "anime": {"with_type": "4", "vote_count_min": 30,
                                "score_sources": ["tmdb", "douban", "filmarks"],
                                "east_asia_priority": "douban", "filmarks_scale": 5},
                      "variety": {"with_type": "3|5", "vote_count_min": 10,
                                  "score_sources": ["tmdb", "douban"],
                                  "east_asia_priority": "douban"}},
        },
    }
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    size = os.path.getsize(OUT) / 1048576
    cnt = {}
    for x in items:
        cnt[x["type"]] = cnt.get(x["type"], 0) + 1
    print(f"\n写出 {OUT}：{len(items)} 条（{cnt}），{size:.2f} MB", flush=True)


if __name__ == "__main__":
    main()
