# -*- coding: utf-8 -*-
"""第 4 步 · 影人倒排表（ppl_v1）+ ppl_index（person_id → ppl 分片键）。

按 work_type × lang 分片；persons[id] = {"actor":[...], "director":[...]}；
每条作品带 tmdb_id / work_type / genre_ids / lang / year，按 year 降序；
剧集 credits 缺失 → 分片顶层 cast_missing_ids；>20 MiB 自动分片 + manifest。
用法：python build_ppl_tables.py
"""
import collections
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import precompute_common as P
import precompute_credits as C

LIMIT = 20 * 1024 * 1024
TABLES = os.path.join(P.OUT, "tables")


def dump_table(key, obj, sort_keys, schema):
    path = os.path.join(TABLES, key + ".json")
    raw = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    if len(raw.encode("utf-8")) <= LIMIT:
        P.atomic_json(path, obj)
        return [key], os.path.getsize(path), 1
    shards = []
    n, i, part = len(sort_keys), 0, 0
    while i < n:
        size, j = 0, i
        while j < n:
            k = sort_keys[j]
            est = len(json.dumps(obj["persons"][k], ensure_ascii=False, separators=(",", ":")).encode("utf-8")) + len(k) + 8
            if j > i and size + est > LIMIT - 4096:
                break
            size += est
            j += 1
        sk = "%s__p%d" % (key, part)
        sub = dict(obj)
        sub["key"] = sk
        sub["persons"] = {k: obj["persons"][k] for k in sort_keys[i:j]}
        sub["count"] = len(sub["persons"])
        P.atomic_json(os.path.join(TABLES, sk + ".json"), sub)
        shards.append(sk)
        i = j
        part += 1
    manifest = {"schema": schema + "_manifest_v1", "key": key, "work_type": obj.get("work_type"),
                "lang": obj.get("lang"), "generated_at": obj.get("generated_at"),
                "count": obj.get("count"), "shards": shards}
    P.atomic_json(path, manifest)
    return shards, os.path.getsize(path), len(shards)


def main():
    os.makedirs(TABLES, exist_ok=True)
    cat = P.jload(os.path.join(P.OUT, "catalog.json"), {}) or {}
    items = cat.get("items", [])
    mc = C.load_movie_credits()
    tc = C.load_tv_credits()
    buckets = collections.defaultdict(list)
    for x in items:
        buckets[(x["channel"], x["lang"])].append(x)
    gen_at = P.now_iso()
    summary = []
    index = collections.defaultdict(set)
    for (ch, lang), arr in sorted(buckets.items(), key=lambda kv: (kv[0][0], kv[0][1])):
        persons = collections.defaultdict(lambda: {"actor": [], "director": []})
        missing = []
        for x in arr:
            tid = int(x["tid"])
            if x["origin"] == "movie":
                c = mc.get(str(tid)) or {}
                cast, dirs = c.get("cast") or [], c.get("directors") or []
                is_missing = not cast and not dirs
            else:
                c = tc.get(tid)
                if c is None or c.get("cast_missing"):
                    missing.append(tid)
                    continue
                cast, dirs = c.get("cast") or [], c.get("directors") or []
                is_missing = not cast and not dirs
            if is_missing:
                continue
            base = {"tmdb_id": tid, "work_type": ch, "genre_ids": x["genre_ids"],
                    "lang": lang, "year": int(x.get("year") or 0)}
            if ch == "anime":
                base["origin"] = x["origin"]
            for pid in cast:
                persons[str(int(pid))]["actor"].append(base)
            for pid in dirs:
                persons[str(int(pid))]["director"].append(base)
        # 去重 + 按 year 降序
        for pid, d in persons.items():
            for role in ("actor", "director"):
                seen, out = set(), []
                for e in sorted(d[role], key=lambda e: (-e["year"], e["tmdb_id"])):
                    k = (e["tmdb_id"], e.get("origin", ""))
                    if k in seen:
                        continue
                    seen.add(k)
                    out.append(e)
                d[role] = out
        key = "ppl_%s_%s" % (ch, lang)
        obj = {"schema": "ppl_v1", "key": key, "work_type": ch, "lang": lang,
               "generated_at": gen_at, "count": len(persons),
               "persons": dict(persons), "cast_missing_ids": sorted(missing)}
        pkeys = sorted(persons.keys(), key=lambda s: int(s))
        shards, mbytes, nsh = dump_table(key, obj, pkeys, "ppl")
        for pid in pkeys:
            index[pid].add(key)
        summary.append({"key": key, "works": len(arr), "persons": len(persons),
                        "cast_missing": len(missing), "shards": nsh,
                        "manifest_bytes": mbytes})
        print("  %-18s works=%-6d persons=%-6d miss=%-4d shards=%d %d B" %
              (key, len(arr), len(persons), len(missing), nsh, mbytes), flush=True)
    # ppl_index
    idx_obj = {"schema": "ppl_index_v1", "generated_at": gen_at,
               "count": len(index), "persons": {pid: sorted(v) for pid, v in sorted(index.items(), key=lambda kv: int(kv[0]))}}
    idx_p = os.path.join(TABLES, "ppl_index.json")
    P.atomic_json(idx_p, idx_obj)
    idx_bytes = os.path.getsize(idx_p)
    if idx_bytes > LIMIT:
        # 超限则二分片 + manifest
        shards = []
        keys = sorted(idx_obj["persons"].keys(), key=lambda s: int(s))
        n, i, part = len(keys), 0, 0
        while i < n:
            size, j = 0, i
            while j < n:
                k = keys[j]
                est = len(json.dumps(idx_obj["persons"][k]).encode("utf-8")) + len(k) + 6
                if j > i and size + est > LIMIT - 4096:
                    break
                size += est
                j += 1
            sk = "ppl_index__p%d" % part
            sub = {"schema": "ppl_index_v1", "key": sk,
                   "persons": {k: idx_obj["persons"][k] for k in keys[i:j]}}
            P.atomic_json(os.path.join(TABLES, sk + ".json"), sub)
            shards.append(sk)
            i, part = j, part + 1
        P.atomic_json(idx_p, {"schema": "ppl_index_manifest_v1", "generated_at": gen_at,
                              "count": len(keys), "shards": shards})
    P.atomic_json(os.path.join(P.OUT, "ppl_build_summary.json"),
                  {"schema": "ppl_build_summary_v1", "updated_at": P.now_iso(),
                   "buckets": summary, "ppl_index_bytes": idx_bytes, "ppl_index_persons": len(index)})
    print("PPL_BUILD_DONE buckets=%d persons=%d index_bytes=%d" % (len(summary), len(index), idx_bytes))


if __name__ == "__main__":
    main()
