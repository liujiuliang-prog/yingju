# -*- coding: utf-8 -*-
"""P0-2b：把 96MB 的 sim_* 相似桶切成可直接请求的小分片 simx_*。

线上 Worker 内存仅 128MB，直读 sim_series_en(14.7MB)/sim_movie_en__p0(20.9MB) 会 1102。
本脚本只产出查询所需的紧凑结构（丢弃 genre_ids/person_ids/langs 等大字段，每行按 score 降序
保留前 30 条，limit 上限 30）：
  simx_{work_type}_{lang}      -> {"v":1,"n":分片数}（几百字节的清单）
  simx_{work_type}_{lang}_{h}  -> {"v":1,"rows":{key: [[tmdb_id, score, raw_sim], ...]}}
请求按 abs(int(key)) % n 定位分片，只解析一个小 JSON。

用法：python _build_sim_slim.py [tables目录] [输出目录]
默认 tables=yingju-m1/data/precompute/tables，输出=yingju-m1/data/precompute/simx
"""
import glob
import json
import math
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
DATA = os.environ.get("YJ_DATA_ROOT") or ROOT
TABLES = sys.argv[1] if len(sys.argv) > 1 else os.path.join(DATA, "yingju-m1", "data", "precompute", "tables")
OUT = sys.argv[2] if len(sys.argv) > 2 else os.path.join(DATA, "yingju-m1", "data", "precompute", "simx")
TARGET_BYTES = 400 * 1024
TOP_N = 30


def _load_bucket(name):
    fp = os.path.join(TABLES, name + ".json")
    d = json.load(open(fp, encoding="utf-8"))
    if d.get("schema") == "sim_manifest_v1":
        items = {}
        for sk in (d.get("shards") or []):
            sd = json.load(open(os.path.join(TABLES, str(sk) + ".json"), encoding="utf-8"))
            items.update(sd.get("items") or {})
        return items
    return d.get("items") or {}


def build():
    os.makedirs(OUT, exist_ok=True)
    names = []
    for fp in glob.glob(os.path.join(TABLES, "sim_*.json")):
        base = os.path.basename(fp)[:-5]
        if "__p" in base:
            continue  # manifest 分片自行合并
        names.append(base)
    stats = []
    total_out = 0
    nkeys = 0
    for name in sorted(names):
        items = _load_bucket(name)
        rows = {}
        for k, v in items.items():
            r = []
            for nb in (v or []):
                if not isinstance(nb, dict):
                    continue
                r.append([int(nb.get("tmdb_id") or 0), nb.get("score"), nb.get("raw_sim")])
            if not r:
                continue
            r.sort(key=lambda x: (-(x[1] or 0), x[0]))
            rows[str(k)] = r[:TOP_N]
        # 先估算单分片大小
        probe = json.dumps(rows, ensure_ascii=False, separators=(",", ":"))
        n = max(1, min(32, int(math.ceil(len(probe) / float(TARGET_BYTES))))) if len(rows) > 200 else 1
        buckets = {}
        for k, r in rows.items():
            try:
                h = abs(int(k)) % n
            except ValueError:
                h = 0
            buckets.setdefault(h, {})[k] = r
        base = "simx_" + name[4:]
        meta_raw = json.dumps({"v": 1, "n": n, "bucket": name}, ensure_ascii=False, separators=(",", ":"))
        with open(os.path.join(OUT, base + ".json"), "w", encoding="utf-8") as f:
            f.write(meta_raw)
        total_out += len(meta_raw); nkeys += 1
        max_shard = 0
        for h in range(n):
            body = {"v": 1, "rows": buckets.get(h, {})}
            raw = json.dumps(body, ensure_ascii=False, separators=(",", ":"))
            max_shard = max(max_shard, len(raw))
            with open(os.path.join(OUT, "%s_%d.json" % (base, h)), "w", encoding="utf-8") as f:
                f.write(raw)
            total_out += len(raw); nkeys += 1
        stats.append((base, len(rows), n, max_shard))
        print("%-22s keys=%5d shards=%2d max_shard=%.2fMB  (src %.1fMB)" % (
            base, len(rows), n, max_shard / 1e6,
            os.path.getsize(os.path.join(TABLES, name + ".json")) / 1e6))
        del items, rows, probe, buckets
    print("TOTAL out=%.1fMB files=%d" % (total_out / 1e6, nkeys))


if __name__ == "__main__":
    build()
