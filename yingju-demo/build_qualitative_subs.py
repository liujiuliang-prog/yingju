# -*- coding: utf-8 -*-
"""离线预计算《v2.1 定性判定》平替表 cloud/src/qualitative_subs.py。

运行：cd yingju-demo && python3.11 build_qualitative_subs.py

口径（严格按设计书 v2.1 + 用户 2026-12-11 确认）：
  · 判定用 qualitative_judge.judge()（三关布尔，unknown 全 REJECT）
  · 只为每人自身的所有 phase 年份求候选，去重后按 STRONG 优先 + vibe 交集多优先排序
  · 线上 O(1) 查表，禁止运行时重算；v2 库已在则不再读旧库
  · era_evolution 设计书无触发规则，不产出该场景
产出结构：QUALITATIVE_SUBS = {源id: [substitute dict, ...]}（每项含 render_key/decision 等）
"""
import json
import os
import sys

sys.path.insert(0, os.path.join('cloud', 'src'))
import qualitative_judge as Q

LIB = os.path.join('output', 'talent_library_v2_frontend.json')
OUT = os.path.join('cloud', 'src', 'qualitative_subs.py')
KEEP = 5  # 渲染契约"Top 5"口径


def main():
    data = json.load(open(LIB, encoding='utf-8'))
    items = data['items']
    by_id = {it['id']: it for it in items}
    table = {}
    stat = {'STRONG_MATCH': 0, 'WEAK_MATCH': 0}
    empty = 0

    for src in items:
        if src.get('g') == 'unknown':
            table[src['id']] = []
            continue
        seen = {}
        # 用源自身的每个 phase 中值年份作 query，覆盖各年龄段
        for sp in src['p']:
            a, b = [int(x) for x in sp['r'].split('-')]
            year = (a + b) // 2
            for tgt in items:
                if tgt['id'] == src['id'] or tgt.get('g') == 'unknown':
                    continue
                r = Q.judge(src, tgt, year)
                if not r:
                    continue
                tid = r['target_id']
                # 同一目标保留最优决策/最多 vibe 交集
                rank = (r['decision'] == 'STRONG_MATCH', len(r['hit_vibe']))
                if tid not in seen or rank > seen[tid][0]:
                    seen[tid] = (rank, r)
        subs = [v[1] for v in seen.values()]
        subs.sort(key=lambda x: (x['decision'] != 'STRONG_MATCH', -len(x['hit_vibe']), x['target_name']))
        subs = subs[:KEEP]
        for s in subs:
            stat[s['decision']] += 1
        if not subs:
            empty += 1
        table[src['id']] = subs

    def dump(obj):
        return json.dumps(obj, ensure_ascii=False, separators=(',', ':'))

    lines = [
        '#!/usr/bin/env python3', '# -*- coding: utf-8 -*-',
        '"""v2.1 定性判定平替查表（自动生成，请勿手改）。',
        '生成脚本：yingju-demo/build_qualitative_subs.py',
        '数据源：talent_library_v2_frontend.json（%s，%d 人）' % (data['version'], len(items)),
        '字段：与渲染契约 substitutes[] 对齐（target_id/name/phase_era/match_type/decision/',
        '      hit_anchor_cluster/hit_vibe/render_key）。unknown 性别不入表。',
        '"""', '', 'QUALITATIVE_SUBS = {',
    ]
    for tid in sorted(table):
        lines.append('    %s: %s,' % (dump(tid), dump(table[tid])))
    lines.append('}')
    with open(OUT, 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')

    print('生成完成: %s (%d 源, %d KB)' % (OUT, len(table), os.path.getsize(OUT) // 1024))
    print('决策分布:', stat, '空表人数:', empty)
    for nm in ['藤木直人', '梁朝伟', '摩根·弗里曼', '汤姆·克鲁斯', 'Selina']:
        src = next(i for i in items if i['n'] == nm)
        print(nm, '→', [(s['target_name'], s['decision'], s['render_key']) for s in table[src['id']]])


if __name__ == '__main__':
    main()
