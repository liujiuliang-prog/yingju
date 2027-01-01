#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""B4 搜索热搜快照（hot_search.json）——按「区域桶 × 用户语言 × 分组」预制。

口径定稿（Issue #8 liu 8055297252 + 8055380512）：
- 四组 movie / series / variety / anime，各取前 10；某组当天无数据则不写该键（不空数组、不占位）。
- 排名由「区域」决定，标题语言由「用户语言」决定，两者解耦；TMDB language= 返回该语言译名。
- 区域相关条目优先（最多 6 条），其余用全球 trending 补足到 10；source 记 region / global，放宽门槛标 relaxed。
- 热搜词条 = 作品标题（无第三方搜索词榜）；带 work_type / tmdb_id 可跳详情。
- 复用 build_hot.py 的公开函数与常量，不改 build_hot.py、不改 hot.json。

译名兜底（2026-12-25 PM 拍板，取代此前「译名→opencc繁简→英文→简中→原名」五级链路）：
  有该语区正式译名  → 主标题 = 译名，副标题 = 产地原名
  无该语区正式译名  → 主标题 = 英文名，副标题 = 产地原名（英文名与原名相同则只显示一行）
  连英文名都没有    → 只用产地原名（无国际化的作品，不强行翻译）
  繁中残留简体      → 仅当作品原名语言为中文时才用 opencc s2twp 转繁（绝不误伤日文原名）

判定「有无正式译名」（零额外请求，全部读列表响应自带字段）：
  ① title != original_title → 该语区确有 TMDB 译文，算「有正式译名」
  ② title == original_title 时再看 original_language：
     - 产地语言与该语区同族（中文片在 zh / zh-Hant / zh-HK、日片在 ja、韩剧在 ko）
       → 产地原名本身就是该语区的正式名称，仍算「有正式译名」，直接用原名
       （否则中文用户会看到《哪吒》被换成英文名，反而更差）
     - 产地语言不同族（日片在 zh、韩剧在 en）→ 该语区确实没有正式译名 → 走英文名兜底
英文名获取：先白嫖 en 语区格子已带回的 en-US 标题（零请求），再对仍缺失的唯一
(类型, tmdb_id) 批量查 /{movie|tv}/{id}?language=en-US（每日约 20~80 次）。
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

# ===== 译名兜底（2026-12-25 PM 拍板）=====
# 规则（取代此前「译名→opencc繁简→英文→简中→原名」五级链路，简化为一条）：
#   有该语区正式译名 → 主标题 = 译名，副标题 = 产地原名
#   无该语区正式译名 → 主标题 = 英文名，副标题 = 产地原名（英文名与原名相同则只显示一行）
#   连英文名都没有    → 只用产地原名（无国际化的作品，不强行翻译）
# 「有没有正式译名」判定：TMDB 按 language= 返回的 title 若等于 original_title，
#   即为该语区回落原名 → 视为无正式译名（零额外请求，直接读列表响应）。
# 「繁中残留简体」修正：仅当该语区确有译名（title != original_title）且译名本身是简体时
#   才用 opencc s2twp 转繁；产地原名绝不转换（避免把日文原名写成「怪獣８號」）。
TRAD_LANGS = {"zh-Hant", "zh-HK"}

# 分组 -> TMDB 媒体类型（movie 与 tv 的 id 空间独立，英文名查询必须分开去重）
MEDIA_TYPE = {"movie": "movie", "series": "tv", "variety": "tv", "anime": "tv"}

# 用户语言 -> 语言族（用于判断「产地原名是否本身就是该语区的正式名称」）
LOCALE_FAMILY = {"zh": "zh", "zh-Hant": "zh", "zh-HK": "zh",
                  "ja": "ja", "ko": "ko", "en": "en"}

# TMDB 的 original_language 字段对中文作品**同时使用 zh 与 cn 两种取值**
# （实测：火遮眼/捕风追影 = zh，夜王/巨塔之后/误判 = cn），故语言族判定需归一化。
ORIG_LANG_ALIAS = {
    "zh": "zh", "cn": "zh", "zh-cn": "zh", "zh-tw": "zh", "zh-hk": "zh", "cmn": "zh",
    "ja": "ja", "jpn": "ja",
    "ko": "ko", "kor": "ko",
    "en": "en",
}


def _orig_family(orig_lang):
    """产地语言 -> 语言族（归一化 zh/cn 两种中文取值；无法识别返回空串）。"""
    if not orig_lang:
        return ""
    return ORIG_LANG_ALIAS.get(orig_lang.strip().lower(), "")


_CN = {}


def _cc(kind):
    """opencc 转换器惰性初始化（s2twp=简→繁台用词；t2s=繁→简，用于判别是否含繁体字）。"""
    if kind not in _CN:
        try:
            from opencc import OpenCC
            _CN[kind] = OpenCC(kind)
        except Exception:
            _CN[kind] = None
    return _CN[kind]


def _has_han(s):
    return any("一" <= c <= "鿿" for c in s)


def _has_kana(s):
    return any("぀" <= c <= "ヿ" or "゠" <= c <= "ゟ" for c in s)


def _has_hangul(s):
    return any("가" <= c <= "힯" or "ᄀ" <= c <= "ᇿ" for c in s)


def zh_hant_fix(title, orig, lang, orig_lang=""):
    """繁体语区把简体残留转繁体。

    保护顺序（宁可漏转，不可写错片名）：
      ① 只在 zh-Hant / zh-HK 语区生效
      ② 不含日文假名、不含韩文谚文 → 日文/韩文字符串一律不动
      ③ t2s 检测：串里已含繁体字则原样返回（不会把「雲初令」再转）
      ④ 产地语言判定：非中文产地（日/韩/西）一律不转；
         产地语言缺失时，只在「标题 != 原名」（是独立译名）时才转
         → 日文原名「怪獣８号」「家族計画」永远不会被写成「怪獣８號」「家族計畫」

    注意：产地原名（orig）也可能被转（中文片在繁中语区回落简体原名时需要转繁）。
    主标题与副标题用同一套规则转换，保证「主标题只是原名的繁简变体」时两者完全一致，
    端上判断 title == title_orig 即只显示一行，不会出现「後會友期 / 后会友期」这种双行冗余。
    """
    if lang not in TRAD_LANGS or not title:
        return title
    if not _has_han(title):
        return title
    if _has_kana(title) or _has_hangul(title):
        return title
    t2s = _cc("t2s")
    if t2s is not None and t2s.convert(title) != title:
        return title          # 已含繁体字 → 不动
    if orig_lang:
        if _orig_family(orig_lang) != "zh":
            return title      # 非中文产地 → 不动（保护日文/韩文原名）
    elif title == orig:
        return title          # 产地语言未知且就是原名 → 不动
    s2twp = _cc("s2twp")
    if s2twp is None:
        return title
    return s2twp.convert(title)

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


def _titles_of(x, group):
    """取该语区译名与产地原名。"""
    if group == "movie":
        loc = x.get("title") or ""
        orig = x.get("original_title") or ""
    else:
        loc = x.get("name") or ""
        orig = x.get("original_name") or ""
    return loc.strip(), orig.strip()


def _same_family(orig_lang, lang):
    """产地语言与该语区是否同族（同族 → 产地原名本身就是该语区的正式名称）。"""
    fam = LOCALE_FAMILY.get(lang, lang.lower())
    return _orig_family(orig_lang) == fam


def _matches_locale_script(text, lang):
    """标题的文字体系是否与该语区相符（用于识别 TMDB 的**英文回落**）。

    2026-12-25 实测坑：TMDB **列表接口**（discover/trending）在该语区没有译名时，
    `title` 会回落成**英文名**（而**详情接口**回落的是产地原名）——两者不一致。
    于是中文片在中文区会被误判成「有该语区正式译名」，主标题被换成英文名。

    判别：中文语区里一个不含汉字的标题，必是英文回落而非中文译名。
    同理 ja 看假名/汉字、ko 看谚文。
    """
    if not text:
        return False
    if lang in ("zh", "zh-Hant", "zh-HK"):
        return _has_han(text)
    if lang == "ja":
        return _has_han(text) or _has_kana(text)
    if lang == "ko":
        return _has_hangul(text)
    return True            # en：拉丁文即可


def resolve_titles(x, group, lang, en_title=""):
    """按 PM 拍板口径产出 (主标题, 副标题/产地原名)。

    决策树：
      ① 该语区有正式译名（TMDB 返回的译名 != 产地原名，且文字体系与该语区相符）
           → 主标题 = 该语区译名（繁中语区按需转繁），副标题 = 产地原名
      ② 无正式译名，但产地语言与该语区同族（中文片在 zh、日片在 ja）
           → 主标题 = 产地原名（它本身就是该语区的正式名称，不做英文兜底）
      ③ 无正式译名且不同族
           → 主标题 = 英文名（TMDB en-US）；英文名缺失或等于产地原名
             → 主标题 = 产地原名（非国际化作品，不强行翻译）

    副标题恒为产地原名，且只在「与主标题不同」时才有展示价值。
    """
    loc, orig = _titles_of(x, group)
    orig_lang = (x.get("original_language") or "").strip().lower()
    same_fam = _same_family(orig_lang, lang)

    if loc and loc != orig:
        if same_fam and not _matches_locale_script(loc, lang):
            # TMDB 该语区无译名、回落成了英文名；而产地原名本身就是该语区的正式名称
            # → 用产地原名，不要英文（中文片在中文区显示英文名是错的）
            main = orig
        else:
            main = loc                                # ① 有该语区正式译名
    elif same_fam:
        main = orig                                   # ② 原名即该语区正式名称
    else:
        en = (en_title or "").strip()
        main = en if (en and en != orig) else orig     # ③ 英文兜底

    if not main:
        main = orig
    if not orig:
        return main, orig

    # 繁简：主副标题用同一套规则，保证「主标题只是原名的繁简变体」时两者一致 → 端上单行显示
    main = zh_hant_fix(main, orig, lang, orig_lang)
    sub = zh_hant_fix(orig, orig, lang, orig_lang)
    return main, sub


def admissible(x):
    """热搜准入过滤（liu 2.54-9）：过滤未来/未播、假作品、极低票数且分数异常条目。
    不动已定的 [5.8,6.0) 开口子与四频道硬隔离（由 group_filter 负责）。"""
    now = datetime.now()
    today = now.strftime("%Y-%m-%d")
    year = now.year
    for f in ("release_date", "first_air_date"):
        d = str(x.get(f) or "").strip()
        if d and (d > today or (d[:4].isdigit() and int(d[:4]) > year)):
            return False
    if str(x.get("status") or "").strip() in ("Not Released", "Pending", "Canceled"):
        return False
    try:
        vc = int(x.get("vote_count") or 0)
        sc = float(x.get("vote_average") or 0)
    except (TypeError, ValueError):
        return False
    if sc < 2.0:
        return False
    if vc < 10 and sc < MIN_SCORE:
        return False
    return True


def to_row_hot_search(x, group, lang, rank, source, relaxed, order, en_title=""):
    """产出一条热搜条目。title = 主标题（显示用），title_orig = 产地原名（副标题/搜索词）。"""
    tid = int(x.get("id") or 0)
    if not tid or not admissible(x):
        return None
    orig = _titles_of(x, group)[1]
    if not orig:
        return None
    score = round(float(x.get("vote_average") or 0), 1)
    threshold = RELAXED_SCORE if relaxed else MIN_SCORE
    if score < threshold:
        return None
    title, sub = resolve_titles(x, group, lang, en_title)
    if not title:
        return None
    pp = x.get("poster_path")
    gids = set(x.get("genre_ids") or [])
    src = source + ("+relaxed" if relaxed else "")
    return {
        "keyword": sub,            # 搜索兜底词 = 产地原名（与 title_orig 同值；TMDB 对 original_title 索引匹配率最高）
        "title": title,           # 主标题 = 译名 / 英文名 / 产地原名
        "title_orig": sub,        # 副标题 = 产地原名（与主标题相同时端上只显示一行）
        "work_type": group,
        "tmdb_id": tid,
        "id": tid if group == "movie" else -tid,
        "rank": rank,
        "score": score,
        "source": src,
        "poster": (BH.TMDB_IMG + pp) if pp else "",
        "overview": str(x.get("overview") or "")[:240],
        "genres": [BH.GENRE_CN.get(g) for g in sorted(gids) if BH.GENRE_CN.get(g)],
        "country_names": list(x.get("origin_country") or []),
        "_order": order,
        "_relaxed": relaxed,
    }


def _fetch_en_title(media_type, tid):
    """查 TMDB en-US 名。无英文译名时 TMDB 回落原名，返回值即原名（调用方据此判定无效）。"""
    path = "movie" if media_type == "movie" else "tv"
    url = "https://api.themoviedb.org/3/%s/%s" % (path, tid)
    cache_key = ("en", path, tid)
    if cache_key in _CACHE:
        return _CACHE[cache_key]
    name = ""
    for attempt in range(3):
        try:
            r = _SESSION.get(url, params={"api_key": _KEY, "language": "en-US"},
                             headers=BH.UA, timeout=25)
            if r.status_code in (429, 500, 502, 503, 504):
                time.sleep(min(2 ** attempt, 8))
                continue
            r.raise_for_status()
            j = r.json() or {}
            name = (j.get("title") if path == "movie" else j.get("name")) or ""
            name = name.strip()
            break
        except Exception:
            if attempt == 2:
                name = ""
                break
            time.sleep(min(2 ** attempt, 8))
    _CACHE[cache_key] = name
    return name


def collect_cell(region, lang, group):
    """产出 (region, lang, group) 一个格子的前 10 条候选（不做标题决策，留待统一兜底）。"""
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
            if not group_filter(group, x) or not admissible(x):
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
                if not tid or tid in seen or not group_filter(group, x) or not admissible(x):
                    continue
                sc = round(float(x.get("vote_average") or 0), 1)
                if sc < RELAXED_SCORE:
                    continue
                picked.append((x, source, True))
                seen.add(tid)
            if len(picked) >= LIMIT:
                break

    # 按来源顺序去重（候选阶段不定标题，标题兜底在 main 统一做）
    items, seen = [], set()
    for x, source, relaxed in picked:
        tid = int(x.get("id") or 0)
        if tid in seen:
            continue
        items.append((x, source, relaxed))
        seen.add(tid)
        if len(items) >= LIMIT:
            break
    return items


def main():
    global _KEY
    _KEY = BH.api_key()
    if not _KEY:
        raise SystemExit("缺少 TMDB_API_KEY（yingju-m1/config.env）")
    t0 = time.time()
    tasks = [(r, l, g) for r in REGIONS for l in LANGS for g in GROUPS]
    raw_cells = {}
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
                raw_cells[f"{r}|{l}|{g}"] = (r, l, g, items)
            done += 1
            if done % 60 == 0 or done == len(tasks):
                print(f"  [{done}/{len(tasks)}] 非空格 {len(raw_cells)} | 请求缓存 {len(_CACHE)} | {time.time()-t0:.1f}s", flush=True)

    # ===== 英文名兜底：白嫖 en 语区格子已带回的 en-US 名，再补查缺失的 =====
    en_map = {}
    need = set()
    for key, (r, l, g, items) in raw_cells.items():
        mt = MEDIA_TYPE[g]
        for x, _src, _rel in items:
            tid = int(x.get("id") or 0)
            if not tid:
                continue
            loc, orig = _titles_of(x, g)
            if l == "en" and loc:
                en_map[(mt, tid)] = loc          # en-US 查询结果，零额外请求
            if loc and loc != orig:
                continue                          # ① 已有该语区正式译名 → 不需要英文
            if _same_family((x.get("original_language") or ""), l):
                continue                          # ② 原名即该语区正式名称 → 不需要英文
            need.add((mt, tid))                   # ③ 需要英文兜底
    missing = sorted(k for k in need if k not in en_map)
    if missing:
        print(f"  英文兜底补查 {len(missing)} 个（去重后）…", flush=True)
        with ThreadPoolExecutor(max_workers=6) as ex:
            futs = {ex.submit(_fetch_en_title, mt, tid): (mt, tid) for mt, tid in missing}
            for fut in as_completed(futs):
                k = futs[fut]
                try:
                    en_map[k] = fut.result()
                except Exception:
                    en_map[k] = ""
    print(f"  英文名缓存 {len(en_map)} 条 | 补查请求 {len(missing)} 次", flush=True)

    # ===== 生成最终快照 =====
    cells = {}
    for key, (r, l, g, items) in raw_cells.items():
        mt = MEDIA_TYPE[g]
        rows = []
        for x, source, relaxed in items:
            tid = int(x.get("id") or 0)
            en_title = en_map.get((mt, tid), "")
            row = to_row_hot_search(x, g, l, len(rows) + 1, source, relaxed, len(rows), en_title)
            if row:
                rows.append({k: v for k, v in row.items() if not k.startswith("_")})
        if rows:
            cells[key] = {
                "region": r, "lang": l, "group": g, "total": len(rows), "items": rows,
            }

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
