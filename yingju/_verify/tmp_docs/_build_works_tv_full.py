# -*- coding: utf-8 -*-
"""方案 A：生成全量 works_tv 精简快照（core 字段，不含软标签过程数据）。

输入：works_tv.json(4349) + works_tv_supp.json(16567)
输出：yingju-demo/cloud/snapshot/works_tv_full.json（不覆盖 works_tv.json，便于回滚）
"""
import collections
import json
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
# 大体积数据输入（tv_supp / catalog）未纳入 git，可用 YJ_DATA_ROOT 指向本地数据仓根
DATA_ROOT = os.environ.get("YJ_DATA_ROOT") or ROOT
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

# 与 Worker 消费 works_tv 的字段依赖对齐（work_brief / _work_match / filter_works / tv_curated_works）
KEEP = [
    "id", "type", "title_cn", "title_orig", "year", "first_air_date",
    "countries", "country_names", "langs", "lang_tags", "vote_avg", "vote_count",
    "popularity", "poster_path", "seasons", "episodes", "score_source",
    "ratings", "genre_ids", "genres_cn",
]

_old_path = os.path.join(DATA_ROOT, "yingju-demo", "cloud", "snapshot", "works_tv_old.json")
if not os.path.exists(_old_path):
    _old_path = os.path.join(DATA_ROOT, "yingju-demo", "cloud", "snapshot", "works_tv.json")
base = json.load(open(_old_path, encoding="utf-8"))
supp = json.load(open(os.path.join(DATA_ROOT, "yingju-m1", "data", "tv_supp", "works_tv_supp.json"), encoding="utf-8"))
cat = json.load(open(os.path.join(DATA_ROOT, "yingju-m1", "data", "precompute", "catalog.json"), encoding="utf-8"))
CAT_TV = {int(x["tid"]) for x in cat["items"] if x.get("origin") == "tv"}
OLD_IDS = {int(x["id"]) for x in base["items"]}

seen, merged = set(), []
for m in list(base["items"]) + list(supp["items"]):
    tid = int(m.get("id") or 0)
    # 主体与 sim 映射表终产物 1:1 对齐；另保旧 works_tv 19 部现网条目不回退
    if not tid or (tid not in CAT_TV and tid not in OLD_IDS) or tid in W.CN_HIDDEN_IDS or tid in seen:
        continue
    seen.add(tid)
    d = {k: m[k] for k in KEEP if k in m and m[k] is not None}
    # 清洗非白名单原生 genre_ids
    allow = W.WORK_GENRE_WHITELIST.get(d.get("type") or "series", set())
    gids = [g for g in (d.get("genre_ids") or []) if g in allow]
    if gids:
        d["genre_ids"] = gids
    else:
        d.pop("genre_ids", None)
    merged.append(d)
merged.sort(key=lambda m: -(m.get("popularity") or 0))

# 2.62-39：恢复旧库同构 meta，避免 works_options 题材/国别/规则维度打空
meta = dict(base.get("meta") or {})
meta["genres"] = {c: sorted(W.WORK_GENRE_WHITELIST[c]) for c in (base.get("meta") or {}).get("genres", W.WORK_GENRE_WHITELIST)}
assert meta["genres"] == (base.get("meta") or {}).get("genres"), "genres mismatch with old meta"
assert {int(k) for k in meta["genre_names"]} == (
    set(W.WORK_GENRE_WHITELIST["series"]) | set(W.WORK_GENRE_WHITELIST["variety"])), "genre_names coverage mismatch"
meta.update({"total": len(merged), "scheme": "works_tv_core_v1",
             "source": "works_tv+works_tv_supp", "date": "2027-01-02 16:40"})
out = {"items": merged, "meta": meta}
path = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "works_tv_full.json")
blob = json.dumps(out, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
open(path, "wb").write(blob)

print("OUT", path)
print("TOTAL", len(merged), "MB", round(len(blob) / 1048576, 2), "LIGHT_MB",
      round(os.path.getsize(os.path.join(DATA_ROOT, "yingju-demo", "cloud", "snapshot", "light.json")) / 1048576, 2))
print("BY_TYPE", dict(collections.Counter(m.get("type") for m in merged)))
print("FIELDS", {k: sum(1 for m in merged if k in m) for k in KEEP})
