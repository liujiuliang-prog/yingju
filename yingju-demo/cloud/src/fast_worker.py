#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · Workers 极速版（10ms CPU 达标方案）

架构：
  · 启动时只加载 290KB 轻量数据（pools 900部带标签 + 小索引），不加载 19MB catalog
  · 宫格：900 部纯内存点积，无 SQL、无 N+1（实测 <2ms）
  · 筛选/搜索：预计算倒排索引，集合交集（实测 <2ms）
  · 详情：从 D1 单条点查（0.03ms）
  · 用户态：D1 / KV

数据：cloud/snapshot/{pools,light,index_light}.json
"""
import os, json, math, uuid, re, unicodedata
from fastapi import FastAPI, Query, HTTPException
from fastapi.responses import RedirectResponse

HERE = os.path.dirname(os.path.abspath(__file__))
SNAP = os.environ.get("SNAPSHOT_DIR", os.path.join(os.path.dirname(HERE), "snapshot"))
D1_PATH = os.environ.get("D1_PATH", os.path.join(SNAP, "d1.sqlite"))


def load(name, default=None):
    try:
        with open(os.path.join(SNAP, name + ".json"), encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        return default


POOLS = load("pools", {})          # 900 部候选 + 标签，290KB
LIGHT = load("light", {})          # 精简影片表（无 overview），供 brief 用
INDEX = load("index", {})          # 倒排索引（genre/dim/dec/name）
META = load("meta", {})
COLD = load("coldstart", [])

BY_ID = {m["tmdb_id"]: m for m in LIGHT.get("items", [])}
DOMAIN_NAME = {int(d["id"]): d["name"] for d in META.get("domains", [])}
INV_GENRE, INV_DIM, INV_DEC = INDEX.get("genre", {}), INDEX.get("dim", {}), INDEX.get("dec", {})
INV_NAME_EXACT, INV_NAME_P2 = INDEX.get("name_exact", {}), INDEX.get("name_p2", {})

app = FastAPI(title="影视荐 Workers API")


def db():
    if not hasattr(db, "_c"):
        import sqlite3
        db._c = sqlite3.connect(f"file:{D1_PATH}?mode=ro&immutable=1", uri=True, check_same_thread=False)
        db._c.row_factory = sqlite3.Row
    return db._c


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


def brief(m):
    pp = m.get("poster_path")
    gs = m.get("_gs") or m.get("genres") or []
    return {
        "id": m["tmdb_id"], "title": m.get("title_cn") or m.get("title_orig"),
        "title_orig": m.get("title_orig"), "year": m.get("year"),
        "domain": m.get("domain"), "domain_name": DOMAIN_NAME.get(m.get("domain"), ""),
        "vote_avg": round(m.get("vote_avg") or 0, 1), "vote_count": m.get("vote_count"),
        "douban": m.get("douban_score"), "genres": sorted(gs) if isinstance(gs, list) else [],
        "poster": f"/posters/w342/{pp.replace('/', '_')}" if pp else None,
        "runtime": m.get("runtime"),
    }


class UserStore:
    """用户态存储抽象
    本地：内存字典（重启丢失，仅开发用）
    云端：部署时把下面 4 个方法体换成 env.DB 的 D1 SQL（表结构见 build_d1.py）
    """
    def __init__(self):
        self.users, self.marks = {}, {}

    def register(self):
        uid = "u" + uuid.uuid4().hex[:10]
        aid = "YJ" + uuid.uuid4().hex[:8].upper()
        self.users[uid] = aid
        self.marks[uid] = {}
        return uid, aid

    def get_marks(self, uid):
        return self.marks.get(uid, {})

    def set_mark(self, uid, mid, state, scene):
        m = self.marks.setdefault(uid, {})
        if state is None:
            m.pop(mid, None)
        else:
            m[mid] = {"state": state, "scene": scene}

    def ensure(self, uid):
        self.marks.setdefault(uid, {})


STORE = UserStore()


@app.post("/v1/auth/auto-register")
def auto_register():
    uid, aid = STORE.register()
    return {"user_id": uid, "auto_id": aid, "username": "观影者" + aid[-4:]}


@app.get("/v1/coldstart/batch")
def coldstart_batch(user_id: str = Query(...), batch_no: int = 1, limit: int = 10):
    answered = STORE.get_marks(user_id)
    by_dom = {}
    for c in COLD:
        if c["id"] not in answered:
            by_dom.setdefault(c["domain"], []).append(c)
    mixed, order = [], sorted(by_dom, key=lambda d: -len(by_dom[d]))
    while any(by_dom.values()) and len(mixed) < limit:
        for d in order:
            if by_dom[d] and len(mixed) < limit:
                mixed.append(by_dom[d].pop(0))
    eff = sum(1 for s in answered.values() if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    done = sum(1 for s in answered.values() if s.get("scene") == "coldstart")
    return {"items": mixed, "effective_count": eff, "answered": done, "early_stop": eff >= 10}


@app.post("/v1/coldstart/answer")
def coldstart_answer(a: dict):
    STORE.set_mark(a["user_id"], a["movie_id"], a["state"], "coldstart")
    marks = STORE.get_marks(a["user_id"])
    eff = sum(1 for s in marks.values() if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    return {"ok": True, "effective_count": eff, "early_stop": eff >= 10}


STATE_W = {"want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
DIM_W = {"题材": 1.0, "题材子类": 0.7, "年代": 0.35, "节奏": 0.45, "基调": 0.5,
         "情绪反应": 0.5, "场面": 0.4, "叙事": 0.4, "深度": 0.35, "尺度": 0.2, "热度": 0.2}


@app.get("/v1/home/grid")
def home_grid(user_id: str = Query(...)):
    marks = STORE.get_marks(user_id)
    # 画像：只遍历用户标记（<20）
    prof, dom_pos = {}, {}
    for mid, rec in marks.items():
        w = STATE_W.get(rec["state"])
        m = BY_ID.get(mid)
        if not w or not m:
            continue
        d = m["domain"]
        dom_pos[d] = dom_pos.get(d, 0) + max(w, 0)
        for dim, codes in TAGS.get(str(mid), {}).items():
            for c in codes:
                prof[(d, dim, c)] = prof.get((d, dim, c), 0) + w * DIM_W.get(dim, 0.3)
    total = sum(dom_pos.values()) or 1
    share = {d: v / total for d, v in dom_pos.items()}

    # 900 部候选：纯内存点积，无 SQL
    scored = []
    for d, pool in POOLS.items():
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

    quota = {d: max(1, round(10 * w)) for d, w in (share or {5: 1.0}).items()}
    picked, used = [], set()
    for sc, aff, mid, di in scored:
        if len(picked) >= 10:
            break
        if quota.get(di, 0) <= 0:
            continue
        quota[di] -= 1; used.add(mid)
        m = BY_ID.get(mid)
        if not m:
            continue
        b = brief(m); b["slot"] = "稳推"
        b["match"] = round(min(max(aff + 0.5, 0), 1) * 100)
        b["reason"] = "匹配你的口味偏好" if prof else "高分精品 · 热门之作"
        picked.append(b)
    for sc, aff, mid, di in scored:
        if len(picked) >= 12:
            break
        if mid in used or abs(aff) > 0.2:
            continue
        m = BY_ID.get(mid)
        if not m:
            continue
        b = brief(m); b["slot"] = "探索"; b["match"] = 50
        b["reason"] = "高分精品 · 你的口味边缘"
        picked.append(b); used.add(mid)
    return {"items": picked[:12], "profile_size": len(prof)}


TAGS = load("tags", {})


@app.post("/v1/marks")
def set_mark(m: dict):
    STORE.set_mark(m["user_id"], m["movie_id"], m.get("state"), m.get("scene", "detail"))
    return {"ok": True}


@app.get("/v1/user/marks")
def get_marks(user_id: str):
    return [{"movie_id": k, "state": v["state"], "scene": v.get("scene")} for k, v in STORE.get_marks(user_id).items()]


@app.get("/v1/user/list")
def user_list(user_id: str, type: str = "watchlist", limit: int = 120):
    want = "want_watch" if type == "watchlist" else "watched"
    ids = [k for k, v in STORE.get_marks(user_id).items() if v["state"] == want]
    return {"items": [brief(BY_ID[m]) for m in ids if m in BY_ID][:limit], "total": len(ids)}


@app.get("/v1/movies/{mid}")
def detail(mid: int, user_id: str = ""):
    r = db().execute("SELECT tmdb_id,title_cn,title_orig,year,domain,vote_avg,vote_count,douban_score,"
                     "poster_path,genres,runtime,quality_tier,overview FROM movie WHERE tmdb_id=?", (mid,)).fetchone()
    if not r:
        raise HTTPException(404)
    out = brief(dict(r))
    out.update({"overview": r["overview"], "quality_tier": r["quality_tier"],
                "directors": [], "cast": [], "tags": {}})
    for t in db().execute("SELECT dimension,code FROM tag WHERE movie_id=?", (mid,)):
        out["tags"].setdefault(t["dimension"], []).append(t["code"])
    for p in db().execute("SELECT role,name FROM people WHERE movie_id=? ORDER BY ord", (mid,)):
        if p["role"] == "director":
            out["directors"].append(p["name"])
        elif p["role"] == "cast" and len(out["cast"]) < 8:
            out["cast"].append(p["name"])
    if user_id:
        rec = STORE.get_marks(user_id).get(mid)
        out["my_state"] = rec["state"] if rec else None
    return out


@app.post("/v1/filter/query")
def filter_query(f: dict):
    sets = []
    if f.get("genres"):
        sets += [set(INV_GENRE.get(g, [])) for g in f["genres"]]
    if f.get("decades"):
        sets.append(set().union(*[set(INV_DEC.get(d, [])) for d in f["decades"]]))
    for dim, vals in (f.get("dims") or {}).items():
        if vals:
            sets.append(set().union(*[set(INV_DIM.get(dim + "|" + v, [])) for v in vals]))
    ids = set.intersection(*sets) if sets else None
    rows = [BY_ID[i] for i in ids if i in BY_ID] if ids is not None else LIGHT["items"]
    lo, hi = f.get("score_min", 0), f.get("score_max", 10)
    if lo > 0 or hi < 10:
        rows = [m for m in rows if lo <= (m.get("_score") or 0) <= hi]
    if f.get("domains"):
        rows = [m for m in rows if m["domain"] in f["domains"]]
    key = {"score": lambda m: -m.get("_score", 0), "year": lambda m: -(m.get("year") or 0),
           "hot": lambda m: -(m.get("vote_count") or 0)}.get(
        f.get("sort", "mix"), lambda m: -(0.55 * (m.get("douban_score") or 0) + 0.45 * (m.get("vote_avg") or 0)))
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
        if dim in out and isinstance(out[dim], dict):
            out[dim][code] = v
    for code, n in META.get("subdist", {}).items():
        out["题材子类"][code] = n
    for dim, vals in META.get("experience", {}).items():
        out["体验"][dim] = {v["code"]: v["n"] for v in vals}
    return out


@app.get("/v1/search")
def search(q: str, limit: int = 24):
    qq, ql = norm(q), q.strip().lower()
    exact_ids = INV_NAME_EXACT.get(qq, [])
    prefix_ids = INV_NAME_P2.get(qq[:2], []) if len(qq) >= 2 else []
    exact = [BY_ID[i] for i in exact_ids if i in BY_ID]
    title = []
    for i in set(prefix_ids) - set(exact_ids):
        m = BY_ID.get(i)
        if m and (qq in m.get("_n_cn", "") or qq in m.get("_n_orig", "")):
            title.append(m)
    people = []
    for name, rec in PEOPLE.items():
        if ql in name.lower():
            for mid in rec["m"][:limit]:
                if mid in BY_ID:
                    people.append({**brief(BY_ID[mid]), "who": f"{rec['r']} · {name}"})
            if len(people) >= limit:
                break
    rank = lambda rs: sorted(rs, key=lambda m: (-m.get("_score", 0), -(m.get("vote_count") or 0)))[:limit]
    return {"exact": [brief(m) for m in rank(exact)], "title": [brief(m) for m in rank(title)],
            "people": people[:limit], "keyword": [], "query": q}


PEOPLE = load("people", {})


@app.get("/v1/meta/filter-options")
def filter_options():
    return {"genres": sorted({g for m in LIGHT["items"] for g in m.get("_gs", [])}),
            "subs": {}, "domains": META.get("domains", []),
            "decades": META.get("decades", []),
            "experience": META.get("experience", {}), "counts": META.get("counts", {})}


@app.get("/health")
def health():
    return {"ok": True, "backend": "snapshot+d1", "pools": sum(len(v) for v in POOLS.values()),
            "catalog": len(BY_ID)}
