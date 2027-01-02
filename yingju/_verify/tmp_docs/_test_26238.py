# -*- coding: utf-8 -*-
"""2.62-38 自测：/v1/search?scope=all 同时返回 TMDB 人物本体与该人作品，且 /search/person 只调一次。"""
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
W.SEARCH_BUDGET_S = 60.0

SNAP = os.path.join(DATA, "yingju-demo", "cloud", "snapshot")
SX = os.path.join(DATA, "yingju-m1", "data", "precompute", "light_sx")
SX_TV = os.path.join(DATA, "yingju-m1", "data", "precompute", "works_tv_sx")
KVFILES = {
    "light": "light.json", "meta": "meta.json", "index": "index.json",
    "people": "people.json", "works_tv": "works_tv.json",
    "work_alias": "alias.json", "tags": "tags.json",
    "light_slim": "light_slim.json", "people_slim": "people_slim.txt",
}
FETCH = []


class KV:
    def __init__(self):
        self.gets = []
        self.cache = {}

    async def get(self, name, typ=None):
        self.gets.append(name)
        if name not in self.cache:
            if name == "light_idx" or name.startswith("light_card_"):
                fp = os.path.join(SX, name + ".json")
            elif name == "works_tv_idx" or name.startswith("works_tv_card_"):
                fp = os.path.join(SX_TV, name + ".json")
            else:
                fp = os.path.join(SNAP, KVFILES.get(name, "__missing__"))
            self.cache[name] = open(fp, encoding="utf-8").read() if os.path.exists(fp) else ""
        return self.cache[name]

    async def put(self, *a, **k):
        pass


class _DB:
    def prepare(self, sql): return self
    def bind(self, *a): return self
    async def all(self): return {"results": []}
    async def first(self): return None
    async def run(self): return {"success": True}


class Env:
    pass


async def fake_fetch(url, *a, **k):
    FETCH.append(url)
    if "/search/person" in url:
        return _Resp({"results": [
            {"id": 57607, "name": "周星驰", "known_for_department": "Acting",
             "profile_path": "/abc.jpg",
             "known_for": [{"title": "喜剧之王"}, {"name": "功夫"}]},
            {"id": 999002, "name": "周星驰（另一）", "known_for_department": "Directing",
             "profile_path": None, "known_for": [{"title": "少林足球"}]},
        ]})
    if "/movie_credits" in url:
        return _Resp({"cast": [
            {"id": 57607, "title": "演员作品甲", "original_title": "Actor Work A",
             "release_date": "2020-01-01", "vote_average": 7.1, "vote_count": 50,
             "poster_path": None, "popularity": 5.0},
        ]})
    if "/search/movie" in url:
        return _Resp({"results": [], "total_pages": 1})
    if "/search/tv" in url:
        return _Resp({"results": [], "total_pages": 1})
    return _Resp({"results": []})


OK = [0]
N = [0]


def check(name, cond, got=""):
    N[0] += 1
    if cond: OK[0] += 1
    print(("PASS " if cond else "FAIL ") + name + ("" if cond else "  got=" + repr(got)[:200]))


async def main():
    W.fetch = fake_fetch
    W.tmdb_key = lambda env: asyncio.sleep(0, result="fake-key")
    W.alias_ids = lambda env, q: asyncio.sleep(0, result=set())
    W.CACHE.clear()
    e = Env()
    e.KV = KV()
    e.DB = _DB()
    r = await W.unified_search(e, "周星驰", 24, 0, "zh")
    ps = r.get("persons") or []
    check("persons_nonempty", len(ps) == 2, len(ps))
    check("person_fields", ps and set(ps[0].keys()) == {"tmdb_id", "name", "role", "profile", "known_for", "kind", "source"}, ps[:1])
    check("person_profile", ps and ps[0]["profile"] == W.TMDB_IMG + "/abc.jpg", ps[:1])
    check("person_known_for", ps and ps[0]["known_for"] == ["喜剧之王", "功夫"], ps[:1])
    check("person_kind", ps and ps[0]["kind"] == "person")
    # 端上 isPersonCard 条件
    check("client_is_person_card", ps and bool(ps[0].get("name")) and ("tmdb_id" in ps[0]) and ("profile" in ps[0]))
    check("people_has_person_first", (r.get("people") or []) and (r["people"][0].get("kind") == "person"), (r.get("people") or [])[:1])
    work_in_people = [x for x in (r.get("people") or []) if x.get("who")]
    check("people_has_work_cards", bool(work_in_people), len(work_in_people))
    check("person_search_once", sum(1 for u in FETCH if "/search/person" in u) == 1, FETCH)
    check("related_semantics_unchanged", "related" in r and "counts" in r, list(r.keys()))
    check("no_1102_big_snapshots", not any(k in e.KV.gets for k in ("light", "works_tv", "index", "people", "tags")), e.KV.gets)

asyncio.run(main())
print("RESULT %d/%d %s" % (OK[0], N[0], "ALL_PASS" if OK[0] == N[0] else "HAS_FAIL"))
sys.exit(0 if OK[0] == N[0] else 1)
