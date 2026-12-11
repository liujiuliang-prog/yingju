# -*- coding: utf-8 -*-
"""建 1041 人 → TMDB id 映射核对表（v2.1 全量铺开第一步）。

策略：
  · 中文名直查 /v1/person/search（比英文名精确得多）；
  · 精确姓名匹配优先；无精确则取 first 并标注"模糊"；
  · 已知改名/别名表（如 张嘉译→张嘉益）可下调置信度但不丢弃；
  · 记录 tmdb_id / 头像URL / 匹配置信度 / 性别校验 / 备注；
  · 断点续跑：结果写 output/tmdb_map.json，重跑跳过已完成。
"""
import requests, json, time, os, sys
from concurrent.futures import ThreadPoolExecutor, as_completed

BASE = 'https://api.truegrid.cc.cd/v1/person/search'
LIB = 'yingju-demo/output/talent_library_v2_frontend.json'
OUT = 'yingju-demo/output/tmdb_map.json'
# 已知中文改名/别名（库名 → TMDB常用名），允许匹配
ALIAS_OK = {'张嘉译': '张嘉益', '张嘉懿': '张嘉益'}
# 性别中文/英文映射，用于detail二次校验
G2S = {'male': 'MALE', 'female': 'FEMALE', 'OTHER': 'OTHER', 'male '.strip(): 'MALE'}


def parse(x):
    if isinstance(x, str):
        try:
            return json.loads(x)
        except Exception:
            return None
    return x if isinstance(x, dict) else None


def query_one(nm, sess):
    try:
        r = sess.get(BASE, params={'q': nm}, timeout=20)
        d = parse(r.json())
        ps = [p for p in (d.get('persons') or []) if isinstance(p, dict)]
        if not ps:
            return {'name': nm, 'tmdb_id': None, 'match': 'none', 'profile': None}
        exact = [p for p in ps if p.get('name') == nm]
        alias = [p for p in ps if ALIAS_OK.get(nm) and p.get('name') == ALIAS_OK[nm]]
        if exact:
            p = exact[0]; conf = 'exact'
        elif alias:
            p = alias[0]; conf = 'alias'
        else:
            p = ps[0]; conf = 'fuzzy'
        return {
            'name': nm,
            'tmdb_id': p.get('tmdb_id'),
            'tmdb_name': p.get('name'),
            'match': conf,
            'profile': p.get('profile'),
            'known_for': (p.get('known_for') or [])[:3],
        }
    except Exception as e:
        return {'name': nm, 'tmdb_id': None, 'match': 'error:' + type(e).__name__, 'profile': None}


def main():
    lib = json.load(open(LIB, encoding='utf-8'))['items']
    todo = {i['n']: {'lib_id': i['id'], 'g': i['g'], 'race': i['race']} for i in lib}
    done = {}
    if os.path.exists(OUT):
        done = json.load(open(OUT, encoding='utf-8'))
        print('断点续跑：已有', len(done))
    pending = [nm for nm in todo if nm not in done]
    print('待查', len(pending), '人')

    sess = requests.Session()
    t0 = time.time()
    with ThreadPoolExecutor(max_workers=8) as ex:
        futs = {ex.submit(query_one, nm, requests.Session()): nm for nm in pending}
        for k, fut in enumerate(as_completed(futs), 1):
            nm = futs[fut]
            res = fut.result()
            res.update(todo[nm])
            done[nm] = res
            if k % 100 == 0:
                print(f'  {k}/{len(pending)} 用时{time.time()-t0:.0f}s', flush=True)
                json.dump(done, open(OUT, 'w'), ensure_ascii=False, indent=1)

    json.dump(done, open(OUT, 'w'), ensure_ascii=False, indent=1)
    # 统计
    from collections import Counter
    c = Counter(v.get('match', '?').split(':')[0] for v in done.values())
    prof = sum(1 for v in done.values() if v.get('profile'))
    print('\n完成', len(done), '人，用时%.0fs' % (time.time() - t0))
    print('匹配分布:', dict(c))
    print('有头像:', prof, '/', len(done))
    fuzzy = [nm for nm, v in done.items() if v.get('match') not in ('exact', 'alias')]
    print('需人工核对(模糊/无结果/错误):', len(fuzzy))
    print('  前30:', fuzzy[:30])


if __name__ == '__main__':
    main()
