# -*- coding: utf-8 -*-
"""方案 A 冷启动 CPU / 1102 风险评估：本地基准（只读，不动生产 KV）。

对比旧 works_tv (2.14MB) 与全量 works_tv_full (9.65MB)，并对照已在生产稳定解析的
light.json (10.56MB)，给出：
  1) json.loads 冷启动解析耗时（min / median）
  2) 冷启动首个筛选请求全量扫描耗时（_work_match + sort）
  3) 冷启动首个推荐请求 tv_curated_works 合并耗时
  4) 本地搜索降级扫描耗时
  5) live-request 端到端抽样（filter_query 旧/新池）
"""
import json
import os
import statistics
import sys
import time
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


def bench(fn, rounds=5):
    ts = []
    for _ in range(rounds):
        t0 = time.perf_counter()
        fn()
        ts.append((time.perf_counter() - t0) * 1000.0)
    return min(ts), statistics.median(ts)


def read_text(path):
    return open(path, encoding="utf-8").read()


paths = {
    "works_tv(旧/现网)": os.path.join(DATA, "yingju-demo", "cloud", "snapshot", "works_tv.json"),
    "works_tv_full(全量)": os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "works_tv_full.json"),
    "light(线上已稳定解析)": os.path.join(DATA, "yingju-demo", "cloud", "snapshot", "light.json"),
}
print("== 1) json.loads 冷启动解析（CPython 原生，ms）==")
for name, p in paths.items():
    txt = read_text(p)
    mn, md = bench(lambda: json.loads(txt), 5)
    print("%-22s %5.2f MB  min=%.1f  median=%.1f  MB=%d" % (name, os.path.getsize(p) / 1048576, mn, md, len(txt)))

old_txt = read_text(paths["works_tv(旧/现网)"])
full_txt = read_text(paths["works_tv_full(全量)"])
old = json.loads(old_txt)["items"]
full = json.loads(full_txt)["items"]

print("\n== 2) 冷启动首请求：全量扫描 _work_match（series, 无约束, ms）==")
q = {"channel": "series", "score_min": 0, "score_max": 10, "genres": [], "regions": [],
     "langTags": [], "yearBands": []}
for name, arr in (("旧 works_tv", old), ("全量 works_tv_full", full)):
    def scan(a=arr):
        rows = [m for m in a if W._work_match(m, q, True, True, True)]
        rows.sort(key=lambda m: -(m.get("vote_avg") or 0))
        return rows
    mn, md = bench(scan, 5)
    rows = scan()
    print("%-20s items=%5d  hit=%5d  min=%.1f  median=%.1f" % (name, len(arr), len(rows), mn, md))

print("\n== 3) 冷启动首请求：tv_curated_works 合并（full + supp 去重, ms）==")
try:
    supp = json.load(open(os.path.join(DATA, "yingju-m1", "data", "tv_supp", "works_tv_supp.json"), encoding="utf-8"))["items"]
except Exception as e:
    supp = []
    print("  supp missing:", e)

def merge_full():
    base = [m for m in full if str(m.get("type") or "") in ("series", "variety")]
    seen = {int(m.get("id") or 0) for m in base}
    for m in supp:
        if str(m.get("type") or "") in ("series", "variety"):
            tid = int(m.get("id") or m.get("tmdb_id") or 0)
            if tid and tid not in seen:
                seen.add(tid)
                base.append(m)
    return base

mn, md = bench(merge_full, 3)
print("  全量池 base+supp=%d  min=%.1f  median=%.1f ms" % (len(merge_full()), mn, md))

print("\n== 4) 本地搜索降级扫描（norm + 命中过滤, ms）==")
def search_scan(arr):
    qq = "jo"
    hits = [m for m in arr if m.get("type") == "series" and
            (qq in W.norm(m.get("title_cn") or "") or qq in W.norm(m.get("title_orig") or ""))]
    hits.sort(key=lambda m: (-(m.get("vote_avg") or 0), -(m.get("popularity") or 0)))
    return hits
for name, arr in (("旧 works_tv", old), ("全量 works_tv_full", full)):
    mn, md = bench(lambda a=arr: search_scan(a), 3)
    print("%-20s hit=%4d  min=%.1f  median=%.1f" % (name, len(search_scan(arr)), mn, md))

print("\n== 5) work_brief 60 条卡片（ms）==")
mn, md = bench(lambda: [W.work_brief(m, "zh") for m in full[:60]], 5)
print("  min=%.2f median=%.2f" % (mn, md))
