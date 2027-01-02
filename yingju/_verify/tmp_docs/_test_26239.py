# -*- coding: utf-8 -*-
"""2.62-39 自测：全量 works_tv meta 同构恢复 + works_options 白名单兜底。"""
import asyncio
import copy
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

SNAP = os.path.join(DATA, "yingju-demo", "cloud", "snapshot")
old = json.load(open(os.path.join(SNAP, "works_tv_old.json"), encoding="utf-8"))
full = json.load(open(os.path.join(SNAP, "works_tv_full.json"), encoding="utf-8"))
R = []
_ok = [0]


def check(name, cond, got=""):
    _ok[0] += 1 if cond else 0
    R.append((name, bool(cond), got))
    print(("PASS " if cond else "FAIL ") + name + ("" if cond else "  got=" + repr(got)[:200]))


check("items_full_20916", len(full["items"]) == 20916, len(full["items"]))
check("meta_all_old_fields", all(k in full["meta"] for k in old["meta"]), sorted(set(old["meta"]) - set(full["meta"])))
check("meta_genres_whitelist", all(full["meta"]["genres"][c] == sorted(W.WORK_GENRE_WHITELIST[c]) for c in ("series", "anime", "variety")))
check("meta_genre_names_28", len(full["meta"]["genre_names"]) == 28)
check("meta_genres_equal_old", full["meta"]["genres"] == old["meta"]["genres"])
check("meta_genre_names_equal_old", full["meta"]["genre_names"] == old["meta"]["genre_names"])
check("meta_countries_equal_old", full["meta"]["countries"] == old["meta"]["countries"])
check("meta_continents_equal_old", full["meta"]["continents"] == old["meta"]["continents"])
check("meta_rules_equal_old", full["meta"]["rules"] == old["meta"]["rules"])
check("meta_featured_equal_old", full["meta"]["featured_countries"] == old["meta"]["featured_countries"])
check("meta_total_matches_items", full["meta"]["total"] == len(full["items"]))


class KV:
    def __init__(self, doc):
        self.doc = doc

    async def get(self, name, typ=None):
        return json.dumps(self.doc, ensure_ascii=False) if name == "works_tv" else ""

    async def put(self, *a, **k):
        pass


async def main():
    W.CACHE.clear()
    env = type("E", (), {"KV": KV(full)})()
    for ch, want in (("series", 22), ("anime", 22), ("variety", 6)):
        r = await W.works_options(env, ch)
        d = r._data
        check("options_%s_genres_%d" % (ch, want), len(d["genres"]) == want, len(d["genres"]))
        check("options_%s_names_match_old" % ch,
              all(g["name"] == old["meta"]["genre_names"][str(g["id"])] for g in d["genres"]))
        check("options_%s_country_groups" % ch, len(d["country_groups"]) >= 2 and all(g["name"] != "全部" for g in d["country_groups"]),
              [g["name"] for g in d["country_groups"]])
        check("options_%s_rules" % ch, bool(d["rules"]))
        check("options_%s_total" % ch, d["total"] == sum(1 for m in full["items"] if m.get("type") == ch), d["total"])
    # 兜底测试：meta 缺 genres 时仍从白名单推导
    stripped = copy.deepcopy(full)
    stripped["meta"].pop("genres", None)
    W.CACHE.clear()
    env2 = type("E", (), {"KV": KV(stripped)})()
    for ch, want in (("series", 22), ("anime", 22), ("variety", 6)):
        d = (await W.works_options(env2, ch))._data
        check("fallback_%s_genres_%d" % (ch, want), len(d["genres"]) == want, len(d["genres"]))
        check("fallback_%s_names" % ch, all(g["name"] != str(g["id"]) for g in d["genres"]))

asyncio.run(main())
print("RESULT %d/%d %s" % (_ok[0], len(R), "ALL_PASS" if _ok[0] == len(R) else "HAS_FAIL"))
sys.exit(0 if _ok[0] == len(R) else 1)
