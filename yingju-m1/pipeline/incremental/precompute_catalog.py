# -*- coding: utf-8 -*-
"""第 4 步 · 全量主表：四频道 × 14 语言桶，TMDB 原生 genre_ids，过 §1 红线 + CN 合规隐藏。

产出 yingju-m1/data/precompute/catalog.json + catalog_report.json（只读源库，不改任何主库产物）。
用法：python precompute_catalog.py
"""
import collections
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import precompute_common as P

MAX_YEAR = 2026


def native_from_detail(genres):
    out = set()
    for g in (genres or []):
        gid = P.TV_GENRE_NAME2ID.get(str(g).strip().lower())
        if gid:
            out.add(gid)
    return sorted(out)


def load_tv_details():
    m = {}
    for d in P.iter_jsonl(os.path.join(P.SIM, "tv_details.jsonl")):
        m[int(d["id"])] = d.get("genres") or []
    return m


def load_tv_soft():
    m = {}
    for d in P.iter_jsonl(os.path.join(P.SIM, "tv_soft_tags.jsonl")):
        if isinstance(d.get("soft"), dict) and d["soft"]:
            m[int(d["id"])] = d["soft"]
    # 新补充库打标结果（增量补算，可分批追加）
    for p in (os.path.join(P.OUT, "tv_supp_soft_tags.jsonl"),
              os.path.join(P.OUT, "tv_soft_tags_extra.jsonl")):
        for d in P.iter_jsonl(p):
            if isinstance(d.get("soft"), dict) and d["soft"]:
                m[int(d["id"])] = d["soft"]
    return m


def build():
    items = []
    drops = collections.Counter()
    hidden_hits = []
    seen_keys = set()

    tags_m = P.jload(os.path.join(P.SNAP, "tag_strength.json"), {}) or {}
    tv_soft = load_tv_soft()
    tv_details = load_tv_details()

    # ---------- 电影（light.json） ----------
    light = P.jload(os.path.join(P.SNAP, "light.json"), {})["items"]
    for x in light:
        tid = int(x["tmdb_id"])
        if tid in P.CN_HIDDEN_IDS:
            hidden_hits.append({"origin": "movie", "tid": tid})
            drops["cn_hidden"] += 1
            continue
        if int(x.get("vote_count") or 0) < 5:
            drops["vote_count_lt5"] += 1
            continue
        y = P.year_of(x)
        if not y or y > MAX_YEAR:
            drops["bad_year"] += 1
            continue
        raw_p = os.path.join(P.RAW, "%d.json" % tid)
        gids, coll = [], 0
        if os.path.isfile(raw_p):
            try:
                r = P.jload(raw_p, {}) or {}
                gids = sorted({int(g["id"]) for g in (r.get("genres") or []) if g.get("id")})
                coll = int(((r.get("belongs_to_collection") or {}).get("id") or 0))
            except Exception:
                gids = []
        if not gids:
            gs = x.get("genres")
            if isinstance(gs, str):
                try:
                    gs = json.loads(gs)
                except Exception:
                    gs = [gs]
            gids = sorted({P.MOVIE_GENRE_NAME2ID[g] for g in (gs or []) if g in P.MOVIE_GENRE_NAME2ID})
        if not gids:
            drops["no_genre"] += 1
            continue
        ch = "anime" if 16 in gids else "movie"
        soft = P.clean_soft(tags_m.get(str(tid)))
        title = x.get("title_cn") or x.get("title_orig") or ""
        orig = x.get("title_orig") or ""
        items.append({
            "key": "m%d" % tid, "origin": "movie", "tid": tid, "channel": ch,
            "lang": P.lang_of(x.get("lang_tags")),
            "title": title, "orig": orig, "year": y,
            "genres": [], "genre_ids": gids,
            "countries": x.get("countries") or [],
            "vote_avg": round(float(x.get("vote_avg") or 0), 3),
            "vote_count": int(x.get("vote_count") or 0),
            "score": round(float(x.get("_score") or x.get("vote_avg") or 0), 3),
            "collection": coll, "stem": P.title_stem(orig or title),
            "soft": soft, "has_soft": bool(soft),
        })
        seen_keys.add("m%d" % tid)

    # ---------- 剧集主库（works_tv.json） ----------
    tv = P.jload(os.path.join(P.SNAP, "works_tv.json"), {})["items"]
    for x in tv:
        tid = int(x["id"])
        if tid in P.CN_HIDDEN_IDS:
            hidden_hits.append({"origin": "tv", "tid": tid})
            drops["cn_hidden"] += 1
            continue
        if int(x.get("vote_count") or 0) < 5:
            drops["vote_count_lt5"] += 1
            continue
        y = P.year_of(x)
        if not y or y > MAX_YEAR:
            drops["bad_year"] += 1
            continue
        gids = native_from_detail(tv_details.get(tid))
        if not gids:
            gids = sorted({P.TV_DISPLAY2NATIVE[int(i)] for i in (x.get("genre_ids") or [])
                           if int(i) in P.TV_DISPLAY2NATIVE})
        if not gids:
            drops["no_genre"] += 1
            continue
        ch = "anime" if 16 in gids else ("variety" if x.get("type") == "variety" else "series")
        soft = P.clean_soft(tv_soft.get(tid))
        title = x.get("title_cn") or x.get("title_orig") or ""
        orig = x.get("title_orig") or ""
        items.append({
            "key": "t%d" % tid, "origin": "tv", "tid": tid, "channel": ch,
            "lang": P.lang_of(x.get("lang_tags")),
            "title": title, "orig": orig, "year": y,
            "genres": [], "genre_ids": gids,
            "countries": x.get("countries") or [],
            "vote_avg": round(float(x.get("vote_avg") or 0), 3),
            "vote_count": int(x.get("vote_count") or 0),
            "score": round(float(x.get("vote_avg") or 0), 3),
            "collection": 0, "stem": P.title_stem(orig or title),
            "soft": soft, "has_soft": bool(soft),
        })
        seen_keys.add("t%d" % tid)

    # ---------- 剧集补充库（tv_supp） ----------
    supp_p = os.path.join(P.TV_SUPP, "works_tv_supp.json")
    sup = P.jload(supp_p, {}) or {}
    for x in sup.get("items", []):
        tid = int(x["id"])
        if tid in P.CN_HIDDEN_IDS:
            hidden_hits.append({"origin": "tv", "tid": tid})
            drops["cn_hidden"] += 1
            continue
        if int(x.get("vote_count") or 0) < 5:
            drops["vote_count_lt5"] += 1
            continue
        y = P.year_of(x)
        if not y or y > MAX_YEAR:
            drops["bad_year"] += 1
            continue
        gids = sorted({int(i) for i in (x.get("tmdb_genre_ids") or []) if int(i) > 0})
        if not gids:
            drops["no_genre"] += 1
            continue
        ch = "anime" if 16 in gids else ("variety" if x.get("type") == "variety" else "series")
        soft = P.clean_soft(tv_soft.get(tid))
        title = x.get("title_cn") or x.get("title_orig") or ""
        orig = x.get("title_orig") or ""
        items.append({
            "key": "t%d" % tid, "origin": "tv", "tid": tid, "channel": ch,
            "lang": P.lang_of(x.get("lang_tags")),
            "title": title, "orig": orig, "year": y,
            "genres": [], "genre_ids": gids,
            "countries": x.get("countries") or [],
            "vote_avg": round(float(x.get("vote_avg") or 0), 3),
            "vote_count": int(x.get("vote_count") or 0),
            "score": round(float(x.get("vote_avg") or 0), 3),
            "collection": 0, "stem": P.title_stem(orig or title),
            "soft": soft, "has_soft": bool(soft),
        })
        seen_keys.add("t%d" % tid)

    return items, drops, hidden_hits


def main():
    os.makedirs(P.OUT, exist_ok=True)
    items, drops, hidden_hits = build()
    # 四频道隔离自检
    bad_anime = [x for x in items if x["channel"] != "anime" and 16 in x["genre_ids"]]
    bad_anime2 = [x for x in items if x["channel"] == "anime" and 16 not in x["genre_ids"]]
    assert not bad_anime and not bad_anime2, (len(bad_anime), len(bad_anime2))
    assert not any(x["tid"] in P.CN_HIDDEN_IDS for x in items)
    ids = [x["key"] for x in items]
    assert len(ids) == len(set(ids))
    # anime 频道内电影/剧集 tmdb_id 重叠统计（schema 提醒用）
    an_m = {x["tid"] for x in items if x["channel"] == "anime" and x["origin"] == "movie"}
    an_t = {x["tid"] for x in items if x["channel"] == "anime" and x["origin"] == "tv"}
    overlap = sorted(an_m & an_t)

    by_ch = collections.Counter(x["channel"] for x in items)
    by_bucket = collections.Counter("%s/%s" % (x["channel"], x["lang"]) for x in items)
    soft_by_ch = collections.Counter(x["channel"] for x in items if x["has_soft"])
    p = os.path.join(P.OUT, "catalog.json")
    sz = P.atomic_json(p, {"schema": "precompute_catalog_v1", "generated_at": P.now_iso(),
                           "count": len(items), "items": items})
    rep = {
        "schema": "precompute_catalog_v1",
        "generated_at": P.now_iso(),
        "count": len(items),
        "by_channel": dict(by_ch),
        "by_bucket": dict(sorted(by_bucket.items())),
        "soft_coverage": {ch: "%d/%d" % (soft_by_ch.get(ch, 0), by_ch.get(ch, 0)) for ch in P.CHANNELS},
        "drops": dict(drops),
        "cn_hidden_applied": True,
        "cn_hidden_hits": hidden_hits,
        "anime_movie_tv_id_overlap": {"count": len(overlap), "ids": overlap},
        "catalog_bytes": sz,
        "pass": True,
    }
    P.atomic_json(os.path.join(P.OUT, "catalog_report.json"), rep)
    print(json.dumps({k: v for k, v in rep.items() if k != "anime_movie_tv_id_overlap"}, ensure_ascii=False, indent=1))
    print("anime overlap", len(overlap))


if __name__ == "__main__":
    main()
