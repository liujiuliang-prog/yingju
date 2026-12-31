# -*- coding: utf-8 -*-
"""预计算全量库 · 公共定义（2026-12-30 收口口径 v1）。

四频道硬隔离：movie / series / variety / anime（TMDB 原生 genre 16 一律归 anime）。
语言桶沿用 lang_tags 14 桶（hans/hant/yue/ja/ko/en/es/fr/de/it/ru/hi/th/other）。
genre_ids 一律 TMDB 原生题材 ID；CN 合规隐藏名单 CN_HIDDEN_IDS={551653}。

数据源（不覆盖、不修改主库文件）：
  - 电影：yingju-demo/cloud/snapshot/light.json + yingju-m1/data/raw/{id}.json
  - 剧集主库：yingju-demo/cloud/snapshot/works_tv.json + data/similarity/tv_details.jsonl
  - 剧集补充库：yingju-m1/data/tv_supp/works_tv_supp.json
  - 软标签：snapshot/tag_strength.json（电影）+ data/similarity/tv_soft_tags.jsonl（剧集）
"""
import datetime
import json
import os
import re
import unicodedata

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
DATA = os.path.join(ROOT, "yingju-m1", "data")
RAW = os.path.join(DATA, "raw")
SIM = os.path.join(DATA, "similarity")
TV_SUPP = os.path.join(DATA, "tv_supp")
OUT = os.path.join(DATA, "precompute")

LANGS = ["hans", "hant", "yue", "ja", "ko", "en", "es", "fr", "de", "it", "ru", "hi", "th", "other"]
CHANNELS = ["movie", "series", "variety", "anime"]

# 与 yingju-demo/cloud/src/worker_entry.py :59 保持一致
CN_HIDDEN_IDS = {551653}

# TMDB TV 原生题材（zh-CN / en 名称 → id）
TV_GENRE_NAME2ID = {
    "动作冒险": 10759, "action & adventure": 10759,
    "动画": 16, "animation": 16, "动画片": 16,
    "喜剧": 35, "comedy": 35,
    "犯罪": 80, "crime": 80,
    "纪录": 99, "纪录片": 99, "documentary": 99,
    "剧情": 18, "drama": 18,
    "家庭": 10751, "family": 10751,
    "儿童": 10762, "kids": 10762,
    "悬疑": 9648, "mystery": 9648,
    "新闻": 10763, "news": 10763,
    "真人秀": 10764, "reality": 10764,
    "科幻奇幻": 10765, "sci-fi & fantasy": 10765,
    "肥皂剧": 10766, "soap": 10766,
    "脱口秀": 10767, "talk": 10767,
    "战争政治": 10768, "war & politics": 10768,
    "西部": 37, "western": 37,
    "爱情": 10749, "romance": 10749,
    "历史": 36, "history": 36,
    "恐怖": 27, "horror": 27,
    "惊悚": 53, "thriller": 53,
    "音乐": 10402, "music": 10402,
}
# works_tv 展示题材 id → TMDB 原生（仅在无 tv_details 时兜底）
TV_DISPLAY2NATIVE = {
    10001: 10759, 10003: 16, 10004: 35, 10005: 80, 10006: 10751, 10007: 9648,
    10008: 10765, 10009: 10765, 10010: 36, 10011: 10768, 10012: 18, 10013: 10749,
    10015: 36, 10016: 27, 10017: 53, 20002: 10764, 20003: 10767, 20004: 10763,
}
# 电影中文题材名称 → TMDB 原生（仅在 raw 缺失时兜底）
MOVIE_GENRE_NAME2ID = {
    "动作": 28, "冒险": 12, "动画": 16, "喜剧": 35, "犯罪": 80, "纪录": 99, "纪录片": 99,
    "剧情": 18, "家庭": 10751, "奇幻": 14, "历史": 36, "恐怖": 27, "音乐": 10402,
    "音乐歌舞": 10402, "悬疑": 9648, "悬疑惊悚": 53, "惊悚": 53, "爱情": 10749,
    "科幻": 878, "战争": 10752, "西部": 37, "武侠": 28, "古装": 36,
}

SCHEMA = {
    "暴力程度": {"无": 3, "暗示": 3, "适度": 3, "血腥": 3},
    "节奏": {"慢": 2, "中": 2, "快": 2},
    "氛围": {"轻松": 2, "紧张": 2, "压抑": 2, "温暖": 2,
             "冷峻": 2, "荒诞": 2, "治愈": 2, "致郁": 2},
    "智力参与": {"爆米花": 2, "轻度": 2, "高智商博弈": 2},
    "叙事结构": {"线性": 1, "非线性": 1, "群像": 1, "单线": 1},
    "情感基调": {"爽感": 2, "烧脑": 2, "热血": 2, "悬疑": 2, "温情": 2},
}
DIMS = list(SCHEMA)
SINGLE_DIMS = {"暴力程度", "节奏", "智力参与"}

_STEM_STRIP = re.compile(r"[\W_]+", re.UNICODE)
_PART_CN = re.compile(r"第[0-9一二三四五六七八九十百零两]+[季部集期弹]")
_PART_EN = re.compile(r"\b(season|series|part|volume|vol\.?|chapter)\s*([0-9]+|[ivxlc]+)\b")
_TAIL_NUM = re.compile(r"(?:\s|[:_\-])+([0-9]{1,2}|[ivx]{1,4})$")


def title_stem(title):
    """归一化片名 stem，用于排除同 IP / 同系列（去标点、去季/部/数字尾缀）。"""
    s = unicodedata.normalize("NFKC", str(title or "")).lower()
    s = re.sub(r"[(（]\s*\d{4}\s*[)）]", "", s)
    s = _PART_CN.sub("", s)
    s = _PART_EN.sub("", s)
    s = _TAIL_NUM.sub("", s)
    s = _STEM_STRIP.sub("", s)
    return s


def lang_of(lang_tags):
    for t in (lang_tags or []):
        s = str(t).strip().lower()
        if s in LANGS:
            return s
    return "other"


def clean_soft(d):
    out = {}
    if not isinstance(d, dict):
        return out
    for dim in DIMS:
        src = d.get(dim)
        if not isinstance(src, dict):
            continue
        lim = SCHEMA[dim]
        ok = {}
        for term, val in src.items():
            if term in lim:
                try:
                    v = int(round(float(val)))
                except Exception:
                    continue
                if 0 <= v <= lim[term]:
                    ok[term] = v
        if ok:
            out[dim] = ok
    return out


def jload(p, default=None):
    if not os.path.isfile(p):
        return default
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def atomic_json(p, obj):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    tmp = p + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, separators=(",", ":"))
    os.replace(tmp, p)
    return os.path.getsize(p)


def now_iso():
    return datetime.datetime.now().astimezone().replace(microsecond=0).isoformat()


def iter_jsonl(p):
    if not os.path.isfile(p):
        return
    with open(p, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            try:
                yield json.loads(line)
            except Exception:
                continue


def year_of(x):
    y = x.get("year")
    try:
        y = int(y)
        if y > 0:
            return y
    except Exception:
        pass
    for k in ("first_air_date", "release_date"):
        v = str(x.get(k) or "")
        if len(v) >= 4 and v[:4].isdigit():
            return int(v[:4])
    return 0
