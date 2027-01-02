# -*- coding: utf-8 -*-
"""2.62-39b：从全量 works_tv 派生搜索专用「标题索引 + 按 id 分片详情」KV 键。

works_tv_idx: {"v":1,"fields":["id","type","ncn","norg","vote_avg","popularity"],"rows":[...]}
works_tv_card_{h}: {"v":1,"fields":<20 core fields>,"rows":[[...],...]}, h=abs(id)%32
搜索时只读 ~1.8MB 索引 + 命中条目所属分片（每片 ~0.3MB），不再整份解析 9.65MB works_tv。
"""
import json
import os
import sys
import types

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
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

FIELDS = ["id", "type", "title_cn", "title_orig", "year", "first_air_date",
          "countries", "country_names", "langs", "lang_tags", "vote_avg", "vote_count",
          "popularity", "poster_path", "seasons", "episodes", "score_source",
          "ratings", "genre_ids", "genres_cn"]
N = 32
IDX_FIELDS = ["id", "type", "ncn", "norg", "vote_avg", "popularity"]

src = os.path.join(DATA_ROOT, "yingju-demo", "cloud", "snapshot", "works_tv.json")
d = json.load(open(src, encoding="utf-8"))
out_dir = os.path.join(DATA_ROOT, "yingju-m1", "data", "precompute", "works_tv_sx")
os.makedirs(out_dir, exist_ok=True)

idx_rows = []
shards = [[] for _ in range(N)]
for m in d["items"]:
    mid = int(m.get("id") or 0)
    row = [m.get(k) for k in FIELDS]
    shards[abs(mid) % N].append(row)
    idx_rows.append([mid, m.get("type"), W.norm(m.get("title_cn")),
                     W.norm(m.get("title_orig")), m.get("vote_avg"), m.get("popularity")])

files = []
def dump(name, obj):
    blob = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    path = os.path.join(out_dir, name + ".json")
    open(path, "wb").write(blob)
    files.append((name, len(blob)))

dump("works_tv_idx", {"v": 1, "fields": IDX_FIELDS, "rows": idx_rows})
for h in range(N):
    dump("works_tv_card_%d" % h, {"v": 1, "fields": FIELDS, "rows": shards[h]})
print("TOTAL", len(idx_rows), "FILES", len(files), "MB", round(sum(s for _, s in files) / 1048576, 2))
print("IDX_MB", round(files[0][1] / 1048576, 2), "CARD_MAX_MB", round(max(s for n, s in files if "card" in n) / 1048576, 2))
