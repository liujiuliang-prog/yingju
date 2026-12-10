# -*- coding: utf-8 -*-
"""《艺人平替定性判定系统设计书 v2.1 对齐版》判定引擎（线上版）。

三关布尔判定：Phase 锁定 → 外观一票否决 → FIXED/CHAMELEON 分流。
产出 decision(STRONG_MATCH/WEAK_MATCH/REJECT) + hit_vibe + hit_anchor_cluster
+ match_type + render_key，与《推荐结果渲染契约 v2.1》JSON 对齐。

口径红线（不可擅自改动）：
  1. 唯一数据源 talent_library_v2_frontend.json，禁止读旧库 seed_talents。
  2. Phase 强制锁定：按目标作品年份取切片，禁跨年龄混比。
  3. unknown 性别：一律 REJECT（用户 2026-12-11 确认，不进平替池）。
  4. 同文化 visual 交集非空；跨文化用同量感/同骨相组（VOLUME）。
  5. FIXED(偶像)必须 vibe 交集非空否则 REJECT；CHAMELEON 双方看 anchor 同簇。
  6. 判定只产出 same_cultural / cross_cultural 两种场景（设计书仅定义这两种）；
     era_evolution 在设计书里无触发规则，render_key 的 era 系列保留在翻译表但不产出。
"""

ANCHOR_CLUSTERS = {
    'Cluster_MatureCharm': ['Anchor_Mature', 'Anchor_Elegant', 'Anchor_Intense'],
    'Cluster_Energy': ['Anchor_Sunny', 'Anchor_Rebel'],
    'Cluster_Melancholy': ['Anchor_Melancholy'],
}
CLUSTER_KEY = {
    'Cluster_MatureCharm': 'mature_charm',
    'Cluster_Energy': 'energy',
    'Cluster_Melancholy': 'melancholy',
}
# 跨文化同量感/同骨相组（设计书 §2.1：Visual_Striking≈Visual_Glamour）
VOLUME = {
    'heavy': {'Visual_Striking', 'Visual_Glamour', 'Visual_Rugged'},
    'light': {'Visual_Soft', 'Visual_Cool', 'Visual_Sweet'},
    'classic': {'Visual_Classic', 'Visual_Mature', 'Visual_Earthy'},
}


def get_cluster(anchor):
    for c, anchors in ANCHOR_CLUSTERS.items():
        if anchor in anchors:
            return c
    return 'Unknown'


def get_volume(v):
    for g, vals in VOLUME.items():
        if v in vals:
            return g
    return None


def is_same_volume(a_vis, b_vis):
    ga = {get_volume(x) for x in a_vis} - {None}
    gb = {get_volume(y) for y in b_vis} - {None}
    return bool(ga & gb)


def pick_phase(person, year):
    """按年份锁定 phase；找不到则取最后一个（设计书 §3.2）。"""
    for ph in person['p']:
        a, b = [int(x) for x in ph['r'].split('-')]
        if a <= year <= b:
            return ph
    return person['p'][-1]


def judge(src, tgt, year):
    """返回符合渲染契约的 substitute dict；REJECT 返回 None。"""
    sp, tp = pick_phase(src, year), pick_phase(tgt, year)

    # 第 1 关：外观一票否决（含性别；unknown 一律拒绝）
    sg, tg = sp.get('g'), tp.get('g')
    if sg == 'unknown' or tg == 'unknown' or sg != tg:
        return None
    same_culture = src.get('race') == tgt.get('race')
    s_vis = set(sp['t'].get('visual', []))
    t_vis = set(tp['t'].get('visual', []))
    visual_ok = bool(s_vis & t_vis) if same_culture else is_same_volume(s_vis, t_vis)
    if not visual_ok:
        return None

    # 第 2/3 关：偶像/实力派分流
    a_type, b_type = sp['actor_type'], tp['actor_type']
    hit_vibe = sorted(set(sp['t'].get('vibe', [])) & set(tp['t'].get('vibe', [])))
    anchor_ok = get_cluster(sp['a']) == get_cluster(tp['a'])
    if a_type == 'CHAMELEON' and b_type == 'CHAMELEON':
        decision = 'STRONG_MATCH' if anchor_ok else 'WEAK_MATCH'
    else:
        if not hit_vibe:
            return None
        decision = 'STRONG_MATCH' if anchor_ok else 'WEAK_MATCH'

    ac = get_cluster(sp['a'])
    scene = 'same' if same_culture else 'cross'
    suffix = '' if decision == 'STRONG_MATCH' else '_weak'
    return {
        'target_id': tgt['id'],
        'target_name': tgt['n'],
        'target_phase_era': tp['r'],
        'match_type': 'same_cultural' if same_culture else 'cross_cultural',
        'decision': decision,
        'hit_anchor_cluster': ac,
        'hit_vibe': hit_vibe,
        'render_key': '%s_%s%s' % (CLUSTER_KEY[ac], scene, suffix),
    }
