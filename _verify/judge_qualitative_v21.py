# -*- coding: utf-8 -*-
"""《艺人平替定性判定系统设计书 v2.1 对齐版》参考实现（可直接给后端/前端联调）。
布尔三关：Phase锁定 → 外观一票否决 → FIXED/CHAMELEON 分流。
返回 decision + hit_anchor_cluster + hit_vibe + render_key，与渲染契约 JSON 对齐。

用法: python _verify/judge_qualitative_v21.py <源姓名> <目标作品年份> [topn]
"""
import os, sys, io, json

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIB = os.path.join(ROOT, 'output', 'talent_library_v2_frontend.json')
DATA = json.load(io.open(LIB, encoding='utf-8'))
ITEMS = DATA['items']
BY_NAME = {it['n']: it for it in ITEMS}

ANCHOR_CLUSTERS = {
    'Cluster_MatureCharm': ['Anchor_Mature', 'Anchor_Elegant', 'Anchor_Intense'],
    'Cluster_Energy': ['Anchor_Sunny', 'Anchor_Rebel'],
    'Cluster_Melancholy': ['Anchor_Melancholy'],
}
# 跨文化量感组：同量感/同骨相视为外形匹配（设计书 §2.1）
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
    ga={get_volume(x) for x in a_vis}-{None}
    gb={get_volume(y) for y in b_vis}-{None}
    return bool(ga & gb)


def pick_phase(person, year):
    for ph in person['p']:
        a, b = [int(x) for x in ph['r'].split('-')]
        if a <= year <= b:
            return ph
    return person['p'][-1]


def judge(src, tgt, year):
    """src/tgt 为 person item，year 为目标作品年份。返回判定 dict 或 None(REJECT)。"""
    sp, tp = pick_phase(src, year), pick_phase(tgt, year)
    # 第1关：外观一票否决
    if sp.get('g') != tp.get('g'):
        return None
    same_culture = src.get('race') == tgt.get('race')
    if same_culture:
        visual_ok = bool(set(sp['t'].get('visual', [])) & set(tp['t'].get('visual', [])))
    else:
        visual_ok = is_same_volume(sp['t'].get('visual', []), tp['t'].get('visual', []))
    if not visual_ok:
        return None

    # 第2/3关：偶像/实力派分流
    a_type, b_type = sp['actor_type'], tp['actor_type']
    hit_vibe = sorted(set(sp['t'].get('vibe', [])) & set(tp['t'].get('vibe', [])))
    ac, bc = get_cluster(sp['a']), get_cluster(tp['a'])
    anchor_ok = (ac == bc)
    if 'CHAMELEON' in (a_type, b_type) and a_type == b_type:
        decision = 'STRONG_MATCH' if anchor_ok else 'WEAK_MATCH'
    else:
        if not hit_vibe:
            return None
        decision = 'STRONG_MATCH' if anchor_ok else 'WEAK_MATCH'

    cluster_key = {'Cluster_MatureCharm': 'mature_charm', 'Cluster_Energy': 'energy',
                   'Cluster_Melancholy': 'melancholy'}[ac]
    scene_key = 'same' if same_culture else 'cross'
    suffix = '' if decision == 'STRONG_MATCH' else '_weak'
    return {
        'target_id': tgt['id'], 'target_name': tgt['n'],
        'target_phase_era': tp['r'],
        'match_type': 'same_cultural' if same_culture else 'cross_cultural',
        'decision': decision,
        'hit_anchor_cluster': ac,
        'hit_vibe': hit_vibe,
        'render_key': f'{cluster_key}_{scene_key}{suffix}',
    }


def main():
    src_name = sys.argv[1]
    year = int(sys.argv[2])
    topn = int(sys.argv[3]) if len(sys.argv) > 3 else 5
    src = BY_NAME[src_name]
    hits = []
    for tgt in ITEMS:
        if tgt['id'] == src['id'] if False else tgt['n'] == src_name:
            continue
        r = judge(src, tgt, year)
        if r:
            hits.append(r)
    hits.sort(key=lambda x: (x['decision'] != 'STRONG_MATCH', -len(x['hit_vibe'])))
    print(json.dumps({
        'source_talent': {'id': src['id'], 'name': src['n'], 'phase_era': pick_phase(src, year)['r']},
        'substitutes': hits[:topn],
    }, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
