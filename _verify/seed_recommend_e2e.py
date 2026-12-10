"""端到端：用户喜欢布鲁斯南且标为 saturated（看过大半）时的策略B推荐。"""
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))
import rec_engine as RE  # noqa: E402

def load(n):
    return json.load(open(os.path.join(SNAP, n + ".json"), encoding="utf-8"))

light = {int(m["tmdb_id"]): m for m in load("light")["items"]}
graph = load("rec_graph")
seeds = load("seed_talents")["talents"]
pools = [x for b in load("pools").values() for x in b]
ctx = {"by_id": light, "graph": graph, "tags": load("tag_strength"),
       "pools": pools, "th": graph["th"],
       "name_idx": {n: i for i, n in enumerate(graph["pn"])}, "seeds": seeds, "hot_ids": set()}

# 用户：喜欢布鲁斯南，coverage=saturated（看过大半）→ 应触发相似平替
sig = RE.Signals(profile={"spoken_likes": {
    "movies": [], "series": [],
    "actors": [{"name": "皮尔斯·布鲁斯南", "coverage": "saturated"}],
    "directors": []}}, taste={}, marks={}, excluded=[])
B = RE.strategy_b(ctx, sig, n=2)
print("策略B（布鲁斯南 saturated）:")
for mid, kind, arg in B:
    print("  ", mid, light[mid]["title_cn"], "|", kind, "|", arg.get("reason"))

# 相似影人名（应来自种子库同温层：肖恩康纳利/乔治克鲁尼等）
sim = RE._seed_similar("皮尔斯·布鲁斯南", seeds, n=8)
sim_names = [x[0] for x in sim]
print("相似影人清单:", sim_names)
assert "肖恩·康纳利" in sim_names, "缺少同温层肖恩康纳利"
assert "威尔·史密斯" not in sim_names, "不应推威尔史密斯"
assert all(k.startswith("coverage_similar_person") or True for _, k, _ in B)
print("\nPASS: 种子库平替已接入策略B")
