# -*- coding: utf-8 -*-
"""从全量 works_tv 快照预计算 works_options 四频道结果，产出 1 个 ~5KB KV 键，避免冷启动解析 10MB 快照。"""
import json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))))
DATA = os.environ.get("YJ_DATA_ROOT") or ROOT
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))
import types
wk = types.ModuleType("workers")
wk.Response = object
wk.WorkerEntrypoint = object
wk.fetch = None
sys.modules["workers"] = wk
import worker_entry as W

SNAP = os.path.join(DATA, "yingju-demo", "cloud", "snapshot")
OUT = os.path.join(DATA, "yingju-m1", "data", "precompute", "works_tv_opt.json")
d = json.load(open(os.path.join(SNAP, "works_tv_full.json"), encoding="utf-8"))
meta = d.get("meta") or {}
items = d.get("items") or []
expose_all = meta.get("genres") or {}
names = meta.get("genre_names") or {}
cnames = meta.get("countries") or {}
continents = meta.get("continents") or {}
featured = meta.get("featured_countries") or []
rules = meta.get("rules") or {}

out = {}
for channel in ("series", "anime", "variety", "movie"):
    ch_items = [m for m in items if m.get("type") == channel]
    expose = expose_all.get(channel) or sorted(W.WORK_GENRE_WHITELIST.get(channel, set()))
    used = sorted({c for m in ch_items for c in (m.get("countries") or [])})
    decades = sorted({(m.get("year") or 0) // 10 * 10 for m in ch_items if m.get("year")})
    used_set = set(used)
    groups = []
    if featured:
        groups.append({"name": "热门", "countries": [
            {"code": c, "name": cnames.get(c, c)} for c in featured if c in used_set]})
    for cname, codes in continents.items():
        cs = [{"code": c, "name": cnames.get(c, c)} for c in codes if c in used_set]
        if cs:
            groups.append({"name": cname, "countries": cs})
    if not groups:
        groups = [{"name": "全部", "countries": [{"code": c, "name": cnames.get(c, c)} for c in used]}]
    out[channel] = {
        "genres": [{"id": int(g), "name": names.get(str(g), str(g))} for g in expose],
        "countries": [{"code": c, "name": cnames.get(c, c)} for c in used],
        "country_groups": groups,
        "decades": decades,
        "score_min": 6, "score_max": 10, "score_step": 0.5,
        "total": len(ch_items),
        "rules": rules.get(channel, {}),
    }

os.makedirs(os.path.dirname(OUT), exist_ok=True)
txt = json.dumps(out, ensure_ascii=False, separators=(",", ":"))
open(OUT, "w", encoding="utf-8", newline="\n").write(txt)
print("BUILT", OUT, len(txt.encode("utf-8")), "bytes",
      {k: (v["total"], len(v["genres"]), len(v["country_groups"])) for k, v in out.items()})
