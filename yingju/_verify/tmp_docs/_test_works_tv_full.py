# -*- coding: utf-8 -*-
"""方案 A 全量 works_tv 精简快照回归与映射表一致性核对（只读）。"""
import collections
import glob
import json
import os
import sys
import time
import types

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
# 大体积数据输入（tv_supp / catalog）未纳入 git，可用 YJ_DATA_ROOT 指向本地数据仓根
DATA_ROOT = os.environ.get("YJ_DATA_ROOT") or ROOT
SRC = os.path.join(ROOT, "yingju-demo", "cloud", "src")
sys.path.insert(0, SRC)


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

full = json.load(open(os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "works_tv_full.json"), encoding="utf-8"))["items"]
old = json.load(open(os.path.join(DATA_ROOT, "yingju-demo", "cloud", "snapshot", "works_tv.json"), encoding="utf-8"))["items"]
cat = json.load(open(os.path.join(DATA_ROOT, "yingju-m1", "data", "precompute", "catalog.json"), encoding="utf-8"))

cattv = {int(x["tid"]) for x in cat["items"] if x.get("origin") == "tv"}
fails = []


def check(name, cond, detail=""):
    print("%-42s %s %s" % (name, "PASS" if cond else "FAIL", detail))
    if not cond:
        fails.append(name)


check("total_catalog_plus_old19", len(full) == len(cattv) + 19, "%d/%d+19" % (len(full), len(cattv)))
check("light_size_cap", os.path.getsize(os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "works_tv_full.json")) <= os.path.getsize(os.path.join(DATA_ROOT, "yingju-demo", "cloud", "snapshot", "light.json")))
check("kv_single_value_cap", os.path.getsize(os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "works_tv_full.json")) < 25 * 1024 * 1024)
check("cn_hidden_excluded", all(int(m["id"]) not in W.CN_HIDDEN_IDS for m in full))
check("ids_unique", len({int(m["id"]) for m in full}) == len(full))
old_ids = {int(m["id"]) for m in old}
check("contains_all_old", old_ids <= {int(m["id"]) for m in full}, len(old_ids))
cattv = {int(x["tid"]) for x in cat["items"] if x.get("origin") == "tv"}
check("covers_catalog_tv", len(cattv & {int(m["id"]) for m in full}) == len(cattv), "%d/%d" % (len(cattv & {int(m["id"]) for m in full}), len(cattv)))

# 字段与白名单
bad_gids = 0
for m in full:
    allow = W.WORK_GENRE_WHITELIST.get(m.get("type") or "series", set())
    bad_gids += sum(1 for g in (m.get("genre_ids") or []) if g not in allow)
check("genre_ids_whitelist", bad_gids == 0, bad_gids)

# 筛选 / 卡片 / 性能
t0 = time.time()
q = {"channel": "series", "score_min": 6, "score_max": 10, "genres": [], "regions": [], "langTags": [], "yearBands": []}
rows = [m for m in full if W._work_match(m, q, True, True, True)]
cards = [W.work_brief(m, "zh") for m in rows[:200]]
check("filter_series_gt_old", len(rows) > 2230, "%d vs 2230" % len(rows))
check("brief_has_region", all("region" in c for c in cards))
check("brief_has_negative_id", all(c["id"] < 0 for c in cards))
print("  elapsed_s", round(time.time() - t0, 3))

# 推荐出口闸门
for ch, codes, lcodes in [("series", ["cn", "hk", "tw"], ["hans"]),
                          ("series", ["jp"], ["ja"]),
                          ("series", ["us", "jp"], ["en", "ja"]),
                          ("anime", ["us", "jp"], ["en", "ja"]),
                          ("variety", ["us", "jp"], ["en", "ja"])]:
    sub = [m for m in full if (m.get("type") or "") == ch]
    kept = W._reco_exit_gate(sub, ch, codes=codes, lcodes=lcodes)
    print("  GATE %-8s %-14s %-10s -> %d / %d" % (ch, "+".join(codes), "+".join(lcodes), len(kept), len(sub)))

# 映射表口径核对
sim_files = sorted(glob.glob(os.path.join(DATA_ROOT, "yingju-m1", "data", "precompute", "tables", "sim_*.json")))
sim_pos, sim_neg = set(), collections.Counter()
for p in sim_files:
    d = json.load(open(p, encoding="utf-8"))
    if d.get("schema") != "sim_v1":
        continue
    for k in (d.get("items") or {}):
        ki = int(k)
        if ki < 0:
            sim_neg[d.get("work_type")] += 1
        sim_pos.add(abs(ki))
full_ids = {int(m["id"]) for m in full}
check("sim_covers_tv_all", len(cattv & sim_pos) == len(cattv), "%d/%d" % (len(cattv & sim_pos), len(cattv)))
check("sim_covers_catalog_and_keeps_old19", cattv <= sim_pos and len(full_ids - sim_pos) == 16,
      "extra_no_sim=%d (旧19部中16部无映射)" % len(full_ids - sim_pos))
print("  sim_negative_keys_by_channel", dict(sim_neg), "(anime TV 符号标记，abs 即 catalog tid)")

print("\nRESULT", "ALL_PASS" if not fails else "FAIL " + ",".join(fails))
