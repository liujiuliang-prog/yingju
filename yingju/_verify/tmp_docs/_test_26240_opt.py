# -*- coding: utf-8 -*-
"""2.62-40c 自测：works_tv_opt 预计算选项与全量 works_tv 计算逐项等价，且不读全量快照。"""
import asyncio, json, os, sys, types

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))))
DATA = os.environ.get("YJ_DATA_ROOT") or ROOT
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))
wk = types.ModuleType("workers")
wk.Response = object
wk.WorkerEntrypoint = object
wk.fetch = None
sys.modules["workers"] = wk
import worker_entry as W

class _Resp:
    def __init__(self, data, status=200):
        self._data = data; self.status = status
    async def json(self): return self._data
W.J = lambda data, status=200: _Resp(data, status)

SNAP = os.path.join(DATA, "yingju-demo", "cloud", "snapshot")
OPT = json.load(open(os.path.join(DATA, "yingju-m1", "data", "precompute", "works_tv_opt.json"), encoding="utf-8"))

class KV:
    def __init__(self, with_opt=True):
        self.with_opt = with_opt; self.gets = []
    async def get(self, name, typ=None):
        self.gets.append(name)
        if name == "works_tv_opt":
            return json.dumps(OPT, ensure_ascii=False) if self.with_opt else None
        if name == "works_tv":
            return open(os.path.join(SNAP, "works_tv_full.json"), encoding="utf-8").read()
        return None

def full_options(channel):
    """直接按原 works_options 算法从全量快照算一遍。"""
    d = json.load(open(os.path.join(SNAP, "works_tv_full.json"), encoding="utf-8"))
    meta = d.get("meta") or {}
    items = [m for m in d["items"] if m.get("type") == channel]
    expose = (meta.get("genres") or {}).get(channel) or sorted(W.WORK_GENRE_WHITELIST.get(channel, set()))
    names = meta.get("genre_names") or {}
    cnames = meta.get("countries") or {}
    used = sorted({c for m in items for c in (m.get("countries") or [])})
    decades = sorted({(m.get("year") or 0) // 10 * 10 for m in items if m.get("year")})
    continents = meta.get("continents") or {}
    featured = meta.get("featured_countries") or []
    used_set = set(used); groups = []
    if featured:
        groups.append({"name": "热门", "countries": [
            {"code": c, "name": cnames.get(c, c)} for c in featured if c in used_set]})
    for cname, codes in continents.items():
        cs = [{"code": c, "name": cnames.get(c, c)} for c in codes if c in used_set]
        if cs: groups.append({"name": cname, "countries": cs})
    if not groups:
        groups = [{"name": "全部", "countries": [{"code": c, "name": cnames.get(c, c)} for c in used]}]
    return {"genres": [{"id": int(g), "name": names.get(str(g), str(g))} for g in expose],
            "countries": [{"code": c, "name": cnames.get(c, c)} for c in used],
            "country_groups": groups, "decades": decades,
            "score_min": 6, "score_max": 10, "score_step": 0.5,
            "total": len(items), "rules": (meta.get("rules") or {}).get(channel, {})}

async def main():
    ok = True
    for ch in ("series", "anime", "variety", "movie"):
        W.CACHE.clear(); kv = KV(True)
        env = type("E", (), {"KV": kv})()
        r = await W.works_options(env, ch)
        got = await r.json()
        exp = full_options(ch)
        same = got == exp
        ok &= same and "works_tv" not in kv.gets
        print("%s opt_path=%s equal=%s total=%s" % (ch, kv.gets, same, got["total"]))
    W.CACHE.clear(); kv = KV(False)
    env = type("E", (), {"KV": kv})()
    r = await W.works_options(env, "series")
    got = await r.json()
    ok &= got == full_options("series") and "works_tv" in kv.gets
    print("fallback_no_opt equal=%s reads_works_tv=%s" % (got == full_options("series"), "works_tv" in kv.gets))
    print("RESULT", "ALL_PASS" if ok else "FAIL")
    return 0 if ok else 1

sys.exit(asyncio.run(main()))
