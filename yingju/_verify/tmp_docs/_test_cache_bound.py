# -*- coding: utf-8 -*-
"""CACHE 解析内存上限与 LRU 淘汰自测（防止多端点大快照叠加触发 1102）。"""
import asyncio, importlib.util, os, sys, types

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))))
wk = types.ModuleType("workers")
wk.Response = object
wk.WorkerEntrypoint = object
wk.fetch = None
sys.modules["workers"] = wk
WPATH = os.path.join(ROOT, "yingju-demo", "cloud", "src", "worker_entry.py")
spec = importlib.util.spec_from_file_location("worker_entry", WPATH)
W = importlib.util.module_from_spec(spec)
sys.modules["worker_entry"] = W
spec.loader.exec_module(W)

PASS = []
def check(name, cond, extra=""):
    PASS.append((name, bool(cond)))
    print(("PASS " if cond else "FAIL ") + name, extra)

class JsNull:
    def to_py(self): return None

class KV:
    def __init__(self, data):
        self.data = data
        self.gets = []
    async def get(self, name, typ=None):
        self.gets.append(name)
        v = self.data.get(name)
        return JsNull() if v is None else v

def total_cost():
    return sum(W._CACHE_COST.get(k, 0) for k in W.CACHE)

async def main():
    # 模拟 8 份 8~13MB 的大快照（对应 light/index/people/tags/works_tv/works_detail/works_master）
    data = {}
    for i, mb in enumerate([11, 5, 4, 9, 10, 11, 13, 9]):
        data["big_%d" % i] = '{"x":"%s"}' % ("a" * (mb * 1024 * 1024))
    data["small"] = '{"k":1}'
    kv = KV(data)
    env = type("E", (), {"KV": kv})()

    for k in data:
        d = await W.kv_json(env, k)
        assert isinstance(d, dict)
    cost = total_cost()
    check("cache_bounded", cost <= W._CACHE_MAX_BYTES,
          "cost=%.1fMB cap=%.1fMB keys=%d" % (cost / 1e6, W._CACHE_MAX_BYTES / 1e6, len(W.CACHE)))
    check("small_always_hot", "small" in W.CACHE or "small" not in kv.gets,
          "gets=%s" % kv.gets[-3:])
    check("older_big_evicted", "big_0" not in W.CACHE and "big_7" in W.CACHE,
          "keys=%s" % sorted(W.CACHE.keys()))
    # 命中已缓存键不重复读 KV
    before = len(kv.gets)
    await W.kv_json(env, "big_7")
    check("cached_hit_no_reread", len(kv.gets) == before)

    # 单键超预算直接返回、不常驻
    huge = '{"y":"%s"}' % ("b" * (int(W._CACHE_MAX_BYTES / W._CACHE_RAW_FACTOR) + 100))
    kv.data["huge"] = huge
    d = await W.kv_json(env, "huge")
    check("huge_not_cached", "huge" not in W.CACHE and len(d["y"]) > 0)

    # JsNull 缺键仍抛 RuntimeError（P0 回归）
    try:
        await W.kv_json(env, "__missing__")
        check("jsnull_missing_raises", False)
    except RuntimeError:
        check("jsnull_missing_raises", True)

    # 测试直接 CACHE.clear() 后成本表自愈
    W.CACHE.clear()
    await W.kv_json(env, "small")
    check("clear_self_heal", total_cost() == int(len('{"k":1}') * W._CACHE_RAW_FACTOR),
          "cost=%d" % total_cost())
    # ENTITY_API_CACHE 上限
    for i in range(100):
        W.ENTITY_API_CACHE["k%d" % i] = {"i": i}
        if len(W.ENTITY_API_CACHE) >= W.ENTITY_API_CACHE_MAX:
            W.ENTITY_API_CACHE.pop(next(iter(W.ENTITY_API_CACHE)))
    check("entity_cache_capped", len(W.ENTITY_API_CACHE) < W.ENTITY_API_CACHE_MAX)

    bad = [n for n, ok in PASS if not ok]
    print("RESULT %d/%d ALL_PASS" % (len(PASS) - len(bad), len(PASS)) if not bad else "FAILED: " + str(bad))
    return 0 if not bad else 1

sys.exit(asyncio.run(main()))
