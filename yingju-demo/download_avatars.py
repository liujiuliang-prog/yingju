# -*- coding: utf-8 -*-
"""批量下载 TMDB 头像到本地，供 ArcFace 计算相似度。断点续跑。"""
import requests, json, os, time
from concurrent.futures import ThreadPoolExecutor, as_completed

MAP = 'yingju-demo/output/tmdb_map.json'
DIR = 'yingju-demo/output/avatars'
os.makedirs(DIR, exist_ok=True)

m = json.load(open(MAP, encoding='utf-8'))
# 只下匹配可用且有头像的
todo = {}
for nm, v in m.items():
    if v.get('profile') and v.get('match') in ('exact', 'alias'):
        todo[nm] = v['profile'].replace('/w342/', '/w500/').replace('/w185/', '/w500/')

existing = {os.path.splitext(f)[0] for f in os.listdir(DIR) if f.endswith('.jpg')}
pending = {nm: u for nm, u in todo.items() if nm not in existing}
print('总数', len(todo), '已有', len(existing), '待下', len(pending))


def dl(item):
    nm, url = item
    try:
        r = requests.get(url, timeout=30)
        if r.status_code == 200 and len(r.content) > 1000:
            # 文件名用 lib_id 保证唯一(同名艺人),同时保留姓名可读性
            libid = m[nm].get('lib_id') or nm
            open(os.path.join(DIR, libid + '.jpg'), 'wb').write(r.content)
            return nm, True, len(r.content)
        return nm, False, 'HTTP %d size %d' % (r.status_code, len(r.content))
    except Exception as e:
        return nm, False, type(e).__name__


t0 = time.time()
ok = 0
with ThreadPoolExecutor(max_workers=12) as ex:
    futs = [ex.submit(dl, it) for it in pending.items()]
    for k, fut in enumerate(as_completed(futs), 1):
        nm, success, info = fut.result()
        ok += success
        if k % 100 == 0:
            print(f'  {k}/{len(pending)} 成功{ok} 用时{time.time()-t0:.0f}s', flush=True)

print('\n下载完成: 成功', ok, '/', len(pending), '用时%.0fs' % (time.time() - t0))
print('本地头像总数:', len([f for f in os.listdir(DIR) if f.endswith('.jpg')]))
