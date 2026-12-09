#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 云端快照构建器

把 engine.py 中所有「请求时重计算」前置到构建期：
  1. 影片主表 + 预计算字段（归一片名 / 题材集合 / 评分 / 年代）
  2. 标签字典（推荐打分用）
  3. 人物倒排索引（搜索用）
  4. 冷启动题库
  5. 全局 facets + 筛选元数据
  6. 推荐候选池（每域 Top-N，供 Workers 10ms CPU 内完成宫格打分）

产物：cloud/snapshot/*.json（gzip 可选，产物直接上传 R2）
运行期 worker.py 只读这些文件，不再加载 82MB SQLite。
"""
import os, sys, json, gzip, math, unicodedata, re, argparse, collections, bisect, datetime

HERE = os.path.dirname(os.path.abspath(__file__))
DEMO = os.path.dirname(HERE)
sys.path.insert(0, DEMO)

from engine import DIM_EXPERIENCE, DIM_WEIGHT, DOMAIN_NAME  # noqa: E402

MIRROR = os.path.join(DEMO, "..", "yingju-m1", "data", "mirror.db")
OUT = os.path.join(HERE, "snapshot")

POOL_PER_DOMAIN = 150   # 每域推荐候选数，9 域共 1350 部（宫格只需 12）
SEARCH_LIMIT = 24

# 兼容旧开关：默认 0，改由「分语区烂片熔断 + 同池分位」决定准入；
# 若显式设 SNAPSHOT_MIN_VOTE>0，则额外再卡一条绝对分线（会违反宽进原则，仅用于回滚）。
MIN_VOTE = float(os.environ.get("SNAPSHOT_MIN_VOTE", "0"))

# 语区池：按制片语区而非界面语言划分，禁止跨池直接比较原始分数。
POOL_OF_DOMAIN = {1: "zh", 2: "zh", 3: "ja", 4: "ko", 5: "en_other", 6: "en_other",
                  7: "latam", 8: "sea", 9: "in", 0: "unknown"}
# origin_country → 域：用于构建期修正 build_mirror.py 的 production_countries 误判。
# 无法判定的影片归入域 0 / unknown 池，不默认塞进华语池污染画像。
ORIGIN_DOMAIN = {"CN": 1, "HK": 2, "TW": 2, "JP": 3, "KR": 4, "US": 5, "CA": 5, "GB": 6}
for _c in ("AL","AD","AT","BY","BE","BA","BG","HR","CZ","DK","EE","FI","FR","DE","GR","HU",
           "IS","IE","IT","LV","LI","LT","LU","MT","MD","MC","ME","NL","MK","NO","PL","PT",
           "RO","RU","SM","RS","SK","SI","ES","SE","CH","UA"):
    ORIGIN_DOMAIN.setdefault(_c, 6)
# 新域按 origin_country 精确修正，避免误落华语/欧洲池。
for _c in ("MX","BR","AR","CL","CO","PE","VE","EC","BO","PY","UY","CU","DO","HT",
           "GT","HN","SV","NI","CR","PA","PR","BZ"):
    ORIGIN_DOMAIN.setdefault(_c, 7)
for _c in ("TH","VN","ID","MY","SG","PH","MM","KH","LA","BN","TL"):
    ORIGIN_DOMAIN.setdefault(_c, 8)
ORIGIN_DOMAIN.setdefault("IN", 9)
POOL_MIN_VOTES = {"zh": 30, "ja": 30, "ko": 30, "en_other": 30, "latam": 30,
                  "sea": 30, "in": 30, "unknown": 30}   # 防噪音最低有效人数
POOL_FLOOR = {"zh": 5.6, "ja": 5.6, "ko": 5.6, "en_other": 5.6,
              "latam": 5.6, "sea": 5.6, "in": 5.6}      # TMDb 兜底烂片熔断线
POOL_PRIOR = {"zh": 6.5, "ja": 6.5, "ko": 6.5, "en_other": 6.5, "latam": 6.5,
              "sea": 6.5, "in": 6.5, "unknown": 6.0}    # 贝叶斯平滑先验均分
POOL_M = {"zh": 200, "ja": 50, "ko": 50, "en_other": 200, "latam": 200,
          "sea": 200, "in": 200, "unknown": 100}        # 先验权重
REGION_OF_DOMAIN = {1: "cn", 3: "jp", 4: "kr", 5: "us", 6: "eu",
                    7: "latam", 8: "sea", 9: "in"}
# 细项国家码 → 用户可见桶：与 Worker _REGION_GROUPS 严格对齐（含 11 桶，MX 归拉美不归美加）。
# region 必须由此推导，才能与 countries 细项自洽；未映射的码（RU/AU/TR 等）落 other，不臆断、不放宽。
COUNTRY_REGION = {
    "CN": "cn", "HK": "hk", "TW": "tw", "JP": "jp", "KR": "kr",
    "US": "us", "CA": "us",
    "MX": "latam", "BR": "latam", "AR": "latam", "CL": "latam", "CO": "latam",
    "PE": "latam", "VE": "latam", "EC": "latam", "BO": "latam", "PY": "latam",
    "UY": "latam", "CU": "latam", "DO": "latam", "HT": "latam", "GT": "latam",
    "HN": "latam", "SV": "latam", "NI": "latam", "CR": "latam", "PA": "latam",
    "PR": "latam", "BZ": "latam",
    "TH": "sea", "VN": "sea", "ID": "sea", "MY": "sea", "SG": "sea", "PH": "sea",
    "MM": "sea", "KH": "sea", "LA": "sea", "BN": "sea", "TL": "sea",
    "IN": "in",
}
for _c in ("GB", "FR", "DE", "IT", "ES", "NL", "SE", "NO", "DK", "FI", "PL", "CH",
           "AT", "BE", "PT", "IE", "GR", "CZ", "HU", "RO", "LU", "IS", "RS", "BG", "UA"):
    COUNTRY_REGION.setdefault(_c, "eu")


def region_from_countries(countries, fallback="other"):
    """用 origin_country 细项推导主桶，与 countries 自洽。
    细项为空时用 fallback（domain 初判）；有细项但都不可映射则落 other，不臆断。
    合拍片取第一个可映射国家作展示主桶；查询期按 OR 匹配细项，仍可命中多个桶。
    """
    for c in (countries or []):
        r = COUNTRY_REGION.get(str(c).strip().upper())
        if r:
            return r
    return "other" if countries else (fallback or "other")


NEW_FILM_DAYS = 90
REGION_MAP = os.path.join(HERE, "..", "..", "yingju-m1", "data", "region_map.json")
RAW_DIR = os.path.join(DEMO, "..", "yingju-m1", "data", "raw")
_GEO_CACHE = {}

# 语言矩阵 14 桶（岛/华语3 + 亚洲4 + 欧美6 + 其它1）。繁中=台湾出品的华语片，
# 字幕维度暂不引入。原声优先：粤语只认 original_language 或 HK 产地，不用 spoken 配音。
LANG_MATRIX = ("hans", "hant", "yue", "ja", "ko", "hi", "th",
               "en", "es", "fr", "de", "it", "ru", "other")
_ORIG_TO_BUCKET = {"ja": "ja", "ko": "ko", "hi": "hi", "th": "th", "en": "en",
                   "es": "es", "fr": "fr", "de": "de", "it": "it", "ru": "ru"}
_HUAYU_ORIG = {"zh", "cn", "yue", "chi", "zho"}


def lang_tags_of(orig, countries):
    """附件《语言算法》多字段优先级路由，按原声判定，一部片可多标签。

    华语：粤语（orig=cn/yue 或 HK 产地+zh/cn）＞繁中（TW 产地）＞简中（CN 产地且非粤）。
    外语：original_language 精确映射到 10 个外语桶；其余落其它。
    用 original_language 而非 spoken_languages：后者含配音（如《银翼杀手》有粤语配音列
    'cn'），若采信会把 81 部英/日/韩原声片误判成粤语片——与附件第 75 行"只认原声"一致。
    """
    orig = str(orig or "").strip().lower()
    cs = {str(c).strip().upper() for c in (countries or [])}
    tags = set()
    # 1) 粤语（最优先，多标签）
    if orig in ("cn", "yue") or ("HK" in cs and orig in ("zh", "chi", "zho")):
        tags.add("yue")
    # 2) 繁中：台湾出品的华语片
    if "TW" in cs and (orig in _HUAYU_ORIG or not orig):
        tags.add("hant")
    # 3) 简中：大陆出品、非粤语
    if "CN" in cs and "yue" not in tags and (orig in _HUAYU_ORIG or not orig):
        tags.add("hans")
    # 4) 外语按原语言精确映射
    if orig in _ORIG_TO_BUCKET:
        tags.add(_ORIG_TO_BUCKET[orig])
    # 5) 兜底：华语但无中港台产地、或未知语种 → 其它（不臆断）
    if not tags:
        tags.add("other")
    return [k for k in LANG_MATRIX if k in tags]


def raw_geo(mid):
    """从 TMDB 原始详情保留细项，供查询期映射（混合方案）。

    region 仍按现有规则预聚合入库；细项只做兜底与未来拆桶，不参与准入。
    国家码取 origin_country 优先、production_countries 兜底；语言只取原语言，
    不用 spoken_languages，避免把片中少量对白误判为制片语言。
    """
    key = str(mid)
    if key in _GEO_CACHE:
        return _GEO_CACHE[key]
    path = os.path.join(RAW_DIR, key + ".json")
    d = None
    if os.path.isfile(path):
        try:
            with open(path, encoding="utf-8") as f:
                d = json.load(f)
        except Exception:
            d = None
    if not d:
        _GEO_CACHE[key] = ([], [], ["other"])
        return [], [], ["other"]
    countries = []
    for c in (d.get("origin_country") or []):
        c = str(c).strip().upper()
        if len(c) == 2 and c.isalpha() and c not in countries:
            countries.append(c)
    if not countries:
        for pc in (d.get("production_countries") or []):
            c = str((pc or {}).get("iso_3166_1") or "").strip().upper()
            if len(c) == 2 and c.isalpha() and c not in countries:
                countries.append(c)
    lang = str(d.get("original_language") or "").strip().lower()
    langs = [lang] if len(lang) in (2, 3) and lang.isalpha() else []
    tags = lang_tags_of(lang, countries)
    _GEO_CACHE[key] = (countries, langs, tags)
    return countries, langs, tags


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


def decade_of(year):
    if not year:
        return None
    if year < 1980:
        return "1980s前"
    return f"{year // 10 * 10}s"


def jdump(obj, name, gz=True):
    raw = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    path = os.path.join(OUT, name + ".json")
    with open(path, "wb") as f:
        f.write(raw)
    if gz:
        with gzip.open(path + ".gz", "wb", compresslevel=9) as f:
            f.write(raw)
    print(f"  {name}: {len(raw)/1048576:.2f} MB"
          + (f" -> {os.path.getsize(path+'.gz')/1048576:.2f} MB gz" if gz else ""))
    return raw


def percentile_map(values):
    """池内相对分位：小于比例 + 0.5 × 相等比例，范围 [0,1]。"""
    ordered = sorted(values)
    n = len(ordered)

    def pct(v):
        if not n:
            return 0.5
        lo = bisect.bisect_left(ordered, v)
        hi = bisect.bisect_right(ordered, v)
        return round((lo + 0.5 * (hi - lo)) / n, 4)

    return pct


def smoothed(vote_count, vote_avg, pool):
    """小样本贝叶斯平滑，防零星高分冲到池内前列。"""
    v = max(0, int(vote_count or 0))
    s = float(vote_avg or 0)
    m = POOL_M[pool]
    return (v * s + m * POOL_PRIOR[pool]) / (v + m)


def is_new_release(release_date, today):
    try:
        d = datetime.date.fromisoformat(str(release_date)[:10])
    except Exception:
        return False
    return 0 <= (today - d).days <= NEW_FILM_DAYS


def qualifies(m, pool, today):
    """宽进：只滤烂片，不设高分门槛；多源交叉豁免 + 新片保护期。"""
    v = int(m.get("vote_count") or 0)
    s = float(m.get("vote_avg") or 0)
    douban = m.get("douban_score")
    if is_new_release(m.get("release_date"), today) and v > 0:
        return True
    if v < POOL_MIN_VOTES[pool]:
        return False
    if s < POOL_FLOOR[pool] and not (douban and douban >= 6.0):
        return False
    if s < 4.5 and not (douban and douban >= 6.0):
        return False
    if douban and douban < 4.5 and s < 6.0:
        return False
    return True


def build_i18n(allowed, by_id, catalog, light_items, cold_items):
    """生成各语言「预本地化」快照：catalog_<lang> / light_<lang> / coldstart_<lang>。

    直接把该语言的片名/简介/海报写进快照，Worker 按 lang 读取对应文件，
    无需在请求期额外解析一张 i18n 映射表（避免 Worker CPU 超限）。
    源数据：yingju-m1/data/i18n_raw.json（fetch_i18n.py 产出）；
    繁体由 OpenCC 从简体标题/简介转换。
    """
    raw_path = os.path.abspath(os.path.join(HERE, "..", "..", "yingju-m1", "data", "i18n_raw.json"))
    if not os.path.isfile(raw_path):
        print("  [i18n] 未找到 i18n_raw.json，跳过多语言快照")
        return
    raw = json.load(open(raw_path, encoding="utf-8"))
    langmap = {"en": "en-US", "ja": "ja-JP", "ko": "ko-KR"}
    allowed_s = {str(i) for i in allowed}

    def fields(mid):
        rec = raw.get(str(mid))
        if not rec:
            return None
        src = rec.get("en-US") or {}
        out = {}
        for lang, key in langmap.items():
            d = rec.get(key) or {}
            out[lang] = (d.get("t") or "", d.get("o") or "", d.get("p") or "")
        if not any(out.values()):
            return None
        return out

    try:
        import opencc
        conv = opencc.OpenCC("s2t")
    except Exception:
        conv = None

    for lang in list(langmap) + (["hant"] if conv else []):
        def loc(t, o, p, mid):
            if lang == "hant":
                return (conv.convert(t) if t else t, conv.convert(o) if o else o, p)
            f = fields(mid)
            if not f:
                return (t, o, p)
            lt, lo, lp = f.get(lang, ("", "", ""))
            return (lt or t, lo or o, lp or p)

        cat = []
        for m in catalog:
            mid = m["tmdb_id"]
            t, o, p = loc(m.get("title_cn") or "", m.get("overview") or "", m.get("poster_path") or "", mid)
            x = dict(m)
            x["title_cn"] = t
            if o:
                x["overview"] = o
            x["poster_path"] = p
            x["_n_cn"] = norm(t)
            cat.append(x)
        jdump(cat, "catalog_" + lang, gz=True)

        # 按 id 分桶的详情表：Worker 详情接口只读一个 ~1MB 桶，避免解析 19MB 全表触发 CPU 超限
        NB = 24
        buckets = [[] for _ in range(NB)]
        for x in cat:
            buckets[x["tmdb_id"] % NB].append(x)
        for i, b in enumerate(buckets):
            jdump({str(x["tmdb_id"]): x for x in b}, f"dbucket_{lang}_{i}", gz=False)

        lig = []
        for m in light_items:
            mid = m["tmdb_id"]
            t, o, p = loc(m.get("title_cn") or "", "", m.get("poster_path") or "", mid)
            x = dict(m)
            x["title_cn"] = t
            x["poster_path"] = p
            x["_n_cn"] = norm(t)
            lig.append(x)
        jdump({"items": lig}, "light_" + lang, gz=True)

        col = []
        for c in cold_items:
            t, o, p = loc(c.get("title") or "", "", (c.get("poster") or ""), c["id"])
            x = dict(c)
            x["title"] = t
            if p:
                x["poster"] = p
            col.append(x)
        jdump(col, "coldstart_" + lang, gz=False)


def build():
    import sqlite3
    db = sqlite3.connect(f"file:{MIRROR}?mode=ro&immutable=1", uri=True)
    db.row_factory = sqlite3.Row

    # ---------- 1. 影片主表（分语区宽进：只滤烂片） ----------
    cols = ("tmdb_id, title_cn, title_orig, year, domain, vote_avg, vote_count, "
            "douban_score, poster_path, genres, runtime, overview, quality_tier, release_date")
    today = datetime.date.today()
    region_map = {}
    if os.path.isfile(REGION_MAP):
        try:
            region_map = json.load(open(REGION_MAP, encoding="utf-8"))
        except Exception:
            region_map = {}
    def correct_domain(mid, dom, origin):
        """构建期修正 domain：origin_country 优先于 production_countries 的初判。
        仅修正华语域(1/2)里 origin 明确指向别域的影片；其余域保持不动。
        返回 (domain, region_override)；origin 缺失且初判华语时保留原华语域。
        """
        if dom not in (1, 2):
            return dom, None
        if not origin:
            return dom, None           # 缺失 origin：保留初判，不做臆断
        mapped = {ORIGIN_DOMAIN.get(c) for c in origin if ORIGIN_DOMAIN.get(c)}
        if not mapped:
            return dom, None
        # origin 命中华语域：按 CN/HK/TW 精确化
        if mapped & {1, 2}:
            if 1 in mapped:
                return 1, "cn"
            return 2, ("hk" if "HK" in origin else "tw" if "TW" in origin else "zh_other")
        # origin 明确指向其它域：修正到该域（多 origin 取优先级最高的非华语域）
        for d in (3, 4, 5, 6):
            if d in mapped:
                return d, None
        return dom, None

    fixed_domain = collections.Counter()
    catalog = []
    for r in db.execute(f"SELECT {cols} FROM movie"):
        m = dict(r)
        mid = m["tmdb_id"]
        origin = region_map.get(str(mid), [])
        new_dom, region_override = correct_domain(mid, m["domain"], origin)
        if new_dom != m["domain"]:
            fixed_domain[f"{m['domain']}->{new_dom}"] += 1
            m["domain"] = new_dom
        pool = POOL_OF_DOMAIN.get(m["domain"], "en_other")
        if MIN_VOTE > 0 and float(m.get("vote_avg") or 0) < MIN_VOTE:
            continue
        if not qualifies(m, pool, today):
            continue
        m["pool"] = pool
        # 混合方案：细项先取原始国家/语言码，并按语言算法生成 14 桶 lang_tags。
        m["countries"], m["langs"], m["lang_tags"] = raw_geo(mid)
        # region 由 origin_country 细项推导，强制与 countries 自洽，杜绝 826 部预聚合错位。
        # 华语域保留 correct_domain 的精确细分（hk/tw/cn/zh_other）；其余用细项推导。
        if region_override:
            m["region"] = region_override
        elif m["domain"] == 2:
            ccs = m["countries"] or origin
            m["region"] = "hk" if "HK" in ccs else ("tw" if "TW" in ccs else "zh_other")
        else:
            fallback = "unknown" if m["domain"] == 0 else REGION_OF_DOMAIN.get(m["domain"], "other")
            m["region"] = region_from_countries(m["countries"], fallback)
        m["_n_cn"] = norm(m["title_cn"])
        m["_n_orig"] = norm(m["title_orig"])
        m["_gs"] = sorted(json.loads(m["genres"] or "[]"))
        m["_score"] = m["douban_score"] or m["vote_avg"] or 0
        m["_dec"] = decade_of(m["year"])
        catalog.append(m)

    # 1a. 同池相对分位：贝叶斯平滑口碑分位 + 热度分位（四级兜底）
    tilde_by_pool = collections.defaultdict(list)
    pop_by_pool = collections.defaultdict(list)
    douban_zh = []
    for m in catalog:
        p = m["pool"]
        m["_tilde"] = smoothed(m.get("vote_count"), m.get("vote_avg"), p)
        tilde_by_pool[p].append(m["_tilde"])
        m["_logpop"] = math.log1p(max(0, int(m.get("vote_count") or 0)))
        pop_by_pool[p].append(m["_logpop"])
        if p == "zh" and m.get("douban_score") and m["douban_score"] >= 6.0:
            douban_zh.append(m["douban_score"])
    pct_tilde = {p: percentile_map(v) for p, v in tilde_by_pool.items()}
    pct_pop = {p: percentile_map(v) for p, v in pop_by_pool.items()}
    pct_douban = percentile_map(douban_zh)
    for m in catalog:
        p = m["pool"]
        m["p"] = pct_pop[p](m["_logpop"])
        if is_new_release(m.get("release_date"), today) and (m.get("vote_count") or 0) > 0:
            m["q"], m["tier"] = 0.55, 4           # 新片保护期免检
        elif p == "zh" and m.get("douban_score") and m["douban_score"] >= 6.0:
            m["q"], m["tier"] = pct_douban(m["douban_score"]), 1   # 主场豆瓣分位
        elif (m.get("vote_count") or 0) >= POOL_MIN_VOTES[p]:
            m["q"], m["tier"] = pct_tilde[p](m["_tilde"]), 2      # 同池 TMDb 兜底
        else:
            m["q"] = round(0.60 * m["p"] + 0.40 * 0.50, 4)
            m["tier"] = 3                                          # 同池热度折中
        m.pop("_tilde", None)
        m.pop("_logpop", None)

    by_id = {m["tmdb_id"]: m for m in catalog}
    allowed = set(by_id)   # 派生数据只保留入选影片，避免孤立 id
    pool_stat = collections.Counter(m["pool"] for m in catalog)
    print(f"  分语区准入：{dict(pool_stat)}，共 {len(catalog)} 部", flush=True)
    print(f"  origin 修正 domain：{dict(fixed_domain)}", flush=True)
    jdump(catalog, "catalog")

    NB = 24
    _b = [[] for _ in range(NB)]
    for _m in catalog:
        _b[_m["tmdb_id"] % NB].append(_m)
    for _i, _bucket in enumerate(_b):
        jdump({str(x["tmdb_id"]): x for x in _bucket}, f"dbucket_zh_{_i}", gz=False)

    # 1a. 精简影片表（去掉 overview 长文本，供筛选/搜索；约 4MB）
    keep = ("tmdb_id", "title_cn", "title_orig", "year", "domain", "vote_avg", "vote_count",
            "douban_score", "poster_path", "genres", "runtime", "quality_tier",
            "pool", "region", "countries", "langs", "lang_tags", "q", "p", "tier",
            "_n_cn", "_n_orig", "_gs", "_score", "_dec")
    light_items = [{k: m.get(k) for k in keep} for m in catalog]
    jdump({"items": light_items}, "light")

    # 1b. 倒排索引（把全表扫描变成集合交集）
    inv_genre, inv_dim, inv_dec, inv_score = {}, {}, {}, {}
    for m in catalog:
        mid = m["tmdb_id"]
        for g in m["_gs"]:
            inv_genre.setdefault(g, []).append(mid)
        if m["_dec"]:
            inv_dec.setdefault(m["_dec"], []).append(mid)
        s = m["_score"] or 0
        for band in (f"{int(s//10*10):02d}", f"{int(s//5*5):02d}"):
            inv_score.setdefault(band, []).append(mid)
    for t in db.execute("SELECT movie_id, dimension, code FROM tag"):
        if t["movie_id"] in allowed:
            inv_dim.setdefault(t["dimension"] + "|" + t["code"], []).append(t["movie_id"])
    # 归一片名 → id（精确匹配）；2 字前缀 → id（包含匹配先粗筛，限制每条 40 部防爆体积）
    name_exact, name_p2 = {}, {}
    for m in catalog:
        mid = m["tmdb_id"]
        for key in (m["_n_cn"], m["_n_orig"]):
            if not key:
                continue
            name_exact.setdefault(key, []).append(mid)
            if len(key) >= 2 and len(name_p2.get(key[:2], [])) < 40:
                name_p2.setdefault(key[:2], []).append(mid)
    jdump({"genre": inv_genre, "dim": inv_dim, "dec": inv_dec,
           "score": inv_score, "name_exact": name_exact, "name_p2": name_p2}, "index")

    # ---------- 2. 标签 ----------
    tags = {}
    for t in db.execute("SELECT movie_id, dimension, code FROM tag"):
        if t["movie_id"] not in allowed:
            continue
        tags.setdefault(t["movie_id"], {}).setdefault(t["dimension"], []).append(t["code"])
    jdump(tags, "tags")

    # 题库标注：风格探针片 + 大众高认知片，供冷启动按阅历/代际分层抽样
    # 风格探针 = 12 维体验标签中处于极端小众区间的作品（探测慢节奏 / 压抑 / 烧脑 / 荒诞等）
    PROBE_CODES = {
        "非线性烧脑", "开放结局", "荒诞讽刺", "黑色幽默", "心理惊悚",
        "末日废土", "赛博朋克", "血浆杀戮", "密室困局", "心理恐怖",
        "本格推理", "黑暗童话", "生存冒险",
    }
    cold_flags = {}
    for tid, td in tags.items():
        codes = {c for cs in td.values() for c in cs}
        cold_flags[tid] = {
            "probe": 1 if codes & PROBE_CODES else 0,
            "hot": 1 if ("高热" in codes or (by_id.get(tid, {}).get("vote_count") or 0) >= 5000) else 0,
        }

    # ---------- 3. 人物倒排 ----------
    dirs, casts = {}, {}
    for p in db.execute("SELECT movie_id, role, name, ord FROM people ORDER BY ord"):
        if p["movie_id"] not in allowed:
            continue
        if p["role"] == "director":
            dirs.setdefault(p["name"], []).append(p["movie_id"])
        elif p["role"] == "cast":
            casts.setdefault(p["name"], []).append(p["movie_id"])
    people = {}
    for name, mids in dirs.items():
        people[name] = {"r": "导演", "m": mids[:60]}
    for name, mids in casts.items():
        if name in people:
            continue
        people[name] = {"r": "演员", "m": mids[:60]}
    jdump(people, "people")

    # ---------- 4. 冷启动 ----------
    cold = [dict(r) for r in db.execute(
        "SELECT tmdb_id, title, year, domain, batch_no FROM coldstart_item")]
    coldout = []
    for r in cold:
        if r["tmdb_id"] not in allowed:
            continue
        m = by_id.get(r["tmdb_id"])
        fl = cold_flags.get(r["tmdb_id"], {})
        coldout.append({
            "id": r["tmdb_id"], "title": r["title"], "year": r["year"],
            "domain": r["domain"],
            "domain_name": DOMAIN_NAME.get(r["domain"], ""),
            "poster": f"/posters/w342/{m['poster_path'].replace('/', '_')}" if m and m["poster_path"] else None,
            "probe": fl.get("probe", 0), "hot": fl.get("hot", 0),
        })
    jdump(coldout, "coldstart", gz=False)
    # 校准题库 ID：推荐候选池按原则二剔除这些题，避免“刚测过又推同一批”
    jdump([c["id"] for c in coldout], "cold_ids", gz=False)

    # ---------- 5. 元数据 + 全局 facets ----------
    exp, exp_n = {}, {}
    for dim in DIM_EXPERIENCE:
        # 用过滤后的 tags 字典统计，保证与入选影片一致
        cnt = collections.Counter()
        for td in tags.values():
            for code in td.get(dim, []):
                cnt[code] += 1
        vals = [{"code": c, "n": n} for c, n in cnt.most_common()]
        if vals:
            exp[dim] = vals
            exp_n[dim] = sum(1 for td in tags.values() if td.get(dim))
    gdist = {}
    for m in catalog:
        for g in m["_gs"]:
            gdist["题材|" + g] = gdist.get("题材|" + g, 0) + 1
        gdist["域|" + str(m["domain"])] = gdist.get("域|" + str(m["domain"]), 0) + 1
        if m["_dec"]:
            gdist["年代|" + m["_dec"]] = gdist.get("年代|" + m["_dec"], 0) + 1
    subdist = {}
    for t in db.execute("SELECT movie_id, code FROM tag WHERE dimension='题材子类'"):
        if t["movie_id"] in allowed:
            subdist[t["code"]] = subdist.get(t["code"], 0) + 1
    meta = {
        "domains": [{"id": k, "name": v} for k, v in DOMAIN_NAME.items()],
        "decades": ["1980s前", "1980s", "1990s", "2000s", "2010s", "2020s"],
        "experience": exp, "counts": exp_n,
        "gdist": gdist, "subdist": subdist,
        "pools": dict(collections.Counter(m["pool"] for m in catalog)),
        "regions": dict(collections.Counter(m["region"] for m in catalog)),
        "lang_matrix": {k: sum(1 for m in catalog if k in m.get("lang_tags", [])) for k in LANG_MATRIX},
        "total": len(catalog),
        # 构建期统一生成当前年份，Worker 读取后不再依赖硬编码常量跨年更新
        "current_year": today.year,
        # 内容模型：Work → Season → Episode；电影是 work_type='movie' 的单季单集特例。
        # 剧集/综艺上线时按同一结构填充，前端无需重构。
        "content_model": {
            "schema": "Work>Season>Episode",
            "levels": {
                "work": {"desc": "作品主体（电影/剧集/综艺），推荐与画像以 Work 为单位"},
                "season": {"desc": "季；电影固定 1 季"},
                "episode": {"desc": "集；电影固定 1 集"},
            },
            "work_types": {
                "movie": {"seasons": 1, "episodes_per_season": 1, "note": "电影为特例，单季单集"},
                "series": {"seasons": ">=1", "episodes_per_season": ">=1", "status": "planned"},
                "variety": {"seasons": ">=1", "episodes_per_season": ">=1", "status": "planned"},
            },
        },
    }
    jdump(meta, "meta")

    # ---------- 6. 推荐候选池（同池口碑分位 + 同池热度分位） ----------
    def static_score(m):
        """仅用于池内预排序；不再跨语区拿原始评分硬比。"""
        return round(0.62 * m["q"] + 0.38 * m["p"], 4)

    pools = {}
    for d in DOMAIN_NAME:
        pool = POOL_OF_DOMAIN.get(d, "en_other")
        cands = [m for m in catalog if m["domain"] == d
                 and (m["vote_count"] or 0) >= POOL_MIN_VOTES[pool]
                 and "纪录片" not in m["_gs"] and "音乐歌舞" not in m["_gs"]]
        cands.sort(key=lambda m: -static_score(m))
        pools[str(d)] = [{
            "id": m["tmdb_id"], "s": static_score(m),
            "q": m["q"], "p": m["p"], "tier": m["tier"],
            "pool": pool, "r": m["region"],
            "t": m["_gs"], "tags": tags.get(m["tmdb_id"], {}),
        } for m in cands[:POOL_PER_DOMAIN]]
    jdump(pools, "pools")

    # ---------- 7. 多语言快照 ----------
    build_i18n(allowed, by_id, catalog, light_items, coldout)

    db.close()
    print(f"\n快照完成，产物目录：{OUT}")


if __name__ == "__main__":
    build()
