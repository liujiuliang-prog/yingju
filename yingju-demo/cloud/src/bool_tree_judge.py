# -*- coding: utf-8 -*-
"""平替判定决策树（用户 2026-12-11 最终版）。

核心哲学：
  · 演技派（CHAMELEON / 剧抛脸）卖的是角色，气质是角色的不是本人的 → 只要脸像(骨相/量感/身材)就是同类。
  · 偶像派（FIXED / 固定人设）卖的是"人设+脸" → 脸像 + 气质像才算平替。

三关：
  第一关 外貌身材(一票否决)：sex 相等 AND body_tags 交集非空 AND face_tags 交集非空；否则 REJECT。
  第二关 类型分流：双方均演技派(CHAMELEON) → 直接 MATCH(不再比气质/戏路)。
  第三关 气质校验(仅涉及偶像派)：vibe_tags 交集非空 → MATCH；否则 REJECT。

字段沿用《布尔集合版设计书》的封闭枚举：sex / body_tags / face_tags / vibe_mode / vibe_tags。
lane_tags(戏路)在本版判定中不使用(用户最终版去掉了戏路维度)。
decision 返回值：STRONG_MATCH(=平替) / REJECT(=淘汰)；WEAK_MATCH 本版不产生。
"""
from typing import Dict, List, Literal

Decision = Literal['REJECT', 'STRONG_MATCH']


def has_overlap(a: List[str], b: List[str]) -> bool:
    return bool(set(a or []) & set(b or []))


def judge(a: Dict, b: Dict) -> Decision:
    """a/b 为艺人某阶段的打标档案。返回 STRONG_MATCH(平替) 或 REJECT。"""
    # 第一关：外貌身材硬门槛（五官量感/骨相/脸型/身材量级）
    pass_appearance = (
        a.get('sex') == b.get('sex')
        and has_overlap(a.get('body_tags'), b.get('body_tags'))
        and has_overlap(a.get('face_tags'), b.get('face_tags'))
    )
    if not pass_appearance:
        return 'REJECT'

    # 第二关：类型分流。双方均演技派(剧抛脸) → 脸像即同类，不再比气质
    a_chameleon = a.get('vibe_mode') == 'CHAMELEON'
    b_chameleon = b.get('vibe_mode') == 'CHAMELEON'
    if a_chameleon and b_chameleon:
        return 'STRONG_MATCH'

    # 第三关：涉及偶像派 → 气质多维度校验
    if has_overlap(a.get('vibe_tags'), b.get('vibe_tags')):
        return 'STRONG_MATCH'
    return 'REJECT'


def judge_detail(a: Dict, b: Dict) -> Dict:
    """带逐关trace的判定，便于回归核对。"""
    s1 = (a.get('sex') == b.get('sex'))
    m_body = has_overlap(a.get('body_tags'), b.get('body_tags'))
    m_face = has_overlap(a.get('face_tags'), b.get('face_tags'))
    pass1 = s1 and m_body and m_face
    a_ch = a.get('vibe_mode') == 'CHAMELEON'
    b_ch = b.get('vibe_mode') == 'CHAMELEON'
    m_vibe = has_overlap(a.get('vibe_tags'), b.get('vibe_tags'))
    decision = judge(a, b)
    return {
        'decision': decision,
        '关1_性别': s1, '关1_身材交集': m_body, '关1_容貌交集': m_face, '关1_通过': pass1,
        '关2_双演技派': a_ch and b_ch,
        '关3_气质交集': m_vibe,
    }
