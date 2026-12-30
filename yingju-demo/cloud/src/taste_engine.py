# -*- coding: utf-8 -*-
"""画像累积引擎：置信度加权 + 时间衰减 + 标签强弱 + 代表性子集。

设计原则（来自 2026-12-05 推荐评估的用户反馈）：
1. 一次行为应改变推荐概率，而不是立即重新定义用户画像。
2. 用户长期兴趣是多次行为的统计结果，而不是最近一次点击的解释。
3. 一部电影的多个标签对口味的代表性不同，不能同强度回灌。
4. 历史偏好不应被最近一次操作轻易覆盖（衰减要慢）。

纯函数、无 IO，便于本地单测与 Worker 复用。
"""
import math

# 行为基础权重（与 worker_entry.py STATE_W 保持一致）
STATE_W = {"favorite": 1.6, "want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
# 维度基础权重
DIM_W = {"题材": 1.0, "题材子类": 0.7, "年代": 0.35, "节奏": 0.45, "基调": 0.5,
         "情绪反应": 0.5, "场面": 0.4, "叙事": 0.4, "深度": 0.35, "尺度": 0.2,
         "热度": 0.2, "片长": 0.15}
# 标签特异性因子：越能代表个人口味的维度增益越高，泛属性（年代/热度/片长）更低
SPECIFICITY = {"题材子类": 1.25, "基调": 1.2, "情绪反应": 1.2, "叙事": 1.15,
               "深度": 1.15, "节奏": 1.1, "场面": 1.05, "尺度": 1.0,
               "题材": 0.9, "年代": 0.6, "热度": 0.5, "片长": 0.4}
# 每部影片回灌代表性最强的 K 个标签。K 不宜过小：过小的子集会让信号集中到
# 少数标签、加剧茧房；取 16 使信号分散到多数标签，同时保持强弱区分。
TOP_K = 16
# 时间衰减半衰期（天）：衰减慢，历史偏好不会被最近行为轻易覆盖
HALF_LIFE_DAYS = 180
# 置信度：首次行为只给基础比例，同类标签的历史行为越多越接近满额
CONF_BASE = 0.4
CONF_SCALE = 0.6


def recency_weight(age_days):
    """行为的时间衰减因子，范围 (0,1]。age_days 未知时按 0 处理。"""
    try:
        age = max(0.0, float(age_days or 0))
    except (TypeError, ValueError):
        age = 0.0
    return 0.5 ** (age / HALF_LIFE_DAYS)


def confidence(count_before):
    """同类标签历史行为数 → 置信度系数。首次 0.4，随次数递增趋近 1.0。"""
    n = max(0, int(count_before or 0))
    return CONF_BASE + CONF_SCALE * (1 - 1.0 / (1 + n))


def tag_gain(dim, state, age_days, count_before, prior_strength=0.0):
    """单个标签的画像增益。

    prior_strength: 该标签已被历史行为建立的强度。负向信号遇到已建立的正向
    画像时需要更强的证据才能翻转——避免"最近一次不喜欢"覆盖长期积累的兴趣。
    """
    w = STATE_W.get(state, 0)
    if not w:
        return 0.0
    dw = DIM_W.get(dim, 0.3)
    spec = SPECIFICITY.get(dim, 1.0)
    gain = w * dw * spec * recency_weight(age_days) * confidence(count_before)
    if w < 0 and prior_strength > 0:
        # 负向信号对已建立的偏好打折：历史越强，单次负向越难推翻。
        # 2 倍系数确保"一次不喜欢"不会抵消"一次喜欢 + 历史积累"；
        # 但多次负向仍会逐次累积（每次 prior 变小，折扣减弱），最终能翻转。
        gain *= 1.0 / (1.0 + 2.0 * abs(prior_strength))
    return gain


def representative_tags(tags, k=TOP_K):
    """从一部片的 12 维标签里挑代表性最强的 k 个 (dim, code)。
    特异性 × 维度权重 越高越优先；同分按维度/标签名排序保证稳定。
    """
    scored = []
    for dim, codes in (tags or {}).items():
        rank = DIM_W.get(dim, 0.3) * SPECIFICITY.get(dim, 1.0)
        for c in codes:
            scored.append((-rank, dim, c))
    scored.sort()
    return [(dim, c) for _, dim, c in scored[:k]]


def build_profile(marks, movies_by_id, tags_by_id, fav_movies=(), fav_people_movies=(),
                  today_ordinal=None):
    """构建画像：返回 {(domain, dim, code): value, ...}。

    marks: {mid: {"state": str, "age_days": number}}  用户行为（含时间衰减天数）
    movies_by_id: {mid: {"domain": int, ...}}
    tags_by_id: {mid: {dim: [code, ...]}}
    fav_movies: 自选最爱影片 id 序列（最高权重，视为强正向信号）
    fav_people_movies: [(mid, weight)] 自选最爱影人关联影片
    """
    prof = {}
    # 按 (标签, 方向) 分别统计历史次数：正向的置信度只看之前多少正向行为，
    # 负向同理。避免"喜欢建立了计数→不喜欢时置信度反而更高"的倒挂。
    seen = {}

    def apply(mid, dim, code, gain, domain, sign):
        key = (domain, dim, code)
        prof[key] = prof.get(key, 0.0) + gain
        ck = (key, sign)
        seen[ck] = seen.get(ck, 0) + 1

    # 普通行为：按时间顺序处理（age_days 大 = 更早，先处理）
    ordered = sorted(marks.items(), key=lambda kv: -kv[1].get("age_days", 0))
    for mid, rec in ordered:
        m = movies_by_id.get(mid)
        if not m:
            continue
        domain = m.get("domain")
        if domain is None:
            continue
        # 地域亲和高权重（原 boost_movie 的 0.6×w 语义），同样受衰减/置信度约束
        dkey = (domain, "地域", str(domain))
        dw = STATE_W.get(rec.get("state"), 0) * 0.6 * recency_weight(rec.get("age_days", 0))
        if dw:
            prof[dkey] = prof.get(dkey, 0.0) + dw
        tags = tags_by_id.get(str(mid)) or tags_by_id.get(mid) or {}
        state = rec.get("state")
        sign = 1 if STATE_W.get(state, 0) >= 0 else -1
        for dim, code in representative_tags(tags):
            before = seen.get(((domain, dim, code), sign), 0)
            prior = prof.get((domain, dim, code), 0.0)
            g = tag_gain(dim, state, rec.get("age_days", 0), before, prior)
            if g:
                apply(mid, dim, code, g, domain, sign)

    # 自选最爱影片：强正向信号，同样走代表性子集但用固定高权重
    for mid in fav_movies:
        m = movies_by_id.get(mid)
        if not m:
            continue
        domain = m.get("domain")
        dkey = (domain, "地域", str(domain))
        prof[dkey] = prof.get(dkey, 0.0) + 3.0 * 0.6
        tags = tags_by_id.get(str(mid)) or tags_by_id.get(mid) or {}
        for dim, code in representative_tags(tags):
            before = seen.get(((domain, dim, code), 1), 0)
            g = 3.0 * DIM_W.get(dim, 0.3) * SPECIFICITY.get(dim, 1.0) * confidence(before)
            apply(mid, dim, code, g, domain, 1)

    # 自选最爱影人关联影片：中等强度
    for mid, weight in fav_people_movies:
        m = movies_by_id.get(mid)
        if not m:
            continue
        domain = m.get("domain")
        dkey = (domain, "地域", str(domain))
        prof[dkey] = prof.get(dkey, 0.0) + abs(weight) * 0.6
        tags = tags_by_id.get(str(mid)) or tags_by_id.get(mid) or {}
        sign = 1 if weight >= 0 else -1
        for dim, code in representative_tags(tags):
            before = seen.get(((domain, dim, code), sign), 0)
            g = weight * DIM_W.get(dim, 0.3) * SPECIFICITY.get(dim, 1.0) * confidence(before)
            apply(mid, dim, code, g, domain, sign)

    return prof
