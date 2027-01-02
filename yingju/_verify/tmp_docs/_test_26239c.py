# -*- coding: utf-8 -*-
"""2.62-39c 自测：light_idx + light_card_* 搜索路径与 light_slim 回退路径等价，且不读大快照。"""
import asyncio
import json
import os
import sys
import types

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
DATA = os.environ.get("YJ_DATA_ROOT") or ROOT
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))


class _Resp:
    def __init__(self, data, status=200):
        self._data = data
        self.body = json.dumps(data, ensure_ascii=False)
        self.status = status

    async def json(self):
        return self._data


wk = types.ModuleType("workers")
wk.Response = _Resp
wk.WorkerEntrypoint = object
wk.fetch = None
sys.modules["workers"] = wk
import worker_entry as W

W.J = lambda data, status=200: _Resp(data, status)
W.Response = _Resp
W.fetch = None
W.SEARCH_BUDGET_S = 60.0


async def _no_key(env):
    return ""


async def _no_alias(env, q):
    return set()


W.tmdb_key = _no_key
W.alias_ids = _no_alias

SNAP = os.path.join(DATA, "yingju-demo", "cloud", "snapshot")
SX = os.path.join(DATA, "yingju-m1", "data", "precompute", "light_sx")
SX_TV = os.path.join(DATA, "yingju-m1", "data", "precompute", "works_tv_sx")
OK = [0]
N = [0]


def check(name, cond, got=""):
    N[0] += 1
    if cond: OK[0] += 1
    print(("PASS " if cond else "FAIL ") + name + ("" if cond else "  got=" + repr(got)[:200]))


class KV:
    def __init__(self, use_idx=True):
        self.gets = []
        self.use_idx = use_idx
        self.cache = {}

    async def get(self, name, typ=None):
        self.gets.append(name)
        if name in self.cache:
            return self.cache[name]
        if not self.use_idx and (name == "light_idx" or name.startswith("light_card_")):
            return ""
        if name == "light_idx" or name.startswith("light_card_"):
            fp = os.path.join(SX, name + ".json")
        elif name == "works_tv_idx" or name.startswith("works_tv_card_"):
            fp = os.path.join(SX_TV, name + ".json")
        else:
            fp = os.path.join(SNAP, name + ".json")
        self.cache[name] = open(fp, encoding="utf-8").read() if os.path.exists(fp) else ""
        return self.cache[name]

    async def put(self, *a, **k):
        pass


class Env:
    def __init__(self, kv):
        self.KV = kv


async def main():
    for q in ("螺旋", "杀死比尔", "Kill Bill", "无间道", "矩阵", "matrix", ""):
        W.CACHE.clear(); W._LIGHT_CARD_CACHE.clear()
        e1 = Env(KV(True))
        a = await W.search(e1, q, 24, 0, "zh")
        W.CACHE.clear(); W._LIGHT_CARD_CACHE.clear()
        e2 = Env(KV(False))
        b = await W.search(e2, q, 24, 0, "zh")
        check("equiv_%s" % (q or "empty"), a == b,
              (len(a.get("exact") or []), len(a.get("title") or []), len(b.get("exact") or []), len(b.get("title") or [])))
        check("no_big_light_%s" % (q or "empty"),
              not any(k in e1.KV.gets for k in ("light", "light_slim", "index", "people")), e1.KV.gets)
        check("used_idx_%s" % (q or "empty"), "light_idx" in e1.KV.gets)
    W.CACHE.clear(); W._LIGHT_CARD_CACHE.clear()
    e3 = Env(KV(True))
    u = await W.unified_search(e3, "螺旋", 24, 0, "zh")
    check("unified_no_big", not any(k in e3.KV.gets for k in ("light", "light_slim", "works_tv", "index", "people")), e3.KV.gets)
    check("unified_counts", bool(u.get("counts")), u.get("counts"))

asyncio.run(main())
print("RESULT %d/%d %s" % (OK[0], N[0], "ALL_PASS" if OK[0] == N[0] else "HAS_FAIL"))
sys.exit(0 if OK[0] == N[0] else 1)
