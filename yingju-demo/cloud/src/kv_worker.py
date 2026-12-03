#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · Cloudflare Python Worker（KV 快照 + D1 用户态）

与 fast_worker.py 的区别：
  · 无本地文件系统，全部快照从 KV 命名空间按需读取并在 isolate 内缓存
  · 用户/标记写入 D1，重启不丢
  · 海报走 image.tmdb.org，不依赖 R2 自建图床

入口：from workers import asgi; Default = asgi.entrypoint(app)
"""
import math
import re
import unicodedata
import uuid

from fastapi import FastAPI, HTTPException, Query, Request
from fastapi.responses import RedirectResponse

try:
    from workers import asgi
    from workers import env as cf_env
except ImportError:  # 仅用于本地语法/逻辑检查，不影响 Workers 运行
    asgi = None
    cf_env = None

app = FastAPI(title="影视荐 API (KV+D1)")

TMDB_IMG = "https://image.tmdb.org/t/p/w342"
_CACHE = {}


# ---------------------------------------------------------------- 基础设施
async def kv_json(name):
    """从 KV 读取 JSON，isolate 内缓存，避免每次请求重复读 + 解析。"""
    if name in _CACHE:
        return _CACHE[name]
    if cf_env is None:
        raise RuntimeError("KV binding 不可用")
    data = await cf_env.KV.get(name, "json")
    if data is None:
        raise RuntimeError("KV 缺少快照：" + name)
    _CACHE[name] = data
    return data


def _rows(res):
    if res is None:
        return []
    r = getattr(res, "results", None)
    if r is None:
        try:
            r = res["results"]
        except Exception:
            return []
    return list(r or [])


async def d1_all(sql, args=()):
    res = await cf_env.DB.prepare(sql).bind(*args).all()
    return _rows(res)


async def d1_run(sql, args=()):
    return await cf_env.DB.prepare(sql).bind(*args).run()


async def marks_of(uid):
    rows = await d1_all(
        "SELECT movie_id,state,scene FROM mark WHERE user_id=?", (uid,))
    return {int(r["movie_id"]): {"state": r["state"], "scene": r["scene"]} for r in rows}


async def set_mark(uid, mid, state, scene):
    mid = int(mid)
    if state is None:
        await d1_run("DELETE FROM mark WHERE user_id=? AND movie_id=?", (uid, mid))
        return
    await d1_run(
        "INSERT INTO mark(user_id,movie_id,state,scene,created_at) VALUES(?,?,?,?,datetime('now')) "
        "ON CONFLICT(user_id,movie_id) DO UPDATE SET state=excluded.state, "
        "scene=excluded.scene, created_at=datetime('now')",
        (uid, mid, state, scene))
    if scene == "coldstart":
        await d1_run(
            "INSERT INTO answer_log(user_id,movie_id,state,created_at) "
            "VALUES(?,?,?,datetime('now'))", (uid, mid, state))


def poster_url(p):
    if not p:
        return None
    if str(p).startswith("http"):
        return p
    if str(p).startswith("/posters/"):
        return TMDB_IMG + "/" + str(p).split("/")[-1].lstrip("_")
    return TMDB_IMG + (p if str(p).startswith("/") else "/" + str(p))


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


async def light_ctx():
    light = await kv_json("light")
    meta = await kv_json("meta")
    index = await kv_json("index")
    tags = await kv_json("tags")
    by_id = {m["tmdb_id"]: m for m in light["items"]}
    return light, meta, index, tags, by_id


def brief(m, domain_name=None):
    pp = m.get("poster_path")
    gs = m.get("_gs")
    if gs is None:
        try:
            import json
            gs = json.loads(m.get("genres") or "[]")
        except Exception:
            gs = []
    return {
        "id": m["tmdb_id"], "title": m.get("title_cn") or m.get("title_orig"),
        "title_orig": m.get("title_orig"), "year": m.get("year"),
        "domain": m.get("domain"),
        "domain_name": domain_name.get(m.get("domain"), "") if domain_name else "",
        "vote_avg": round(m.get("vote_avg") or 0, 1), "vote_count": m.get("vote_count"),
        "douban": m.get("douban_score"), "genres": sorted(gs) if isinstance(gs, list) else [],
        "poster": poster_url(pp), "runtime": m.get("runtime"),
    }


# ---------------------------------------------------------------- 用户
@app.post("/v1/auth/auto-register")
async def auto_register():
    uid = "u" + uuid.uuid4().hex[:10]
    aid = "YJ" + uuid.uuid4().hex[:8].upper()
    await d1_run("INSERT INTO app_user(id,auto_id,username) VALUES(?,?,?)",
                 (uid, aid, "观影者" + aid[-4:]))
    return {"user_id": uid, "auto_id": aid, "username": "观影者" + aid[-4:]}


@app.post("/v1/marks")
async def set_mark_api(m: dict):
    await set_mark(m["user_id"], m["movie_id"], m.get("state"), m.get("scene", "detail"))
    return {"ok": True}


@app.get("/v1/user/marks")
async def get_marks(user_id: str):
    ms = await marks_of(user_id)
    return [{"movie_id": k, "state": v["state"], "scene": v.get("scene")} for k, v in ms.items()]


@app.get("/v1/user/list")
async def user_list(user_id: str, type: str = "watchlist", limit: int = 120):
    want = "want_watch" if type == "watchlist" else "watched"
    rows = await d1_all("SELECT movie_id FROM mark WHERE user_id=? AND state=?", (user_id, want))
    ids = [int(r["movie_id"]) for r in rows]
    _, _, _, _, by_id = await light_ctx()
    dn = {int(d["id"]): d["name"] for d in (await kv_json("meta"))["domains"]}
    return {"items": [brief(by_id[i], dn) for i in ids if i in by_id][:limit], "total": len(ids)}


# ---------------------------------------------------------------- 冷启动
@app.get("/v1/coldstart/batch")
async def coldstart_batch(user_id: str = Query(...), batch_no: int = 1, limit: int = 10):
    cold = await kv_json("coldstart")
    answered = await marks_of(user_id)
    by_dom = {}
    for c in cold:
        if c["id"] not in answered:
            c = dict(c)
            c["poster"] = poster_url(c.get("poster"))
            by_dom.setdefault(c["domain"], []).append(c)
    mixed, order = [], sorted(by_dom, key=lambda d: -len(by_dom[d]))
    while any(by_dom.values()) and len(mixed) < limit:
        for d in order:
            if by_dom[d] and len(mixed) < limit:
                mixed.append(by_dom[d].pop(0))
    eff = sum(1 for s in answered.values()
              if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    done = sum(1 for s in answered.values() if s.get("scene") == "coldstart")
    return {"items": mixed, "effective_count": eff, "answered": done, "early_stop": eff >= 10}


@app.post("/v1/coldstart/answer")
async def coldstart_answer(a: dict):
    await set_mark(a["user_id"], a["movie_id"], a["state"], "coldstart")
    marks = await marks_of(a["user_id"])
    eff = sum(1 for s in marks.values()
              if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    return {"ok": True, "effective_count": eff, "early_stop": eff >= 10}


# ---------------------------------------------------------------- 推荐
STATE_W = {"want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
DIM_W = {"题材": 1.0, "题材子类": 0.7, "年代": 0.35, "节奏": 0.45, "基调": 0.5,
         "情绪反应": 0.5, "场面": 0.4, "叙事": 0.4, "深度": 0.35, "尺度": 0.2, "热度": 0.2}


@app.get("/v1/home/grid")
async def home_grid(user_id: str = Query(...)):
    light, meta, _, tags, by_id = await light_ctx()
    pools = await kv_json("pools")
    marks = await marks_of(user_id)
    prof, dom_pos = {}, {}
    for mid, rec in marks.items():
        w = STATE_W.get(rec["state"])
        m = by_id.get(mid)
        if not w or not m:
            continue
        d = m["domain"]
        dom_pos[d] = dom_pos.get(d, 0) + max(w, 0)
        for dim, codes in tags.get(str(mid), {}).items():
            for c in codes:
                prof[(d, dim, c)] = prof.get((d, dim, c), 0) + w * DIM_W.get(dim, 0.3)
    total = sum(dom_pos.values()) or 1
    share = {d: v / total for d, v in dom_pos.items()}

    scored = []
    for d, pool in pools.items():
        di = int(d)
        for p in pool:
            if p["id"] in marks:
                continue
            aff = 0.0
            for dim, codes in p.get("tags", {}).items():
                dw = DIM_W.get(dim, 0.3)
                for c in codes:
                    aff += prof.get((di, dim, c), 0)
            base = math.tanh(aff / 2.2)
            scored.append((0.62 * base + 0.38 * p["s"], aff, p["id"], di))
    scored.sort(key=lambda x: -x[0])
    dn = {int(d["id"]): d["name"] for d in meta["domains"]}
    quota = {d: max(1, round(10 * w)) for d, w in (share or {5: 1.0}).items()}
    picked, used = [], set()
    for sc, aff, mid, di in scored:
        if len(picked) >= 10:
            break
        if quota.get(di, 0) <= 0:
            continue
        quota[di] -= 1
        used.add(mid)
        m = by_id.get(mid)
        if not m:
            continue
        b = brief(m, dn)
        b["slot"] = "稳推"
        b["match"] = round(min(max(aff + 0.5, 0), 1) * 100)
        b["reason"] = "匹配你的口味偏好" if prof else "高分精品 · 热门之作"
        picked.append(b)
    for sc, aff, mid, di in scored:
        if len(picked) >= 12:
            break
        if mid in used or abs(aff) > 0.2:
            continue
        m = by_id.get(mid)
        if not m:
            continue
        b = brief(m, dn)
        b["slot"] = "探索"
        b["match"] = 50
        b["reason"] = "高分精品 · 你的口味边缘"
        picked.append(b)
        used.add(mid)
    return {"items": picked[:12], "profile_size": len(prof)}


# ---------------------------------------------------------------- 筛选 / 搜索 / 详情
@app.post("/v1/filter/query")
async def filter_query(f: dict):
    light, meta, index, _, by_id = await light_ctx()
    inv_genre, inv_dim, inv_dec = index["genre"], index["dim"], index["dec"]
    sets = []
    if f.get("genres"):
        sets += [set(inv_genre.get(g, [])) for g in f["genres"]]
    if f.get("decades"):
        sets.append(set().union(*[set(inv_dec.get(d, [])) for d in f["decades"]]))
    for dim, vals in (f.get("dims") or {}).items():
        if vals:
            sets.append(set().union(*[set(inv_dim.get(dim + "|" + v, [])) for v in vals]))
    ids = set.intersection(*sets) if sets else None
    rows = [by_id[i] for i in ids if i in by_id] if ids is not None else light["items"]
    lo, hi = f.get("score_min", 0), f.get("score_max", 10)
    if lo > 0 or hi < 10:
        rows = [m for m in rows if lo <= (m.get("_score") or 0) <= hi]
    if f.get("domains"):
        rows = [m for m in rows if m["domain"] in f["domains"]]
    key = {"score": lambda m: -m.get("_score", 0), "year": lambda m: -(m.get("year") or 0),
           "hot": lambda m: -(m.get("vote_count") or 0)}.get(
        f.get("sort", "mix"), lambda m: -(0.55 * (m.get("douban_score") or 0)
                                          + 0.45 * (m.get("vote_avg") or 0)))
    rows = sorted(rows, key=key)
    off, lim = f.get("offset", 0), f.get("limit", 60)
    dn = {int(d["id"]): d["name"] for d in meta["domains"]}
    return {"items": [brief(m, dn) for m in rows[off:off + lim]], "total": len(rows),
            "has_more": off + lim < len(rows)}


@app.post("/v1/filter/facets")
async def filter_facets(f: dict):
    meta = await kv_json("meta")
    out = {"题材": {}, "题材子类": {}, "域": {}, "年代": {}, "体验": {}, "total": meta.get("total", 0)}
    for k, v in meta.get("gdist", {}).items():
        dim, code = k.split("|", 1)
        if dim in out and isinstance(out[dim], dict):
            out[dim][code] = v
    for code, n in meta.get("subdist", {}).items():
        out["题材子类"][code] = n
    for dim, vals in meta.get("experience", {}).items():
        out["体验"][dim] = {v["code"]: v["n"] for v in vals}
    return out


@app.get("/v1/meta/filter-options")
async def filter_options():
    light, meta, _, _, _ = await light_ctx()
    return {"genres": sorted({g for m in light["items"] for g in m.get("_gs", [])}),
            "subs": {}, "domains": meta.get("domains", []),
            "decades": meta.get("decades", []),
            "experience": meta.get("experience", {}), "counts": meta.get("counts", {})}


@app.get("/v1/search")
async def search(q: str, limit: int = 24):
    light, meta, index, _, by_id = await light_ctx()
    people = await kv_json("people")
    qq, ql = norm(q), q.strip().lower()
    exact_ids = index["name_exact"].get(qq, [])
    prefix_ids = index["name_p2"].get(qq[:2], []) if len(qq) >= 2 else []
    exact = [by_id[i] for i in exact_ids if i in by_id]
    title = []
    for i in set(prefix_ids) - set(exact_ids):
        m = by_id.get(i)
        if m and (qq in m.get("_n_cn", "") or qq in m.get("_n_orig", "")):
            title.append(m)
    hits = []
    for name, rec in people.items():
        if ql in name.lower():
            for mid in rec["m"][:limit]:
                if mid in by_id:
                    hits.append({**brief(by_id[mid]), "who": rec["r"] + " · " + name})
            if len(hits) >= limit:
                break
    dn = {int(d["id"]): d["name"] for d in meta["domains"]}
    rank = lambda rs: sorted(rs, key=lambda m: (-m.get("_score", 0),
                                                 -(m.get("vote_count") or 0)))[:limit]
    return {"exact": [brief(m, dn) for m in rank(exact)],
            "title": [brief(m, dn) for m in rank(title)],
            "people": hits[:limit], "keyword": [], "query": q}


async def people_reverse():
    """人物反查索引：只构建一次，避免详情接口每次遍历 4 万人名。"""
    if "_people_rev" in _CACHE:
        return _CACHE["_people_rev"]
    people = await kv_json("people")
    rev = {}
    for name, rec in people.items():
        for mid in rec["m"][:80]:
            rev.setdefault(mid, []).append((rec["r"], name))
    _CACHE["_people_rev"] = rev
    return rev


@app.get("/v1/movies/{mid}")
async def detail(mid: int, user_id: str = ""):
    if "_catalog_by_id" not in _CACHE:
        _CACHE["_catalog_by_id"] = {m["tmdb_id"]: m for m in await kv_json("catalog")}
    m = _CACHE["_catalog_by_id"].get(mid)
    tags = await kv_json("tags")
    meta = await kv_json("meta")
    if not m:
        raise HTTPException(404, "movie not found")
    dn = {int(d["id"]): d["name"] for d in meta["domains"]}
    out = brief(m, dn)
    out.update({"overview": m.get("overview"), "quality_tier": m.get("quality_tier"),
                "directors": [], "cast": [], "tags": tags.get(str(mid), {})})
    for role, name in (await people_reverse()).get(mid, []):
        if role == "导演" and len(out["directors"]) < 5:
            out["directors"].append(name)
        elif role == "演员" and len(out["cast"]) < 8:
            out["cast"].append(name)
    if user_id:
        marks = await marks_of(user_id)
        out["my_state"] = marks.get(mid, {}).get("state")
    return out


@app.get("/health")
async def health():
    return {"ok": True, "backend": "kv+d1",
            "keys": sorted(_CACHE.keys()), "cached": len(_CACHE)}


@app.get("/")
async def root():
    return RedirectResponse("/v1/meta/filter-options")


if asgi is not None:
    Default = asgi.entrypoint(app)
