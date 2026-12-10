#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影人气质匹配 · 契约机制在旧种子库(seed_talents v1.2)上的降级实现。

设计依据：《品味》前端推荐数据契约（给前端搭档）2026-12-10。
契约的权威数据 talent_library_v2_frontend.json（17/29 维预计算向量 + phase
时间切片 + emotional_anchor 封闭 6 值）当前未下发到本仓库；本模块在拿到 v2
数据之前，用旧库 seed_talents.json 的粗粒度标签，按契约的**机制口径**做等价
映射，保证算法思路一致、后续可无缝切换到 v2 向量：

  契约概念            → 旧库映射
  ---------------------------------------------------------------
  phase lock(按年份)  → era 圈层锁定(classic/modern)，绝不跨圈乱比
  sameCulture(race)   → race 裸值相等
  Visual / Vibe       → persona(Visual_*/Vibe_*/气质词)
  Status / Eco        → status(Status_*/Eco_*)
  emotional_anchor    → 由 persona 推 6 锚点 → 3 簇
  同文化 40/60        → persona(Vibe/Visual)0.6 + genre(Visual)0.4
  跨文化 10/30/40/20  → genre0.1 + persona0.3 + anchor簇0.4 + status0.2
  Tag_Translation     → humanize() 人话文案（标签绝不外显）

纯函数、零依赖、无 IO，便于 Worker 内复用与本地单测。
"""
import collections

# 预计算平替表（离线生成，随 worker 部署）：运行时 O(1) 查表，避免请求内 O(N) 全库
# 相似度计算（实测 3 个影人要 18ms，逼近 Workers CPU 上限）。表缺失/模块不可用时
# 静默降级到实时 find_similar，覆盖新增影人等未收录场景。
try:
    from talent_subs import SUBSTITUTES as _SUBS
except Exception:
    _SUBS = {}

# --- emotional_anchor：契约封闭 6 值 + 旧库 persona 到锚点的映射 ---
ANCHORS = ("Anchor_Mature", "Anchor_Elegant", "Anchor_Sunny",
           "Anchor_Rebel", "Anchor_Melancholy", "Anchor_Intense")
# 3 个平替簇（契约第四节；同一簇视为同锚点，实现广泛联想）
ANCHOR_CLUSTER = {
    "Cluster_MatureCharm": ("Anchor_Mature", "Anchor_Elegant", "Anchor_Intense"),
    "Cluster_Energy": ("Anchor_Sunny", "Anchor_Rebel"),
    "Cluster_Melancholy": ("Anchor_Melancholy",),
}
# 旧库 persona → anchor（旧库无 anchor 字段，这里按语义补齐；v2 数据到位后直接读 item.a）
PERSONA_ANCHOR = {
    "Vibe_Mature": "Anchor_Mature", "Elegant": "Anchor_Elegant",
    "Graceful": "Anchor_Elegant", "Vibe_Charming": "Anchor_Elegant",
    "Visual_Classic": "Anchor_Elegant", "Cool": "Anchor_Intense",
    "Tough": "Anchor_Intense", "Sunny": "Anchor_Sunny", "Comic": "Anchor_Sunny",
    "Rebel": "Anchor_Rebel", "Gloomy": "Anchor_Melancholy", "Drama": "Anchor_Melancholy",
    "Visual_VisualKei": "Anchor_Rebel",
}
ANCHOR_OF_CLUSTER = {}
for _cl, _members in ANCHOR_CLUSTER.items():
    for _a in _members:
        ANCHOR_OF_CLUSTER[_a] = _cl

# --- era 圈层：契约 phase lock 的近似（经典期 / 当代表）。绝不跨圈乱比。 ---
ERA_LAYER = {
    "Era_HollywoodOld": "classic", "Era_HKClassic": "classic",
    "Era_HollywoodNew": "modern", "Era_CNMainland": "modern",
    "Era_AsiaNew": "modern", "Era_EuroIndie": "modern",
}
# 东亚偶像分日韩圈 / 华语圈两个生态（契约性别与生态隔离思想 + 旧库 v1.1 §四.1）
IDOL_CIRCLE = {"JP": "jk", "KR": "jk", "CN": "cn", "HK": "cn", "TW": "cn"}

# --- 人话文案词表（v2 词表；标签绝不直接显示） ---
_ANCHOR_WORDS = {
    "Anchor_Mature": "克制、深情且带岁月故事感的成熟魅力",
    "Anchor_Elegant": "从容优雅、含蓄高级的气质",
    "Anchor_Sunny": "明亮温暖、不费力的快乐",
    "Anchor_Rebel": "不羁、反叛、带点锋芒的少年感",
    "Anchor_Melancholy": "破碎感和故事气质的忧郁",
    "Anchor_Intense": "强烈、紧绷、有压迫感的存在感",
}
_CLUSTER_WORDS = {
    "Cluster_MatureCharm": "那种克制深情、越品越有味道的成熟魅力",
    "Cluster_Energy": "那种明亮有劲、看着就畅快的能量",
    "Cluster_Melancholy": "那份带着破碎感的故事气质",
}


def _tags(rec):
    return (rec or {}).get("tags") or {}


def anchors_of(rec):
    """由 persona 推出该影人的 anchor 集合（v2 到位后优先读 rec['a']）。"""
    if rec and rec.get("a"):
        return set(rec["a"]) & set(ANCHORS)
    out = set()
    for p in (_tags(rec).get("persona") or []):
        a = PERSONA_ANCHOR.get(p)
        if a:
            out.add(a)
    return out


def clusters_of(rec):
    return {ANCHOR_OF_CLUSTER[a] for a in anchors_of(rec) if a in ANCHOR_OF_CLUSTER}


def layer_of(rec):
    eras = _tags(rec).get("era") or []
    layers = {ERA_LAYER.get(e) for e in eras if e in ERA_LAYER}
    return layers or {"modern"}


def race_of(rec):
    return _tags(rec).get("race") or ""


def idol_circle(rec):
    # regions/region 在记录顶层（seed_talents v1.2），不在 tags 内
    regions = (rec or {}).get("regions") or []
    if not regions and (rec or {}).get("region"):
        regions = [rec.get("region")]
    for r in regions:
        if r in IDOL_CIRCLE:
            return IDOL_CIRCLE[r]
    return ""


def _is_idol(rec):
    st = set(_tags(rec).get("status") or [])
    return bool(st & {"Eco_Idol", "Eco_MultiHyphenate"})


def _jaccard(a, b):
    a, b = set(a), set(b)
    if not a or not b:
        return 0.0
    return len(a & b) / len(a | b)


def similarity(src, dst, same_culture=True):
    """返回 (score, persona_hit数, genre_hit数, hit_tags)。

    对齐已验收的 rec_engine._seed_similar 命中数口径（而非 jaccard 比例），
    权重思想遵从契约：同文化重 persona(Vibe/Visual)+genre，跨文化重 anchor 簇。
    era 圈层是软加分（phase lock 近似），绝不硬门槛——否则会挡掉
    「布鲁斯南(modern)→肖恩·康纳利(classic)」这类跨代同气质平替。
    """
    ts, td = _tags(src), _tags(dst)
    ps, pd = ts.get("persona") or [], td.get("persona") or []
    gs, gd = ts.get("genre") or [], td.get("genre") or []
    ss, sd = ts.get("status") or [], td.get("status") or []
    p_hit = [p for p in ps if p in pd]
    g_hit = [g for g in gs if g in gd]
    s_hit = [s for s in ss if s in sd]
    era_hit = 1 if (layer_of(src) & layer_of(dst)) else 0
    if same_culture:
        # 同文化 Visual40%+Vibe60%：persona 是主分，genre/era 次之
        score = 10 + 2 * len(p_hit) + 1.5 * era_hit + 0.5 * len(g_hit)
        hits = p_hit or g_hit
    else:
        # 跨文化 10/30/40/20：anchor 簇(40%) 权重最高，persona/genre/status 次之
        cluster_hit = 1 if (clusters_of(src) & clusters_of(dst)) else 0
        score = (4 * cluster_hit + 3 * len(p_hit)
                 + 0.3 * len(g_hit) + 2 * len(s_hit))
        hits = sorted(clusters_of(src) & clusters_of(dst)) or p_hit or g_hit
    return score, len(p_hit), len(g_hit), hits[:3]


def phase_bonus(src, dst):
    """era 圈层软加分（契约 phase lock 近似）：同圈 +1.5，跨圈不排除只不加分。"""
    return 1.5 if (layer_of(src) & layer_of(dst)) else 0.0


def find_similar(src_name, seeds, year=None, n=8, strict_phase=False):
    """按契约三级优先级找平替影人，返回 [(name, tier, score, same_culture, hit_tags)]。

    tier 1 同温层(race 同 + persona 命中；同生态圈偶像 + persona 精确命中最优)
    tier 2 跨文化平替(anchor 簇命中，或 persona 命中 + genre 佐证)
    严格按 tier 升序、同级按 score 降序；同温层给足但保留跨文化平替配额。
    """
    src = (seeds or {}).get(src_name)
    if not src:
        return []
    rs = race_of(src)
    src_idol = _is_idol(src)
    src_circle = idol_circle(src) if src_idol else ""
    out = []
    for name, rec in (seeds or {}).items():
        if name == src_name:
            continue
        rd = race_of(rec)
        same = bool(rs) and rs == rd
        sc, ph, gh, hits = similarity(src, rec, same_culture=same)
        if sc <= 0:
            continue
        tier = 0
        bonus = phase_bonus(src, rec)
        same_circle = bool(src_circle) and idol_circle(rec) == src_circle
        if src_idol and _is_idol(rec) and same_circle:
            # 同生态圈偶像（日韩 / 华语）视为最强同温层；persona 精确命中再加权，
            # 保证木村拓哉→山下智久/李准基（同 Visual_VisualKei）优先于同圈其他偶像。
            tier = 1
            bonus += 6 + 3 * ph
        elif same and ph >= 1:
            tier = 1  # 同温层：persona 硬命中
            if src_idol and _is_idol(rec):
                bonus += 2  # 偶像生态次级加权
        elif (clusters_of(src) & clusters_of(rec)) or (ph >= 1 and gh >= 1):
            tier = 2  # 跨文化平替：anchor 簇命中，或 persona+genre 佐证
        if not tier:
            continue
        out.append((name, tier, sc + bonus, same, hits))
    # tier 硬序；同级按分数
    out.sort(key=lambda x: (x[1], -x[2]))
    t1 = [x for x in out if x[1] == 1]
    t2_same = [x for x in out if x not in t1 and x[3]]     # 同文化次级
    t2_cross = [x for x in out if x not in t1 and not x[3]]  # 跨文化平替（契约核心）
    # 配额：同温层最多 60%，跨文化平替至少留 2 席（契约「同簇平替」价值），
    # 其余按分数补齐。保证「阿汤哥→丹泽尔」这类代表性跨文化平替不被同族挤掉。
    keep1 = max(1, int(n * 0.6))
    cross_quota = min(2, len(t2_cross))
    picked = t1[:keep1] + t2_cross[:cross_quota]
    rest = sorted(t2_same + t2_cross[cross_quota:], key=lambda x: -x[2])
    picked += rest
    if len(picked) < n:
        picked += t1[keep1:]
    return [(x[0], x[1], round(x[2], 4), x[3], x[4]) for x in picked[:n]]


def substitutes_of(name):
    """O(1) 查预计算平替表；返回 [(sim,tier,score,same,hits)]，未覆盖返回 None。"""
    row = _SUBS.get(name)
    if row is None:
        return None
    return [(x[0], x[1], x[2], bool(x[3]), x[4]) for x in row]


def get_sims(name, seeds, n=8):
    """统一平替入口：预计算表优先，未覆盖的影人才回退实时 find_similar。"""
    row = substitutes_of(name)
    if row is not None:
        return row[:n]
    return find_similar(name, seeds, n=n)


def humanize(src_name, sim_name, tier, same_culture, hit_tags, lang="zh"):
    """把命中的标签翻成人话推荐语（标签绝不外显）。"""
    if tier == 3:
        return "你偏爱 {src} 那种独特气质；同源生态里的 {sim} 也有相似的荧幕魅力。".format(
            src=src_name, sim=sim_name)
    if not same_culture and tier == 2:
        first = (hit_tags or [None])[0]
        # 跨文化 hit_tags 首位是簇名（如 Cluster_MatureCharm）；兼容传 anchor 的情况
        cl = first if first in _CLUSTER_WORDS else ANCHOR_OF_CLUSTER.get(first)
        phrase = _CLUSTER_WORDS.get(cl) or "那种说不清但很对味的气质"
        return "你迷恋 {src} 身上的{phrase}；{sim} 身上也有同样的回响。".format(
            src=src_name, phrase=phrase, sim=sim_name)
    word = _ANCHOR_WORDS.get((hit_tags or [None])[0]) if hit_tags else None
    if not word:
        for p in (hit_tags or []):
            a = PERSONA_ANCHOR.get(p)
            if a:
                word = _ANCHOR_WORDS.get(a)
                break
    word = word or "那种独到的气质"
    return "你喜欢 {src} 的{word}；{sim} 也有相近的味道，或许正合你意。".format(
        src=src_name, word=word, sim=sim_name)


def person_signal(spoken):
    """从画像 spoken_likes 抽出 (演员, 导演) 名字列表，兼容 dict / str。"""
    actors, directors = [], []
    for key, out in (("actors", actors), ("directors", directors)):
        for x in ((spoken or {}).get(key) or []):
            if isinstance(x, dict):
                nm = str(x.get("name") or "").strip()
            else:
                nm = str(x).strip()
            if nm:
                out.append(nm)
    return actors, directors


# 旧库英文 genre → 剧集/前端中文题材（与 worker TASTE_GENRES 同口径）
GENRE_TO_CN = {
    "Drama": "剧情", "History": "历史", "RomCom": "爱情", "Crime": "犯罪",
    "Action": "动作", "Thriller": "惊悚", "SciFi": "科幻", "Comic": "喜剧",
    "Adventure": "冒险", "Fantasy": "奇幻", "Mystery": "悬疑", "Horror": "恐怖",
}


def people_genres(names, seeds, sims_per_person=4):
    """用户喜欢的影人 + 其平替影人的题材（中文），供剧集/电影按题材召回。
    这是契约「演员/导演条件参与推荐」在无影人-剧集映射时的题材桥梁降级。
    """
    out = []
    for name in names:
        rec = seeds.get(name)
        if not rec:
            continue
        out += [GENRE_TO_CN[g] for g in (_tags(rec).get("genre") or []) if g in GENRE_TO_CN]
        for sim_name, tier, sc, same, hits in get_sims(name, seeds, n=sims_per_person):
            sr = seeds.get(sim_name)
            if sr:
                out += [GENRE_TO_CN[g] for g in (_tags(sr).get("genre") or []) if g in GENRE_TO_CN]
    return list(dict.fromkeys(out))
