# -*- coding: utf-8 -*-
"""全库人脸相似度 → top3 平替表（v2 客观版）。

过滤关卡（对应最终版决策树第一关 + 用户 top3 方案）：
  0. 性别硬过滤：同性别才配，unknown 全排除（红线，不可省）；
  1. 相似度下限 MIN_SIM（可调旋钮）；
  2. 同文化圈 race 过滤（东亚/白人/黑人/...）；
  3. 偶像派(FIXED)需 vibe 交集；双演技派(CHAMELEON)免气质校验。
嵌入缓存到 face_embeddings.json，避免重复提取（提取一次约5分钟）。
"""
import json, os, sys, csv, time
import numpy as np

sys.path.insert(0, 'yingju-demo/cloud/src')
import face_sim

AVATAR_DIR = 'yingju-demo/output/avatars'
MAP = 'yingju-demo/output/tmdb_map.json'
LIB = 'yingju-demo/output/talent_library_v2_frontend.json'
EMB_CACHE = 'yingju-demo/output/face_embeddings.json'
OUT_JSON = 'yingju-demo/output/face_substitutes.json'
OUT_CSV = 'yingju-demo/output/face_substitutes.csv'

MIN_SIM = 8.0        # 相似度下限（命中数量旋钮：调低命中多，调高更严）
TOP_N = 3            # 取前几名
ENABLE_REALM = True  # 同文化圈过滤开关


def load_embeddings():
    """从缓存或头像目录加载 {name: embedding}。"""
    if os.path.exists(EMB_CACHE):
        d = json.load(open(EMB_CACHE, encoding='utf-8'))
        if d:
            print('从缓存加载嵌入:', len(d), '人')
            return {k: np.array(v, dtype=np.float32) for k, v in d.items()}

    m = json.load(open(MAP, encoding='utf-8'))
    name_by_libid = {v['lib_id']: nm for nm, v in m.items() if v.get('lib_id')}
    embs = {}
    files = [f for f in os.listdir(AVATAR_DIR) if f.endswith('.jpg')]
    print('头像文件数:', len(files))
    t0 = time.time()
    for k, fn in enumerate(files, 1):
        libid = os.path.splitext(fn)[0]
        nm = name_by_libid.get(libid)
        if not nm:
            continue
        e = face_sim.embed(os.path.join(AVATAR_DIR, fn))
        if e is not None:
            embs[nm] = e
        if k % 200 == 0:
            print(f'  嵌入 {k}/{len(files)} 用时{time.time()-t0:.0f}s', flush=True)
    json.dump({k: v.tolist() for k, v in embs.items()}, open(EMB_CACHE, 'w'), ensure_ascii=False)
    print('嵌入完成:', len(embs), '人')
    return embs


def main():
    lib = json.load(open(LIB, encoding='utf-8'))['items']
    by = {i['n']: i for i in lib}
    embs = load_embeddings()
    names = list(embs)
    mat = np.stack([embs[n] for n in names])            # (N, D)
    sim = mat @ mat.T * 100.0                            # (N, N) 余弦相似度×100

    out = {}
    gender_bad = 0
    for i, src in enumerate(names):
        si = by.get(src)
        if not si:
            continue
        sg, srace = si.get('g'), si.get('race')
        stype = si['p'][0]['actor_type']
        svibe = set(v.replace('Vibe_', '') for v in si['p'][0]['t'].get('vibe', []))
        cand = []
        for j, tgt in enumerate(names):
            if i == j:
                continue
            ti = by.get(tgt)
            if not ti:
                continue
            tg, trace = ti.get('g'), ti.get('race')
            # 关卡0: 性别硬过滤（红线）
            if not sg or not tg or sg == 'unknown' or tg == 'unknown' or sg != tg:
                gender_bad += 1
                continue
            s = float(sim[i, j])
            if s < MIN_SIM:
                continue
            if ENABLE_REALM and srace != trace:
                continue
            ttype = ti['p'][0]['actor_type']
            tvibe = set(v.replace('Vibe_', '') for v in ti['p'][0]['t'].get('vibe', []))
            if stype == 'CHAMELEON' and ttype == 'CHAMELEON':
                reason = '双演技派(脸像即同类)'
            elif svibe & tvibe:
                reason = '偶像气质近:' + ','.join(sorted(svibe & tvibe))
            else:
                continue
            cand.append({'name': tgt, 'similarity': round(s, 1), 'reason': reason,
                         'race': trace, 'type': ttype})
        cand.sort(key=lambda x: -x['similarity'])
        out[src] = {'race': srace, 'gender': sg, 'type': stype, 'substitutes': cand[:TOP_N]}

    json.dump(out, open(OUT_JSON, 'w'), ensure_ascii=False, indent=1)
    with open(OUT_CSV, 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.writer(f)
        w.writerow(['艺人', '性别', '种族', '派别', '排名', '平替', '脸相似度', '判定理由', '平替派别'])
        for src, v in out.items():
            for rank, s in enumerate(v['substitutes'], 1):
                w.writerow([src, v['gender'], v['race'], v['type'], rank,
                            s['name'], s['similarity'], s['reason'], s['type']])

    total = sum(len(v['substitutes']) for v in out.values())
    with_sub = sum(1 for v in out.values() if v['substitutes'])
    print(f'\n完成: {len(out)}人, 平替条目{total}, 有平替的人{with_sub}')
    print('输出:', OUT_JSON, OUT_CSV)
    # 校验: 性别错配应为0
    bad = 0
    for src, v in out.items():
        for s in v['substitutes']:
            if by.get(s['name'], {}).get('g') != v['gender']:
                bad += 1
    print('性别错配残留:', bad, '(应为0)')
    for k in ['藤木直人', '福山雅治', '木村拓哉', '金城武', '汤姆·克鲁斯', '摩根·弗里曼', '丹泽尔·华盛顿']:
        if k in out:
            print(f'  {k} →', [(s['name'], s['similarity']) for s in out[k]['substitutes']])


if __name__ == '__main__':
    main()
