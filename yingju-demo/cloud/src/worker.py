#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · Cloudflare Workers 轻量 API

设计约束：Workers 免费版 10ms CPU / 请求，无本地持久文件系统。
因此本模块：
  · 只读取构建期生成的快照 JSON（catalog/tags/people/pools/meta/coldstart）
  · 不做任何全库扫描（推荐走 900 部候选池，筛选走预计算索引）
  · 用户态（user/mark）走 D1 或 KV，不在本进程内存

本地用 uvicorn 跑时通过 SNAPSHOT_DIR 指向快照目录；
部署到 Workers 时由 workers.asgi 包装，env.SNAPSHOT 绑定 R2 bucket。
"""
import os, json, math, re, unicodedata
from fastapi import FastAPI, Request, HTTPException, Query
from fastapi.responses import JSONResponse, RedirectResponse

HERE = os.path.dirname(os.path.abspath(__file__))
SNAP = os.environ.get("SNAPSHOT_DIR", os.path.join(os.path.dirname(HERE), "snapshot"))


def load(name, default=None):
    p = os.path.join(SNAP, name + ".json")
    try:
        with open(p, encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        return default


CATALOG = load("catalog", [])
TAGS = load("tags", {})
PEOPLE = load("people", {})
POOLS = load("pools", {})
META = load("meta", {})
COLD = load("coldstart", [])
INDEX = load("index", {})
INV_GENRE = INDEX.get("genre", {})
INV_DIM = INDEX.get("dim", {})
INV_DEC = INDEX.get("dec", {})
INV_NAME_EXACT = INDEX.get("name_exact", {})
INV_NAME_P2 = INDEX.get("name_p2", {})

BY_ID = {m["tmdb_id"]: m for m in CATALOG}
DOMAIN_NAME = {int(d["id"]): d["name"] for d in META.get("domains", [])}
DIM_EXPERIENCE = list(META.get("experience", {}).keys())

app = FastAPI(title="影视荐 Cloud API")


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


def brief(m):
    pp = m.get("poster_path")
    return {
        "id": m["tmdb_id"], "title": m.get("title_cn") or m.get("title_orig"),
        "title_orig": m.get("title_orig"), "year": m.get("year"),
        "domain": m.get("domain"), "domain_name": DOMAIN_NAME.get(m.get("domain"), ""),
        "vote_avg": round(m.get("vote_avg") or 0, 1), "vote_count": m.get("vote_count"),
        "douban": m.get("douban_score"), "genres": sorted(m.get("_gs") or []),
        "poster": f"/posters/w342/{pp.replace('/', '_')}" if pp else None,
        "runtime": m.get("runtime"),
    }


# ---------- 用户态：本地开发用内存，部署时改 D1/KV ----------
_USERS, _MARKS = {}, {}


@app.post("/v1/auth/auto-register")
def auto_register():
    import uuid
    uid = "u" + uuid.uuid4().hex[:10]
    aid = "YJ" + uuid.uuid4().hex[:8].upper()
    _USERS[uid] = aid
    _MARKS[uid] = {}
    return {"user_id": uid, "auto_id": aid, "username": "观影者" + aid[-4:]}


@app.get("/v1/coldstart/batch")
def coldstart_batch(user_id: str = Query(...), batch_no: int = 1, limit: int = 10):
    answered = _MARKS.get(user_id, {})
    items = [c for c in COLD if c["id"] not in answered]
    by_dom = {}
    for c in items:
        by_dom.setdefault(c["domain"], []).append(c)
    mixed = []
    order = sorted(by_dom, key=lambda d: -len(by_dom[d]))
    while any(by_dom.values()) and len(mixed) < limit:
        for d in order:
            if by_dom[d] and len(mixed) < limit:
                mixed.append(by_dom[d].pop(0))
    eff = sum(1 for s in answered.values() if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    done = sum(1 for s in answered.values() if s.get("scene") == "coldstart")
    return {"items": mixed, "effective_count": eff, "answered": done, "early_stop": eff >= 10}


@app.post("/v1/coldstart/answer")
def coldstart_answer(a: dict):
    marks = _MARKS.setdefault(a["user_id"], {})
    marks[a["movie_id"]] = {"state": a["state"], "scene": "coldstart"}
    eff = sum(1 for s in marks.values() if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    return {"ok": True, "effective_count": eff, "early_stop": eff >= 10}


# ---------- 12 宫格：只读候选池，O(900) ----------
STATE_W = {"want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
DIM_W = {"题材": 1.0, "题材子类": 0.7, "年代": 0.35, "节奏": 0.45, "基调": 0.5,
         "情绪反应": 0.5, "场面": 0.4, "叙事": 0.4, "深度": 0.35, "尺度": 0.2, "热度": 0.2}


@app.get("/v1/home/grid")
def home_grid(user_id: str = Query(...)):
    marks = _MARKS.get(user_id, {})
    prof = {}
    dom_pos = {}
    for mid, rec in marks.items():
        w = STATE_W.get(rec["state"])
        m = BY_ID.get(mid)
        if not w or not m:
            continue
        dom_pos[m["domain"]] = dom_pos.get(m["domain"], 0) + max(w, 0)
        for dim, codes in TAGS.get(str(mid), TAGS.get(mid, {})).items():
            for c in codes:
                prof[(m["domain"], dim, c)] = prof.get((m["domain"], dim, c), 0) + w * DIM_W.get(dim, 0.3)
    total = sum(dom_pos.values()) or 1
    share = {d: v / total for d, v in dom_pos.items()}
    liked = [m for m, r in marks.items() if r["state"] in ("want_watch", "watched")]

    scored = []
    for d, pool in POOLS.items():
        for p in pool:
            if p["id"] in marks:
                continue
            aff = 0.0
            for dim, codes in p.get("tags", {}).items():
                for c in codes:
                    aff += prof.get((int(d), dim, c), 0)
            base = math.tanh(aff / 2.2)
            scored.append((0.62 * base + 0.38 * p["s"], base, p))
    scored.sort(key=lambda x: -x[0])

    quota = {int(d): max(1, round(10 * w)) for d, w in (share or {5: 1.0}).items()}
    fixed, genre_cnt = [], {}
    for sc, aff, p in scored:
        if len(fixed) >= 10:
            break
        d = int(next((k for k, v in POOLS.items() if p in v), 5))
        genres = set(p.get("t") or []) - {"剧情"}
        if quota.get(d, 0) > 0 and not any(genre_cnt.get(g, 0) >= 3 for g in genres):
            fixed.append((sc, aff, p)); quota[d] -= 1
            for g in genres:
                genre_cnt[g] = genre_cnt.get(g, 0) + 1
    items = []
    for i, (sc, aff, p) in enumerate(fixed):
        m = BY_ID.get(p["id"])
        if not m:
            continue
        b = brief(m)
        b["slot"] = "稳推" if i < 10 else "精选"
        b["match"] = round(min(max(aff + 0.5, 0), 1) * 100)
        b["reason"] = "匹配你的口味偏好" if prof else "高分精品 · 热门之作"
        items.append(b)
    # 探索 2 部：未命中画像的高分片
    seen = {x["id"] for x in items}
    for sc, aff, p in scored:
        if len(items) >= 12:
            break
        if p["id"] in seen or abs(aff) > 0.2:
            continue
        m = BY_ID.get(p["id"])
        if not m:
            continue
        b = brief(m); b["slot"] = "探索"; b["match"] = 50
        b["reason"] = "高分精品 · 你的口味边缘"
        items.append(b); seen.add(p["id"])
    return {"items": items[:12], "profile_size": len(prof)}


@app.post("/v1/marks")
def set_mark(m: dict):
    marks = _MARKS.setdefault(m["user_id"], {})
    if m.get("state") is None:
        marks.pop(m["movie_id"], None)
    else:
        marks[m["movie_id"]] = {"state": m["state"], "scene": m.get("scene", "detail")}
    return {"ok": True}


@app.get("/v1/user/marks")
def get_marks(user_id: str):
    return [{"movie_id": k, "state": v["state"], "scene": v.get("scene")}
            for k, v in _MARKS.get(user_id, {}).items()]


@app.get("/v1/user/list")
def user_list(user_id: str, type: str = "watchlist", limit: int = 120):
    want = "want_watch" if type == "watchlist" else "watched"
    ids = [k for k, v in _MARKS.get(user_id, {}).items() if v["state"] == want]
    return {"items": [brief(BY_ID[m]) for m in ids if m in BY_ID][:limit], "total": len(ids)}


@app.get("/v1/movies/{mid}")
def detail(mid: int, user_id: str = ""):
    m = BY_ID.get(mid)
    if not m:
        raise HTTPException(404)
    out = brief(m)
    out.update({"overview": m.get("overview"), "tags": TAGS.get(str(mid), TAGS.get(mid, {})),
                "quality_tier": m.get("quality_tier"), "directors": [], "cast": []})
    if user_id:
        rec = _MARKS.get(user_id, {}).get(mid)
        out["my_state"] = rec["state"] if rec else None
    return out


# ---------- 筛选：本地小库可用，大库应走 R2 预计算分片 ----------
def _candidate_ids(f):
    """倒排索引求候选交集：多条件取最小集合后过滤，避免全表扫描"""
    sets = []
    if f.get("genres"):
        for g in f["genres"]:
            sets.append(set(INV_GENRE.get(g, [])))
    if f.get("decades"):
        sets.append(set().union(*[set(INV_DEC.get(d, [])) for d in f["decades"]]) if f["decades"] else set())
    for dim, vals in (f.get("dims") or {}).items():
        if vals:
            sets.append(set().union(*[set(INV_DIM.get(dim + "|" + v, [])) for v in vals]))
    if sets:
        ids = set.intersection(*sets) if len(sets) > 1 else sets[0]
    else:
        ids = None  # 无条件 → 后续用预排序列表
    return ids


@app.post("/v1/filter/query")
def filter_query(f: dict):
    ids = _candidate_ids(f)
    if ids is not None:
        rows = [BY_ID[i] for i in ids if i in BY_ID]
    else:
        rows = CATALOG
    lo, hi = f.get("score_min", 0), f.get("score_max", 10)
    if lo > 0 or hi < 10:
        rows = [m for m in rows if lo <= (m["_score"] or 0) <= hi]
    if f.get("domains"):
        rows = [m for m in rows if m["domain"] in f["domains"]]
    sort = f.get("sort", "mix")
    key = {"score": lambda m: -m["_score"], "year": lambda m: -(m["year"] or 0),
           "hot": lambda m: -(m["vote_count"] or 0)}.get(sort, lambda m: -(0.55*(m["douban_score"] or 0) + 0.45*(m["vote_avg"] or 0)))
    rows = sorted(rows, key=key)
    off, lim = f.get("offset", 0), f.get("limit", 60)
    return {"items": [brief(m) for m in rows[off:off+lim]], "total": len(rows),
            "has_more": off + lim < len(rows)}


@app.post("/v1/filter/facets")
def filter_facets(f: dict):
    g = META.get("gdist", {})
    out = {"题材": {}, "题材子类": {}, "域": {}, "年代": {}, "体验": {}, "total": META.get("total", 0)}
    for k, v in g.items():
        dim, code = k.split("|", 1)
        if dim == "题材":
            out["题材"][code] = v
        elif dim == "域":
            out["域"][code] = v
        elif dim == "年代":
            out["年代"][code] = v
    for code, n in META.get("subdist", {}).items():
        out["题材子类"][code] = n
    for dim, vals in META.get("experience", {}).items():
        out["体验"][dim] = {v["code"]: v["n"] for v in vals}
    return out


@app.get("/v1/search")
def search(q: str, limit: int = 24):
    qq = norm(q)
    exact_ids = INV_NAME_EXACT.get(qq, [])
    # 2 字前缀粗筛 → 再精确包含判断（避免每次遍历 21k）
    prefix_ids = INV_NAME_P2.get(qq[:2], []) if len(qq) >= 2 else []
    title_set = set(prefix_ids) - set(exact_ids)
    exact = [BY_ID[i] for i in exact_ids if i in BY_ID]
    title = []
    for i in title_set:
        m = BY_ID.get(i)
        if not m:
            continue
        if qq in m["_n_cn"] or (m["_n_orig"] and qq in m["_n_orig"]):
            title.append(m)
    people = []
    ql = q.strip().lower()
    for name, rec in PEOPLE.items():
        if ql in name.lower():
            for mid in rec["m"][:limit]:
                if mid in BY_ID:
                    people.append({**brief(BY_ID[mid]), "who": f"{rec['r']} · {name}"})
            if len(people) >= limit:
                break
    rank = lambda rs: sorted(rs, key=lambda m: (-m["_score"], -(m["vote_count"] or 0)))[:limit]
    return {"exact": [brief(m) for m in rank(exact)], "title": [brief(m) for m in rank(title)],
            "people": people[:limit], "keyword": [], "query": q}


@app.get("/v1/meta/filter-options")
def filter_options():
    return {"genres": sorted({g for m in CATALOG for g in m["_gs"]}),
            "subs": {}, "domains": META.get("domains", []),
            "decades": META.get("decades", []),
            "experience": META.get("experience", {}), "counts": META.get("counts", {})}


@app.get("/health")
def health():
    return {"ok": True, "catalog": len(CATALOG), "pools": sum(len(v) for v in POOLS.values())}
