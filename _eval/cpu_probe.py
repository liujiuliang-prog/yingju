# -*- coding: utf-8 -*-
"""CPU 专项压测 · 阶段1：本地精确计时，定位 1101/1102 瓶颈。

Cloudflare Workers 免费版 CPU 限额 10ms/请求（付费 50ms）。线上延迟含网络，
无法反映 Worker 真实 CPU。本脚本用 time.perf_counter 隔离各阶段：

  A. 快照冷加载（模拟 isolate 冷启动：json.loads light/index/tags）
  B. 画像构建 build_profile（行为数 0/20/100/300）
  C. 候选评分循环（900 候选 × 标签亲和度）
  D. 完整 home_grid（冷 CACHE vs 热 CACHE）

注意：Worker 是 Pyodide(CPython→WASM)，CPU 约为原生 CPython 的 3–10 倍。
本脚本测的是原生 CPython，需乘系数估算 Worker CPU；重点是看**相对量级与增长趋势**。
"""
import json, os, sys, time, random, statistics, types

ROOT = r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/cloud"
SNAP = os.path.join(ROOT, "snapshot")
SRC = os.path.join(ROOT, "src")
sys.path.insert(0, SRC)

def load(name):
    with open(os.path.join(SNAP, name), encoding="utf-8") as f:
        return json.load(f)

def bench(fn, n=5):
    ts = []
    for _ in range(n):
        t = time.perf_counter(); fn(); ts.append((time.perf_counter()-t)*1000)
    return {"min": round(min(ts),2), "med": round(statistics.median(ts),2),
            "max": round(max(ts),2), "runs": [round(x,2) for x in ts]}

print("="*70)
print("CPU 专项压测 · 2026-12-05")
print("="*70)

# ---------- A. 快照冷加载 ----------
print("\n[A] 快照冷加载 json.loads（isolate 冷启动，CACHE 为空）")
cold = {}
for name in ["light.json","index.json","tags.json","pools.json","meta.json","people.json"]:
    p = os.path.join(SNAP, name)
    mb = os.path.getsize(p)/1024/1024
    cold[name] = bench(lambda n=name: load(n), n=4)
    print(f"  {name:16s} {mb:6.2f}MB  med={cold[name]['med']:7.1f}ms  max={cold[name]['max']:7.1f}ms")
tot_med = sum(v["med"] for v in cold.values())
print(f"  >>> 冷启动快照合计 med ≈ {tot_med:.1f}ms（Worker 上 ×3-10 → 明显超 10ms 限额）")

# ---------- 载入内存供后续阶段 ----------
light = load("light.json"); index = load("index.json"); tags = load("tags.json")
pools = load("pools.json"); meta = load("meta.json")
by_id = {m["tmdb_id"]: m for m in light["items"]}

# ---------- B. 画像构建 ----------
import taste_engine as TE
print("\n[B] 画像构建 build_profile（行为数梯度）")
movie_ids = list(by_id.keys())
random.seed(42)
def make_marks(n):
    out = {}
    for i in range(n):
        mid = movie_ids[(i*7919) % len(movie_ids)]
        out[mid] = {"state": random.choice(["want_watch","watched","not_watch","neutral"]),
                    "age_days": random.randint(0,365)}
    return out
prof_results = {}
for n in [0,20,100,300]:
    marks = make_marks(n)
    prof_results[n] = bench(lambda m=marks: TE.build_profile(m, by_id, tags), n=8)
    print(f"  {n:3d} 条行为  med={prof_results[n]['med']:7.2f}ms  max={prof_results[n]['max']:7.2f}ms")

# ---------- C. 候选评分循环 ----------
print("\n[C] 候选评分循环（900 候选 × 亲和度累加）")
def score_candidates(prof):
    out=[]
    for d, pool in pools.items():
        di=int(d)
        for p in pool:
            aff=prof.get((di,"地域",str(di)),0.0)
            for dim,codes in p.get("tags",{}).items():
                for c in codes:
                    aff+=prof.get((di,dim,c),0)
            out.append(aff)
    return out
marks20=make_marks(20); prof20=TE.build_profile(marks20,by_id,tags)
marks300=make_marks(300); prof300=TE.build_profile(marks300,by_id,tags)
c0=bench(lambda: score_candidates({}),n=8)
c20=bench(lambda: score_candidates(prof20),n=8)
c300=bench(lambda: score_candidates(prof300),n=8)
print(f"  空画像    med={c0['med']:7.2f}ms")
print(f"  20条画像  med={c20['med']:7.2f}ms")
print(f"  300条画像 med={c300['med']:7.2f}ms  （画像大小 {len(prof300)}）")

# ---------- D. 完整 home_grid ----------
print("\n[D] 完整 home_grid（mock env，冷 CACHE vs 热 CACHE）")
# mock workers 模块，使 worker_entry 可 import
mock = types.ModuleType("workers")
class _Resp:
    def __init__(self,*a,**k): pass
    @staticmethod
    def json(d,status=200,headers=None): return {"data":d,"status":status}
class _WE:
    def __init__(self,*a,**k): pass
mock.Response=_Resp; mock.WorkerEntrypoint=_WE; mock.fetch=None
sys.modules["workers"]=mock
import worker_entry as W

class FakeKV:
    def __init__(self, cache_on=True):
        self.data={"light":open(os.path.join(SNAP,"light.json"),encoding="utf-8").read(),
                   "index":open(os.path.join(SNAP,"index.json"),encoding="utf-8").read(),
                   "tags":open(os.path.join(SNAP,"tags.json"),encoding="utf-8").read(),
                   "pools":open(os.path.join(SNAP,"pools.json"),encoding="utf-8").read(),
                   "meta":open(os.path.join(SNAP,"meta.json"),encoding="utf-8").read(),
                   "people":open(os.path.join(SNAP,"people.json"),encoding="utf-8").read(),
                   "cold_ids":open(os.path.join(SNAP,"cold_ids.json"),encoding="utf-8").read()
                              if os.path.exists(os.path.join(SNAP,"cold_ids.json")) else "[]",
                   "i18n_tags":"{}"}
    async def get(self,name,typ="text"): return self.data.get(name)

class FakeDB:
    def __init__(self, marks_n=0):
        self.marks=[{"movie_id":m,"state":s,"scene":"detail"} for m,s in
                    [(movie_ids[(i*7919)%len(movie_ids)],random.choice(["want_watch","watched","not_watch"]))
                     for i in range(marks_n)]]
    class _P:
        def __init__(self,db,sql): self.db=db; self.sql=sql
        def bind(self,*a): return self
        async def all(self):
            if "FROM mark" in self.sql: return {"results":self.db.marks}
            if "user_taste" in self.sql: return {"results":[]}
            if "PRAGMA" in self.sql: return {"results":[]}
            return {"results":[]}
        async def run(self): return {}
    def prepare(self,sql): return self._P(self,sql)

import asyncio
async def run_grid(kv, db, uid="u_test"):
    W.CACHE.clear(); W._TASTE_READY=True
    return await W.home_grid(types.SimpleNamespace(KV=kv, DB=db), uid, lang="zh")

for n in [0,20,100,300]:
    kv=FakeKV(); db=FakeDB(n)
    r=asyncio.run(run_grid(kv,db))
    # 计时（冷 CACHE）
    W.CACHE.clear(); W._TASTE_READY=True
    t=time.perf_counter(); asyncio.run(run_grid(kv,db)); cold_ms=(time.perf_counter()-t)*1000
    # 热 CACHE（不清空，第二次）
    t=time.perf_counter(); asyncio.run(W.home_grid(types.SimpleNamespace(KV=kv,DB=db),"u_test",lang="zh")); hot_ms=(time.perf_counter()-t)*1000
    print(f"  {n:3d} 条行为  冷CACHE={cold_ms:8.1f}ms  热CACHE={hot_ms:8.1f}ms  "
          f"返回{len(r.get('data',{}).get('items',[]))}卡 profile_size={r.get('data',{}).get('profile_size')}")

print("\n[DONE] 压测完成。数据结论见 docs/影视荐-CPU压测与性能优化-2026-12-05.md")
