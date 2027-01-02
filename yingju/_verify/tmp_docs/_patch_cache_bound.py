# -*- coding: utf-8 -*-
"""给 worker_entry.py 的 isolate 级 CACHE 加解析内存上限与 LRU 淘汰，防止多端点大快照叠加触发 1102。"""
import os

P = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__))))), "yingju-demo", "cloud", "src", "worker_entry.py")
P = os.path.normpath(P)
raw = open(P, "rb").read().decode("utf-8")
crlf = "\r\n" in raw
s = raw.replace("\r\n", "\n")

OLD1 = "CACHE = {}\n_TASTE_READY = False"
NEW1 = """CACHE = {}
# 2027-01-02：isolate 级缓存按「解析后 Python 对象内存」设上限并 LRU 淘汰。
# 实测 light 10.56MB -> 45.4MB、works_tv_full 9.65MB -> 44.3MB（约文本 4.3~4.6 倍）；
# Workers Free 单 isolate 128MB，多端点各读一份大快照会累加触发 Error 1102。
_CACHE_COST = {}
_CACHE_MAX_BYTES = 72 * 1024 * 1024
_CACHE_RAW_FACTOR = 4.5


def _cache_trim(need=0):
    \"\"\"按插入序淘汰最旧的非派生键；测试直接 CACHE.clear() 后 _CACHE_COST 自愈。\"\"\"
    if not CACHE:
        _CACHE_COST.clear()
        return
    total = sum(_CACHE_COST.get(k, 0) for k in CACHE)
    while total + need > _CACHE_MAX_BYTES and len(CACHE) > 1:
        for k in CACHE:
            if k.startswith("_"):
                continue
            total -= _CACHE_COST.pop(k, 0)
            del CACHE[k]
            break
        else:
            break


_TASTE_READY = False"""

OLD2 = """async def kv_json(env, name):
    if name in CACHE:
        return CACHE[name]
    raw = to_py(await env.KV.get(name, "text"))
    if not raw:
        raise RuntimeError("KV 缺少快照：" + name)
    data = json.loads(raw)
    CACHE[name] = data
    return data"""

NEW2 = """async def kv_json(env, name):
    if name in CACHE:
        return CACHE[name]
    raw = to_py(await env.KV.get(name, "text"))
    if not raw:
        raise RuntimeError("KV 缺少快照：" + name)
    cost = int(len(raw) * _CACHE_RAW_FACTOR)
    if cost > _CACHE_MAX_BYTES:
        return json.loads(raw)  # 单键超预算：不常驻，避免整份塞爆 isolate
    _cache_trim(cost)           # 先淘汰旧键，再分配解析对象
    data = json.loads(raw)
    CACHE[name] = data
    _CACHE_COST[name] = cost
    _cache_trim()
    return data"""

assert s.count(OLD1) == 1, "OLD1 count=%d" % s.count(OLD1)
assert s.count(OLD2) == 1, "OLD2 count=%d" % s.count(OLD2)
s = s.replace(OLD1, NEW1, 1).replace(OLD2, NEW2, 1)

# ENTITY_API_CACHE 也设条目上限，避免长寿命 isolate 线性增长
OLD3 = "ENTITY_API_CACHE = {}"
NEW3 = "ENTITY_API_CACHE = {}\nENTITY_API_CACHE_MAX = 64"
assert s.count(OLD3) == 1
s = s.replace(OLD3, NEW3, 1)
OLD4 = "        ENTITY_API_CACHE[ck] = result"
NEW4 = "        if len(ENTITY_API_CACHE) >= ENTITY_API_CACHE_MAX:\n            ENTITY_API_CACHE.pop(next(iter(ENTITY_API_CACHE)))\n        ENTITY_API_CACHE[ck] = result"
assert s.count(OLD4) >= 1
s = s.replace(OLD4, NEW4)

if crlf:
    s = s.replace("\n", "\r\n")
open(P, "wb").write(s.encode("utf-8"))
print("PATCHED", P, "crlf=", crlf, "entity_hits=", s.count("ENTITY_API_CACHE.pop"))
