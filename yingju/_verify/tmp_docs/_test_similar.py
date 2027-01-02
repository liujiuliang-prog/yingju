# -*- coding: utf-8 -*-
"""P0-2 GET /v1/similar 本地自测（mock KV 指向本地 sim 分片文件）。"""
import asyncio
import json
import os
import sys
import types

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
DATA = os.environ.get("YJ_DATA_ROOT") or ROOT
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))

TABLES = os.path.join(DATA, "yingju-m1", "data", "precompute", "tables")
SIMX = os.path.join(DATA, "yingju-m1", "data", "precompute", "simx")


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

W.J = lambda data, status=200: _Resp(data, status)
W.Response = _Resp


class KV:
    def __init__(self):
        self.gets = []

    async def get(self, name, typ=None):
        self.gets.append(name)
        fp = os.path.join(TABLES, name + ".json")
        if name.startswith("simx_") or not os.path.exists(fp):
            fp2 = os.path.join(SIMX, name + ".json")
            if os.path.exists(fp2):
                fp = fp2
        return open(fp, encoding="utf-8").read() if os.path.exists(fp) else None


class Env:
    pass


PASS = 0
FAIL = 0


def check(name, cond, extra=""):
    global PASS, FAIL
    if cond:
        PASS += 1
        print("PASS", name, extra if extra is not None else "")
    else:
        FAIL += 1
        print("FAIL", name, extra)


async def call(env, **kw):
    r = await W.similar_get(env, kw.get("tmdb_id", ""), kw.get("work_type", "movie"),
                            kw.get("lang", "zh"), kw.get("limit", ""))
    return r.status, r._data


async def main():
    env = Env()
    env.KV = KV()

    # ---- 基础：series + en + 已知 key 84773（sim_series_en 首条邻居 score 91.1）----
    st, d = await call(env, tmdb_id="84773", work_type="series", lang="en")
    check("series_en_200", st == 200 and isinstance(d, list) and len(d) == 10, (st, len(d) if isinstance(d, list) else d))
    check("item_keys_exact", all(set(x.keys()) == {"tmdb_id", "work_type", "score", "raw_sim"} for x in d), d[0] if d else None)
    scores = [x["score"] for x in d]
    check("sorted_desc", scores == sorted(scores, reverse=True), scores[:4])
    check("score_range", all(0 <= x["score"] <= 100 and 0 <= x["raw_sim"] <= 1 for x in d), "")
    check("wt_field", all(x["work_type"] == "series" for x in d), "")

    # ---- limit 行为 ----
    st, d3 = await call(env, tmdb_id="84773", work_type="series", lang="en", limit="3")
    check("limit_3", st == 200 and len(d3) == 3, len(d3))
    st, d30 = await call(env, tmdb_id="84773", work_type="series", lang="en", limit="30")
    check("limit_30_capped_avail", st == 200 and len(d30) == 10, len(d30))
    st, ddef = await call(env, tmdb_id="84773", work_type="series", lang="en", limit="")
    check("limit_default_10", st == 200 and len(ddef) == 10, len(ddef))

    # ---- 参数非法 400 ----
    for name, kw in [("no_id", dict(tmdb_id="")), ("bad_id", dict(tmdb_id="abc")),
                     ("zero_id", dict(tmdb_id="0")), ("bad_wt", dict(tmdb_id="1", work_type="foo")),
                     ("bad_lang", dict(tmdb_id="1", lang="xx")),
                     ("bad_limit", dict(tmdb_id="1", limit="abc")), ("zero_limit", dict(tmdb_id="1", limit="0"))]:
        st, d = await call(env, **kw)
        check("400_" + name, st == 400 and isinstance(d, dict) and "detail" in d, (st, d))

    # ---- 无匹配 / 缺桶 → 200 [] ----
    st, d = await call(env, tmdb_id="999999999", work_type="series", lang="en")
    check("key_not_found_empty", st == 200 and d == [], (st, d))
    st, d = await call(env, tmdb_id="84773", work_type="variety", lang="yue")
    check("missing_bucket_empty", st == 200 and d == [], (st, d))

    # ---- anime 负数键：abs 取正 ----
    aj = json.load(open(os.path.join(TABLES, "sim_anime_ja.json"), encoding="utf-8"))
    negk = next(k for k in aj["items"] if int(k) < 0)
    pos_id = abs(int(negk))
    st1, da = await call(env, tmdb_id=str(pos_id), work_type="anime", lang="ja")
    st2, db = await call(env, tmdb_id=str(-pos_id), work_type="anime", lang="ja")
    check("anime_neg_key_abs", st1 == 200 and len(da) > 0 and len(db) > 0 and da == db, (negk, len(da), len(db)))

    # ---- manifest 分片桶 movie+en：读 manifest + p0/p1 合并 ----
    k0 = next(iter(json.load(open(os.path.join(TABLES, "sim_movie_en__p0.json"), encoding="utf-8"))["items"]))
    st, dm = await call(env, tmdb_id=str(k0), work_type="movie", lang="en")
    check("movie_en_manifest_shard", st == 200 and len(dm) > 0, (k0, len(dm)))

    # ---- 语言别名 ----
    st, dzh = await call(env, tmdb_id="84773", work_type="series", lang="zh")
    st2, dh = await call(env, tmdb_id="84773", work_type="series", lang="hans")
    check("lang_alias_zh_hans", st == 200 and st2 == 200 and dzh == dh, (len(dzh), len(dh)))
    st, dtw = await call(env, tmdb_id="84773", work_type="series", lang="zh-Hant")
    check("lang_zh_hant_maps_hant", st == 200 and isinstance(dtw, list), len(dtw))

    # ---- 缓存：同一分片连续第二次不再读 KV（首读最多 manifest+shard 两键）----
    b0 = len(env.KV.gets)
    await call(env, tmdb_id="84773", work_type="series", lang="en")
    b1 = len(env.KV.gets)
    first_reads = env.KV.gets[b0:b1]
    await call(env, tmdb_id="84773", work_type="series", lang="en")
    check("compact_cache_hit", len(first_reads) <= 2 and len(env.KV.gets) == b1, (first_reads, env.KV.gets[b1:]))
    check("shard_key_used", any(k.startswith("simx_series_en_") for k in env.KV.gets), env.KV.gets[b0:b1])
    check("manifest_key_used", "simx_series_en" in env.KV.gets, "")

    print("\nRESULT", "ALL_PASS" if FAIL == 0 else "FAIL %d" % FAIL)


asyncio.run(main())
