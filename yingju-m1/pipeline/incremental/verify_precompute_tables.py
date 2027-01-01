# -*- coding: utf-8 -*-
"""预计算三表 + catalog 交付前独立复核（只读，不改产物）。

用法：python verify_precompute_tables.py
产出：yingju-m1/data/precompute/verify_precompute_report.json
"""
import collections
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import precompute_common as P

TAB = os.path.join(P.OUT, "tables")
CHANNELS = ["movie", "series", "variety", "anime"]
LANGS = ["hans", "hant", "yue", "ja", "ko", "hi", "th", "en", "es", "fr", "de", "it", "ru", "other"]
REGIONS = ["cn", "hk", "tw", "jp", "kr", "us", "eu", "latam", "sea", "in", "other"]
UI_LANGS = ["zh", "zh-Hant", "zh-HK", "ja", "ko", "en"]
MAX_BYTES = 20 * 1024 * 1024


def jload(p):
    if not os.path.isfile(p):
        return None
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def load_full(base_key, field):
    """读取单表（含 manifest 分片合并）。返回 (body, shard_keys, err)"""
    d = jload(os.path.join(TAB, base_key + ".json"))
    if d is None:
        return None, [], "missing file %s.json" % base_key
    if str(d.get("schema", "")).endswith("_manifest_v1"):
        merged = dict(d)
        merged["_merged_from_manifest"] = True
        merged[field] = {}
        shards = d.get("shards") or []
        for sk in shards:
            sd = jload(os.path.join(TAB, sk + ".json"))
            if sd is None:
                return None, shards, "missing shard %s.json" % sk
            merged[field].update(sd.get(field) or {})
        return merged, shards, None
    return d, [], None


def src_key(x):
    if x["channel"] == "anime" and x["origin"] == "tv":
        return str(-int(x["tid"]))
    return str(int(x["tid"]))


def main():
    issues = []
    stats = {}

    def bad(msg):
        issues.append(msg)

    # ---------- catalog ----------
    cat = jload(os.path.join(P.OUT, "catalog.json"))
    items = cat.get("items", [])
    idx = {x["key"]: x for x in items}
    by_bucket = collections.defaultdict(list)
    for x in items:
        by_bucket["%s/%s" % (x["channel"], x["lang"])].append(x)
    c1 = {"count_eq": cat.get("count") == len(items), "n": len(items), "buckets": len(by_bucket)}
    if not c1["count_eq"]:
        bad("catalog count field mismatch")
    if len(idx) != len(items):
        bad("catalog duplicate key")
    if any(int(x["tid"]) == 551653 for x in items):
        bad("catalog contains compliance id 551653")
    fut = [x["key"] for x in items if int(x.get("year") or 0) > 2026]
    if fut:
        bad("catalog has future year: %d (e.g. %s)" % (len(fut), fut[:3]))
    lowvc = [x["key"] for x in items if int(x.get("vote_count") or 0) < 5]
    if lowvc:
        bad("catalog has vote_count<5: %d" % len(lowvc))
    no_genre = [x["key"] for x in items if not x.get("genre_ids")]
    if no_genre:
        bad("catalog has empty genre_ids: %d" % len(no_genre))
    iso_bad = []
    for x in items:
        g = set(x.get("genre_ids") or [])
        ch = x["channel"]
        if ch in ("movie", "series") and 16 in g:
            iso_bad.append(x["key"])
        elif ch == "anime" and 16 not in g:
            iso_bad.append(x["key"])
        elif ch == "variety" and 16 in g:
            iso_bad.append(x["key"])
    if iso_bad:
        bad("catalog channel-genre isolation broken: %d (e.g. %s)" % (len(iso_bad), iso_bad[:3]))
    c1["channel_counts"] = dict(collections.Counter(x["channel"] for x in items))
    c1["variety_without_10764_10767"] = sum(
        1 for x in items if x["channel"] == "variety" and not (set(x.get("genre_ids") or []) & {10764, 10767}))
    stats["catalog"] = c1

    # ---------- sim ----------
    sim_bad = 0
    sim_check = {"buckets": 0, "sources": 0, "entries": 0, "short_lists": 0, "max_list": 0, "shards": 0}
    for bkey, arr in sorted(by_bucket.items()):
        ch, lang = bkey.split("/")
        tk = "sim_%s_%s" % (ch, lang)
        body, shards, err = load_full(tk, "items")
        if err:
            bad("sim %s: %s" % (tk, err))
            continue
        sim_check["buckets"] += 1
        sim_check["shards"] += max(0, len(shards) - 1) if shards else 0
        if not body.get("_merged_from_manifest") and body.get("schema") != "sim_v1":
            bad("sim %s schema mismatch: %s" % (tk, body.get("schema")))
        if body.get("work_type") != ch or body.get("lang") != lang:
            bad("sim %s header mismatch: %s/%s/%s" % (tk, body.get("schema"), body.get("work_type"), body.get("lang")))
        t_items = body.get("items") or {}
        if body.get("count") != len(t_items):
            bad("sim %s count %s != items %d" % (tk, body.get("count"), len(t_items)))
        bmap = {src_key(x): x for x in arr}
        if set(t_items.keys()) != set(bmap.keys()):
            miss = len(set(bmap.keys()) - set(t_items.keys()))
            extra = len(set(t_items.keys()) - set(bmap.keys()))
            bad("sim %s key set mismatch missing=%d extra=%d" % (tk, miss, extra))
        cand_by_pair = {(int(x["tid"]), x["origin"]): x for x in arr}
        for k, lst in t_items.items():
            src = bmap.get(k)
            if src is None or not isinstance(lst, list):
                bad("sim %s bad list for %s" % (tk, k))
                continue
            sim_check["entries"] += len(lst)
            sim_check["max_list"] = max(sim_check["max_list"], len(lst))
            if len(lst) > 10:
                bad("sim %s %s len=%d >10" % (tk, k, len(lst)))
            if len(lst) < min(10, max(0, len(arr) - 1)):
                sim_check["short_lists"] += 1
            seen = set()
            for e in lst:
                tid = e.get("tmdb_id")
                if not isinstance(tid, int) or isinstance(tid, bool):
                    bad("sim %s %s non-int tmdb_id %r" % (tk, k, tid))
                    continue
                org = e.get("origin") or ("movie" if ch == "movie" else "tv")
                pair = (tid, org if ch == "anime" else ("movie" if ch == "movie" else "tv"))
                if pair in seen:
                    bad("sim %s %s duplicate candidate %s" % (tk, k, pair))
                seen.add(pair)
                if pair == (int(src["tid"]), src["origin"]) or (tid == int(src["tid"]) and ch != "anime"):
                    bad("sim %s %s self reference" % (tk, k))
                c = cand_by_pair.get(pair)
                if c is None:
                    bad("sim %s %s candidate %s not in same bucket" % (tk, k, pair))
                else:
                    if src.get("collection") and c.get("collection") and src["collection"] == c["collection"]:
                        bad("sim %s %s same collection %s" % (tk, k, src["collection"]))
                    if src.get("stem") and c.get("stem") and src["stem"] == c["stem"]:
                        bad("sim %s %s same stem %s" % (tk, k, src["stem"]))
                if e.get("work_type") != ch or e.get("lang") != lang:
                    bad("sim %s %s candidate work_type/lang mismatch" % (tk, k))
                if not e.get("genre_ids") or not all(isinstance(g, int) for g in e["genre_ids"]):
                    bad("sim %s %s empty/bad genre_ids" % (tk, k))
                sc = e.get("score")
                if not isinstance(sc, (int, float)) or not (0 <= sc <= 100):
                    bad("sim %s %s bad score %r" % (tk, k, sc))
                if "raw_sim" in e:
                    rs = e.get("raw_sim")
                    if not isinstance(rs, (int, float)) or not (0.0 <= rs <= 1.0):
                        bad("sim %s %s bad raw_sim %r" % (tk, k, rs))
                    elif abs(float(sc) - round(100.0 * float(rs), 2)) > 0.011:
                        bad("sim %s %s score/raw_sim mismatch %r %r" % (tk, k, sc, rs))
                if not isinstance(e.get("person_ids"), list):
                    bad("sim %s %s person_ids not list" % (tk, k))
            sim_check["sources"] += 1
    stats["sim"] = sim_check

    # ---------- ppl ----------
    ppl_check = {"buckets": 0, "persons": 0, "works": 0, "shards": 0}
    all_persons = collections.defaultdict(set)
    for bkey, arr in sorted(by_bucket.items()):
        ch, lang = bkey.split("/")
        tk = "ppl_%s_%s" % (ch, lang)
        body, shards, err = load_full(tk, "persons")
        if err:
            bad("ppl %s: %s" % (tk, err))
            continue
        ppl_check["buckets"] += 1
        ppl_check["shards"] += max(0, len(shards) - 1) if shards else 0
        if body.get("schema") != "ppl_v1" or body.get("work_type") != ch or body.get("lang") != lang:
            bad("ppl %s header mismatch" % tk)
        persons = body.get("persons") or {}
        if body.get("count") != len(persons):
            bad("ppl %s count %s != persons %d" % (tk, body.get("count"), len(persons)))
        bmap = {src_key(x): x for x in arr}
        for pid, rec in persons.items():
            if not pid.isdigit():
                bad("ppl %s person id not numeric: %r" % (tk, pid))
            all_persons[pid].add(tk)
            ppl_check["persons"] += 1
            for role in ("actor", "director"):
                for w in rec.get(role) or []:
                    ppl_check["works"] += 1
                    tid, org = w.get("tmdb_id"), w.get("origin") or ("movie" if ch == "movie" else "tv")
                    kk = ("-" + str(tid)) if (ch == "anime" and org == "tv") else str(tid)
                    if kk not in bmap:
                        bad("ppl %s %s work %s not in bucket" % (tk, pid, kk))
                    if w.get("work_type") != ch or w.get("lang") != lang:
                        bad("ppl %s %s work work_type/lang mismatch" % (tk, pid))
                    if not w.get("genre_ids"):
                        bad("ppl %s %s work empty genre_ids" % (tk, pid))
                    if not isinstance(w.get("year"), int):
                        bad("ppl %s %s work year not int: %r" % (tk, pid, w.get("year")))
    # ppl_index
    pidx, _, err = load_full("ppl_index", "persons")
    if err:
        bad("ppl_index: " + err)
    else:
        ip = pidx.get("persons") or {}
        ppl_check["index_persons"] = len(ip)
        if pidx.get("count") != len(ip):
            bad("ppl_index count mismatch")
        if set(ip.keys()) != set(all_persons.keys()):
            bad("ppl_index person set mismatch: index=%d tables=%d" % (len(ip), len(all_persons)))
        for pid, keys in ip.items():
            if set(keys) != all_persons.get(pid, set()):
                bad("ppl_index bucket map mismatch for %s" % pid)
                break
    stats["ppl"] = ppl_check

    # ---------- trend ----------
    tr_check = {"regions": 0, "cells": 0, "hot": 0, "chart": 0, "bytes": 0, "empty_cells": 0}
    cat_lookup = collections.defaultdict(set)
    for x in items:
        cat_lookup[(x["channel"], int(x["tid"]))].add(x["origin"])
    for reg in REGIONS:
        fp = os.path.join(TAB, "trend_%s.json" % reg)
        d = jload(fp)
        if d is None:
            bad("trend missing region %s" % reg)
            continue
        tr_check["regions"] += 1
        tr_check["bytes"] += os.path.getsize(fp)
        if d.get("schema") != "trend_v1" or d.get("region") != reg:
            bad("trend %s header mismatch" % reg)
        langs = d.get("langs") or {}
        if sorted(langs.keys()) != sorted(UI_LANGS):
            bad("trend %s ui langs mismatch %s" % (reg, sorted(langs.keys())))
        for ul, chs in langs.items():
            if sorted(chs.keys()) != sorted(CHANNELS):
                bad("trend %s/%s channels mismatch" % (reg, ul))
            for ch, col in chs.items():
                for kind in ("hot", "chart"):
                    lst = col.get(kind) or []
                    tr_check["cells"] += 1
                    tr_check[kind] += len(lst)
                    if not lst:
                        tr_check["empty_cells"] += 1
                    seen = set()
                    for i, it in enumerate(lst):
                        req = ["tmdb_id", "work_type", "genre_ids", "lang", "title", "title_orig",
                               "poster", "rank", "score", "source", "fetched_at", "window_bucket"]
                        missf = [f for f in req if f not in it]
                        if missf:
                            bad("trend %s/%s/%s/%s item missing %s" % (reg, ul, ch, kind, missf))
                            continue
                        tid = it["tmdb_id"]
                        if it["work_type"] != ch:
                            bad("trend %s/%s/%s/%s work_type mismatch" % (reg, ul, ch, kind))
                        if tid in seen:
                            bad("trend %s/%s/%s/%s dup %s" % (reg, ul, ch, kind, tid))
                        seen.add(tid)
                        if it["rank"] != i + 1:
                            bad("trend %s/%s/%s/%s rank broken at %d" % (reg, ul, ch, kind, i))
                        if not it["genre_ids"] or not all(isinstance(g, int) for g in it["genre_ids"]):
                            bad("trend %s/%s/%s/%s bad genre_ids" % (reg, ul, ch, kind))
                        if (ch, int(tid)) not in cat_lookup:
                            bad("trend %s/%s/%s/%s %s not in catalog" % (reg, ul, ch, kind, tid))
                        if int(tid) == 551653:
                            bad("trend contains compliance id 551653")
                        wb = it["window_bucket"]
                        if kind == "hot" and not str(wb).startswith("day:"):
                            bad("trend %s/%s/%s hot bad window_bucket %s" % (reg, ul, ch, wb))
                        if kind == "chart" and not (wb == "all" or str(wb).startswith("week:")):
                            bad("trend %s/%s/%s chart bad window_bucket %s" % (reg, ul, ch, wb))
                        if not isinstance(it["score"], (int, float)):
                            bad("trend %s/%s/%s score not numeric" % (reg, ul, ch))
    stats["trend"] = tr_check

    # ---------- size limits ----------
    sizes = []
    for fn in os.listdir(TAB):
        if fn.endswith(".json"):
            sizes.append((os.path.getsize(os.path.join(TAB, fn)), fn))
    sizes.sort(reverse=True)
    over = [x for x in sizes if x[0] > 25 * 1024 * 1024]
    if over:
        bad("table files >25MiB: %s" % over[:3])
    stats["size"] = {"files": len(sizes), "total_mb": round(sum(x[0] for x in sizes) / 1048576, 1),
                     "largest": [{"file": f, "mb": round(s / 1048576, 2)} for s, f in sizes[:5]],
                     "over_25mib": len(over)}

    report = {"schema": "verify_precompute_report_v1", "generated_at": P.now_iso(),
              "stats": stats, "n_issues": len(issues), "issues": issues[:200], "pass": not issues}
    P.atomic_json(os.path.join(P.OUT, "verify_precompute_report.json"), report)
    print(json.dumps({"pass": report["pass"], "n_issues": len(issues), "stats": stats}, ensure_ascii=False)[:1600])
    for x in issues[:20]:
        print(" ISSUE:", x)
    return 0 if not issues else 1


if __name__ == "__main__":
    sys.exit(main())
