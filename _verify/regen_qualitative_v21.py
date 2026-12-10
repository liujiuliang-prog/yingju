# -*- coding: utf-8 -*-
"""按《艺人平替定性判定系统设计书 v2.1 对齐版》重洗三件套：
  1) talent_library_v2.json            （全量版，加 actor_type）
  2) talent_library_v2_frontend.json   （紧凑版，加 actor_type + phase级 g）
  3) Tag_Translation.json              （render_key → 人话文案）

定性判定要点：布尔三关（Phase锁定 → 外观一票否决 → FIXED/CHAMELEON 分流），
放弃权重小数。本脚本只改数据结构，不动 tags/anchor/向量（已校验 0 issues）。
"""
import os, io, json, collections, datetime

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, 'output')
FULL = os.path.join(OUT, 'talent_library_v2.json')
COMPACT = os.path.join(OUT, 'talent_library_v2_frontend.json')
TRANS = os.path.join(OUT, 'Tag_Translation.json')

VERSION = 'talent_phases_v2_1_qualitative'

# FIXED(偶像派)/CHAMELEON(实力派) 判定，严格遵循设计书 §4 参考实现。
IDOL_SIGNAL = {'Eco_Idol'}
# 注：Status_Award 在 bulk 层被过度分配（1435/1717），不做实力派判据。


# 设计书 §4 get_actor_type 的官方 fallback：显式优先，否则 vibe>=2 → CHAMELEON。
# 我们对已知偶像派（Eco_Idol）显式标 FIXED，避免被 bulk 误标的 Status_Award 污染成实力派。
def actor_type(tags):
    eco = set(tags.get('eco', []))
    vibes = tags.get('vibe', [])
    if eco & IDOL_SIGNAL:
        return 'FIXED'                      # 偶像派：人设固化，强校验气质
    if len(vibes) >= 2:
        return 'CHAMELEON'                  # 设计书 §4 官方 fallback：多气质=剧抛脸
    return 'FIXED'


def patch(full, compact):
    stat = collections.Counter()
    for it in full['items']:
        for ph in it['phases']:
            at = actor_type(ph['tags'])
            ph['actor_type'] = at
            stat[at] += 1
    full['version'] = VERSION
    full['judge_spec'] = '艺人平替定性判定系统设计书（v2.1 对齐版）'
    full['note'] = ('定性判定版：每 phase 增加 actor_type(FIXED/CHAMELEON)。'
                    '三关布尔：Phase锁定→外观一票否决→偶像/实力派分流；放弃权重小数。'
                    'tags/anchor/向量沿用已校验数据，未改动。')

    by_name = {it['name']: it for it in full['items']}
    for it in compact['items']:
        src = by_name.get(it['n'])
        for i, ph in enumerate(it['p']):
            at = src['phases'][i]['actor_type']
            ph['actor_type'] = at
            ph['g'] = it['g']               # 让设计书参考实现 phase["g"] 可直接取值
    compact['version'] = VERSION
    compact['judge_spec'] = full['judge_spec']
    compact['note'] = ('定性判定紧凑版：p[] 新增 actor_type 与 g（性别下沉到切片，'
                       '供 phase["g"] 直接读取）。r/t/a/s/c 定义不变。')
    return stat


CLUSTERS = [
    ('mature_charm', 'Cluster_MatureCharm'),
    ('energy', 'Cluster_Energy'),
    ('melancholy', 'Cluster_Melancholy'),
]
SCENES = [
    ('same', 'same_cultural'),
    ('cross', 'cross_cultural'),
    ('era', 'era_evolution'),
]

STRONG = {
    'mature_charm': {
        'same': ('同频的成熟魅力',
                 '你偏爱那种被岁月沉淀过的从容与深情。这位演员身上，有你熟悉的那份成熟与体面，像旧友重逢般妥帖。'),
        'cross': ('跨越文化的成熟魅力',
                  '你迷恋那种克制、深情且带岁月故事感的成熟魅力。这位来自另一种文化的演员，用同样的从容与优雅，或许能给你一样的心动。'),
        'era': ('跨越时代的熟男风度',
                '你喜欢的那份老派绅士的从容，并未随时光消散。在另一个年代，同样的优雅仍在银幕上静静发光。'),
    },
    'energy': {
        'same': ('同频的鲜活气场',
                 '你偏爱那种鲜活又带点叛逆的银幕形象。这份少年般的热忱，在这位演员身上也能找到。'),
        'cross': ('跨越文化的鲜活气场',
                  '你被那种明亮、不羁、生命力旺盛的气质吸引。这位异国演员身上，跳动着同一种让你心动的能量。'),
        'era': ('跨时代的生命力',
                '你迷恋的那种热血与不羁，穿过年代依旧滚烫。这位演员用同样的方式，点燃过另一个时代的银幕。'),
    },
    'melancholy': {
        'same': ('同频的破碎与忧郁',
                 '你喜欢带着故事感和破碎气质的角色。这份含蓄的忧伤，在另一位演员身上也有清晰的回响。'),
        'cross': ('跨越文化的破碎与忧郁',
                  '你总被带悲剧色彩的角色打动。这位异国演员眼底的那份忧郁，与你喜欢的破碎感惊人相似。'),
        'era': ('跨时代的忧郁气质',
                '你钟爱的那种清冷与忧郁，曾照亮过另一个年代的银幕。时间流转，情绪的内核却未曾改变。'),
    },
}

WEAK = {
    'mature_charm': {
        'same': ('气质相近的实力派',
                 '在成熟的银幕气质上，这位演员与你喜欢的那位有相似之处。若你想看同一类表演，他是个稳妥的选择。'),
        'cross': ('异曲同工的成熟感',
                  '抛开文化差异，两位演员在银幕上都带着相似的沉稳气场。这是一次安静而可靠的观影延伸。'),
        'era': ('年代相近的从容表演',
                '两个时代的演员，都擅长用克制的方式表达分量。若你喜欢慢下来的表演，这份气质值得一试。'),
    },
    'energy': {
        'same': ('同样有活力的表演',
                 '这位演员的表演里，有你熟悉的那种外放与生机。作为备选，他能把相似的观看乐趣延续下去。'),
        'cross': ('另一种文化里的活力',
                  '语言不同，但银幕上的 energetic 气质相通。这是一份轻松的、同类情绪的补充选择。'),
        'era': ('跨越年代的爽朗感',
                '不同年代，同样直接鲜明的表演方式。想换一种年代质感却保留同类情绪时，可以看他。'),
    },
    'melancholy': {
        'same': ('气质相近的忧郁感',
                 '这位演员也擅长演绎安静、内敛的角色。作为备选，他能提供相近的观影情绪。'),
        'cross': ('相似情绪的异国表达',
                  '文化背景不同，但对忧郁角色的处理方式相近。适合想在同一情绪里多停留一会儿的时候。'),
        'era': ('旧时光里的相似气质',
                '相隔多年，两位演员都留下过清冷含蓄的银幕形象。作为拓展，这份气质同样耐看。'),
    },
}


def build_translation():
    out = collections.OrderedDict()
    out['_meta'] = {
        'version': 'v2.1',
        'generated': datetime.datetime.now().strftime('%Y-%m-%d %H:%M'),
        'spec': '推荐结果渲染契约 v2.1 Final + 艺人平替定性判定系统设计书 v2.1 对齐版',
        'rule': 'render_key = {cluster}_{scene}[_weak]；STRONG 用主 key，WEAK 用 _weak key；未命中一律 default_fallback。match_type 仅作 UI Tag，不参与文案拼接。',
        'clusters': {k: v for k, v in CLUSTERS},
        'scenes': {k: v for k, v in SCENES},
    }
    for ck, _ in CLUSTERS:
        for sk, _ in SCENES:
            title, body = STRONG[ck][sk]
            out[f'{ck}_{sk}'] = {'title': title, 'body': body}
    for ck, _ in CLUSTERS:
        for sk, _ in SCENES:
            title, body = WEAK[ck][sk]
            out[f'{ck}_{sk}_weak'] = {'title': title, 'body': body}
    out['default_fallback'] = {
        'title': '相似的银幕质感',
        'body': '根据你对这位演员的喜爱，我们为你找到了在银幕质感上相近的另一位好演员。',
    }
    return out


def main():
    full = json.load(io.open(FULL, encoding='utf-8'))
    compact = json.load(io.open(COMPACT, encoding='utf-8'))
    stat = patch(full, compact)

    json.dump(full, io.open(FULL, 'w', encoding='utf-8'), ensure_ascii=False, indent=2)
    json.dump(compact, io.open(COMPACT, 'w', encoding='utf-8'), ensure_ascii=False, separators=(',', ':'))
    trans = build_translation()
    json.dump(trans, io.open(TRANS, 'w', encoding='utf-8'), ensure_ascii=False, indent=2)

    print('version:', VERSION)
    print('actor_type 分布:', dict(stat), '总计', sum(stat.values()))
    print('render_key 数:', len([k for k in trans if not k.startswith('_')]))
    print('输出:', FULL, COMPACT, TRANS, sep='\n  ')


if __name__ == '__main__':
    main()
