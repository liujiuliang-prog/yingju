# -*- coding: utf-8 -*-
"""1102 分档方案测算：按 vote_count 阈值裁剪 works_tv 的体积/条数/分频道构成。"""
import collections
import json
import os

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
DATA = os.environ.get("YJ_DATA_ROOT") or ROOT

full = json.load(open(os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "works_tv_full.json"), encoding="utf-8"))["items"]
old_ids = {int(x["id"]) for x in json.load(open(os.path.join(DATA, "yingju-demo", "cloud", "snapshot", "works_tv.json"), encoding="utf-8"))["items"]}

DROP6 = {"ratings", "country_names", "score_source", "popularity", "seasons", "episodes"}


def size(items, drop=()):
    rows = [{k: v for k, v in m.items() if k not in drop} for m in items]
    b = json.dumps({"items": rows, "meta": {"total": len(rows), "scheme": "works_tv_core_v1"}}, ensure_ascii=False, separators=(",", ":"))
    return len(b.encode("utf-8")) / 1048576


def row(label, items):
    c = collections.Counter(m.get("type") for m in items)
    print("%-34s %6d  %5.2f MB  series=%-5d anime=%-4d variety=%d" % (label, len(items), size(items), c.get("series", 0), c.get("anime", 0), c.get("variety", 0)))


print("== 全量 / 仅阈值裁剪 ==")
row("T0 全量(20,916)", full)
row("T0-trim 全量-6字段", full)
print("   (trim size %.2f MB)" % size(full, DROP6))
for th in (10, 20, 50, 100, 200):
    row("T vc>=%-4d" % th, [m for m in full if (m.get("vote_count") or 0) >= th])

print("\n== 旧库现网 4,349 全保 ∪ 阈值 ==")
for th in (10, 20, 50, 100, 200):
    row("P vc>=%-4d ∪ 旧库" % th, [m for m in full if (m.get("vote_count") or 0) >= th or int(m["id"]) in old_ids])
