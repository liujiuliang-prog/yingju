# -*- coding: utf-8 -*-
"""2.62-39c：从 light.json 派生电影搜索专用「标题索引 + 按 id 分片详情」KV 键。

light_idx: {"v":1,"fields":["tmdb_id","ncn","norg","score","vote_count"],"rows":[...]}
light_card_{h}: {"v":1,"fields":SLIM_FIELDS,"rows":[[...],...]}, h=tmdb_id%32
避免 scope=all 同时常驻 light_slim(~27MB) 与其它端点大快照触发 1102。
"""
import json
import os

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
DATA_ROOT = os.environ.get("YJ_DATA_ROOT") or ROOT
FIELDS = ["tmdb_id", "title_cn", "title_orig", "year", "domain", "vote_avg", "vote_count",
          "douban_score", "poster_path", "_gs", "runtime", "region", "countries",
          "lang_tags", "_score", "_n_cn", "_n_orig"]
N = 32
IDX_FIELDS = ["tmdb_id", "ncn", "norg", "score", "vote_count"]

src = os.path.join(DATA_ROOT, "yingju-demo", "cloud", "snapshot", "light.json")
d = json.load(open(src, encoding="utf-8"))
out_dir = os.path.join(DATA_ROOT, "yingju-m1", "data", "precompute", "light_sx")
os.makedirs(out_dir, exist_ok=True)
idx_rows, shards = [], [[] for _ in range(N)]
for m in d["items"]:
    tid = int(m.get("tmdb_id") or 0)
    shards[tid % N].append([m.get(k) for k in FIELDS])
    idx_rows.append([tid, m.get("_n_cn") or "", m.get("_n_orig") or "",
                     m.get("_score") or 0, m.get("vote_count") or 0])

files = []
def dump(name, obj):
    blob = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    open(os.path.join(out_dir, name + ".json"), "wb").write(blob)
    files.append((name, len(blob)))

dump("light_idx", {"v": 1, "fields": IDX_FIELDS, "rows": idx_rows})
for h in range(N):
    dump("light_card_%d" % h, {"v": 1, "fields": FIELDS, "rows": shards[h]})
print("TOTAL", len(idx_rows), "FILES", len(files), "MB", round(sum(s for _, s in files) / 1048576, 2))
print("IDX_MB", round(files[0][1] / 1048576, 2), "CARD_MAX_MB", round(max(s for n, s in files if "card" in n) / 1048576, 2))
