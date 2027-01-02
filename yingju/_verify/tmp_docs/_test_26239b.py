# -*- coding: utf-8 -*-
"""2.62-39b 自测：works_tv_idx + card 分片搜索路径与全量快照路径等价，且不读 9.65MB works_tv。"""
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
async def _no_key(env):
    return ""


W.tmdb_key = _no_key

SNAP = os.path.join(DATA, "yingju-demo", "cloud", "snapshot")
SX = os.path.join(DATA, "yingju-m1", "data", "precompute", "works_tv_sx")
OK = [0]
N = 0


def check(name, cond, got=""):
    global N
    N += 1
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
        if not self.use_idx and name == "works_tv_idx":
            return ""
        if name == "works_tv_idx" or name.startswith("works_tv_card_"):
            fp = os.path.join(SX, name + ".json")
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
    qs = ["螺旋", "哈利波特", "三体", "庆余年", "矩阵", ""]
    scopes = ["series", "anime", "variety"]
    for scope in scopes:
        for q in qs:
            W.CACHE.clear(); W._WORKS_CARD_CACHE.clear()
            e1 = Env(KV(True))
            a = await W.works_search(e1, q, scope, 24, 0, "zh")
            W.CACHE.clear(); W._WORKS_CARD_CACHE.clear()
            e2 = Env(KV(False))
            b = await W.works_search(e2, q, scope, 24, 0, "zh")
            check("equiv_%s_%s" % (scope, q or "empty"), a == b,
                  (len(a.get("exact") or []), len(b.get("exact") or [])))
            check("no_big_works_tv_%s_%s" % (scope, q or "empty"), "works_tv" not in e1.KV.gets, e1.KV.gets)
            check("used_idx_%s_%s" % (scope, q or "empty"), "works_tv_idx" in e1.KV.gets, e1.KV.gets)
    # unified_search 全路径不读大快照
    W.CACHE.clear(); W._WORKS_CARD_CACHE.clear()
    e3 = Env(KV(True))
    u = await W.unified_search(e3, "哈利波特", 24, 0, "zh")
    check("unified_no_big_snapshots", not any(k in e3.KV.gets for k in ("works_tv", "light", "index", "people")), e3.KV.gets)
    check("unified_has_series", sum(1 for x in (u.get("exact") or []) if x.get("work_type") == "series") >= 1,
          u.get("counts"))

asyncio.run(main())
print("RESULT %d/%d %s" % (OK[0], N, "ALL_PASS" if OK[0] == N else "HAS_FAIL"))
sys.exit(0 if OK[0] == N else 1)
