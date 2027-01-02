# -*- coding: utf-8 -*-
"""2.62-39：恢复全量 works_tv_full.json 的 meta（与旧库同构），逐项比对白名单/名称。"""
import json
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
SRC = os.path.join(ROOT, "yingju-demo", "cloud", "src")
sys.path.insert(0, SRC)
import types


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

DATA_ROOT = os.environ.get("YJ_DATA_ROOT") or ROOT
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
DSNAP = os.path.join(DATA_ROOT, "yingju-demo", "cloud", "snapshot")
old = json.load(open(os.path.join(DSNAP, "works_tv_old.json"), encoding="utf-8"))
full = json.load(open(os.path.join(SNAP, "works_tv_full.json"), encoding="utf-8"))
om = old["meta"]
fm = full["meta"]

# 1) 由 WORK_GENRE_WHITELIST 生成 genres，逐项与旧库比对
genres = {
    "series": sorted(W.WORK_GENRE_WHITELIST["series"]),
    "anime": sorted(W.WORK_GENRE_WHITELIST["anime"]),
    "variety": sorted(W.WORK_GENRE_WHITELIST["variety"]),
}
assert genres == om["genres"], "genres mismatch with old meta"
names = om["genre_names"]
all_ids = set(W.WORK_GENRE_WHITELIST["series"]) | set(W.WORK_GENRE_WHITELIST["variety"])
assert all_ids == {int(k) for k in names}, "genre_names coverage mismatch"
assert all(names.get(str(g)) for g in all_ids), "genre_names missing label"

# 2) 恢复旧库全部 meta 字段，保留全量 total/scheme/source
meta = dict(om)
meta.update({
    "total": len(full["items"]),
    "scheme": fm.get("scheme", "works_tv_core_v1"),
    "source": fm.get("source", "works_tv+works_tv_supp"),
    "date": "2027-01-02 16:40",
})
full["meta"] = meta
blob = json.dumps(full, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
for path in (os.path.join(SNAP, "works_tv_full.json"), os.path.join(DSNAP, "works_tv_full.json")):
    open(path, "wb").write(blob)
    print("WROTE", path)
print("META_RESTORED", "items", len(full["items"]), "MB", round(len(blob) / 1048576, 2))
for k in om:
    assert meta.get(k) is not None, "lost meta field " + k
print("OLD_META_FIELDS", len(om), "ALL_PRESENT")
print("GENRES", {k: len(v) for k, v in genres.items()})
print("GENRE_NAMES", len(names))
print("COUNTRIES", len(meta["countries"]), "CONTINENTS", list(meta["continents"]))
print("FEATURED", meta["featured_countries"], "RULES", list(meta["rules"]))
