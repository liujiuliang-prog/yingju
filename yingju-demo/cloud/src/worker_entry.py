#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 原生 Python Worker（无第三方依赖）

所有数据来自 KV 快照；用户态来自 D1。用普通 `wrangler deploy` 即可部署，
不需要 pywrangler / uv / FastAPI 打包。
"""
import collections
import hashlib
import json
import math
import re
import time as _time
import unicodedata
import uuid
from urllib.parse import parse_qs, quote, urlsplit

from workers import Response, WorkerEntrypoint, fetch
try:
    import taste_engine as TE
except Exception:
    TE = None  # 降级：保留旧画像逻辑
try:
    import rec_engine as RE
except Exception:
    RE = None  # 降级：推荐 v2 不可用时前端回退 home/grid
try:
    import rec_funnel as RF
except Exception:
    RF = None  # 降级：v1.3 漏斗不可用时回退 v2 五策略
try:
    import talent_reco as TR
except Exception:
    TR = None  # 降级：契约影人平替不可用时，推荐走原题材个性化
try:
    import talent_contract as CT
    from contract_subs import CONTRACT_SUBS as _CONTRACT_SUBS
except Exception:
    CT = None  # 降级：契约平替模块不可用时，退回 talent_reco 同温层表
    _CONTRACT_SUBS = {}
try:
    from zh_hans import t2s as _t2s
except Exception:
    def _t2s(s):
        return s  # 降级：繁简模块缺失时原文返回（不影响主流程）

TMDB_IMG = "https://image.tmdb.org/t/p/w342"          # 列表/海报墙：多图小图，显示尺寸小、够清晰且省流量
TMDB_POSTER_HD = "https://image.tmdb.org/t/p/w500"    # 详情页专用：竖版海报大图（详情图少，提升质感）
TMDB_BACKDROP = "https://image.tmdb.org/t/p/w1280"    # 详情页顶部 hero：横版剧照大图（TV 全宽需要）
CACHE = {}
# 2027-01-02：isolate 级缓存按「解析后 Python 对象内存」设上限并 LRU 淘汰。
# 实测 light 10.56MB -> 45.4MB、works_tv_full 9.65MB -> 44.3MB（约文本 4.3~4.6 倍）；
# Workers Free 单 isolate 128MB，多端点各读一份大快照会累加触发 Error 1102。
_CACHE_COST = {}
_CACHE_MAX_BYTES = 72 * 1024 * 1024
_CACHE_RAW_FACTOR = 4.5


def _cache_trim(need=0):
    """按插入序淘汰最旧的非派生键；测试直接 CACHE.clear() 后 _CACHE_COST 自愈。"""
    if not CACHE:
        _CACHE_COST.clear()
        return
    total = sum(_CACHE_COST.get(k, 0) for k in CACHE)
    while total + need > _CACHE_MAX_BYTES and len(CACHE) > 1:
        for k in CACHE:
            if k.startswith("_"):
                continue
            total -= _CACHE_COST.pop(k, 0)
            del CACHE[k]
            break
        else:
            break


_TASTE_READY = False

# ---- 中国大陆合规隐藏名单（精准单片，不做内容启发式，不过敏）----
# 仅当请求 IP 归属中国大陆（CF-IPCountry=CN）时生效：
#   · 推荐 / 首页 / 榜单 / 筛选：完全不出现（在 by_id 构建处剔除）；
#   · 搜索命中 / 直接拼 id 详情：返回统一合规文案占位卡片，而非真实内容。
# 海外请求完全不受影响，快照仍保留全量数据。增删名单只需改这一个集合。
import contextvars as _cv
CN_HIDDEN_IDS = frozenset({551653})          # 551653 巴拿马文件：政治敏感，大陆不显示
CN_BLOCK_NOTICE = "抱歉，根据国家政策法规，我们无法为您显示此影片内容"
_is_cn = _cv.ContextVar("is_cn", default=False)


def _cn_hidden(tid):
    """当前请求是否大陆且该片在隐藏名单内。"""
    try:
        return bool(_is_cn.get()) and int(tid) in CN_HIDDEN_IDS
    except Exception:
        return False


def blocked_card(tid):
    """大陆合规占位卡片：前端按 blocked 标记显示文案，APP 复用同一 API 得到同样结果。"""
    return {"id": int(tid), "tmdb_id": int(tid), "title": CN_BLOCK_NOTICE,
            "blocked": True, "notice": CN_BLOCK_NOTICE, "poster": None,
            "year": None, "vote_avg": None, "vote_count": None, "genres": []}
# 四态偏好权重（liu 8223879346 定稿）：超爱 favorite=1.6 > 喜欢 want_watch=1.0 > 已观看 0.8 > 一般 -0.25 > 不喜欢 -1.3
STATE_W = {"favorite": 1.6, "want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
FAV_MOVIE_W = 3.0   # 自选最爱影片：高于普通表态
FAV_DIRECTOR_W = 3.6  # 自选最爱导演
FAV_CAST_W = 2.4    # 自选最爱演员
DIM_W = {"题材": 1.0, "题材子类": 0.7, "年代": 0.35, "节奏": 0.45, "基调": 0.5,
         "情绪反应": 0.5, "场面": 0.4, "叙事": 0.4, "深度": 0.35, "尺度": 0.2, "热度": 0.2}
# 当前年份用于“近 3–5 年”槽位与年龄推算；优先由 meta 快照下发（构建期生成），
# 常量仅为兜底，避免跨年人工改代码。
CURRENT_YEAR = 2026
_RUNTIME_YEAR = CURRENT_YEAR


def current_year(meta=None):
    """运行时年份：meta 快照中的 current_year 优先，降级用常量。"""
    if meta:
        try:
            y = int(meta.get("current_year") or 0)
            if 2000 <= y <= 2100:
                return y
        except Exception:
            pass
    return _RUNTIME_YEAR
# 出生年代 → 客观出生年份区间（十年一档，界面只提供该客观时间段，不让用户填精确年龄）
GENERATION_BIRTH = {"g10": (2010, 2019), "g00": (2000, 2009), "g90": (1990, 1999),
                    "g80": (1980, 1989), "g70": (1970, 1979), "g60": (1960, 1969),
                    "g50": (1950, 1959)}
# 代际 → 14–30 岁黄金观影窗口（由出生年份区间推导，用于校准题年代锚定，不限制最终推荐年代）
GENERATION_WINDOW = {}
for _g, (_by0, _by1) in GENERATION_BIRTH.items():
    _hi = min(_by1 + 30, CURRENT_YEAR) if _g != "g50" else 1989  # 50 后及更早：窗口封顶在 80 年代
    GENERATION_WINDOW[_g] = (_by0 + 14, _hi)


def age_from_generation(gen):
    """年龄由客观出生年份区间推算（取区间中点，作为近似值）。

    用户不再填写精确年龄；未选出生年代则返回 0，表示未知。
    g50（50 后及更早）区间开放，中点按 1950 计，避免年龄被高估。
    """
    rng = GENERATION_BIRTH.get(gen)
    if not rng:
        return 0
    mid = rng[0] if gen == "g50" else (rng[0] + rng[1]) / 2
    return max(5, min(110, int(CURRENT_YEAR - mid)))


EXPERIENCES = ("novice", "casual", "enthusiast")
SLOT_NAMES = {"recent": "近期佳作", "subjective": "主观挖掘",
              "classics": "经典补看", "explore": "跨界探索"}
SLOT_QUOTA = {"recent": 4, "subjective": 4, "classics": 2, "explore": 2}

# 语区池 / 地区：与 build_snapshot.py 一致，禁止跨池直接比较原始评分
POOL_OF_DOMAIN = {1: "zh", 2: "zh", 3: "ja", 4: "ko", 5: "en_other", 6: "en_other", 0: "unknown"}
POOL_OF_REGION = {"cn": "zh", "hk": "zh", "tw": "zh", "zh_other": "zh",
                  "jp": "ja", "kr": "ko", "us": "en_other", "eu": "en_other",
                  "unknown": "unknown"}
DOM_OF_REGION = {"cn": {1}, "hk": {2}, "tw": {2}, "jp": {3}, "kr": {4},
                 "us": {5}, "eu": {6}, "latam": {7}, "sea": {8}, "in": {9}}
# 界面语言 → 对应文化圈推荐配额（每 12 张）；用户自选语言/地区会在此之上叠加
LANG_QUOTA = {"zh": ("zh", 4), "zh-Hant": ("zh", 4), "zh-HK": ("zh", 4),
              "ja": ("ja", 4), "ko": ("ko", 4), "en": ("en_other", 6)}
LANG_POOLS = ("zh", "ja", "ko", "en_other")
REGIONS = ("cn", "hk", "tw", "jp", "kr", "us", "eu", "latam", "sea", "in")
# 区域趋势快照 trend_{region}（Issue #8 liu 8245238124 / 8246787338）：
# /v1/hot 按 region 融合对应区域趋势，缺表时回落全局 hot，端上契约不变（只增字段）。
TREND_REGIONS = ("cn", "hk", "tw", "jp", "kr", "us", "eu", "latam", "sea", "in", "other")
TREND_GROUP_MAP = {
    ("movie", "hot"): "movie_hot", ("series", "hot"): "series_hot",
    ("variety", "hot"): "variety_hot", ("anime", "hot"): "anime_hot",
    ("movie", "chart"): "movie_rank", ("series", "chart"): "series_rank",
    ("variety", "chart"): "variety_rank",
}
TREND_LANG_ALIAS = {"zh": "zh", "zh-Hans": "zh", "hans": "zh", "hant": "zh-Hant",
                    "zh-Hant": "zh-Hant", "zh-HK": "zh-HK", "yue": "zh-HK",
                    "en": "en", "ja": "ja", "ko": "ko"}

# 观影偏好初探 v1.1：说出口的喜欢 / 偏爱方向 / 猜片反馈三层结构。
# 用户可见文案一律写「国家/地区」，港台写「中国香港 / 中国台湾」。
TASTE_GENRES = ((28, "动作"), (12, "冒险"), (16, "动画"), (35, "喜剧"), (80, "犯罪"),
                (99, "纪录片"), (9648, "悬疑"), (18, "剧情"), (10751, "家庭"), (14, "奇幻"),
                (36, "历史"), (27, "恐怖"), (10402, "音乐"), (10749, "爱情"), (878, "科幻"),
                (10770, "电视电影"), (53, "惊悚"), (10752, "战争"), (37, "西部"))
TASTE_GENRE_CN_ID = {cn: gid for gid, cn in TASTE_GENRES}
TASTE_AGE_BANDS = ("le17", "18-24", "25-34", "35-44", "45-54", "55+")
TASTE_GENDERS = ("female", "male", "non_binary", "undisclosed")
TASTE_COVERAGES = ("saturated", "high", "partial", "low_coverage", "new_to_work")
TASTE_STRENGTHS = ("love", "ok", "dislike")
# 国家/地区：保持大陆口径，欧洲由候选生成层展开到具体国家。
TASTE_COUNTRIES = (("cn", "中国大陆"), ("hk", "中国香港"), ("tw", "中国台湾"),
                   ("us", "美国"), ("eu", "欧洲"), ("jp", "日本"), ("kr", "韩国"), ("other", "其它"))
# 四态评分 + unknown（BACK/跳过，不写 mark）：like/favorite/dislike/neutral 对应四向评价
TASTE_SIGNALS = ("like", "favorite", "dislike", "neutral", "unknown")
TASTE_SLOTS = ("validation_actor", "validation_director", "discovery")
# v1.45：喜欢原因白名单（题材/演员/导演/其它）。只绑定用户主动点名的电影/剧集，
# 「其它」仅记录、不参与信号展开，绝不替用户擅自归因。
TASTE_REASONS = ("genre", "actor", "director", "other")
TASTE_COUNTRY_HINT = {"cn": "cn", "hk": "hk", "tw": "tw", "us": "us", "eu": "eu",
                      "jp": "jp", "kr": "kr"}
# 文档建议权重：主观偏好主导，口碑/热度只做池内微调
FINAL_W = {"enthusiast": (0.72, 0.20, 0.08),
           "casual": (0.60, 0.22, 0.18),
           "novice": (0.45, 0.30, 0.25)}


# ------------------------------------------------------------------ 数据层
def to_py(v):
    """Pyodide JsProxy → 原生 Python 对象。"""
    return v.to_py() if hasattr(v, "to_py") else v


async def kv_json(env, name):
    if name in CACHE:
        return CACHE[name]
    raw = to_py(await env.KV.get(name, "text"))
    if not raw:
        raise RuntimeError("KV 缺少快照：" + name)
    cost = int(len(raw) * _CACHE_RAW_FACTOR)
    if cost > _CACHE_MAX_BYTES:
        return json.loads(raw)  # 单键超预算：不常驻，避免整份塞爆 isolate
    _cache_trim(cost)           # 先淘汰旧键，再分配解析对象
    data = json.loads(raw)
    CACHE[name] = data
    _CACHE_COST[name] = cost
    _cache_trim()
    return data


def _rows(res):
    res = to_py(res)
    if not res:
        return []
    if isinstance(res, dict):
        return list(res.get("results") or [])
    return list(getattr(res, "results", None) or [])


async def d1_all(env, sql, args=()):
    return _rows(await env.DB.prepare(sql).bind(*args).all())


async def d1_run(env, sql, args=()):
    return await env.DB.prepare(sql).bind(*args).run()


def _age_days(created_at):
    """由 D1 datetime('now') 字符串算距今天数；解析失败按 0（不衰减）处理。"""
    if not created_at:
        return 0
    try:
        import datetime as _dt
        s = str(created_at).replace("T", " ")[:19]
        t = _dt.datetime.strptime(s, "%Y-%m-%d %H:%M:%S")
        return max(0, (_dt.datetime.utcnow() - t).days)
    except Exception:
        return 0


async def marks_of(env, uid):
    rows = await d1_all(env, "SELECT movie_id,state,scene,created_at FROM mark WHERE user_id=?", (uid,))
    out = {}
    for r in rows:
        out[int(r["movie_id"])] = {"state": r["state"], "scene": r["scene"],
                                   "age_days": _age_days(r.get("created_at"))}
    return out


async def i18n_dict(env):
    """题材 / 体验标签 / 维度 / 地域的多语言字典（构建期生成，KV 读取）。"""
    if "_i18n_tags" in CACHE:
        return CACHE["_i18n_tags"]
    data = {}
    try:
        raw = await env.KV.get("i18n_tags", "text")
        if raw:
            data = json.loads(to_py(raw))
    except Exception:
        pass
    CACHE["_i18n_tags"] = data
    return data


def tr_label(text, code, group=None):
    if not text or not code or code == "zh":
        return text
    data = CACHE.get("_i18n_tags") or {}
    groups = [group] if group else ["genres", "tags", "dimensions", "regions"]
    for g in groups:
        hit = (data.get(g) or {}).get(text)
        if hit and hit.get(code):
            return hit[code]
    # 标签里也会放题材值，跨组兜底翻译
    for g in ["genres", "tags", "dimensions", "regions"]:
        if g in groups:
            continue
        hit = (data.get(g) or {}).get(text)
        if hit and hit.get(code):
            return hit[code]
    return text


async def set_mark(env, uid, mid, state, scene):
    mid = int(mid)
    if state is None:
        await d1_run(env, "DELETE FROM mark WHERE user_id=? AND movie_id=?", (uid, mid))
        return
    await d1_run(env,
        "INSERT INTO mark(user_id,movie_id,state,scene,created_at) VALUES(?,?,?,?,datetime('now')) "
        "ON CONFLICT(user_id,movie_id) DO UPDATE SET state=excluded.state, "
        "scene=excluded.scene, created_at=datetime('now')",
        (uid, mid, state, scene))
    if scene == "coldstart":
        await d1_run(env,
            "INSERT INTO answer_log(user_id,movie_id,state,created_at) "
            "VALUES(?,?,?,datetime('now'))", (uid, mid, state))


LANG_KEY = {"zh": "zh", "zh-Hant": "hant", "zh-HK": "hant", "en": "en", "ja": "ja", "ko": "ko"}
TMDB_LANG = {"zh": "zh-CN", "zh-Hant": "zh-TW", "zh-HK": "zh-HK", "en": "en-US", "ja": "ja-JP", "ko": "ko-KR"}


def snap(name, lang):
    """返回按语言预本地化的快照名（中文用原快照）。"""
    code = LANG_KEY.get(lang or "zh", "zh")
    return name if code == "zh" else name + "_" + code


async def taste_ctx(env):
    """偏好测试专用轻量上下文（2026-12-08）。

    偏好搜索/候选只需「榜内或高分」的约 3000 部电影与关联影人，
    不必每次 parse 12.85MB light + 5.28MB people（冷启动 CPU 超限 503）。
    taste_light/taste_people 由 build_taste_light.py 从原快照派生，
    内容与候选准入口径一致（榜内 或 统一分≥7.5）。

    2.62-9：三个返回值在 isolate 生命周期内缓存，避免每个猜片请求重复 parse
    1.01MB + 0.81MB 并重建 by_id；KV 更新由 Worker 重载同步刷新缓存。
    """
    if "_taste_ctx" in CACHE:
        return CACHE["_taste_ctx"]
    light = await kv_json(env, "taste_light")
    people = await kv_json(env, "taste_people")
    by_id = {}
    for m in light["items"]:
        _tid = int(m["tmdb_id"])
        if _cn_hidden(_tid):
            continue
        by_id[_tid] = m
    CACHE["_taste_ctx"] = (light, people, by_id)
    return CACHE["_taste_ctx"]


async def light_ctx(env, lang="zh", need_index=True, need_tags=True):
    """加载快照上下文。

    CPU 优化（2026-12-05 压测）：index 3.5MB / tags 5.15MB 的 json.loads 在
    isolate 冷启动要 ~280ms / ~315ms。并非每个端点都需要：
      - home_grid 只按候选池（pools 自带 tags）打分，不读 index；
      - 无画像游客不需要 tags（build_profile 无输入）。
    默认参数保持其它端点行为不变，调用方按需关闭。
    """
    light = await kv_json(env, snap("light", lang))
    meta = await kv_json(env, "meta")
    index = await kv_json(env, "index") if need_index else None
    tags = await kv_json(env, "tags") if need_tags else None
    by_id = {m["tmdb_id"]: m for m in light["items"] if not _cn_hidden(m["tmdb_id"])}
    return light, meta, index, tags, by_id


def localized(m, imap, want_overview=False):
    """已由预本地化快照处理，保留接口兼容。"""
    return m


def poster_url(p):
    if not p:
        return None
    p = str(p)
    if p.startswith("http"):
        return p
    if p.startswith("/posters/"):
        return TMDB_IMG + "/" + p.split("/")[-1].lstrip("_")
    return TMDB_IMG + (p if p.startswith("/") else "/" + p)


def _hd_url(p, base):
    """详情大图 URL：base 为 w500/w1280 前缀；已是 http 时按原路径升级尺寸。"""
    if not p:
        return None
    p = str(p)
    if p.startswith("http"):
        # 已是绝对 URL（如 TMDB w342），把尺寸段替换为高清（base 形如 .../w500）
        size = base.rstrip("/").split("/")[-1]
        return re.sub(r"/t/p/w\d+/", "/t/p/" + size + "/", p)
    return base + (p if p.startswith("/") else "/" + p)


def hd_poster_url(p):
    """详情页竖版海报：w500。"""
    return _hd_url(p, TMDB_POSTER_HD)


def hd_backdrop_url(p):
    """详情页顶部横幅剧照：w1280。"""
    return _hd_url(p, TMDB_BACKDROP)


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


def _taste_norm_query(s):
    """2.48-4：搜索输入统一归一化（全角转半角 / 去首尾 / 连续空白折叠为单空格）。"""
    s = unicodedata.normalize("NFKC", str(s or ""))
    return re.sub(r"\s+", " ", s).strip()


def series_keys(m):
    """v1.46：提取片名的「系列主干」键，用于识别续集/同系列，避免测试候选撞车。

    大话西游之月光宝盒 / 大话西游之大圣娶亲 / 大话西游3 → {大话西游}
    速度与激情7 / 速度与激情：特别行动            → {速度与激情}
    同时取中文名与原名两个字段，任一命中即视为同系列；主干太短则不作为键以免误伤。
    """
    out = set()
    for field in ("title_cn", "title_orig"):
        s = str((m or {}).get(field) or "").strip()
        if not s:
            continue
        # 副标题：中文「之」、冒号、英文括号后的内容都去掉
        core = re.split(r"之|[:：]|\(", s)[0]
        # 2.62-13：「X与Y」结构（哈利·波特与魔法石 / 与密室）取 X 为主干；
        # 仅当 X 归一化后 ≥3 字才拆，避免「速度与激情」被误切成「速度」误伤普通片名。
        m_yu = re.match(r"^(.*?)\s*与\s*\S", core)
        if m_yu:
            left = m_yu.group(1).strip()
            if len(norm(left)) >= 3:
                core = left
        # 2.62-13：英文系列 "Harry Potter and the ..." / "X and the Y" 取 and the 前主干
        m_and = re.split(r"\s+and\s+the\s+", core, flags=re.I)[0].strip()
        if m_and and len(norm(m_and)) >= 4:
            core = m_and
        # 尾部数字序号（第3部 / 3 / Ⅱ）去掉
        core = re.sub(r"[第]?\s*[0-9０-９]+\s*[部集]?\s*$", "", core).strip()
        # 英文 part/vol/roman 序号
        core = re.sub(r"\s*(part|vol|volume|chapter|episode|ii|iii|iv|v|vi|vii|viii|ix|x)\s*$",
                      "", core, flags=re.I).strip()
        n = norm(core)
        if len(n) >= 2:
            out.add(n)
    return out


def _brief_title(m, lang="zh"):
    """2.62-34：按界面语言取卡片显示片名。

    中文界面（简/繁/粤）优先中文译名，只有无中文名时回退原名，不伪造译名；
    其余四语取对应语言预本地化快照的 title_cn，缺则回退 title_orig。
    """
    code = LANG_KEY.get(lang or "zh", "zh")
    cn = m.get("title_cn") or ""
    orig = m.get("title_orig") or ""
    if code in ("zh", "hant"):
        if cn and re.search(r"[\u3400-\u9fff]", cn):
            return cn
        return orig or cn
    return cn or orig


def brief(m, dn=None, lang="zh"):
    gs = m.get("_gs")
    if gs is None:
        try:
            import json
            gs = json.loads(m.get("genres") or "[]")
        except Exception:
            gs = []
    out = {
        "id": m["tmdb_id"], "title": _brief_title(m, lang),
        "title_orig": m.get("title_orig"), "year": m.get("year"),
        # 内容模型：当前片库均为电影，作为 Work 的特例（单季单集）
        "work_type": m.get("work_type") or "movie",
        "seasons": m.get("seasons", 1), "episodes": m.get("episodes", 1),
        "domain": m.get("domain"),
        "domain_name": dn.get(m.get("domain"), "") if dn else "",
        # 地区字段随卡片下推，供推荐地区筛选直接判定，避免筛选时再加载 22MB 快照。
        "region": m.get("region"),
        "countries": m.get("countries") or [],
        # 语言标签随卡片下推，供推荐语言筛选直接判定，无需加载大快照。
        "lang_tags": m.get("lang_tags") or [],
        "vote_avg": round(m.get("vote_avg") or 0, 1), "vote_count": m.get("vote_count"),
        "douban": m.get("douban_score"), "genres": sorted(gs) if isinstance(gs, list) else [],
        "poster": poster_url(m.get("poster_path")), "runtime": m.get("runtime"),
    }
    # 统一评分：按界面语言选本土源，归一到 5 分制（前端不再显示 TMDB 原始分）
    _score5, _src = unified_score(m, lang)
    out["score5"] = _score5
    out["score_src"] = _src
    return out


def domain_names(meta):
    return {int(d["id"]): d["name"] for d in meta.get("domains", [])}


# 统一评分模型：按「界面语言≈用户国籍≈评分文化」选本土评分源，全部归一到 5 分制。
# 关键决策：不做多源加权平均——不同文化打分分布差异大（日媒偏严/TMDB偏松），
# 平均后两边都不讨好。改为按用户语言选单一来源，缺失才降级到 TMDB 分（B7：不再标「综合」）。
# 当前快照仅收录豆瓣分（华语少数）与 TMDB 分；映画.com/IMDb/Naver 字段预留，
# 用户提供真实数据文件后按 tmdb_id 导入即可生效，绝不虚构本土分数。
LANG_SCORE_FIELD = {
    "zh": ("douban_score", "豆瓣"), "zh-Hant": ("douban_score", "豆瓣"),
    "zh-HK": ("douban_score", "豆瓣"),
    "ja": ("eiga_score", "映画.com"), "ko": ("naver_score", "Naver"),
    "en": ("imdb_score", "IMDb"),
}


def unified_score(m, lang="zh"):
    """返回 (score5, source)：按界面语言选本土源的 5 分制分数与来源标签。"""
    field, src = LANG_SCORE_FIELD.get(lang or "zh", ("imdb_score", "IMDb"))
    local = m.get(field)
    if local:
        # 各本土源均为 10 分制 → /2 归一到 5 分
        return round(max(0, min(5, float(local) / 2)), 1), src
    # 华语界面且是华语片：用已收录的豆瓣分（唯一真实本土数据）
    if lang in ("zh", "zh-Hant") and m.get("douban_score"):
        return round(max(0, min(5, float(m["douban_score"]) / 2)), 1), "豆瓣"
    # B7 降级：TMDB 10 分制归 5，来源诚实标注"TMDB"（不冒充本土源，也不承诺多源综合）
    v = m.get("vote_avg")
    if v:
        return round(max(0, min(5, float(v) / 2)), 1), "TMDB"
    return 0.0, ""


CORS = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization",
    "Access-Control-Max-Age": "86400",
}


def J(data, status=200):
    return Response.json(data, status=status, headers=CORS)


def OPTIONS():
    return Response("", status=204, headers=CORS)


# ------------------------------------------------------------------ Workers AI（免费额度）
# v1.60：用 [ai] binding 在 Worker 内直接调用 Cloudflare 免费额度模型。
# 默认模型优先选免费层内的；白名单防止被用来跑付费大模型的滥用。
# 免费层每天 10,000 Neurons，所有模型共享。括号为 Neurons/百万 tokens（输入/输出），
# 数值越小越省、白嫖越持久。免费层不含需付费计划的前沿模型（kimi/glm-5/deepseek-v4 等）。
AI_MODELS = {
    # 别名      -> 真实 model id                                    (输入/输出 neurons per M)
    "default": "@cf/ibm-granite/granite-4.0-h-micro",              # 1542 / 10158  ← 最省，默认
    "micro":   "@cf/ibm-granite/granite-4.0-h-micro",              # 1542 / 10158
    "llama1b": "@cf/meta/llama-3.2-1b-instruct",                   # 2457 / 18252
    "llama8b": "@cf/meta/llama-3.1-8b-instruct-fp8-fast",          # 4119 / 34868
    "qwen":    "@cf/qwen/qwen3-30b-a3b-fp8",                       # 4625 / 30475
    "glm":     "@cf/zai-org/glm-4.7-flash",                        # 5500 / 36400  中文强·零留存
    "gemma":   "@cf/google/gemma-4-26b-a4b-it",                    # 9091 / 27273
    "gpt-oss": "@cf/openai/gpt-oss-20b",                           # 18182 / 27273
    "smart":   "@cf/zai-org/glm-4.7-flash",                        # 便宜且好用（推荐理由/问答）
}
AI_ALIAS_MAX = 2000          # 单条消息最大字符数
AI_MAX_MESSAGES = 20         # 最多消息条数
AI_MAX_TOKENS = 512          # 输出上限，控制 Neurons 消耗

# v1.61：智谱 GLM（OpenAI 兼容接口，key 走 Secret，不进仓库）。
# key 注入方式：`wrangler secret put ZHIPU_API_KEY`；本地开发放 .dev.vars（已忽略）。
# 免费模型仅 glm-4-flash / glm-4.5-flash，其余需付费资源包，故只白名单这两个。
ZHIPU_MODELS = {
    "glmflash": "glm-4-flash",     # 免费·快·非推理（问答/补标默认）
    "glm45":    "glm-4.5-flash",   # 免费·推理型·更强但慢，max_tokens 需给足
}
ZHIPU_BASE = "https://open.bigmodel.cn/api/paas/v4"
ZHIPU_MAX_TOKENS = 2048


async def _zhipu_chat(env, clean, alias, requested_max):
    """智谱渠道：从 Secret 读 key，fetch OpenAI 兼容接口，透传 choices。"""
    zkey = ""
    try:
        zkey = (getattr(env, "ZHIPU_API_KEY", "") or "").strip()
    except Exception:
        pass
    if not zkey:
        return J({"error": "智谱 key 未配置",
                  "hint": "部署后执行 wrangler secret put ZHIPU_API_KEY；或改用 Workers AI 默认模型"}, 503)
    zmodel = ZHIPU_MODELS[alias]
    mt = max(1, min(int(requested_max or 1024), ZHIPU_MAX_TOKENS))
    try:
        resp = await fetch(ZHIPU_BASE + "/chat/completions", {
            "method": "POST",
            "headers": {"Authorization": "Bearer " + zkey, "Content-Type": "application/json"},
            "body": json.dumps({"model": zmodel, "messages": clean, "max_tokens": mt}),
        })
        data = to_py(await resp.json())
        if not isinstance(data, dict):
            return J({"error": "智谱返回格式异常", "raw": str(data)[:200]}, 502)
        if data.get("error"):
            return J({"error": "智谱调用失败", "detail": str(data["error"])[:300]}, 502)
        return J({"model": zmodel, "provider": "zhipu",
                  "choices": data.get("choices"), "usage": data.get("usage")})
    except Exception as e:
        return J({"error": "智谱调用失败", "detail": str(e)[:300],
                  "hint": "确认 Secret 已配置、免费额度可用、max_tokens 足够（推理模型需更大）"}, 502)


async def ai_chat(env, payload, key_ok):
    """受保护的 AI chat：OpenAI 兼容 messages 入参。默认走 env.AI.run()；
    model=glmflash/glm45 时改走智谱（Secret 注入 key）。"""
    if not key_ok:
        return J({"error": "forbidden"}, 403)
    p = payload if isinstance(payload, dict) else {}
    alias = str(p.get("model") or "default")
    msgs = p.get("messages")
    if not isinstance(msgs, list) or not msgs:
        return J({"error": "messages required (array of {role, content})"}, 400)
    clean = []
    for m in msgs:
        if not isinstance(m, dict):
            continue
        role = str(m.get("role") or "user")
        if role not in ("system", "user", "assistant"):
            role = "user"
        content = str(m.get("content") or "")[:AI_ALIAS_MAX]
        if content:
            clean.append({"role": role, "content": content})
    if not clean:
        return J({"error": "empty messages"}, 400)
    clean = clean[:AI_MAX_MESSAGES]
    max_tokens = p.get("max_tokens")
    try:
        max_tokens = int(max_tokens) if max_tokens else AI_MAX_TOKENS
    except Exception:
        max_tokens = AI_MAX_TOKENS

    # v1.61 智谱优先：只要 Cloudflare 侧注入了 ZHIPU_API_KEY（Secret，不落盘），
    # 常规请求一律走智谱免费 token，不消耗 Workers AI 每天 1 万 Neurons（我们自身紧张额度）。
    # Workers AI 仅作兜底：未配置智谱 key 时行为与旧版完全一致。
    zkey = ""
    try:
        zkey = (getattr(env, "ZHIPU_API_KEY", "") or "").strip()
    except Exception:
        pass
    if zkey or alias in ZHIPU_MODELS:
        if alias in ZHIPU_MODELS:
            z_alias = alias
        else:
            # smart/glm 语义是"要更聪明"→ glm-4.5-flash；default 及其余 → 快省的 glm-4-flash
            z_alias = "glm45" if alias in ("smart", "glm") else "glmflash"
        # 智谱走免费 token，不受 Workers AI 的 512 上限；未显式指定时给足推理模型的输出空间
        z_max = max_tokens if p.get("max_tokens") else 1024
        return await _zhipu_chat(env, clean, z_alias, z_max)

    # Workers AI 渠道（兜底：未配置智谱 key）。
    ai = getattr(env, "AI", None)
    if ai is None:
        return J({"error": "AI binding 未配置（wrangler.toml 需 [ai] binding=\"AI\"）",
                  "hint": "部署后生效；本地/隔离环境无 Workers AI"}, 503)
    model = AI_MODELS.get(alias)
    if not model:
        # 允许直接传白名单内的真实 model id
        model = alias if alias in AI_MODELS.values() else None
    if not model:
        return J({"error": "unsupported model",
                  "allowed": list(AI_MODELS) + list(ZHIPU_MODELS)}, 400)
    max_tokens = max(1, min(max_tokens, AI_MAX_TOKENS))
    inp = {"messages": clean, "max_tokens": max_tokens}
    try:
        # Python dict → JS Object（Pyodide FFI），env.AI.run 是 JS 方法
        try:
            from pyodide.ffi import to_js as _to_js
            from js import Object as _Object
            js_inp = _to_js(inp, dict_converter=_Object.fromEntries)
        except Exception:
            js_inp = inp  # 某些运行环境可直接接受
        out = await ai.run(model, js_inp)
        out = to_py(out) if hasattr(out, "to_py") else out
        # 统一成 OpenAI 兼容结构
        if isinstance(out, dict) and out.get("choices"):
            return J({"model": model, "choices": out["choices"],
                      "usage": out.get("usage")})
        # 少数模型直接返回 {response: "..."}
        if isinstance(out, dict) and out.get("response"):
            return J({"model": model,
                      "choices": [{"index": 0, "message": {"role": "assistant", "content": out["response"]}}]})
        return J({"model": model, "raw": out})
    except Exception as e:
        return J({"error": "AI 调用失败", "detail": str(e)[:300],
                  "hint": "确认已部署到 Cloudflare 且 AI binding 生效；免费额度当日是否用尽"}, 502)


# ------------------------------------------------------------------ 业务
# v1.72 密保问题找回：预设问题白名单（key -> 五语文本），后端只存 key，前端按 key 显示对应语言。
_SECURITY_QUESTIONS = {
    "pet":     {"zh": "你第一只宠物叫什么名字？", "hant": "你第一隻寵物叫什麼名字？", "en": "What was the name of your first pet?", "ja": "最初のペットの名前は？", "ko": "첫 반려동물의 이름은?"},
    "city":    {"zh": "你出生在哪个城市？",       "hant": "你出生在哪個城市？",       "en": "Which city were you born in?",    "ja": "生まれた都市はどこですか？", "ko": "어느 도시에서 태어났나요?"},
    "school":  {"zh": "你就读的第一所小学叫什么？", "hant": "你就讀的第一所小學叫什麼？", "en": "Name of your first elementary school?", "ja": "最初の小学校の名前は？", "ko": "첫 초등학교 이름은?"},
    "food":    {"zh": "你最喜欢的一道菜是什么？",   "hant": "你最喜歡的一道菜是什麼？",   "en": "What is your favorite dish?",      "ja": "好きな料理は何ですか？", "ko": "가장 좋아하는 요리는?"},
    "dream":   {"zh": "你小时候的梦想是什么？",     "hant": "你小時候的夢想是什麼？",     "en": "What was your childhood dream?",   "ja": "子どもの頃の夢は？", "ko": "어린 시절 꿈은?"},
}


def valid_password(pw):
    """v1.47：6-12 位，仅英文字母与数字（大小写均可）；大小写不敏感由 pw_verify 保证。"""
    s = str(pw or "")
    return 6 <= len(s) <= 12 and bool(re.fullmatch(r"[A-Za-z0-9]+", s))


def pw_encode(pw, salt=None):
    """轻量加盐摘要（Worker CPU 有限，不引入第三方库）。
    v1.47：新规则大小写不敏感——注册/改密码一律存小写归一化后的摘要。"""
    salt = salt or uuid.uuid4().hex[:12]
    p = str(pw or "").lower()
    h = hashlib.sha256((salt + "|" + p).encode("utf-8")).hexdigest()
    for _ in range(800):
        h = hashlib.sha256((h + salt).encode("utf-8")).hexdigest()
    return salt + "$" + h


def pw_verify(pw, stored):
    if not stored or "$" not in stored:
        return False
    salt = stored.split("$", 1)[0]
    # 新账号：按小写归一化验证（大小写不敏感）。
    if pw_encode(pw, salt) == stored:
        return True
    # 兼容老账号：老密码按原大小写存储，再按原样验证一次，避免老用户突然登不进。
    h = hashlib.sha256((salt + "|" + str(pw or "")).encode("utf-8")).hexdigest()
    for _ in range(800):
        h = hashlib.sha256((h + salt).encode("utf-8")).hexdigest()
    return (salt + "$" + h) == stored


def valid_username(name):
    s = str(name or "").strip()
    # v1.43：允许邮箱当用户名（含 @ 与 +），长度放宽到 2-64。
    # 用户本能地用邮箱注册，不该因字段规则被拒（符合人性而非迁就工程师习惯）。
    # v1.46：Python 3 的 \w 本身即 Unicode 感知，已覆盖中文/繁体/日文假名与汉字/韩文
    # 以及各国字母数字，无需再单列 \u4e00-\u9fa5；只放行文字/数字/下划线 + . @ + -，
    # 拒绝空格、emoji 与标点，避免伪装与混淆。
    return 2 <= len(s) <= 64 and bool(re.fullmatch(r"[\w.@+-]+", s))


async def user_by_name(env, name):
    rows = await d1_all(env,
        "SELECT id,auto_id,username,password_hash,email,phone,calibrated FROM app_user "
        "WHERE username=? COLLATE NOCASE", (name,))
    return rows[0] if rows else None


async def username_suggestions(env, name, limit=3):
    """用户名被占用时，参照邮箱常用方式给 3 个可用建议（后缀/数字），供用户点选或自改。
    只返回确实未被占用的候选；越权/异常静默跳过，绝不影响注册主流程。"""
    out = []
    seen = {str(name).lower()}
    base = str(name or "").strip()
    # 邮箱用户名保留 @ 前的本地部分做词根，避免建议出整串邮箱加后缀的怪样子。
    root = base.split("@", 1)[0] if "@" in base else base
    root = root.strip(".+-_") or base
    # 候选顺序：数字后缀（最自然）→ 下划线 → 双下划线数字，覆盖常见习惯。
    cands = [f"{root}{n}" for n in (1, 2, 3, 4, 5, 6, 7, 8, 9)]
    cands += [f"{root}_{n}" for n in (1, 2, 3, 4, 5)]
    cands += [f"{root}{n}" for n in (10, 20, 30, 88)]
    for c in cands:
        if len(out) >= limit:
            break
        if not valid_username(c) or c.lower() in seen:
            continue
        seen.add(c.lower())
        try:
            if not await user_by_name(env, c):
                out.append(c)
        except Exception:
            continue
    return out


_SESSION_DEV_READY = False


async def ensure_session_device(env):
    """会话设备列：老库增量补列，失败不影响登录。"""
    global _SESSION_DEV_READY
    if _SESSION_DEV_READY:
        return
    try:
        await d1_run(env, "ALTER TABLE session ADD COLUMN device TEXT")
    except Exception:
        pass
    _SESSION_DEV_READY = True


async def new_session(env, uid, device=""):
    token = uuid.uuid4().hex + uuid.uuid4().hex[:8]
    await ensure_session_device(env)
    try:
        await d1_run(env,
            "INSERT INTO session(token,user_id,created_at,expires_at,device) "
            "VALUES(?,?,datetime('now'),datetime('now','+180 day'),?)", (token, uid, str(device or "")[:80]))
    except Exception:
        await d1_run(env,
            "INSERT INTO session(token,user_id,created_at,expires_at) "
            "VALUES(?,?,datetime('now'),datetime('now','+180 day'))", (token, uid))
    return token


def auth_payload(r):
    return {"user_id": r["id"], "auto_id": r["auto_id"], "username": r["username"],
            "calibrated": int(r["calibrated"] or 0),
            "email": r["email"] or "", "phone": r["phone"] or ""}


async def auto_register(env):
    uid = "u" + uuid.uuid4().hex[:10]
    aid = "YJ" + uuid.uuid4().hex[:8].upper()
    name = "观影者" + aid[-4:]
    await d1_run(env, "INSERT INTO app_user(id,auto_id,username) VALUES(?,?,?)", (uid, aid, name))
    return J({"user_id": uid, "auto_id": aid, "username": name, "calibrated": 0, "guest": True})


async def register(env, b, ua=""):
    name = str(b.get("username") or "").strip()
    pw = str(b.get("password") or "")
    pw2 = str(b.get("password2") or "")
    if not valid_username(name):
        return J({"error": "账号需 2-64 位，可用各国文字（中文/繁体/日文/韩文等）、字母、数字、邮箱或点横线"}, 400)
    if not valid_password(pw):
        return J({"error": "密码需 6-12 位，仅限英文字母和数字（大小写均可）"}, 400)
    if pw != pw2:
        return J({"error": "两次输入的密码不一致"}, 400)
    if await user_by_name(env, name):
        sug = await username_suggestions(env, name)
        payload = {"error": "账号已被占用，请换一个或直接用邮箱登录"}
        if sug:
            payload["suggestions"] = sug
        return J(payload, 409)
    uid = "u" + uuid.uuid4().hex[:10]
    aid = "YJ" + uuid.uuid4().hex[:8].upper()
    email = str(b.get("email") or "").strip()[:120]
    # v1.43：用户名本身就是邮箱且邮箱框留空时，自动用用户名作为邮箱，
    # 便于今后「用邮箱登录」与密码找回，无需用户重复填写。
    if not email and "@" in name:
        email = name[:120]
    phone = str(b.get("phone") or "").strip()[:30]
    if email:
        dup = await d1_all(env, "SELECT id FROM app_user WHERE email=? LIMIT 1", (email,))
        if dup:
            return J({"error": "邮箱已被注册"}, 409)
    if phone:
        dup = await d1_all(env, "SELECT id FROM app_user WHERE phone=? LIMIT 1", (phone,))
        if dup:
            return J({"error": "手机号已被注册"}, 409)
    # v1.72 密保问题找回：可选设置。key 限定白名单，答案用 pw_encode 哈希存（不存明文）。
    # 答案口径放宽：密保答案允许 1-40 位任意字符（中文/英文/数字/符号），区别于登录密码规则。
    await ensure_user_extra(env)
    sec_q = str(b.get("security_q") or "").strip()[:40]
    sec_ans = str(b.get("security_answer") or "").strip()[:40]
    if sec_q not in _SECURITY_QUESTIONS:
        sec_q, sec_ans = "", ""
    elif not sec_ans:
        sec_q = ""
    sec_hash = pw_encode(sec_ans) if sec_q else ""
    await d1_run(env,
        "INSERT INTO app_user(id,auto_id,username,password_hash,email,phone,calibrated,security_q,security_a) "
        "VALUES(?,?,?,?,?,?,0,?,?)", (uid, aid, name, pw_encode(pw), email, phone, sec_q, sec_hash))
    token = await new_session(env, uid, await _device_label(ua))
    merged = await _merge_anon_events(env, uid, b.get("anon_id"))
    return J({**auth_payload({"id": uid, "auto_id": aid, "username": name,
                              "calibrated": 0, "email": email, "phone": phone}),
              "token": token, "merged_events": merged})


async def login(env, b, ua=""):
    name = str(b.get("username") or "").strip()
    pw = str(b.get("password") or "")
    r = await user_by_name(env, name)
    # v1.43：用户名没匹配到且输入像邮箱时，再按 email 列查，
    # 兼容「用邮箱注册、用邮箱登录」的自然习惯。
    if not r and "@" in name:
        rows = await d1_all(env,
            "SELECT id,auto_id,username,password_hash,email,phone,calibrated FROM app_user "
            "WHERE email=? COLLATE NOCASE LIMIT 1", (name,))
        r = rows[0] if rows else None
    if not r or not pw_verify(pw, r.get("password_hash") or ""):
        return J({"error": "账号或密码错误"}, 401)
    token = await new_session(env, r["id"], await _device_label(ua))
    merged = await _merge_anon_events(env, r["id"], b.get("anon_id"))
    # v1.29：不再每次登录强制清库。库签名 _lib_sig 已含 profile/taste/marks/prefs/learned，
    # 画像真变了 natural 重建；登录直接命中运维端预建的库，秒出。清库仅在口味提交/清数据时做。
    return J({**auth_payload(r), "token": token, "merged_events": merged})


async def session_user(env, token):
    rows = await d1_all(env,
        "SELECT u.id,u.auto_id,u.username,u.email,u.phone,u.calibrated "
        "FROM session s JOIN app_user u ON u.id=s.user_id "
        "WHERE s.token=? AND s.expires_at>datetime('now')", (token,))
    return rows[0] if rows else None


async def set_calibrated(env, uid, flag):
    await d1_run(env, "UPDATE app_user SET calibrated=? WHERE id=?", (1 if flag else 0, uid))
    return J({"ok": True, "calibrated": 1 if flag else 0})


async def logout(env, b):
    """原型退出：删除服务端会话；前端同时清除本地 token。"""
    token = str(b.get("token") or "")
    if token:
        try:
            await d1_run(env, "DELETE FROM session WHERE token=?", (token,))
        except Exception:
            pass
    return J({"ok": True})


async def resolve_uid(env, b):
    """优先信任会话 token；没有 token 时兼容旧 user_id 调用。"""
    token = str(b.get("token") or "")
    if token:
        r = await session_user(env, token)
        if r:
            return r["id"]
    return str(b.get("user_id") or "")[:64]


_WATCHED_READY = False

_PREFS_READY = False


async def ensure_user_prefs_table(env):
    """账号偏好：rec_mode=strict|loose；hide_watched=0|1。"""
    global _PREFS_READY
    if _PREFS_READY:
        return
    try:
        await d1_run(env,
            "CREATE TABLE IF NOT EXISTS user_pref ("
            "user_id TEXT PRIMARY KEY, rec_mode TEXT DEFAULT 'loose', "
            "hide_watched INTEGER DEFAULT 0, updated_at TEXT DEFAULT (datetime('now')))")
        _PREFS_READY = True
    except Exception:
        pass


async def user_prefs(env, uid):
    out = {"rec_mode": "loose", "hide_watched": False}
    if not uid:
        return out
    await ensure_user_prefs_table(env)
    try:
        rows = await d1_all(env,
            "SELECT rec_mode, hide_watched FROM user_pref WHERE user_id=?", (uid,))
        if rows:
            out["rec_mode"] = "strict" if rows[0]["rec_mode"] == "strict" else "loose"
            out["hide_watched"] = bool(rows[0]["hide_watched"])
    except Exception:
        pass
    return out


async def save_user_prefs(env, b):
    """登录用户写入偏好；游客只回传默认值（不落库）。"""
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    mode = "strict" if str((b or {}).get("rec_mode") or "") == "strict" else "loose"
    hide = 1 if (b or {}).get("hide_watched") else 0
    await ensure_user_prefs_table(env)
    try:
        await d1_run(env,
            "INSERT INTO user_pref(user_id,rec_mode,hide_watched,updated_at) VALUES(?,?,?,datetime('now')) "
            "ON CONFLICT(user_id) DO UPDATE SET rec_mode=excluded.rec_mode, "
            "hide_watched=excluded.hide_watched, updated_at=datetime('now')",
            (uid, mode, hide))
    except Exception as e:
        return J({"error": "偏好保存失败", "detail": str(e)[:80]}, 500)
    return J({"ok": True, "rec_mode": mode, "hide_watched": bool(hide)})


async def ensure_watched_table(env):
    """已观看独立表：与喜好三态分开，保证四键语义不互相覆盖。"""
    global _WATCHED_READY
    if _WATCHED_READY:
        return
    try:
        await d1_run(env,
            "CREATE TABLE IF NOT EXISTS user_watched ("
            "user_id TEXT, movie_id INTEGER, created_at TEXT DEFAULT (datetime('now')), "
            "PRIMARY KEY(user_id, movie_id))")
        _WATCHED_READY = True
    except Exception:
        pass


async def watched_of(env, uid):
    await ensure_watched_table(env)
    try:
        rows = await d1_all(env, "SELECT movie_id FROM user_watched WHERE user_id=?", (uid,))
        return {int(r["movie_id"]) for r in rows}
    except Exception:
        return set()


async def set_watched(env, uid, mid, flag):
    await ensure_watched_table(env)
    mid = int(mid)
    if flag:
        await d1_run(env,
            "INSERT OR IGNORE INTO user_watched(user_id,movie_id,created_at) "
            "VALUES(?,?,datetime('now'))", (uid, mid))
    else:
        await d1_run(env, "DELETE FROM user_watched WHERE user_id=? AND movie_id=?", (uid, mid))


async def user_marks_full(env, uid):
    """账号标记全集：喜好三态来自 mark，已观看来自 user_watched。

    v1.64 性能优化：随响应一次性带上每条标记的轻量 card（电影），
    前端无需再对每个标记串行请求 /v1/movies/{id}（N+1，30 部要 15~60 秒）。
    复用 light_ctx 已加载的 film 快照 by_id + brief()，不额外读 KV。
    剧集标记为负 id（-tmdb_id）：补 work_type 并从 0.43MB 轻快照 works_data 取 brief，
    不再让前端显示「作品 #-12345」或因为缺 work_type 永远进不了「喜欢的电视剧」（2.47-3）。
    """
    ms = await marks_of(env, uid)
    ws = await watched_of(env, uid)
    # 一次性加载 film 快照构造 card；失败不影响主流程（card 留空走前端兜底）。
    by_id = {}
    dn = None
    try:
        light, meta, _idx, _tags, by_id = await light_ctx(
            env, "zh", need_index=False, need_tags=False)
        dn = domain_names(meta)
    except Exception as _ce:
        print("marks/full card ctx failed:", _ce)
    # 仅当存在剧集标记时加载一次剧集轻快照（进程内缓存、约 0.43MB、零网络请求）
    tv_by_neg = {}
    if any(int(mid) < 0 for mid in set(ms) | set(ws)):
        try:
            wd = await works_data(env)
            tv_by_neg = {-int(x["id"]): x for x in (wd.get("items") or [])
                         if int(x.get("id") or 0) > 0}
        except Exception as _ce:
            print("marks/full tv card ctx failed:", _ce)
    items = []
    def _with_card(item, mid):
        k = int(mid)
        if k < 0:
            m = tv_by_neg.get(k)
            item["work_type"] = (m.get("type") or "series") if m else "series"
            if m is not None:
                try:
                    item["card"] = work_brief(m, "zh")
                except Exception:
                    pass
            return item
        src = by_id.get(k) if isinstance(mid, int) and k > 0 else None
        if src is not None:
            try:
                item["card"] = brief(src, dn, "zh")
            except Exception:
                pass
        return item
    for mid, v in ms.items():
        st = v.get("state")
        item = {"movie_id": mid, "state": st,
                "watched": bool(mid in ws or st == "watched"),
                "scene": v.get("scene")}
        items.append(_with_card(item, mid))
    for mid in ws:
        if mid not in ms:
            item = {"movie_id": mid, "state": None,
                    "watched": True, "scene": "detail"}
            items.append(_with_card(item, mid))
    return J({"items": items, "total": len(items)})


async def set_mark_full(env, b):
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    try:
        mid = int(b.get("movie_id"))
    except Exception:
        return J({"error": "电影 ID 无效"}, 400)
    rating = b.get("rating")
    has_rating = "rating" in b
    scene = str(b.get("scene") or "detail")[:20]
    # 四态映射（liu 8223879346）：超爱 favorite / 喜欢 want_watch / 一般般 neutral / 不喜欢 not_watch
    rating_map = {"favorite": "favorite", "like": "want_watch", "dislike": "not_watch", "so-so": "neutral"}
    # 2.54-10（P0）：区分「未传 rating」与「显式清空 rating」。
    # TV 端只改看过时请求体不含 rating 键，此前把缺省 None 当成清空，导致选完「喜欢吗」
    # 再选「看过吗」时四态评价被 DELETE；网页端同步是全量覆盖，会显式传 rating:null / ""。
    if rating in rating_map:
        await set_mark(env, uid, mid, rating_map[rating], scene)
    elif has_rating and (rating is None or rating == ""):
        await d1_run(env,
            "DELETE FROM mark WHERE user_id=? AND movie_id=? "
            "AND state IN ('favorite','want_watch','not_watch','neutral')", (uid, mid))
    elif rating == "watched":
        await set_watched(env, uid, mid, True)
    if "watched" in b:
        await set_watched(env, uid, mid, bool(b.get("watched")))
    return await user_marks_full(env, uid)


# ------------------------------------------------------------------ L2 行为信号
# 只追加，不回写 L1 显式标记；画像引擎消费 L1+L2，但显式库仍是用户可见真相。
EVENT_KINDS = {"detail_view", "dwell", "search_click", "rec_exposure",
               "tag_feedback", "filter_change", "board_open"}
_EVENT_READY = False


async def ensure_event_table(env):
    global _EVENT_READY
    if _EVENT_READY:
        return
    try:
        await d1_run(env,
            "CREATE TABLE IF NOT EXISTS user_event ("
            "id INTEGER PRIMARY KEY AUTOINCREMENT, user_id TEXT, work_id INTEGER, "
            "kind TEXT, source TEXT, payload TEXT, "
            "created_at TEXT DEFAULT (datetime('now')))")
        await d1_run(env,
            "CREATE INDEX IF NOT EXISTS idx_user_event_user ON user_event(user_id, created_at)")
        await d1_run(env,
            "CREATE INDEX IF NOT EXISTS idx_user_event_work ON user_event(work_id, kind)")
        _EVENT_READY = True
    except Exception:
        pass


def _valid_anon(anon):
    """游客 ID 只接受前端生成的 a+hex 形态，避免把任意字符串写成身份。"""
    a = str(anon or "")[:64]
    return a if re.fullmatch(r"a[0-9a-fA-F]{8,32}", a) else ""


async def _merge_anon_events(env, uid, anon):
    """注册/登录时把游客期 L2 行为归到正式账号；只改 user_id，不碰 L1。"""
    a = _valid_anon(anon)
    if not a:
        return 0
    try:
        await ensure_event_table(env)
        rs = await d1_all(env, "SELECT COUNT(*) AS n FROM user_event WHERE user_id=?", ("anon:" + a,))
        before = int((rs[0]["n"] if rs else 0) or 0)
        await d1_run(env, "UPDATE user_event SET user_id=? WHERE user_id=?", (uid, "anon:" + a))
        return before
    except Exception:
        return 0


async def record_event(env, b):
    uid = await resolve_uid(env, b)
    anonymous = False
    if not uid:
        anon = _valid_anon(b.get("anon_id"))
        if anon:
            uid = "anon:" + anon
            anonymous = True
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    kind = str(b.get("kind") or "")[:40]
    if kind not in EVENT_KINDS:
        return J({"error": "不支持的行为类型"}, 400)
    try:
        work_id = int(b.get("work_id") or 0)
    except Exception:
        return J({"error": "作品 ID 无效"}, 400)
    source = str(b.get("source") or "")[:40]
    payload = json.dumps(to_py(b.get("payload") or {}), ensure_ascii=False)[:2000]
    await ensure_event_table(env)
    await d1_run(env,
        "INSERT INTO user_event(user_id,work_id,kind,source,payload,created_at) "
        "VALUES(?,?,?,?,?,datetime('now'))", (uid, work_id, kind, source, payload))
    return J({"ok": True, "kind": kind, "anonymous": anonymous})


async def events_of(env, uid, limit=120):
    await ensure_event_table(env)
    try:
        return await d1_all(env,
            "SELECT work_id,kind,source,payload,created_at FROM user_event "
            "WHERE user_id=? ORDER BY created_at DESC LIMIT ?", (uid, limit))
    except Exception:
        return []


# ------------------------------------------------------------------ 搜索历史（近期搜索词，跨设备共享）
_SEARCH_HIST_READY = False


async def ensure_search_history_table(env):
    """近期搜索词：登录用户存 D1，按 user_id 隔离；按 query 去重、重复词置顶。"""
    global _SEARCH_HIST_READY
    if _SEARCH_HIST_READY:
        return
    try:
        await d1_run(env,
            "CREATE TABLE IF NOT EXISTS search_history ("
            "user_id TEXT, query TEXT, scope TEXT DEFAULT 'all', "
            "hits INTEGER DEFAULT 1, "
            "created_at TEXT DEFAULT (datetime('now')), "
            "PRIMARY KEY (user_id, query))")
        await d1_run(env,
            "CREATE INDEX IF NOT EXISTS idx_search_hist_user ON search_history(user_id, created_at)")
        _SEARCH_HIST_READY = True
    except Exception:
        pass


def _clean_query(q, limit=80):
    s = str(q or "").strip()
    return s[:limit]


async def save_search_history(env, b):
    """上报搜索词；scope 为 all/movie/tv/person。重复词累加 hits 并置顶。"""
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 401)
    q = _clean_query(b.get("query"))
    if not q:
        return J({"ok": True})
    scope = str(b.get("scope") or "all")[:16]
    await ensure_search_history_table(env)
    try:
        await d1_run(env,
            "INSERT INTO search_history(user_id,query,scope,hits,created_at) "
            "VALUES(?,?,?,1,datetime('now')) "
            "ON CONFLICT(user_id,query) DO UPDATE SET "
            "scope=excluded.scope, hits=hits+1, created_at=datetime('now')",
            (uid, q, scope))
    except Exception:
        pass
    return J({"ok": True})


async def get_search_history(env, uid, limit=30):
    await ensure_search_history_table(env)
    try:
        return await d1_all(env,
            "SELECT query,scope,hits,created_at FROM search_history "
            "WHERE user_id=? ORDER BY created_at DESC LIMIT ?", (uid, limit))
    except Exception:
        return []


async def clear_search_history(env, uid, q=""):
    await ensure_search_history_table(env)
    try:
        if q:
            await d1_run(env, "DELETE FROM search_history WHERE user_id=? AND query=?", (uid, _clean_query(q)))
        else:
            await d1_run(env, "DELETE FROM search_history WHERE user_id=?", (uid,))
    except Exception:
        pass
    return J({"ok": True})


# ------------------------------------------------------------------ 跨设备输入：扫码配对码（KV，无登录，一次性消费）
PAIR_TTL = 600  # 配对码 10 分钟有效


def _new_pair_code():
    """6 位大写字母数字，去掉易混字符 0/O/1/I。"""
    import random as _r, string as _s
    alphabet = "".join(c for c in (_s.ascii_uppercase + _s.digits) if c not in "01IO")
    return "".join(_r.choice(alphabet) for _ in range(6))


async def pair_create(env, b=None):
    """TV 端生成配对码：会话内消息队列为(msg列表)，支持 login / input 两类会话。
    - type=login：登录码，手机扫码后确认即推 token+user，TV 登录。
    - type=input：远程录入码，TV 出码时带 owner_id（TV 当前登录账号 user_id）；
      手机扫码后只有「已登录且与 owner_id 同账号」才允许推 search 词。
    兼容旧调用（无 body）：默认 type=input。"""
    b = b or {}
    ptype = str(b.get("type") or "input")[:16]
    owner_id = str(b.get("owner_id") or b.get("account_id") or "")[:64]
    for _ in range(8):
        code = _new_pair_code()
        if not await env.KV.get("pair:" + code):
            break
    rec = {"text": "", "msgs": [], "type": ptype, "owner_id": owner_id,
           "exp": int(_time.time()) + PAIR_TTL, "used": 0}
    await env.KV.put("pair:" + code, json.dumps(rec), expirationTtl=PAIR_TTL)
    return J({"code": code, "expires_in": PAIR_TTL, "type": ptype})


async def pair_info(env, code):
    """手机扫码后先查会话信息（不消费消息）：返回码类型与 TV 账号。
    手机据此分流：login→显示确认登录；input→校验同账号后显示输入框。
    不暴露 token 等敏感内容；owner_id 仅用于前端同账号比对。"""
    code = str(code or "").strip().upper()[:12]
    if not code:
        return J({"error": "缺少配对码"}, 400)
    raw = await env.KV.get("pair:" + code, "text")
    if not raw:
        return J({"error": "配对码无效或已过期", "expired": True}, 404)
    try:
        rec = json.loads(to_py(raw))
    except Exception:
        return J({"error": "配对码无效", "expired": True}, 404)
    if int(rec.get("exp") or 0) < int(_time.time()):
        return J({"error": "配对码已过期", "expired": True}, 410)
    return J({"ok": True, "type": rec.get("type") or "input",
              "owner_id": str(rec.get("owner_id") or "")})


async def pair_push(env, b):
    """手机端推送一条消息到会话队列：
      - 登录授权：type=login + token + user -> msg{t:'login',...}
      - 实时搜词：text / query / type=search -> msg{t:'search',text}
    一条一条 append，TV 端 poll 批量取回并清空；兼容旧 text 覆盖语义。"""
    code = str(b.get("code") or "").strip().upper()[:12]
    if not code:
        return J({"error": "缺少配对码"}, 400)
    ptype = str(b.get("type") or "")
    token = str(b.get("token") or "")[:2000]
    user = b.get("user")
    text = str(b.get("text") or b.get("query") or "").strip()[:200]
    account_id = str(b.get("account_id") or b.get("user_id") or "")[:64]
    raw = await env.KV.get("pair:" + code, "text")
    if not raw:
        return J({"error": "配对码无效或已过期"}, 400)
    try:
        rec = json.loads(to_py(raw))
    except Exception:
        rec = {}
    if int(rec.get("exp") or 0) < int(_time.time()):
        return J({"error": "配对码已过期"}, 400)
    sess_type = rec.get("type") or "input"
    owner_id = str(rec.get("owner_id") or "")
    if ptype == "login" or (token and user):
        if not token:
            return J({"error": "缺少登录凭证"}, 400)
        if isinstance(user, (str, bytes)):
            try:
                user = json.loads(to_py(user))
            except Exception:
                user = {"username": str(user)[:80]}
        msg = {"t": "login", "token": token, "user": user or {}}
    elif text:
        # 远程录入会话：必须「电视已登录 + 手机同账号」才放行搜词。
        # 会话 owner_id 为空=电视未登录/旧码，拒绝；账号不一致也拒绝。
        if owner_id:
            if not account_id:
                return J({"error": "请先在手机登录电视上的同一账号", "code": "NEED_LOGIN"}, 403)
            if account_id != owner_id:
                return J({"error": "手机账号与电视账号不一致，请切换到同一账号", "code": "ACCOUNT_MISMATCH"}, 403)
        msg = {"t": "search", "text": text}
    else:
        return J({"error": "缺少输入内容"}, 400)
    msgs = rec.get("msgs") or []
    if not isinstance(msgs, list):
        msgs = []
    msgs.append(msg)
    if len(msgs) > 60:            # 防止队列无界膨胀
        msgs = msgs[-60:]
    rec["msgs"] = msgs
    rec["text"] = ""              # 兼容旧字段
    await env.KV.put("pair:" + code, json.dumps(rec), expirationTtl=PAIR_TTL)
    return J({"ok": True})


async def pair_poll(env, code):
    """TV 端轮询：批量取出并清空队列消息。兼容旧 {text:''} 返回结构。"""
    code = str(code or "").strip().upper()[:12]
    if not code:
        return J({"text": "", "msgs": []})
    raw = await env.KV.get("pair:" + code, "text")
    if not raw:
        return J({"text": "", "msgs": [], "expired": True})
    try:
        rec = json.loads(to_py(raw))
    except Exception:
        return J({"text": "", "msgs": [], "expired": True})
    if int(rec.get("exp") or 0) < int(_time.time()):
        return J({"text": "", "msgs": [], "expired": True})
    msgs = rec.get("msgs") or []
    if not isinstance(msgs, list):
        msgs = []
    if not msgs and rec.get("text"):      # 兼容旧格式单条文本
        msgs = [{"t": "search", "text": str(rec.get("text"))}]
    first_text = ""
    for m in msgs:
        if isinstance(m, dict) and m.get("t") == "search" and not first_text:
            first_text = str(m.get("text") or "")
    if msgs:
        rec["msgs"] = []
        rec["text"] = ""
        await env.KV.put("pair:" + code, json.dumps(rec), expirationTtl=PAIR_TTL)
    return J({"text": first_text, "msgs": msgs, "expired": False,
              "type": rec.get("type") or "input",
              "owner_id": str(rec.get("owner_id") or "")})


async def user_context(env, uid, limit=120):
    """画像引擎合并层：分层返回 L1/L2/L3，不把行为信号写回显式库。"""
    marks = await marks_of(env, uid)
    watched = await watched_of(env, uid)
    events = await events_of(env, uid, limit)
    taste = await taste_of(env, uid)
    return J({
        "user_id": uid,
        "layers": {
            "explicit": {
                "marks": [{"movie_id": k, "state": v.get("state")} for k, v in marks.items()],
                "watched": sorted(watched)
            },
            "behavior": events,
            "profile": taste
        },
        "note": "L1 显式库用户可见可反悔；L2 行为信号只追加；L3 画像为派生结果"
    })


_DEMAND_READY = False


async def submit_demand(env, body):
    """剧集/综艺需求收集：用户提交想看的内容，落 D1，供后续选片参考。"""
    global _DEMAND_READY
    if not _DEMAND_READY:
        try:
            await d1_run(env,
                "CREATE TABLE IF NOT EXISTS demand ("
                "id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, content TEXT, "
                "user_id TEXT, created_at TEXT DEFAULT (datetime('now')))")
            _DEMAND_READY = True
        except Exception:
            pass
    b = body or {}
    kind = str(b.get("kind") or "series")[:20]
    content = str(b.get("content") or "").strip()[:300]
    if not content:
        return J({"ok": False, "error": "empty"}, 400)
    uid = str(b.get("user_id") or "")[:64]
    try:
        await d1_run(env, "INSERT INTO demand (kind, content, user_id) VALUES (?,?,?)",
                     (kind, content, uid))
        return J({"ok": True})
    except Exception:
        return J({"ok": False, "error": "save_failed"}, 500)


async def ensure_taste_table(env):
    global _TASTE_READY
    if _TASTE_READY:
        return
    await d1_run(env,
        "CREATE TABLE IF NOT EXISTS user_taste ("
        "user_id TEXT PRIMARY KEY, gender TEXT, age INTEGER, "
        "fav_movies TEXT, fav_people TEXT, experience TEXT, generation TEXT, "
        "preferred_langs TEXT, preferred_regions TEXT, ui_lang TEXT, "
        "updated_at TEXT DEFAULT (datetime('now')))")
    # 兼容已存在的表：缺列时补上，避免历史数据丢失
    try:
        cols = {str(r.get("name")) for r in await d1_all(env, "PRAGMA table_info(user_taste)")}
        for col in ("experience", "generation", "preferred_langs", "preferred_regions", "ui_lang"):
            if col not in cols:
                await d1_run(env, "ALTER TABLE user_taste ADD COLUMN " + col + " TEXT")
    except Exception:
        pass
    _TASTE_READY = True


async def taste_of(env, uid):
    if not uid:
        return {}
    try:
        await ensure_taste_table(env)
        rows = await d1_all(env, "SELECT * FROM user_taste WHERE user_id=?", (uid,))
    except Exception:
        return {}
    if not rows:
        return {}
    r = dict(rows[0])
    for k in ("fav_movies", "fav_people", "preferred_langs", "preferred_regions"):
        try:
            r[k] = json.loads(r.get(k) or "[]")
        except Exception:
            r[k] = []
    return r


async def save_taste(env, body):
    uid = str(body.get("user_id") or "")
    if not uid:
        return J({"error": "缺少 user_id"}, 400)
    gender = str(body.get("gender") or "")[:16]
    fav_movies = [int(x) for x in (body.get("fav_movies") or [])[:20]
                  if str(x).isdigit()]
    fav_people = [str(x)[:80] for x in (body.get("fav_people") or [])[:20] if x]
    experience = str(body.get("experience") or "casual")[:16]
    if experience not in EXPERIENCES:
        experience = "casual"
    generation = str(body.get("generation") or "")[:8]
    if generation not in GENERATION_BIRTH:
        generation = ""
    # 年龄不再单独采集：由客观出生年代区间推算，用户不填精确年龄
    age = age_from_generation(generation)
    # 基础偏好全部选填：语言/地区只接收白名单值，不写入自由文本
    langs = [str(x)[:12] for x in (body.get("preferred_langs") or []) if str(x) in LANG_POOLS][:4]
    regions = [str(x)[:12] for x in (body.get("preferred_regions") or []) if str(x) in REGIONS][:7]
    ui_lang = str(body.get("ui_lang") or "")[:12]
    if ui_lang not in LANG_QUOTA:
        ui_lang = ""
    await ensure_taste_table(env)
    await d1_run(env,
        "INSERT INTO user_taste(user_id,gender,age,fav_movies,fav_people,experience,generation,"
        "preferred_langs,preferred_regions,ui_lang,updated_at) "
        "VALUES(?,?,?,?,?,?,?,?,?,?,datetime('now')) "
        "ON CONFLICT(user_id) DO UPDATE SET gender=excluded.gender, age=excluded.age, "
        "fav_movies=excluded.fav_movies, fav_people=excluded.fav_people, "
        "experience=excluded.experience, generation=excluded.generation, "
        "preferred_langs=excluded.preferred_langs, preferred_regions=excluded.preferred_regions, "
        "ui_lang=excluded.ui_lang, updated_at=datetime('now')",
        (uid, gender, age, json.dumps(fav_movies), json.dumps(fav_people, ensure_ascii=False),
         experience, generation, json.dumps(langs), json.dumps(regions), ui_lang))
    return J({"ok": True, "gender": gender, "age": age,
              "fav_movies": fav_movies, "fav_people": fav_people,
              "experience": experience, "generation": generation,
              "preferred_langs": langs, "preferred_regions": regions, "ui_lang": ui_lang})


# ------------------------------------------------------------------ 观影偏好初探 v1.1
# 数据分层：user_taste_profile 是 L1 显式档案；mark 是 L1 显式标记；
# user_taste 只由 L1 派生（L3），guess_feedback 的 unknown 不写任何标记。
_TASTE_PROFILE_READY = False


async def ensure_taste_profile_table(env):
    global _TASTE_PROFILE_READY
    if _TASTE_PROFILE_READY:
        return
    await d1_run(env,
        "CREATE TABLE IF NOT EXISTS user_taste_profile ("
        "user_id TEXT PRIMARY KEY, profile_version TEXT, data TEXT, "
        "updated_at TEXT DEFAULT (datetime('now')))")
    _TASTE_PROFILE_READY = True


def _taste_ints(vals, cap):
    out, seen = [], set()
    for v in (vals or [])[:cap]:
        try:
            n = int(v)
        except (TypeError, ValueError):
            continue
        if n > 0 and n not in seen:
            seen.add(n)
            out.append(n)
    return out


def _clean_taste_profile(body):
    """白名单清洗，拒绝自由文本直接落库；脏字段一律丢弃，不伪造默认值。"""
    b = body or {}
    p = b.get("profile") if isinstance(b.get("profile"), dict) else b
    demo = p.get("demographics") or {}
    age = str(demo.get("age_band") or "")[:12]
    gender = str(demo.get("gender") or "")[:16]
    out = {"profile_version": "taste_v1_1",
           "demographics": {"age_band": age if age in TASTE_AGE_BANDS else "",
                            "gender": gender if gender in TASTE_GENDERS else "undisclosed"}}
    spoken = p.get("spoken_likes") or {}
    # 2026-12-09：偏好测试改为逐个填写、用户侧不限数量；这里只保留防误用的安全上限。
    movies = _taste_ints(spoken.get("movies"), 200)
    # 2026-12-09：影视分拆，电视剧单独收集（TMDB tv id），只进画像不写电影 mark 表，避免 id 冲突。
    # 2.48-12：端上剧集 id 采用 -tmdb_id 口径，这里统一取绝对值归一为 TMDB tv 正 id。
    series = _taste_ints([abs(int(x)) if str(x).lstrip("-").isdigit() else x
                          for x in (spoken.get("series") or [])], 200)
    actors, directors = [], []
    for key, arr in (("actors", spoken.get("actors")), ("directors", spoken.get("directors"))):
        for x in (arr or [])[:100]:
            if not isinstance(x, dict):
                continue
            ident = str(x.get("id") or x.get("name") or "")[:80]
            if not ident:
                continue
            cov = x.get("coverage")
            # 2.62-8：影人头像 photo 白名单（仅 http/https，最长 300），无则空串不伪造
            ph = x.get("photo")
            ph = str(ph).strip()[:300] if isinstance(ph, str) else ""
            if not (ph.startswith("http://") or ph.startswith("https://")):
                ph = ""
            item = {"id": ident, "name": str(x.get("name") or ident)[:80],
                    "coverage": cov if cov in TASTE_COVERAGES else None,
                    "photo": ph}
            (actors if key == "actors" else directors).append(item)
    out["spoken_likes"] = {"movies": movies, "series": series, "actors": actors, "directors": directors}
    # v1.45：喜欢原因。只接收白名单 kind/reasons，且 id 必须在本人的作品列表里，
    # 防止伪造对他人作品的归因；去重、限量，脏数据一律丢弃。
    like_reasons = []
    valid_ids = {"movie": set(movies), "tv": set(series)}
    seen_pairs = set()
    for x in (p.get("like_reasons") or [])[:200]:
        if not isinstance(x, dict):
            continue
        kind = str(x.get("kind") or "")[:6]
        if kind not in ("movie", "tv"):
            continue
        try:
            mid = int(x.get("id") or 0)
        except (TypeError, ValueError):
            continue
        if mid <= 0 or mid not in valid_ids[kind]:
            continue
        rs = []
        for r in (x.get("reasons") or [])[:4]:
            r = str(r)[:10]
            if r in TASTE_REASONS and r not in rs:
                rs.append(r)
        if not rs:
            continue
        pair = (kind, mid)
        if pair in seen_pairs:
            continue
        seen_pairs.add(pair)
        like_reasons.append({"kind": kind, "id": mid, "reasons": rs})
    out["like_reasons"] = like_reasons
    directions = p.get("preferred_directions") or {}
    genres = []
    for x in (directions.get("genres") or [])[:19]:
        if not isinstance(x, dict):
            continue
        try:
            gid = int(x.get("genre_id") or 0)
        except (TypeError, ValueError):
            continue
        st = str(x.get("strength") or "")[:8]
        if gid in dict(TASTE_GENRES) and st in TASTE_STRENGTHS:
            genres.append({"genre_id": gid, "strength": st})
    codes = {c for c, _ in TASTE_COUNTRIES}
    countries = [str(x)[:12] for x in (directions.get("countries") or []) if str(x) in codes][:8]
    out["preferred_directions"] = {"genres": genres, "countries": countries}
    feedback = []
    for x in (p.get("guess_feedback") or [])[:20]:
        if not isinstance(x, dict):
            continue
        try:
            mid = int(x.get("movie_id") or 0)
        except (TypeError, ValueError):
            continue
        if not mid:
            continue
        slot = str(x.get("slot_type") or "discovery")[:24]
        sig = str(x.get("signal") or "")[:10]
        trig = str(x.get("outside_trigger") or "")[:32]
        if slot not in TASTE_SLOTS:
            slot = "discovery"
        if sig not in TASTE_SIGNALS:
            continue
        if not (trig.startswith("genre:") or trig.startswith("country:")):
            trig = ""
        # 偏好与看过分开：signal 只承载四态偏好/unknown；watched 为独立布尔（None=未作答，不写库）
        w = x.get("watched")
        if isinstance(w, bool):
            watched = w
        elif isinstance(w, str) and w.strip().lower() in ("true", "false"):
            watched = w.strip().lower() == "true"
        else:
            watched = None
        feedback.append({"movie_id": mid, "slot_type": slot, "in_list": bool(x.get("in_list")),
                         "outside_trigger": trig, "signal": sig, "watched": watched,
                         "title": str(x.get("title") or "")[:120]})
    out["guess_feedback"] = feedback
    excluded = set(movies) | {x["movie_id"] for x in feedback}
    excluded |= set(_taste_ints(p.get("excluded_ids"), 320))
    out["excluded_ids"] = sorted(excluded)
    meta = p.get("session_meta") or {}
    feedback_count = len(feedback)
    unknown_count = sum(1 for x in feedback if x["signal"] == "unknown")
    out["session_meta"] = {
        "target_count": 10,
        "feedback_count": min(int(meta.get("feedback_count") or feedback_count), 20),
        "unknown_count": min(int(meta.get("unknown_count") or unknown_count), 20),
        "coverage_missing_count": sum(1 for x in actors + directors if not x["coverage"]),
        "outside_list_count": sum(1 for x in feedback if not x["in_list"])}
    return out


def _taste_region_of(m):
    r = str((m or {}).get("region") or "")
    if r.startswith("zh"):
        return "cn"
    return r if r in TASTE_COUNTRY_HINT else "other"


def _taste_norm_q(q):
    """搜索词归一化（liu 8246465661 / 2.48-4）：全角转半角 + 折叠连续空白 + 去首尾。"""
    s = unicodedata.normalize("NFKC", str(q or ""))
    s = re.sub(r"\s+", " ", s).strip()
    return s[:60]


def _taste_country_regions(m):
    """按 countries 多标签映射到 TASTE_COUNTRIES 代码，解决「候选一水国产片」与地区配比。"""
    cs = {str(x).upper() for x in ((m or {}).get("countries") or [])}
    out = set()
    if cs & {"CN"}:
        out.add("cn")
    if cs & {"HK"}:
        out.add("hk")
    if cs & {"TW"}:
        out.add("tw")
    if cs & {"US"}:
        out.add("us")
    if cs & {"JP"}:
        out.add("jp")
    if cs & {"KR"}:
        out.add("kr")
    if cs & {"GB", "FR", "DE", "IT", "ES", "SE", "DK", "NO", "FI", "NL", "BE", "AT", "CH",
             "PL", "RU", "IE", "PT", "GR", "CZ", "HU", "RO", "IS", "LU", "EE", "LV", "LT"}:
        out.add("eu")
    # 仅当不属于任何已列地区时才归入 other；EU 等联动地区不再额外落 other
    if not out:
        out.add("other")
    return out


def _taste_primary_region(m):
    """候选统计主地区（按优先顺序取一个）。"""
    regs = _taste_country_regions(m)
    for r in ("cn", "hk", "tw", "us", "jp", "kr", "eu", "other"):
        if r in regs:
            return r
    return "other"


async def _taste_chart_titles(env):
    # 2.62-9：charts 0.29MB 每次重新 parse + 扫描 5 个榜，按 isolate 缓存，冷启动只算一次。
    if "_taste_chart_titles" in CACHE:
        return CACHE["_taste_chart_titles"]
    charts = (await kv_json(env, "charts")).get("charts") or {}
    out = {}
    for key, label in (("douban_top250", "豆瓣 Top 250"), ("imdb_top200", "IMDb Top 200"),
                       ("week_movie", "一周口碑电影"), ("rank_movie", "口碑电影榜"),
                       ("rank_tv_filmarks", "Filmarks 推荐")):
        for x in (charts.get(key) or {}).get("items") or []:
            # 2.48-10：IMDb 榜单为英文片名，需同时登记 original_title 别名，
            # 否则 taste_light 的中文 title_cn 匹配不到 IMDb Top200，候选被中文榜垄断。
            for field in ("title", "original_title"):
                t = norm(x.get(field))
                if t and label not in out.get(t, []):
                    out.setdefault(t, []).append(label)
    CACHE["_taste_chart_titles"] = out
    return out


async def taste_options(env):
    return J({"genres": [{"id": i, "name": n} for i, n in TASTE_GENRES],
              "age_bands": [{"value": v, "name": n} for v, n in
                            (("le17", "17 岁及以下"), ("18-24", "18–24 岁"),
                             ("25-34", "25–34 岁"), ("35-44", "35–44 岁"),
                             ("45-54", "45–54 岁"), ("55+", "55 岁以上"))],
              # v1.37：按直觉顺序展示——男在前、女在后（用户按第一项=男的直觉点，原顺序易点错）。
              "genders": [{"value": v, "name": n} for v, n in
                          (("male", "男性"), ("female", "女性"),
                           ("non_binary", "非二元"), ("undisclosed", "不愿透露"))],
              "countries": [{"value": v, "name": n} for v, n in TASTE_COUNTRIES],
              "coverages": [{"value": v, "name": n} for v, n in
                            (("saturated", "他的电影我基本都看过"), ("high", "看过大部分"),
                             ("partial", "看过一部分"), ("low_coverage", "电影看得不多，想多看看"),
                             ("new_to_work", "他的电影我几乎没看过，但很想看"))],
              "strengths": [{"value": v, "name": n} for v, n in
                            (("love", "很喜欢"), ("ok", "还可以"), ("dislike", "不太喜欢"))]})


async def taste_search(env, b, lang="zh"):
    """偏好测试输入栏搜索：统一走 TMDB 全量库（单关键词、模糊包含），KV 缓存 6h。

    2026-12-09 重写：旧版只搜本地 taste_light/taste_people 轻量快照，导致
    「十一罗汉 / 偷天陷阱 / 汤姆·汉克斯 / 凯瑟琳·泽塔琼斯」等明明存在的
    7-8 分商业片与影人搜不到；且快照被前 N 条截断，前缀匹配漏人。
    TMDB /search/* 原生支持中文别名与子串模糊（「罗汉」命中十一/十二/十三罗汉），
    且是外部 API，不占 Workers 冷启动 CPU——比加载 18MB 全量快照更安全。
    保留本地快照仅作 TMDB 不可用时的降级兜底，不让搜索更差。
    必须点选确认，原始文本不直接入画像。
    """
    q = _taste_norm_q((b or {}).get("q"))
    kind = str((b or {}).get("kind") or "all")[:10]
    if kind not in ("movie", "tv", "series", "person", "actor", "director", "all"):
        kind = "all"
    if len(q) < 1:
        return J({"query": q, "groups": []})
    # 语言：优先请求体 lang，其次 query 参数，最后默认 zh
    lang = str((b or {}).get("lang") or lang or "zh")[:12]
    # 2.59-2：缓存键升级到 tssearch4（清掉 2.59-2 之前 image-only / 无 profile 双字段的旧缓存）
    ck = "tssearch4:%s:%s:%s" % (lang, kind, hashlib.md5(q.encode("utf-8")).hexdigest()[:12])
    try:
        cached = await env.KV.get(ck, "text")
        if cached:
            raw = to_py(cached)
            # KV 里存的是 json.dumps(out) 的字符串，取回必须 json.loads 再包 J，
            # 直接 J(raw) 会二次编码成 JSON 字符串，前端 d.groups 为空。
            return J(json.loads(raw))
    except Exception:
        pass
    groups = await _taste_search_tmdb(env, q, kind, lang)
    src = "tmdb"
    if not groups or not any((g.get("items") or []) for g in groups):
        groups = await _taste_search_local(env, q, kind)
        src = "local" if groups else "none"
    out = {"query": q, "groups": groups, "source": src}
    try:
        await env.KV.put(ck, json.dumps(out, ensure_ascii=False), {"expirationTtl": 21600})
    except Exception:
        pass
    return J(out)


async def _taste_search_tmdb(env, q, kind, lang="zh"):
    """TMDB 搜索：电影/剧集/影人三类，按 kind 决定查哪几个端点。"""
    key = await tmdb_key(env)
    if not key:
        return []
    lang_code = TMDB_LANG.get(lang, "zh-CN")
    groups = []

    def _items(ep, typ, label, transform, cap=12):
        return (ep, typ, label, transform, cap)

    jobs = []
    if kind in ("movie", "all"):
        jobs.append(_items("movie", "movie", "电影", _taste_movie_item, 12))
    if kind in ("tv", "series", "all"):
        jobs.append(_items("tv", "tv", "电视剧", _taste_tv_item, 12))
    if kind in ("actor", "director", "person", "all"):
        jobs.append(_items("person", "person", "影人", _taste_person_item, 12))

    for ep, typ, label, transform, cap in jobs:
        try:
            u = ("https://api.themoviedb.org/3/search/" + ep + "?api_key=" + key +
                 "&language=" + lang_code + "&query=" + quote(q) + "&page=1")
            d = to_py(await (await fetch(u)).json())
            items = []
            seen = set()
            for x in (d.get("results") or []):
                it = transform(x)
                if not it:
                    continue
                # 2.48-7：演员 / 导演分行检索时按主身份收窄，避免两边混出
                if typ == "person" and kind in ("actor", "director") and it.get("role") != kind:
                    continue
                ident = str(it.get("id") or it.get("local_id") or it.get("name") or "")
                if ident in seen:
                    continue
                seen.add(ident)
                items.append(it)
                if len(items) >= cap:
                    break
            groups.append({"type": typ, "label": label, "items": items})
        except Exception:
            continue
    return groups


def _taste_movie_item(x):
    tid = int(x.get("id") or 0)
    if not tid:
        return None
    pp = x.get("poster_path")
    return {"id": "m%d" % tid, "tmdb_id": tid,
            "name": x.get("title") or x.get("original_title") or "",
            "year": int((x.get("release_date") or "0000")[:4] or 0),
            "poster": (TMDB_IMG + pp) if pp else "",
            "overview": x.get("overview") or "",
            "known_for": x.get("original_title") or "", "matched_field": "name",
            "type": "movie", "score": round(float(x.get("vote_average") or 0), 1)}


def _taste_tv_item(x):
    tid = int(x.get("id") or 0)
    if not tid:
        return None
    pp = x.get("poster_path")
    return {"id": "t%d" % tid, "tmdb_id": tid,
            "name": x.get("name") or x.get("original_name") or "",
            "year": int((x.get("first_air_date") or "0000")[:4] or 0),
            "poster": (TMDB_IMG + pp) if pp else "",
            "overview": x.get("overview") or "",
            "known_for": x.get("original_name") or "", "matched_field": "name",
            "type": "tv", "score": round(float(x.get("vote_average") or 0), 1)}


def _taste_person_item(x):
    pid = int(x.get("id") or 0)
    if not pid:
        return None
    pp = x.get("profile_path")
    kf = [y.get("title") or y.get("name") for y in (x.get("known_for") or [])[:3]]
    # 2.48-7：按 TMDB known_for_department 自动标注主身份，端上不再让用户猜「演员 / 导演」
    dept = str(x.get("known_for_department") or "")
    role = "director" if dept == "Directing" else "actor"
    # 2.59-2：image 与 profile 同值双字段下发（端上 image 优先、profile 兜底）
    img = (TMDB_IMG + pp) if pp else ""
    return {"id": str(pid), "local_id": str(pid), "tmdb_id": pid,
            "name": x.get("name") or "", "known_for": " / ".join(z for z in kf if z),
            "image": img, "profile": img, "matched_field": "name",
            "type": "person", "role": role, "department": dept}


async def _people_avatar_maps(env):
    """KV people_avatar（name → TMDB 头像 URL）两种索引：原名 与 norm 归一。缺键返回空。"""
    try:
        av = await kv_json(env, "people_avatar")
    except Exception:
        av = {}
    if not isinstance(av, dict):
        av = {}
    av_norm = {}
    for k, v in av.items():
        if v:
            av_norm.setdefault(norm(k), v)
    return av, av_norm


def _fill_profile_photos(profile, av, av_norm):
    """2.62-8：/v1/taste/profile 出口补齐 photo（已存优先，其次 people_avatar 实时解析，无则空串）。"""
    if not isinstance(profile, dict):
        return profile
    sp = profile.get("spoken_likes")
    if not isinstance(sp, dict):
        return profile
    for key in ("actors", "directors"):
        arr = sp.get(key)
        if not isinstance(arr, list):
            continue
        for x in arr:
            if not isinstance(x, dict):
                continue
            ph = str(x.get("photo") or "").strip()
            if not ph:
                nm = str(x.get("name") or x.get("id") or "")
                ph = (av.get(nm) if isinstance(av, dict) else "") or av_norm.get(norm(nm)) or ""
            x["photo"] = ph or ""
    return profile


async def _taste_person_photo_lookup(env, name):
    """名字 → (person_id, photo)。先 KV 缓存（pav:<norm>），未命中查 TMDB /search/person 并回写 KV。"""
    nq = norm(name)
    if not nq:
        return "", ""
    ck = "pav:" + hashlib.md5(nq.encode("utf-8")).hexdigest()[:16]
    try:
        raw = to_py(await env.KV.get(ck, "text"))
        if raw:
            d = json.loads(raw)
            return str(d.get("person_id") or ""), str(d.get("photo") or "")
    except Exception:
        pass
    key = await tmdb_key(env)
    pid, photo = "", ""
    if key:
        try:
            u = ("https://api.themoviedb.org/3/search/person?api_key=" + key +
                 "&language=zh-CN&query=" + quote(name) + "&page=1")
            d = to_py(await (await fetch(u)).json())
            for x in (d.get("results") or []):
                pp = x.get("profile_path")
                if not pp:
                    continue
                pid = str(x.get("id") or "")
                photo = TMDB_IMG + pp
                break
        except Exception:
            pid, photo = "", ""
    try:
        await env.KV.put(ck, json.dumps({"person_id": pid, "photo": photo}, ensure_ascii=False),
                         {"expirationTtl": 86400 * 7 if photo else 86400})
    except Exception:
        pass
    return pid, photo


async def taste_people_avatar(env, b):
    """2.62-8：存量「喜欢的明星/导演」批量头像解析（名字 → 人物 id → TMDB profile，KV 缓存）。
    入参 {"names": ["..."]}；未命中返回空串，不返回假数据。"""
    names = (b or {}).get("names") or []
    if not isinstance(names, list):
        names = []
    clean, seen = [], set()
    for x in names[:60]:
        nm = str(x or "").strip()[:80]
        if nm and nm not in seen:
            seen.add(nm)
            clean.append(nm)
    av, av_norm = await _people_avatar_maps(env)
    out, miss = [], []
    for nm in clean:
        photo = (av.get(nm) if isinstance(av, dict) else "") or av_norm.get(norm(nm)) or ""
        out.append({"name": nm, "person_id": "", "photo": photo or ""})
        if not photo:
            miss.append(len(out) - 1)
    # 未命中离线表的名字走 TMDB（带 KV 缓存），单次请求最多 12 个，避免子请求/CPU 超限
    done = 0
    for idx in miss:
        if done >= 12:
            break
        nm = out[idx]["name"]
        pid, photo = await _taste_person_photo_lookup(env, nm)
        if pid or photo:
            out[idx]["person_id"] = pid
            out[idx]["photo"] = photo
        done += 1
    resolved = sum(1 for x in out if x["photo"])
    return J({"items": out, "total": len(out), "resolved": resolved})


async def _taste_search_local(env, q, kind):
    """TMDB 不可用时的降级：本地轻量快照精确子串匹配（旧逻辑，能力有限但不会更差）。"""
    try:
        light, people, _ = await taste_ctx(env)
    except Exception:
        return []
    qq = norm(q)
    groups = []
    if kind in ("movie", "all"):
        seen, items = set(), []
        for m in light["items"]:
            mid = int(m.get("tmdb_id") or 0)
            if not mid or mid in seen:
                continue
            if qq not in norm(m.get("_n_cn") or m.get("title_cn")) and qq not in norm(m.get("_n_orig") or m.get("title_orig")):
                continue
            seen.add(mid)
            items.append({"id": "m%d" % mid, "tmdb_id": mid,
                          "name": m.get("title_cn") or m.get("title_orig") or "",
                          "year": int(m.get("year") or 0),
                          "poster": poster_url(m.get("poster_path")) or "",
                          "overview": m.get("overview") or "",
                          "known_for": "", "matched_field": "name", "type": "movie"})
            if len(items) >= 10:
                break
        groups.append({"type": "movie", "label": "电影", "items": items})
    if kind in ("tv", "series", "all"):
        # 2.48-12：TMDB 不可用时电视剧也有本地降级（works_tv 轻快照，0.43MB）
        try:
            wd = await works_data(env)
            seen, items = set(), []
            for m in (wd.get("items") or []):
                if str(m.get("type") or "series") not in ("series", "tv"):
                    continue
                tid = int(m.get("id") or m.get("tmdb_id") or 0)
                if not tid or tid in seen:
                    continue
                if qq not in norm(m.get("title_cn")) and qq not in norm(m.get("title_orig")):
                    continue
                seen.add(tid)
                items.append({"id": "t%d" % tid, "tmdb_id": tid,
                              "name": m.get("title_cn") or m.get("title_orig") or "",
                              "year": int(m.get("year") or 0),
                              "poster": poster_url(m.get("poster_path")) or "",
                              "overview": m.get("overview") or "",
                              "known_for": "", "matched_field": "name", "type": "tv",
                              "score": round(float(m.get("vote_avg") or 0), 1)})
                if len(items) >= 10:
                    break
            groups.append({"type": "tv", "label": "电视剧", "items": items})
        except Exception:
            groups.append({"type": "tv", "label": "电视剧", "items": []})
    if kind in ("actor", "director", "person", "all"):
        # 2.59-2：本地降级影人也带头像（KV people_avatar：name → TMDB 头像 URL；缺键回落空串）
        try:
            _avatar = await kv_json(env, "people_avatar")
        except Exception:
            _avatar = {}
        _avatar_norm = {}
        if isinstance(_avatar, dict):
            for _an, _au in _avatar.items():
                _avatar_norm.setdefault(norm(_an), _au)
        items = []
        for name, rec in people.items():
            if qq not in norm(name):
                continue
            role_txt = str(rec.get("r") or "")
            role = "director" if "导演" in role_txt else "actor"
            if kind in ("actor", "director") and role != kind:
                continue
            _img = ((_avatar.get(name) if isinstance(_avatar, dict) else "")
                    or _avatar_norm.get(norm(name)) or "")
            items.append({"id": name, "local_id": name, "name": name,
                          "known_for": role_txt or "影人",
                          "image": _img, "profile": _img,
                          "matched_field": "name", "type": "person", "role": role})
            if len(items) >= 8:
                break
        groups.append({"type": "person", "label": "影人", "items": items})
    return groups


async def taste_candidates(env, b):
    """验证位 + 发现位，共约 10 部；绝不拿用户已说出口的影片凑数。

    2.48-10/11/12 候选库口径：
    - 知名度：榜单加权（Top250/Top200 > 口碑榜 > 周榜），榜外须高分且有一定投票量；
    - 近期新片（近一年且不在经典榜）不进猜片池，避免「没看过的新片无法判断」；
    - 纪录片/音乐类（演唱会）不进发现位，避免长尾冷门与无法判断；
    - 排除用户已标记（任意状态，兼容旧三态）与已点名作品；
    - 地区配比：按用户所选产地轮转各出一席；未选产地时按地区轮转，避免国产片独大；
    - 偏好题材按 love / ok 加权、dislike 一票否决；
    - 返回 region_mix，便于回执核对地区分布。
    """
    p = _clean_taste_profile(b)
    excluded = set(p["excluded_ids"])
    token = str((b or {}).get("token") or "")
    uid = ""
    r = await session_user(env, token)
    if r:
        uid = r["id"]
    else:
        uid = str((b or {}).get("user_id") or "")[:64]
    watched_ids = set()
    if uid:
        # 2.48-11：任意已标记都排除（兼容旧三态 like/dislike/so-so/watched）
        try:
            for mid in (await marks_of(env, uid)).keys():
                excluded.add(abs(int(mid)))
        except Exception:
            pass
        try:
            watched_ids = {abs(int(x)) for x in (await watched_of(env, uid))}
        except Exception:
            watched_ids = set()
    # 2026-12-08 性能优化：偏好候选改用轻量快照，避免冷启动 parse 18MB CPU 超限。
    light, people, by_id = await taste_ctx(env)
    charts = await _taste_chart_titles(env)
    # 2.62-9：不再为全库预建 credits 反查索引（16,745 人 / 24,621 条关系，冷启动 CPU 大头）；
    # 选完 ≤10 部后再按需补齐这些片的演职员。
    items = []
    used = set()
    # v1.46：已用系列键。用户已表态/已排除作品的系列也纳入，避免「说过大话西游1、又推大话西游2」。
    used_series = set()
    for mid in excluded:
        m0 = by_id.get(mid)
        if m0:
            used_series |= series_keys(m0)

    def _add(mid, slot, reason, in_list, trigger, source_tags, boost=0):
        m = by_id.get(mid)
        if not m or mid in excluded or mid in used:
            return False
        keys = series_keys(m)
        # 同一系列在本批里最多一部；与主创本人作品位也不重复（验证位先于发现位加入）。
        if keys and (keys & used_series):
            return False
        if keys:
            used_series.update(keys)  # 用 update 而非 |=，避免闭包内被当作局部变量
        used.add(mid)
        items.append({"id": int(mid), "tmdb_id": int(mid),
                      "title": m.get("title_cn") or m.get("title_orig") or "",
                      "year": int(m.get("year") or 0),
                      "poster": poster_url(m.get("poster_path")),
                      "slot_type": slot, "in_list": bool(in_list),
                      "outside_trigger": trigger or "", "source_tags": source_tags or [],
                      "reason": reason, "score": round(float(m.get("_score") or m.get("vote_avg") or 0), 1),
                      "genres": json.loads(m.get("genres") or "[]"),
                      "countries": m.get("countries") or [], "boost": round(boost, 2),
                      "overview": str(m.get("overview") or m.get("intro") or "")[:120],
                      "credits": {}})
        return True

    # 2.48-10/11：先解析偏好（必须在验证位循环前定义 dislike，修复 UnboundLocalError）
    prefs = p["preferred_directions"]
    love = [x["genre_id"] for x in prefs["genres"] if x["strength"] == "love"]
    ok = [x["genre_id"] for x in prefs["genres"] if x["strength"] == "ok"]
    dislike = {x["genre_id"] for x in prefs["genres"] if x["strength"] == "dislike"}
    desired_order = [c for c in prefs["countries"]
                     if c in ("cn", "hk", "tw", "us", "jp", "kr", "eu", "other")]
    countries = set(desired_order)
    trigger = ("genre:%d" % love[0]) if love else \
              (("country:%s" % desired_order[0]) if desired_order else "")

    # 榜单权重：经典榜 > 口碑榜 > 周榜；用于知名度排序
    CHART_W = {"豆瓣 Top 250": 4.0, "IMDb Top 200": 4.0, "口碑电影榜": 2.0,
               "Filmarks 推荐": 1.5, "一周口碑电影": 0.4}
    CLASSIC = ("豆瓣 Top 250", "IMDb Top 200", "口碑电影榜")

    def _fame(m, tags):
        w = sum(CHART_W.get(t, 0.3) for t in (tags or []))
        try:
            vc = float(m.get("vote_count") or 0)
        except (TypeError, ValueError):
            vc = 0.0
        return w + min(vc, 20000.0) / 20000.0

    # 验证位：只从用户点名的影人里取；未点名的人不自动推断，不强行补位。
    # 2.48-11：优先高知名度（榜内 + 投票量），并优先用户看过的作品（更可能判断）。
    for kind, key, slot in (("actor", "actors", "validation_actor"),
                            ("director", "directors", "validation_director")):
        if sum(1 for x in items if x["slot_type"].startswith("validation")) >= 2:
            break
        for person in p["spoken_likes"][key]:
            name = person.get("name") or person.get("id") or ""
            rec = people.get(name) or {}
            role = str(rec.get("r") or "")
            if kind == "actor" and "导演" in role:
                continue
            if kind == "director" and "导演" not in role:
                continue
            cov = person.get("coverage") or "partial"
            candidates = []
            for mid in (rec.get("m") or [])[:80]:
                m = by_id.get(mid)
                if not m or mid in excluded or mid in used:
                    continue
                # v1.47：验证位同样遵守「不喜欢」题材一票否决。
                try:
                    _vg = {TASTE_GENRE_CN_ID.get(x) for x in json.loads(m.get("genres") or "[]")}
                    if _vg & dislike:
                        continue
                except Exception:
                    pass
                yr = int(m.get("year") or 0)
                if cov == "saturated" and yr and yr < CURRENT_YEAR - 3:
                    continue
                tags = charts.get(norm(m.get("title_cn") or m.get("title_orig") or ""), [])
                candidates.append((1 if tags else 0, _fame(m, tags),
                                   1 if mid in watched_ids else 0, float(m.get("_score") or 0), mid, tags))
            if not candidates:
                continue
            candidates.sort(reverse=True)
            _in, _famev, _w, _sc, mid, tags = candidates[0]
            verb = "参演" if kind == "actor" else "执导"
            _add(mid, slot, "你提到了%s，这部是他%s、你还没聊过的电影。" % (name, verb),
                 bool(tags), "", tags or ["榜内"], 5 + _famev * 0.2)

    # 发现位：榜内优先；榜外迭代上限 2 部；按地区/题材/年代多样性轮转。
    pool = []
    for mid, m in by_id.items():
        if mid in excluded or mid in used:
            continue
        try:
            gnames = json.loads(m.get("genres") or "[]")
        except Exception:
            gnames = []
        gids = {TASTE_GENRE_CN_ID.get(x) for x in gnames}
        # v1.47：显式「不喜欢」题材一票否决——含该题材的作品直接不进候选（强信号）。
        if gids & dislike:
            continue
        # 2.48-11：纪录片/音乐类（演唱会）不进发现位，避免长尾冷门与无法判断
        if gids & {99, 10402}:
            continue
        tags = charts.get(norm(m.get("title_cn") or m.get("title_orig") or ""), [])
        in_list = bool(tags)
        classic = any(t in CLASSIC for t in tags)
        sc = float(m.get("_score") or m.get("vote_avg") or 0)
        if sc < 7.0:
            continue
        # 榜外准入门槛：高分且有一定投票量（知名度门槛）
        if not in_list:
            if sc < 8.0:
                continue
            try:
                vc = int(m.get("vote_count") or 0)
            except (TypeError, ValueError):
                vc = 0
            if vc and vc < 300:
                continue
        yr = int(m.get("year") or 0)
        # 2.48-8：近期新片（近一年且不在经典榜）不进猜片池
        if not classic and yr and yr >= CURRENT_YEAR - 1:
            continue
        regs = _taste_country_regions(m) or {"other"}
        fame = _fame(m, tags)
        w = 1.25 * fame + (1.5 if in_list else 0.0)
        w += 3.0 * len(gids & set(love)) + 1.0 * len(gids & set(ok))
        if regs & countries:
            w += 2.5
        if mid in watched_ids:
            w += 1.0
        w += sc / 10.0
        any_region = sorted(regs)[0]
        pool.append({"score": w, "mid": mid, "tags": tags, "in_list": in_list,
                     "gids": gids, "regions": regs,
                     "primary": _taste_primary_region(m),
                     "decade": (yr // 10) if yr else 0})

    picked_genres = collections.Counter()
    picked_regions = collections.Counter()
    picked_decades = collections.Counter()
    outside = 0
    # 2.62-9：按地区预分组一次（原实现每轮 8 组×全池重建列表，冷启动 CPU 重）
    remaining = pool[:]
    _REG_CODES = ("cn", "hk", "tw", "us", "jp", "kr", "eu", "other")
    region_buckets = {code: [c for c in pool if code in c["regions"]] for code in _REG_CODES}
    remaining_mids = {c["mid"] for c in pool}

    def _adj(c):
        a = c["score"]
        for g in c["gids"]:
            a -= 0.8 * picked_genres.get(g, 0)
        a -= 1.2 * picked_regions.get(c["primary"], 0)
        if c["decade"]:
            a -= 0.35 * picked_decades.get(c["decade"], 0)
        return a

    def _try_add(c):
        nonlocal outside
        if len(items) >= 10:
            return False
        if not c["in_list"] and outside >= 2:
            return False
        label = "、".join(c["tags"]) if c["tags"] else "榜外"
        reason = "这部来自%s，我们想请你判断它是否合你的口味。" % label
        if not c["in_list"] and trigger:
            reason = "这部不在常见榜单里，但口碑很好，想请你看一眼。"
        ok = _add(c["mid"], "discovery", reason, c["in_list"],
                  "" if c["in_list"] else trigger, c["tags"] or ["榜外"], c["score"])
        if ok:
            for g in c["gids"]:
                picked_genres[g] += 1
            picked_regions[c["primary"]] += 1
            if c["decade"]:
                picked_decades[c["decade"]] += 1
            if not c["in_list"]:
                outside += 1
        return ok

    def _pick(bucket):
        best = None
        for c in bucket:
            if not c["in_list"] and outside >= 2:
                continue
            a = _adj(c)
            if best is None or a > best[0]:
                best = (a, c)
        if best is None:
            return False
        c = best[1]
        ok = _try_add(c)
        remaining.remove(c)
        remaining_mids.discard(c["mid"])
        return ok

    attempts = 0
    while len(items) < 10 and remaining and attempts < 80:
        attempts += 1
        if desired_order:
            # 按用户所选产地轮转各出一席（每个所选地区都有份额）
            codes = desired_order
        else:
            # 未选产地：按地区轮转（优先尚未覆盖的地区），避免一水国产片
            codes = sorted(_REG_CODES, key=lambda r: (picked_regions.get(r, 0), r))
        buckets = [[c for c in region_buckets.get(code, ()) if c["mid"] in remaining_mids]
                   for code in codes]
        progressed = False
        for bucket in buckets:
            if len(items) >= 10:
                break
            if _pick(bucket):
                progressed = True
        if not progressed:
            if not _pick(remaining):
                break
    mix = collections.Counter()
    for it in items:
        m = by_id.get(int(it["id"]))
        if m:
            mix[_taste_primary_region(m)] += 1
    # 榜内不足且榜外已到上限：允许发现位少于 8 部，不拿已输入影片补位。
    return J({"items": items[:10], "excluded_ids": sorted(excluded),
              "target_count": 10, "outside_list_count": outside,
              "region_mix": dict(mix),
              "validation_slots": {"actor": sum(1 for x in items if x["slot_type"] == "validation_actor"),
                                   "director": sum(1 for x in items if x["slot_type"] == "validation_director")}})


async def _sync_user_taste_from_profile(env, uid, p):
    """L3 派生：只从 L1 显式档案生成兼容字段，不回写 L1，也不伪造 guess_feedback。"""
    await ensure_taste_table(env)
    age_mid = {"le17": 16, "18-24": 21, "25-34": 29, "35-44": 39, "45-54": 49, "55+": 60}
    age = age_mid.get(p["demographics"]["age_band"], 0)
    gen = ""
    if age:
        birth = CURRENT_YEAR - age
        gen = "g%d" % (birth // 10 * 10) if birth >= 2010 else \
              ("g50" if birth < 1960 else "g%d" % (birth // 10 * 10))
        if gen not in GENERATION_BIRTH:
            gen = "g50"
    gender = p["demographics"]["gender"]
    fav_movies = p["spoken_likes"]["movies"]
    fav_people = [x.get("name") or x.get("id") for x in
                  p["spoken_likes"]["actors"] + p["spoken_likes"]["directors"] if (x.get("name") or x.get("id"))]
    regions, langs = [], []
    for code in p["preferred_directions"]["countries"]:
        if code in REGIONS:
            regions.append(code)
        lang = POOL_OF_REGION.get(code)
        if lang and lang not in langs and lang != "unknown":
            langs.append(lang)
    await d1_run(env,
        "INSERT INTO user_taste(user_id,gender,age,fav_movies,fav_people,experience,generation,"
        "preferred_langs,preferred_regions,ui_lang,updated_at) "
        "VALUES(?,?,?,?,?,?,?,?,?,?,datetime('now')) "
        "ON CONFLICT(user_id) DO UPDATE SET gender=excluded.gender, age=excluded.age, "
        "fav_movies=excluded.fav_movies, fav_people=excluded.fav_people, "
        "generation=excluded.generation, preferred_langs=excluded.preferred_langs, "
        "preferred_regions=excluded.preferred_regions, updated_at=datetime('now')",
        (uid, gender, age, json.dumps(fav_movies), json.dumps(fav_people, ensure_ascii=False),
         "casual", gen, json.dumps(langs), json.dumps(regions), ""))
    # v1.22：口味变化 → 物化推荐库失效，下次推荐重建
    try:
        await invalidate_user_reco_lib(env, uid)
    except Exception:
        pass


async def save_taste_profile(env, b):
    token = str((b or {}).get("token") or "")
    r = await session_user(env, token)
    if not r:
        return J({"error": "会话无效，请重新登录"}, 401)
    uid = r["id"]
    p = _clean_taste_profile(b)
    if not p["demographics"]["age_band"]:
        return J({"error": "请先选择年龄分段"}, 400)
    # 2026-12-09：电影/演员/导演三类全部选填，全部跳过也允许保存。
    await ensure_taste_profile_table(env)
    await d1_run(env,
        "INSERT INTO user_taste_profile(user_id,profile_version,data,updated_at) "
        "VALUES(?,?,?,datetime('now')) ON CONFLICT(user_id) DO UPDATE SET "
        "profile_version=excluded.profile_version, data=excluded.data, "
        "updated_at=datetime('now')",
        (uid, p["profile_version"], json.dumps(p, ensure_ascii=False)))
    # L1 显式标记（liu 8223950217）：口述最爱 spoken_likes 与四向「超爱」同级落 favorite；
    # 猜片四态 like/favorite/dislike/neutral，unknown（BACK/跳过）不写 mark。
    # 偏好与看过分开全 APP 统一：mark.state 只存四态偏好，user_watched 只存看过布尔，
    # 测试页「看过吗？」与详情页共用同一张表，未作答/跳过不写。
    # 大量片名时一次批量写入，避免逐条 D1 往返拖慢/超出 Worker 限额。
    # 2.48-12：输入步骤同时支持电影与电视剧；剧集按 -tmdb_id 写入 mark（负 id 与电影隔离），
    # 与详情页「喜欢」及库页「喜欢的电视剧」同源；spoken_likes.series 仍保留正 TMDB tv id 进画像。
    l1 = [(int(mid), "favorite", "taste_v1_1") for mid in p["spoken_likes"]["movies"]]
    l1 += [(-abs(int(sid)), "favorite", "taste_v1_1_series") for sid in p["spoken_likes"]["series"]]
    state_map = {"like": "want_watch", "favorite": "favorite", "dislike": "not_watch", "neutral": "neutral"}
    for fb in p["guess_feedback"]:
        state = state_map.get(fb["signal"])
        if state:
            l1.append((int(fb["movie_id"]), state, "taste_v1_1_guess"))
    if l1:
        sql = ("INSERT INTO mark(user_id,movie_id,state,scene,created_at) VALUES "
               + ",".join("(?,?,?,?,datetime('now'))" for _ in l1)
               + " ON CONFLICT(user_id,movie_id) DO UPDATE SET "
                 "state=excluded.state, scene=excluded.scene, created_at=datetime('now')")
        args = []
        for mid, state, scene in l1:
            args.extend((uid, mid, state, scene))
        await d1_run(env, sql, tuple(args))
    ws_true = sorted({int(fb["movie_id"]) for fb in p["guess_feedback"] if fb["watched"] is True})
    ws_false = sorted({int(fb["movie_id"]) for fb in p["guess_feedback"] if fb["watched"] is False})
    if ws_true or ws_false:
        await ensure_watched_table(env)
    if ws_true:
        await d1_run(env,
                     "INSERT OR IGNORE INTO user_watched(user_id,movie_id,created_at) VALUES "
                     + ",".join("(?,?,datetime('now'))" for _ in ws_true),
                     tuple(v for mid in ws_true for v in (uid, mid)))
    if ws_false:
        await d1_run(env,
                     "DELETE FROM user_watched WHERE user_id=? AND movie_id IN ("
                     + ",".join("?" for _ in ws_false) + ")",
                     (uid, *ws_false))
    await _sync_user_taste_from_profile(env, uid, p)
    await d1_run(env, "UPDATE app_user SET calibrated=1 WHERE id=?", (uid,))
    # v1.22：口味测试提交 → 物化推荐库失效，下次推荐按新画像重建
    try:
        await invalidate_user_reco_lib(env, uid)
    except Exception:
        pass
    return J({"ok": True, "profile": p, "calibrated": 1})


async def get_taste_profile(env, b):
    token = str((b or {}).get("token") or "")
    r = await session_user(env, token)
    if not r:
        return J({"error": "会话无效，请重新登录"}, 401)
    await ensure_taste_profile_table(env)
    rows = await d1_all(env, "SELECT data,updated_at FROM user_taste_profile WHERE user_id=?", (r["id"],))
    if not rows:
        return J({"profile": None, "updated_at": ""})
    try:
        data = json.loads(rows[0].get("data") or "null")
    except Exception:
        data = None
    # 2.62-8：库页「喜欢的明星/导演」带头像；存量条目用 people_avatar 实时解析，无则空串
    try:
        if isinstance(data, dict):
            _av, _avn = await _people_avatar_maps(env)
            data = _fill_profile_photos(data, _av, _avn)
    except Exception:
        pass
    return J({"profile": data, "updated_at": rows[0].get("updated_at") or ""})


# ------------------------------------------------------------------ 演职员喜欢（v0.8.4）
async def seed_talents_list(env):
    """种子库精简名单：名字 -> {role, level}。只回名字/角色/等级，约 30KB，供详情演职员判断是否显示心形。
    v0.8.9：把每个 talent 的 aliases（详情页 people.json 译名与种子库标准名不一致，
    如「阿诺德·施瓦辛格」vs「阿诺·施瓦辛格」）也展开为可查询键，值带 c=标准名，
    前端点心时用 c 归一上报，保证偏好库与推荐图谱用同一标准名。"""
    doc = await kv_json(env, "seed_talents")
    talents = doc.get("talents") or {}
    out = {}
    for name, v in talents.items():
        rec = {"r": v.get("role"), "l": v.get("level")}
        out[name] = rec
        for alias in (v.get("aliases") or []):
            a = str(alias).strip()
            if a and a not in out:
                out[a] = {"r": v.get("role"), "l": v.get("level"), "c": name}
    return J({"total": len(out), "talents": out,
              "version": doc.get("meta", {}).get("version", "")})


async def taste_like_person(env, b):
    """详情演职员「喜欢就点心」：写显式偏好档案(user_taste_profile)的 actors/directors，
    并即时派生 user_taste(L3)，与偏好测试「说出口的喜欢」同源。取消喜欢则移除。
    影人以名字为标识（详情接口只回名字，无人物 id），拒绝空名与超长文本。"""
    token = str((b or {}).get("token") or "")
    r = await session_user(env, token)
    if not r:
        return J({"error": "请先登录后再评价影人"}, 401)
    name = str((b or {}).get("name") or "").strip()[:80]
    role = str((b or {}).get("role") or "actor")
    action = str((b or {}).get("action") or "like")
    if not name:
        return J({"error": "缺少影人姓名"}, 400)
    if role not in ("actor", "director"):
        role = "actor"
    like = (action == "like")
    # 2.62-8：前端点心时上报 crew 的 photo，持久化到 spoken_likes 条目（无则空串，不伪造）
    photo_raw = str((b or {}).get("photo") or "").strip()[:300]
    photo = photo_raw if photo_raw.startswith(("http://", "https://")) else ""
    uid = r["id"]

    await ensure_taste_profile_table(env)
    rows = await d1_all(env, "SELECT data FROM user_taste_profile WHERE user_id=?", (uid,))
    p = None
    if rows:
        try:
            p = json.loads(rows[0].get("data") or "null")
        except Exception:
            p = None
    if not isinstance(p, dict):
        # 未做过偏好测试的用户：仅带影人喜欢的极小档案；demographics 留空不伪造。
        p = {"profile_version": "taste_v1_1",
             "demographics": {"age_band": "", "gender": "undisclosed"},
             "spoken_likes": {"movies": [], "series": [], "actors": [], "directors": []},
             "preferred_directions": {"genres": [], "countries": []},
             "guess_feedback": [], "excluded_ids": [], "session_meta": {}}
    spoken = p.setdefault("spoken_likes", {})
    key = "actors" if role == "actor" else "directors"
    arr = spoken.setdefault(key, [])
    if not isinstance(arr, list):
        arr = []
    arr = [x for x in arr if isinstance(x, dict) and str(x.get("name") or x.get("id") or "") != name]
    if like:
        arr.append({"id": name, "name": name, "coverage": None, "photo": photo})
    spoken[key] = arr[:100]
    p["spoken_likes"] = spoken

    await d1_run(env,
        "INSERT INTO user_taste_profile(user_id,profile_version,data,updated_at) "
        "VALUES(?,?,?,datetime('now')) ON CONFLICT(user_id) DO UPDATE SET "
        "profile_version=excluded.profile_version, data=excluded.data, "
        "updated_at=datetime('now')",
        (uid, "taste_v1_1", json.dumps(p, ensure_ascii=False)))
    await _sync_user_taste_from_profile(env, uid, p)
    return J({"ok": True, "name": name, "role": role, "liked": like,
              "count": len(spoken[key]), "total_people": len(spoken.get("actors", [])) + len(spoken.get("directors", []))})


async def cold_options(env, lang="zh"):
    code = LANG_KEY.get(lang or "zh", "zh")
    await i18n_dict(env)
    cold = await kv_json(env, snap("coldstart", lang))
    movies = []
    for c in cold[:36]:
        movies.append({"id": c["id"], "title": c.get("title"),
                       "year": c.get("year"), "poster": poster_url(c.get("poster"))})
    people = await kv_json(env, "people")
    top = sorted(people.items(), key=lambda kv: -len(kv[1].get("m") or []))[:18]
    return J({"movies": movies,
              "people": [{"name": name, "role": tr_label(rec.get("r"), code, "dimensions") or rec.get("r"),
                          "n": len(rec.get("m") or [])} for name, rec in top]})


async def profile(env, uid):
    await ensure_user_extra(env)
    r = await d1_all(env,
        "SELECT username,email,phone,calibrated,created_at,nickname,avatar,analytics_opt FROM app_user WHERE id=?", (uid,))
    if not r:
        return J({"error": "用户不存在"}, 404)
    out = dict(r[0])
    out["calibrated"] = int(out.get("calibrated") or 0)
    out["analytics_opt"] = 1 if out.get("analytics_opt") is None else int(out.get("analytics_opt") or 0)
    out["nickname"] = out.get("nickname") or ""
    out["avatar"] = out.get("avatar") or "0"
    out["marks"] = len(await marks_of(env, uid))
    taste = await taste_of(env, uid)
    out.update({"gender": taste.get("gender", ""), "age": taste.get("age", 0),
                "fav_movies": taste.get("fav_movies", []), "fav_people": taste.get("fav_people", []),
                "experience": taste.get("experience", "casual"),
                "generation": taste.get("generation", ""),
                "preferred_langs": taste.get("preferred_langs", []),
                "preferred_regions": taste.get("preferred_regions", []),
                "ui_lang": taste.get("ui_lang", "")})
    return J(out)


async def update_profile(env, b):
    """修改账号资料：昵称 / 头像 / 邮箱 / 手机号 / 匿名行为分析开关。
       身份通过 token 校验，不接受前端传入 uid。"""
    token = str(b.get("token") or "")
    r = await session_user(env, token)
    if not r:
        return J({"error": "会话无效，请重新登录"}, 401)
    await ensure_user_extra(env)
    uid = r["id"]
    email = str(b.get("email") or "").strip()[:120]
    phone = str(b.get("phone") or "").strip()[:30]
    fields, args = [], []
    if "nickname" in b:
        fields.append("nickname=?")
        args.append(str(b.get("nickname") or "").strip()[:40])
    if "avatar" in b:
        av = str(b.get("avatar") or "0")
        fields.append("avatar=?")
        # v1.52：内置 QQ 风格卡通头像 12 枚（编号 0-11，男 0-5 / 女 6-11）。
        args.append(av if av in tuple(str(i) for i in range(12)) else "0")
    if "analytics_opt" in b:
        fields.append("analytics_opt=?")
        args.append(1 if b.get("analytics_opt") else 0)
    if email:
        dup = await d1_all(env, "SELECT id FROM app_user WHERE email=? AND id<>? LIMIT 1", (email, uid))
        if dup:
            return J({"error": "邮箱已被其他账号使用"}, 409)
        fields.append("email=?")
        args.append(email)
    if phone:
        dup = await d1_all(env, "SELECT id FROM app_user WHERE phone=? AND id<>? LIMIT 1", (phone, uid))
        if dup:
            return J({"error": "手机号已被其他账号使用"}, 409)
        fields.append("phone=?")
        args.append(phone)
    if fields:
        await d1_run(env, "UPDATE app_user SET " + ",".join(fields) + " WHERE id=?", tuple(args + [uid]))
    return J({"ok": True, "email": email, "phone": phone, "username": r["username"]})


async def change_password(env, b):
    """修改密码：需旧密码正确；仅注册账号（有 password_hash）可改。"""
    token = str(b.get("token") or "")
    r = await session_user(env, token)
    if not r:
        return J({"error": "会话无效，请重新登录"}, 401)
    old = str(b.get("old_password") or "")
    new = str(b.get("new_password") or "")
    row = await d1_all(env, "SELECT password_hash FROM app_user WHERE id=?", (r["id"],))
    stored = row[0].get("password_hash") if row else ""
    if not stored:
        return J({"error": "当前账号未设置密码，无法修改"}, 400)
    if not pw_verify(old, stored):
        return J({"error": "旧密码不正确"}, 403)
    if not valid_password(new):
        return J({"error": "新密码需 6-12 位，仅限英文字母和数字（大小写均可）"}, 400)
    await d1_run(env, "UPDATE app_user SET password_hash=? WHERE id=?", (pw_encode(new), r["id"]))
    return J({"ok": True})


# ------------------------------------------------------------------ 找回密码（v1.52 预留发信）
_PWRESET_TTL = 600  # 临时码有效期 10 分钟


async def _mail_enabled(env):
    """是否配置了发信通道。邮件 API key 放 KV（隐私态），未配置则降级为内测直显。"""
    try:
        return bool(await env.KV.get("mail_api_key", "text"))
    except Exception:
        return False


async def _send_temp_password(env, email, code):
    """发信钩子：配置了 Resend key 就真发；否则返回 False 由调用方降级内测直显。
       Cloudflare Worker 用 fetch 调 Resend HTTP API，无需第三方 Python 依赖。
       v1.0 重置密码：文案由"临时登录密码"改为"重置密码验证码"。"""
    key = ""
    try:
        key = await env.KV.get("mail_api_key", "text") or ""
    except Exception:
        pass
    if not key:
        return False
    try:
        frm = await env.KV.get("mail_from", "text") or "品味 <no-reply@truegrid.cc.cd>"
        resp = await fetch("https://api.resend.com/emails", {
            "method": "POST",
            "headers": {"Authorization": "Bearer " + key, "Content-Type": "application/json"},
            "body": json.dumps({
                "from": frm,
                "to": [email],
                "subject": "品味 · 重置密码验证码",
                "html": "<p>你正在重置品味账号密码，验证码是：</p>"
                        "<h2 style='letter-spacing:4px'>" + code + "</h2>"
                        "<p>10 分钟内有效，用后即失效。若非本人操作请忽略。</p>",
            }),
        })
        # key 无效 / 域名未验证 / 额度用尽时 Resend 返回非 2xx，必须判为失败，
        # 让调用方回传 dev_code 降级，避免联调时 delivered=true 却不发信而卡死。
        try:
            ok = getattr(resp, "ok", None)
            if ok is not None:
                return bool(ok)
            return 200 <= int(getattr(resp, "status", 0)) < 300
        except Exception:
            return False
    except Exception:
        return False


async def password_reset_request(env, b, ua=""):
    """输入邮箱 → 生成6位临时码存 KV → 发信。
       防枚举：无论邮箱是否存在都返回 ok；未配置发信时降级返回 dev_code 供内测。"""
    email = str(b.get("email") or "").strip().lower()[:120]
    if "@" not in email:
        return J({"error": "请输入有效的邮箱地址"}, 400)
    # 防刷：同一邮箱 60 秒内只能请求一次
    rk = "pwreset:ratelimit:" + email
    try:
        if await env.KV.get(rk, "text"):
            return J({"error": "请求过于频繁，请稍后再试"}, 429)
    except Exception:
        pass
    rows = await d1_all(env, "SELECT id FROM app_user WHERE email=? COLLATE NOCASE LIMIT 1", (email,))
    if rows:
        uid = rows[0]["id"]
        code = "%06d" % (int.from_bytes(uuid.uuid4().bytes[:4], "big") % 1000000)
        try:
            await env.KV.put("pwdreset:" + email,
                             json.dumps({"uid": uid, "hash": pw_encode(code), "tries": 0}),
                             expirationTtl=_PWRESET_TTL)
        except Exception:
            pass
        delivered = await _send_temp_password(env, email, code)
    else:
        delivered, code = False, None  # 邮箱不存在：不建 KV，但仍走 ok 响应防枚举
    try:
        await env.KV.put(rk, "1", expirationTtl=60)
    except Exception:
        pass
    out = {"ok": True, "delivered": delivered}
    # v1.11 安全加固（APP-046）：dev_code 只在【未配置 Resend key 的纯内测态】回传。
    # 判据必须是"是否配了 key"而不是"delivered 是否为 false"——否则生产环境
    # 一旦配了 key 但 Resend 故障/限流/域名未验证（delivered=false），就会把明文码
    # 回传给请求者，任何人填受害者邮箱即可重置其账号（绕过邮箱所有权证明）。
    # 生产态（已配 key）无论发信成败都绝不回传 dev_code，彻底堵死该漏洞。
    mail_key_set = False
    try:
        mail_key_set = bool(str(await env.KV.get("mail_api_key", "text") or "").strip())
    except Exception:
        pass
    if not mail_key_set and code:
        out["dev_code"] = code
    return J(out)


# ------------------------------------------------------------------ 密保问题找回（v1.72）
async def _security_user(env, name):
    """按用户名查密保字段；兼容用户名即邮箱。返回 (uid, security_q, security_a) 或 None。"""
    rows = await d1_all(env,
        "SELECT id,security_q,security_a FROM app_user WHERE username=? COLLATE NOCASE LIMIT 1", (name,))
    if not rows and "@" in name:
        rows = await d1_all(env,
            "SELECT id,security_q,security_a FROM app_user WHERE email=? COLLATE NOCASE LIMIT 1", (name,))
    return rows[0] if rows else None


async def security_question(env, b, ua=""):
    """第一步：输入用户名，返回该账号设置的密保问题文本（按 lang）。
       防枚举：账号不存在或未设密保时，返回一个固定问题（pet），不暴露账号是否存在。"""
    name = str(b.get("username") or "").strip()[:64]
    lang = str(b.get("lang") or "zh")
    if not name:
        return J({"error": "请输入用户名"}, 400)
    await ensure_user_extra(env)
    u = await _security_user(env, name)
    qkey = (u.get("security_q") if u else "") or "pet"
    if qkey not in _SECURITY_QUESTIONS:
        qkey = "pet"
    q = _SECURITY_QUESTIONS[qkey]
    text = q.get(lang) or q["zh"]
    # 未设密保的账号即便猜中固定问题也过不了 verify（hash 为空），安全。
    return J({"ok": True, "qkey": qkey, "question": text})


async def security_verify(env, b, ua=""):
    """第二步：校验密保答案，对则生成6位码存 KV 并回传 dev_code（内测态）。
       防刷：同用户名 60s 一次、答案试错 5 次；账号无密保一律失败。"""
    name = str(b.get("username") or "").strip()[:64]
    answer = str(b.get("answer") or "").strip()[:40]
    if not name or not answer:
        return J({"error": "请填写用户名和密保答案"}, 400)
    # 防刷：60s  cooldown
    rk = "secverify:ratelimit:" + name.lower()
    try:
        if await env.KV.get(rk, "text"):
            return J({"error": "请求过于频繁，请稍后再试"}, 429)
    except Exception:
        pass
    await ensure_user_extra(env)
    u = await _security_user(env, name)
    stored = (u.get("security_a") if u else "") or ""
    if not stored or not pw_verify(answer, stored):
        return J({"error": "密保答案不正确"}, 403)
    ck = "pwdreset:sec:" + name.lower()
    # 试错上限
    raw = None
    try:
        raw = await env.KV.get(ck, "text")
    except Exception:
        pass
    if raw:
        try:
            rec = json.loads(raw)
            if int(rec.get("tries") or 0) >= 5:
                return J({"error": "尝试次数过多，请稍后再试"}, 429)
        except Exception:
            rec = {}
    code = "%06d" % (int.from_bytes(uuid.uuid4().bytes[:4], "big") % 1000000)
    try:
        await env.KV.put(ck, json.dumps({"uid": u["id"], "hash": pw_encode(code), "tries": 0}),
                         expirationTtl=_PWRESET_TTL)
        await env.KV.put(rk, "1", expirationTtl=60)
    except Exception:
        pass
    # 与邮箱路径一致：dev_code 只在未配 key 的内测态回传（生产态走真邮件，本场景未启用）。
    mail_key_set = False
    try:
        mail_key_set = bool(str(await env.KV.get("mail_api_key", "text") or "").strip())
    except Exception:
        pass
    out = {"ok": True, "delivered": False}
    if not mail_key_set:
        out["dev_code"] = code
    return J(out)


async def password_reset_login(env, b, ua=""):
    """用邮箱 + 6位临时码登录（找回密码入口）。校验 KV、用后即删，成功后发会话。"""
    email = str(b.get("email") or "").strip().lower()[:120]
    code = str(b.get("code") or "").strip()
    if "@" not in email or len(code) != 6:
        return J({"error": "邮箱或临时密码不正确"}, 400)
    ck = "pwdreset:" + email
    raw = None
    try:
        raw = await env.KV.get(ck, "text")
    except Exception:
        pass
    if not raw:
        return J({"error": "临时密码已过期，请重新获取"}, 410)
    try:
        rec = json.loads(raw)
    except Exception:
        return J({"error": "临时密码无效，请重新获取"}, 410)
    if int(rec.get("tries") or 0) >= 5:
        try:
            await env.KV.delete(ck)
        except Exception:
            pass
        return J({"error": "尝试次数过多，请重新获取"}, 429)
    if not pw_verify(code, rec.get("hash") or ""):
        rec["tries"] = int(rec.get("tries") or 0) + 1
        try:
            await env.KV.put(ck, json.dumps(rec), expirationTtl=_PWRESET_TTL)
        except Exception:
            pass
        return J({"error": "临时密码不正确"}, 403)
    uid = rec.get("uid")
    rows = await d1_all(env,
        "SELECT id,auto_id,username,password_hash,email,phone,calibrated FROM app_user WHERE id=?", (uid,))
    if not rows:
        return J({"error": "账号不存在"}, 404)
    try:
        await env.KV.delete(ck)
    except Exception:
        pass
    token = await new_session(env, uid, await _device_label(ua))
    merged = await _merge_anon_events(env, uid, b.get("anon_id"))
    return J({**auth_payload(rows[0]), "token": token, "merged_events": merged, "via_reset": True})


async def password_reset_set_password(env, b, ua=""):
    """用邮箱 + 6位验证码 + 新密码，重置密码并自动登录。
       校验逻辑复用 pwdreset: KV（与 password_reset_login 同款：试错上限/TTL/用后即删），
       校验通过后更新 password_hash 再发会话。前端 openPasswordReset 第3步调用。"""
    email = str(b.get("email") or "").strip().lower()[:120]
    code = str(b.get("code") or "").strip()
    new_pw = str(b.get("new_password") or "")
    # v1.72 密保路径：by=security 时用 username 定位 KV（pwdreset:sec:{name}），不走邮箱。
    by_security = str(b.get("by") or "") == "security"
    name = str(b.get("username") or "").strip().lower()[:64]
    if by_security:
        if not name or len(code) != 6:
            return J({"error": "用户名或验证码不正确"}, 400)
        ck = "pwdreset:sec:" + name
    else:
        if "@" not in email or len(code) != 6:
            return J({"error": "邮箱或验证码不正确"}, 400)
        ck = "pwdreset:" + email
    # 新密码校验：与注册/改密码口径一致（6-12 位字母数字）
    if not valid_password(new_pw):
        return J({"error": "新密码需 6-12 位，仅限英文字母和数字（大小写均可）"}, 400)

    raw = None
    try:
        raw = await env.KV.get(ck, "text")
    except Exception:
        pass
    if not raw:
        return J({"error": "验证码已过期，请重新获取"}, 410)
    try:
        rec = json.loads(raw)
    except Exception:
        return J({"error": "验证码无效，请重新获取"}, 410)
    if int(rec.get("tries") or 0) >= 5:
        try:
            await env.KV.delete(ck)
        except Exception:
            pass
        return J({"error": "尝试次数过多，请重新获取"}, 429)
    if not pw_verify(code, rec.get("hash") or ""):
        rec["tries"] = int(rec.get("tries") or 0) + 1
        try:
            await env.KV.put(ck, json.dumps(rec), expirationTtl=_PWRESET_TTL)
        except Exception:
            pass
        return J({"error": "验证码不正确"}, 403)

    uid = rec.get("uid")
    rows = await d1_all(env,
        "SELECT id,auto_id,username,password_hash,email,phone,calibrated FROM app_user WHERE id=?", (uid,))
    if not rows:
        return J({"error": "账号不存在"}, 404)
    # 校验全部通过：用后即删验证码（防重放）
    try:
        await env.KV.delete(ck)
    except Exception:
        pass
    # 核心：把 password_hash 更新为新密码（pw_encode 小写归一化，与注册/改密码口径一致）
    await d1_run(env, "UPDATE app_user SET password_hash=? WHERE id=?", (pw_encode(new_pw), uid))
    # 改密后其它设备会话策略：默认保留（与现有 change_password 口径一致）。
    # 待 liu 回执若要求"改密即全设备下线"，取消下一行注释即可。
    # await d1_run(env, "DELETE FROM session WHERE user_id=?", (uid,))
    token = await new_session(env, uid, await _device_label(ua))
    merged = await _merge_anon_events(env, uid, b.get("anon_id"))
    return J({**auth_payload(rows[0]), "token": token, "merged_events": merged, "via_reset": True})


async def get_marks(env, uid):
    ms = await marks_of(env, uid)
    return J([{"movie_id": k, "state": v["state"], "scene": v.get("scene")} for k, v in ms.items()])


async def user_list(env, uid, kind, limit, offset=0, lang="zh"):
    # 前端传 kind=want / kind=hist；兼容旧的 watchlist
    want = "watched" if kind in ("hist", "watched", "history") else "want_watch"
    rows = await d1_all(env, "SELECT movie_id FROM mark WHERE user_id=? AND state=?", (uid, want))
    ids = [int(r["movie_id"]) for r in rows]
    _, meta, _, _, by_id = await light_ctx(env, lang)
    dn = domain_names(meta)
    return J({"items": [brief(by_id[i], dn, lang)
                        for i in ids[offset:offset + limit] if i in by_id],
              "total": len(ids), "has_more": offset + limit < len(ids)})


# ------------------------------------------------------------------ 账号管理（设计书 §3）
_USER_EXTRA_READY = False


async def ensure_user_extra(env):
    """昵称/头像/行为分析开关：已有库增量补列，失败不影响旧功能。"""
    global _USER_EXTRA_READY
    if _USER_EXTRA_READY:
        return
    for col, ddl in (("nickname", "TEXT"), ("avatar", "TEXT"), ("analytics_opt", "INTEGER DEFAULT 1"),
                     ("security_q", "TEXT"), ("security_a", "TEXT")):
        try:
            await d1_run(env, "ALTER TABLE app_user ADD COLUMN %s %s" % (col, ddl))
        except Exception:
            pass  # 列已存在
    _USER_EXTRA_READY = True


async def user_stats(env, b):
    """画像摘要：显式标记数、置信度、Top3 偏好标签。数据不足时置信度低并提示仍在理解。"""
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    await ensure_user_extra(env)
    marks = await marks_of(env, uid)            # state -> 三态显式库
    watched = await watched_of(env, uid)        # 已观看独立表
    explicit = len([m for m in marks.values() if m.get("state")]) + len(watched)
    events = await events_of(env, uid, 400)
    taste = await taste_of(env, uid)
    # 置信度：显式标记为主，行为信号为辅；上限 99，不做满格承诺。
    conf = min(99, int(explicit * 2.2 + len(events) * 0.15))
    # Top3 偏好标签：显式标记作品的体验词典维度（软标签只后台聚合，不回写）。
    soft_dims = {"暴力程度", "节奏", "氛围", "智力参与", "叙事结构", "情感基调"}
    top = []
    try:
        strength = await kv_json(env, "tag_strength")
        ids = set()
        for k, m in marks.items():
            if m.get("state") in ("want_watch", "neutral", "not_watch"):
                ids.add(abs(int(k)))
        ids.update(abs(int(x)) for x in watched)
        agg = {}
        for wid in ids:
            d = strength.get(str(wid)) or {}
            for dim, codes in d.items():
                if dim not in soft_dims or not isinstance(codes, dict):
                    continue
                for code, val in codes.items():
                    agg[code] = agg.get(code, 0) + float(val or 0)
        top = [k for k, _ in sorted(agg.items(), key=lambda kv: -kv[1])[:3] if agg[k] > 0]
    except Exception:
        top = []
    return J({"marks": explicit, "tagged": len(marks), "watched": len(watched),
              "events": len(events), "confidence": conf if explicit >= 6 else 0,
              "learning": explicit < 6, "top_tags": top,
              "preferred_langs": taste.get("preferred_langs", []),
              "preferred_regions": taste.get("preferred_regions", [])})


async def user_export(env, b):
    """导出全部标记记录（CSV）：work_id / title / rating / watched。符合数据知情权。"""
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    marks = await marks_of(env, uid)
    watched = await watched_of(env, uid)
    _, meta, _, _, by_id = await light_ctx(env, "zh", need_index=False, need_tags=False)
    state_rating = {"want_watch": "like", "neutral": "so-so", "not_watch": "dislike"}
    ids = set()
    for k, m in marks.items():
        try:
            ids.add(int(k))
        except Exception:
            pass
    ids.update(watched)
    rows = []
    for wid in sorted(ids, key=lambda x: abs(x)):
        m = marks.get(wid) or marks.get(-wid) or {}
        rating = state_rating.get(m.get("state"), "")
        w = (abs(wid) in watched) or (wid in watched) or m.get("state") == "watched"
        card = by_id.get(abs(wid)) or {}
        title = (card.get("title_cn") or card.get("title") or "").strip()
        rows.append({"work_id": wid, "title": title or ("作品#" + str(abs(wid))),
                     "rating": rating, "watched": "true" if w else "false"})
    return J({"rows": rows, "count": len(rows)})


async def user_clear_data(env, b):
    """高危：清空 L1 显式标记 + L2 行为信号 + L3 画像，重新学习。注册账号需密码二次确认。"""
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    row = await d1_all(env, "SELECT password_hash FROM app_user WHERE id=?", (uid,))
    stored = row[0].get("password_hash") if row else ""
    if stored and not pw_verify(str(b.get("password") or ""), stored):
        return J({"error": "密码不正确"}, 403)
    for sql in ("DELETE FROM mark WHERE user_id=?", "DELETE FROM user_watched WHERE user_id=?",
                "DELETE FROM user_event WHERE user_id=?", "DELETE FROM user_taste WHERE user_id=?",
                "DELETE FROM answer_log WHERE user_id=?", "DELETE FROM user_learned_taste WHERE user_id=?",
                "DELETE FROM rec_feedback WHERE user_id=?", "DELETE FROM rec_ban WHERE user_id=?"):
        try:
            await d1_run(env, sql, (uid,))
        except Exception:
            pass
    # v1.22：清空数据同步清掉物化推荐库
    try:
        await invalidate_user_reco_lib(env, uid)
    except Exception:
        pass
    return J({"ok": True})


async def _device_label(ua):
    ua = str(ua or "")
    if not ua:
        return "浏览器"
    for key, name in (("Edg/", "Edge 浏览器"), ("Chrome/", "Chrome 浏览器"),
                      ("Firefox/", "Firefox 浏览器"), ("Safari/", "Safari 浏览器"),
                      ("Android", "Android 设备"), ("iPhone", "iPhone"), ("iPad", "iPad"),
                      ("TV", "电视浏览器")):
        if key in ua:
            return name
    return "浏览器"


async def user_devices(env, b, ua=""):
    """设备与同步：列出当前有效会话，标注当前设备。"""
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    rows = await d1_all(env,
        "SELECT token,created_at,expires_at,device FROM session "
        "WHERE user_id=? AND expires_at>datetime('now') ORDER BY created_at DESC", (uid,))
    cur = str(b.get("token") or "")
    items = [{"token": r["token"], "device": r.get("device") or await _device_label(ua),
              "created_at": r.get("created_at") or "", "expires_at": r.get("expires_at") or "",
              "current": r["token"] == cur} for r in rows]
    return J({"items": items, "count": len(items)})


async def device_logout(env, b):
    """登出指定设备：删除该会话 token，登录态立刻失效。"""
    token = str(b.get("target") or "")
    if not token:
        return J({"error": "缺少设备标识"}, 400)
    await d1_run(env, "DELETE FROM session WHERE token=?", (token,))
    return J({"ok": True})


async def tv_code(env, b):
    """TV 端登录激活码：6 位，3 分钟有效，绑定当前用户。"""
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    import random, string, time
    alphabet = string.ascii_uppercase + string.digits
    code = "".join(random.choice(alphabet) for _ in range(6))
    await env.KV.put("tvcode:" + code, json.dumps({"uid": uid, "exp": int(time.time()) + 180}),
                     expirationTtl=180)
    return J({"code": code, "expires_in": 180})


async def tv_code_login(env, b):
    """TV 端凭激活码换取会话：一次性、3 分钟内有效。"""
    code = str(b.get("code") or "").strip().upper()[:12]
    if not code:
        return J({"error": "请输入激活码"}, 400)
    try:
        raw = await env.KV.get("tvcode:" + code, "text")
    except Exception:
        raw = None
    if not raw:
        return J({"error": "激活码无效或已过期"}, 400)
    import time
    try:
        rec = json.loads(to_py(raw))
    except Exception:
        rec = {}
    if int(rec.get("exp") or 0) < int(time.time()):
        return J({"error": "激活码已过期"}, 400)
    try:
        await env.KV.delete("tvcode:" + code)
    except Exception:
        pass
    token = await new_session(env, str(rec.get("uid") or ""))
    return J({"token": token})


async def cold_batch(env, uid, limit, lang="zh", taste=None):
    """校准题库抽样：年代随代际、主流/探针配比随阅历、文化圈随界面语言。

    题库是“量角器”，唯一 KPI 是认知率；不参与最终推荐排序（见 home_grid 的 cold_ids 剔除）。
    """
    cold = await kv_json(env, snap("coldstart", lang))
    answered = await marks_of(env, uid)
    taste = taste if taste is not None else await taste_of(env, uid)
    exp = taste.get("experience") or "casual"
    gen = taste.get("generation") or ""
    lo, hi = GENERATION_WINDOW.get(gen, (None, None))

    pool = []
    for c in cold:
        if c["id"] in answered:
            continue
        c = dict(c)
        c["poster"] = poster_url(c.get("poster"))
        pool.append(c)
    # 代际：黄金观影窗口优先，窗口外作品仅降优先级，不删除
    if lo:
        pool.sort(key=lambda c: 0 if (c.get("year") and lo <= c["year"] <= hi) else 1)

    by_dom = {}
    for c in pool:
        by_dom.setdefault(c["domain"], []).append(c)
    for d, arr in list(by_dom.items()):
        main = [x for x in arr if not x.get("probe")]
        probe = [x for x in arr if x.get("probe")]
        if exp == "enthusiast":
            # 发烧友：跳过大众爆款，直接用风格分水岭探针片
            ordered = probe + main
        elif exp == "novice":
            # 小白：锁定近十五年高认知大片，避免晦涩片劝退
            ordered = main + probe
        else:
            # 一般：70% 主流 + 30% 风格探针，按每 10 题交错
            ordered = []
            while main or probe:
                for _ in range(7):
                    if main:
                        ordered.append(main.pop(0))
                for _ in range(3):
                    if probe:
                        ordered.append(probe.pop(0))
        # 代际窗口优先级不能被阅历分层打乱：稳定排序保留组内顺序
        if lo:
            ordered.sort(key=lambda c: 0 if (c.get("year") and lo <= c["year"] <= hi) else 1)
        by_dom[d] = ordered

    # 文化圈微调：界面语言 + 自选语言/地区的题目优先展示（提高认知率）
    dom_by_lang = {"zh": {1, 2}, "hant": {1, 2}, "ja": {3}, "ko": {4}, "en": {5, 6}}
    prefer = set(dom_by_lang.get(LANG_KEY.get(lang, "zh"), set()))
    for r in taste.get("preferred_regions", []):
        prefer |= DOM_OF_REGION.get(r, set())
    for lp in taste.get("preferred_langs", []):
        prefer |= {d for d, p in POOL_OF_DOMAIN.items() if p == lp}
    order = sorted(by_dom, key=lambda d: (0 if d in prefer else 1, -len(by_dom[d])))
    mixed = []
    while any(by_dom.values()) and len(mixed) < limit:
        for d in order:
            if by_dom[d] and len(mixed) < limit:
                mixed.append(by_dom[d].pop(0))
    # 性别仅给前 3 题一个极弱的初始顺序扰动；表态开始后完全由真实权重覆盖
    gender = taste.get("gender") or ""
    if gender and len(mixed) >= 3:
        jitter = sum(ord(ch) for ch in gender) % 3
        if jitter:
            mixed[:3] = mixed[jitter:3] + mixed[:jitter]

    eff = sum(1 for s in answered.values()
              if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    done = sum(1 for s in answered.values() if s.get("scene") == "coldstart")
    return J({"items": mixed, "effective_count": eff, "answered": done, "early_stop": eff >= 10,
              "strategy": {"experience": exp, "generation": gen,
                           "window": [lo, hi] if lo else None,
                           "preferred_domains": sorted(prefer),
                           "probes": sum(1 for x in mixed if x.get("probe"))}})


async def cold_answer(env, body):
    await set_mark(env, body["user_id"], body["movie_id"], body["state"], "coldstart")
    marks = await marks_of(env, body["user_id"])
    eff = sum(1 for s in marks.values()
              if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    return J({"ok": True, "effective_count": eff, "early_stop": eff >= 10})


async def home_grid(env, uid, offset=0, lang="zh", slot=None, limit=None, exclude=None):
    """首页推荐：评分只做准入，排序由 12 维主观标签 + 偏好影人 + 负反馈驱动。

    12 张卡按四槽位分桶混排（4/4/2/2），避免单一分数通排；
    校准题库中的影片一律剔除，避免“刚测过又推同一批”。
    slot/limit/exclude 用于单卡表态后的同槽位即时补位。
    """
    # CPU 优化：home_grid 不读 index（3.5MB，仅筛选/搜索用）；tags 仅在有画像
    # 输入时才需要（游客无标记无自选 → 画像恒空，省 5.15MB 的 json.loads）。
    pools = await kv_json(env, "pools")
    marks = await marks_of(env, uid)
    taste = await taste_of(env, uid)
    need_tags = bool(marks) or bool(taste.get("fav_movies")) or bool(taste.get("fav_people"))
    light, meta, _, tags, by_id = await light_ctx(env, lang, need_index=False, need_tags=need_tags)
    tags = tags or {}
    exp = taste.get("experience") or "casual"

    prof, dom_pos = {}, {}

    def boost_movie(mid, w):
        m = by_id.get(mid)
        if not m:
            return
        d = m["domain"]
        dom_pos[d] = dom_pos.get(d, 0) + max(w, 0)
        prof[(d, "地域", str(d))] = prof.get((d, "地域", str(d)), 0) + 0.6 * w
        for dim, codes in tags.get(str(mid), {}).items():
            for c in codes:
                prof[(d, dim, c)] = prof.get((d, dim, c), 0) + w * DIM_W.get(dim, 0.3)

    if TE is not None:
        # 置信度加权画像：多次同类累积、时间衰减、标签强弱、代表性子集，
        # 避免"一次行为重新定义画像/最近操作覆盖历史兴趣"（2026-12-05 用户反馈）
        fav_people = taste.get("fav_people", [])
        fav_people_movies = []
        if fav_people:
            people = await kv_json(env, "people")
            for name in fav_people:
                rec = people.get(name)
                if not rec:
                    continue
                w = FAV_DIRECTOR_W if rec.get("r") == "导演" else FAV_CAST_W
                for mid in (rec.get("m") or [])[:60]:
                    fav_people_movies.append((mid, w))
        prof = TE.build_profile(
            marks, by_id, tags,
            fav_movies=taste.get("fav_movies", []),
            fav_people_movies=fav_people_movies)
        for mid, rec in marks.items():
            w = STATE_W.get(rec["state"])
            if w and w > 0:
                m = by_id.get(mid)
                if m:
                    d = m["domain"]
                    dom_pos[d] = dom_pos.get(d, 0) + w
    else:
        # 降级路径（原逻辑，仅当 taste_engine 模块缺失时）
        for mid, rec in marks.items():
            w = STATE_W.get(rec["state"])
            if w:
                boost_movie(mid, w)
        for mid in taste.get("fav_movies", []):
            boost_movie(mid, FAV_MOVIE_W)
        fav_people = taste.get("fav_people", [])
        if fav_people:
            people = await kv_json(env, "people")
            for name in fav_people:
                rec = people.get(name)
                if not rec:
                    continue
                w = FAV_DIRECTOR_W if rec.get("r") == "导演" else FAV_CAST_W
                for mid in (rec.get("m") or [])[:60]:
                    boost_movie(mid, w)
    # 性别/年龄不进入推荐打分：只作为冷启动抽题的弱偏置，避免刻板印象锁死推荐

    # 同池相对分位做辅助，主观偏好主导（见 FINAL_W）；绝不跨语区硬比原始分
    w_pref, w_qual, w_pop = FINAL_W.get(exp, FINAL_W["casual"])
    cold_ids = set()
    try:
        cold_ids = {int(x) for x in (await kv_json(env, "cold_ids"))}
    except Exception:
        pass
    exclude_ids = set(exclude or [])
    year_floor = current_year(meta) - 5

    # 界面语言决定基础语区配额；自选语言/地区叠加（最多占 8/12 张，留出跨区探索空间）
    def language_plan():
        plan = {}
        pool, n = LANG_QUOTA.get(lang, ("en_other", 4))
        plan[pool] = plan.get(pool, 0) + n
        for lp in taste.get("preferred_langs", []):
            plan[lp] = plan.get(lp, 0) + 2
        for r in taste.get("preferred_regions", []):
            rp = POOL_OF_REGION.get(r)
            if rp:
                plan[rp] = plan.get(rp, 0) + 1
        total = sum(plan.values())
        if total > 8:
            for k in list(plan):
                plan[k] = max(1, round(plan[k] * 8 / total))
        return plan

    lang_plan = language_plan()
    prefer_regions = set(taste.get("preferred_regions", []))

    def rank_pref(pool):
        bucket = buckets.get(pool, [])
        if not lang_plan and not prefer_regions:
            return bucket
        def bonus(c):
            b = 2 if lang_plan.get(c["pool"], 0) > 0 else 0
            return b + (1 if c["region"] in prefer_regions else 0)
        return [c for _, c in sorted(enumerate(bucket), key=lambda ic: (-bonus(ic[1]), ic[0]))]

    candidates = []
    for d, pool in pools.items():
        di = int(d)
        for p in pool:
            mid = p["id"]
            if mid in marks or mid in cold_ids or mid in exclude_ids:
                continue
            m = by_id.get(mid)
            if not m:
                continue
            aff = prof.get((di, "地域", str(di)), 0.0)
            neg = 0.0
            for dim, codes in p.get("tags", {}).items():
                for c in codes:
                    v = prof.get((di, dim, c), 0)
                    aff += v
                    if v < 0:
                        neg += v
            base = math.tanh(aff / 2.2)
            q = float(p.get("q", p.get("s", 0.5)))
            pp = float(p.get("p", 0.5))
            candidates.append({
                "id": mid, "di": di, "aff": aff, "neg": neg,
                "s": q, "q": q, "p": pp,
                "pool": p.get("pool") or POOL_OF_DOMAIN.get(di, "en_other"),
                "region": p.get("r") or "other",
                "score": w_pref * ((base + 1) / 2) + w_qual * q + w_pop * pp,
                "year": m.get("year") or 0, "vc": m.get("vote_count") or 0,
            })

    def take(pred, key):
        xs = [c for c in candidates if pred(c)]
        xs.sort(key=key)
        return xs

    no_profile = not prof
    # 槽位互斥：近期片 / 老片经典 / 负反馈反转探索 / 其余按主观分排序
    recent = take(lambda c: c["year"] >= year_floor and c["vc"] >= 150,
                  lambda c: -c["score"])
    classics = take(lambda c: c["year"] < year_floor and c["s"] >= 0.5 and c["vc"] >= 150,
                    lambda c: -(c["s"] + 0.5 * c["aff"]))
    if exp == "enthusiast":
        curated = [c for c in classics if c["vc"] < 200000]
        if curated:
            classics = curated
    if not classics:
        classics = take(lambda c: c["s"] >= 0.5, lambda c: -(c["s"] + 0.01 * c["aff"]))
    # 主观挖掘优先锁定亲和度最高的 24 部，其余槽位不得重复占用
    subjective = sorted(candidates,
                        key=lambda c: -(c["aff"] + (0.001 * c["s"] if no_profile else 0)))[:24]
    sub_ids = {c["id"] for c in subjective}
    explore = take(lambda c: c["neg"] < -0.05 and c["s"] >= 0.35,
                   lambda c: -(c["s"] - 0.2 * c["neg"]))
    if not explore:
        # 无负反馈：取主观 Top24 之外的口味边缘高质量片，避免与主观槽位完全重叠而被清空
        explore = [c for c in candidates if c["id"] not in sub_ids and c["s"] >= 0.35]
        explore.sort(key=lambda c: (c["aff"], -c["s"]))
        explore = explore[:24]
    buckets = {"recent": recent, "classics": classics, "explore": explore,
               "subjective": subjective}
    used = set(sub_ids)
    for k in ("explore", "classics", "recent"):
        buckets[k] = [c for c in buckets[k] if c["id"] not in used]
        used.update(c["id"] for c in buckets[k])

    page = max(0, offset // 12)
    if page:
        for k in buckets:
            n = (page * 3) % max(1, len(buckets[k]))
            buckets[k] = buckets[k][n:] + buckets[k][:n]

    dn = domain_names(meta)
    reasons = {
        "recent": "近片佳作 · 与你的口味高匹配",
        "subjective": "不按热度 · 纯按体验标签匹配",
        "classics": "高分经典 · 你还没看过",
        "explore": "跨界探索 · 口味边缘的惊喜",
    }

    def to_item(k, c):
        m = by_id.get(c["id"])
        b = brief(m, dn, lang)
        b["slot"] = SLOT_NAMES[k]
        b["slot_key"] = k
        b["match"] = round(min(max(c["aff"] / 2.2 + 0.5, 0), 1) * 100)
        b["reason"] = reasons[k]
        return b

    if slot:
        pool = rank_pref(slot)
        take_n = max(1, min(int(limit or 1), 12))
        picked = [(slot, c) for c in pool[:take_n]]
        return J({"items": [to_item(k, c) for k, c in picked],
                  "has_more": len(pool) > take_n, "offset": offset + len(picked),
                  "profile_size": len(prof), "slot": slot})

    quota = dict(SLOT_QUOTA)
    if exp == "enthusiast":
        quota.update({"recent": 4, "subjective": 5, "classics": 1, "explore": 2})
    elif exp == "novice":
        quota.update({"recent": 5, "subjective": 3, "classics": 3, "explore": 1})
    order = ["recent", "subjective", "classics", "explore"]
    idx = {k: 0 for k in order}
    remaining_lang = dict(lang_plan)
    picked = []
    # 多样性统计：已选影片的题材/地域/系列（导演-年代代理）计数，用于抑制茧房
    picked_genres = collections.Counter()
    picked_regions = collections.Counter()
    picked_series = collections.Counter()

    def div_penalty(c):
        """多样性惩罚：同题材/同地域/同系列扎堆，以及语区配额已用完，都要罚。
        语区配额上限是英文界面 11/12 欧美问题的关键：本语区目标数用完后，
        鼓励挑其它语区片，而不是让占绝对多数的池继续填充。"""
        pen = 0.0
        # 语区配额下限：本语区目标未达成时奖励，确保界面语言对应语区先满足；
        # 上限：达标后重罚同语区，鼓励跨区探索（避免英文界面 11/12 欧美）。
        if lang_plan:
            rem = remaining_lang.get(c["pool"], 0)
            if rem > 0:
                pen -= 1.5          # 未完成配额：优先选，保证本语区基数
            else:
                pen += 1.3          # 已达标：抑制继续选，腾位给跨区多样性
        gs = c.get("t") or []
        for g in gs[:3]:
            pen += 0.45 * picked_genres.get(g, 0)
        pen += 0.55 * picked_regions.get(c["region"], 0)
        # 系列代理：同语言池 + 同年代，避免清一色同类片
        series = (c["pool"], str(c.get("year") or 0)[:3])
        pen += 0.25 * picked_series.get(series, 0)
        return pen

    def note_picked(c):
        for g in (c.get("t") or [])[:3]:
            picked_genres[g] += 1
        picked_regions[c["region"]] += 1
        picked_series[(c["pool"], str(c.get("year") or 0)[:3])] += 1

    def pick_for_slot(k):
        """在候选窗口内按「配额 + 多样性」综合惩罚选一部。
        - 自选地区/语区配额未满足时 penalty 更低（优先满足）；
        - 配额已用完的语区 penalty 更高（上限约束，鼓励跨区，避免茧房）；
        - 同题材/地域/系列扎堆 penalty 更高。
        窗口固定 12，保证单一强偏好不会刷屏。"""
        bucket = buckets[k]
        if idx[k] >= len(bucket):
            return None
        window_end = min(len(bucket), idx[k] + 12)
        window = list(range(idx[k], window_end))

        def total_penalty(j):
            c = bucket[j]
            pen = div_penalty(c)
            if c["region"] in prefer_regions:
                pen -= 0.8
            return pen

        # 若仍有未满足的语区配额，向前多看最多 40 部找该语区片（够满足 4 张配额），
        # 确保界面语言对应语区的基数真正达成；避免全桶扫描造成 CPU 超限。
        needy = [p for p, n in remaining_lang.items() if n > 0]
        if needy:
            full = [j for j in range(idx[k], min(len(bucket), idx[k] + 40))
                    if bucket[j]["pool"] in needy]
            if full:
                window = full
        # 每个候选只算一次 penalty，避免 min 内重复计算
        scored = [(total_penalty(j), j) for j in window]
        chosen = min(scored)[1]
        c = bucket[chosen]
        idx[k] = chosen + 1
        if remaining_lang.get(c["pool"], 0) > 0:
            remaining_lang[c["pool"]] -= 1
        note_picked(c)
        return c

    progress = True
    while len(picked) < 12 and progress:
        progress = False
        for k in order:
            if quota.get(k, 0) <= 0:
                continue
            c = pick_for_slot(k)
            if c is not None:
                quota[k] -= 1
                picked.append((k, c))
                progress = True
                if len(picked) >= 12:
                    break
    if len(picked) < 12:
        have = {c["id"] for _, c in picked}
        for c in sorted(candidates, key=lambda x: -x["score"]):
            if c["id"] in have:
                continue
            picked.append(("subjective", c))
            have.add(c["id"])
            if len(picked) >= 12:
                break
    return J({"items": [to_item(k, c) for k, c in picked], "profile_size": len(prof),
              "has_more": len(candidates) > 12, "offset": offset + len(picked),
              "experience": exp, "language_plan": lang_plan,
              "language_mix": dict(collections.Counter(c["pool"] for _, c in picked)),
              "buckets": {k: len(v) for k, v in buckets.items()}})


# ------------------------------------------------------------------ 电视剧 / 综艺
# 规格来源：《影视筛选逻辑设计文档 v1.1》
#   · 电视剧 with_type=4（Scripted）；综艺 with_type=3|5（Reality / Talk）
#   · 题材交集最多 2 个、走白名单；剧集不暴露 Drama(18)，综艺不暴露 Reality/Talk
#   · 国别 OR，语言由国别派生（华语区不传语言，避免 HK 粤语代码不稳漏结果）
#   · first_air_date 年代、评分 6–10（下限锁 6.0、步长 0.5）
#   · 票数门槛在构建快照时注入：剧集 30、综艺 10；默认 popularity 排序
WORK_TYPES = ("series", "variety", "anime")
# 展示题材白名单：与 build_works_tv.py 的 SHOW_SERIES / SHOW_VARIETY ID 对齐
# 动画单列频道（与电视剧隔离），沿用剧集展示题材 ID，避免日剧频道混入日漫。
_SERIES_GENRES = {10001, 10002, 10003, 10004, 10005, 10006, 10007, 10008, 10009,
                  10010, 10011, 10012, 10013, 10014, 10015, 10016, 10017, 10018,
                  10019, 10020, 10021, 10022}
WORK_GENRE_WHITELIST = {
    "series": _SERIES_GENRES,
    "anime": _SERIES_GENRES,
    "variety": {20001, 20002, 20003, 20004, 20005, 20006},
}
COUNTRY_LANG = {"CN": "zh", "TW": "zh", "JP": "ja", "KR": "ko",
                "US": "en", "GB": "en", "CA": "en", "AU": "en"}
HUAYU_COUNTRIES = {"CN", "TW", "HK"}

# ---------------------------------------------------------------- 用户意见反馈（测试中）
_FEEDBACK_READY = False


async def ensure_feedback_table(env):
    global _FEEDBACK_READY
    if _FEEDBACK_READY:
        return
    await d1_run(env,
        "CREATE TABLE IF NOT EXISTS user_feedback ("
        "id INTEGER PRIMARY KEY AUTOINCREMENT, user_id TEXT, anon_id TEXT, "
        "content TEXT, page TEXT, created_at TEXT)")
    await d1_run(env,
        "CREATE INDEX IF NOT EXISTS idx_fb_created ON user_feedback(created_at)")
    _FEEDBACK_READY = True


async def submit_feedback(env, b):
    """用户意见反馈：登录用户带 user_id，游客带 anon_id；内容 1..2000 字。错误不影响主流程。"""
    content = str((b or {}).get("content") or "").strip()
    if not content or len(content) > 2000:
        return J({"error": "反馈内容需 1-2000 字"}, 400)
    try:
        uid = str((b or {}).get("user_id") or "").strip()
        anon = str((b or {}).get("anon_id") or "").strip()
        page = str((b or {}).get("page") or "")[:60]
        await ensure_feedback_table(env)
        await d1_run(env,
            "INSERT INTO user_feedback(user_id,anon_id,content,page,created_at) VALUES(?,?,?,?,datetime('now'))",
            (uid, anon, content[:2000], page))
        return J({"ok": True})
    except Exception as e:
        return J({"ok": False, "error": str(e)[:120]}, 500)


async def list_feedback(env, limit=100):
    await ensure_feedback_table(env)
    rows = await d1_all(env,
        "SELECT id,user_id,anon_id,content,page,created_at FROM user_feedback ORDER BY id DESC LIMIT ?",
        (min(int(limit), 500),))
    return J({"items": rows})


async def mine_feedback(env, user_id="", anon_id=""):
    """v1.52：用户查看自己提交过的反馈。按 user_id（登录）或 anon_id（游客）过滤，至多 30 条。"""
    uid = str(user_id or "").strip()
    anon = str(anon_id or "").strip()
    if not uid and not anon:
        return J({"items": []})
    await ensure_feedback_table(env)
    if uid:
        rows = await d1_all(env,
            "SELECT content,page,created_at FROM user_feedback WHERE user_id=? ORDER BY id DESC LIMIT 30", (uid,))
    else:
        rows = await d1_all(env,
            "SELECT content,page,created_at FROM user_feedback WHERE anon_id=? ORDER BY id DESC LIMIT 30", (anon,))
    return J({"items": rows})


# ---------------------------------------------------------------- 推荐算法 v2（设计书 v1.0）
_RECFB_READY = False


async def ensure_rec_feedback_table(env):
    global _RECFB_READY
    if _RECFB_READY:
        return
    await d1_run(env,
        "CREATE TABLE IF NOT EXISTS rec_feedback ("
        "user_id TEXT, batch_id TEXT, work_id INTEGER, signal TEXT, "
        "dims TEXT, people TEXT, created_at TEXT, "
        "PRIMARY KEY(user_id,batch_id,work_id))")
    await d1_run(env,
        "CREATE INDEX IF NOT EXISTS idx_recfb_user ON rec_feedback(user_id,created_at)")
    # v1.3 暗反馈：曝光历史（曾经推荐库 + 7天降权/14天移出 + 曝光即降权）
    await d1_run(env,
        "CREATE TABLE IF NOT EXISTS rec_exposure ("
        "user_id TEXT, work_id INTEGER, funnel TEXT, created_at TEXT, "
        "PRIMARY KEY(user_id,work_id))")
    await d1_run(env,
        "CREATE INDEX IF NOT EXISTS idx_recexp_user ON rec_exposure(user_id,created_at)")
    # v1.3 §3.3 不感兴趣雪崩阻断：导演+题材组合拉黑 3 个月
    await d1_run(env,
        "CREATE TABLE IF NOT EXISTS rec_ban ("
        "user_id TEXT, combo TEXT, created_at TEXT, "
        "PRIMARY KEY(user_id,combo))")
    _RECFB_READY = True


# ============================================================ v1.25 反馈学习层（长期化）
# 设计：把用户在推荐流里的 like/dislike 沉淀成「增量偏好权重」，与显式口味档案分离——
#   显式档案（user_taste_profile）只放用户说出口的喜欢，绝不伪造；
#   学习层（user_learned_taste）放从行为推测的偏好，可增可减、长期累积（90 天窗口）。
# like 加分 / dislike 减分：同一信号可先加后减归零（实现「增减调整」）。
# 正向信号并入推荐召回（Signals），点赞的大冒险片题材就此「转正」进常规档。
LEARN_TTL_DAYS = 90       # 学习信号有效窗口（与 rec_ban 3 个月对齐）
LEARN_CLAMP = 6.0         # 单个信号累计分上下限，防单片反复刷爆
LEARN_MIN = 0.5           # 达此绝对值才作为正向偏好/负向规避生效
LEARN_W = {"genre": 1.0, "region": 0.5, "lang": 0.5, "person": 1.2, "tag": 0.3}
_LEARNED_READY = False


async def ensure_learned_taste_table(env):
    global _LEARNED_READY
    if _LEARNED_READY:
        return
    await d1_run(env,
        "CREATE TABLE IF NOT EXISTS user_learned_taste ("
        "user_id TEXT, dim TEXT, val TEXT, score REAL, hits INTEGER, updated_at TEXT, "
        "PRIMARY KEY(user_id,dim,val))")
    await d1_run(env,
        "CREATE INDEX IF NOT EXISTS idx_ult_user ON user_learned_taste(user_id,updated_at)")
    _LEARNED_READY = True


async def learn_from_feedback(env, uid, mid, signal, dims, people, m):
    """一次 like/dislike → 拆成题材/地区/语言/影人/软标签信号，增量写入学习层。
    like +w / dislike -w；同一信号可增可减（先喜欢后不喜欢→归零）。错误静默，绝不影响反馈主流程。"""
    if not uid or signal not in ("like", "dislike"):
        return
    try:
        sign = 1.0 if signal == "like" else -1.0
        sigs = []
        for g in set(m.get("_gs") or []):
            sigs.append(("genre", str(g), LEARN_W["genre"]))
        for c in set(m.get("countries") or []):
            sigs.append(("region", str(c).lower(), LEARN_W["region"]))
        if m.get("region"):
            sigs.append(("region", str(m["region"]).lower(), LEARN_W["region"]))
        for l in set(m.get("lang_tags") or []):
            sigs.append(("lang", str(l).lower(), LEARN_W["lang"]))
        for p in (people or [])[:12]:
            sigs.append(("person", str(p), LEARN_W["person"]))
        for d, vals in (dims or {}).items():
            for v in (vals or []):
                sigs.append(("tag", str(d) + "|" + str(v), LEARN_W["tag"]))
        if not sigs:
            return
        await ensure_learned_taste_table(env)
        for dim, val, w in sigs[:40]:
            delta = sign * w
            await d1_run(env,
                "INSERT INTO user_learned_taste(user_id,dim,val,score,hits,updated_at) "
                "VALUES(?,?,?,?,1,datetime('now')) "
                "ON CONFLICT(user_id,dim,val) DO UPDATE SET "
                "score=MAX(-?,MIN(?,score+excluded.score)), hits=hits+1, "
                "updated_at=datetime('now')",
                (uid, dim, val, delta, LEARN_CLAMP, LEARN_CLAMP))
    except Exception:
        pass


async def learned_taste_of(env, uid):
    """读学习层：按维度分组返回 {genre:{val:score},...}；90 天内、|score|≥LEARN_MIN 才生效。
    正分=正向偏好（并入召回），负分=规避信号（大冒险避开）。"""
    out = {"genre": {}, "region": {}, "lang": {}, "person": {}, "tag": {}}
    if not uid:
        return out
    try:
        await ensure_learned_taste_table(env)
        rows = await d1_all(env,
            "SELECT dim,val,score FROM user_learned_taste "
            f"WHERE user_id=? AND updated_at>=datetime('now','-{int(LEARN_TTL_DAYS)} day')", (uid,))
        for r in rows:
            dim, val = str(r.get("dim") or ""), str(r.get("val") or "")
            sc = float(r.get("score") or 0)
            if dim in out and val and abs(sc) >= LEARN_MIN:
                out[dim][val] = sc
    except Exception:
        pass
    return out


def _learned_digest(learned):
    """学习层摘要（签名用）：稳定排序，任一增减都改变签名→触发推荐库重建。"""
    if not learned:
        return {}
    return {k: sorted((str(x), round(float(y), 2)) for x, y in (v or {}).items() if abs(float(y)) >= LEARN_MIN)
            for k, v in learned.items() if isinstance(v, dict)}


async def rec_exposure_of(env, uid):
    """返回 {work_id: 距今天数}；14 天内的曝光用于降权，全部用于『曾经推荐库』。"""
    if not uid:
        return {}
    try:
        await ensure_rec_feedback_table(env)
        rows = await d1_all(env,
            "SELECT work_id, created_at FROM rec_exposure WHERE user_id=?", (uid,))
        out = {}
        for r in rows:
            try:
                wid = int(r.get("work_id") or 0)
                days = 0
                ca = str(r.get("created_at") or "")
                if ca:
                    import datetime
                    dt = datetime.datetime.fromisoformat(ca.replace("Z", "+00:00").split("+")[0])
                    days = max(0, (datetime.datetime.utcnow() - dt).days)
                out[wid] = days
            except Exception:
                continue
        return out
    except Exception:
        return {}


async def rec_ban_of(env, uid):
    """不感兴趣组合拉黑（3 个月）：返回 [combo]，combo 形如 dir|阿尔·帕西诺 / genre|犯罪。"""
    if not uid:
        return []
    try:
        await ensure_rec_feedback_table(env)
        rows = await d1_all(env,
            "SELECT combo FROM rec_ban WHERE user_id=? AND created_at>=datetime('now','-90 day')", (uid,))
        return [str(r.get("combo") or "") for r in rows if r.get("combo")]
    except Exception:
        return []


async def rec_feedback_of(env, uid, graph=None):
    """反馈闭环：单部软标签降权 + 同一影人连续 3 部不喜欢封杀 + 连续两批无互动破冰。"""
    await ensure_rec_feedback_table(env)
    out = {"tag_penalty": {}, "banned_people": [], "engaged": True}
    if not uid:
        return out
    try:
        rows = await d1_all(env,
            "SELECT work_id,batch_id,signal,dims,people,created_at FROM rec_feedback "
            "WHERE user_id=? AND created_at>=datetime('now','-90 day') "
            "ORDER BY created_at DESC LIMIT 200", (uid,))
    except Exception:
        return out
    dislikes, people_hits = [], collections.Counter()
    batches = []
    for r in rows:
        sig = str(r.get("signal") or "")
        batches.append(str(r.get("batch_id") or ""))
        if sig != "dislike":
            continue
        dislikes.append(r)
        try:
            for name in json.loads(r.get("people") or "[]"):
                people_hits[str(name)] += 1
        except Exception:
            pass
    for r in dislikes:
        try:
            for dim, vals in json.loads(r.get("dims") or "{}").items():
                for v in (vals or []):
                    k = str(dim) + "|" + str(v)
                    out["tag_penalty"][k] = out["tag_penalty"].get(k, 0) + RE.DISLIKE_TAG_W
        except Exception:
            pass
    out["banned_people"] = [name for name, n in people_hits.items()
                            if n >= RE.BAN_AFTER]  # 3 个月内有效由 created_at DESC LIMIT 200 近似约束
    # 最近两批曝光后没有任何 like/dislike/watched 反馈 → 破冰
    recent = [r for r in rows if str(r.get("signal") or "") in ("exposure", "like", "dislike", "watched")]
    if len(recent) >= 2 and all(str(r.get("signal")) == "exposure" for r in recent[:2]):
        out["engaged"] = False
    return out


async def rec_profile_of(env, uid):
    if not uid:
        return {}
    try:
        await ensure_taste_profile_table(env)
        rows = await d1_all(env, "SELECT data FROM user_taste_profile WHERE user_id=?", (uid,))
        if not rows:
            return {}
        return json.loads(rows[0].get("data") or "{}") or {}
    except Exception:
        return {}


async def _rec_fast_page(env, lang, cursor, limit, exclude, like_genres=None, strict=False):
    """v1.3 性能主路径：预计算通用序列（0.7MB），不解析 light/tags/graph 共 22MB。
       like_genres / strict 提供轻量个性化：严格模式只出命中喜欢题材的片，否则命中片前置。"""
    code = LANG_KEY.get(lang or "zh", "zh")
    try:
        rseq = await kv_json(env, "recseq_" + code)
    except Exception:
        return None
    if not rseq:
        return None
    ex = set(int(x) for x in (exclude or []))
    result = RF.next_page_fast(rseq, cursor=cursor, limit=limit, exclude=ex,
                               like_genres=like_genres, strict=strict)
    dn = domain_names(await kv_json(env, "meta"))
    items, bucket_cache = [], {}
    for mid, funnel, arg in result["items"]:
        bkey = "dbucket_" + code + "_" + str(int(mid) % 24)
        if bkey not in bucket_cache:
            bucket_cache[bkey] = await kv_json(env, bkey)
        m = bucket_cache[bkey].get(str(mid))
        if not m:
            continue
        card = brief(m, dn, lang)
        card["funnel"] = funnel
        card["tag"] = ("探险者" if funnel == "L4" else "为你精选" if like_genres else "高分挖掘")
        card["reason"] = arg.get("reason") or ""
        card["reason_kind"] = arg.get("reason_kind") or ""
        items.append(card)
    batch = uuid.uuid4().hex[:12]
    return J({"items": items, "nostalgia": [], "batch": batch,
              "cursor": result["next_cursor"], "next_cursor": result["next_cursor"],
              "has_more": result["meta"].get("has_more", True),
              "meta": result["meta"], "version": "funnel_v13_fast"})


async def recommend_v13(env, uid, lang="zh", cursor=None, limit=10, exclude=None):
    """设计书 v1.3：五级漏斗无限流（性能版）。

    枯竭根因修复：v2 只用 938 部固定池固定顺序取前 N，两三次见底。
    v1.3 改用全库 21290 部预计算序列 + 游标分页 + 暗反馈，永不枯竭。
    性能修复(2026-12-10)：原实时构建漏斗每次解析 22MB 快照、遍历全库，
    Cloudflare Worker CPU 限额下约 40% 请求被边缘杀掉(500/503)。改为读
    0.7MB 预计算序列 O(page) 切片；个性化用 D1 轻量画像（严格模式题材过滤）。
    """
    if RE is None or RF is None:
        return None
    code = LANG_KEY.get(lang or "zh", "zh")
    profile = await rec_profile_of(env, uid) if uid else {}
    prefs = await user_prefs(env, uid)
    ex = set(int(x) for x in (exclude or []))
    if uid and prefs.get("hide_watched"):
        try:
            for w in await watched_of(env, uid):
                ex.add(int(w))
        except Exception:
            pass
    strict = prefs.get("rec_mode") == "strict"
    like_genres = set()
    if uid and profile:
        try:
            sig0 = RE.Signals(profile=profile, taste={}, marks={}, excluded=set(), lang=code)
            like_genres = set(sig0.genres)
        except Exception:
            pass
        try:
            for g in ((profile.get("preferred_directions") or {}).get("genres") or []):
                if isinstance(g, dict) and g.get("cn"):
                    like_genres.add(str(g["cn"]))
        except Exception:
            pass
    fast = await _rec_fast_page(env, lang, cursor, limit, list(ex),
                                like_genres=like_genres, strict=strict)
    if fast is not None:
        # 契约推荐机制（旧库降级）：首屏且登录用户有演员/导演偏好时，按气质平替
        # 前置一批锚定作品。只影响首屏展示，不改游标分页；异常自动降级原结果。
        if uid and not cursor and profile:
            try:
                anchors = await contract_anchor(env, profile, lang, limit=6,
                                                exclude=list(ex), uid=uid)
                if anchors:
                    dn = domain_names(await kv_json(env, "meta"))
                    acards = await _anchor_cards(env, anchors, lang, dn)
                    data = to_py(await fast.json())
                    base = data.get("items") or []
                    aid = {int(c.get("id") or 0) for c in acards}
                    merged = acards + [c for c in base if int(c.get("id") or 0) not in aid]
                    data["items"] = merged[:max(limit, len(acards))]
                    data["contract_anchor"] = True
                    return J(data)
            except Exception:
                pass
        return fast
    return None  # 序列快照缺失时由路由回退 v2


# 地区筛选统一走发现页筛选机制：前端 REGION_MATRIX + expandRegionKeys() 把所选地区
# 展开为后端 11 桶码（华语→cn/hk/tw、美加→us、欧洲→eu、日本→jp、韩国→kr、其它→latam/sea/in/other），
# 逗号串下推；后端拆码后交给共用的 _region_group_match() 判定。推荐电影/推荐剧集/热播三处共用同一算法。
# 前端 REGION_MATRIX 的 key → 后端 11 桶码（与前端 REGION_EXPAND 一致）。
# 正常链路前端用 expandRegionKeys 展开后下推；这里兼容历史链接/直接调用传前端 key 的情况。
_RECO_KEY_EXPAND = {
    "huayu": ["cn", "hk", "tw"], "us": ["us"], "eu": ["eu"],
    "jp": ["jp"], "kr": ["kr"], "other": ["latam", "sea", "in", "other"],
}


def parse_reco_codes(region):
    """region 参数（逗号分隔的后端 11 桶码或前端 key）→ 去重码列表；all/空 → 不过滤。"""
    if not region or region == "all":
        return []
    out = []
    for c in str(region).split(","):
        c = c.strip().lower()
        if not c or c == "all":
            continue
        for code in _RECO_KEY_EXPAND.get(c, [c]):
            if code not in out:
                out.append(code)
    return out


# 前端 LANG_MATRIX 的 key → 后端 14 桶码（与前端 LANG_EXPAND 完全一致）。
# 正常链路前端用 expandLangKeys 展开；这里兼容历史链接/直接调用传前端 key。
_RECO_LANG_KEY_EXPAND = {
    "zh": ["hans", "hant", "yue"], "ja": ["ja"], "ko": ["ko"], "hi": ["hi"],
    "en": ["en"], "fr": ["fr"], "de": ["de"], "es": ["es"], "ru": ["ru"],
    "other": ["th", "it", "other"],
}
# 原语言码 → 14 桶（用于剧集/热播从 langs/lang 派生 lang_tags）。
_ORIG_LANG_TO_BUCKET = {
    "en": "en", "ja": "ja", "jpn": "ja", "ko": "ko", "kor": "ko",
    "fr": "fr", "de": "de", "es": "es", "ru": "ru", "hi": "hi", "th": "th", "it": "it",
    "pt": "other", "tr": "other", "nl": "other", "da": "other", "sv": "other",
}


def parse_reco_langs(lang):
    """lang 参数（逗号分隔的后端 14 桶码或前端 key）→ 去重码列表；all/空 → 不过滤。"""
    if not lang or lang == "all":
        return []
    out = []
    for c in str(lang).split(","):
        c = c.strip().lower()
        if not c or c == "all":
            continue
        for code in _RECO_LANG_KEY_EXPAND.get(c, [c]):
            if code not in out:
                out.append(code)
    return out


def derive_lang_tags(work):
    """从作品的原语言码(langs/lang)＋产地派生 14 桶 lang_tags，供剧集/热播语言筛选。
    与 build_snapshot.lang_tags_of 同口径：华语按产地判简中/繁中/粤语，外语精确映射，其余落其它。
    """
    langs = work.get("langs") or []
    if isinstance(langs, str):
        langs = [langs]
    if not langs and work.get("lang"):
        langs = [work.get("lang")]
    cs = {str(c).strip().upper() for c in (work.get("countries") or work.get("country_names") or [])}
    tags = set()
    for lg in langs:
        l = str(lg).strip().lower()
        if l in ("zh", "cn", "chi", "zho", "hans", "yue", "zh-cn", "zh-hans"):
            if l in ("yue",) or "HK" in cs:
                tags.add("yue")
            if "TW" in cs:
                tags.add("hant")
            if "CN" in cs or not (cs & {"HK", "TW"}):
                tags.add("hans")
        elif l in ("hant", "zh-tw", "zh-hk"):
            tags.add("hant")
        elif l in _ORIG_LANG_TO_BUCKET:
            tags.add(_ORIG_LANG_TO_BUCKET[l])
    # 电影卡片（dbucket 快照）只有 countries/region，没有 langs/lang；用国别派生语言。
    # 华语三地按产地细分（HK→粤语/TW→繁中/CN→简中），外语按 COUNTRY_LANG 精确映射。
    if not tags and cs:
        if cs & HUAYU_COUNTRIES:
            if "HK" in cs:
                tags.add("yue")
            if "TW" in cs:
                tags.add("hant")
            if "CN" in cs:
                tags.add("hans")
        else:
            for c in cs:
                lc = COUNTRY_LANG.get(c)
                if lc:
                    b = _ORIG_LANG_TO_BUCKET.get(lc)
                    if b:
                        tags.add(b)
    if not tags:
        # 欧洲等多语地区无法从国别细分，归入 en（欧洲片以英语为主）；真正无信息才落其它。
        tags.add("en" if str(work.get("region") or "").lower() == "eu" else "other")
    return sorted(tags)


def reco_lang_match(codes, work):
    """语言筛选：与发现页共用 _lang_matrix_match。优先用作品随行 lang_tags，
    否则从 langs/lang＋产地派生。未选语言恒 True。"""
    if not codes:
        return True
    tags = work.get("lang_tags")
    if not tags:
        tags = derive_lang_tags(work)
    return _lang_matrix_match(codes, tags)


# B7 统一 sort 词表：filter_query / filter_works / charts._sort_items / reco_sort 四处同源。
# rating(评分) / hot(热度) / year(新旧) / mix(默认综合)，其余别名一律归一化，杜绝未知值静默落默认。
SORT_ALIASES = {
    "rating": "rating", "score": "rating", "vote_average.desc": "rating",
    "hot": "hot", "popularity.desc": "hot",
    "year": "year", "new": "year", "first_air_date.desc": "year",
}


def canon_sort(sort):
    """把各端 sort 别名归一到 rating / hot / year / mix。"""
    return SORT_ALIASES.get(str(sort or "").lower(), "mix")


def visible_score5(m, lang="zh"):
    """卡片角标可见分（5 分制，与 brief/work_brief 的 score5 同源）。"""
    return unified_score(m, lang)[0]


def reco_sort(items, sort, key_score="score5", key_hot="vote_count"):
    """推荐筛选排序：rating 评分 / hot 热度 / year 新旧；默认保留召回顺序。"""
    s = canon_sort(sort)
    if s == "rating":
        return sorted(items, key=lambda x: float(x.get(key_score) or x.get("vote_avg") or 0), reverse=True)
    if s == "hot":
        return sorted(items, key=lambda x: float(x.get(key_hot) or x.get("vote_count") or 0), reverse=True)
    if s == "year":
        return sorted(items, key=lambda x: int(x.get("year") or 0), reverse=True)
    return items


async def _seed_talents_doc(env):
    """读种子库（KV 缓存）；兼容 {talents:{...}} 与裸 {...}。"""
    try:
        doc = await kv_json(env, "seed_talents")
    except Exception:
        return {}
    if isinstance(doc, dict) and isinstance(doc.get("talents"), dict):
        return doc["talents"]
    return doc if isinstance(doc, dict) else {}


def _match_seed_name(name, seeds):
    """用户填的影人名 → 种子库 key：精确 → 去空格 → 子串包含。"""
    if not name:
        return ""
    n = str(name).strip()
    if n in seeds:
        return n
    ns = re.sub(r"\s+", "", n)
    for k in seeds:
        if re.sub(r"\s+", "", k) == ns:
            return k
    for k in seeds:
        if ns and (ns in re.sub(r"\s+", "", k) or re.sub(r"\s+", "", k) in ns):
            return k
    return ""


async def contract_anchor(env, profile, lang, limit=4, exclude=None, uid=""):
    """契约推荐机制（旧库降级）·新链路：本人作品优先，看过/排除用平替补位。

    链路（按《前端推荐数据契约》机制实现，旧库降级）：
        spoken_likes.actors/directors → seed_talents 命中标准名 →
        ① 先取该影人本人的作品（「因为你喜欢 X」）
        ② 其作品若多已被看过/在 exclude 内，视为「看饱和」，用平替补位：
           统一查契约平替表 _CONTRACT_SUBS（O(1)，已按契约 phase lock/性别隔离/
           双权重 40-60 与 10-30-40-20/anchor 3簇 预计算，含同温层+跨文化配额）。
        → people KV 取作品 → dbucket 取卡片 → 人话文案（标签绝不外显）。
    只影响首屏锚定 limit 部，不改游标分页；异常自动降级原结果。
    v2 向量数据（talent_library_v2_frontend.json）到位后，仅需替换预计算表，本链路不变。

    返回 [(mid, reason, reason_kind)]，reason_kind ∈
        contract_self(本人) / contract_person(同文化平替) / contract_cross(跨文化平替)。
    """
    if (TR is None or CT is None) or not profile:
        return []
    spoken = profile.get("spoken_likes") or {}
    actors, directors = TR.person_signal(spoken)
    if not actors and not directors:
        return []
    try:
        seeds = await _seed_talents_doc(env)
        if not seeds:
            return []
        people = await kv_json(env, "people")
        ex = {int(x) for x in (exclude or [])}
        # 用户已看过：即便 hide_watched 关闭，看过本人作品也应触发平替补位
        if uid:
            try:
                ex |= await watched_of(env, uid)
            except Exception:
                pass

        def works_of(name):
            rec = people.get(name)
            if not rec:
                # people.json 标准名与种子库可能不一致：去空格/子串兜底
                ns = re.sub(r"\s+", "", name)
                for k, v in people.items():
                    if re.sub(r"\s+", "", k) == ns:
                        rec = v
                        break
            return [int(m) for m in (rec.get("m") or [])[:40]
                    if str(m).lstrip("-").isdigit()] if rec else []

        # 用户接受的产地圈（六档，复用发现页 REGION_MATRIX 口径）。
        # 原则：平替的「跨文化」参照系是用户——用户只接受自己表态喜欢的产地。
        # 例如用户喜欢日本+美国 → 藤木直人的中国平替（李雪健/陈道明）不推，只留欧美。
        # 用户没表态任何产地时 scope 为空 → 不过滤（降级保持现状）。
        try:
            culture_scope = CT.user_culture_scope(profile)
        except Exception:
            culture_scope = set()

        out, seen = [], set()

        def add(mid, reason, kind):
            if mid in ex or mid in seen:
                return False
            seen.add(mid)
            out.append((mid, reason, kind))
            return True

        # 演员优先、导演次之
        for name in list(dict.fromkeys(actors + directors))[:6]:
            key = _match_seed_name(name, seeds)
            own = works_of(key) if key else works_of(name)
            # ① 本人作品：先推没看过的
            fresh_own = [m for m in own if m not in ex]
            for mid in fresh_own[:2]:
                add(mid, "因为你喜欢 %s" % name, "contract_self")
            # 看过饱和（本人作品大半已看过/排除）→ 用平替补位
            saturated = len(own) >= 2 and len(fresh_own) <= max(1, len(own) // 4)
            if not saturated and len(out) >= limit:
                break
            if not key:
                continue

            # ② 契约平替表（同温层+跨文化配额已离线预计算，线上纯查表 O(1)）
            #    跨文化不在此处计算——数据清理/离线阶段已把跨文化圈平替写进表里。
            #    未覆盖的新影人不实时算（保持线上零算法），仅跳过平替补位、本人作品照推。
            sims = _CONTRACT_SUBS.get(key) or []
            for row in sims[:6]:
                if len(out) >= limit:
                    break
                sim_name, tier, sc, same, hits = row[0], row[1], row[2], bool(row[3]), row[4]
                # 产地圈硬约束：只推用户接受产地的平替。旧库 same 按 race 算，
                # 会把日籍藤木直人配到中国老戏骨；这里改用产地圈判定，以用户为准。
                if culture_scope:
                    sim_bucket = CT.talent_region_bucket(seeds.get(sim_name))
                    if sim_bucket and sim_bucket not in culture_scope:
                        continue
                reason = CT.humanize(name, sim_name, tier, same, hits)
                rk = "contract_person" if same else "contract_cross"
                for mid in works_of(sim_name)[:12]:
                    if add(mid, reason, rk):
                        break  # 每个平替影人取 1 部代表作，覆盖更多平替
            if len(out) >= limit:
                break
        return out[:limit]
    except Exception:
        return []


async def contract_people_genres(env, profile):
    """契约推荐机制（旧库降级）·剧集侧：把用户喜欢的演员/导演及其平替影人的
    戏路题材并入剧集召回。返回 (题材中文集合, 人话提示)。异常返回 (set(), "")。
    """
    if TR is None or not profile:
        return set(), ""
    actors, directors = TR.person_signal(profile.get("spoken_likes") or {})
    if not actors and not directors:
        return set(), ""
    try:
        seeds = await _seed_talents_doc(env)
        if not seeds:
            return set(), ""
        names = []
        for nm in list(dict.fromkeys(actors + directors))[:6]:
            key = _match_seed_name(nm, seeds)
            if key:
                names.append(key)
        gs = TR.people_genres(names, seeds, sims_per_person=4)
        hint = ""
        if names and gs:
            hint = "你喜欢 {n} 的戏路，这类题材的剧也许对味".format(n=names[0])
        return set(gs), hint
    except Exception:
        return set(), ""


async def _anchor_cards(env, anchors, lang, dn):
    """把 (mid, reason, kind) 转成与快路径一致的电影卡片。"""
    code = LANG_KEY.get(lang or "zh", "zh")
    cards, bucket_cache = [], {}
    for mid, reason, kind in anchors:
        bkey = "dbucket_" + code + "_" + str(int(mid) % 24)
        try:
            if bkey not in bucket_cache:
                bucket_cache[bkey] = await kv_json(env, bkey)
            m = bucket_cache[bkey].get(str(mid))
        except Exception:
            m = None
        if not m:
            continue
        card = brief(m, dn, lang)
        card["funnel"] = "L2"
        # 三种来源给不同短标签，前端可区分「本人 / 同温层平替 / 跨文明平替」
        card["tag"] = ("因为你喜欢" if kind == "contract_self" else
                       "隔洋同气质" if kind == "contract_cross" else "气质平替")
        card["reason"] = reason
        card["reason_kind"] = kind
        cards.append(card)
    return cards


def _batch_skip_ids(pools, batch_seed, by_id=None, page=20):
    """v1.21：把「换一批」的 batch_seed 变成真正的池内翻页偏移。

    取筛选池中按质量序排列的前 (batch_seed×page) 部影片 id 作为本轮排除，
    这样第 N 批跳过前 N 批看过的影片，从池内取出「另一批 20 部子集」。
    超过池容量时按池大小取模循环，保证无限换批永不越界/见底。
    排序口径与 assemble_curated 一致：用 by_id[mid].q（_q），不是 pool item 的 q。
    """
    b = int(batch_seed or 0)
    if b <= 0 or not pools:
        return set()
    def _q_of(mid):
        m = (by_id or {}).get(mid) or {}
        q = float(m.get("q") or 0)
        if q <= 0:  # 兜底：by_id 无 q 时退回 pool item
            for p in pools:
                if int(p.get("id") or 0) == mid:
                    return float(p.get("q") or 0) * 0.65 + float(p.get("p") or 0) * 0.35
        return q
    ids = [int(p.get("id")) for p in pools if p.get("id")]
    ranked = sorted(ids, key=lambda mid: -_q_of(mid))
    n = len(ranked)
    skip = (b * page) % n  # 循环回绕：池被翻完后从头再来，绝不越界
    return set(ranked[:skip])


def _reco_filter_pools(pools, by_id, codes, lcodes):
    """把地区/语言筛选下推到「候选池」层面（v1.21 修过早枯竭）。

    旧实现只在出口 apply_reco_filters 对「算法已产出的 20 部」做二次过滤：
    算法从全库取 top20（多为全球高分片），筛华语只剩 7 部、日语只剩 3 部，
    换一批把这 7 部 exclude 后，新的 top20 里符合条件的还是这几部 → 返回 0，过早见底。

    正确做法：先在候选池里按筛选保留符合条件的大池（几百上千部），
    让题材/影人/导演/平替策略都在这个大池里滚动取 20 部，换批自然能源源不断。
    判定口径与出口筛选完全一致（_region_group_match + reco_lang_match），
    因此出口那层过滤此时是 no-op，不会二次削减。
    """
    if not codes and not lcodes:
        return pools
    out = []
    for p in pools:
        m = by_id.get(int(p.get("id") or 0)) or {}
        if codes and not _region_group_match(codes, m.get("region"), m.get("countries")):
            continue
        if lcodes and not reco_lang_match(lcodes, m):
            continue
        out.append(p)
    return out


async def apply_reco_filters(resp, region="all", sort="", lang="zh", lang_codes=None):
    """对电影推荐结果做地区＋语言筛选 + 排序；不改变推荐逻辑，只在出口过滤。

    地区与发现页共用 _region_group_match，语言共用 _lang_matrix_match（经 reco_lang_match）。
    两维度独立、维度间 AND。前端 REGION_MATRIX/LANG_MATRIX 展开的码串经 parse 拆码后判定。
    电影卡片 brief() 已随行下推 region/countries/lang_tags，直接判定无需加载大快照。
    异常时保留原结果，绝不报错。
    """
    codes = parse_reco_codes(region)
    lc = parse_reco_langs(lang_codes) if lang_codes is not None else []
    if not codes and not lc and (not sort or sort == "curated"):
        return resp
    try:
        data = to_py(await resp.json())
        items = data.get("items") or []
        if not items:
            return resp
        if codes or lc:
            enriched = [it for it in items
                        if (not codes or _region_group_match(codes, it.get("region"), it.get("countries")))
                        and reco_lang_match(lc, it)]
            data["items"] = enriched
        if sort and sort != "curated":
            data["items"] = reco_sort(data["items"], sort)
        data["reco_region"] = region
        data["reco_lang"] = lang_codes or ""
        data["reco_sort"] = sort
        return J(data)
    except Exception:
        return resp


_MOVIE_GENRE_KEY = "movie_genres"


async def _movie_genre_map(env):
    """2.62-14：电影 tmdb_id → 中文题材（KV movie_genres，紧凑表）。
    缺键/坏 JSON 静默返回空表，不阻塞剧集推荐。"""
    if "_movie_genres" in CACHE:
        return CACHE["_movie_genres"]
    try:
        d = await kv_json(env, _MOVIE_GENRE_KEY)
    except Exception:
        d = {}
    if not isinstance(d, dict):
        d = {}
    CACHE["_movie_genres"] = d
    return d


def _positive_movie_ids(profile, marks):
    """口述最爱电影 + 四态正向（favorite/want_watch）电影 id（只取正数=电影命名空间）。"""
    ids = set()
    sp = (profile or {}).get("spoken_likes") or {}
    for x in (sp.get("movies") or []):
        try:
            mid = int(x)
        except (TypeError, ValueError):
            continue
        if mid > 0:
            ids.add(mid)
    for k, rec in (marks or {}).items():
        try:
            mid = int(k)
        except (TypeError, ValueError):
            continue
        if mid > 0 and str((rec or {}).get("state") or "") in ("favorite", "want_watch"):
            ids.add(mid)
    return ids


async def _bridge_genres_from_movies(env, profile, marks=None):
    """2.62-14 跨媒介题材桥接：从喜欢的电影（口述 + 标记正向）提取题材，作剧集软信号。
    返回 (题材中文集合, 命中电影数)。只读不写档案、不伪造显式偏好。"""
    ids = _positive_movie_ids(profile, marks)
    if not ids:
        return set(), 0
    gm = await _movie_genre_map(env)
    out, hits = set(), 0
    for mid in ids:
        g = gm.get(str(mid))
        if not g:
            continue
        hits += 1
        if isinstance(g, str):
            out |= {x.strip() for x in g.split("|") if x.strip()}
        elif isinstance(g, list):
            out |= {str(x).strip() for x in g if str(x).strip()}
    return out, hits


async def recommend_tv(env, uid="", lang="zh", region="all", sort="hot",
                       offset=0, limit=12, exclude=None, lang_codes=""):
    """电视剧个性化推荐（菜单构造 CSV）：基于 works_tv 剧集库 + 用户偏好召回。

    召回信号：①喜欢的电视剧(tmdb_id) 同为锚点，取题材相近的高分剧；
    ②偏好题材(中文名) 命中；③偏好地区；无偏好时按口碑+热度兜底。
    结果统一做五档地区筛选与评分/热度/新旧排序，卡片结构与 work_brief 对齐。
    """
    code = LANG_KEY.get(lang or "zh", "zh")
    d = await works_data(env)
    works = [m for m in (d.get("items") or []) if str(m.get("type") or "") in ("series", "variety")]
    profile = await rec_profile_of(env, uid) if uid else {}
    spoken = (profile.get("spoken_likes") or {})
    like_ids = {int(x) for x in (spoken.get("series") or []) if str(x).isdigit()}
    directions = (profile.get("preferred_directions") or {})
    # 偏好题材：genre_id -> 中文名，先转中文再与剧集 genres_cn 比对（两套 id 体系不同）
    gcn_by_id = {gid: cn for gid, cn in TASTE_GENRES}
    love_cn = {gcn_by_id[x["genre_id"]] for x in (directions.get("genres") or [])
               if x.get("strength") == "love" and x.get("genre_id") in gcn_by_id}
    ok_cn = {gcn_by_id[x["genre_id"]] for x in (directions.get("genres") or [])
             if x.get("strength") == "ok" and x.get("genre_id") in gcn_by_id}
    # 契约推荐机制（旧库降级）：把喜欢的演员/导演及其平替影人的戏路题材并入召回
    contract_cn, contract_hint = await contract_people_genres(env, profile)
    effective_love = love_cn | contract_cn
    # 2.62-14：跨媒介题材桥接（喜欢的电影题材 → 剧集软信号，权重低于显式剧集喜好）
    _mks = {}
    if uid:
        try:
            _mks = await marks_of(env, uid)
        except Exception:
            _mks = {}
    bridge_g, _bridge_n = await _bridge_genres_from_movies(env, profile, _mks)
    like_countries = set(str(x).lower() for x in (directions.get("countries") or []))
    anchors = [m for m in works if int(m.get("id") or 0) in like_ids]
    anchor_genres = set()
    for m in anchors:
        anchor_genres |= set(m.get("genres_cn") or [])
    # v1.45：旧链路降级——如用户点名「喜欢某剧是因为题材」，把该剧题材并入锚点题材。
    # （主链路 curated 已用 expand_like_reasons 完整展开题材+主创，此处保持轻量。）
    works_by_tid = {int(m.get("id") or 0): m for m in works}
    for lr in (profile.get("like_reasons") or []):
        if isinstance(lr, dict) and lr.get("kind") == "tv" and "genre" in (lr.get("reasons") or []):
            _rc = works_by_tid.get(int(lr.get("id") or 0)) or {}
            anchor_genres |= set(_rc.get("genres_cn") or [])

    excluded = {int(x) for x in (exclude or [])}
    scored = []
    for m in works:
        tid = int(m.get("id") or 0)
        if not tid or tid in like_ids or tid in excluded:
            continue
        gset = set(m.get("genres_cn") or [])
        w = 0.0
        reasons = []
        if gset & anchor_genres:
            w += 3.0
            reasons.append("与你喜欢的剧集题材相近")
        elif gset & bridge_g:
            w += 1.0
            reasons.append("根据你喜欢的电影题材推测")
        if gset & effective_love:
            w += 3.0 * len(gset & effective_love)
            if (gset & contract_cn) and not (gset & love_cn):
                reasons.append(contract_hint or "符合你喜欢的影人戏路")
            else:
                reasons.append("符合你偏爱的题材")
        elif gset & ok_cn:
            w += 1.0
        cs = {str(c).lower() for c in (m.get("countries") or [])}
        if like_countries and cs & like_countries:
            w += 2.0
        sc = float(m.get("vote_avg") or 0)
        cnt = float(m.get("vote_count") or 0)
        w += sc / 10.0 + min(cnt, 30000) / 30000.0
        if sc < 6.0:  # 准入门槛，避免低分剧进推荐
            continue
        b = work_brief(m, lang)
        b["tag"] = "剧集推荐"
        b["reason"] = reasons[0] if reasons else ""
        b["_w"] = w
        scored.append((m, b))
    # 先按内部权重召回，再做地区＋语言筛选；筛完按用户选择的排序输出。
    # 地区共用 _region_group_match，语言共用 _lang_matrix_match（经 reco_lang_match），维度间 AND。
    scored.sort(key=lambda t: -t[1]["_w"])
    codes = parse_reco_codes(region)
    lc = parse_reco_langs(lang_codes)
    picked = [b for m, b in scored
              if (not codes or _region_group_match(codes, m.get("region"), m.get("countries")))
              and reco_lang_match(lc, m)]
    total = len(picked)
    if sort and sort != "curated":
        # reco_sort 用卡片里已有字段；work_brief 的 score5/vote_count/year 可直接用
        picked = reco_sort(picked, sort)
    page = picked[offset:offset + limit]
    for b in page:
        b.pop("_w", None)
    return J({"items": page, "total": total, "offset": offset, "limit": limit,
              "region": region, "lang": lang_codes, "sort": sort, "version": "rec_tv_v1"})


async def recommend_v2(env, uid, lang="zh", offset=0, limit=10, exclude=None):
    """按设计书 v1.0 生成一批推荐：A/B/C/D/E 五策略 + 反馈闭环。"""
    if RE is None:
        return J({"error": "推荐算法暂不可用"}, 503)
    code = LANG_KEY.get(lang or "zh", "zh")
    profile = await rec_profile_of(env, uid)
    taste = await taste_of(env, uid)
    marks = await marks_of(env, uid) if uid else {}
    feedback = await rec_feedback_of(env, uid)
    light, meta, _, tags, by_id = await light_ctx(env, lang, need_index=False, need_tags=True)
    graph = await kv_json(env, "rec_graph")
    try:
        seed_talents = (await kv_json(env, "seed_talents")).get("talents") or {}
    except Exception:
        seed_talents = {}
    pools = await kv_json(env, "pools")
    hot = await kv_json(env, "hot")
    hot_ids = {int(x.get("tmdb_id") or 0)
               for x in ((hot.get("groups") or {}).get("movie_hot") or []) if x.get("tmdb_id")}
    ctx = {"by_id": by_id, "graph": graph, "tags": tags or {}, "pools":
           [x for bucket in pools.values() for x in bucket],
           "th": graph.get("th") or {}, "name_idx": {n: i for i, n in enumerate(graph.get("pn") or [])},
           "hot_ids": hot_ids, "seeds": seed_talents}
    prefs = await user_prefs(env, uid)
    sig = RE.Signals(profile=profile, taste=taste, marks=marks, feedback=feedback,
                     excluded=exclude or [], lang=code, year=current_year(meta))
    RE.expand_like_reasons(sig, profile, ctx)
    if prefs["hide_watched"] and uid:
        for w in await watched_of(env, uid):
            sig.excluded.add(int(w))
    if not feedback.get("engaged", True):
        # 连续两批无互动：强制提高 D 的破冰比例（设计书 §4）
        rig = RE.assemble(ctx, sig, adventure_n=3)
    else:
        rig = RE.assemble(ctx, sig)
    if prefs["rec_mode"] == "strict":
        # 严格推荐：只保留与「喜欢的题材或影人」有交集的候选。
        # 题材来自偏好测试的 preferred_directions，影人来自偏好测试与详情页点心。
        liked_names = {str(x.get("name") or "").strip() for x in (sig.people or []) if isinstance(x, dict) and x.get("name")}
        try:
            fav_people = json.loads((taste or {}).get("fav_people") or "[]")
            for x in fav_people:
                nm = (x.get("name") if isinstance(x, dict) else x)
                if nm:
                    liked_names.add(str(nm).strip())
        except Exception:
            pass
        try:
            extra = await d1_all(env, "SELECT name FROM person_like WHERE user_id=?", (uid,))
            for r in extra:
                if r.get("name"):
                    liked_names.add(str(r["name"]).strip())
        except Exception:
            pass
        pn = graph.get("pn") or []
        mp = graph.get("mp") or {}
        genres_liked = set(sig.genres)

        def strict_hit(mid):
            m = by_id.get(int(mid)) or {}
            gs = m.get("genres") or []
            if isinstance(gs, str):
                try:
                    gs = json.loads(gs)
                except Exception:
                    gs = []
            if genres_liked and set(gs) & genres_liked:
                return True
            idxs = mp.get(str(mid)) or mp.get(mid) or []
            for i in idxs:
                try:
                    if i < len(pn) and str(pn[i]).strip() in liked_names:
                        return True
                except Exception:
                    pass
            return False

        rig["items"] = [x for x in rig["items"] if strict_hit(x[0])]
        rig["nostalgia"] = []
        rig["meta"]["strict_mode"] = True
        rig["meta"]["liked_genres"] = sorted(genres_liked)[:12]
        rig["meta"]["liked_people"] = sorted(liked_names)[:12]
    dn = domain_names(meta)
    items = RE.to_items(rig["items"], by_id, brief, dn, lang, zone="main")
    nostalgia = RE.to_items(rig["nostalgia"], by_id, brief, dn, lang, zone="nostalgia")
    batch = uuid.uuid4().hex[:12]
    if uid:
        await ensure_rec_feedback_table(env)
        await d1_run(env,
            "INSERT OR REPLACE INTO rec_feedback(user_id,batch_id,work_id,signal,dims,people,created_at) "
            "VALUES(?,?,?,?,?,?,datetime('now'))",
            (uid, batch, 0, "exposure", json.dumps([x["id"] for x in items], ensure_ascii=False), "[]"))
    return J({"items": items[:limit], "nostalgia": nostalgia, "batch": batch,
              "meta": rig["meta"], "version": "rec_v2"})



def _curated_with_recycle(ctx, sig, batch_seed=0, protected=None):
    """有限精选防枯竭组装（v1.21）：池内在途不足 CURATED_TOTAL 部时回收 exclusion 循环再选。
    protected：不可回收的排除集合（如 batch 翻页偏移），回收时始终保留，避免翻页震荡。

    用户设计：推荐池始终按算法（题材/喜欢演员/喜欢导演/平替）维护，界面只显示一批；
    "换一批"=看池内另一批子集。因此绝不能出现"没有更多"。
    做法：
      1) 正常按 exclude 组装（排除已标记/已看过/上一批，给出真正的新片）；
      2) 若不足一批，逐批释放 exclude 中"最旧"的影片（保留 marks/看过），重新组装——
         这样池内影片会循环出现，永不枯竭；
      3) 候选仍不够（筛选池本身很小）时，用整个筛选池按质量分补足到一批。
    配比/bucket 标签由 assemble_curated 统一产出，回收路径完全复用同一策略，口径不变。
    """
    full_ex = set(sig.excluded)
    marks_ex = set(int(k) for k in (getattr(sig, "marks", None) or {}))  # 用户标记：始终排除
    marks_ex |= set(protected or ())  # 翻页偏移也不可回收，否则换批结果来回震荡
    rig = RE.assemble_curated(ctx, sig)
    need = RE.CURATED_TOTAL  # v1.33：24 部，随配比常量统一，不再写死 20
    if len(rig.get("items") or []) >= need:
        return rig
    # 逐级回收：原地缩小 sig.excluded（保留用户标记 marks），画像/题材/影人信号完整不变。
    # 释放顺序按数值排（近似"较早的影片"先解禁），每级重新组装，取凑得最满的一版。
    best = rig
    removable = sorted(full_ex - marks_ex)
    for keep in (len(removable) // 2, len(removable) // 4, 0):
        allowed_ex = set(marks_ex) | set(removable[:max(0, keep)])
        sig.excluded = allowed_ex
        rig2 = RE.assemble_curated(ctx, sig)
        if len(rig2.get("items") or []) > len(best.get("items") or []):
            best = rig2
        if len(best.get("items") or []) >= need:
            break
    sig.excluded = full_ex  # 还原，避免影响同一请求内其它逻辑
    # 仍不足：用整个筛选池（含被排除的）按质量补足，保证界面永远有 20 部
    items = best.get("items") or []
    if len(items) < need:
        used = {x[0] for x in items}
        pool_sorted = sorted(
            [p for p in ctx["pools"] if int(p.get("id") or 0) not in used],
            key=lambda p: -(float(p.get("q") or 0) * 0.65 + float(p.get("p") or 0) * 0.35))
        for p in pool_sorted:
            if len(items) >= need:
                break
            mid = int(p.get("id") or 0)
            if mid and mid not in used:
                items.append((mid, "hard", {"reason": "高分佳作", "recycled": True}))
                used.add(mid)
        best["items"] = items
        best.setdefault("meta", {})["recycled"] = True
    return best


async def recommend_curated(env, uid="", lang="zh", exclude=None, batch_seed=0,
                            region="all", lang_codes=""):
    """有限精选·电影：严格 24 部 = 12 硬偏好 + 6 影星导演 + 3 平替 + 3 大冒险。

    换一批：batch_seed 递增时，对同一配额档位取"下一组"候选（通过扩大候选池切片实现），
    不靠无限游标翻页。前端把当前批 id 作为 exclude 下推，保证整批替换。
    """
    if RE is None:
        return None
    code = LANG_KEY.get(lang or "zh", "zh")
    profile = await rec_profile_of(env, uid) if uid else {}
    taste = await taste_of(env, uid) if uid else {}
    marks = await marks_of(env, uid) if uid else {}
    feedback = await rec_feedback_of(env, uid) if uid else {}
    light, meta, _, tags, by_id = await light_ctx(env, lang, need_index=False, need_tags=True)
    graph = await kv_json(env, "rec_graph")
    try:
        seed_talents = (await kv_json(env, "seed_talents")).get("talents") or {}
    except Exception:
        seed_talents = {}
    pools = await kv_json(env, "pools")
    hot = await kv_json(env, "hot")
    hot_ids = {int(x.get("tmdb_id") or 0)
               for x in ((hot.get("groups") or {}).get("movie_hot") or []) if x.get("tmdb_id")}
    ctx = {"by_id": by_id, "graph": graph, "tags": tags or {}, "pools":
           [x for bucket in pools.values() for x in bucket],
           "th": graph.get("th") or {}, "name_idx": {n: i for i, n in enumerate(graph.get("pn") or [])},
           "hot_ids": hot_ids, "seeds": seed_talents}
    # v1.21：筛选下推到候选池。旧实现把地区/语言筛选放在出口，对算法已产出的 20 部二次过滤，
    # 导致"华语只剩 7 部/日语只剩 3 部，换一批 exclude 后见底"。现在先在池里按筛选保留大池，
    # 让题材/影人/导演/平替策略在这个大池里滚动选 20 部，换批源源不断。
    _codes = parse_reco_codes(region)
    _lcodes = parse_reco_langs(lang_codes)
    # 2.59-5：带地区/语言约束时用全量 light 池（旧 pools KV 仅 1,259 部，约束+闸门后常只剩几百部）
    if _codes or _lcodes:
        ctx["pools"] = _reco_expand_movie_pools(by_id, _codes, _lcodes)
    ctx["pools"] = _reco_filter_pools(ctx["pools"], by_id, _codes, _lcodes)
    ctx["pools"] = _reco_filter_pools_admission(ctx["pools"], by_id, "movie")
    # 2.59-5：batch_seed 递进时按质量序跳过前 seed×24 部，保证换批确有不同条目
    ctx["pools"] = _reco_skip_batch_seed_pools(ctx["pools"], batch_seed, RE.CURATED_TOTAL)
    ex = set(int(x) for x in (exclude or []))
    # v1.21：batch_seed 真正参与选片——把筛选池中按质量序排在前 (batch_seed×20) 部的影片
    # 加入本轮排除，实现「池内顺序翻页」。旧实现 batch_seed 只进 meta，换批靠 exclude 碰运气，
    # 结果算法每次都从池头重取 top20，在两批间来回震荡（新增0部）。
    prefs = await user_prefs(env, uid)
    if prefs.get("hide_watched") and uid:
        for w in await watched_of(env, uid):
            ex.add(int(w))
    sig = RE.Signals(profile=profile, taste=taste, marks=marks, feedback=feedback,
                     excluded=ex, lang=code, year=current_year(meta))
    # v1.45：把「喜欢原因」展开成题材/主创信号，把握用户为什么喜欢那些作品。
    RE.expand_like_reasons(sig, profile, ctx)
    rig = _curated_with_recycle(ctx, sig, batch_seed)
    dn = domain_names(meta)
    items = _reco_exit_gate(
        RE.to_items_curated(rig["items"], by_id, brief, dn, lang, zone="main"),
        "movie", _codes, _lcodes)
    # 换一批入口：前端整批 exclude，这里不再做游标记数
    meta_out = dict(rig["meta"])
    meta_out["total"] = len(items)
    _bc = {}
    for _it in items:
        _bk = _it.get("bucket") or "hard"
        _bc[_bk] = _bc.get(_bk, 0) + 1
    meta_out["bucket_counts"] = _bc
    meta_out["batch_seed"] = int(batch_seed or 0)
    meta_out["curated_version"] = "curated_v1"
    return J({"items": items, "meta": meta_out,
              "batch": uuid.uuid4().hex[:12], "version": "curated_v1"})


async def recommend_tv_curated(env, uid="", lang="zh", exclude=None, batch_seed=0,
                               region="all", lang_codes=""):
    """有限精选·电视剧：与电影共用 rec_engine.assemble_curated，区别仅在样本。

    剧集样本经 adapt_tv_works 翻译成电影同构的 pools/by_id 后交给同一套策略：
      - hard：题材/国别/语言严格度三档（与电影同一 strategy_hard）；
      - person/substitute：剧集库无出演字段 → cast_available=False，策略层自动
        走戏路题材降级并如实标「戏路相近」，不伪装某影星出演；
      - adventure：题材外的高分破圈剧（与电影同一 strategy_d）。
    配比、去重、借档补齐、换批与电影完全一致，不再各写一套打分/配额/轮移。
    """
    if RE is None:
        return None
    code = LANG_KEY.get(lang or "zh", "zh")
    works = await tv_curated_works(env)
    profile = await rec_profile_of(env, uid) if uid else {}
    taste = await taste_of(env, uid) if uid else {}
    marks = await marks_of(env, uid) if uid else {}
    feedback = await rec_feedback_of(env, uid) if uid else {}
    spoken = profile.get("spoken_likes") or {}

    # 喜欢的剧集（正 tmdb_id）：题材作为 substitute 降级信号，并从候选排除
    like_ids = {int(x) for x in (spoken.get("series") or []) if str(x).isdigit()}
    works_by_tid = {int(m.get("id") or 0): m for m in works}
    anchor_genres = set()
    for tid in like_ids:
        anchor_genres |= set(works_by_tid.get(tid, {}).get("genres_cn") or [])
    # 喜欢影人的戏路题材（契约机制，旧库降级）
    contract_cn, contract_hint = await contract_people_genres(env, profile)

    # exclude：前端剧集卡片 id 为负数，统一取绝对值回到正 tmdb_id 空间
    ex = {abs(int(x)) for x in (exclude or [])}
    ex |= like_ids
    prefs = await user_prefs(env, uid)
    if prefs.get("hide_watched") and uid:
        for w in await watched_of(env, uid):
            ex.add(abs(int(w)))
    # 剧集 mark 以负数 id 存储，归一到正 tmdb_id 供 Signals 统一使用
    marks_pos = {abs(int(k)): v for k, v in marks.items()}

    # 剧集热播：大冒险破圈候选（按热度取头部）
    hot_ids = {int(m["id"]) for m in sorted(
        works, key=lambda x: -float(x.get("vote_count") or 0))[:20] if m.get("id")}

    # 剧集演员图（与电影 rec_graph 同构，构建期由 build_tv_rec_graph.py 产出）。
    # 有图 → person/substitute 走真实主创/平替；无图或加载失败 → 策略层自动降级戏路，不中断。
    try:
        tv_graph = await kv_json(env, "tv_rec_graph")
        tv_seeds = await kv_json(env, "seed_talents")
    except Exception:
        tv_graph, tv_seeds = {}, {}
    ctx = RE.adapt_tv_works(
        works, persona_genres=contract_cn, persona_hint=contract_hint,
        anchor_genres=anchor_genres, lang_tags_of=derive_lang_tags, hot_ids=hot_ids,
        tv_graph=tv_graph, seeds=tv_seeds)
    # v1.21：剧集同样把地区/语言筛选下推到候选池（适配后的 item 带 region/lang_tags），
    # 让策略在筛选后的大池滚动，避免换批见底。
    _codes = parse_reco_codes(region)
    _lcodes = parse_reco_langs(lang_codes)
    ctx["pools"] = _reco_filter_pools(ctx["pools"], ctx["by_id"], _codes, _lcodes)
    ctx["pools"] = _reco_filter_pools_admission(ctx["pools"], ctx["by_id"], "tv")
    # 2.59-5：batch_seed 递进时按质量序跳过前 seed×24 部，保证换批确有不同条目
    ctx["pools"] = _reco_skip_batch_seed_pools(ctx["pools"], batch_seed, RE.CURATED_TOTAL)
    meta = await kv_json(env, "meta")
    sig = RE.Signals(profile=profile, taste=taste, marks=marks_pos, feedback=feedback,
                     excluded=ex, lang=code, year=current_year(meta))
    # 2.62-14：跨媒介题材桥接——喜欢的电影（口述+标记正向）题材作软信号，
    # 单独放在 sig.bridge_genres，绝不写回 profile/sig.genres（不伪造显式偏好）
    bridge_g, bridge_movies = await _bridge_genres_from_movies(env, profile, marks)
    if bridge_g:
        sig.bridge_genres = bridge_g
    # v1.45：剧集侧同样展开喜欢原因（kind=tv 的题材/主创信号）。
    RE.expand_like_reasons(sig, profile, ctx)
    rig = _curated_with_recycle(ctx, sig, batch_seed)
    dn = domain_names(meta)
    items = _reco_exit_gate(
        RE.to_items_curated(
            rig["items"], ctx["by_id"], lambda m, d, l: work_brief(m, l), dn, lang, zone="main"),
        "tv", _codes, _lcodes)
    meta_out = dict(rig["meta"])
    meta_out["total"] = len(items)
    _bc = {}
    for _it in items:
        _bk = _it.get("bucket") or "hard"
        _bc[_bk] = _bc.get(_bk, 0) + 1
    meta_out["bucket_counts"] = _bc
    meta_out["batch_seed"] = int(batch_seed or 0)
    meta_out["curated_version"] = "curated_v1"
    meta_out["bridge_genres"] = sorted(bridge_g)[:12]
    meta_out["bridge_movies"] = int(bridge_movies)
    return J({"items": items, "meta": meta_out,
              "batch": uuid.uuid4().hex[:12], "version": "curated_v1"})


# ================================================================ v1.24 注册用户推荐库（配比版）
# 设计（PM 定稿）：为「注册用户」物化一份按 lane（档位）分桶的推荐库，登录后更新一次；
# 每次推荐按固定配比从各 lane 取未显示项，拼成一批，按优先级先后排列——避免单调。
#   v1.33 每批配比：题材地区语言 12 + 偏好演员 6 + 偏好导演 3 + 大冒险 3 = 24（竖版8×3/横版6×4）
#   lane=hard_strict  多题材交集 ∩ 地区 ∩ 语言（严格档）——题材10部的首选来源
#   lane=hard_coll    题材合集 ∩ 产地合集 ∩ 语言合集（合集档）——题材10部里严格档枯竭后的缓冲，避免见底
#   lane=actor        偏好演员作品（喜欢演员的主创作品）
#   lane=director     偏好导演作品（喜欢导演的主创作品）
#   lane=substitute   平替演员作品——仅当 actor 偏好演员作品枯竭后才启用（按优先级先后）
#   lane=adventure    大冒险（strategy_d，破圈探索）
#   lane=coldstart    高分佳作兜底——保证配比不足时给满一批
# 取数：先按配比从各 lane 取未显示项；某 lane 枯竭则按优先级顺序回退到下一 lane；仍不足则回收已显示项。
# 红线：游客不建库，继续走 KV 缓存路径；筛选（地区/语言）在读取时即时过滤，不烘进库。
_RECO_LIB_READY = False
# 每批 24 部固定配比（liu 8223879346 定稿）：
# 相似作品 12（超爱种子 ≥6）+ 喜欢演员/导演 6（演员≤4、导演≥2）+ 热播偏好相似 4 + 大冒险 2
LIB_BATCH_QUOTA = (("hard", 12), ("actor", 4), ("director", 2), ("trend", 4), ("adventure", 2))
LANE_PRIORITY = ("hard", "actor", "director", "trend",
                 "substitute", "adventure", "coldstart")  # 回退链：相似→影人→热播→大冒险→高分经典兜底
LIB_CAP = 460            # 每位用户每频道入库上限（各 lane 去重后合计）
# 各 lane 独立入库上限：按配比×约18批估算，避免单一 lane 吃光配额挤掉其它档。
LANE_CAP = {"hard": 180, "actor": 90, "director": 36, "trend": 64,
            "substitute": 40, "adventure": 54, "coldstart": 60}
LIB_SHOWN_WINDOW = 520   # 显示标记滑动窗口（>LIB_CAP）：超出后最旧的重新可推荐，永不枯竭
LIB_TTL = 86400          # 库超过 24h 视为过期，下次推荐懒重建（对齐「每次登录更新一次」）
FAVORITE_SIM_MIN = 6     # 有超爱种子时，24 部中相似档 ≥6 部来自超爱种子（liu 8223879346）


# 2.54-15：推荐出口票数准入（liu 8258484296）
# 沿用猜片池 vc<300 知名度门槛；综艺/动漫投票量天然偏低，按频道下调到 100，
# 仍足以剔除 9.7~9.9 分但仅 10~18 票的假高分作品。
_RECO_VC_MIN = {"movie": 300, "tv": 300, "variety": 100, "anime": 100}


def _reco_cn_genres(m):
    """兼容中文题材列表（推荐卡片 genres / 样本 genres_cn / JSON 字符串）。"""
    out = set()
    for key in ("genres", "genres_cn"):
        v = m.get(key)
        if isinstance(v, list):
            out |= {str(x) for x in v}
        elif isinstance(v, str):
            try:
                arr = json.loads(v)
                if isinstance(arr, list):
                    out |= {str(x) for x in arr}
            except Exception:
                pass
    return out


def _reco_channel_ok(m, kind):
    """四频道硬隔离：按 genre_ids 与中文 genres 双判，动画归 anime、综艺/脱口秀/真人秀归 variety。"""
    gids = set(int(x) for x in (m.get("genre_ids") or []) if str(x).isdigit())
    cn = _reco_cn_genres(m)
    is_anime = (16 in gids) or ("动画" in cn)
    is_variety = bool(cn & {"脱口秀", "真人秀", "综艺"})
    if kind == "anime":
        return is_anime
    if kind == "variety":
        return is_variety
    return not is_anime and not is_variety  # movie / tv(series)：均排除动画与综艺


def _reco_admission_ok(m, kind):
    """票数准入：过滤极低票数高分假作品，按频道下限。"""
    try:
        vc = int(m.get("vote_count") or 0)
    except (TypeError, ValueError):
        vc = 0
    return vc >= _RECO_VC_MIN.get(kind, 300)


def _reco_exit_gate(items, kind, codes=None, lcodes=None):
    """2.54-14/15 推荐出口最后一道闸门：地区∩语言硬约束 + 四频道隔离 + 票数准入。

    任何路径（池内/回收/影人/平替/大冒险/冷启动/用户库）都不得绕过；
    允许少于 24 部，绝不用约束外或低质影片凑数。
    """
    out = []
    for it in (items or []):
        if not isinstance(it, dict):
            continue
        mid = abs(int(it.get("tmdb_id") or it.get("id") or 0))
        if _cn_hidden(mid) or not _reco_redline_ok(it, kind, mid):
            continue
        if not _reco_admission_ok(it, kind):
            continue
        if codes and not _region_group_match(codes, it.get("region"), it.get("countries")):
            continue
        if lcodes and not reco_lang_match(lcodes, it):
            continue
        out.append(it)
    return out


def _reco_filter_pools_admission(pools, by_id, kind):
    """把频道隔离与票数准入下推到候选池，避免低质影片先占满配额再被出口砍掉。"""
    out = []
    for p in pools:
        m = by_id.get(int(p.get("id") or 0)) or {}
        if not _reco_redline_ok(m, kind, int(p.get("id") or 0)):
            continue
        if not _reco_admission_ok(m, kind):
            continue
        out.append(p)
    return out


_RECO_EXPAND_POOL_CAP = 600  # 2.59-5：约束内候选上限（全量 5,026 部在 Pyodide 下超 CPU 1102，按质量取前 600）


def _reco_expand_movie_pools(by_id, codes=None, lcodes=None, cap=None):
    """2.59-5：约束筛选时以 light 全量库构造「约束内」电影候选池（替换 1,259 部的 pools KV 小池）。

    实测（生产快照）：us,jp + en,ja 下旧 pools 池过三道闸门仅 272 部，全量 light 同条件 5,026 部；
    但 5,026 部全塞进 assemble_curated 在 Pyodide 下超 CPU（1102），按质量分取前 cap 部（默认 600）
    既把约束池扩大一倍以上，又把候选量压在原本能跑通的 1,259 量级以内。
    """
    cap = _RECO_EXPAND_POOL_CAP if cap is None else int(cap)
    ck = "_reco_expand_movie:%s:%s:%d" % ("|".join(codes or ()), "|".join(lcodes or ()), cap)
    if ck in CACHE:
        return CACHE[ck]
    out = []
    for mid, m in (by_id or {}).items():
        try:
            imid = int(mid)
        except (TypeError, ValueError):
            continue
        if codes and not _region_group_match(codes, m.get("region"), m.get("countries")):
            continue
        if lcodes and not reco_lang_match(lcodes, m):
            continue
        if not _reco_redline_ok(m, "movie", imid):
            continue
        if not _reco_admission_ok(m, "movie"):
            continue
        out.append({"id": imid, "q": float(m.get("q") or 0),
                    "p": float(m.get("p") or 0),
                    "pool": m.get("pool") or "en_other"})
    out.sort(key=lambda p: -(p["q"] * 0.65 + p["p"] * 0.35))
    out = out[:cap]
    CACHE[ck] = out
    return out


def _reco_skip_batch_seed_pools(pools, batch_seed, total):
    """2.59-5：batch_seed 真正参与选片——按质量序跳过前 (seed×24) 部（取模循环）。

    旧实现 batch_seed 只写进 meta，换批完全依赖 exclude；端上只递进 batch_seed 时返回同一批。
    """
    seed = int(batch_seed or 0)
    if seed <= 0 or not pools:
        return pools
    ordered = sorted(pools, key=lambda p: -(float(p.get("q") or 0) * 0.65
                                            + float(p.get("p") or 0) * 0.35))
    n = len(ordered)
    skip_n = (seed * int(total or 24)) % n
    if skip_n <= 0:
        return pools
    skip_ids = {int(p.get("id") or 0) for p in ordered[:skip_n]}
    return [p for p in pools if int(p.get("id") or 0) not in skip_ids]


def _reco_redline_ok(m, kind, mid=0):
    """四条红线确定性闸门（合成后渲染前必过）：四频道硬隔离 / CN 合规 / 未来作品 / 假作品。"""
    if not isinstance(m, dict):
        return False
    if _cn_hidden(mid or m.get("id") or 0):
        return False
    if not _reco_channel_ok(m, kind):
        return False  # 2.54-15：genre_ids 与中文 genres 双判，动画/综艺不混入电影/剧集
    import datetime as _dt
    today = _dt.date.today().isoformat()
    for k in ("release_date", "first_air_date"):
        d = str(m.get(k) or "")[:10]
        if d and d > today:
            return False
    status = str(m.get("status") or "").lower()
    if status in ("rumored", "planned", "in production", "post production", "canceled"):
        return False
    return True


def _series_key(m, mid=0):
    """同系列 / 同 IP 归一键：优先 collection，其次去续集编号的主标题；空值返回 None。"""
    col = m.get("belongs_to_collection") if isinstance(m, dict) else None
    if isinstance(col, dict):
        cid = col.get("id") or col.get("name")
        if cid:
            return "col:%s" % cid
    if isinstance(col, (str, int)) and str(col).strip():
        return "col:%s" % col
    t = str((m or {}).get("title_orig") or (m or {}).get("title") or "").strip().lower()
    if not t:
        return None
    import re as _re
    t = _re.split(r"[:：\-—]", t)[0]           # 主标题，忽略副标题
    t = _re.sub(r"\s+", " ", t).strip()
    t = _re.sub(r"\b(?:ii|iii|iv|v|vi|vii|viii|ix|x|\d+)\b", "", t).strip()
    return "title:%s" % t if len(t) >= 3 else None


def _favorite_similar(ctx, sig, limit=12):
    """超爱种子相似候选：按 genre 重合 × 语言一致 × 质量分排序（确定性，不调用模型）。"""
    by_id, th = ctx["by_id"], ctx["th"]
    favs = [int(x) for x in (getattr(sig, "favorites", None) or set())]
    if not favs:
        return []
    fav_genres = {}
    fav_langs = {}
    for fid in favs:
        fm = by_id.get(fid) or {}
        fav_genres[fid] = set(int(x) for x in (fm.get("genre_ids") or []) if str(x).isdigit())
        fav_langs[fid] = {str(fm.get("original_language") or "").lower(),
                          str(fm.get("lang") or "").lower()} - {""}
    scored = []
    for p in ctx["pools"]:
        mid = int(p.get("id") or 0)
        if not mid or mid in sig.excluded:
            continue
        m = by_id.get(mid)
        if not m or not RE._pass_quality(m, th) or not _reco_redline_ok(m, ctx.get("kind", "movie"), mid):
            continue
        g = set(int(x) for x in (m.get("genre_ids") or []) if str(x).isdigit())
        lang = {str(m.get("original_language") or "").lower(), str(m.get("lang") or "").lower()} - {""}
        best = 0.0
        for fid in favs:
            fg = fav_genres[fid]
            if not fg:
                continue
            inter = len(g & fg)
            union = len(g | fg) or 1
            sim = inter / union
            if fav_langs[fid] and lang and not (lang & fav_langs[fid]):
                sim *= 0.6
            if sim > best:
                best = sim
        if best <= 0:
            continue
        scored.append((best * 10 + RE._q(m), mid, best))
    scored.sort(reverse=True)
    return [(mid, "hard_strict", {"reason": "超爱种子的相似作品", "from_favorite": True,
                                  "favorite_sim": round(sim, 3)}) for _, mid, sim in scored[:limit]]


def _trend_pair_tier(c, base_genres, base_lang):
    """热播偏好相似 L1→L2→L3→L4 分档（对齐端上收口规格 §3）。"""
    g = set(int(x) for x in (c.get("genre_ids") or []) if str(x).isdigit())
    overlap = len(g & base_genres)
    same_lang = bool(base_lang and str(c.get("lang") or c.get("original_language") or "").lower() in base_lang)
    if same_lang and overlap >= 2:
        return 1, overlap
    if same_lang and overlap >= 1:
        return 2, overlap
    if same_lang:
        return 3, 0
    return 4 if overlap >= 1 else 3, overlap


def _trend_candidates(ctx, sig, n=120):
    """热播偏好相似 4 部候选：配对对象为已选种子/喜欢作品的 genre 分布，L1→L2→L3→L4 降级。"""
    by_id, th = ctx["by_id"], ctx["th"]
    base_genres = set()
    for fid in (getattr(sig, "favorites", None) or set()) | set(sig.liked or []):
        fm = by_id.get(int(fid)) or {}
        base_genres |= set(int(x) for x in (fm.get("genre_ids") or []) if str(x).isdigit())
    base_lang = {str(sig.lang or "zh").lower()}
    hot_ids = set(ctx.get("hot_ids") or [])
    ranked = sorted(
        [p for p in ctx["pools"] if int(p.get("id") or 0) not in sig.excluded],
        key=lambda p: -(float(p.get("q") or 0) * 0.65 + float(p.get("p") or 0) * 0.35))
    hot_pool = [p for p in ranked if int(p.get("id") or 0) in hot_ids] or ranked
    out = []
    for p in hot_pool:
        mid = int(p.get("id") or 0)
        m = by_id.get(mid)
        if not m or not RE._pass_quality(m, th) or not _reco_redline_ok(m, ctx.get("kind", "movie"), mid):
            continue
        tier, overlap = _trend_pair_tier(m, base_genres, base_lang)
        # 同档内打分：0.7 × genre 重合 + 0.3 × 热度（归一化质量分）
        q = float(p.get("q") or 0) / 10.0
        score = (5 - tier) * 10 + 0.7 * min(overlap, 4) + 0.3 * q
        out.append((score, mid, tier, overlap))
    out.sort(reverse=True)
    return [(mid, "trend", {"reason": "热播偏好相似", "trend_tier": "L%d" % tier,
                             "genre_overlap": overlap})
            for _, mid, tier, overlap in out[:n]]


async def ensure_user_reco_lib_table(env):
    global _RECO_LIB_READY
    if _RECO_LIB_READY:
        return
    try:
        await d1_run(env,
            "CREATE TABLE IF NOT EXISTS user_reco_lib ("
            "user_id TEXT, kind TEXT, sig TEXT, items TEXT, total INTEGER DEFAULT 0, "
            "built_at TEXT, PRIMARY KEY(user_id, kind))")
        await d1_run(env,
            "CREATE TABLE IF NOT EXISTS user_reco_state ("
            "user_id TEXT, kind TEXT, shown TEXT, updated_at TEXT, "
            "PRIMARY KEY(user_id, kind))")
        _RECO_LIB_READY = True
    except Exception:
        pass


def _lib_sig(uid, kind, lang, profile, taste, marks, prefs, learned=None, watched=None):
    """推荐库输入签名：任一画像/口味/标记/偏好/语言/反馈学习信号变化即触发重建。"""
    payload = {
        "uid": uid, "kind": kind, "lang": LANG_KEY.get(lang or "zh", "zh"),
        "profile": profile or {}, "taste": taste or {},
        "marks": sorted((str(k), (v or {}).get("state") or "") for k, v in (marks or {}).items()),
        "prefs": prefs or {}, "learned": _learned_digest(learned),
        # v1.59：已观看纳入签名——标记「已观看」后库即时重建，一票否决不入库生效。
        "watched": sorted(int(w) for w in (watched or set())), "v": "ulib8",
    }
    return hashlib.md5(json.dumps(payload, ensure_ascii=False, sort_keys=True,
                                  default=str).encode("utf-8")).hexdigest()


def _lib_stale(built_at, ttl=LIB_TTL):
    if not built_at:
        return True
    try:
        import datetime as _dt
        s = str(built_at).replace("T", " ")[:19]
        t = _dt.datetime.strptime(s, "%Y-%m-%d %H:%M:%S")
        return (_dt.datetime.utcnow() - t).total_seconds() > ttl
    except Exception:
        return True


def _lib_talent_works(ctx, sig, role, cap):
    """从演员图取「喜欢演员/导演」的主创作品，按质量分排序（对应 pri 2 / pri 3）。
    liu 8223879346：优先取超爱作品的影人，再 spoken_likes.actors/directors，最后普通喜欢作品。"""
    graph = ctx.get("graph") or {}
    pm = graph.get("pm") or []
    ni = ctx.get("name_idx") or {}
    by_id, th = ctx["by_id"], ctx["th"]
    people = list(getattr(sig, "people", None) or [])
    favs = set(int(x) for x in (getattr(sig, "favorites", None) or set()))
    # 反查超爱作品 → 影人索引，作为最高优先级影人来源（不编造，全部来自 rec_graph）
    if favs and pm:
        counts = {}
        for pi, works in enumerate(pm):
            n = sum(1 for w in (works or []) if int(w) in favs)
            if n:
                counts[pi] = n
        pn = graph.get("pn") or []
        pr = graph.get("pr") or []
        want_role = "导演" if role == "director" else "演员"
        fav_people = []
        for pi, n in sorted(counts.items(), key=lambda kv: -kv[1]):
            name = str(pn[pi]) if pi < len(pn) else ""
            p_role = str(pr[pi]) if pi < len(pr) else ""
            if name and (not p_role or want_role in p_role):
                fav_people.append({"name": name, "role": role, "coverage": "favorite"})
        people = fav_people + people
    out, seen = [], set()
    for p in people:
        if p.get("role") != role:
            continue
        pi = ni.get(p.get("name"))
        if pi is None or pi >= len(pm):
            continue
        for mid in (pm[pi] or []):
            mid = int(mid)
            if mid in seen or mid in sig.excluded:
                continue
            m = by_id.get(mid)
            if not m or not RE._pass_quality(m, th):
                continue
            seen.add(mid)
            out.append((mid, RE._q(m)))
    out.sort(key=lambda x: -x[1])
    return [mid for mid, _ in out[:cap]]


async def _lib_ctx_movie(env, uid, lang):
    code = LANG_KEY.get(lang or "zh", "zh")
    profile = await rec_profile_of(env, uid) if uid else {}
    taste = await taste_of(env, uid) if uid else {}
    marks = await marks_of(env, uid) if uid else {}
    feedback = await rec_feedback_of(env, uid) if uid else {}
    light, meta, _, tags, by_id = await light_ctx(env, lang, need_index=False, need_tags=True)
    graph = await kv_json(env, "rec_graph")
    try:
        seeds = (await kv_json(env, "seed_talents")).get("talents") or {}
    except Exception:
        seeds = {}
    pools = await kv_json(env, "pools")
    hot = await kv_json(env, "hot")
    hot_ids = {int(x.get("tmdb_id") or 0)
               for x in ((hot.get("groups") or {}).get("movie_hot") or []) if x.get("tmdb_id")}
    ctx = {"by_id": by_id, "graph": graph, "tags": tags or {},
           "pools": [x for bucket in pools.values() for x in bucket],
           "th": graph.get("th") or {},
           "name_idx": {n: i for i, n in enumerate(graph.get("pn") or [])},
           "hot_ids": hot_ids, "seeds": seeds}
    return ctx, meta, profile, taste, marks, feedback, brief


async def _lib_ctx_tv(env, uid, lang):
    works = await tv_curated_works(env)
    profile = await rec_profile_of(env, uid) if uid else {}
    taste = await taste_of(env, uid) if uid else {}
    marks = await marks_of(env, uid) if uid else {}
    feedback = await rec_feedback_of(env, uid) if uid else {}
    spoken = profile.get("spoken_likes") or {}
    like_ids = {int(x) for x in (spoken.get("series") or []) if str(x).isdigit()}
    works_by_tid = {int(m.get("id") or 0): m for m in works}
    anchor = set()
    for tid in like_ids:
        anchor |= set(works_by_tid.get(tid, {}).get("genres_cn") or [])
    contract_cn, contract_hint = await contract_people_genres(env, profile)
    hot_ids = {int(m["id"]) for m in sorted(
        works, key=lambda x: -float(x.get("vote_count") or 0))[:20] if m.get("id")}
    try:
        tv_graph = await kv_json(env, "tv_rec_graph")
        tv_seeds = await kv_json(env, "seed_talents")
    except Exception:
        tv_graph, tv_seeds = {}, {}
    ctx = RE.adapt_tv_works(
        works, persona_genres=contract_cn, persona_hint=contract_hint,
        anchor_genres=anchor, lang_tags_of=derive_lang_tags, hot_ids=hot_ids,
        tv_graph=tv_graph, seeds=tv_seeds)
    meta = await kv_json(env, "meta")
    return ctx, meta, profile, taste, marks, feedback, like_ids, lambda m, d2, l: work_brief(m, l)


# ---- v1.59 一票否决不入库（负向信号：已标记/已观看 + 不感兴趣产地）--------------------
# 口径（PM 12-15 拍板）：负向信号在建库阶段一票否决、不入库；但「在推荐池枯竭之前」——
# 否决后若剩余候选不足以撑起正常配比，则分层放宽，优先保住「有内容可推」，不让池枯竭。
# 分层（宽松→严格）：marks 硬否决（喜欢/不喜欢/一般，始终保留）→ watched → 负向产地。
def _veto_reco_items(items, marks, watched, learned, floor=24):
    """返回 (过滤后 items, veto 统计)。分层否决 + 枯竭保护。
    - marks：显式标记的影片（want_watch/not_watch/neutral），最高优先，永不放宽。
    - watched：已观看（BUG-020），次优先，池不足时放宽。
    - learned.region 负分（BUG-021）：不感兴趣产地，最弱，池不足时最先放宽。
    所有 id 统一取 abs 比较（剧集 tmdb_id 为正、card.id 为负）。
    """
    try:
        hard_ids = {abs(int(k)) for k in (marks or {}) if str(k).lstrip('-').isdigit()}
    except Exception:
        hard_ids = set()
    try:
        watched_ids = {abs(int(w)) for w in (watched or set()) if str(w).lstrip('-').isdigit()}
    except Exception:
        watched_ids = set()
    neg_regions = set()
    try:
        for r, sc in ((learned or {}).get("region") or {}).items():
            if float(sc) <= -LEARN_MIN:
                neg_regions.add(str(r).lower())
    except Exception:
        pass

    def wid(c):
        return abs(int(c.get("tmdb_id") or 0) or int(c.get("id") or 0))

    def region_hit(c):
        if not neg_regions:
            return False
        rs = {str(c.get("region") or "").lower()}
        rs |= {str(x).lower() for x in (c.get("countries") or [])}
        rs.discard("")
        return bool(rs & neg_regions)

    n_mark = sum(1 for c in items if wid(c) in hard_ids)
    n_watch = sum(1 for c in items if wid(c) in watched_ids and wid(c) not in hard_ids)
    n_region = sum(1 for c in items if region_hit(c) and wid(c) not in hard_ids
                   and wid(c) not in watched_ids)

    # 严格档：三层全否决
    strict = [c for c in items if wid(c) not in hard_ids and wid(c) not in watched_ids
              and not region_hit(c)]
    stat = {"marks": n_mark, "watched": n_watch, "region": n_region, "relaxed": ""}
    # 池充足、或池本来就小（<=floor，否定也会枯竭）：都按严格档否决，尊重负向信号。
    # 只有「池够大、但否决太狠导致不足」时才进入下方分层放宽，保住「有内容可推」。
    if len(strict) >= floor or len(items) <= floor or not items:
        return strict, {**stat, "relaxed": "none"}
    # 放宽1：放弃负向产地否决（弱信号），保留 marks + watched
    mid = [c for c in items if wid(c) not in hard_ids and wid(c) not in watched_ids]
    if len(mid) >= floor:
        return mid, {**stat, "relaxed": "region"}
    # 放宽2：再放弃 watched（仅保留 marks 硬否决），守住枯竭底线
    soft = [c for c in items if wid(c) not in hard_ids]
    if len(soft) >= floor:
        return soft, {**stat, "relaxed": "region+watched"}
    # 极端：连 marks 都否决到不足 floor，保底返回 marks 之外全部（几乎不会发生）
    return soft if soft else items, {**stat, "relaxed": "all"}


async def _save_user_reco_lib(env, uid, kind, sig, items):
    await ensure_user_reco_lib_table(env)
    await d1_run(env,
        "INSERT INTO user_reco_lib(user_id,kind,sig,items,total,built_at) "
        "VALUES(?,?,?,?,?,datetime('now')) "
        "ON CONFLICT(user_id,kind) DO UPDATE SET sig=excluded.sig, items=excluded.items, "
        "total=excluded.total, built_at=datetime('now')",
        (uid, kind, sig, json.dumps(items, ensure_ascii=False), len(items)))
    await d1_run(env, "DELETE FROM user_reco_state WHERE user_id=? AND kind=?", (uid, kind))


async def invalidate_user_reco_lib(env, uid):
    """登录/口味提交/清空数据时调用：删除物化库，下次推荐重建。"""
    if not uid:
        return
    try:
        await ensure_user_reco_lib_table(env)
        await d1_run(env, "DELETE FROM user_reco_lib WHERE user_id=?", (uid,))
        await d1_run(env, "DELETE FROM user_reco_state WHERE user_id=?", (uid,))
    except Exception:
        pass


async def build_user_reco_lib(env, uid, kind, lang):
    """按优先级物化注册用户推荐库；返回 (sig, items)。失败返回 None（上层回退实时算法）。"""
    if RE is None:
        return None
    try:
        prefs = await user_prefs(env, uid)
        learned = await learned_taste_of(env, uid)  # v1.25 反馈学习层（点赞转正/增减调整）
        # v1.59：无条件读取已观看（一票否决不入库），不再只在 hide_watched 开启时读
        watched_all = await watched_of(env, uid)
        if kind == "tv":
            ctx, meta, profile, taste, marks, feedback, like_ids, brief_fn = await _lib_ctx_tv(env, uid, lang)
            ex = set(like_ids) | {abs(int(k)) for k in marks}
            if prefs.get("hide_watched"):
                ex |= {abs(int(w)) for w in await watched_of(env, uid)}
            sig_obj = RE.Signals(profile=profile, taste=taste,
                                 marks={abs(int(k)): v for k, v in marks.items()},
                                 feedback=feedback, excluded=ex, learned=learned,
                                 lang=LANG_KEY.get(lang or "zh", "zh"), year=current_year(meta))
            dn = domain_names(meta)
            by_id = ctx["by_id"]
        else:
            ctx, meta, profile, taste, marks, feedback, brief_fn = await _lib_ctx_movie(env, uid, lang)
            ex = {int(k) for k in marks}
            if prefs.get("hide_watched"):
                ex |= {int(w) for w in await watched_of(env, uid)}
            sig_obj = RE.Signals(profile=profile, taste=taste, marks=marks, feedback=feedback,
                                 excluded=ex, learned=learned,
                                 lang=LANG_KEY.get(lang or "zh", "zh"),
                                 year=current_year(meta))
            dn = domain_names(meta)
            by_id = ctx["by_id"]
        sig_obj.excluded = set(ex) | set(sig_obj.excluded)
        ctx["kind"] = kind

        actor = _lib_talent_works(ctx, sig_obj, "actor", LIB_CAP)
        director = _lib_talent_works(ctx, sig_obj, "director", LIB_CAP)
        if not actor and not director:  # 无演员图（剧集降级）：用戏路策略兜住演员档
            actor = [x[0] for x in RE.strategy_person(ctx, sig_obj, n=LIB_CAP)]
        # v1.30：题材档放宽为「命中任一题材」即可（min_genre=1）。
        # 旧版严格档要求多题材交集>=2，题材选得多时交集为空、候选偏少易见底；
        # 现两档均按命中任一（题材∩地区∩语言各命中其一），仍保留两档作排序梯度与兜底，
        # 第二档经 seen 去重后自然成为缓冲，避免题材档枯竭。两档都打 lane=hard。
        hard_strict = RE.strategy_hard_exact(ctx, sig_obj, quota=LIB_CAP, min_genre=1)
        hard_collection = RE.strategy_hard_exact(ctx, sig_obj, quota=LIB_CAP, min_genre=1)
        # liu 8223879346：有超爱种子时相似档 ≥6 部来自超爱种子，排在最前保证每批命中。
        fav_sim = _favorite_similar(ctx, sig_obj, limit=max(LANE_CAP["hard"] // 2, FAVORITE_SIM_MIN))
        trend = _trend_candidates(ctx, sig_obj, n=LANE_CAP["trend"])
        # 平替仅当演员档枯竭后启用：单独 lane，配比回退顺序里排在影人之后、热播之后。
        substitute = [x[0] for x in RE.strategy_substitute(ctx, sig_obj, n=LIB_CAP)]
        try:
            adventure = RE.strategy_d(ctx, sig_obj, n=LIB_CAP)
        except Exception:
            adventure = []
        ranked = sorted(
            [p for p in ctx["pools"] if int(p.get("id") or 0) not in sig_obj.excluded],
            key=lambda p: -(float(p.get("q") or 0) * 0.65 + float(p.get("p") or 0) * 0.35))
        fill = [int(p["id"]) for p in ranked if p.get("id")]

        # v1.24：按 lane 分桶入库，各 lane 独立配额；每批配比取数在 serve 侧完成。
        # (lane, seq, 默认bucket, label)；tuple 项自带 bucket 时以其为准。
        lane_defs = [
            ("hard", fav_sim, "hard_strict", None),             # 超爱种子相似（≥6/12）
            ("hard", hard_strict, "hard_strict", None),
            ("hard", hard_collection, "hard_partial", None),  # 严格档后续上合集档
            ("actor", actor, "person", "你喜欢的影人"),
            ("director", director, "person", "你喜欢的影人"),
            ("trend", trend, "trend", None),                  # 热播偏好相似 4（L1→L4）
            ("substitute", substitute, "substitute", None),
            ("adventure", adventure, "adventure", None),
            ("coldstart", fill, "coldstart", "高分佳作"),
        ]
        specs, seen, seen_series = [], set(), set()
        lane_count = {}
        for lane, seq, def_bucket, label in lane_defs:
            cap = LANE_CAP.get(lane, LIB_CAP)
            for x in seq:
                if lane_count.get(lane, 0) >= cap or len(specs) >= LIB_CAP:
                    break
                if isinstance(x, (tuple, list)):
                    mid, bucket, arg = int(x[0]), x[1], dict(x[2] or {})
                else:
                    mid, bucket, arg = int(x), def_bucket, {}
                m0 = by_id.get(abs(mid)) or {}
                # 四条红线 + 同系列只留一部（四层去重第 4 层）
                if not _reco_redline_ok(m0, kind, abs(mid)):
                    continue
                skey = _series_key(m0, abs(mid))
                if mid in seen or mid in sig_obj.excluded or (skey and skey in seen_series):
                    continue
                seen.add(mid)
                if skey:
                    seen_series.add(skey)
                if label and "label" not in arg:
                    arg["label"] = label
                lane_count[lane] = lane_count.get(lane, 0) + 1
                specs.append((mid, bucket, arg, lane))
        if not specs:
            return None
        cards = RE.to_items_curated(
            [(m, b, a) for m, b, a, _ in specs], by_id, brief_fn, dn, lang, zone="main")
        # 按 id 对齐（to_items_curated 会跳过 by_id 缺失的影片，zip 会错位）
        card_by_id = {}
        for c in cards:
            k = abs(int(c.get("tmdb_id") or c.get("id") or 0))
            if k:
                card_by_id[k] = c
        items = []
        for mid, bucket, arg, lane in specs:
            src = card_by_id.get(abs(int(mid)))
            if not src:
                continue
            c = dict(src)
            c["lane"] = lane
            c["pri"] = LANE_PRIORITY.index(lane) if lane in LANE_PRIORITY else 99
            # liu 8223879346：超爱种子相似标记透传到卡片，供 serve 侧 favorite_sim_count 统计
            if arg.get("from_favorite"):
                c["from_favorite"] = True
            if arg.get("favorite_sim") is not None:
                c["favorite_sim"] = arg["favorite_sim"]
            # v1.59：所有卡片补产地字段（剧集 work_brief 无 region；电影 brief 可能缺），
            # 供一票否决按「不感兴趣产地」命中。
            m0 = by_id.get(abs(int(mid))) or {}
            if not c.get("region"):
                c["region"] = m0.get("region") or (str((c.get("countries") or [None])[0]).lower()
                                                   if (c.get("countries") or [None])[0] else None)
            if not c.get("countries"):
                c["countries"] = m0.get("countries") or []
            if kind == "tv":  # 剧集卡片补筛选字段（work_brief 无 region/lang_tags）
                c["lang_tags"] = m0.get("lang_tags") or derive_lang_tags(m0)
            items.append(c)
        # v1.59：一票否决不入库（ marks / 已观看 / 不感兴趣产地），带枯竭保护分层放宽。
        items, veto_stat = _veto_reco_items(items, marks, watched_all, learned)
        sig = _lib_sig(uid, kind, lang, profile, taste, marks, prefs, learned, watched_all)
        await _save_user_reco_lib(env, uid, kind, sig, items)
        return sig, items
    except Exception:
        return None


# ------------------------------------------------------------------ 运维：批量预建推荐库（v1.29）
# 背景：库原本「按读懒建」，老用户从没请求过就没有库，首次推荐要等 5-10s。
# 该端点让 Worker 自己遍历已注册用户、提前 build 好 movie+tv 库并落 D1，供登录后直接命中秒出。
# 鉴权：运维密钥在 [vars] OPS_KEY（不下发前端），调用需带 ?key= 或 header X-Ops-Key。
async def _ops_authorized(env, key):
    if not key:
        return False
    try:
        expect = getattr(env, "OPS_KEY", "") or ""
        return bool(expect) and str(key) == str(expect)
    except Exception:
        return False


async def ops_list_users(env, only_unbuilt=False, limit=500):
    """列出 app_user 中有密码的正式注册用户（排除游客自动注册），附库状态。"""
    await ensure_user_reco_lib_table(env)
    rows = await d1_all(env,
        "SELECT id,username,calibrated,created_at FROM app_user "
        "WHERE password_hash IS NOT NULL AND password_hash<>'' ORDER BY created_at LIMIT ?", (limit,))
    users = []
    for r in rows:
        uid = r["id"]
        libs = await d1_all(env, "SELECT kind,total,built_at FROM user_reco_lib WHERE user_id=?", (uid,))
        m = next((x for x in libs if x.get("kind") == "movie"), None)
        tv = next((x for x in libs if x.get("kind") == "tv"), None)
        has = bool(m and int(m.get("total") or 0) > 0) and bool(tv and int(tv.get("total") or 0) > 0)
        if only_unbuilt and has:
            continue
        users.append({"uid": uid, "username": r.get("username"),
                      "calibrated": int(r.get("calibrated") or 0),
                      "movie": int((m or {}).get("total") or 0),
                      "tv": int((tv or {}).get("total") or 0)})
    return users


async def ops_prewarm(env, only_unbuilt=True, kinds=("movie", "tv"), limit=500, uid=None):
    """对已注册用户逐个 build 推荐库；返回成功/失败明细，幂等可重跑。
    uid 指定时只处理单个用户（配合外部循环，避免单请求建太多用户超时）。"""
    await ensure_user_reco_lib_table(env)
    if uid:
        users = [{"uid": uid, "username": "", "calibrated": 1, "movie": 0, "tv": 0}]
    else:
        users = await ops_list_users(env, only_unbuilt=only_unbuilt, limit=limit)
    ok, fail = [], []
    for u in users:
        uid_i = u["uid"]
        built, totals = {}, {}
        for kind in kinds:
            try:
                r = await build_user_reco_lib(env, uid_i, kind, "zh")
                built[kind] = bool(r and len(r[1]) > 0)
                totals[kind] = len(r[1]) if r else 0
            except Exception:
                built[kind] = False
                totals[kind] = 0
        if all(built.values()):
            ok.append({**u, "built": built, "totals": totals})
        else:
            fail.append({**u, "built": built, "totals": totals})
    return {"scanned": len(users), "ok": len(ok), "fail": len(fail), "ok_list": ok, "fail_list": fail}


async def serve_user_reco_lib(env, uid, kind, lang, region="all", lang_codes="", limit=24):
    """注册用户推荐主路径：读库 → 即时筛选 → 取未显示过的最高优先级 24 部。失败回退 None。"""
    if RE is None or not uid:
        return None
    try:
        await ensure_user_reco_lib_table(env)  # 首次部署表可能尚未建立，先幂等建表再读
        prefs = await user_prefs(env, uid)
        profile = await rec_profile_of(env, uid)
        taste = await taste_of(env, uid)
        marks = await marks_of(env, uid)
        learned = await learned_taste_of(env, uid)  # v1.25：反馈变化纳入签名，点赞后立即重建
        watched_now = await watched_of(env, uid)  # v1.59：已观看纳入签名，触发否决重建
        sig = _lib_sig(uid, kind, lang, profile, taste, marks, prefs, learned, watched_now)
        row = await d1_all(env,
            "SELECT sig,items,built_at FROM user_reco_lib WHERE user_id=? AND kind=?", (uid, kind))
        if row and row[0].get("sig") == sig and not _lib_stale(row[0].get("built_at")):
            items = json.loads(row[0].get("items") or "[]")
        else:
            built = await build_user_reco_lib(env, uid, kind, lang)
            if not built:
                return None
            items = built[1]
        if not items:
            return None

        codes = parse_reco_codes(region)
        lcodes = parse_reco_langs(lang_codes)
        # 2.54-14：空 kept 不得回退未过滤 items；出口统一过三道闸门（含频道/票数准入）
        items = _reco_exit_gate(items, kind, codes, lcodes)
        if codes or lcodes:
            if not items:
                return J({"items": [], "meta": {"curated": True, "total": 0,
                                                "source": "userlib", "empty_by_constraint": True},
                          "batch": uuid.uuid4().hex[:12],
                          "version": "userlib_v6_four_state"})

        st = await d1_all(env,
            "SELECT shown FROM user_reco_state WHERE user_id=? AND kind=?", (uid, kind))
        try:
            shown = [int(x) for x in json.loads(st[0].get("shown") or "[]")] if st else []
        except Exception:
            shown = []
        shown_set = set(shown)

        def wid(c):
            return abs(int(c.get("tmdb_id") or 0) or int(c.get("id") or 0))

        fresh = [it for it in items if wid(it) not in shown_set]
        # 2.59-5：带地区/语言约束时物化库（LIB_CAP=460，跨地区混装）过滤后常不足一批；
        # 未显示项 < limit 时不拿回收旧批充数（否则换一批返回同一批），回退实时算法，
        # 由全量约束池 + exclude/batch_seed 选出新条目。
        if (codes or lcodes) and len(fresh) < limit:
            return None
        # liu 8223879346 配比取数：相似 12（超爱种子 ≥6）/ 演员 4 + 导演 2 / 热播 4 / 大冒险 2 = 24。
        # 按 lane 分桶（列表已按库内顺序=优先级顺序排列，hard 档超爱相似排最前）。
        lane_items = {}
        for it in fresh:
            lane_items.setdefault(it.get("lane") or "coldstart", []).append(it)
        lane_ptr = {k: 0 for k in lane_items}
        seen_pick, seen_series = set(), set()

        def _add(it):
            """同批去重（同片 + 同系列/IP 只留一部）后追加，返回是否加入。"""
            w = wid(it)
            if not w or w in seen_pick:
                return False
            skey = _series_key(it, w)
            if skey and skey in seen_series:
                return False
            seen_pick.add(w)
            if skey:
                seen_series.add(skey)
            picked.append(it)
            return True

        def take(lane, n):
            """从某 lane 取最多 n 部未用项，跳过同片与同系列，返回取到的数量。"""
            seq = lane_items.get(lane) or []
            added = 0
            while added < n and lane_ptr.get(lane, 0) < len(seq):
                it = seq[lane_ptr[lane]]
                lane_ptr[lane] += 1
                if _add(it):
                    added += 1
            return added

        # 第一轮：严格按配比取（hard 内部超爱相似在前、严格档其后、合集档兜底）。
        picked = []
        for lane, n in LIB_BATCH_QUOTA:
            take(lane, n)
        # 第二轮：配比不足（某 lane 枯竭）→ 按回退链 相似→影人→热播→大冒险→经典兜底 补满 limit。
        if len(picked) < limit:
            for lane in LANE_PRIORITY:
                if len(picked) >= limit:
                    break
                take(lane, limit - len(picked))
        recycled = False
        if len(picked) < limit:  # 仍未显示项耗尽 → 取最旧显示的回收补足，永不「没有更多」
            recycled = True
            fill = [it for it in items if wid(it) in seen_pick or wid(it) in shown_set]
            fill.sort(key=lambda it: shown.index(wid(it)) if wid(it) in shown else 10**9)
            for it in fill:
                if len(picked) >= limit:
                    break
                _add(it)

        for it in picked:
            w = wid(it)
            if w in shown_set:
                shown.remove(w)
            shown.append(w)
        shown = shown[-LIB_SHOWN_WINDOW:]
        await ensure_user_reco_lib_table(env)
        await d1_run(env,
            "INSERT INTO user_reco_state(user_id,kind,shown,updated_at) VALUES(?,?,?,datetime('now')) "
            "ON CONFLICT(user_id,kind) DO UPDATE SET shown=excluded.shown, updated_at=datetime('now')",
            (uid, kind, json.dumps(shown),))

        counts = {}
        for it in picked:
            counts[it.get("bucket") or "hard"] = counts.get(it.get("bucket") or "hard", 0) + 1
        # v1.27：枯竭度分级（只读判定，供前端「口味复检/喜欢库回填」引导用；
        # 引导卡由前端决定显示与否，后端只给信号，不打扰、可忽略）。
        unseen = len(fresh)
        depletion = "dry" if (unseen < 20 or recycled) else ("nearing" if unseen < 60 else "fresh")
        meta = {"curated": True, "total": len(picked), "bucket_counts": counts,
                "quota": dict(LIB_BATCH_QUOTA), "cast_available": True,
                "favorite_sim_count": sum(1 for it in picked if it.get("from_favorite")),
                "source": "userlib", "lib_total": len(items), "recycled": recycled,
                "unseen": unseen, "depletion": depletion,
                "curated_version": "userlib_v6_four_state", "learned": True}
        return J({"items": picked, "meta": meta,
                  "batch": uuid.uuid4().hex[:12], "version": "userlib_v6_four_state"})
    except Exception:
        return None


async def rec_feedback(env, b):
    """推荐列表内表态：like / dislike / watched，驱动下一批权重。"""
    token = str((b or {}).get("token") or "")
    r = await session_user(env, token)
    if not r:
        return J({"error": "请登录后反馈"}, 401)
    uid = r["id"]
    mid = int((b or {}).get("work_id") or 0)
    signal = str((b or {}).get("signal") or "")[:10]
    batch = str((b or {}).get("batch") or "")[:24]
    if not mid or signal not in ("like", "dislike", "watched"):
        return J({"error": "参数无效"}, 400)
    if signal == "watched":
        await set_mark(env, uid, mid, "watched", "recommend")
    elif signal == "like":
        await set_mark(env, uid, mid, "want_watch", "recommend")
    else:
        await set_mark(env, uid, mid, "not_watch", "recommend")
    light, _, _, tags, by_id = await light_ctx(env, "zh", need_index=False, need_tags=True)
    graph = await kv_json(env, "rec_graph")
    m = by_id.get(mid) or {}
    dims = {}
    for d in RE.SOFT_DIMS:
        vals = ((tags or {}).get(str(mid)) or {}).get(d) or []
        if vals:
            dims[d] = vals
    people = [graph["pn"][pi] for pi in
              (graph["mp"].get(str(mid)) or graph["mp"].get(mid) or [])
              if pi < len(graph["pn"])]
    await ensure_rec_feedback_table(env)
    await d1_run(env,
        "INSERT OR REPLACE INTO rec_feedback(user_id,batch_id,work_id,signal,dims,people,created_at) "
        "VALUES(?,?,?,?,?,?,datetime('now'))",
        (uid, batch or "manual", mid, signal,
         json.dumps(dims, ensure_ascii=False), json.dumps(people[:12], ensure_ascii=False)))
    # v1.25：like/dislike 沉淀为增量偏好权重（可增可减、长期化），题材/影人/软标签入学习层
    await learn_from_feedback(env, uid, mid, signal, dims, people, m)
    # v1.3 §3.3：点「不感兴趣」→ 该片导演 + 题材组合拉黑 3 个月（雪崩阻断）
    if signal == "dislike":
        gs = set(m.get("_gs") or [])
        for gname in list(gs)[:3]:
            try:
                await d1_run(env,
                    "INSERT OR REPLACE INTO rec_ban(user_id,combo,created_at) "
                    "VALUES(?,?,datetime('now'))", (uid, "genre|" + str(gname)))
            except Exception:
                pass
        # 导演取第一位（主创），避免整片主创名单全被封杀
        for nm in people[:1]:
            try:
                await d1_run(env,
                    "INSERT OR REPLACE INTO rec_ban(user_id,combo,created_at) "
                    "VALUES(?,?,datetime('now'))", (uid, "dir|" + str(nm)))
            except Exception:
                pass
    # 复苏（§3.2）：在「曾经推荐」里点喜欢 → 从曝光池移除，重新进主推荐池
    if signal == "like":
        try:
            await d1_run(env, "DELETE FROM rec_exposure WHERE user_id=? AND work_id=?", (uid, mid))
        except Exception:
            pass
    return J({"ok": True, "signal": signal, "work_id": mid})


# 地区桶：原 11 组（欧洲/美加/中国/中国台湾/中国香港/日本/韩国/拉美/东南亚/印度/其它）
# + 剧集频道 4 个重点国家单列桶（英国 gb/西班牙 es/泰国 th/意大利 it，见下方 _REGION_GROUPS）。
# 剧集/综艺快照用 countries 国家代码；电影快照用 region 字符串（含 latam/sea/in）。
# 拉美含墨西哥，MX 不并入美加；北美仅改界面名为「美加」，后端代码仍为 us。
_REGION_GROUPS = {
    "eu": {"eu", "GB", "FR", "DE", "IT", "ES", "NL", "SE", "NO", "DK", "FI", "PL", "CH", "AT", "BE", "PT", "IE", "GR", "CZ", "HU", "RO", "LU", "IS", "RS", "BG", "UA"},
    "us": {"us", "US", "CA"},
    "cn": {"cn", "CN"},
    "tw": {"tw", "TW"},
    "hk": {"hk", "HK"},
    "jp": {"jp", "JP"},
    "kr": {"kr", "KR"},
    "latam": {"latam", "MX", "BR", "AR", "CL", "CO", "PE", "VE", "EC", "BO", "PY", "UY",
              "CU", "DO", "HT", "GT", "HN", "SV", "NI", "CR", "PA", "PR", "BZ"},
    "sea": {"sea", "TH", "VN", "ID", "MY", "SG", "PH", "MM", "KH", "LA", "BN", "TL"},
    "in": {"in", "IN"},
    # 剧集频道重点国家单列（英/西/泰/意）：additive，仅新增独立桶，原 11 桶一字未改。
    # 这些国家码原本已分别落在 eu/sea 桶内；新增独立桶后，前端可直接单列筛选，
    # 同时 eu 桶仍含 GB/ES/IT（欧洲不拆英，规格锁定），sea 桶仍含 TH —— 包含关系不变。
    # 电影卡片无 countries 细项、走 region 粗桶，不下推这些码，行为完全不受影响。
    "gb": {"GB"},
    "es": {"ES"},
    "th": {"TH"},
    "it": {"IT"},
}
_KNOWN_REGION_CODES = set().union(*_REGION_GROUPS.values())


def _region_group_match(wanted, work_region, work_countries):
    """11 组地区合集（OR）匹配：wanted 为组代码列表；其它＝不在任何已知组。
    细项优先：countries 非空时只认细项（已与 region 自洽），region 仅在细项缺失时兜底。
    """
    wanted = {str(x).lower() for x in (wanted or [])}
    if not wanted:
        return True
    region = str(work_region or "").lower()
    raw_codes = [str(c).upper() for c in (work_countries or []) if str(c).strip()]
    codes = set(raw_codes)
    use_detail = bool(raw_codes)               # 细项存在即以细项为准，避免旧预聚合错位污染
    if not use_detail and region:              # 兜底：细项缺失才把 region 当作一个码
        codes |= {region.upper()}
        region = ""                            # 已并入 codes，避免 region==w 二次命中
    for w in wanted:
        if w == "other":
            if not (codes & _KNOWN_REGION_CODES):
                return True
        elif w in _REGION_GROUPS:
            if codes & _REGION_GROUPS[w]:
                return True
            if not use_detail and region == w:  # 细项缺失时的字符串桶兜底
                return True
    return False

# 语言筛选：多选取合集（OR）——作品的有效语言集合与用户所选语言代码集合有交集即命中。
# 前端 LANG_CODES 把中文语言名展开为语言代码（如 日语→['ja','jpn']）下推，两个分支共用同一匹配。
_LANG_ALIASES = {
    "zh": "zh", "cn": "zh", "chi": "zh", "zh-cn": "zh", "zh-hans": "zh",
    "en": "en", "eng": "en",
    "ja": "ja", "jpn": "ja",
    "ko": "ko", "kor": "ko",
    "yue": "yue", "zh-hk": "yue", "hk": "yue", "cantonese": "yue",
    "fr": "fr", "de": "de", "es": "es", "ru": "ru", "th": "th",
    "hi": "hi", "it": "it", "pt": "pt", "tr": "tr", "nl": "nl",
    "da": "da", "sv": "sv", "pl": "pl", "no": "no", "he": "he",
}
# 电影轻快照没有语言字段，只有 region（us/eu/jp/kr/cn/hk/tw）。按制作地区派生主要语言；
# 华语三地同时命中 zh（香港另含 yue），欧洲多语无法从快照细分，归入 en（欧洲片以英语为主）。
_REGION_LANGS = {
    "us": {"en"}, "eu": {"en"}, "jp": {"ja"}, "kr": {"ko"},
    "cn": {"zh"}, "hk": {"zh", "yue"}, "tw": {"zh"},
}


def _canon_langs(codes):
    """把语言代码列表归一为规范语言集合。"""
    out = set()
    for c in (codes or []):
        key = str(c).strip().lower()
        if key in _LANG_ALIASES:
            out.add(_LANG_ALIASES[key])
    return out


def _langs_match(wanted_codes, work_langs):
    """语言多选＝合集（OR）：规范后两集合有交集即命中；未选语言恒为 True。"""
    wanted = _canon_langs(wanted_codes)
    if not wanted:
        return True
    return bool(wanted & _canon_langs(work_langs))


# 语言矩阵 14 桶：前端直接传桶代码（hans/hant/yue/ja/ko/hi/th/en/es/fr/de/it/ru/other），
# 命中作品入库期生成的 lang_tags（多标签，OR）。query/count 共用此函数。
LANG_MATRIX = ("hans", "hant", "yue", "ja", "ko", "hi", "th",
               "en", "es", "fr", "de", "it", "ru", "other")


def _lang_matrix_match(wanted, work_tags):
    """语言矩阵多选＝合集（OR）：所选桶与作品 lang_tags 有交集即命中；未选恒 True。"""
    want = {str(x).strip().lower() for x in (wanted or []) if str(x).strip()}
    if not want:
        return True
    avail = {str(x).strip().lower() for x in (work_tags or [])}
    return bool(want & avail)


async def works_data(env):
    """轻量剧集/综艺快照，整站只加载一次（约 0.43MB）。"""
    if "_works_tv" in CACHE:
        return CACHE["_works_tv"]
    d = await kv_json(env, "works_tv")
    CACHE["_works_tv"] = d
    return d


async def tv_curated_works(env):
    """2.59-5：剧集推荐候选源 = works_tv + 可选补充库 works_tv_supp（仅 series/variety）。

    works_tv 仅 4,345 部（series+variety 2,768），us,jp + en,ja 过闸门只剩 164 部；
    合并 TV 扩容补充库后 708 部。补充库缺失/坏 JSON 时静默回落 works_tv，不影响推荐。
    """
    if "_tv_curated_works" in CACHE:
        return CACHE["_tv_curated_works"]
    d = await works_data(env)
    base = [m for m in (d.get("items") or [])
            if str(m.get("type") or "") in ("series", "variety")]
    supp = []
    try:
        sd = await kv_json(env, "works_tv_supp")
        supp = [m for m in (sd.get("items") if isinstance(sd, dict) else sd) or []
                if str(m.get("type") or "") in ("series", "variety")]
    except Exception:
        supp = []
    if supp:
        seen = {int(m.get("id") or m.get("tmdb_id") or 0) for m in base}
        out = list(base)
        for m in supp:
            tid = int(m.get("id") or m.get("tmdb_id") or 0)
            if tid and tid not in seen:
                seen.add(tid)
                out.append(m)
        base = out
    CACHE["_tv_curated_works"] = base
    return base


def work_brief(m, lang="zh"):
    """输出与电影 brief() 对齐的卡片结构；id 取负数表示 TV 命名空间。"""
    code = LANG_KEY.get(lang, "zh")
    title = m.get("title_cn") or m.get("title_orig") or ""
    # 粤语快照没有独立译名字段：显示原名，避免简体中文残留（与英/日/韩一致）
    # 注意 LANG_KEY 把 zh-HK 映射为 hant，因此必须按原始 lang 判断
    if lang in ("en", "ja", "ko", "zh-HK") and m.get("title_orig"):
        title = m["title_orig"]
    pp = m.get("poster_path")
    va = round(float(m.get("vote_avg") or 0), 1)
    # 2.59-5：剧集卡片补 region / lang_tags（与电影 brief 对齐）。
    # 旧版缺这两项 → /v1/recommend/tv/curated 返回 region=null，端上硬约束闸门把整批剔掉。
    _cs = m.get("countries") or []
    _rg = m.get("region") or ((str(_cs[0]).lower() if _cs and _cs[0] else None))
    _rg = str(_rg).lower() if _rg else None
    return {
        "id": -int(m["id"]), "tmdb_id": int(m["id"]),
        "work_type": m.get("type") or "series",
        "title": title, "title_orig": m.get("title_orig") or "",
        "year": m.get("year"), "first_air_date": m.get("first_air_date"),
        "region": _rg,
        "lang_tags": list(m.get("lang_tags") or []),
        "countries": m.get("countries") or [],
        "country_names": m.get("country_names") or [],
        "langs": m.get("langs") or [],
        "genres": list(m.get("genres_cn") or []),
        "genre_ids": list(m.get("genre_ids") or []),
        "vote_avg": va, "vote_count": m.get("vote_count") or 0,
        "score5": round(max(0, min(5, va / 2)), 1),
        # 多源评分：东亚作品用本土分修正 TMDB 失效分，来源并列展示而非抹平
        "score_source": m.get("score_source") or "tmdb",
        "ratings": list(m.get("ratings") or [{"source": "tmdb", "score": va,
                                             "count": m.get("vote_count") or 0}]),
        "poster": (TMDB_IMG + pp) if pp else None,
        "seasons": m.get("seasons") or 0, "episodes": m.get("episodes") or 0,
    }


def _derived_langs(countries):
    """国别 → 派生语言；华语多选不传语言（HK 粤语代码不稳定，以国别为准）。"""
    cs = set(countries or [])
    if not cs or cs <= HUAYU_COUNTRIES:
        return []
    return sorted({COUNTRY_LANG[c] for c in cs if c in COUNTRY_LANG})


def _multi_match(selected, available, mode="or"):
    """多选匹配：mode=and 交集（全部命中），mode=or 合集（任一命中）。"""
    sel, avail = set(selected or []), set(available or [])
    if not sel:
        return True
    return (sel <= avail) if mode == "and" else bool(sel & avail)


def _work_match(m, f, use_year=True, use_genre=True, use_country=True):
    if m.get("type") != f.get("channel"):
        return False
    if use_genre and f.get("genres"):
        gs = set(m.get("genre_ids") or [])
        if not _multi_match(f["genres"], gs, f.get("genre_mode", "or")):
            return False
    if use_year:
        yr = m.get("year") or 0
        # 统一年代档位：yearBands = [[lo,hi],...]，多档取并集；用户选了就必须命中
        bands = f.get("yearBands") or []
        if bands:
            if not any(int(lo) <= yr <= int(hi) for lo, hi in bands if lo is not None and hi is not None):
                return False
        elif f.get("yearRange"):
            lo, hi = int(f["yearRange"][0] or 0), int(f["yearRange"][1] or 0)
            # 兼容旧滑块：下限 1990 代表「1990 年之前全部」
            if lo > 1990 and yr and yr < lo:
                return False
            if hi and yr and yr > hi:
                return False
    # 地区维度 11 桶（查询期由 countries 细项推导，region 仅兜底），多选取合集（OR）。
    if use_country and f.get("regions"):
        if not _region_group_match(f["regions"], m.get("region"), m.get("countries")):
            return False
    # countries 细项代码仅兼容旧 TV 端。
    if use_country and f.get("countries"):
        cs = set(m.get("countries") or [])
        if not _multi_match(f["countries"], cs, f.get("country_mode", "or")):
            return False
    # 语言矩阵 14 桶（新口径）：命中入库期 lang_tags，多选取合集（OR）。
    if f.get("langTags"):
        if not _lang_matrix_match(f["langTags"], m.get("lang_tags")):
            return False
    elif f.get("languages"):
        # 旧语言代码口径兼容：剧集优先用快照 langs；华语剧 langs 为空，按 countries 派生补充。
        wl = set(m.get("langs") or [])
        if not wl and (set(m.get("countries") or []) & HUAYU_COUNTRIES):
            wl = {"zh"}
        if not _langs_match(f["languages"], wl):
            return False
    lo = float(f.get("score_min", 6) or 6)
    hi = float(f.get("score_max", 10) or 10)
    va = float(m.get("vote_avg") or 0)
    return va >= lo and va <= hi


async def works_options(env, channel="series"):
    """筛选面板选项：题材白名单、国别、年代、评分边界。
    2.62-40c：优先读 13.9KB 预计算 works_tv_opt，避免冷启动解析 10MB works_tv 触发 1102；
    缺键/坏键静默回落全量快照计算。"""
    try:
        opt = await kv_json(env, "works_tv_opt")
        if isinstance(opt, dict) and channel in opt:
            return J(opt[channel])
    except Exception:
        pass
    d = await works_data(env)
    meta = d.get("meta") or {}
    items = [m for m in d["items"] if m.get("type") == channel]
    expose = (meta.get("genres") or {}).get(channel) or sorted(WORK_GENRE_WHITELIST.get(channel, set()))
    names = meta.get("genre_names") or {}
    cnames = meta.get("countries") or {}
    used = sorted({c for m in items for c in (m.get("countries") or [])})
    decades = sorted({(m.get("year") or 0) // 10 * 10 for m in items if m.get("year")})
    continents = meta.get("continents") or {}
    featured = meta.get("featured_countries") or []
    used_set = set(used)
    groups = []
    if featured:
        groups.append({"name": "热门", "countries": [
            {"code": c, "name": cnames.get(c, c)} for c in featured if c in used_set]})
    for cname, codes in continents.items():
        cs = [{"code": c, "name": cnames.get(c, c)} for c in codes if c in used_set]
        if cs:
            groups.append({"name": cname, "countries": cs})
    if not groups:
        groups = [{"name": "全部", "countries": [{"code": c, "name": cnames.get(c, c)} for c in used]}]
    return J({
        "genres": [{"id": int(g), "name": names.get(str(g), str(g))} for g in expose],
        "countries": [{"code": c, "name": cnames.get(c, c)} for c in used],
        "country_groups": groups,
        "decades": decades,
        "score_min": 6, "score_max": 10, "score_step": 0.5,
        "total": len(items),
        "rules": (meta.get("rules") or {}).get(channel, {}),
    })


async def filter_works(env, f, lang="zh", count_only=False):
    """电视剧 / 综艺筛选：题材 AND，国别/语言/年代 OR，评分区间，热度默认排序。"""
    channel = f.get("channel") or "series"
    if channel not in WORK_TYPES:
        return J({"error": "unknown channel"}, 400)
    genres = [int(g) for g in (f.get("genres") or []) if str(g).isdigit()]
    allow = WORK_GENRE_WHITELIST[channel]
    genres = [g for g in genres if g in allow]
    lo = float(f.get("score_min", 6) or 6)
    hi = float(f.get("score_max", 10) or 10)
    if lo < 6.0 or hi > 10.0 or lo > hi:
        return J({"error": "评分范围必须在 6.0–10.0 之间"}, 400)
    q = dict(f)
    q["channel"] = channel
    q["genres"] = genres
    q["genre_mode"] = "and" if f.get("genre_mode") == "and" else "or"
    q["country_mode"] = "and" if f.get("country_mode") == "and" else "or"
    q["score_min"], q["score_max"] = lo, hi
    years = f.get("yearRange") or []
    if len(years) == 2 and years[0] and years[1] and int(years[0]) > int(years[1]):
        return J({"error": "年代区间起止不合法"}, 400)
    q["yearRange"] = years
    q["yearBands"] = f.get("yearBands") or []
    q["regions"] = f.get("regions") or []

    d = await works_data(env)
    items = d["items"]
    # 2.62-16：variety/anime 推荐路径与 movie/tv 同源硬约束（端上 curatedRecommend
    # 下推 regions/langTags）。约束内为空就明确返回空 items，绝不无约束回退、不伪造。
    hard = bool(f.get("hard_constraints") or f.get("strict_constraints"))
    curated_sig = (channel in ("variety", "anime")
                   and str(f.get("sort") or "") == "hot"
                   and bool(q.get("regions") or q.get("langTags"))
                   and not q.get("genres") and not q.get("yearBands") and not years)
    if hard or curated_sig:
        codes = [str(x).lower() for x in (q.get("regions") or []) if str(x).strip()]
        lcodes = [str(x).lower() for x in (q.get("langTags") or []) if str(x).strip()]
        rows = [m for m in items if _work_match(m, q, True, True, True)]
        rows = _reco_exit_gate(rows, channel, codes=codes, lcodes=lcodes)
        rows.sort(key=lambda m: -(m.get("popularity") or 0))
        off = int(f.get("offset", 0) or 0)
        lim = min(int(f.get("limit", 60) or 60), 120)
        if count_only:
            return J({"total": len(rows), "relaxed": "", "channel": channel,
                      "constrained": True, "candidate_pool": len(items)})
        return J({"items": [work_brief(m, lang) for m in rows[off:off + lim]],
                  "total": len(rows), "has_more": off + lim < len(rows),
                  "relaxed": "", "channel": channel, "constrained": True,
                  "candidate_pool": len(items)})
    # 0 结果放宽：用户一旦明确选了年代（yearBands / yearRange），年代绝不放宽，
    # 否则「日剧 2026」会被放宽成 1971 年的老剧。评分下限 6.0 永远不变。
    # 交集(and)是用户明确的核心意图，题材也不可放宽。只允许放宽国别。
    year_picked = bool(q.get("yearBands")) or bool(years)
    country_picked = bool(q.get("regions")) or bool(q.get("countries")) or bool(q.get("langTags")) or bool(q.get("languages"))
    # 只允许放宽用户"没选"的维度：选了年代就不放年代，选了国别就不放国别。
    if year_picked and country_picked:
        steps = [(True, True, True), (True, False, True)]
        names = ("", "genre")
    elif year_picked:
        steps = [(True, True, True), (True, False, True), (True, False, False)]
        names = ("", "genre", "country")
    elif country_picked:
        steps = [(True, True, True), (False, True, True), (False, False, True)]
        names = ("", "year", "genre")
    elif q.get("genre_mode") == "and" and q.get("genres"):
        steps = [(True, True, True), (True, True, False)]
        names = ("", "country")
    else:
        steps = [(True, True, True), (False, True, True),
                 (False, False, True), (False, False, False)]
        names = ("", "year", "genre", "country")
    rows, relaxed = [], ""
    for i, (uy, ug, uc) in enumerate(steps):
        rows = [m for m in items if _work_match(m, q, uy, ug, uc)]
        if rows:
            relaxed = names[i]
            break
    sort = str(f.get("sortBy") or f.get("sort") or "popularity.desc")
    s = canon_sort(sort)
    if s == "rating":
        # 与 work_brief 的 score5 同源（round 后 5 分制），角标数字严格同序
        rows.sort(key=lambda m: (-round(max(0, min(5, float(m.get("vote_avg") or 0) / 2)), 1),
                                 -(m.get("vote_count") or 0)))
    elif s == "year":
        rows.sort(key=lambda m: -(m.get("year") or 0))
    else:
        rows.sort(key=lambda m: -(m.get("popularity") or 0))
    off = int(f.get("offset", 0) or 0)
    lim = min(int(f.get("limit", 60) or 60), 120)
    # 轻量计数：复用同一套筛选/放宽逻辑，只回 total，不做 work_brief 序列化。
    # 面板内实时预览用，保证与「查看结果」的 total 完全一致。
    if count_only:
        return J({"total": len(rows), "relaxed": relaxed, "channel": channel})
    return J({"items": [work_brief(m, lang) for m in rows[off:off + lim]],
              "total": len(rows), "has_more": off + lim < len(rows),
              "relaxed": relaxed, "channel": channel})


async def alias_ids(env, q):
    """作品别名 → 正 tmdb_id 集合（如「六人行」→[1668]）。快照缺失返回空集。"""
    qq = norm(q)
    if not qq:
        return set()
    try:
        d = await kv_json(env, "work_alias") or {}
    except Exception:
        return set()
    ids = (d.get("alias") or {}).get(qq) or []
    return {int(x) for x in ids if str(x).lstrip("-").isdigit()}


async def works_search(env, q, scope="series", limit=24, offset=0, lang="zh", _shared=None):
    """频道内搜索：本地轻快照精确命中 + 别名命中，TMDB /search/tv 兜底全网。

    2.62-19：_shared 由 unified_search 传入时，别名只查一次、本地标题归一化结果按快照缓存、
    三频道共用同一次 TMDB /search/tv 响应，并在墙钟预算内才发起外部请求。
    """
    shared = _shared if _shared is not None else {}
    deadline = shared.get("deadline")
    if deadline is None:
        deadline = _time.time() + SEARCH_BUDGET_S
        shared["deadline"] = deadline
    qq = norm(q)
    aids = shared.get("aids")
    if aids is None:
        aids = await alias_ids(env, q)   # 别名命中（六人行→1668）
        shared["aids"] = aids
    idx = await _works_idx_rows(env)
    if idx is not None:
        # 2.62-39b：只读 1.33MB 标题索引 + 命中条目所属详情分片（<=0.17MB）
        hits = [(r, int(r[0])) for r in idx
                if r[1] == scope and (qq in (r[2] or "") or qq in (r[3] or "") or int(r[0]) in aids)]
        hits.sort(key=lambda t: (-(t[1] in aids), -(t[0][4] or 0), -(t[0][5] or 0)))
        cards = []
        for _r, mid in hits[offset:offset + limit]:
            row = await _works_card_row(env, mid)
            if row is not None:
                cards.append(_works_row_to_m(row))
        out = [work_brief(m, lang) for m in cards]
    else:
        d = await works_data(env)
        title_rows = _works_title_rows(d)
        hits = [(m, mid) for (m, ncn, norg, mid) in title_rows
                if m.get("type") == scope and (qq in ncn or qq in norg or mid in aids)]
        hits.sort(key=lambda t: (-(t[1] in aids), -(t[0].get("vote_avg") or 0),
                                 -(t[0].get("popularity") or 0)))
        hits = [t[0] for t in hits]
        out = [work_brief(m, lang) for m in hits[offset:offset + limit]]
    web, title_out = [], []
    key = await tmdb_key(env)
    tv_data = shared.get("tv") if "tv" in shared else None
    if "tv" not in shared:
        # 同一请求内只取一次 TMDB /search/tv，三频道共用；超预算/失败不再补发
        if key and q and _time.time() <= deadline:
            try:
                url = ("https://api.themoviedb.org/3/search/tv?api_key=" + key +
                       "&language=" + TMDB_LANG.get(lang, "zh-CN") +
                       "&query=" + quote(q) + "&page=" + str(offset // 20 + 1))
                tv_data = to_py(await (await fetch(url)).json())
            except Exception:
                tv_data = None
        shared["tv"] = tv_data
    if tv_data:
        try:
            data = tv_data
            local = {int(m["tmdb_id"]) for m in out}
            for x in (data.get("results") or []):
                tid = int(x.get("id") or 0)
                if tid in local or tid < 0:
                    continue
                raw_gids = x.get("genre_ids") or []
                if scope == "anime" and 16 not in raw_gids:
                    continue   # 动画频道只收 TMDB Animation(16)，避免日剧被搜成日漫
                if scope == "series" and 16 in raw_gids:
                    continue   # 剧集频道排除动画，避免日漫混进日剧
                if scope == "variety" and not ({10764, 10767} & set(raw_gids)):
                    continue   # 综艺频道只收 Reality / Talk
                gids = [g for g in raw_gids if g in WORK_GENRE_WHITELIST[scope]]
                fake = {"id": tid, "type": scope,
                        "title_cn": x.get("name") or x.get("original_name"),
                        "title_orig": x.get("original_name") or x.get("name"),
                        "year": int((x.get("first_air_date") or "0000")[:4] or 0),
                        "first_air_date": x.get("first_air_date"),
                        "countries": x.get("origin_country") or [],
                        "country_names": [], "langs": [x.get("original_language") or ""],
                        "genre_ids": gids, "genres_cn": [],
                        "vote_avg": round(float(x.get("vote_average") or 0), 1),
                        "vote_count": x.get("vote_count") or 0,
                        "popularity": x.get("popularity") or 0,
                        "poster_path": x.get("poster_path"), "seasons": 0, "episodes": 0}
                b = work_brief(fake, lang)
                # 与电影搜索一致：片名真命中进「片名相关」，其余进「相关推荐」
                cand = norm(b.get("title") or "") + "|" + norm(b.get("title_orig") or "")
                (title_out if (qq in cand or tid in aids) else web).append(b)
                local.add(tid)
                if len(title_out) + len(web) >= limit:
                    break
        except Exception:
            web, title_out = [], []
    return {"exact": out, "title": title_out, "related": web, "total": len(hits),
            "has_more": offset + limit < len(hits), "channel": scope}


async def filter_query(env, f, lang="zh", count_only=False):
    if f.get("channel") in WORK_TYPES:
        return await filter_works(env, f, lang, count_only)
    light, meta, index, _, by_id = await light_ctx(env, lang)
    inv_genre, inv_dim, inv_dec = index["genre"], index["dim"], index["dec"]
    sets = []
    if f.get("genres"):
        gs = [set(inv_genre.get(g, [])) for g in f["genres"]]
        # 题材交集/合集：and=取所有题材共有（交集），or=任一题材命中（合集）
        sets.append(set.intersection(*gs) if f.get("genre_mode") == "and" else set().union(*gs))
    if f.get("decades"):
        ds = [set(inv_dec.get(d, [])) for d in f["decades"]]
        sets.append(set.intersection(*ds) if f.get("decade_mode") == "and" else set().union(*ds))
    for dim, vals in (f.get("dims") or {}).items():
        if vals:
            vs = [set(inv_dim.get(dim + "|" + v, [])) for v in vals]
            dmode = (f.get("dim_modes") or {}).get(dim, "or")
            sets.append(set.intersection(*vs) if dmode == "and" else set().union(*vs))
    ids = set.intersection(*sets) if sets else None
    # 大陆合规：无筛选用 by_id.values()（已在 light_ctx 按 CN 隐藏名单过滤），不用原始 light["items"]
    rows = [by_id[i] for i in ids if i in by_id] if ids is not None else list(by_id.values())
    # 显示 / 不显示「已看 · 不喜欢 · 一般」：按当前用户自己的标记排除，游客或无 mark 时不过滤。
    hide = [s for s in (f.get("hide_states") or []) if s in ("watched", "not_watch", "neutral")]
    if hide and f.get("uid"):
        try:
            marks = await marks_of(env, str(f["uid"]))
            hidden = {int(mid) for mid, rec in marks.items() if rec.get("state") in hide}
            if hidden:
                # 快照影片的唯一键是 tmdb_id（brief() 输出的 id 才映射为 tmdb_id），必须按 tmdb_id 过滤
                rows = [m for m in rows if int(m.get("tmdb_id") or 0) not in hidden]
        except Exception as _he:
            print("filter hide_states failed:", _he)
    # 电影年代：TV 端传 yearRange=[起,止]，此前电影分支只认 decades，
    # 导致「选 2026」被 Spider 硬编码成 2020s+2010s，筛出 201X 的片子。
    bands = f.get("yearBands") or []
    yr = f.get("yearRange") or []
    # 统一年代档位：yearBands 多区间并集，电影/剧集同一口径；一旦传了档位就忽略旧滑块区间，
    # 避免预设「从 2000 年起」与所选档位（如 90年代）叠加成 0 条。
    if bands:
        rows = [m for m in rows if any(
            int(lo) <= (m.get("year") or 0) <= int(hi)
            for lo, hi in bands if lo is not None and hi is not None)]
    elif len(yr) == 2 and yr[0] and yr[1]:
        try:
            ylo, yhi = int(yr[0]), int(yr[1])
            rows = [m for m in rows if ylo <= (m.get("year") or 0) <= yhi]
        except (TypeError, ValueError):
            pass
    lo, hi = f.get("score_min", 0), f.get("score_max", 10)
    if lo > 0 or hi < 10:
        rows = [m for m in rows if lo <= (m.get("_score") or 0) <= hi]
    # 语言矩阵 14 桶（新口径）：命中入库期 lang_tags，多选取合集（OR），一部片可多标签。
    # 语言矩阵 14 桶与地区 11 桶是两个独立维度，维度间 AND；旧 languages（代码）仅作兼容保留。
    if f.get("langTags"):
        rows = [m for m in rows if _lang_matrix_match(f["langTags"], m.get("lang_tags"))]
    elif f.get("languages"):
        rows = [m for m in rows if _langs_match(
            f["languages"],
            m.get("langs") or _REGION_LANGS.get(str(m.get("region") or "").lower(), set()))]
    # 地区维度 11 桶恢复：查询期由 countries 细项推导，region 仅兜底；多选取合集（OR）。
    if f.get("regions"):
        rows = [m for m in rows if _region_group_match(f["regions"], m.get("region"), m.get("countries"))]
    domains = set(f.get("domains") or [])
    # countries 分支仅为兼容旧 TV 端，正常发现请求不会传。
    if f.get("countries") and not domains:
        c2d = {"CN": (1, 2), "HK": (2,), "TW": (2,), "JP": (3,), "KR": (4,),
               "US": (5,), "CA": (5,), "GB": (6,), "UK": (6,), "FR": (6,), "DE": (6,),
               "IN": (9,), "TH": (8,), "VN": (8,), "ID": (8,), "MY": (8,), "SG": (8,),
               "PH": (8,), "MX": (7,), "BR": (7,), "AR": (7,), "CL": (7,), "CO": (7,)}
        for c in f["countries"]:
            domains.update(c2d.get(str(c).upper(), ()))
        if domains:
            rows = [m for m in rows if m.get("domain") in domains]
    # B7：rating/score 按用户可见分（brief 的 score5 = unified_score(m, lang)）排序，
    # 角标数字严格同序；其余排序仍按同池分位，仅 mix/default 用加权分位。
    s = canon_sort(f.get("sort", "mix"))
    if s == "rating":
        key = lambda m: (-visible_score5(m, lang), -(m.get("vote_count") or 0))
    elif s == "year":
        key = lambda m: -(m.get("year") or 0)
    elif s == "hot":
        key = lambda m: -(m.get("p") if m.get("p") is not None else (m.get("vote_count") or 0))
    else:
        key = lambda m: -(0.55 * (m.get("q") if m.get("q") is not None else 0)
                          + 0.45 * (m.get("p") if m.get("p") is not None else 0))
    rows = sorted(rows, key=key)
    off, lim = f.get("offset", 0), f.get("limit", 60)
    if count_only:
        return J({"total": len(rows)})
    dn = domain_names(meta)
    return J({"items": [brief(m, dn, lang) for m in rows[off:off + lim]], "total": len(rows),
              "has_more": off + lim < len(rows)})


async def hot_data(env):
    """热播 + 榜单快照，整站只加载一次。"""
    if "_hot" in CACHE:
        return CACHE["_hot"]
    d = await kv_json(env, "hot")
    CACHE["_hot"] = d
    return d


async def trend_data(env, region):
    """按 region 读取区域趋势快照 trend_{region}；缺表返回 None（回落全局 hot）。"""
    if region not in TREND_REGIONS:
        return None
    ck = "_trend_" + region
    if ck in CACHE:
        return CACHE[ck]
    try:
        d = await kv_json(env, "trend_" + region)
    except (RuntimeError, TypeError, ValueError):
        CACHE[ck] = None
        return None
    if not isinstance(d, dict) or not (d.get("langs") or {}):
        CACHE[ck] = None
        return None
    CACHE[ck] = d
    return d


def trend_groups_of(td, lang):
    """把 trend_{region} 的 langs[界面语言][频道][hot|chart] 归一化为 /v1/hot 的 groups 结构。"""
    langs = td.get("langs") or {}
    key = TREND_LANG_ALIAS.get(str(lang or ""), "")
    if key not in langs:
        key = "zh" if "zh" in langs else ("en" if "en" in langs else next(iter(langs), ""))
    if not key:
        return {}
    layer = langs.get(key) or {}
    region = td.get("region") or ""
    out = {}
    for (ch, kind), gk in TREND_GROUP_MAP.items():
        arr = ((layer.get(ch) or {}).get(kind)) or []
        norm = []
        for x in arr:
            if not isinstance(x, dict):
                continue
            y = dict(x)
            y["channel"] = y.get("channel") or y.get("work_type") or ch
            # 区域趋势已按 region 取，条目无 country_names，打标记豁免后续区域过滤
            y["_trend"] = 1
            y["region"] = y.get("region") or region
            norm.append(y)
        out[gk] = norm
    return out


def merge_trend_groups(base_groups, trend_groups):
    """区域趋势前置插排 + 按 (tmdb_id, work_type) 全局去重补足组数（liu 8246787338 方案 A）。"""
    merged = dict(base_groups)
    for gk, tarr in trend_groups.items():
        barr = merged.get(gk) or []
        seen, rows = set(), []
        for x in tarr:
            sig = (int(x.get("tmdb_id") or 0), str(x.get("work_type") or x.get("channel") or ""))
            if sig[0] and sig not in seen:
                seen.add(sig)
                rows.append(x)
        for x in barr:
            sig = (int(x.get("tmdb_id") or 0), str(x.get("work_type") or x.get("channel") or ""))
            if sig[0] and sig in seen:
                continue
            if sig[0]:
                seen.add(sig)
            rows.append(x)
        merged[gk] = rows
    return merged


def hot_card(x):
    """把 build_hot.py / trend_{region} 的条目转成卡片：id 用负数表示剧/综艺/动画命名空间。"""
    ch = x.get("channel") or x.get("work_type") or "movie"
    tid = int(x.get("tmdb_id") or 0)
    card = {"id": (-tid if tid and ch != "movie" else tid), "tmdb_id": tid,
            "work_type": ch, "title": x.get("title") or "",
            "title_orig": x.get("title_orig") or x.get("title") or "",
            "overview": x.get("overview") or "",
            "genres": x.get("genres") or [],
            "country_names": x.get("country_names") or [],
            # 原语言：前端热播/榜单页按地区筛选（华语/日语/韩语/英语/其它）据此分组
            "lang": str(x.get("lang") or ""),
            "year": x.get("year") or 0,
            "vote_avg": float(x.get("score") or 0), "vote_count": x.get("count") or 0,
            "score_source": x.get("source") or "douban",
            "ratings": [{"source": x.get("source") or "douban",
                         "score": float(x.get("score") or 0), "count": x.get("count") or 0}],
            "poster": x.get("poster") or None, "rank": x.get("rank") or 0,
            "uri": x.get("uri") or ""}
    # trend_* 条目下推原生字段；现有全局 hot 条目无这些字段，契约只增不减
    for k in ("genre_ids", "fetched_at", "window_bucket", "region", "original_language", "langs"):
        if k in x:
            card[k] = x[k]
    return card


def _hot_region_match(x, region):
    """热播地区筛选：与发现页/推荐共用 _region_group_match，按 region+country_names 判定。
    前端 REGION_MATRIX 展开的后端 11 桶码（cn/hk/tw/us/eu/jp/kr/latam/sea/in/other）
    直接走共用算法；旧语言码（zh/ja/ko/en/west）保留兜底兼容历史链接。"""
    if x.get("_trend"):
        return True
    codes = parse_reco_codes(region)
    if codes:
        # 热播条目的 country_names 实为国家代码（如 ['US']），作为 countries 细项传入共用算法。
        return _region_group_match(codes, x.get("region"), x.get("country_names") or x.get("countries"))
    if not region or region == "all":
        return True
    lang = str(x.get("lang") or "").lower()
    cs = {str(c).upper() for c in (x.get("country_names") or [])}
    # 旧语言码兜底（兼容历史链接；新界面不再产生这些值）
    if region in ("cn", "us", "jp", "kr", "other"):
        return _region_group_match([region], x.get("region"), x.get("country_names") or x.get("countries"))
    if region == "zh":
        return lang.startswith("zh") or lang in ("yue", "cn") or bool(cs & {"CN", "TW", "HK"})
    if region == "ja":
        return lang.startswith("ja") or "JP" in cs
    if region == "ko":
        return lang.startswith("ko") or "KR" in cs
    if region in ("en", "west"):
        # 界面对应「欧美」：英语语种 + 美加澳新与欧洲主要国家，按真实 country_names 判定
        western = {"US", "GB", "CA", "AU", "IE", "NZ", "FR", "DE", "ES", "IT", "NL",
                   "SE", "NO", "DK", "FI", "CH", "AT", "BE", "PT", "GR", "PL", "CZ"}
        return lang.startswith("en") or bool(cs & western)
    if region == "other":
        known_l = ("zh", "ja", "ko", "en", "yue", "cn")
        known_c = {"CN", "TW", "HK", "JP", "KR", "US", "GB", "CA", "AU", "IE", "NZ",
                   "FR", "DE", "ES", "IT", "NL", "SE", "NO", "DK", "FI", "CH", "AT",
                   "BE", "PT", "GR", "PL", "CZ"}
        return not (lang.startswith(known_l) or bool(cs & known_c))
    return True


def _sort_items(items, sort):
    """统一排序：default 保留原始顺序；rating 评分、hot 热度、year 新旧（含 new/score 别名）。"""
    # 热播原始条目用 score/count，榜单条目用 rating/popularity，两者都要覆盖
    s = canon_sort(sort)
    if s == "rating":
        return sorted(items, key=lambda x: float(x.get("vote_avg") or x.get("rating") or x.get("score") or 0), reverse=True)
    if s == "hot":
        return sorted(items, key=lambda x: float(x.get("vote_count") or x.get("popularity") or x.get("count") or 0), reverse=True)
    if s == "year":
        return sorted(items, key=lambda x: int(x.get("year") or 0), reverse=True)
    return items


async def hot_list(env, group="", lang="zh", region="", sort="", min_score=0, year_from=0, lang_codes=""):
    """热播：按组返回；支持语言筛选、评分门槛、年份下限与热度/评分/新旧排序。

    年份下限是 discover 口径的时间筛选（基于真实 year 字段），不是 trending 的时间档；
    trending 仍只保留 week 一档，口碑榜走独立 rank 组。
    """
    d = await hot_data(env)
    groups = d.get("groups") or {}
    # 单区域码时融合 trend_{region}（区域趋势前置插排 + 全局去重补足）；缺表/多区域/ALL 回落全局 hot
    td = None
    if region and "," not in str(region) and str(region) in TREND_REGIONS:
        td = await trend_data(env, str(region))
    if td:
        groups = merge_trend_groups(groups, trend_groups_of(td, lang))
    trend_date = (td or {}).get("date")
    trend_region = (td or {}).get("region")
    if group:
        rows = groups.get(group) or []
        rows = [x for x in rows if _hot_region_match(x, region)]
        # 语言筛选：与发现页共用 14 桶 lang_tags，经 reco_lang_match 判定；维度间 AND。
        lc = parse_reco_langs(lang_codes)
        if lc:
            rows = [x for x in rows if reco_lang_match(lc, x)]
        try:
            ms = float(min_score or 0)
        except (TypeError, ValueError):
            ms = 0.0
        if ms > 0:
            rows = [x for x in rows if float(x.get("score") or 0) >= ms]
        try:
            yf = int(year_from or 0)
        except (TypeError, ValueError):
            yf = 0
        if yf > 0:
            rows = [x for x in rows if int(x.get("year") or 0) >= yf]
        rows = _sort_items(rows, sort)
        return J({"group": group, "date": d.get("date"), "trend_date": trend_date,
                  "trend_region": trend_region, "region": region or "all",
                  "min_score": ms, "year_from": yf, "sort": sort or "default", "total": len(rows),
                  "algorithm": d.get("algorithm") or {},
                  "items": [hot_card(x) for x in rows]})
    return J({"date": d.get("date"), "trend_date": trend_date, "trend_region": trend_region,
              "sources": d.get("sources") or [],
              "groups": {k: len(v) for k, v in groups.items()}})


# ------------------------------------------------------------------ B4 搜索热搜
# 数据来源：KV key `hot_search`（由 yingju-m1/pipeline/build_hot_search.py 产出）。
# 规格：#8 8055297252 / 8055380512（数据侧）、#10 8055315263 / 8055384320（端上契约）。
# 口径：区域 11 桶 × 用户语言 6 档；四组（movie/series/variety/anime）各前 10 名；
#       某组无数据 → 该组不写；整体缺数据 → 200 + ready:false，绝不 5xx。
# 说明：热搜 = 用作品标题充当热搜词条（无第三方搜索词榜，仅 TMDB 区域热度数据）。

# 区域桶（11 码）中文显示名：后端下发，端上不维护 region↔文案映射，杜绝 label 写反。
HOT_SEARCH_REGION_LABEL = {
    "cn": "中国内地", "hk": "中国香港", "tw": "中国台湾", "jp": "日本",
    "kr": "韩国", "us": "美国", "eu": "欧洲", "latam": "拉丁美洲",
    "sea": "东南亚", "in": "印度", "other": "其他区域",
}
HOT_SEARCH_LANGS = ("zh", "zh-Hant", "zh-HK", "ja", "ko", "en")
HOT_SEARCH_GROUPS = ("movie", "series", "variety", "anime")
# 前端 key → 区域桶（快照按 11 桶建格；huayu 优先取 cn，其次 hk/tw）
_HOT_SEARCH_REGION_ALIAS = {"huayu": ("cn", "hk", "tw"),
                             "other": ("other", "latam", "sea", "in")}
# CF-IPCountry → 区域桶（服务端判定，前端不可伪造）
_HOT_SEARCH_CC_DIRECT = {"CN": "cn", "HK": "hk", "TW": "tw", "JP": "jp",
                          "KR": "kr", "US": "us", "IN": "in"}
_HOT_SEARCH_CC_EU = {"GB", "IE", "FR", "DE", "IT", "ES", "NL", "BE", "AT", "CH",
                     "SE", "NO", "DK", "FI", "PL", "CZ", "GR", "HU", "RO", "PT"}
_HOT_SEARCH_CC_LATAM = {"BR", "MX", "AR", "CL", "CO", "PE", "VE", "EC", "UY", "BO", "PY"}
_HOT_SEARCH_CC_SEA = {"ID", "TH", "PH", "VN", "MY", "SG", "KH", "LA", "MM", "BN"}


def _hot_search_region_key(raw):
    """region 参数（11 桶码或前端 key）→ 规范区域桶；空/未知 → ""。"""
    r = str(raw or "").strip().lower()
    if not r or r == "all":
        return ""
    if r in HOT_SEARCH_REGION_LABEL:
        return r
    return ""


def _hot_search_lang_key(raw):
    """用户语言 → 快照语言键（6 档白名单）；空/未知 → ""。"""
    l = str(raw or "").strip().lower().replace("_", "-")
    if l in ("zh", "zh-cn", "cn", "chs", "zh-hans"):
        return "zh"
    if l in ("zh-hant", "hant", "zh-tw", "tw", "zh-hant-tw"):
        return "zh-Hant"
    if l in ("zh-hk", "hk", "zh-hant-hk"):
        return "zh-HK"
    if l in ("ja", "ja-jp", "jp", "jpn"):
        return "ja"
    if l in ("ko", "ko-kr", "kr", "kor"):
        return "ko"
    if l in ("en", "en-us", "eng"):
        return "en"
    return ""


def _hot_search_region_from_cc(cc):
    """CF-IPCountry → 区域桶；无法判定 → ""。"""
    c = str(cc or "").strip().upper()
    if not c or c in ("XX", "T1", "ZZ"):
        return ""
    if c in _HOT_SEARCH_CC_DIRECT:
        return _HOT_SEARCH_CC_DIRECT[c]
    if c in _HOT_SEARCH_CC_EU:
        return "eu"
    if c in _HOT_SEARCH_CC_LATAM:
        return "latam"
    if c in _HOT_SEARCH_CC_SEA:
        return "sea"
    return "other"


def _hot_search_cell(data, region, lang, group):
    """取快照格子；兼容 '|' / ':' / '/' 三种分隔写法（以产出方实际 key 为准）。"""
    cells = data.get("data") if isinstance(data, dict) else None
    if not isinstance(cells, dict):
        return None
    for sep in ("|", ":", "/"):
        c = cells.get("%s%s%s%s%s" % (region, sep, lang, sep, group))
        if isinstance(c, dict):
            return c
    for k, v in cells.items():
        parts = str(k).replace(":", "|").replace("/", "|").split("|")
        if len(parts) == 3 and parts[0] == region and parts[1] == lang and parts[2] == group:
            return v if isinstance(v, dict) else None
    return None


def _hot_search_item(x):
    """条目归一：id 正负号沿用既有惯例（movie 正数，其余负数）。"""
    wt = str(x.get("work_type") or "").strip()
    try:
        tid = int(x.get("tmdb_id") or 0)
    except Exception:
        tid = 0
    try:
        wid = int(x.get("id") or 0)
    except Exception:
        wid = 0
    if not wid and tid:
        wid = tid if wt == "movie" else -tid
    title = str(x.get("title") or x.get("keyword") or "")
    try:
        rank = int(x.get("rank") or 0)
    except Exception:
        rank = 0
    return {"keyword": str(x.get("keyword") or title), "title": title,
            "title_orig": str(x.get("title_orig") or ""),
            "work_type": wt, "tmdb_id": tid, "id": wid, "rank": rank,
            "score": x.get("score") or 0, "source": str(x.get("source") or ""),
            "poster": str(x.get("poster") or "")}


async def _hot_search_switch(env):
    """热搜总闸（KV `app:hot_search`，**唯一真源**）。

    语义（fail-closed —— 读不到一律当关）：
      - KV 不存在            → 关闭
      - 读取失败 / 解析失败  → 关闭
      - {"enabled": false}   → 关闭
      - {"enabled": true}    → 打开

    为什么放在服务端、而不是端上编译期常量：
      端上 `hotSearchEnabled` 曾是编译期常量（MainViewModel.kt），改它必须重新出包 +
      用户更新安装才能生效 —— 意味着「开关」实际上关不掉。而热搜的数据源是每日自动
      重建推送的，某天抓取污染时若无法即时下线，只能等下一个版本，代价不可接受。
      改为服务端总闸后：开关状态一条 KV 说了算，**秒级生效，且永远不用再出包**。

    与端上的分工（v2.43.0 起）：
      - 端上 `hotSearchEnabled` 只表示「允许发起 /v1/hot/search 请求」，恒为 true；
      - 是否**渲染**由本总闸决定，端上读响应里的 `enabled` 字段；
      - 老版本（v2.42.0 及以前）本地常量为 false → 根本不请求 → 不受影响。

    运维接口：POST /v1/ops/hot-search {"enabled": true|false}（OPS_KEY 保护）。
    """
    try:
        raw = await env.KV.get("app:hot_search", "text")
        if raw is None:
            return False
        cfg = json.loads(to_py(raw))
        if not isinstance(cfg, dict):
            return False
        return bool(cfg.get("enabled"))
    except Exception:
        return False


async def hot_search_list(env, lang="", region="", limit=10, token="", cc="", accept_lang=""):
    """B4 搜索热搜：GET /v1/hot/search?lang=&region=&limit=10。

    区域优先级：显式参数 → 登录画像 preferred_regions[0] → CF-IPCountry → cn。
    语言优先级：显式参数 → 登录画像 ui_lang → Accept-Language → zh。
    缺数据一律 200 + ready:false（不抛异常、不 5xx）。
    服务端总闸（KV `app:hot_search`）关闭时同样返回 200 + ready:false + enabled:false。
    """
    # 服务端总闸：关闭时不读快照、不查画像，直接返回 ready:false（端上整块不渲染）
    if not await _hot_search_switch(env):
        return J({"ready": False, "enabled": False, "date": "", "lang": lang or "zh",
                  "region": region or "cn", "region_label": "", "stale_days": 0,
                  "groups": {}, "reason": "server switch off"})

    try:
        lim = int(limit or 10)
    except Exception:
        lim = 10
    lim = max(1, min(lim, 10))

    try:
        d = await kv_json(env, "hot_search")
    except Exception:
        d = {}
    if not isinstance(d, dict):
        d = {}

    prof_region, prof_lang = "", ""
    if token:
        try:
            u = await session_user(env, token)
            if u:
                t = await taste_of(env, u["id"])
                regs = t.get("preferred_regions") or []
                if regs:
                    prof_region = _hot_search_region_key(regs[0])
                prof_lang = _hot_search_lang_key(t.get("ui_lang") or "")
        except Exception:
            prof_region, prof_lang = "", ""

    lb = (_hot_search_lang_key(lang) or prof_lang
          or _hot_search_lang_key(accept_lang) or "zh")
    rb = (_hot_search_region_key(region) or prof_region
          or _hot_search_region_from_cc(cc) or "cn")

    groups = {}
    for grp in HOT_SEARCH_GROUPS:
        cell = None
        for cand in _HOT_SEARCH_REGION_ALIAS.get(region, ()) or ():
            cell = _hot_search_cell(d, cand, lb, grp)
            if cell:
                break
        if not cell:
            cell = _hot_search_cell(d, rb, lb, grp)
        if not cell:
            continue
        items = []
        for x in (cell.get("items") or [])[:lim]:
            if not isinstance(x, dict):
                continue
            it = _hot_search_item(x)
            if it["title"] or it["keyword"]:
                items.append(it)
        if not items:
            continue
        items.sort(key=lambda i: i["rank"] or 0)
        groups[grp] = {"total": len(items), "items": items}

    stale = 0
    ds = str(d.get("date") or "")
    m = re.match(r"\d{4}-\d{2}-\d{2}", ds)
    if m:
        try:
            ts = _time.mktime(_time.strptime(m.group(0), "%Y-%m-%d"))
            stale = max(0, int((_time.time() - ts) / 86400))
        except Exception:
            stale = 0

    resp = {"ready": bool(groups), "enabled": True, "date": ds, "lang": lb, "region": rb,
            "region_label": HOT_SEARCH_REGION_LABEL.get(rb, "其他区域"),
            "stale_days": stale, "groups": groups}
    if not region and not lang:
        # 探活：不带参数时附能力清单（regions / langs / groups 清单）
        resp["regions"] = list(HOT_SEARCH_REGION_LABEL.keys())
        resp["langs"] = list(HOT_SEARCH_LANGS)
        resp["groups_available"] = list(HOT_SEARCH_GROUPS)
    return J(resp)


async def _chart_enrich_ctx(env):
    """2.52-4：榜单补全上下文（候选轻表 1MB + 详情简介表，均只读既有 KV，缺失则降级）。
    返回 (title→(tmdb_id, poster_path), works_detail)。结果按 isolate 缓存。"""
    if "_chart_enrich" in CACHE:
        return CACHE["_chart_enrich"]
    title_map, detail = {}, {}
    try:
        tl = await kv_json(env, "taste_light")
        for m in (tl.get("items") or []):
            tid = int(m.get("tmdb_id") or 0)
            if not tid:
                continue
            rec = (tid, m.get("poster_path"))
            for t in (m.get("title_cn"), m.get("title_orig")):
                k = norm(t or "")
                if k and k not in title_map:
                    title_map[k] = rec
    except Exception:
        pass
    try:
        d = await kv_json(env, "works_detail")
        if isinstance(d, dict):
            detail = d
    except Exception:
        pass
    # 读取失败（KV 暂不可用/未构建）时不写缓存，避免整个 isolate 生命周期一直缺补全
    if title_map or detail:
        CACHE["_chart_enrich"] = (title_map, detail)
    return title_map, detail


async def _enrich_chart_items(env, items):
    """榜单条目补 overview 与可达海报：抖音/豆瓣图床直连 418 的换 TMDB 图，IMDb 缺图回填。"""
    if not items:
        return items
    try:
        title_map, detail = await _chart_enrich_ctx(env)
    except Exception:
        return items
    out = []
    for x in items:
        y = dict(x)
        try:
            sid = str(y.get("id") or "")
            title_key = norm(y.get("title") or "")
            rec = title_map.get(title_key)
            tl_tid = int(rec[0]) if rec else 0
            if not y.get("overview"):
                syn = None
                if detail:
                    direct = detail.get(sid)
                    if isinstance(direct, dict):
                        syn = direct.get("synopsis")
                    if not syn and tl_tid:
                        ref = detail.get("m%d" % tl_tid)
                        if isinstance(ref, dict):
                            syn = ref.get("synopsis")
                if syn:
                    y["overview"] = str(syn)[:240]
            pu = str(y.get("poster_url") or "")
            if (not pu or "doubanio.com" in pu) and rec and rec[1]:
                y["poster_url"] = TMDB_IMG + str(rec[1])
        except Exception:
            pass
        out.append(y)
    return out


async def charts_list(env, key="", sort=""):
    """具名榜单（设计书 §4 / works_master 产出）。key 缺省返回全部榜单字典。"""
    d = await kv_json(env, "charts")
    charts = d.get("charts") or {}
    if key:
        c = charts.get(key)
        if not c:
            return J({"error": "unknown chart"}, 404)
        items = _sort_items(c.get("items") or [], sort)
        try:
            items = await _enrich_chart_items(env, items)
        except Exception:
            pass
        return J({"key": key, "title": c.get("title"), "count": c.get("count"),
                  "note": c.get("note"), "sort": sort or "default", "items": items})
    return J({"date": (d.get("meta") or {}).get("date"),
              "charts": {k: {"title": v.get("title"), "count": v.get("count")} for k, v in charts.items()}})


async def works_master_get(env, q="", vtype="", limit=60, offset=0, eligible_only=True):
    """统一作品主数据只读查询（设计书 §1）。按 id/标题/类型筛选，eligible 默认只取达标。"""
    d = await kv_json(env, "works_master")
    items = d.get("items") or []
    if eligible_only:
        items = [x for x in items if x.get("eligible")]
    if vtype:
        items = [x for x in items if x.get("type") == vtype]
    if q:
        ql = q.lower()
        items = [x for x in items if ql in str(x.get("title") or "").lower()
                 or ql in str(x.get("original_title") or "").lower()]
    total = len(items)
    limit = min(int(limit), 120)
    page = items[offset:offset + limit]
    # 简介按需从详情表补回（详情表单拆，避免主表 25MB 冷启动超时）
    if page:
        try:
            det = await kv_json(env, "works_detail")
            for x in page:
                if x.get("id") in det:
                    x["synopsis"] = det[x["id"]].get("synopsis")
        except Exception:
            pass
    return J({"total": total, "limit": limit, "offset": offset,
              "meta": d.get("meta"), "items": page})


async def filter_facets(env):
    meta = await kv_json(env, "meta")
    out = {"题材": {}, "题材子类": {}, "域": {}, "年代": {}, "体验": {}, "total": meta.get("total", 0)}
    for k, v in meta.get("gdist", {}).items():
        dim, code = k.split("|", 1)
        if dim in out and isinstance(out[dim], dict):
            out[dim][code] = v
    for code, n in meta.get("subdist", {}).items():
        out["题材子类"][code] = n
    for dim, vals in meta.get("experience", {}).items():
        out["体验"][dim] = {v["code"]: v["n"] for v in vals}
    return J(out)


async def filter_options(env):
    light, meta, _, _, _ = await light_ctx(env, "zh")
    return J({"genres": sorted({g for m in light["items"] for g in m.get("_gs", [])}),
              "subs": {}, "domains": meta.get("domains", []),
              "decades": meta.get("decades", []),
              "langMatrix": list(LANG_MATRIX),
              "langCounts": meta.get("lang_matrix", {}),
              "experience": meta.get("experience", {}), "counts": meta.get("counts", {})})


GENRE_CN = {28: "动作", 12: "冒险", 16: "动画", 35: "喜剧", 80: "犯罪", 99: "纪录片",
            18: "剧情", 10751: "家庭", 14: "奇幻", 36: "历史", 27: "恐怖", 10402: "音乐",
            9648: "悬疑", 10749: "爱情", 878: "科幻", 10770: "电视电影", 53: "惊悚",
            10752: "战争", 37: "西部"}


async def person_search(env, q, limit=10, lang="zh"):
    """人物本体搜索（轻量）：只调 TMDB search/person + KV 缓存 6h，不加载任何全量快照。
    与 /v1/search 完全解耦，避免 scope=all 四路并发 CPU 超限。失败返回空列表不报错。"""
    q = (q or "").strip()
    if not q:
        return J({"persons": [], "query": q})
    ck = "psearch:%s:%s" % (lang, hashlib.md5(q.encode("utf-8")).hexdigest()[:12])
    try:
        cached = await env.KV.get(ck, "text")
        if cached:
            return J(to_py(cached))
    except Exception:
        pass
    key = await tmdb_key(env)
    if not key:
        return J({"persons": [], "query": q, "source": "none"})
    persons = []
    try:
        u = ("https://api.themoviedb.org/3/search/person?api_key=" + key +
             "&language=" + TMDB_LANG.get(lang, "zh-CN") +
             "&query=" + quote(q) + "&page=1")
        d = to_py(await (await fetch(u)).json())
        for x in (d.get("results") or [])[:limit]:
            pid = x.get("id")
            if not pid:
                continue
            pp = x.get("profile_path")
            persons.append({"tmdb_id": int(pid), "name": x.get("name") or "",
                "role": x.get("known_for_department") or "演员",
                "profile": ((TMDB_IMG + pp) if pp else None),
                "known_for": [y.get("title") or y.get("name") for y in (x.get("known_for") or [])[:3]],
                "kind": "person", "source": "tmdb"})
    except Exception:
        pass
    out = {"persons": persons, "query": q, "source": "tmdb" if persons else "none"}
    try:
        await env.KV.put(ck, json.dumps(out, ensure_ascii=False), {"expirationTtl": 21600})
    except Exception:
        pass
    return J(out)


# 出生地末段（英文国家名）→ 中文国籍。TMDB 的 place_of_birth 恒为英文，
# 界面不展示英文出生地；能识别国家就写中文国籍，识别不到则留空由前端只写已知信息。
PERSON_COUNTRY_ZH = {
    "usa": "美国", "u.s.a.": "美国", "united states": "美国", "us": "美国", "america": "美国",
    "canada": "加拿大", "mexico": "墨西哥", "brazil": "巴西", "argentina": "阿根廷",
    "united kingdom": "英国", "uk": "英国", "england": "英国", "scotland": "英国", "ireland": "爱尔兰",
    "france": "法国", "germany": "德国", "italy": "意大利", "spain": "西班牙", "portugal": "葡萄牙",
    "netherlands": "荷兰", "belgium": "比利时", "switzerland": "瑞士", "austria": "奥地利",
    "sweden": "瑞典", "norway": "挪威", "denmark": "丹麦", "finland": "芬兰", "iceland": "冰岛",
    "poland": "波兰", "russia": "俄罗斯", "czech republic": "捷克", "greece": "希腊",
    "turkey": "土耳其", "israel": "以色列", "egypt": "埃及", "south africa": "南非",
    "china": "中国", "hong kong": "中国香港", "taiwan": "中国台湾", "macau": "中国澳门", "macao": "中国澳门",
    "japan": "日本", "south korea": "韩国", "korea": "韩国", "north korea": "朝鲜",
    "india": "印度", "thailand": "泰国", "vietnam": "越南", "indonesia": "印度尼西亚",
    "singapore": "新加坡", "malaysia": "马来西亚", "philippines": "菲律宾", "australia": "澳大利亚",
    "new zealand": "新西兰", "ukraine": "乌克兰", "romania": "罗马尼亚", "hungary": "匈牙利",
}


def nationality_from_place(place):
    """从英文出生地末段解析中文国籍；无法识别返回空串。"""
    if not place:
        return ""
    parts = [p.strip().lower().replace(".", "").rstrip() for p in str(place).split(",") if p.strip()]
    for seg in reversed(parts):
        if seg in PERSON_COUNTRY_ZH:
            return PERSON_COUNTRY_ZH[seg]
        # 处理 "Los Angeles, CA, USA" 之类末段缩写之外的写法
        for key, val in PERSON_COUNTRY_ZH.items():
            if seg.endswith(" " + key) or seg == key:
                return val
    return ""


# ------------------------------------------------------------------ 人物页作品分类 / 出演身份
# 问题：TMDB combined_credits 把剧集(Scripted)、综艺(Reality/Talk)全塞在 media_type=tv，
# 且 character/order/episode_count 被 tmdb_brief 丢弃，导致人物页"电视剧"栏混进脱口秀做客、
# 且看不出主演/客串。修复口径（不瞎猜，优先用本地已校验分类）：
#   1) 综艺/剧集：先按本地 works_tv 快照的 type（with_type=3|5 综艺 / 4 剧集，构建时已校验）反查；
#      快照未收录的再用 TMDB genre_ids {10764 Reality,10767 Talk} 兜底。
#   2) 出演身份：用 TMDB character/order/episode_count 派生 self/lead/support/guest/unknown。
VARIETY_GENRE_IDS = {10764, 10767}  # TMDB: Reality / Talk


def _tv_type_map(env):
    """tmdb_id -> 本地已校验的 type（series/variety/anime）；整站缓存。"""
    if "_tv_type_map" in CACHE:
        return CACHE["_tv_type_map"]
    m = {}
    try:
        d = CACHE.get("_works_tv") or {}
        for x in (d.get("items") or []):
            t = x.get("type")
            if t:
                m[int(x.get("id") or 0)] = t
    except Exception:
        pass
    CACHE["_tv_type_map"] = m
    return m


_SELF_CHARS = {"self", "himself", "herself", "themselves", "自己", "本人", "他自己", "她自己"}


def appearance_of(x, work_type):
    """从 TMDB cast 条目派生出演身份，返回 (code, character, order, episode_count)。
    code: self 本人出镜 / lead 主演 / support 配角 / guest 客串 / unknown 未知。
    只给可判定的信心档，拿不准一律 unknown，不编造。"""
    ch = str(x.get("character") or "").strip()
    low = ch.lower()
    order = x.get("order")
    eps = x.get("episode_count")
    is_self = (low in _SELF_CHARS or low.startswith("self as ") or
               low.startswith("self - ") or " (self)" in low or "（本人）" in ch)
    if is_self:
        return "self", ch, order, eps
    try:
        order = int(order) if order is not None else None
    except Exception:
        order = None
    try:
        eps = int(eps) if eps is not None else None
    except Exception:
        eps = None
    if work_type in ("series", "variety") and eps == 1 and (order is None or order > 2):
        return "guest", ch, order, eps
    if order is not None and order <= 2:
        return "lead", ch, order, eps
    if order is not None and 3 <= order <= 9:
        return "support", ch, order, eps
    return "unknown", ch, order, eps


def tv_work_type(x, tm):
    """判定一条 tv cast 是 series / variety / anime：本地已校验分类优先，TMDB genre 兜底。"""
    tid = int(x.get("id") or 0)
    if tid in tm:
        return tm[tid]
    gids = set(x.get("genre_ids") or [])
    if gids & VARIETY_GENRE_IDS:
        return "variety"
    return "series"


async def person_detail(env, pid, lang="zh"):
    """人物详情（TMDB 风格）：个人信息＋简介＋代表作。KV 缓存 24h，避免每次冷加载全量快照。
    中文 biography 缺失时回退英文；代表作优先本地库命中（可点开详情），其余标 source=tmdb。
    v4：作品按 movie/series/variety 精确分类，并带出演身份标签。
    """
    pid = int(pid or 0)
    if not pid:
        return J({"error": "缺少人物 id"}, 400)
    ck = "person:v4:%d:%s" % (pid, lang)
    try:
        cached = await env.KV.get(ck, "text")
        if cached:
            return J(to_py(cached))
    except Exception:
        pass
    key = await tmdb_key(env)
    if not key:
        return J({"error": "人物详情暂不可用"}, 503)
    langs = [TMDB_LANG.get(lang, "zh-CN")]
    if "en-US" not in langs:
        langs.append("en-US")
    per = {}
    for lg in langs:
        try:
            u = ("https://api.themoviedb.org/3/person/" + str(pid) +
                 "?api_key=" + key + "&language=" + lg)
            d = to_py(await (await fetch(u)).json())
            if not d or d.get("success") is False:
                continue
            if not per:
                per = d
            if d.get("biography"):
                per = d
                break
        except Exception:
            continue
    if not per:
        return J({"error": "未找到该人物"}, 404)
    light, meta, index, _, by_id = await light_ctx(env, lang)
    dn = domain_names(meta)
    tm = _tv_type_map(env)
    credits = []
    try:
        u = ("https://api.themoviedb.org/3/person/" + str(pid) + "/combined_credits"
             "?api_key=" + key + "&language=" + langs[0])
        cd = to_py(await (await fetch(u)).json())
        movies, tvs = [], []
        for x in (cd.get("cast") or []):
            tid = int(x.get("id") or 0)
            if not tid or not (x.get("title") or x.get("name")):
                continue
            is_tv = (x.get("media_type") == "tv") or bool(x.get("first_air_date"))
            (tvs if is_tv else movies).append(x)
        movies.sort(key=lambda x: -(x.get("vote_count") or 0))
        tvs.sort(key=lambda x: -(x.get("vote_count") or 0))
        # 电影：沿用 TMDB brief（命中本地库可点开详情），带出演身份。
        for x in movies[:12]:
            c = tmdb_brief(x, by_id, dn)
            c["work_type"] = "movie"
            ap, ch, order, eps = appearance_of(x, "movie")
            c.update({"appearance": ap, "character": ch, "cast_order": order, "episodes": eps})
            credits.append(c)
        # 剧集 / 综艺：本地已校验分类优先（series|variety|anime），TMDB genre 兜底。
        # 传空 by_id 避免 tv id 与本地电影 id 碰撞误命中；id 保留正数供前端拼剧集详情负 id。
        for x in tvs[:18]:
            wt = tv_work_type(x, tm)
            y = dict(x)
            y["title"] = x.get("name") or x.get("original_name")
            y["original_title"] = x.get("original_name")
            y["release_date"] = x.get("first_air_date")
            c = tmdb_brief(y, {}, dn)
            c["work_type"] = wt
            ap, ch, order, eps = appearance_of(x, wt)
            c.update({"appearance": ap, "character": ch, "cast_order": order, "episodes": eps})
            credits.append(c)
    except Exception:
        pass
    out = {
        "id": pid,
        "name": per.get("name") or "",
        "profile": ((TMDB_IMG.replace("w342", "w500") + per["profile_path"])
                    if per.get("profile_path") else None),
        "biography": per.get("biography") or "",
        "birthday": per.get("birthday") or "",
        "deathday": per.get("deathday") or "",
        "place_of_birth": per.get("place_of_birth") or "",
        # 出生地恒为英文，界面不直接展示；解析出的中文国籍供前端展示。
        "nationality": nationality_from_place(per.get("place_of_birth")),
        "gender": per.get("gender") or 0,
        "also_known_as": [str(a) for a in (per.get("also_known_as") or [])][:8],
        "known_for_department": per.get("known_for_department") or "",
        "credits": credits,
        "lang": lang,
        "source": "tmdb",
    }
    try:
        await env.KV.put(ck, json.dumps(out, ensure_ascii=False),
                         {"expirationTtl": 86400})
    except Exception:
        pass
    return J(out)


async def tmdb_key(env):
    raw = await env.KV.get("tmdb_key", "text")
    if not raw:
        return ""
    try:
        return str(json.loads(to_py(raw)) or "")
    except Exception:
        return ""


def tmdb_brief(x, by_id, dn, lang="zh"):
    tid = int(x.get("id") or 0)
    if _cn_hidden(tid):
        return blocked_card(tid)
    if tid in by_id:
        out = brief(by_id[tid], dn, lang)
    else:
        pp = x.get("poster_path")
        out = {"id": tid, "title": x.get("title") or x.get("original_title"),
               "title_orig": x.get("original_title"), "year": int((x.get("release_date") or "0000")[:4] or 0),
               "domain": None, "domain_name": "全网", "vote_avg": round(x.get("vote_average") or 0, 1),
               "vote_count": x.get("vote_count"), "genres": [GENRE_CN[g] for g in (x.get("genre_ids") or []) if g in GENRE_CN],
               "poster": (TMDB_IMG + pp) if pp else None, "runtime": None}
    out["source"] = "tmdb"
    out["in_library"] = tid in by_id
    return out


# 2.62-19：搜索 CPU/内存预算（秒，墙钟）。搜索路径曾因每请求解析 light+index+tags+people
# （~27MB JSON）与三路 works_search 重复扫描触发 1102/1101。现在 tags 完全不解析、index 与 people
# 首次解析后压成紧凑缓存，外部 TMDB 补全超过预算即跳过（只返回本地结果，不报错）。
SEARCH_BUDGET_S = 1.8


# 2.62-19b：slim 快照（数据侧 _build_search_slim.py 生成，KV 直读）。电影搜索只需卡片字段
# 与归一化片名，不需要整份 light(10.6MB→解析约 47MB)、index(4.5MB→32MB)、people(4MB→39MB)。
SLIM_KEYS = {"zh": "light_slim", "hant": "light_slim_hant", "en": "light_slim_en",
             "ja": "light_slim_ja", "ko": "light_slim_ko"}
SLIM_FIELDS = ("tmdb_id", "title_cn", "title_orig", "year", "domain", "vote_avg", "vote_count",
               "douban_score", "poster_path", "_gs", "runtime", "region", "countries",
               "lang_tags", "_score", "_n_cn", "_n_orig")


def _slim_row_to_m(row):
    """slim 数组行 → 与 light item 兼容的字典（brief/unified_score 直接可用）。"""
    return {"tmdb_id": row[0], "title_cn": row[1], "title_orig": row[2], "year": row[3],
            "domain": row[4], "vote_avg": row[5], "vote_count": row[6], "douban_score": row[7],
            "poster_path": row[8], "_gs": row[9], "runtime": row[10], "region": row[11],
            "countries": row[12], "lang_tags": row[13], "_score": row[14],
            "_n_cn": row[15], "_n_orig": row[16]}


class _SlimMap:
    """tmdb_id → slim 行的只读映射；取用时才转字典，避免为 2 万多条建整份 dict。"""
    __slots__ = ("rows", "idx")

    def __init__(self, rows):
        self.rows = rows
        self.idx = {r[0]: r for r in rows}

    def __contains__(self, k):
        return k in self.idx

    def __len__(self):
        return len(self.idx)

    def __getitem__(self, k):
        return _slim_row_to_m(self.idx[k])

    def get(self, k, default=None):
        r = self.idx.get(k)
        return _slim_row_to_m(r) if r is not None else default


async def _slim_ctx(env, lang="zh"):
    """2.62-19b：电影搜索上下文=(rows, _SlimMap)。KV 缺 slim 键时回退旧 light 快照派生。"""
    code = LANG_KEY.get(lang or "zh", "zh")
    ck = "_mslim_" + code
    if ck in CACHE:
        return CACHE[ck]
    key = SLIM_KEYS.get(code) or "light_slim"
    rows = None
    try:
        raw = to_py(await env.KV.get(key, "text"))
        if raw:
            d = json.loads(raw)
            if isinstance(d, dict) and isinstance(d.get("rows"), list):
                rows = d["rows"]
    except Exception:
        rows = None
    if rows is None:
        light = await kv_json(env, snap("light", lang))
        rows = [[m.get(k) for k in SLIM_FIELDS] for m in (light.get("items") or [])]
    out = (rows, _SlimMap(rows))
    CACHE[ck] = out
    return out


# 2.62-39c：电影搜索专用「标题索引 + 按 id 分片详情」，避免 light_slim(~27MB) 与
# 其它端点已常驻的大快照叠加触发 1102。索引 1.13MB，详情分片最大 0.14MB，LRU 4 片。
LIGHT_IDX_SHARDS = 32
_LIGHT_CARD_CACHE = {}


async def _light_idx_rows(env):
    ent = CACHE.get("_light_idx_rows")
    if ent is not None:
        return ent
    try:
        raw = to_py(await env.KV.get("light_idx", "text"))
        if raw:
            rows = (json.loads(raw) or {}).get("rows") or []
            if rows:
                CACHE["_light_idx_rows"] = rows
                return rows
    except Exception:
        pass
    return None


def _light_card_row_sync(tid):
    h = abs(int(tid)) % LIGHT_IDX_SHARDS
    rows = _LIGHT_CARD_CACHE.get(h)
    return rows.get(int(tid)) if rows is not None else None


async def _prefetch_light_cards(env, tids):
    hs = sorted({abs(int(t)) % LIGHT_IDX_SHARDS for t in tids if t})
    for h in hs:
        if h in _LIGHT_CARD_CACHE:
            continue
        try:
            raw = to_py(await env.KV.get("light_card_%d" % h, "text"))
        except Exception:
            continue
        if not raw:
            continue
        rows = {int(r[0]): r for r in ((json.loads(raw) or {}).get("rows") or [])}
        if len(_LIGHT_CARD_CACHE) >= 16:
            _LIGHT_CARD_CACHE.pop(next(iter(_LIGHT_CARD_CACHE)))
        _LIGHT_CARD_CACHE[h] = rows


class _LightCardIndex:
    __slots__ = ()

    def get(self, tid):
        return _light_card_row_sync(tid)


class _LightMapView:
    """与 _SlimMap 同接口，但按 tid 惰性读分片，不整份常驻 21,610 行。"""
    __slots__ = ("idx",)

    def __init__(self, env):
        self.idx = _LightCardIndex()

    def __contains__(self, k):
        return self.idx.get(k) is not None

    def __getitem__(self, k):
        r = self.idx.get(k)
        return _slim_row_to_m(r) if r is not None else None

    def get(self, k, default=None):
        r = self.idx.get(k)
        return _slim_row_to_m(r) if r is not None else default


async def _people_slim(env):
    """2.62-19b：影人→作品 紧凑行 name_lower\tname\trole\tids，逐行按需匹配，不解析 people 大字典。"""
    if "_people_slim" in CACHE:
        return CACHE["_people_slim"]
    try:
        raw = to_py(await env.KV.get("people_slim", "text"))
    except Exception:
        raw = ""
    lines = raw.split("\n") if raw else []
    CACHE["_people_slim"] = lines
    return lines


# 2.62-39b：搜索专用「标题索引 + 按 id 分片详情」，避免 scope=all 同时解析
# light_slim(~27MB) 与 works_tv 全量(~44MB) 叠加触发 1102。索引 1.33MB，
# 详情分片最大 0.17MB，LRU 4 片控内存；缺键时回退旧 works_data 路径。
WORKS_IDX_SHARDS = 32
WORKS_CARD_FIELDS = ("id", "type", "title_cn", "title_orig", "year", "first_air_date",
                     "countries", "country_names", "langs", "lang_tags", "vote_avg", "vote_count",
                     "popularity", "poster_path", "seasons", "episodes", "score_source",
                     "ratings", "genre_ids", "genres_cn")
_WORKS_CARD_CACHE = {}


def _works_row_to_m(row):
    return {k: row[i] for i, k in enumerate(WORKS_CARD_FIELDS) if i < len(row)}


async def _works_idx_rows(env):
    ent = CACHE.get("_works_idx_rows")
    if ent is not None:
        return ent
    try:
        raw = to_py(await env.KV.get("works_tv_idx", "text"))
        if raw:
            rows = (json.loads(raw) or {}).get("rows") or []
            if rows:
                CACHE["_works_idx_rows"] = rows
                return rows
    except Exception:
        pass
    return None


async def _works_card_row(env, mid):
    h = abs(int(mid)) % WORKS_IDX_SHARDS
    rows = _WORKS_CARD_CACHE.get(h)
    if rows is None:
        raw = to_py(await env.KV.get("works_tv_card_%d" % h, "text"))
        if not raw:
            return None
        rows = {int(r[0]): r for r in ((json.loads(raw) or {}).get("rows") or [])}
        if len(_WORKS_CARD_CACHE) >= 4:
            _WORKS_CARD_CACHE.pop(next(iter(_WORKS_CARD_CACHE)))
        _WORKS_CARD_CACHE[h] = rows
    return rows.get(int(mid))


def _works_title_rows(d):
    """2.62-19：works_tv 标题归一化结果随快照缓存，避免每次搜索对全量条目重复 norm（NFKC+正则）。"""
    items = d.get("items") or []
    ent = CACHE.get("_works_title_rows")
    if ent and ent[0] == len(items) and ent[1] is items:
        return ent[2]
    rows = [(m, norm(m.get("title_cn")), norm(m.get("title_orig")), int(m.get("id") or 0))
            for m in items]
    CACHE["_works_title_rows"] = (len(items), items, rows)
    return rows


# ---------------------------------------------------------------- GET /v1/similar（2.62-24 P0-2）
# 只读接口：按 tmdb_id 查 sim_{work_type}_{lang} 映射表，按 score 降序返回相似作品。
# 严禁暴露 KV 凭证或整桶下发；仅返回 {tmdb_id, work_type, score, raw_sim}。
# 无匹配/缺桶 → 200 []；参数非法 → 400。名称/海报由调用方按 tmdb_id 自行联查 works_tv。
SIM_WORK_TYPES = ("movie", "series", "anime", "variety")
SIM_LANG_ALIASES = {
    "zh": "hans", "zh-cn": "hans", "zh-hans": "hans", "hans": "hans", "cn": "hans",
    "zh-hant": "hant", "zh-tw": "hant", "hant": "hant",
    "zh-hk": "yue", "yue": "yue",
    "ja": "ja", "ko": "ko", "hi": "hi", "th": "th", "en": "en", "es": "es",
    "fr": "fr", "de": "de", "it": "it", "ru": "ru", "other": "other",
}
SIMX_CACHE_MAX = 3   # isolate 内最近使用的分片数（单分片 <=0.4MB）


def _sim_lang_bucket(lang):
    k = str(lang or "zh").strip().lower().replace("_", "-")
    return SIM_LANG_ALIASES.get(k)


async def _simx_rows(env, base, tid):
    """2.62-24b：sim 表由数据侧切成 simx_* 小分片（_build_sim_slim.py）。直读整桶 14~20MB 会 1102。
    base 形如 simx_movie_en：先读几百字节清单拿分片数 n，再按 abs(tid)%n 只读一个小分片。"""
    mc = CACHE.get("_simx_meta")
    if mc is None:
        mc = {}
        CACHE["_simx_meta"] = mc
    n = mc.get(base)
    if n is None:
        n = 1
        try:
            raw = to_py(await env.KV.get(base, "text"))
            if raw:
                md = json.loads(raw)
                if isinstance(md, dict):
                    n = int(md.get("n") or 1)
                    if n < 1:
                        n = 1
        except Exception:
            n = 1
        mc[base] = n
    skey = "%s_%d" % (base, abs(int(tid)) % n)
    lru = CACHE.get("_simx_lru")
    if lru is None:
        lru = {}
        CACHE["_simx_lru"] = lru
    if skey in lru:
        rows = lru.pop(skey)
        lru[skey] = rows
        return rows
    rows = {}
    try:
        raw = to_py(await env.KV.get(skey, "text"))
        if raw:
            d = json.loads(raw)
            if isinstance(d, dict) and isinstance(d.get("rows"), dict):
                rows = d["rows"]
    except Exception:
        rows = {}
    lru[skey] = rows
    while len(lru) > SIMX_CACHE_MAX:
        lru.pop(next(iter(lru)))
    return rows


async def similar_get(env, tmdb_id_s="", work_type_s="", lang_s="", limit_s=""):
    """GET /v1/similar：返回相似作品 JSON 数组（score 降序）；无匹配/缺桶 200 []，参数非法 400。"""
    try:
        tid = abs(int(str(tmdb_id_s).strip()))
    except (TypeError, ValueError):
        return J({"detail": "bad tmdb_id"}, 400)
    if tid <= 0:
        return J({"detail": "bad tmdb_id"}, 400)
    wt = str(work_type_s or "movie").strip().lower()
    if wt not in SIM_WORK_TYPES:
        return J({"detail": "bad work_type"}, 400)
    lb = _sim_lang_bucket(lang_s)
    if lb is None:
        return J({"detail": "bad lang"}, 400)
    ls = "" if limit_s is None else str(limit_s).strip()
    if ls == "":
        limit = 10
    else:
        try:
            limit = int(ls)
        except (TypeError, ValueError):
            return J({"detail": "bad limit"}, 400)
        if limit < 1:
            return J({"detail": "bad limit"}, 400)
        limit = min(limit, 30)
    rows = await _simx_rows(env, "simx_%s_%s" % (wt, lb), tid)
    row = rows.get(str(tid))
    if row is None:
        # anime 等桶内键可能带 TV 命名空间符号（负 tmdb_id），按相反符号反查
        row = rows.get(str(-tid))
    if not row:
        return J([])
    # 构建期每行已按 score 降序截前 30；这里再兜底排序并截 limit
    row = sorted(row, key=lambda r: (-(r[1] or 0), r[0]))[:limit]
    return J([{"tmdb_id": r[0], "work_type": wt, "score": r[1], "raw_sim": r[2]} for r in row])


async def search(env, q, limit=24, offset=0, lang="zh", _shared=None):
    shared = _shared if _shared is not None else {}
    deadline = shared.get("deadline")
    if deadline is None:
        deadline = _time.time() + SEARCH_BUDGET_S
        shared["deadline"] = deadline
    # 2.62-39c：优先读 1.13MB 标题索引 + 命中详情分片；缺键回退 2.62-19b slim 紧凑表。
    idx = await _light_idx_rows(env)
    if idx is not None:
        rows, by_id = [], _LightMapView(env)
    else:
        rows, by_id = await _slim_ctx(env, lang)
    meta = await kv_json(env, "meta")
    dn = domain_names(meta)
    qq, ql = norm(q), q.strip().lower()
    aids = shared.get("aids")
    if aids is None:
        aids = await alias_ids(env, q)
        shared["aids"] = aids
    exact_rows, title_rows, blocked_hits = [], [], []
    seen_ids = set()
    if qq:
        allow_title = len(qq) >= 2
        if idx is not None:
            for r in idx:
                tid, ncn, norg, sc, vc = r[0], r[1] or "", r[2] or "", r[3] or 0, r[4] or 0
                is_exact = qq == ncn or qq == norg or tid in aids
                if not is_exact and not (allow_title and (qq in ncn or qq in norg)):
                    continue
                if _cn_hidden(tid):
                    if tid not in seen_ids:
                        seen_ids.add(tid)
                        blocked_hits.append(blocked_card(tid))
                    continue
                if tid in seen_ids:
                    continue
                seen_ids.add(tid)
                (exact_rows if is_exact else title_rows).append((tid, sc, vc))
        else:
            for row in rows:
                tid = row[0]
                is_exact = qq == row[15] or qq == row[16] or tid in aids
                if not is_exact and not (allow_title and (qq in row[15] or qq in row[16])):
                    continue
                if _cn_hidden(tid):
                    if tid not in seen_ids:
                        seen_ids.add(tid)
                        blocked_hits.append(blocked_card(tid))
                    continue
                if tid in seen_ids:
                    continue
                seen_ids.add(tid)
                if is_exact:
                    exact_rows.append(row)
                else:
                    title_rows.append(row)
    key = await tmdb_key(env)
    hits = []
    # 2.62-19b：people_slim 逐行匹配（name_lower 含查询词 → 取其作品卡片）
    if ql:
        pm = []
        for ln in await _people_slim(env):
            tab = ln.find("\t")
            if tab <= 0 or ql not in ln[:tab]:
                continue
            parts = ln.split("\t")
            if len(parts) < 4:
                continue
            name, role, mids = parts[1], parts[2], parts[3]
            for sid in mids.split(",")[:limit]:
                try:
                    mid = int(sid)
                except ValueError:
                    continue
                pm.append((name, role, mid))
            if len(pm) >= limit:
                break
        if idx is not None:
            await _prefetch_light_cards(env, [x[2] for x in pm])
        for name, role, mid in pm:
            mrow = by_id.idx.get(mid)
            if mrow is None:
                continue
            hits.append({**brief(_slim_row_to_m(mrow), None, lang), "who": role + " · " + name})
            if len(hits) >= limit:
                break
    # 演职员名搜索走 TMDB 全网库：低分烂片在本地库被评分准入过滤后，仍应能通过演员名找到。
    # 只取前 2 个匹配演员的作品，CPU/延迟可控；失败静默降级为本地结果。
    # 人物本体（可点开简介）走独立 /v1/person/search，不进本函数，避免 scope=all 四路并发 CPU 超限。
    if key and q and len(hits) < limit and _time.time() <= deadline:
        try:
            pu = ("https://api.themoviedb.org/3/search/person?api_key=" + key +
                  "&language=" + TMDB_LANG.get(lang, "zh-CN") + "&query=" + quote(q) + "&page=1")
            pd = to_py(await (await fetch(pu)).json())
            shared["person_data"] = pd   # 2.62-38：供 unified_search 复用，不重复请求 TMDB
            for person in (pd.get("results") or [])[:2]:
                if _time.time() > deadline:
                    break
                pname, pid = person.get("name") or "", person.get("id")
                if not pid:
                    continue
                cu = ("https://api.themoviedb.org/3/person/" + str(pid) + "/movie_credits?api_key=" + key +
                      "&language=" + TMDB_LANG.get(lang, "zh-CN"))
                cd = to_py(await (await fetch(cu)).json())
                if idx is not None:
                    await _prefetch_light_cards(env, [int(x.get("id") or 0) for x in (cd.get("cast") or [])[:limit]])
                for x in (cd.get("cast") or [])[:limit]:
                    b = tmdb_brief(x, by_id, dn, lang)
                    b["who"] = "演员 · " + pname
                    hits.append(b)
                if len(hits) >= limit:
                    break
        except Exception:
            pass
    def _rank_ids(rs):
        return sorted(rs, key=lambda r: (-(r[1] or 0), -(r[2] or 0)))[:limit] if idx is not None else \
            sorted(rs, key=lambda r: (-(r[14] or 0), -(r[6] or 0)))[:limit]

    top_exact, top_title = _rank_ids(exact_rows), _rank_ids(title_rows)
    if idx is not None:
        await _prefetch_light_cards(env, [r[0] for r in top_exact + top_title])

    def rank(rs):
        out_m = []
        for r in rs:
            row = _light_card_row_sync(r[0]) if idx is not None else r
            if row is not None:
                out_m.append(_slim_row_to_m(row))
        return out_m
    exact_out = [brief(m, dn, lang) for m in rank(top_exact)]
    # 大陆合规占位：合并进精确命中结果（去重），排在真实命中之后
    _seen_exact = {int(m["id"]) for m in exact_out}
    for b in blocked_hits:
        if int(b["id"]) not in _seen_exact:
            exact_out.append(b)
            _seen_exact.add(int(b["id"]))
    title_out = [brief(m, dn, lang) for m in rank(top_title)]

    # 全网实时片名搜索：TMDB（豆瓣无公开搜索 API，豆瓣片库由本地快照提供）
    web, has_more, page = [], False, 1
    if key and q and _time.time() <= deadline:
        page = offset // 20 + 1
        try:
            url = ("https://api.themoviedb.org/3/search/movie?api_key=" + key +
                   "&language=" + TMDB_LANG.get(lang, "zh-CN") + "&query=" + quote(q) + "&page=" + str(page))
            resp = await fetch(url)
            data = to_py(await resp.json())
            if idx is not None:
                await _prefetch_light_cards(env, [int(x.get("id") or 0) for x in (data.get("results") or [])])
            for x in (data.get("results") or []):
                web.append(tmdb_brief(x, by_id, dn, lang))
            has_more = page < (data.get("total_pages") or 1)
        except Exception:
            web = []
    seen = {m["id"] for m in exact_out + title_out}
    related = []
    for m in web:
        if m["id"] in seen:
            continue
        seen.add(m["id"])
        # 只有片名确实包含查询词（或其子集互为子串）才算"片名相关"；
        # TMDB 返回的相似类型片一律进"相关推荐"，不作为匹配结果，避免误选。
        cand = norm(m.get("title") or "") + "|" + norm(m.get("title_orig") or "")
        # 查询词必须是候选片名的子串（用户输"无间道"可命中"无间道风云"）；
        # 反过来查询词的前缀命中候选（输"无间道风云"命中"无间道"）不算匹配，
        # 否则相似片会被误当成选中项——这正是无间道风云国别投诉的根因。
        if qq in cand or m["id"] in aids:
            title_out.append(m)
        else:
            related.append(m)
    return {"exact": exact_out, "title": title_out, "related": related[:limit],
            "people": hits[:limit],
            "keyword": [], "query": q, "has_more": has_more or offset + limit < len(title_rows),
            "next_offset": offset + limit, "total": len(exact_out) + len(title_out) + len(hits),
            "source": "tmdb+local" if key else "local"}


async def unified_search(env, q, limit=24, offset=0, lang="zh"):
    """全站搜索：电影 / 电视剧 / 综艺 一次返回；每条卡片带 work_type 供前端标识与筛选。

    2.62-19：四路共用同一份共享上下文（一次别名查询、同一墙钟预算 deadline），电影路只加载一次
    light（不再解析 tags / 整份 index），TV 三路共用同一次 TMDB /search/tv 响应；超预算自动
    跳过外部补全只回本地结果，避免 1102。exact/title/people/related 分组语义保持不变。
    """
    shared = {"deadline": _time.time() + SEARCH_BUDGET_S,
              "aids": await alias_ids(env, q)}
    movie = await search(env, q, limit, offset, lang, _shared=shared)
    series = await works_search(env, q, "series", limit, offset, lang, _shared=shared)
    variety = await works_search(env, q, "variety", limit, offset, lang, _shared=shared)
    anime = await works_search(env, q, "anime", limit, offset, lang, _shared=shared)
    out = {"query": q, "exact": [], "title": [], "people": [], "persons": [], "related": [],
           "has_more": any(d.get("has_more") for d in (movie, series, variety, anime)),
           "next_offset": offset + limit, "source": "all",
           "counts": {"movie": movie.get("total", 0), "series": series.get("total", 0),
                      "variety": variety.get("total", 0), "anime": anime.get("total", 0)}}
    seen_all = set()
    for group in ("exact", "title", "people", "related"):
        for typ, d in (("movie", movie), ("series", series), ("variety", variety), ("anime", anime)):
            for item in d.get(group) or []:
                key = ("w", item.get("id"))
                if key in seen_all:
                    continue
                seen_all.add(key)
                if not item.get("work_type"):
                    item = {**item, "work_type": typ}
                out[group].append(item)
    # 2.62-38：人物本体卡（/v1/person/search 同结构），前端按 isPersonCard 分入「相关人物」，
    # 其余 people 分组作品卡进「相关作品」；related 语义不变。
    persons = []
    pd = shared.get("person_data")
    if pd:
        for x in (pd.get("results") or [])[:limit]:
            pid = x.get("id")
            if not pid:
                continue
            pp = x.get("profile_path")
            persons.append({"tmdb_id": int(pid), "name": x.get("name") or "",
                            "role": x.get("known_for_department") or "演员",
                            "profile": (TMDB_IMG + pp) if pp else None,
                            "known_for": [y.get("title") or y.get("name") for y in (x.get("known_for") or [])[:3]],
                            "kind": "person", "source": "tmdb"})
    elif q and _time.time() <= shared["deadline"]:
        try:
            r = await person_search(env, q, limit, lang)
            persons = list(r._data.get("persons") or [])
        except Exception:
            persons = []
    for pc in persons:
        pk = ("p", pc.get("tmdb_id"))
        if pk in seen_all:
            continue
        seen_all.add(pk)
        out["persons"].append(pc)
    if out["persons"]:
        out["people"] = out["persons"] + out["people"]
    return out


# ---------------------------------------------------------------- 自由输入实体识别
# 用户反馈（2026-12-05）：喜欢的演员/导演/影片改自由输入；译名易错（姜文 / Jiang Wen /
# Wen Jiang / ジャン ウエン），必须多语言维基搜索 + Wikidata QID 归一 + 图片让用户确认。
WIKI_LANGS = ("zh", "en", "ja", "ko")
WIKI_SITELINK = {"zh": "zhwiki", "en": "enwiki", "ja": "jawiki", "ko": "kowiki"}
WIKI_UA = "YingjuApp/1.0 (movie recommendation; free contact: yingju@example.com)"
ENTITY_API_CACHE = {}
ENTITY_API_CACHE_MAX = 64


def _entity_cache_put(ck, result):
    if len(ENTITY_API_CACHE) >= ENTITY_API_CACHE_MAX:
        ENTITY_API_CACHE.pop(next(iter(ENTITY_API_CACHE)))
    ENTITY_API_CACHE[ck] = result


async def _wiki_search(lang, q):
    """单语言 Wikipedia 搜索：generator=search 拿标题 + QID + 缩略图。失败返回 []。"""
    url = ("https://" + lang + ".wikipedia.org/w/api.php?action=query&generator=search"
           "&gsrsearch=" + quote(q) + "&gsrlimit=3&prop=pageimages%7Cpageprops"
           "&piprop=thumbnail&pithumbsize=200&format=json&origin=*")
    try:
        resp = await fetch(url, headers={"User-Agent": WIKI_UA})
        data = to_py(await resp.json())
        out = []
        for p in (data.get("query", {}).get("pages", {}) or {}).values():
            qid = (p.get("pageprops") or {}).get("wikibase_item")
            if not qid:
                continue
            thumb = (p.get("thumbnail") or {}).get("source")
            out.append({"qid": qid, "title": p.get("title"), "wiki_lang": lang,
                        "image": thumb or "",
                        "url": "https://" + lang + ".wikipedia.org/wiki/" + quote(p.get("title", ""))})
        return out
    except Exception:
        return []


def _query_variants(q):
    """查询变体：片假名名常写 ジャン・ウェン / ジャン ウエン / ジャンウェン，
    中点与空格互通。CPU 优化：只发最可能命中的 1 个变体（含空格则优先换中点），
    避免多发无效请求触发 1102。"""
    mid = re.sub(r"[\s・·]+", "・", q.strip())
    no_sep = re.sub(r"[\s・·]+", "", q)
    # 日文片假名：中点写法在 Wikidata alias 里最常见；英文/中文原名即可。
    return [mid] if mid != q else [q, no_sep][:1]


async def _wikidata_search(q):
    """Wikidata 实体搜索：命中 alias（片假名/别名），弥补 Wikipedia 只索引主标题的短板。
    变体并行请求后合并：串行空结果重试易被 Wikidata 限流，且并行更快。"""
    variants = _query_variants(q)

    async def one(v):
        # 注意：不要加 origin=* —— 实测会让 wbsearchentities 返回空（CORS 参数改变了搜索行为）。
        url = ("https://www.wikidata.org/w/api.php?action=wbsearchentities&search=" + quote(v) +
               "&language=ja&format=json&limit=5")
        try:
            resp = await fetch(url, headers={"User-Agent": WIKI_UA})
            data = to_py(await resp.json())
            out = []
            for x in (data.get("search") or [])[:5]:
                qid = x.get("id")
                if qid:
                    out.append((qid, x.get("label") or q))
            return out
        except Exception:
            return []

    results = await __import__("asyncio").gather(*[one(v) for v in variants])
    found, seen = [], set()
    for group in results:
        for qid, label in group:
            if qid not in seen:
                seen.add(qid)
                found.append({"qid": qid, "title": label, "wiki_lang": "wd",
                              "image": "", "url": "https://www.wikidata.org/wiki/" + qid})
    return found


async def _wikidata_labels(qids, langs=("zh", "en", "ja", "ko")):
    """批量拿 QID 的多语言 sitelink 标题 + label。失败返回 {}。"""
    if not qids:
        return {}
    sitefilter = "|".join(WIKI_SITELINK[l] for l in langs if l in WIKI_SITELINK)
    langlist = "|".join(langs)
    url = ("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=" + "|".join(qids[:20]) +
           "&props=sitelinks%7Clabels&sitefilter=" + quote(sitefilter) +
           "&languages=" + langlist + "&format=json")
    try:
        resp = await fetch(url, headers={"User-Agent": WIKI_UA})
        data = to_py(await resp.json())
        out = {}
        for qid, ent in (data.get("entities") or {}).items():
            titles = {}
            for l, site in WIKI_SITELINK.items():
                sl = (ent.get("sitelinks") or {}).get(site)
                if sl and sl.get("title"):
                    titles[l] = sl["title"]
            labels = {k: v.get("value") for k, v in (ent.get("labels") or {}).items() if v.get("value")}
            out[qid] = {"titles": titles, "labels": labels}
        return out
    except Exception:
        return {}


async def _wiki_thumb(title, lang="zh"):
    """按条目标题取缩略图（给仅 Wikidata 命中、无图的候选补图）。"""
    if not title or lang not in WIKI_LANGS:
        return ""
    url = ("https://" + lang + ".wikipedia.org/w/api.php?action=query&titles=" + quote(title) +
           "&prop=pageimages&piprop=thumbnail&pithumbsize=240&format=json")
    try:
        resp = await fetch(url, headers={"User-Agent": WIKI_UA})
        data = to_py(await resp.json())
        for p in (data.get("query", {}).get("pages", {}) or {}).values():
            return (p.get("thumbnail") or {}).get("source", "")
    except Exception:
        pass
    return ""


def _match_movie_by_titles(titles, labels, by_title_cn):
    """用多语言标题/标签匹配本地影片：优先中文片名 key，返回 TMDB id。"""
    cands = []
    for l in ("zh", "zh-Hant", "en", "ja", "ko"):
        for v in (titles.get(l), labels.get(l)):
            if v:
                cands.append(v)
    for v in cands:
        mid = by_title_cn.get(norm(v))
        if mid:
            return mid
    return None


async def resolve_entity(env, q, kind="person", lang="zh"):
    """自由输入 → 候选实体（多语言名 + 维基图片 + 本地映射）。

    返回 {"candidates":[{key,label,names:{lang:title},image,url,local_id,matched}...]}。
    key 为 QID（无 QID 时用归一 q），供前端确认时回传。
    """
    q = (q or "").strip()
    if not q:
        return J({"candidates": [], "query": q})
    ck = (norm(q), kind, LANG_KEY.get(lang, "zh"))
    if ck in ENTITY_API_CACHE:
        return J({**ENTITY_API_CACHE[ck], "cached": True})

    # 快路径：本地 alias 快照（构建期 Wikidata 别名）消歧。片假名/别名无需实时
    # Wikidata alias 搜索（实测不稳定），零外部依赖即可得到规范实体名。
    canonical = None
    if kind == "person":
        try:
            alias = await kv_json(env, "alias")
            canonical = alias.get(norm(q))
        except Exception:
            canonical = None
    if canonical:
        # 用规范名查 Wikipedia 取图片（1 个请求）；多语言名从 alias 反查不现实，
        # 直接以规范名 + 原输入展示，用户看图确认即可。
        people = await kv_json(env, "people")
        wiki_lang = "zh" if re.search(r"[\u4e00-\u9fff]", canonical) else "en"
        hits = await _wiki_search(wiki_lang, canonical)
        hit = hits[0] if hits else {}
        qid = hit.get("qid") or ("alias:" + norm(canonical))
        cands = [{"key": qid, "label": canonical,
                  "names": {"zh": canonical, wiki_lang: canonical, "input": q},
                  "image": hit.get("image", ""),
                  "url": hit.get("url", ""),
                  "local_id": canonical if canonical in people else None,
                  "matched": canonical in people, "kind": kind}]
        result = {"candidates": cands, "query": q, "kind": kind, "source": "alias+wiki"}
        _entity_cache_put(ck, result)
        return J(result)

    # 并行查四个语言版本 Wikipedia + Wikidata alias 搜索（片假名/别名专用）。
    searches = await __import__("asyncio").gather(
        *[_wiki_search(l, q) for l in WIKI_LANGS], _wikidata_search(q))
    by_qid = {}
    ordered = []
    for hits in searches:
        for h in hits:
            qid = h["qid"]
            if qid not in by_qid:
                by_qid[qid] = {"qid": qid, "images": [], "wiki_hits": []}
                ordered.append(qid)
            e = by_qid[qid]
            if h.get("image") and h["image"] not in e["images"]:
                e["images"].append(h["image"])
            if h.get("wiki_lang") in WIKI_LANGS:
                e["wiki_hits"].append({"lang": h["wiki_lang"], "title": h["title"], "url": h["url"]})

    wd = await _wikidata_labels(ordered)
    # CPU 优化（2026-12-05）：不加载 9.3MB light 做片名映射（冷 isolate 会 1102）。
    # 人映射只需 people.json（3.9MB）；影片映射在确认阶段用 TMDB search API 拿 id。
    people = await kv_json(env, "people")
    people_norm = {norm(k): k for k in people}   # 去空格/大小写匹配 people.json

    code = LANG_KEY.get(lang, "zh")
    cands = []
    for ci, qid in enumerate(ordered[:8]):
        e = by_qid[qid]
        info = wd.get(qid, {})
        titles = dict(info.get("titles") or {})
        labels = dict(info.get("labels") or {})
        for h in e["wiki_hits"]:
            titles.setdefault(h["lang"], h["title"])
        names = {}
        for l in ("zh", "en", "ja", "ko"):
            v = titles.get(l) or labels.get(l)
            if v:
                names[l] = v
        label = names.get(code) or names.get("zh") or names.get("en") or (
            e["wiki_hits"][0]["title"] if e["wiki_hits"] else q)
        image = e["images"][0] if e["images"] else ""
        # 仅 Wikidata 命中无图：只对前 3 个候选补图（控制外部请求数），且只查中文标题
        if not image and ci < 3 and titles.get("zh"):
            image = await _wiki_thumb(titles["zh"], "zh")
        local_id, matched = None, False
        if kind == "person":
            # 人：中文 sitelink 名（或各语言名）能命中 people.json 即可写画像；
            # 未命中时仍返回中文规范名作为 local_id，供用户确认后尽力写画像（人库无该名则无增益，不报错）。
            for v in [titles.get("zh"), labels.get("zh"), titles.get("en"), labels.get("en"), label]:
                if v and norm(v) in people_norm:
                    local_id, matched = people_norm[norm(v)], True
                    break
            if not local_id:
                local_id = titles.get("zh") or labels.get("zh") or label
        else:
            # 影片：local_id 传规范片名，matched 表示有可用片名；点选确认时由
            # /v1/entity/confirm 走 TMDB search 换成 TMDB id（避免加载 9.3MB 快照）
            local_id = titles.get("zh") or labels.get("zh") or titles.get("en") or labels.get("en") or label
            matched = bool(local_id)
        url = (e["wiki_hits"][0]["url"] if e["wiki_hits"]
               else "https://www.wikidata.org/wiki/" + qid)
        cands.append({"key": qid, "label": label, "names": names,
                      "image": image, "url": url, "local_id": local_id,
                      "matched": matched, "kind": kind})

    # 无维基结果时，本地兜底：人直接模糊匹配 people.json
    if not cands and kind == "person":
        ql = norm(q)
        for name in people:
            if ql and ql in norm(name):
                cands.append({"key": "local:" + name, "label": name, "names": {"zh": name},
                              "image": "", "url": "", "local_id": name, "matched": True,
                              "kind": kind})
                if len(cands) >= 8:
                    break

    cands.sort(key=lambda c: (not c["matched"], -len(c["names"])))
    result = {"candidates": cands, "query": q, "kind": kind, "source": "wikipedia+wikidata"}
    _entity_cache_put(ck, result)
    return J(result)


async def confirm_entity(env, name, kind="movie", lang="zh"):
    """用户确认候选后，把规范名换成可写画像的实体值。

    影片：TMDB search 拿 movie id（网络请求，CPU 轻，避免加载大快照）。
    人：直接返回规范名（resolve 已确认在 people.json 中）。
    """
    name = (name or "").strip()
    if not name:
        return J({"error": "缺少名称"}, 400)
    if kind == "person":
        return J({"ok": True, "local_id": name, "kind": kind})
    key = await tmdb_key(env)
    if not key:
        return J({"ok": False, "error": "TMDB unavailable", "name": name})
    try:
        url = ("https://api.themoviedb.org/3/search/movie?api_key=" + key +
               "&language=" + TMDB_LANG.get(lang, "zh-CN") + "&query=" + quote(name) + "&page=1")
        resp = await fetch(url)
        data = to_py(await resp.json())
        results = data.get("results") or []
        if results:
            best = results[0]
            return J({"ok": True, "local_id": int(best.get("id")),
                      "title": best.get("title"), "year": (best.get("release_date") or "")[:4],
                      "kind": kind})
    except Exception:
        pass
    return J({"ok": False, "error": "not found", "name": name})


# ---------------------------------------------------------------- 人气视频嵌入
VIDEO_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            "(KHTML, like Gecko) Chrome/120.0 Safari/537.36")
YT_HL = {"zh": "zh-CN", "hant": "zh-TW", "en": "en", "ja": "ja", "ko": "ko"}
# 默认搜索词（兜底）；影评单独一组词，保证「影评」类视频不会被预告挤掉。
YT_WORD = {"zh": "预告 片花", "hant": "預告 片花", "en": "trailer",
           "ja": "予告編", "ko": "예고편"}
YT_REVIEW_WORD = {"zh": "影评 解说", "hant": "影評 解說", "en": "movie review",
                  "ja": "レビュー 解説", "ko": "영화 리뷰"}


async def _yt_top(title, lang, limit=6, word=None):
    """YouTube 搜索页取前 N 条相关视频（含预告/影评），带缩略图，供详情页片花/影评卡片使用。"""
    hl = YT_HL.get(lang, "en")
    code = LANG_KEY.get(lang or "zh", "zh")
    kw = title + " " + (word or YT_WORD.get(code, YT_WORD["en"]))
    try:
        url = ("https://www.youtube.com/results?search_query=" + quote(kw) +
               "&hl=" + hl + "&gl=" + ("TW" if lang == "zh-Hant" else "US"))
        resp = await fetch(url, headers={"User-Agent": VIDEO_UA,
                                         "Accept-Language": hl + ",en;q=0.8"})
        html = str(to_py(await resp.text()))
    except Exception:
        return []
    # 从 videoRenderer 块里提取 videoId + title，跳过 advertisement/shorts 等非视频项
    vids, seen = [], set()
    for chunk in html.split('"videoRenderer":{')[1:]:
        seg = chunk[:5000]
        m1 = re.search(r'"videoId":"([\w-]{11})"', seg)
        if not m1:
            continue
        vid = m1.group(1)
        if vid in seen:
            continue
        seen.add(vid)
        m2 = re.search(r'"title":\{"runs":\[\{"text":"((?:[^"\\]|\\.)*)"', seg)
        vt = ""
        if m2:
            try:
                vt = json.loads('"' + m2.group(1) + '"')
            except Exception:
                vt = m2.group(1)
        vids.append((vid, str(vt)[:120]))
        if len(vids) >= limit:
            break
    if not vids:
        m = re.search(r'"videoId":"([\w-]{11})"', html)
        if m:
            vids = [(m.group(1), "")]
    out = []
    for vid, vt in vids:
        out.append({"videoid": vid, "kind": "youtube", "title": vt,
                    "embed": "https://www.youtube-nocookie.com/embed/" + vid +
                             "?hl=" + hl + "&rel=0&modestbranding=1",
                    "url": "https://www.youtube.com/watch?v=" + vid + "&hl=" + hl,
                    "thumb": "https://i.ytimg.com/vi/" + vid + "/mqdefault.jpg"})
    return out



async def _tmdb_videos(env, mid, lang, limit=6, kind="movie"):
    """从 TMDB 官方 videos 接口取预告片/片花（稳定，含 YouTube key 与标题）。失败返回 []。"""
    key = await tmdb_key(env)
    if not key or not mid:
        return []
    media = "tv" if kind in WORK_TYPES else "movie"
    data = {}
    # 部分剧集没有本地语言预告，按 en-US 再取一次，避免卡片全空
    for lg in dict.fromkeys([TMDB_LANG.get(lang, "en-US"), "en-US"]):
        try:
            url = ("https://api.themoviedb.org/3/" + media + "/" + str(mid) + "/videos?api_key=" + key +
                   "&language=" + lg)
            data = to_py(await (await fetch(url)).json())
            if data.get("results"):
                break
        except Exception:
            pass
    out = []
    for x in (data.get("results") or []):
        if x.get("site") != "YouTube" or not x.get("key"):
            continue
        vid = x["key"]
        vtype = x.get("type") or "Trailer"
        out.append({"videoid": vid, "kind": "youtube", "type": vtype,
                    "category": "trailer",
                    "title": x.get("name") or (vtype + " " + str(len(out) + 1)),
                    "embed": "https://www.youtube-nocookie.com/embed/" + vid + "?rel=0&modestbranding=1",
                    "url": "https://www.youtube.com/watch?v=" + vid,
                    "thumb": "https://i.ytimg.com/vi/" + vid + "/mqdefault.jpg"})
        if len(out) >= limit:
            break
    return out


async def video_embed(env, mid, lang, title, orig, kind="movie", is_cn=None):
    """片花与影评双轨：片花走 TMDB 官方，影评走 B 站快照 + YouTube 搜索。

    影评是用户明确要的内容，不能因为 TMDB 片花命中就被跳过；两路各自降级。
    v7：平台按「用户网络地区」判定（PM 2026-12-21 定稿：国际版内容库仍可在国内用，
        墙内 IP（CF-IPCountry==CN）挂 B站源优先 + YouTube 兜底；墙外走 YouTube）。
        路由层以服务端 CF-IPCountry 判定 is_cn（权威，前端不可伪造）；cn=1/0 仅显式覆盖供测试。
        函数保留 is_cn=None 回退（按界面语言 zh→B站）只为兼容旧的内部调用方，HTTP 路由不再走此分支。
        注意：B站快照仅 2394 部（预告 285），故大陆用户是「B站命中优先 + YouTube 兜底」，
        不是「只给 B站」——否则绝大多数作品（海外片/冷门片）会完全没有可嵌入视频。
    """
    code = LANG_KEY.get(lang or "zh", "zh")
    # 用户网络地区：HTTP 路由传 bool（服务端 IP 判定）；仅旧内部调用方 is_cn=None 时回退按界面语言。
    prefer_bili = (code == "zh") if is_cn is None else bool(is_cn)
    ck = "embed_v6_" + ("cn" if prefer_bili else "os") + "_" + str(kind) + "_" + str(mid)
    try:
        cached = await env.KV.get(ck, "text")
        if cached:
            return J(json.loads(to_py(cached)))
    except Exception:
        pass
    trailers = await _tmdb_videos(env, mid, lang, limit=4, kind=kind)
    reviews = []
    seen = set(str(x.get("videoid") or "") for x in trailers)
    # 中国大陆用户（prefer_bili）：B 站快照里 2109 条影评 / 285 条预告，按 kind 分流而不是只取一条
    if prefer_bili:
        try:
            bmap = await kv_json(env, "bili_video_v2")
            found = bmap.get(str(mid))
            if found:
                item = dict(found)
                is_review = (found.get("kind") == "影评")
                item["category"] = "review" if is_review else "trailer"
                item["type"] = found.get("kind") or ""
                item["videoid"] = found.get("bvid") or ""
                (reviews if is_review else trailers).append(item)
                seen.add(item["videoid"])
        except Exception:
            pass
    # 影评：YouTube 独立抓取，与片花是否命中无关；失败不影响已有结果
    try:
        yt = await _yt_top(title or orig or "", lang, limit=4,
                           word=YT_REVIEW_WORD.get(code, YT_REVIEW_WORD["en"]))
        for x in yt:
            vid = str(x.get("videoid") or "")
            if vid in seen:
                continue
            seen.add(vid)
            x["category"] = "review"
            x["type"] = "Review"
            reviews.append(x)
    except Exception:
        pass
    videos = trailers + reviews
    first = videos[0] if videos else None
    provider = (first.get("kind") if first else ("youtube" if not prefer_bili else "bilibili"))
    out = {"id": mid, "lang": lang or "zh", "provider": provider,
           "videos": videos, "trailers": trailers, "reviews": reviews,
           "video": first, "embed": first["embed"] if first else None,
           "url": first["url"] if first else None,
           "label": first.get("title", "") if first else ""}
    try:
        await env.KV.put(ck, json.dumps(out, ensure_ascii=False))
    except Exception:
        pass
    return J(out)


async def people_reverse(env):
    if "_people_rev" in CACHE:
        return CACHE["_people_rev"]
    people = await kv_json(env, "people")
    rev = {}
    for name, rec in people.items():
        for mid in rec["m"][:80]:
            rev.setdefault(mid, []).append((rec["r"], name))
    CACHE["_people_rev"] = rev
    return rev


async def credits_i18n(env, mid, lang):
    """从 TMDB 取该语言的简介 / 人名（导演 / 主演），结果写入 KV 缓存。
       v0.9.1：同一请求顺带取 overview，详情简介优先用 TMDB 实时数据（快照仅兜底）。
       v0.9.2：简体（zh）TMDB 简中简介为空时，回退取 TMDB 繁体（zh-TW）并自动转简体，
               尽量少回退豆瓣快照，做到“简介全用 TMDB + 权威 + 简体”。"""
    code = LANG_KEY.get(lang or "zh", "zh")
    # v0.9.0：中文也走 TMDB 中文 credits（people 反查表缺主演，如疤面煞星缺帕西诺）
    # v0.9.2：缓存键升 v2，强制刷新旧缓存（旧缓存可能存了空 overview 而未走繁中转简）
    # 2.54-8：升 v4，强制刷新旧 v3 缓存以补编剧；读旧 v3 缓存时若无 crew.writer 也触发重取
    ck = "credit_i18n_v4_" + code + "_" + str(mid)
    try:
        cached = await env.KV.get(ck, "text")
        if cached:
            cv = json.loads(to_py(cached))
            # 2.54-8：无 crew.writer 的旧缓存必须重取
            if isinstance(cv, dict) and cv.get("crew") and cv["crew"].get("writer") and "overview" in cv:
                # v0.9.2：简体缓存若 overview 仍为空，再试一次（繁中转简可能已补上）
                if not (code == "zh" and not (cv.get("overview") or "").strip()):
                    return cv
    except Exception:
        pass
    key = await tmdb_key(env)
    if not key:
        return None
    try:
        url = ("https://api.themoviedb.org/3/movie/" + str(mid) +
               "?api_key=" + key + "&language=" + TMDB_LANG.get(lang, "en-US") +
               "&append_to_response=credits")
        resp = await fetch(url)
        data = to_py(await resp.json())
        cr = data.get("credits") or {}
        def person(x):
            nm = x.get("name")
            if not nm:
                return None
            pp = x.get("profile_path")
            return {"name": nm, "id": x.get("id") or 0,
                    "photo": ("https://image.tmdb.org/t/p/w185" + pp) if pp else ""}
        dirs = [person(x) for x in (cr.get("crew") or []) if x.get("job") == "Director"]
        casts = [person(x) for x in (cr.get("cast") or [])]
        # 2.54-8：编剧补抓（配合端上演职员表加编剧），去重、保留顺序、上限 6
        _wr_jobs = ("Screenplay", "Writer", "Story", "Teleplay")
        _w = [person(x) for x in (cr.get("crew") or []) if x.get("job") in _wr_jobs]
        writers, _wn = [], set()
        for _x in _w:
            if _x and _x["name"] not in _wn:
                _wn.add(_x["name"])
                writers.append(_x)
        writers = writers[:6]
        ov = data.get("overview") or ""
        # v0.9.2：简体简介缺失 → 取 TMDB 繁体（zh-TW）自动转简体
        if code == "zh" and not ov.strip():
            try:
                tw_url = ("https://api.themoviedb.org/3/movie/" + str(mid) +
                          "?api_key=" + key + "&language=zh-TW")
                tw = to_py(await (await fetch(tw_url)).json())
                tw_ov = (tw.get("overview") or "").strip()
                if tw_ov:
                    ov = _t2s(tw_ov)
            except Exception:
                pass
        # 2.59：简中/繁中均无简介（小语种片、TMDB 中文条目缺简介）→ 取英文简介兜底，避免详情页空简介
        if not ov.strip():
            try:
                en_url = ("https://api.themoviedb.org/3/movie/" + str(mid) +
                          "?api_key=" + key + "&language=en-US")
                en_m = to_py(await (await fetch(en_url)).json())
                ov = (en_m.get("overview") or "").strip()
            except Exception:
                pass
        # v1.17：详情专用高分辨率图。海报墙/榜单/筛选等「多图页」统一 w342 小图（图多、要快）；
        # 详情页图少，单独给 w500 竖版海报 + w780 横版剧照（顶部 hero 大图），不再用竖海报硬拉横幅。
        bp = data.get("backdrop_path")
        pp = data.get("poster_path")
        # 2.54-9：同一次 TMDB 响应顺带落最小 brief_meta，供未入库作品详情兜底（不再二次请求）
        _gids = data.get("genre_ids") or [g.get("id") for g in (data.get("genres") or [])
                                          if isinstance(g, dict) and g.get("id")]
        _countries = [c.get("iso_3166_1") for c in (data.get("production_countries") or [])
                      if isinstance(c, dict) and c.get("iso_3166_1")]
        out = {
            # v0.9.1：TMDB 官方多语简介（权威、随平台更新；为空时详情回退本地快照）
            # v0.9.2：简体缺简中时用繁中转简补全，仍空才回退快照
            "overview": ov,
            "directors": [x["name"] for x in dirs if x][:5],
            "cast": [x["name"] for x in casts if x][:8],
            "writers": [x["name"] for x in writers],
            # v0.9.0：结构化名单（含 TMDB id/头像），供详情每人一行显示真实头像 + 有资料才加链接
            "crew": {"director": [x for x in dirs if x][:6],
                     "actor": [x for x in casts if x][:8],
                     "writer": writers},
            # v1.17：详情大图（海报墙仍用 brief() 的 w342，不受影响）
            "poster_hd": (hd_poster_url(pp) if pp else None),
            "backdrop": (hd_backdrop_url(bp) if bp else None),
            "brief_meta": {
                "title": data.get("title") or "",
                "title_orig": data.get("original_title") or "",
                "year": (str(data.get("release_date") or "")[:4] or None),
                "genre_ids": _gids,
                "countries": _countries,
                "vote_avg": round(float(data.get("vote_average") or 0), 1),
                "vote_count": data.get("vote_count") or 0,
                "poster_path": pp,
            },
        }
        if out["overview"] or out["directors"] or out["cast"] or out["writers"] or out["backdrop"]:
            try:
                # v0.9.1：24h 过期，TMDB 简介/译名更新后次日自动生效
                await env.KV.put(ck, json.dumps(out, ensure_ascii=False),
                                 {"expirationTtl": 86400})
            except Exception:
                pass
            return out
    except Exception:
        pass
    return None


def _tv_people(data, kind):
    """2.59：剧集演职员提取。部分动画/新番 TMDB credits 为空、仅 aggregate_credits 有数据，
    此前只看 created_by + credits.cast，导致简介页演职员整段空白。
    导演：created_by → credits.crew(Director/Series Director) → aggregate_credits.crew；
    演员：credits.cast → aggregate_credits.cast（按 TMDB order、出场集数排序）。"""
    cr = data.get("credits") or {}
    ag = data.get("aggregate_credits") or {}
    if kind == "dir":
        names = [x.get("name") for x in (data.get("created_by") or []) if x.get("name")]
        if not names:
            jobs = ("Director", "Series Director", "Co-Director")
            names = [x.get("name") for x in (cr.get("crew") or [])
                     if x.get("job") in jobs and x.get("name")]
        if not names:
            jobs = ("Director", "Series Director")
            for x in (ag.get("crew") or []):
                if not x.get("name"):
                    continue
                if any(isinstance(j, dict) and j.get("job") in jobs for j in (x.get("jobs") or [])):
                    names.append(x["name"])
        out = []
        for n in names:
            if n and n not in out:
                out.append(n)
        return out[:5]
    names = [x.get("name") for x in (cr.get("cast") or []) if x.get("name")]
    if not names:
        agc = [x for x in (ag.get("cast") or []) if x.get("name")]
        agc.sort(key=lambda x: ((x.get("order") if isinstance(x.get("order"), int) else 999),
                                -(x.get("total_episode_count") or 0)))
        names = [x["name"] for x in agc]
    out = []
    for n in names:
        if n and n not in out:
            out.append(n)
    return out[:8]


async def tv_detail(env, tid, uid, lang="zh"):
    """电视剧 / 综艺 / 动漫详情：本地轻快照取基础信息，TMDB /tv/{id} 补简介与主创。
    2.58：works_tv 快照未收录的剧集/综艺/动漫（热播/推荐榜新片）不再直接 404——
    由 TMDB /tv/{id} 数据合成等价 brief，避免详情页缺简介与演职员表。
    2.59：简介/演职员补兜底链——简介空 → 繁中转简 → 仍空取英文简介；
    演职员 credits 空 → aggregate_credits → 仍空补取 en-US，避免 TMDB 目标语言缺项时整段空白。"""
    d = await works_data(env)
    m = next((x for x in d["items"] if int(x["id"]) == tid), None)
    key = await tmdb_key(env)
    data = {}
    if key:
        try:
            url = ("https://api.themoviedb.org/3/tv/" + str(tid) + "?api_key=" + key +
                   "&language=" + TMDB_LANG.get(lang, "zh-CN") +
                   "&append_to_response=credits,aggregate_credits")
            data = to_py(await (await fetch(url)).json())
        except Exception:
            data = {}
    if not m:
        if not data or not data.get("id"):
            return J({"detail": "title not found"}, 404)
        first = data.get("first_air_date") or ""
        genres = data.get("genres") or []
        gnames = [g.get("name") for g in genres if g.get("name")]
        gids = [g.get("id") for g in genres if g.get("id")]
        oc = data.get("origin_country") or []
        probe = (" ".join(str(x).lower() for x in gnames) + " " + str(data.get("type") or "").lower())
        wtype = "series"
        if any(k in probe for k in ("动画", "animation", "anime")):
            wtype = "anime"
        elif any(k in probe for k in ("真人秀", "脱口秀", "综艺", "reality", "talk", "variety")):
            wtype = "variety"
        m = {
            "id": tid, "type": wtype,
            "title_cn": data.get("name") or data.get("original_name") or "",
            "title_orig": data.get("original_name") or "",
            "year": int(first[:4]) if first[:4].isdigit() else None,
            "first_air_date": first,
            "countries": oc, "country_names": oc, "langs": [],
            "genres_cn": gnames, "genre_ids": gids,
            "vote_avg": round(float(data.get("vote_average") or 0), 1),
            "vote_count": data.get("vote_count") or 0,
            "poster_path": data.get("poster_path"),
            "seasons": data.get("number_of_seasons") or 0,
            "episodes": data.get("number_of_episodes") or 0,
        }
    out = work_brief(m, lang)
    code = LANG_KEY.get(lang or "zh", "zh")
    en = {}
    ov = (data.get("overview") or "").strip()
    # v0.9.2：剧集简体简介缺失 → 取 TMDB 繁体（zh-TW）自动转简体（与电影详情口径一致）
    if code == "zh" and not ov and key:
        try:
            tw_url = ("https://api.themoviedb.org/3/tv/" + str(tid) +
                      "?api_key=" + key + "&language=zh-TW")
            tw = to_py(await (await fetch(tw_url)).json())
            tw_ov = (tw.get("overview") or "").strip()
            if tw_ov:
                ov = _t2s(tw_ov)
        except Exception:
            pass
    dirs = _tv_people(data, "dir")
    cast = _tv_people(data, "cast")
    # 2.59：目标语言仍缺简介或演职员（TMDB 该语言条目为空，如动画新番 credits 空、小语种无简介）
    # → 补取一次 en-US（含 aggregate_credits），只补缺失字段，已有内容不覆盖
    if (not ov or (not dirs and not cast)) and key and TMDB_LANG.get(lang or "zh", "zh-CN") != "en-US":
        try:
            en_url = ("https://api.themoviedb.org/3/tv/" + str(tid) + "?api_key=" + key +
                      "&language=en-US&append_to_response=credits,aggregate_credits")
            en = to_py(await (await fetch(en_url)).json())
            if not ov:
                ov = (en.get("overview") or "").strip()
            if not dirs:
                dirs = _tv_people(en, "dir")
            if not cast:
                cast = _tv_people(en, "cast")
        except Exception:
            en = {}
    # v1.17：详情专用大图，与列表 poster(w342) 分开写入，避免污染海报墙缓存
    bp = data.get("backdrop_path") or en.get("backdrop_path")
    pp = data.get("poster_path") or en.get("poster_path")
    out.update({
        "overview": ov,
        "directors": dirs,
        "cast": cast,
        "tags": {}, "video_links": [],
        "domain_name": " / ".join(m.get("country_names") or []),
        "runtime": None,
        "poster_hd": (hd_poster_url(pp) if pp else (hd_poster_url(m.get("poster_path")) if m.get("poster_path") else None)),
        "backdrop": (hd_backdrop_url(bp) if bp else None),
    })
    seasons = int(m.get("seasons") or data.get("number_of_seasons") or (en.get("number_of_seasons") or 0))
    eps = int(m.get("episodes") or data.get("number_of_episodes") or (en.get("number_of_episodes") or 0))
    out["content_model"] = {
        "work_id": -tid, "work_type": m.get("type") or "series",
        "seasons": ([{"season": i, "episodes": [{"episode": j, "title": ""}
                                                 for j in range(1, eps + 1)]}
                     for i in range(1, seasons + 1)] if seasons and seasons < 40
                    else [{"season": 1, "episodes": []}]),
        "seasons_count": seasons, "episodes_per_season": eps,
    }
    out["watch_options"] = await watch_options_for(env, -tid)
    if uid:
        marks = await marks_of(env, uid)
        st = marks.get(-tid, {}).get("state")
        out["my_state"] = st
    return J(out)


# v1.4：按用户所在地 + 影片产地的「常见正版平台」参考映射。
# 说明：这是导流占位参考（非逐片精确版权），精确 CPS Tag 到手后由 watch_options KV 表覆盖。
# region: CN=中国大陆用户、GLOBAL=海外用户；domain: 影片产地编码。
WATCH_DEFAULT = {
    "CN": {
        "cn": [("iqiyi", "爱奇艺"), ("tencent_video", "腾讯视频"), ("youku", "优酷"), ("bilibili", "哔哩哔哩")],
        "default": [("iqiyi", "爱奇艺"), ("tencent_video", "腾讯视频"), ("bilibili", "哔哩哔哩")],
    },
    "GLOBAL": {
        "cn": [("netflix", "Netflix"), ("prime_video", "Prime Video")],
        "jp": [("netflix", "Netflix"), ("prime_video", "Prime Video")],
        "kr": [("netflix", "Netflix"), ("prime_video", "Prime Video")],
        "default": [("netflix", "Netflix"), ("prime_video", "Prime Video"), ("disney_plus", "Disney+")],
    },
}
WATCH_PLATFORM_URL = {
    "iqiyi": "https://www.iqiyi.com/", "tencent_video": "https://v.qq.com/",
    "youku": "https://www.youku.com/", "bilibili": "https://www.bilibili.com/",
    "netflix": "https://www.netflix.com/", "prime_video": "https://www.amazon.com/primevideo",
    "disney_plus": "https://www.disneyplus.com/",
}
# v2.4.0：跨应用唤起规则表（国际版，来自 TV 端 DefaultAppRules 内置表，24 项）。
# 【方案 A / issue #6】此常量当前不用于下发：客户端"下发成功即整体覆盖"，
# 旧 24 项表会把 TV v2.4.2 的 26 项（.jun / OK影视 / 影视仓）覆盖回退。
# 端点仅在 KV 显式配置时才下发，未配置返回 404 让客户端用内置 v2.4.2 表。
# 保留此常量仅作将来切方案 B / 手工构造 KV 的参考模板，不再作为兜底返回值。
APP_ROUTING_DEFAULT = {"version": 1, "targets": [{"id": "netflix", "display_name": "Netflix", "packages": ["com.netflix.ninja", "com.netflix.mediaclient"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["nflx://www.netflix.com/search?q={query}", "netflix://"], "supports_imdb": False, "priority": 10}, {"id": "prime", "display_name": "Prime Video", "packages": ["com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["https://app.primevideo.com{affiliate}", "https://app.primevideo.com/detail?gti={id}{affiliate}"], "supports_imdb": False, "priority": 9}, {"id": "disney", "display_name": "Disney+", "packages": ["com.disney.disneyplus"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["https://www.disneyplus.com", "disneyplus://"], "supports_imdb": False, "priority": 8}, {"id": "max", "display_name": "Max", "packages": ["com.wbd.stream", "com.hbo.hbonow"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["https://play.max.com", "hbomax://deeplink"], "supports_imdb": False, "priority": 7}, {"id": "appletv", "display_name": "Apple TV", "packages": ["com.apple.atve.androidtv.appletv", "com.apple.atve.sony.appletv"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["https://tv.apple.com"], "supports_imdb": False, "priority": 6}, {"id": "hulu", "display_name": "Hulu", "packages": ["com.hulu.livingroomplus", "com.hulu.plus"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["https://www.hulu.com"], "supports_imdb": False, "priority": 5}, {"id": "youtube", "display_name": "YouTube", "packages": ["com.google.android.youtube.tv", "com.google.android.youtube"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["vnd.youtube://results?search_query={query}"], "supports_imdb": False, "priority": 20}, {"id": "crunchyroll", "display_name": "Crunchyroll", "packages": ["com.crunchyroll.crunchyroid"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["crunchyroll://"], "supports_imdb": False, "priority": 3}, {"id": "tubi", "display_name": "Tubi", "packages": ["com.tubitv"], "strategy": "MEDIA_PLAY_SEARCH", "category": "legal", "uri_templates": [], "supports_imdb": False, "priority": 2}, {"id": "pluto", "display_name": "Pluto TV", "packages": ["tv.pluto.android"], "strategy": "MEDIA_PLAY_SEARCH", "category": "legal", "uri_templates": [], "supports_imdb": False, "priority": 2}, {"id": "bilibili", "display_name": "哔哩哔哩", "packages": ["tv.danmaku.bili", "com.bilibili.tv", "tv.danmaku.bilibilihd", "com.xx.blbl", "com.V2.blb5", "blbl.cat3399"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["bilibili://search?keyword={query}", "bilibili://"], "supports_imdb": False, "priority": 19}, {"id": "iqiyi", "display_name": "爱奇艺", "packages": ["com.qiyi.video", "com.qiyi.video.overlay"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["qiyi-iphone://"], "supports_imdb": False, "priority": 4}, {"id": "tencent", "display_name": "腾讯视频", "packages": ["com.tencent.qqlive"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["tenvideo://"], "supports_imdb": False, "priority": 4}, {"id": "youku", "display_name": "优酷", "packages": ["com.youku.phone"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["youku://"], "supports_imdb": False, "priority": 4}, {"id": "mango", "display_name": "芒果TV", "packages": ["com.hunantv.imgo.activity"], "strategy": "DEEP_LINK_URI", "category": "legal", "uri_templates": ["mgtv://"], "supports_imdb": False, "priority": 4}, {"id": "stremio", "display_name": "Stremio", "packages": ["com.stremio.one"], "strategy": "DEEP_LINK_URI", "category": "player", "uri_templates": ["stremio:///detail/movie/{imdb_id}", "stremio:///detail/series/{imdb_id}", "stremio:///search?search={query}"], "supports_imdb": True, "priority": 20}, {"id": "kodi", "display_name": "Kodi", "packages": ["org.xbmc.kodi"], "strategy": "MEDIA_PLAY_SEARCH", "category": "player", "uri_templates": [], "supports_imdb": False, "priority": 10}, {"id": "tvbox", "display_name": "TVBox", "packages": ["com.github.tvbox.osc", "com.github.tvbox.osc.tk", "com.github.tvbox.osc.bh", "com.fongmi.android.tv"], "strategy": "MEDIA_PLAY_SEARCH", "category": "player", "uri_templates": [], "supports_imdb": False, "priority": 15}, {"id": "plex", "display_name": "Plex", "packages": ["com.plexapp.android"], "strategy": "DEEP_LINK_URI", "category": "player", "uri_templates": ["plex://search?query={query}"], "supports_imdb": False, "priority": 8}, {"id": "emby", "display_name": "Emby", "packages": ["tv.emby.embyatv", "com.mb.android"], "strategy": "MEDIA_PLAY_SEARCH", "category": "player", "uri_templates": [], "supports_imdb": False, "priority": 7}, {"id": "jellyfin", "display_name": "Jellyfin", "packages": ["org.jellyfin.androidtv", "org.jellyfin.mobile"], "strategy": "MEDIA_PLAY_SEARCH", "category": "player", "uri_templates": [], "supports_imdb": False, "priority": 7}, {"id": "nova", "display_name": "Nova Player", "packages": ["org.courville.nova"], "strategy": "MEDIA_PLAY_SEARCH", "category": "player", "uri_templates": [], "supports_imdb": False, "priority": 5}, {"id": "vlc", "display_name": "VLC", "packages": ["org.videolan.vlc"], "strategy": "CLIPBOARD_AND_LAUNCH", "category": "player", "uri_templates": [], "supports_imdb": False, "priority": 3}, {"id": "mxplayer", "display_name": "MX Player", "packages": ["com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.pro"], "strategy": "CLIPBOARD_AND_LAUNCH", "category": "player", "uri_templates": [], "supports_imdb": False, "priority": 3}]}

_DOMAIN_GROUP = {1: "cn", 2: "cn", 3: "jp", 4: "kr"}


def watch_defaults(domain):
    """按影片产地给出 CN/GLOBAL 两组参考平台（供前端按用户地区过滤）。"""
    try:
        d = int(domain or 0)
    except Exception:
        d = 0
    g = _DOMAIN_GROUP.get(d, "default")
    out = []
    for region, table in WATCH_DEFAULT.items():
        picks = table.get(g) or table.get("default") or []
        for pid, label in picks:
            out.append({"region": region, "platform": pid, "label": label,
                        "cps_url": WATCH_PLATFORM_URL.get(pid, ""), "reference": True})
    return out


async def watch_options_for(env, work_id, movie=None):
    """正版观看渠道（CPS）：优先读 KV 精确表 watch_options[work_id]；
       无精确数据时按影片产地返回 CN/GLOBAL 两组常见正版平台（reference=True，仅供导流参考）。
       前端按用户 IP 地区（CN/GLOBAL）过滤展示；精确 CPS Tag 到手后上传 KV 即自动覆盖。"""
    try:
        table = await kv_json(env, "watch_options")
        opts = table.get(str(work_id)) or table.get(str(abs(int(work_id)))) or []
        if isinstance(opts, list) and opts:
            return opts
    except Exception:
        pass
    return watch_defaults((movie or {}).get("domain"))


async def app_routing_rules(env):
    """跨应用唤起规则表下发（方案 A / issue #6 / 2026-12-21）。

    语义：只有在 KV 显式配置了 app_routing_rules 且 targets 非空时才下发服务端表
    （用于 TVBox 派生包名热更新 / cn-intl 差异化 / 后台关档）；否则一律返回 404，
    由客户端 ApiClient.appRoutingRules() 失败回落其内置 v2.4.2 表（26 项）。

    关键点：绝不能用内置 APP_ROUTING_DEFAULT（旧 24 项）兜底返回 —— 客户端是
    "下发成功即整体覆盖"，旧表上线会把 v2.4.2 新增的 .jun / OK影视 / 影视仓 覆盖回退。
    也不返回空 targets（空表同样会被客户端当成有效下发而覆盖内置表）。"""
    try:
        data = await kv_json(env, "app_routing_rules")
        if isinstance(data, dict) and isinstance(data.get("targets"), list) and data["targets"]:
            return J(data)
    except Exception:
        pass
    # 方案 A：KV 未显式配置 → 404，客户端回落内置 v2.4.2 全量表，消除覆盖回退风险
    return J({"detail": "not found"}, 404)


# ------------------------------------------------------------------ APP 版本验证 / 强制升级
# 设计（2026-12-21）：客户端启动时带 platform + 当前 versionCode 请求本接口，服务端返回
# 最新版本、是否需要更新、是否强制。版本配置存 KV「app:versions」，运营可用 OPS_KEY 保护的
# POST /v1/ops/app-version 热更新（改 force / min_code / 版本号无需改代码重部署）。
# 本常量仅作 KV 未配置时的兜底，三端 versionCode 序列独立（phone/tv/tvx5 包名不同），必须分平台配置。
APP_VERSIONS_DEFAULT = {
    "version": 1,
    "updated": "2026-12-21",
    "apps": {
        "phone": {
            "latest_code": 12, "latest_version": "1.0.10", "min_code": 8, "force": False,
            "apk_url": "https://truegrid.cc.cd/apk/pinwei-v1.0.10-phone.apk",
            "download_url": "https://truegrid.cc.cd/",
            "notes": "登录体验优化；APP 内检查更新可用。",
        },
        "tv": {
            "latest_code": 10, "latest_version": "2.5.0", "min_code": 8, "force": False,
            "apk_url": "https://truegrid.cc.cd/apk/pinwei-tvnative-v2.5.0.apk",
            "download_url": "https://truegrid.cc.cd/",
            "notes": "新增左边栏、扫码登录、键鼠注册登录、账户分级菜单。",
        },
        "tvx5": {
            "latest_code": 12, "latest_version": "1.0.10", "min_code": 8, "force": False,
            "apk_url": "https://truegrid.cc.cd/apk/pinwei-v1.0.10-tvx5.apk",
            "download_url": "https://truegrid.cc.cd/",
            "notes": "X5 内核版，配套 TVBox 系root场景。",
        },
    },
}

# KV 版本配置不走 kv_json 的全局 CACHE：运营改版后必须立刻生效，不能被进程缓存挡住。
async def _app_versions(env):
    cfg = None
    try:
        raw = await env.KV.get("app:versions", "text")
        if raw is not None:
            cfg = json.loads(to_py(raw))
    except Exception:
        cfg = None
    if not isinstance(cfg, dict) or not isinstance(cfg.get("apps"), dict) or not cfg["apps"]:
        cfg = APP_VERSIONS_DEFAULT
    return cfg


def _cmp_code(a, b):
    """versionCode 整数比较：a<b 返回 -1，a>b 返回 1，相等 0。非法值当 0。"""
    try:
        a = int(a)
    except Exception:
        a = 0
    try:
        b = int(b)
    except Exception:
        b = 0
    return -1 if a < b else (1 if a > b else 0)


async def app_version(env, platform, current_code):
    """GET /v1/app/version — 客户端版本验证。未识别平台回落 phone。"""
    platform = (platform or "phone").strip().lower()
    if platform not in ("phone", "tv", "tvx5"):
        platform = "phone"
    cfg = await _app_versions(env)
    app = cfg["apps"].get(platform) or cfg["apps"].get("phone") or {}
    latest_code = app.get("latest_code", 0)
    min_code = app.get("min_code", 0)
    try:
        min_code = int(min_code)
    except Exception:
        min_code = 0
    need = _cmp_code(current_code, latest_code) < 0
    force = bool(app.get("force")) or (min_code > 0 and _cmp_code(current_code, min_code) < 0)
    return J({
        "platform": platform,
        "current_code": _safe_int(current_code),
        "latest_code": _safe_int(latest_code),
        "latest_version": str(app.get("latest_version") or ""),
        "need_update": need,
        "force": force,
        "min_code": min_code,
        "apk_url": str(app.get("apk_url") or ""),
        "download_url": str(app.get("download_url") or ""),
        "qr_url": str(app.get("qr_url") or ""),
        "notes": str(app.get("notes") or ""),
        "updated": str(cfg.get("updated") or ""),
    })


def _safe_int(v):
    try:
        return int(v)
    except Exception:
        return 0


async def ops_set_app_version(env, body):
    """POST /v1/ops/app-version — OPS_KEY 保护。热更新版本配置，支持整体替换或单平台补丁。"""
    if not isinstance(body, dict):
        return J({"error": "invalid body"}, 400)
    cfg = await _app_versions(env)
    apps = dict(cfg.get("apps") or {})
    patch = body.get("apps") if isinstance(body.get("apps"), dict) else None
    if patch is not None:
        # 整体替换 apps（运营给完整配置）
        for k, v in patch.items():
            if k in ("phone", "tv", "tvx5") and isinstance(v, dict):
                apps[k] = v
    else:
        # 单平台补丁：{"platform":"tv","force":true,...}
        plat = str(body.get("platform") or "").strip().lower()
        if plat not in ("phone", "tv", "tvx5"):
            return J({"error": "platform must be phone|tv|tvx5"}, 400)
        cur = dict(apps.get(plat) or {})
        for f in ("latest_code", "latest_version", "min_code", "force", "apk_url", "download_url", "qr_url", "notes"):
            if f in body:
                cur[f] = body[f]
        apps[plat] = cur
    out = {"version": 1, "updated": str(body.get("updated") or _time.strftime("%Y-%m-%d")), "apps": apps}
    await env.KV.put("app:versions", json.dumps(out, ensure_ascii=False))
    # 若该 KV 曾误入全局 CACHE，清掉避免旧值残留
    CACHE.pop("app:versions", None)
    return J({"ok": True, "updated": out["updated"], "platforms": sorted(apps.keys())})


async def ops_set_hot_search(env, body):
    """POST /v1/ops/hot-search — OPS_KEY 保护。热搜服务端急停开关热更新。

    请求体：{"enabled": true|false}（可选 "note": "原因"）
    行为：写 KV `app:hot_search` = {"enabled": <bool>, "updated": ..., "note": ...}。
    该键**不走全局 CACHE**（读时用 env.KV.get 直读），故写入后**下一次请求立即生效**，
    不需要重新部署 Worker、不需要发版、不需要用户更新 APP。

    典型用法（线上出问题时的急救）：
      关停：curl -X POST "https://api.truegrid.cc.cd/v1/ops/hot-search?key=$OPS_KEY" \
              -H 'Content-Type: application/json' -d '{"enabled":false,"note":"xxx"}'
      恢复：同上，把 enabled 改为 true
    """
    if not isinstance(body, dict):
        return J({"error": "invalid body"}, 400)
    if "enabled" not in body:
        return J({"error": "missing field: enabled"}, 400)
    enabled = bool(body.get("enabled"))
    out = {"enabled": enabled,
           "updated": str(body.get("updated") or _time.strftime("%Y-%m-%d %H:%M")),
           "note": str(body.get("note") or "")}
    await env.KV.put("app:hot_search", json.dumps(out, ensure_ascii=False))
    CACHE.pop("app:hot_search", None)
    return J({"ok": True, "enabled": enabled, "updated": out["updated"]})


# 2.54-9：与 build_mirror.DOMAIN_MAP / region 口径严格一致（产地 ISO2 → domain / region）
_FB_DOMAIN_MAP = {"CN": 1, "HK": 2, "TW": 2, "JP": 3, "KR": 4, "US": 5, "CA": 5}
_FB_REGION_MAP = {"CN": "cn", "HK": "hk", "TW": "tw", "JP": "jp", "KR": "kr", "US": "us", "CA": "us"}
_FB_EUROPE = {"AL","AD","AT","BY","BE","BA","BG","HR","CZ","DK","EE","FI","FR","DE","GR","HU",
              "IS","IE","IT","LV","LI","LT","LU","MT","MD","MC","ME","NL","MK","NO","PL","PT",
              "RO","RU","SM","RS","SK","SI","ES","SE","CH","UA","GB"}
_FB_LATAM = {"MX","BR","AR","CL","CO","PE","VE","EC","BO","PY","UY","CU","DO","HT",
             "GT","HN","SV","NI","CR","PA","PR","BZ"}
_FB_SEA = {"TH","VN","ID","MY","SG","PH","MM","KH","LA","BN","TL"}
for _c in _FB_EUROPE: _FB_DOMAIN_MAP.setdefault(_c, 6); _FB_REGION_MAP.setdefault(_c, "eu")
for _c in _FB_LATAM: _FB_DOMAIN_MAP.setdefault(_c, 7); _FB_REGION_MAP.setdefault(_c, "latam")
for _c in _FB_SEA: _FB_DOMAIN_MAP.setdefault(_c, 8); _FB_REGION_MAP.setdefault(_c, "sea")
_FB_DOMAIN_MAP.setdefault("IN", 9); _FB_REGION_MAP.setdefault("IN", "in")


async def detail_fallback(env, mid, uid, lang="zh", code=None):
    """2.54-9（P0）：热搜/榜单已下发 tmdb_id 但未入内容库的作品，实时 TMDB 兜底详情。
    仅合法正整数 id 触发；复用 credits_i18n 的 v4 缓存与 brief_meta，独立 KV 键 TTL 24h，
    不加载整本 catalog / dbucket，避免 Workers CPU 超限；合规隐藏名单已由 detail() 前置拦截。"""
    try:
        mid = int(mid)
    except (TypeError, ValueError):
        return J({"detail": "movie not found"}, 404)
    if mid <= 0 or mid > 100000000:
        return J({"detail": "movie not found"}, 404)
    code = code or LANG_KEY.get(lang or "zh", "zh")
    ck = "detail_fallback_%s_%d" % (code, mid)
    try:
        raw = to_py(await env.KV.get(ck, "text"))
        if raw:
            cached = json.loads(raw)
            if isinstance(cached, dict) and cached.get("detail_fallback"):
                if uid:
                    cached["my_state"] = (await marks_of(env, uid)).get(mid, {}).get("state")
                return J(cached)
    except Exception:
        pass
    local = await credits_i18n(env, mid, lang)
    if not local or not (local.get("overview") or local.get("cast") or local.get("directors")):
        return J({"detail": "movie not found"}, 404)
    bm = local.get("brief_meta") or {}
    countries = bm.get("countries") or []
    domain, region = None, "other"
    for cc in countries:
        if cc in _FB_DOMAIN_MAP:
            domain = _FB_DOMAIN_MAP[cc]
            region = _FB_REGION_MAP.get(cc, "other")
            break
    meta = await kv_json(env, "meta")
    dn = domain_names(meta)
    await i18n_dict(env)
    gids = bm.get("genre_ids") or []
    genres = [GENRE_CN[g] for g in gids if g in GENRE_CN]
    title = bm.get("title") or ""
    va = round(float(bm.get("vote_avg") or 0), 1)
    out = {
        "id": mid, "title": title, "title_orig": bm.get("title_orig") or "",
        "year": bm.get("year"), "work_type": "movie", "seasons": 1, "episodes": 1,
        "domain": domain, "domain_name": tr_label(dn.get(domain, ""), code, "regions"),
        "region": region, "countries": countries, "lang_tags": [],
        "vote_avg": va, "vote_count": bm.get("vote_count"),
        "score5": round(max(0, min(5, va / 2)), 1), "score_src": "TMDB",
        "genres": [tr_label(g, code, "genres") for g in genres],
        "poster": poster_url(bm.get("poster_path")),
        "overview": local.get("overview") or "",
        "poster_hd": local.get("poster_hd"), "backdrop": local.get("backdrop"),
        "directors": local.get("directors") or [], "cast": local.get("cast") or [],
        "writers": local.get("writers") or [], "crew": local.get("crew") or {},
        "tags": {}, "quality_tier": None, "video_links": [],
        "content_model": {"work_id": mid, "work_type": "movie",
                          "seasons": [{"season": 1, "episodes": [{"episode": 1, "title": title}]}]},
        "detail_fallback": True,
    }
    try:
        out["watch_options"] = await watch_options_for(env, mid, bm)
    except Exception:
        out["watch_options"] = []
    if uid:
        out["my_state"] = (await marks_of(env, uid)).get(mid, {}).get("state")
    try:
        await env.KV.put(ck, json.dumps(out, ensure_ascii=False), {"expirationTtl": 86400})
    except Exception:
        pass
    return J(out)


async def detail(env, mid, uid, lang="zh"):
    # 大陆合规：命中隐藏名单返回统一文案占位（与列表搜索口径一致），不暴露真实内容
    if _cn_hidden(mid):
        return J({**blocked_card(mid), "content_model": {"work_type": "movie"}})
    # 只读一个按 id 分桶的小表（~1MB），避免解析整本 19MB catalog 触发 CPU 超限
    code = LANG_KEY.get(lang or "zh", "zh")
    key = "dbucket_" + code + "_" + str(mid % 24)
    # 2.54-9：kv_json 对缺桶会抛 RuntimeError，必须捕获后转兜底，否则仍未 404
    try:
        m = (await kv_json(env, key)).get(str(mid))
    except (RuntimeError, TypeError, ValueError):
        m = None
    if not m:
        return await detail_fallback(env, mid, uid, lang, code)
    tags = await kv_json(env, "tags")
    meta = await kv_json(env, "meta")
    dn = domain_names(meta)
    await i18n_dict(env)
    out = brief(m, dn, lang)
    out["domain_name"] = tr_label(out.get("domain_name"), code, "regions")
    out["genres"] = [tr_label(g, code, "genres") for g in (out.get("genres") or [])]
    localized_tags = {}
    for dim, vals in (tags.get(str(mid)) or {}).items():
        dk = tr_label(dim, code, "dimensions")
        localized_tags[dk] = [tr_label(v, code, "tags") for v in vals]
    out.update({"overview": m.get("overview"), "quality_tier": m.get("quality_tier"),
                "directors": [], "cast": [], "tags": localized_tags,
                "video_links": m.get("video_links") or []})
    # 内容模型 Work → Season → Episode：当前均为电影（单季单集特例）；
    # 剧集/综艺上线后在此填充 seasons/episodes 明细，无需改动前端展示层。
    out["content_model"] = {
        "work_id": mid, "work_type": out.get("work_type") or "movie",
        "seasons": [{"season": 1, "episodes": [{"episode": 1, "title": out.get("title")}]}],
    }
    out["watch_options"] = await watch_options_for(env, mid, m)
    # v0.9.0：TMDB credits 优先（跨语言补齐主演，中文尤其需要），失败回退 people 反查。
    # v0.9.1：同一 TMDB 请求顺带取 overview，简介也改为 TMDB 实时优先、快照兜底。
    # 2.54-9：people 快照约 7.9MB，每次解析会推高 Pyodide 内存/CPU 引发 500/503；
    # 仅当 TMDB 结果缺少导演或主演时才回退加载 people_reverse。
    local = await credits_i18n(env, mid, lang)
    if local:
        if local.get("overview"):
            out["overview"] = local["overview"]
        # v1.17：详情专用大图，与列表 poster(w342) 分开写入，避免污染海报墙缓存
        if local.get("poster_hd"):
            out["poster_hd"] = local["poster_hd"]
        if local.get("backdrop"):
            out["backdrop"] = local["backdrop"]
        if local["directors"] or local["cast"]:
            out["directors"] = local["directors"]
            out["cast"] = local["cast"]
        # 2.54-8：编剧独立于导演/主演输出，仅 writer 有值时也带 writers + crew.writer
        if local.get("writers"):
            out["writers"] = local["writers"]
        if local.get("crew"):
            out["crew"] = local["crew"]
    if not (out["directors"] and out["cast"]):
        for role, name in (await people_reverse(env)).get(mid, []):
            if role == "导演" and len(out["directors"]) < 5:
                out["directors"].append(name)
            elif role == "演员" and len(out["cast"]) < 8:
                out["cast"].append(name)
    if uid:
        marks = await marks_of(env, uid)
        out["my_state"] = marks.get(mid, {}).get("state")
    return J(out)


# ------------------------------------------------------------------ 路由
class Default(WorkerEntrypoint):
    async def fetch(self, request):
        try:
            return await self.route(request)
        except Exception as e:
            return J({"error": str(e)}, 500)

    async def route(self, request):
        env = self.env
        u = urlsplit(request.url)
        path = u.path.rstrip("/") or "/"
        q = parse_qs(u.query)
        g = lambda k, d="": (q.get(k) or [d])[0]
        method = request.method.upper()
        # 大陆合规隐藏：每个请求入口判定一次 IP 归属，写入请求级 ContextVar（隔离并发，不污染缓存）。
        _cc = ""
        try:
            _cf = getattr(request, "cf", None)
            if _cf is not None:
                try:
                    _cc = str(_cf.get("country") or "")
                except Exception:
                    _cc = str(getattr(_cf, "country", "") or "")
        except Exception:
            _cc = ""
        if not _cc:
            _cc = str(request.headers.get("CF-IPCountry", "") or "")
        _is_cn.set(_cc.strip().upper() == "CN")
        if method == "OPTIONS":
            return OPTIONS()

        if path == "/health":
            _zp = False
            try:
                _zp = bool((getattr(env, "ZHIPU_API_KEY", "") or "").strip())
            except Exception:
                pass
            return J({"ok": True, "backend": "native-kv-d1", "cached": len(CACHE),
                      "ai": bool(getattr(env, "AI", None)), "zhipu": _zp})
        # v1.60 Workers AI chat：受 OPS_KEY 保护，避免公开薅额度。OpenAI 兼容 messages 入参。
        if method == "POST" and path == "/v1/ai/chat":
            _key = g("key") or request.headers.get("X-Ops-Key", "")
            _ok = await _ops_authorized(env, _key)
            try:
                _body = to_py(await request.json())
            except Exception:
                _body = {}
            return await ai_chat(env, _body, _ok)
        # 运维端点（v1.29）：批量预建注册用户推荐库；密钥取 [vars] OPS_KEY，不下发前端。
        if path == "/v1/ops/feedback":
            _key = g("key") or request.headers.get("X-Ops-Key", "")
            if not await _ops_authorized(env, _key):
                return J({"error": "forbidden"}, 403)
            return await list_feedback(env, int(g("limit", "100") or 100))
        if path in ("/v1/ops/prewarm", "/v1/ops/users"):
            _key = g("key") or request.headers.get("X-Ops-Key", "")
            if not await _ops_authorized(env, _key):
                return J({"error": "forbidden"}, 403)
            if path == "/v1/ops/users":
                return J({"users": await ops_list_users(env,
                          only_unbuilt=g("only_unbuilt", "0") in ("1", "true"),
                          limit=int(g("limit", "500") or 500))})
            _kinds = g("kind", "both")
            _kinds = ("movie", "tv") if _kinds == "both" else (_kinds,)
            return J(await ops_prewarm(env,
                     only_unbuilt=g("only_unbuilt", "1") not in ("0", "false"),
                     kinds=tuple(k for k in _kinds if k in ("movie", "tv")),
                     limit=int(g("limit", "3") or 3),
                     uid=g("uid", "") or None))
        if path == "/v1/geo":
            # UI 语言 IP 兜底：只回传 Cloudflare 注入的国家码，不做定位、不写库。
            # 前端读取顺序：手动存储 > navigator.language > 本接口 > 默认 zh-CN。
            # CPS 正版路由另算，与本接口无关。
            cc = ""
            try:
                cf = getattr(request, "cf", None)
                if cf is not None:
                    try:
                        cc = str(cf.get("country") or "")
                    except Exception:
                        cc = str(getattr(cf, "country", "") or "")
            except Exception:
                cc = ""
            if not cc:
                cc = str(request.headers.get("CF-IPCountry", "") or "")
            cc = cc.upper()[:2] if cc else ""
            # region 供 CPS 正版渠道地区路由直接消费：CN→大陆渠道，其余→GLOBAL。
            return J({"country": cc, "region": "CN" if cc == "CN" else ("GLOBAL" if cc else "")})
        if method == "GET" and path == "/v1/app_routing_rules":
            return await app_routing_rules(env)
        # APP 版本验证：公开 GET（客户端启动/账户页调用），带 platform + v(versionCode)
        if method == "GET" and path == "/v1/app/version":
            return await app_version(env, g("platform", "phone"), g("v", "0"))
        # APP 版本配置热更新：OPS_KEY 保护，运营改版本号/强制升级开关无需重部署
        if method == "POST" and path == "/v1/ops/app-version":
            _key = g("key") or request.headers.get("X-Ops-Key", "")
            if not await _ops_authorized(env, _key):
                return J({"error": "forbidden"}, 403)
            return await ops_set_app_version(env, to_py(await request.json()))
        # 热搜急停开关热更新：OPS_KEY 保护，线上出问题可秒关热搜（不重部署、不发版）
        if method == "POST" and path == "/v1/ops/hot-search":
            _key = g("key") or request.headers.get("X-Ops-Key", "")
            if not await _ops_authorized(env, _key):
                return J({"error": "forbidden"}, 403)
            try:
                _body = to_py(await request.json())
            except Exception:
                _body = {}
            return await ops_set_hot_search(env, _body)
        if path == "/v1/meta/filter-options":
            return await filter_options(env)
        if path == "/v1/i18n/tags":
            return J(await i18n_dict(env))
        if method == "POST" and path == "/v1/auth/auto-register":
            return await auto_register(env)
        if method == "POST" and path == "/v1/auth/register":
            return await register(env, to_py(await request.json()), request.headers.get("user-agent", ""))
        if method == "POST" and path == "/v1/auth/login":
            return await login(env, to_py(await request.json()), request.headers.get("user-agent", ""))
        # v1.52 找回密码：请求临时码 + 用临时码登录（未配置发信时降级为内测直显）
        if method == "POST" and path == "/v1/auth/reset-request":
            return await password_reset_request(env, to_py(await request.json()), request.headers.get("user-agent", ""))
        if method == "POST" and path == "/v1/auth/reset-login":
            return await password_reset_login(env, to_py(await request.json()), request.headers.get("user-agent", ""))
        if method == "POST" and path == "/v1/auth/reset-password":
            return await password_reset_set_password(env, to_py(await request.json()), request.headers.get("user-agent", ""))
        # v1.72 密保问题找回：① 取问题 ② 验答案发码；改密码仍走 reset-password（by=security）
        if method == "POST" and path == "/v1/auth/security-question":
            return await security_question(env, to_py(await request.json()), request.headers.get("user-agent", ""))
        if method == "POST" and path == "/v1/auth/security-verify":
            return await security_verify(env, to_py(await request.json()), request.headers.get("user-agent", ""))
        if method == "POST" and path == "/v1/auth/tv-code":
            return await tv_code(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/auth/tv-code/login":
            return await tv_code_login(env, to_py(await request.json()))
        if path == "/v1/auth/session":
            r = await session_user(env, g("token"))
            return J(auth_payload(r)) if r else J({"error": "会话无效"}, 401)
        if path == "/v1/user/profile":
            uid = await resolve_uid(env, {"user_id": g("user_id"), "token": g("token")})
            return await profile(env, uid) if uid else J({"error": "缺少用户身份"}, 400)
        if method == "POST" and path == "/v1/user/profile/update":
            return await update_profile(env, to_py(await request.json()))
        # ---- 账号管理四模块 ----
        if path == "/v1/user/prefs":
            uid = await resolve_uid(env, {"user_id": g("user_id"), "token": g("token")})
            return J(await user_prefs(env, uid))
        if method == "POST" and path == "/v1/user/prefs/update":
            return await save_user_prefs(env, to_py(await request.json()))
        if path == "/v1/user/stats":
            return await user_stats(env, {"user_id": g("user_id"), "token": g("token")})
        if path == "/v1/user/export":
            return await user_export(env, {"user_id": g("user_id"), "token": g("token")})
        if method == "DELETE" and path == "/v1/user/data":
            return await user_clear_data(env, to_py(await request.json()))
        if path == "/v1/user/devices":
            return await user_devices(env, {"user_id": g("user_id"), "token": g("token")},
                                      request.headers.get("user-agent", ""))
        if method == "DELETE" and path == "/v1/user/devices":
            return await device_logout(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/auth/change-password":
            return await change_password(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/auth/logout":
            return await logout(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/user/calibrated":
            b = to_py(await request.json())
            return await set_calibrated(env, b.get("user_id"), b.get("calibrated", True))
        if method == "POST" and path == "/v1/marks":
            b = to_py(await request.json())
            await set_mark(env, b["user_id"], b["movie_id"], b.get("state"), b.get("scene", "detail"))
            return J({"ok": True})
        if path == "/v1/user/marks":
            return await get_marks(env, g("user_id"))
        if method == "GET" and path == "/v1/user/marks/full":
            uid = await resolve_uid(env, {"user_id": g("user_id"), "token": g("token")})
            return await user_marks_full(env, uid) if uid else J({"error": "缺少用户身份"}, 400)
        if method == "POST" and path == "/v1/user/marks/full":
            return await set_mark_full(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/user/event":
            return await record_event(env, to_py(await request.json()))
        if method == "GET" and path == "/v1/user/events":
            uid = await resolve_uid(env, {"user_id": g("user_id"), "token": g("token")})
            return J({"items": await events_of(env, uid)}) if uid else J({"error": "缺少用户身份"}, 400)
        if method == "POST" and path == "/v1/feedback/submit":
            try:
                _fb = to_py(await request.json())
            except Exception:
                _fb = {}
            return await submit_feedback(env, _fb)
        if path == "/v1/feedback/mine":  # v1.52 用户查看自己提交的反馈
            return await mine_feedback(env, g("user_id"), g("anon_id"))
        if method == "POST" and path == "/v1/user/search-history":
            return await save_search_history(env, to_py(await request.json()))
        if method == "GET" and path == "/v1/user/search-history":
            uid = await resolve_uid(env, {"user_id": g("user_id"), "token": g("token")})
            return J({"items": await get_search_history(env, uid, min(int(g("limit", "30") or 30), 60))}) if uid else J({"items": []})
        if method == "DELETE" and path == "/v1/user/search-history":
            try:
                _shb = to_py(await request.json())
            except Exception:
                _shb = {}
            uid = await resolve_uid(env, {"user_id": g("user_id") or _shb.get("user_id", ""),
                                          "token": g("token") or _shb.get("token", "")})
            return await clear_search_history(env, uid, str(_shb.get("query") or "")) if uid else J({"ok": True})
        if method == "POST" and path == "/v1/pair/create":
            try:
                _pcb = to_py(await request.json())
            except Exception:
                _pcb = {}
            return await pair_create(env, _pcb)
        if method == "POST" and path == "/v1/pair/push":
            return await pair_push(env, to_py(await request.json()))
        if method == "GET" and path == "/v1/pair/poll":
            return await pair_poll(env, g("code"))
        if method == "GET" and path == "/v1/pair/info":
            return await pair_info(env, g("code"))
        if method == "GET" and path == "/v1/user/context":
            uid = await resolve_uid(env, {"user_id": g("user_id"), "token": g("token")})
            return await user_context(env, uid) if uid else J({"error": "缺少用户身份"}, 400)
        if path == "/v1/user/list":
            return await user_list(env, g("user_id"), g("kind", g("type", "watchlist")),
                                   int(g("limit", "120")), int(g("offset", "0")), g("lang", "zh"))
        if path == "/v1/taste/options":
            return await taste_options(env)
        if method == "POST" and path == "/v1/taste/search":
            return await taste_search(env, to_py(await request.json()), g("lang", "zh"))
        if method == "POST" and path == "/v1/taste/candidates":
            return await taste_candidates(env, to_py(await request.json()))
        if method == "GET" and path == "/v1/taste/profile":
            return await get_taste_profile(env, {"token": g("token", "")})
        if path == "/v1/talents/seed":
            return await seed_talents_list(env)
        if method == "POST" and path == "/v1/taste/like-person":
            return await taste_like_person(env, to_py(await request.json()))
        # 2.62-8：存量喜欢影人批量头像解析（名字 → person_id + photo，KV 缓存）
        if method == "POST" and path == "/v1/taste/people_avatar":
            return await taste_people_avatar(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/taste/profile":
            return await save_taste_profile(env, to_py(await request.json()))
        if path == "/v1/coldstart/options":
            return await cold_options(env, g("lang", "zh"))
        if method == "POST" and path == "/v1/coldstart/profile":
            return await save_taste(env, to_py(await request.json()))
        if path == "/v1/coldstart/batch":
            return await cold_batch(env, g("user_id"), int(g("limit", "10")), g("lang", "zh"),
                                    await taste_of(env, g("user_id")))
        if method == "POST" and path == "/v1/coldstart/answer":
            return await cold_answer(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/demand":
            return await submit_demand(env, to_py(await request.json()))
        # 有限精选：一次恰好 24 部（12 硬偏好 + 6 影星导演 + 3 平替 + 3 大冒险），
        # 换一批靠 exclude 整批替换 + batch_seed 轮换，不无限翻页。
        if path == "/v1/recommend/curated":
            excluded = [int(x) for x in re.findall(r"\d+", g("exclude", ""))][:400]
            uid = g("user_id") or ""
            if uid == "guest":
                uid = ""
            _lang = g("lang", "zh")
            _region = g("region", "all") or "all"
            _ltags = g("langTags", "") or ""
            _bseed = int(g("batch_seed", "0") or 0)
            # v1.22：注册用户走「物化推荐库」——一次 D1 读取 + 即时筛选，取未显示的最高优先级 20 部。
            # 失败（未建库/算法不可用）自动回退到原实时算法，保证不空手。
            if uid:
                try:
                    _lib = await serve_user_reco_lib(env, uid, "movie", _lang, _region, _ltags)
                    if _lib is not None:
                        return _lib
                except Exception:
                    pass
            # 游客结果缓存：电影精选冷启动 3-4s，缓存后新访客秒出；登录用户依赖画像不缓存。
            _ck = ""
            if not uid:
                import hashlib
                _raw = "|".join([_lang, _region, _ltags, str(_bseed),
                                 ",".join(str(x) for x in excluded[:60])])
                _ck = "rcur:movie:v24:" + hashlib.md5(_raw.encode("utf-8")).hexdigest()
                try:
                    _hit = await env.KV.get(_ck, "text")
                    if _hit:
                        return J(json.loads(to_py(_hit)))
                except Exception:
                    pass
            resp = await recommend_curated(env, uid, _lang, excluded, _bseed, _region, _ltags)
            if resp is None:
                return J({"error": "推荐算法暂不可用", "items": []}, 503)
            # 2.54-14/15：地区/语言/频道/票数三道闸门已在 recommend_curated 内下推并完成出口复检
            # （否则会把"回收补足"的影片再砍一遍导致不足 20）；排序维度（若有）仍走出口。
            final = resp
            if _ck:
                try:
                    _body = json.loads(to_py(await final.text()))
                    await env.KV.put(_ck, json.dumps(_body, ensure_ascii=False), {"expirationTtl": 21600})
                    return J(_body)
                except Exception:
                    pass
            return final
        if path == "/v1/recommend/tv/curated":
            excluded = [int(x) for x in re.findall(r"\d+", g("exclude", ""))][:400]
            _tv_uid = g("user_id") or ""
            if _tv_uid == "guest":
                _tv_uid = ""
            _lang = g("lang", "zh")
            _region = g("region", "all") or "all"
            _ltags = g("langTags", "") or ""
            _bseed = int(g("batch_seed", "0") or 0)
            # v1.22：注册用户走物化推荐库（剧集），失败回退实时算法。
            if _tv_uid:
                try:
                    _lib = await serve_user_reco_lib(env, _tv_uid, "tv", _lang, _region, _ltags)
                    if _lib is not None:
                        return _lib
                except Exception:
                    pass
            # 游客结果缓存：剧集精选接口每次 5-8s（全量剧集适配+建图），游客结果固定，
            # 缓存 6 小时可让所有新访客秒出。登录用户依赖个人画像，绝不缓存。
            _ck = ""
            if not _tv_uid or _tv_uid == "guest":
                import hashlib
                _raw = "|".join([_lang, _region, _ltags, str(_bseed),
                                 ",".join(str(x) for x in excluded[:60])])
                _ck = "rcur:tv:v24:" + hashlib.md5(_raw.encode("utf-8")).hexdigest()
                try:
                    _hit = await env.KV.get(_ck, "text")
                    if _hit:
                        return J(json.loads(to_py(_hit)))
                except Exception:
                    pass
            resp = await recommend_tv_curated(env, _tv_uid, _lang, excluded, _bseed, _region, _ltags)
            if resp is None:
                return J({"error": "推荐算法暂不可用", "items": []}, 503)
            if _ck:
                try:
                    _body = json.loads(to_py(await resp.text()))
                    await env.KV.put(_ck, json.dumps(_body, ensure_ascii=False), {"expirationTtl": 21600})
                    return J(_body)
                except Exception:
                    pass
            return resp
        if path == "/v1/recommend":
            excluded = [int(x) for x in re.findall(r"\d+", g("exclude", ""))][:400]
            # v1.3：limit 默认 10（设计书每页 10 部），最大 24。
            rlim = max(1, min(24, int(g("limit", "10") or 10)))
            uid = g("user_id") or ""
            if uid == "guest":
                uid = ""  # v1.3：游客走轻量序列快速路径，不加载 22MB 快照
            cursor = g("cursor", "") or None
            reco_region = g("region", "all") or "all"
            reco_sort_by = g("sort", "") or ""
            reco_lang = g("langTags", "") or ""
            # v1.3 漏斗优先；个性化路径异常/超限时降级到轻量序列，绝不返回 5xx。
            resp = None
            try:
                resp = await recommend_v13(env, uid, g("lang", "zh"), cursor, rlim, excluded)
            except Exception:
                pass
            if resp is None:
                resp = await _rec_fast_page(env, g("lang", "zh"), cursor, rlim, excluded)
            if resp is None:
                resp = await recommend_v2(env, uid, g("lang", "zh"),
                                          int(g("offset", "0")), rlim, excluded)
            return await apply_reco_filters(resp, reco_region, reco_sort_by, g("lang", "zh"), reco_lang)
        if path == "/v1/recommend/tv":
            rlim = max(1, min(24, int(g("limit", "12") or 12)))
            return await recommend_tv(env, g("user_id") or "", g("lang", "zh"),
                                      g("region", "all") or "all", g("sort", "hot") or "hot",
                                      int(g("offset", "0")), rlim,
                                      [int(x) for x in re.findall(r"\d+", g("exclude", ""))][:400],
                                      g("langTags", "") or "")
        if path == "/v1/rec/history":
            # v1.3 §3.2 曾经推荐库：曝光过的作品（供库页 Tab 找回）
            uid = g("user_id") or ""
            if not uid:
                return J({"items": []})
            try:
                await ensure_rec_feedback_table(env)
                rows = await d1_all(env,
                    "SELECT work_id, funnel, created_at FROM rec_exposure "
                    "WHERE user_id=? ORDER BY created_at DESC LIMIT 300", (uid,))
                light, meta, _, _, by_id = await light_ctx(env, g("lang", "zh"),
                                                            need_index=False, need_tags=False)
                dn = domain_names(meta)
                items = []
                for r in rows:
                    m = by_id.get(int(r.get("work_id") or 0))
                    if m:
                        b = brief(m, dn, g("lang", "zh"))
                        b["funnel"] = r.get("funnel") or ""
                        items.append(b)
                return J({"items": items, "count": len(items)})
            except Exception:
                return J({"items": []})
        if method == "POST" and path == "/v1/rec/feedback":
            return await rec_feedback(env, to_py(await request.json()))
        if path == "/v1/home/grid":
            excluded = [int(x) for x in re.findall(r"\d+", g("exclude", ""))][:40]
            return await home_grid(env, g("user_id"), int(g("offset", "0")), g("lang", "zh"),
                                   g("slot", "") or None,
                                   min(int(g("limit", "1")), 12) if g("slot") else None,
                                   excluded)
        if method == "POST" and path == "/v1/filter/query":
            return await filter_query(env, to_py(await request.json()), g("lang", "zh"))
        if method == "POST" and path == "/v1/filter/count":
            return await filter_query(env, to_py(await request.json()), g("lang", "zh"), True)
        if method == "POST" and path == "/v1/filter/facets":
            return await filter_facets(env)
        if path == "/v1/hot":
            return await hot_list(env, g("group", ""), g("lang", "zh"),
                                  g("region", ""), g("sort", ""), g("minScore", "0"),
                                  g("yearFrom", "0"), g("langTags", "") or "")
        if path == "/v1/hot/search":
            # B4 搜索热搜：token 可放 Authorization 头或 ?token=（用于读登录画像的区域/语言偏好）
            _tok = ""
            _ah = str(request.headers.get("Authorization") or "")
            if _ah.lower().startswith("bearer "):
                _tok = _ah[7:].strip()
            elif g("token"):
                _tok = str(g("token"))
            return await hot_search_list(env, g("lang", ""), g("region", ""),
                                         g("limit", "10") or "10", _tok, _cc,
                                         str(request.headers.get("Accept-Language") or ""))
        if path == "/v1/similar":
            return await similar_get(env, g("tmdb_id", ""), g("work_type", "movie"),
                                     g("lang", "zh"), g("limit", "10"))
        if path == "/v1/charts":
            return await charts_list(env, g("key", ""), g("sort", ""))
        if path == "/v1/works/master":
            return await works_master_get(env, g("q", ""), g("type", ""),
                                          int(g("limit", "60")), int(g("offset", "0")),
                                          g("eligible", "1") != "0")
        if path == "/v1/works/options":
            return await works_options(env, g("channel", "series"))
        if path == "/v1/works/search":
            return J(await works_search(env, g("q"), g("scope", "series"),
                                        min(int(g("limit", "24")), 60),
                                        int(g("offset", "0")), g("lang", "zh")))
        if path == "/v1/search":
            scope = g("scope", "")
            lim, off, qlang = min(int(g("limit", "24")), 60), int(g("offset", "0")), g("lang", "zh")
            if scope in WORK_TYPES:
                return J(await works_search(env, g("q"), scope, lim, off, qlang))
            if scope == "all":
                return J(await unified_search(env, g("q"), lim, off, qlang))
            return J(await search(env, g("q"), lim, off, qlang))
        if path == "/v1/person/search":
            return await person_search(env, g("q"), min(int(g("limit", "10")), 20), g("lang", "zh"))
        if path == "/v1/person/detail":
            return await person_detail(env, g("id"), g("lang", "zh"))
        if path == "/v1/entity/resolve":
            return await resolve_entity(env, g("q"), g("kind", "person"), g("lang", "zh"))
        if path == "/v1/entity/confirm":
            return await confirm_entity(env, g("name"), g("kind", "movie"), g("lang", "zh"))
        if path == "/v1/videos/embed":
            try:
                mid = int(g("movie_id", "0"))
            except ValueError:
                return J({"error": "bad movie id"}, 400)
            typ = g("type", "movie")
            # 片花源按「用户网络地区」自动判定（PM 2026-12-21 定稿）：
            #   默认以服务端 CF-IPCountry==CN 为准（墙内→B站优先+YT兜底；墙外→YouTube）。
            #   cn=1/0 仅作显式覆盖，供测试/特殊场景；不传则读服务端 IP 判定。
            cn_arg = g("cn", "")
            is_cn = (cn_arg == "1") if cn_arg in ("1", "0") else bool(_is_cn.get())
            if mid < 0 or typ in WORK_TYPES:
                return await video_embed(env, abs(mid), g("lang", "zh"),
                                         g("title", ""), g("orig", ""),
                                         kind=typ if typ in WORK_TYPES else "series", is_cn=is_cn)
            return await video_embed(env, mid, g("lang", "zh"), g("title", ""), g("orig", ""), is_cn=is_cn)
        if path.startswith("/v1/movies/"):
            try:
                mid = int(path.split("/")[-1])
            except ValueError:
                return J({"detail": "bad id"}, 404)
            if mid < 0:
                return await tv_detail(env, abs(mid), g("user_id"), g("lang", "zh"))
            return await detail(env, mid, g("user_id"), g("lang", "zh"))
        return J({"detail": "not found"}, 404)
