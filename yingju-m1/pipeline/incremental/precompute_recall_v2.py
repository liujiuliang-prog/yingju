#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""第 4 步 · v2 相似度召回（liu 8222595916 + 8223167035 §四 口径）：
契约：
  S_g    = IDF 加权 Jaccard(genre_ids)
  S_sub  = IDF 加权 Jaccard(题材子类)  [推理破案 idf×0.6]
  S_exp  = Σ_d w_d·sim_d, sim_d = Σ df^-0.5(交集)/Σ df^-0.5(并集)（双方该维都有值才计）
  S_t    = 双方有子类 ? 0.55·S_sub+0.45·S_exp : S_exp
  S_t_cal= sqrt(S_t)
  双方有 tag: S_core=0.65·S_t_cal+0.35·S_g (S_t<0.15 → ×0.75)
  仅一方有 tag: S_core=0.70·S_g（S_t=0）
  都无: S_core=S_g
  S_ctx  = 0.45·年代邻近 + 0.35·评分邻近 + 0.20·同区
  S_final= 0.82·S_core + 0.18·S_ctx；|ΔWR|≥1.5 → ×0.85
  raw_sim = S_final；score = round(100·raw_sim, 2)
硬约束：同桶（channel×lang）、排除自身/同 collection/同 stem。
输出：precompute/recall_v2_{channel}_{lang}.jsonl {"key","channel","lang","cands":[[key,raw_sim],...]} Top30
用法：python precompute_recall_v2.py [--topk 30] [--bucket movie/en] [--tag recall_v2]
"""
import argparse
import collections
import json
import math
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import precompute_common as P

ROOT = P.ROOT
CATALOG = os.path.join(P.OUT, "catalog.json")
EXPDIMS = ["基调", "情绪反应", "叙事", "深度", "节奏", "场面", "尺度"]
W_DIM = {"基调": 0.20, "情绪反应": 0.20, "叙事": 0.20, "深度": 0.15, "节奏": 0.10, "场面": 0.10, "尺度": 0.05}
SUB_BOOST = {"推理破案": 0.6}

REGION_COUNTRY = json.load(open(os.path.join(ROOT, "yingju-m1", "pipeline", "build_hot_search.py"), encoding="utf-8")) if False else None


def region_maps():
    """country → region（11 区）映射，口径同 build_hot_search.REGION_COUNTRY。"""
    src = open(os.path.join(ROOT, "yingju-m1", "pipeline", "build_hot_search.py"), encoding="utf-8").read()
    import re
    m = re.search(r"REGION_COUNTRY\s*=\s*\{(.*?)\}", src, re.S)
    d = {}
    for line in m.group(1).splitlines():
        mm = re.match(r'\s*"([a-z]+)"\s*:\s*"([^"]*)"', line)
        if mm:
            reg, cs = mm.group(1), mm.group(2)
            if cs:
                for c in cs.split(","):
                    d[c.strip().upper()] = reg
    return d


def load_light_region():
    lp = os.path.join(P.SNAP, "light.json")
    m = {}
    if os.path.isfile(lp):
        d = json.load(open(lp, encoding="utf-8"))
        for x in d.get("items", []):
            rid = x.get("tmdb_id") or x.get("id")
            if rid and x.get("region"):
                m[int(rid)] = x["region"]
    return m


def region_of(x, c2r, light_reg):
    if x["origin"] == "movie":
        r = light_reg.get(int(x["tid"]))
        if r:
            return r
    for c in (x.get("countries") or []):
        r = c2r.get(str(c).strip().upper())
        if r:
            return r
    return "other"


def build_global(items):
    N = len(items)
    gdf = collections.Counter()
    sdf = collections.Counter()
    edf = collections.Counter()
    for x in items:
        for g in set(x.get("genre_ids") or []):
            gdf[g] += 1
        for s in set(x.get("sub") or []):
            sdf[s] += 1
        for dim, vals in (x.get("exp") or {}).items():
            if dim not in W_DIM:
                continue
            for v in set(vals):
                edf[(dim, v)] += 1
    idf_g = {g: math.log(N / d) for g, d in gdf.items() if d > 0}
    idf_s = {s: math.log(N / d) * SUB_BOOST.get(s, 1.0) for s, d in sdf.items() if d > 0}
    wexp = {(dim, v): d ** (-0.5) for (dim, v), d in edf.items() if d > 0}
    # WR 分频道：C = 本频道 vote_avg 均值，m=30
    ch_items = collections.defaultdict(list)
    for x in items:
        ch_items[x["channel"]].append(x)
    wr = {}
    for ch, arr in ch_items.items():
        C = sum((x.get("vote_avg") or 0) for x in arr) / max(1, len(arr))
        for x in arr:
            v = float(x.get("vote_count") or 0)
            r = float(x.get("vote_avg") or 0)
            wr[x["key"]] = (v * r + 30.0 * C) / (v + 30.0)
    return N, idf_g, idf_s, wexp, wr


def bucket_matrices(items, idf_g, idf_s, wexp, wr):
    n = len(items)
    gv = sorted({g for x in items for g in (x.get("genre_ids") or [])})
    gidx = {g: i for i, g in enumerate(gv)}
    sv = sorted({s for x in items for s in (x.get("sub") or [])})
    sidx = {s: i for i, s in enumerate(sv)}
    # genre
    G = np.zeros((n, len(gv)), dtype=np.float32)
    for i, x in enumerate(items):
        for g in x.get("genre_ids") or []:
            G[i, gidx[g]] = 1.0
    gw = np.array([idf_g.get(g, 0.0) for g in gv], dtype=np.float32)
    GW = G * gw[None, :]
    sumG = GW.sum(1)
    # sub
    S = np.zeros((n, len(sv)), dtype=np.float32)
    for i, x in enumerate(items):
        for s in x.get("sub") or []:
            S[i, sidx[s]] = 1.0
    sw = np.array([idf_s.get(s, 0.0) for s in sv], dtype=np.float32)
    SW = S * sw[None, :]
    sumS = SW.sum(1)
    hasSub = S.sum(1) > 0
    # exp dims
    exp_parts = {}
    for dim in EXPDIMS:
        cv = sorted({v for x in items for v in ((x.get("exp") or {}).get(dim) or [])})
        cidx = {c: i for i, c in enumerate(cv)}
        B = np.zeros((n, len(cv)), dtype=np.float32)
        for i, x in enumerate(items):
            for v in ((x.get("exp") or {}).get(dim) or []):
                B[i, cidx[v]] = 1.0
        cw = np.array([wexp.get((dim, v), 0.0) for v in cv], dtype=np.float32)
        BW = B * cw[None, :]
        exp_parts[dim] = (B, BW, BW.sum(1), B.sum(1) > 0)
    hasExp = np.zeros(n, dtype=bool)
    for dim in EXPDIMS:
        hasExp |= exp_parts[dim][3]
    hasTag = hasSub | hasExp
    years = np.array([float(x.get("year") or 0) for x in items], dtype=np.float32)
    wrv = np.array([wr.get(x["key"], 0.0) for x in items], dtype=np.float32)
    return dict(G=G, GW=GW, sumG=sumG, S=S, SW=SW, sumS=sumS, hasSub=hasSub,
                exp=exp_parts, hasExp=hasExp, hasTag=hasTag, years=years, wr=wrv)


def score_bucket(items, M, region, topk=30, block=512):
    n = len(items)
    k = min(topk, max(0, n - 1))
    if k <= 0:
        return [(x, []) for x in items]
    colls = np.array([x.get("collection") or 0 for x in items], dtype=np.int64)
    stems = [x.get("stem") or "" for x in items]
    stem_map = collections.defaultdict(list)
    for i, si in enumerate(stems):
        if si:
            stem_map[si].append(i)
    same_region = (region[:, None] == region[None, :])
    yrs = M["years"]
    wr = M["wr"]
    G, GW, sumG = M["G"], M["GW"], M["sumG"]
    S, SW, sumS = M["S"], M["SW"], M["sumS"]
    hasSub, hasExp, hasTag = M["hasSub"], M["hasExp"], M["hasTag"]
    out = []
    for start in range(0, n, block):
        end = min(n, start + block)
        # --- S_g ---
        inter = GW[start:end] @ G.T
        union = sumG[start:end, None] + sumG[None, :] - inter
        Sg = np.where(union > 1e-9, inter / np.maximum(union, 1e-9), 0.0).astype(np.float32)
        # --- S_sub ---
        interS = SW[start:end] @ S.T
        unionS = sumS[start:end, None] + sumS[None, :] - interS
        Ssub = np.where(unionS > 1e-9, interS / np.maximum(unionS, 1e-9), 0.0).astype(np.float32)
        # --- S_exp ---
        Sexp = np.zeros((end - start, n), dtype=np.float32)
        for dim in EXPDIMS:
            B, BW, sumBW, hasD = M["exp"][dim]
            if B.shape[1] == 0:
                continue
            ii = BW[start:end] @ B.T
            uu = sumBW[start:end, None] + sumBW[None, :] - ii
            simd = np.where(uu > 1e-9, ii / np.maximum(uu, 1e-9), 0.0)
            mask = hasD[start:end, None] & hasD[None, :]
            Sexp += W_DIM[dim] * np.where(mask, simd, 0.0)
        # --- has_tag branch ---
        bsub = hasSub[start:end, None] & hasSub[None, :]
        St = np.where(bsub, 0.55 * Ssub + 0.45 * Sexp, Sexp)
        btag = hasTag[start:end, None] & hasTag[None, :]
        otag = hasTag[start:end, None] ^ hasTag[None, :]
        St_cal = np.sqrt(np.clip(St, 0.0, 1.0))
        Score = np.where(btag, 0.65 * St_cal + 0.35 * Sg, np.where(otag, 0.70 * Sg, Sg))
        Score = np.where(btag & (St < 0.15), Score * 0.75, Score)
        # --- S_ctx ---
        dy = np.abs(yrs[start:end, None] - yrs[None, :])
        year_prox = np.maximum(0.0, 1.0 - dy / 20.0)
        dwr = np.abs(wr[start:end, None] - wr[None, :])
        rating_prox = 1.0 - np.minimum(1.0, dwr / 3.0)
        Sctx = 0.45 * year_prox + 0.35 * rating_prox + 0.20 * same_region[start:end].astype(np.float32)
        Sfin = 0.82 * Score + 0.18 * Sctx
        Sfin = np.where(dwr >= 1.5, Sfin * 0.85, Sfin)
        Sfin = Sfin.astype(np.float32)
        for r in range(end - start):
            i = start + r
            row = Sfin[r].copy()
            row[i] = -1.0
            if colls[i]:
                row[colls == colls[i]] = -1.0
            si = stems[i]
            if si:
                for j in stem_map.get(si, ()):
                    if j != i:
                        row[j] = -1.0
            idx = np.argpartition(-row, k - 1)[:k]
            idx = idx[np.argsort(-row[idx])]
            idx = [j for j in idx if row[j] > -0.5]
            out.append((items[i], [(items[j]["key"], round(float(row[j]), 4)) for j in idx]))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--topk", type=int, default=30)
    ap.add_argument("--bucket", default="")
    ap.add_argument("--tag", default="recall_v2")
    args = ap.parse_args()
    cat = json.load(open(CATALOG, encoding="utf-8"))
    items = cat["items"]
    N, idf_g, idf_s, wexp, wr = build_global(items)
    print("GLOBAL N=%d genres=%d subs=%d exp_terms=%d" % (N, len(idf_g), len(idf_s), len(wexp)), flush=True)
    c2r = region_maps()
    light_reg = load_light_region()
    buckets = collections.defaultdict(list)
    for x in items:
        buckets[(x["channel"], x["lang"])].append(x)
    order = sorted(buckets.items(), key=lambda kv: len(kv[1]))
    if args.bucket:
        ch, lang = args.bucket.split("/")
        order = [((ch, lang), buckets[(ch, lang)])]
    print("V2_BUCKETS=%d" % len(order), flush=True)
    recs = []
    for (ch, lang), arr in order:
        t0 = time.time()
        reg = np.array([region_of(x, c2r, light_reg) for x in arr], dtype=object)
        M = bucket_matrices(arr, idf_g, idf_s, wexp, wr)
        res = score_bucket(arr, M, reg, args.topk)
        name = "%s_%s_%s" % (args.tag, ch, lang)
        p = os.path.join(P.OUT, name + ".jsonl")
        with open(p, "w", encoding="utf-8") as f:
            for x, cands in res:
                f.write(json.dumps({"key": x["key"], "channel": ch, "lang": lang,
                                    "cands": cands}, ensure_ascii=False) + "\n")
        rec = {"bucket": "%s/%s" % (ch, lang), "count": len(res), "topk": args.topk,
               "elapsed_sec": round(time.time() - t0, 1), "file": name,
               "file_bytes": os.path.getsize(p), "updated_at": P.now_iso()}
        P.atomic_json(os.path.join(P.OUT, name + "_receipt.json"), rec)
        recs.append(rec)
        print("  %-16s n=%-6d %.1fs %d B" % (rec["bucket"], rec["count"], rec["elapsed_sec"], rec["file_bytes"]), flush=True)
    P.atomic_json(os.path.join(P.OUT, "%s_summary.json" % args.tag),
                  {"updated_at": P.now_iso(), "buckets": recs, "total": sum(r["count"] for r in recs),
                   "formula": "v2", "N": N})
    print("RECALL_V2_DONE total=%d" % sum(r["count"] for r in recs), flush=True)


if __name__ == "__main__":
    main()
