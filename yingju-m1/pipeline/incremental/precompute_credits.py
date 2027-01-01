# -*- coding: utf-8 -*-
"""预计算 · credits 统一读取：电影取 data/raw/{id}.json（导演 job=Director + 前 10 主演），
剧集取 precompute/tv_credits.jsonl（/tv/{id}/aggregate_credits 补抓结果）。

缓存 precompute/movie_credits.json：{tid: {"cast":[...], "directors":[...]}}。
用法：python precompute_credits.py   # 生成/刷新电影 credits 缓存
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import precompute_common as P

MOVIE_CACHE = os.path.join(P.OUT, "movie_credits.json")
TV_CREDITS = os.path.join(P.OUT, "tv_credits.jsonl")


def build_movie_credits():
    cat = P.jload(os.path.join(P.OUT, "catalog.json"), {}) or {}
    tids = sorted({x["tid"] for x in cat.get("items", []) if x.get("origin") == "movie"})
    light = {int(x["tmdb_id"]): x for x in (P.jload(os.path.join(P.SNAP, "light.json"), {}) or {}).get("items", [])}
    out = {}
    for tid in tids:
        rp = os.path.join(P.RAW, "%d.json" % tid)
        lx = light.get(tid) or {}
        base = {"cast": [], "directors": [], "langs": lx.get("langs") or [], "original_language": ""}
        if not os.path.isfile(rp):
            out[str(tid)] = base
            continue
        try:
            r = P.jload(rp, {}) or {}
            base["original_language"] = str(r.get("original_language") or "")
            cr = r.get("credits") or {}
            cast = sorted(cr.get("cast") or [], key=lambda c: (c.get("order") if c.get("order") is not None else 999, c.get("id") or 0))
            cids = []
            for c in cast[:10]:
                i = int(c.get("id") or 0)
                if i and i not in cids:
                    cids.append(i)
            dirs = []
            for c in (cr.get("crew") or []):
                if c.get("job") == "Director":
                    i = int(c.get("id") or 0)
                    if i and i not in dirs:
                        dirs.append(i)
            base["cast"] = cids
            base["directors"] = dirs
            out[str(tid)] = base
        except Exception:
            out[str(tid)] = base
    P.atomic_json(MOVIE_CACHE, out)
    return out


def load_movie_credits():
    m = P.jload(MOVIE_CACHE)
    if m is None:
        m = build_movie_credits()
    return m


def load_tv_credits():
    m = {}
    for d in P.iter_jsonl(TV_CREDITS):
        m[int(d["id"])] = {"cast": d.get("cast") or [], "directors": d.get("directors") or [],
                           "cast_missing": bool(d.get("cast_missing"))}
    return m


if __name__ == "__main__":
    m = build_movie_credits()
    print("MOVIE_CREDITS", len(m), "with_cast", sum(1 for v in m.values() if v["cast"]),
          "with_dir", sum(1 for v in m.values() if v["directors"]),
          "bytes", os.path.getsize(MOVIE_CACHE))
