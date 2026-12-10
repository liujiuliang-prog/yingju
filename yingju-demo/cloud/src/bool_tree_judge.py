# -*- coding: utf-8 -*-
"""平替判定决策树（用户 2026-12-11 最终版 + 形似分面修正）。

核心哲学：
  · 演技派（CHAMELEON / 剧抛脸）卖的是角色，气质是角色的不是本人的 → 只要脸像(骨相/量感/身材)就是同类。
  · 偶像派（FIXED / 固定人设）卖的是"人设+脸" → 脸像 + 气质像才算平替。

三关：
  第一关 外貌身材(一票否决)：性别相等 AND 身材逐面相容 AND 容貌逐面相容。
  第二关 类型分流：双方均演技派(CHAMELEON) → 直接 MATCH(不再比气质/戏路)。
  第三关 气质校验(仅涉及偶像派)：vibe_tags 交集非空 → MATCH；否则 REJECT。

【关键修正 —— 解决"两个眼睛一个鼻子一张嘴"】
  旧实现用 has_overlap(face_tags)（任一个标签交集非空即过），
  导致：淡颜鹅蛋脸 × 浓颜方脸只因都标"白皙"就过容貌关 —— 拿人人都有的共性当相似。
  新实现改为"分面相容"：每个生理面(脸型/五官量感/眉眼神态/肤色、身高骨架/体型)各自比对，
  关键面必须相等或相邻。这样"淡颜 vs 浓颜""鹅蛋 vs 方脸""娇小 vs 魁梧"都会被第一关否决。
"""
from typing import Dict, List, Literal, Tuple

Decision = Literal['REJECT', 'STRONG_MATCH']

# 每个标签归属的生理面 + 面内量级序号（序号用于"相邻"判断，越大差越远）。
# 序号编排原则：顺序 = 视觉连续谱，相邻档可视为接近，跨档视为不像。
FACE_FACETS = {
    '脸型': {'FACE_OVAL': 0, 'FACE_ROUND': 1, 'FACE_LONG': 2, 'FACE_SQUARE': 3, 'FACE_ANGULAR': 4},
    '五官量感': {'FACE_LIGHT_FEATURE': 0, 'FACE_HEAVY_FEATURE': 1},   # 淡颜/浓颜：互斥，不容相邻
    '眉眼神态': {'FACE_GENTLE_EYES': 0, 'FACE_SHARP_EYES': 1},         # 温润/锐利：互斥
    '肤色': {'SKIN_FAIR': 0, 'SKIN_NATURAL': 1, 'SKIN_TAN_DARK': 2},
}
BODY_FACETS = {
    '身高骨架': {'BODY_PETITE': 0, 'BODY_MEDIUM': 1, 'BODY_TALL_SLENDER': 2, 'BODY_HEAVY_BURLY': 3},
    '体型': {'BODY_LEAN_THIN': 0, 'BODY_MUSCULAR': 1, 'BODY_CURVY_FULL': 2},
}
# 每面容差：0=必须相等（两端互斥的量感/神态）；1=允许差一档（连续谱）。
FACE_TOL = {'脸型': 1, '五官量感': 0, '眉眼神态': 0, '肤色': 1}
BODY_TOL = {'身高骨架': 1, '体型': 1}


def has_overlap(a: List[str], b: List[str]) -> bool:
    """保留：仅用于气质 vibe_tags 的交集判定，不再用于外貌。"""
    return bool(set(a or []) & set(b or []))


def _facet_values(tags: List[str], facet_map: Dict) -> Dict[str, int]:
    """把平铺标签按生理面归组，每面取第一个出现的标签量级。"""
    out: Dict[str, int] = {}
    for t in (tags or []):
        for facet, levels in facet_map.items():
            if t in levels and facet not in out:
                out[facet] = levels[t]
    return out


def _compatible(v1, v2, tol: int) -> bool:
    """任一方缺失该面 → 不否决（打标可能不全）；都有则量级差 <= tol 才算接近。"""
    if v1 is None or v2 is None:
        return True
    return abs(v1 - v2) <= tol


def appearance_check(a: Dict, b: Dict) -> Tuple[bool, str]:
    """第一关：返回 (是否通过, 未通过的面名)。"""
    if a.get('sex') != b.get('sex'):
        return False, '性别'

    # 身材：逐面相容
    bf1 = _facet_values(a.get('body_tags'), BODY_FACETS)
    bf2 = _facet_values(b.get('body_tags'), BODY_FACETS)
    for facet, tol in BODY_TOL.items():
        if not _compatible(bf1.get(facet), bf2.get(facet), tol):
            return False, '身材-' + facet

    # 容貌：逐面相容
    ff1 = _facet_values(a.get('face_tags'), FACE_FACETS)
    ff2 = _facet_values(b.get('face_tags'), FACE_FACETS)
    for facet, tol in FACE_TOL.items():
        if not _compatible(ff1.get(facet), ff2.get(facet), tol):
            return False, '容貌-' + facet

    # 防止两边容貌标签全空导致"什么都不填反而全过"
    if not (set(ff1) & set(ff2)):
        return False, '容貌-无有效标签'
    return True, ''


def judge(a: Dict, b: Dict) -> Decision:
    """a/b 为艺人某阶段的打标档案。返回 STRONG_MATCH(平替) 或 REJECT。"""
    pass1, _ = appearance_check(a, b)
    if not pass1:
        return 'REJECT'

    # 第二关：双方均演技派(剧抛脸) → 脸像即同类，不再比气质
    if a.get('vibe_mode') == 'CHAMELEON' and b.get('vibe_mode') == 'CHAMELEON':
        return 'STRONG_MATCH'

    # 第三关：涉及偶像派 → 气质多维度校验
    if has_overlap(a.get('vibe_tags'), b.get('vibe_tags')):
        return 'STRONG_MATCH'
    return 'REJECT'


def judge_detail(a: Dict, b: Dict) -> Dict:
    """带逐关trace的判定，便于回归核对。"""
    pass1, fail_face = appearance_check(a, b)
    a_ch = a.get('vibe_mode') == 'CHAMELEON'
    b_ch = b.get('vibe_mode') == 'CHAMELEON'
    return {
        'decision': judge(a, b),
        '关1_通过': pass1, '关1_失败面': fail_face,
        '关2_双演技派': a_ch and b_ch,
        '关3_气质交集': has_overlap(a.get('vibe_tags'), b.get('vibe_tags')),
    }
