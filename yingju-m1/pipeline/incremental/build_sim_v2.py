# -*- coding: utf-8 -*-
"""第 4 步 · v2 相似表最终产物构建（读 recall_v2 的 raw_sim + glm_v2 重排；score=100×raw_sim，顺序=GLM 重排，可非单调）。

汇总：catalog + recall（确定性 Top30）+ glm（可选，精排 Top10，未完成子库回退 recall Top10）
      + credits（person_ids：电影 raw credits / 剧集 aggregate_credits）
按 sim_{work_type}_{lang} 输出到 precompute/tables/；>20 MiB 自动二分片 + manifest。

字段口径：
  - genre_ids 原生 ID；lang=分片桶；work_type 四频道不跨界；score=0-100 两位小数（按位置单调绑定召回相似度）。
  - 排除自身 / 同 collection / 同归一化片名 stem；CN 合规隐藏名单已在 catalog 剔除。
  - anime 频道电影/剧集 TMDB id 空间有重叠：items key 电影动画=正 id，剧集动画=负 id（与端上 tv 约定一致），
    候选内附 origin 字段区分。
用法：python build_sim_tables.py [--recall-tag recall] [--bucket movie/en]
"""
import argparse
import collections
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import precompute_common as P
import precompute_credits as C

LIMIT = 20 * 1024 * 1024
TABLES = os.path.join(P.OUT, "tables")


def table_key(ch, lang):
    return "sim_%s_%s" % (ch, lang)


def source_key(x):
    if x["channel"] == "anime" and x["origin"] == "tv":
        return str(-int(x["tid"]))
    return str(int(x["tid"]))


def tv_meta():
    m = {}
    tv = P.jload(os.path.join(P.SNAP, "works_tv.json"), {}) or {}
    for x in tv.get("items", []):
        langs = x.get("langs") or []
        m[int(x["id"])] = {"langs": langs, "original_language": (langs[0] if langs else "")}
    sup = P.jload(os.path.join(P.TV_SUPP, "works_tv_supp.json"), {}) or {}
    for x in sup.get("items", []):
        m[int(x["id"])] = {"langs": x.get("langs") or [], "original_language": x.get("original_language") or ""}
    return m


def persons_of(x, mc, tc):
    tid = int(x["tid"])
    if x["origin"] == "movie":
        c = mc.get(str(tid)) or {}
        return list(dict.fromkeys((c.get("cast") or []) + (c.get("directors") or [])))
    c = tc.get(tid) or {}
    return list(dict.fromkeys((c.get("cast") or []) + (c.get("directors") or [])))


def dump_table(key, obj, sources_sorted):
    path = os.path.join(TABLES, key + ".json")
    raw = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    if len(raw.encode("utf-8")) <= LIMIT:
        P.atomic_json(path, obj)
        return [key], os.path.getsize(path), 1
    shards = []
    n = len(sources_sorted)
    i = 0
    part = 0
    while i < n:
        size = 0
        j = i
        while j < n:
            k = sources_sorted[j]
            est = len(json.dumps(obj["items"][k], ensure_ascii=False, separators=(",", ":")).encode("utf-8")) + len(k) + 8
            if j > i and size + est > LIMIT - 4096:
                break
            size += est
            j += 1
        sk = "%s__p%d" % (key, part)
        sub = dict(obj)
        sub["key"] = sk
        sub["items"] = {k: obj["items"][k] for k in sources_sorted[i:j]}
        sub["count"] = len(sub["items"])
        P.atomic_json(os.path.join(TABLES, sk + ".json"), sub)
        shards.append(sk)
        i = j
        part += 1
    manifest = {"schema": "sim_manifest_v1", "key": key, "work_type": obj["work_type"], "lang": obj["lang"],
                "generated_at": obj["generated_at"], "count": obj["count"], "shards": shards}
    P.atomic_json(path, manifest)
    return shards, os.path.getsize(path), len(shards)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--recall-tag", default="recall_v2")
    ap.add_argument("--bucket", default="")
    ap.add_argument("--skip-credits", action="store_true")
    args = ap.parse_args()
    os.makedirs(TABLES, exist_ok=True)
    cat = P.jload(os.path.join(P.OUT, "catalog.json"), {}) or {}
    items = cat.get("items", [])
    idx = {x["key"]: x for x in items}
    mc = {} if args.skip_credits else C.load_movie_credits()
    tc = {} if args.skip_credits else C.load_tv_credits()
    tvm = tv_meta()
    buckets = collections.defaultdict(list)
    for x in items:
        buckets[(x["channel"], x["lang"])].append(x)
    todo = sorted(buckets.items(), key=lambda kv: len(kv[1]))
    if args.bucket:
        ch, lang = args.bucket.split("/")
        todo = [((ch, lang), buckets[(ch, lang)])]
    gen_at = P.now_iso()
    summary = []
    for (ch, lang), arr in todo:
        tag = "%s_%s" % (ch, lang)
        rp = os.path.join(P.OUT, "%s_%s.jsonl" % (args.recall_tag, tag))
        if not os.path.isfile(rp):
            print("MISSING recall", tag, flush=True)
            continue
        recall = {}
        for d in P.iter_jsonl(rp):
            recall[d["key"]] = d.get("cands") or []
        glm_p = os.path.join(P.OUT, "glm_v2_%s.jsonl" % tag)
        glm = {}
        for d in P.iter_jsonl(glm_p):
            if d.get("top"):
                glm[d["key"]] = d["top"]
        out_items = {}
        n_glm = n_fb = 0
        for src in arr:
            sk = source_key(src)
            cands = recall.get(src["key"]) or []
            simmap = {k: s for k, s in cands}
            top = glm.get(src["key"])
            if top:
                top = [k for k in top if k in idx and k != src["key"]]
                n_glm += 1
            else:
                top = [k for k, _ in cands[:10]]
                n_fb += 1
            top = top[:10]
            if top and top[0] not in idx:
                top = [k for k in top if k in idx]
            if len(set(top)) != len(top):
                top = list(dict.fromkeys(top))
            entries = []
            for k in top:
                c = idx[k]
                raw_sim = round(float(simmap.get(k, 0.0)), 4)
                e = {
                    "tmdb_id": int(c["tid"]),
                    "work_type": c["channel"],
                    "genre_ids": c["genre_ids"],
                    "lang": c["lang"],
                    "langs": (mc.get(str(c["tid"])) or {}).get("langs", []) if c["origin"] == "movie"
                             else (tvm.get(int(c["tid"])) or {}).get("langs", []),
                    "original_language": (mc.get(str(c["tid"])) or {}).get("original_language", "") if c["origin"] == "movie"
                                         else (tvm.get(int(c["tid"])) or {}).get("original_language", ""),
                    "raw_sim": raw_sim,
                    "score": round(100.0 * raw_sim, 2),
                    "person_ids": persons_of(c, mc, tc),
                }
                if ch == "anime":
                    e["origin"] = c["origin"]
                entries.append(e)
            out_items[sk] = entries
        key = table_key(ch, lang)
        obj = {"schema": "sim_v1", "formula": "v2", "key": key, "work_type": ch, "lang": lang,
               "generated_at": gen_at, "count": len(out_items), "items": out_items}
        # 自检
        src_meta = {source_key(x): x for x in arr}
        if ch == "anime":
            bad_self = sum(1 for sk, es in out_items.items() for e in es
                           if e["tmdb_id"] == src_meta[sk]["tid"] and e.get("origin") == src_meta[sk]["origin"])
        else:
            bad_self = sum(1 for sk, es in out_items.items() for e in es if str(e["tmdb_id"]) == sk)
        bad_ch = sum(1 for es in out_items.values() for e in es if e["work_type"] != ch)
        bad_lang = sum(1 for es in out_items.values() for e in es if e["lang"] != lang)
        bad_dup = sum(1 for es in out_items.values() if len({(e["tmdb_id"], e.get("origin")) for e in es}) != len(es))
        bad_score = sum(1 for es in out_items.values() for e in es if not (0.0 <= e["raw_sim"] <= 1.0 and abs(e["score"] - round(100.0 * e["raw_sim"], 2)) < 1e-6))
        assert bad_self == bad_ch == bad_lang == bad_dup == bad_score == 0, (key, bad_self, bad_ch, bad_lang, bad_dup, bad_score)
        src_keys = sorted(out_items.keys(), key=lambda x: (int(x), x))
        shards, mbytes, nsh = dump_table(key, obj, src_keys)
        rec = {"key": key, "bucket": "%s/%s" % (ch, lang), "sources": len(out_items),
               "glm_refined": n_glm, "recall_fallback": n_fb, "shards": nsh,
               "manifest_bytes": mbytes, "check": "pass"}
        summary.append(rec)
        print("  %-18s n=%-6d glm=%-6d fb=%-6d shards=%d %d B" %
              (key, len(out_items), n_glm, n_fb, nsh, mbytes), flush=True)
    P.atomic_json(os.path.join(P.OUT, "sim_v2_build_summary.json"),
                  {"schema": "sim_v2_build_summary_v1", "updated_at": P.now_iso(),
                   "recall_tag": args.recall_tag, "buckets": summary,
                   "total_sources": sum(r["sources"] for r in summary),
                   "glm_refined": sum(r["glm_refined"] for r in summary)})
    print("SIM_BUILD_DONE buckets=%d sources=%d glm=%d" %
          (len(summary), sum(r["sources"] for r in summary), sum(r["glm_refined"] for r in summary)))


if __name__ == "__main__":
    main()
