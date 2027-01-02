# -*- coding: utf-8 -*-
"""2.62-24b：把 /v1/similar 切到 simx_* 小分片（每片 <=0.4MB），并同步更新自测。"""
import io
import os

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
P = os.path.join(ROOT, "yingju-demo", "cloud", "src", "worker_entry.py")
src = io.open(P, encoding="utf-8").read()

a = src.index("SIM_CACHE_MAX = 2")
b = src.index("async def search(env, q, limit=24, offset=0, lang=\"zh\", _shared=None):")
new_block = '''SIMX_CACHE_MAX = 3   # isolate 内最近使用的分片数（单分片 <=0.4MB）


def _sim_lang_bucket(lang):
    k = str(lang or "zh").strip().lower().replace("_", "-")
    return SIM_LANG_ALIASES.get(k)


async def _simx_rows(env, base, tid):
    """2.62-24b：sim 表由数据侧切成 simx_* 小分片（_build_sim_slim.py）。直读整桶 14~20MB 会 1102。
    base 形如 simx_movie_en：先读几百字节清单拿分片数 n，再按 abs(tid)%n 只读一个小分片。"""
    mc = CACHE.get("_simx_meta")
    if mc is None:
        mc = {}
        CACHE["_simx_meta"] = mc
    n = mc.get(base)
    if n is None:
        n = 1
        try:
            raw = to_py(await env.KV.get(base, "text"))
            if raw:
                md = json.loads(raw)
                if isinstance(md, dict):
                    n = int(md.get("n") or 1)
                    if n < 1:
                        n = 1
        except Exception:
            n = 1
        mc[base] = n
    skey = "%s_%d" % (base, abs(int(tid)) % n)
    lru = CACHE.get("_simx_lru")
    if lru is None:
        lru = {}
        CACHE["_simx_lru"] = lru
    if skey in lru:
        rows = lru.pop(skey)
        lru[skey] = rows
        return rows
    rows = {}
    try:
        raw = to_py(await env.KV.get(skey, "text"))
        if raw:
            d = json.loads(raw)
            if isinstance(d, dict) and isinstance(d.get("rows"), dict):
                rows = d["rows"]
    except Exception:
        rows = {}
    lru[skey] = rows
    while len(lru) > SIMX_CACHE_MAX:
        lru.pop(next(iter(lru)))
    return rows


async def similar_get(env, tmdb_id_s="", work_type_s="", lang_s="", limit_s=""):
    """GET /v1/similar：返回相似作品 JSON 数组（score 降序）；无匹配/缺桶 200 []，参数非法 400。"""
    try:
        tid = abs(int(str(tmdb_id_s).strip()))
    except (TypeError, ValueError):
        return J({"detail": "bad tmdb_id"}, 400)
    if tid <= 0:
        return J({"detail": "bad tmdb_id"}, 400)
    wt = str(work_type_s or "movie").strip().lower()
    if wt not in SIM_WORK_TYPES:
        return J({"detail": "bad work_type"}, 400)
    lb = _sim_lang_bucket(lang_s)
    if lb is None:
        return J({"detail": "bad lang"}, 400)
    ls = "" if limit_s is None else str(limit_s).strip()
    if ls == "":
        limit = 10
    else:
        try:
            limit = int(ls)
        except (TypeError, ValueError):
            return J({"detail": "bad limit"}, 400)
        if limit < 1:
            return J({"detail": "bad limit"}, 400)
        limit = min(limit, 30)
    rows = await _simx_rows(env, "simx_%s_%s" % (wt, lb), tid)
    row = rows.get(str(tid))
    if row is None:
        # anime 等桶内键可能带 TV 命名空间符号（负 tmdb_id），按相反符号反查
        row = rows.get(str(-tid))
    if not row:
        return J([])
    # 构建期每行已按 score 降序截前 30；这里再兜底排序并截 limit
    row = sorted(row, key=lambda r: (-(r[1] or 0), r[0]))[:limit]
    return J([{"tmdb_id": r[0], "work_type": wt, "score": r[1], "raw_sim": r[2]} for r in row])


'''
src = src[:a] + new_block + src[b:]
io.open(P, "w", encoding="utf-8", newline="\r\n").write(src)
print("worker patched")

# ---- test ----
T = os.path.join(ROOT, "yingju", "_verify", "tmp_docs", "_test_similar.py")
ts = io.open(T, encoding="utf-8").read()
old = '''TABLES = os.path.join(DATA, "yingju-m1", "data", "precompute", "tables")'''
new = '''TABLES = os.path.join(DATA, "yingju-m1", "data", "precompute", "tables")
SIMX = os.path.join(DATA, "yingju-m1", "data", "precompute", "simx")'''
assert old in ts
ts = ts.replace(old, new)
old2 = '''        fp = os.path.join(TABLES, name + ".json")
        return open(fp, encoding="utf-8").read() if os.path.exists(fp) else None'''
new2 = '''        fp = os.path.join(TABLES, name + ".json")
        if name.startswith("simx_") or not os.path.exists(fp):
            fp2 = os.path.join(SIMX, name + ".json")
            if os.path.exists(fp2):
                fp = fp2
        return open(fp, encoding="utf-8").read() if os.path.exists(fp) else None'''
assert old2 in ts
ts = ts.replace(old2, new2)
old3 = '''    # ---- 缓存：同桶连续第二次不再读 KV（LRU 上限 2 桶，中间隔其它桶会淘汰）----
    b0 = len(env.KV.gets)
    await call(env, tmdb_id="84773", work_type="series", lang="en")
    b1 = len(env.KV.gets)
    await call(env, tmdb_id="84773", work_type="series", lang="en")
    check("compact_cache_hit", b1 == b0 + 1 and len(env.KV.gets) == b1, (env.KV.gets[b0:], env.KV.gets[b1:]))'''
new3 = '''    # ---- 缓存：同一分片连续第二次不再读 KV（首读最多 manifest+shard 两键）----
    b0 = len(env.KV.gets)
    await call(env, tmdb_id="84773", work_type="series", lang="en")
    b1 = len(env.KV.gets)
    first_reads = env.KV.gets[b0:b1]
    await call(env, tmdb_id="84773", work_type="series", lang="en")
    check("compact_cache_hit", len(first_reads) <= 2 and len(env.KV.gets) == b1, (first_reads, env.KV.gets[b1:]))
    check("shard_key_used", any(k.startswith("simx_series_en_") for k in env.KV.gets), env.KV.gets[b0:b1])
    check("manifest_key_used", "simx_series_en" in env.KV.gets, "")'''
assert old3 in ts
ts = ts.replace(old3, new3)
io.open(T, "w", encoding="utf-8", newline="\n").write(ts)
print("test patched")
