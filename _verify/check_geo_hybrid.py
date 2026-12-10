#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""验证电影地区/语言：细项已入库、查询期映射生效、query 与 count 同源。"""
import asyncio
import collections
import json
import os
import sys
import types

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
SRC = os.path.join(ROOT, "yingju-demo", "cloud", "src")

workers = types.ModuleType("workers")
class StubResponse:
    def __init__(self, data=None, status=200, headers=None):
        self.data, self.status, self.headers = data, status, headers
    @staticmethod
    def json(data, status=200, headers=None):
        return StubResponse(data, status, headers)
workers.Response = StubResponse
workers.WorkerEntrypoint = object
workers.fetch = None
sys.modules["workers"] = workers
sys.path.insert(0, SRC)
import worker_entry as W  # noqa: E402

FILES = {}
for name in ("light", "meta", "index", "tags"):
    with open(os.path.join(SNAP, name + ".json"), encoding="utf-8") as f:
        FILES[name] = json.load(f)

class FakeKV:
    async def get(self, name, typ="text"):
        return json.dumps(FILES[name], ensure_ascii=False)
class FakeEnv:
    KV = FakeKV()
    DB = None

def load(name):
    with open(os.path.join(SNAP, name + ".json"), encoding="utf-8") as f:
        return json.load(f)

async def main():
    light = FILES["light"]
    items = light["items"]
    has_c = sum(1 for m in items if m.get("countries"))
    has_l = sum(1 for m in items if m.get("langs"))
    print(f"轻量电影 {len(items)} 部；含 countries {has_c}；含 langs {has_l}")
    print("region 分布:", dict(collections.Counter(m.get("region") for m in items)))
    print("原语言 Top12:", collections.Counter(tuple(m.get("langs") or ("缺失",)) for m in items).most_common(12))

    regions = ["eu", "us", "cn", "tw", "hk", "jp", "kr", "latam", "sea", "in", "other"]
    langs = ["zh", "yue", "en", "ja", "ko", "fr", "hi", "th"]
    print("\n[地区] 旧精确 region → 新细项映射（score_min=6）")
    for code in regions:
        f = {"regions": [code], "score_min": 6, "score_max": 10}
        new = (await W.filter_query(FakeEnv(), f, count_only=True)).data["total"]
        old = sum(1 for m in items
                  if (m.get("region") or "").lower() == code
                  and (m.get("_score") or 0) >= 6)
        print(f"  {code:>5}: old={old:5d} new={new:5d} diff={new-old:+5d}")

    print("\n[语言] 旧 region 派生 → 新原语言细项（score_min=6）")
    for code in langs:
        f = {"languages": [code], "score_min": 6, "score_max": 10}
        new = (await W.filter_query(FakeEnv(), f, count_only=True)).data["total"]
        old = sum(1 for m in items
                  if W._langs_match([code], W._REGION_LANGS.get(str(m.get("region") or "").lower(), set()))
                  and (m.get("_score") or 0) >= 6)
        print(f"  {code:>5}: old={old:5d} new={new:5d} diff={new-old:+5d}")

    print("\n[一致性] count_only 与完整查询 total")
    for f in ({"regions": ["us"], "score_min": 6, "score_max": 10},
              {"regions": ["latam"], "score_min": 6, "score_max": 10},
              {"regions": ["sea"], "score_min": 6, "score_max": 10},
              {"regions": ["in"], "score_min": 6, "score_max": 10},
              {"languages": ["ja"], "score_min": 6, "score_max": 10},
              {"regions": ["hk"], "languages": ["yue"], "score_min": 6, "score_max": 10}):
        c = (await W.filter_query(FakeEnv(), dict(f), count_only=True)).data["total"]
        q = (await W.filter_query(FakeEnv(), dict(f), count_only=False)).data["total"]
        print(f"  {f} → count={c} query={q} {'OK' if c == q else 'MISMATCH'}")

asyncio.run(main())
