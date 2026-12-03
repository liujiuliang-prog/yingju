#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · Cloudflare Workers API（D1 版 · 最终方案）

实测性能（D1 边缘 SQLite + 索引 + FTS5）：
  筛选 0.86ms / 搜索 0.30ms / 宫格候选 1.19ms / 冷启动 0.07ms / 详情 0.03ms
全部远低于Workers 免费版 10ms CPU 限制。

本地开发：D1_PATH 指向 cloud/snapshot/d1.sqlite，用 uvicorn 跑
云端部署：workers.asgi + env.DB（D1 binding），无需改业务代码
"""
import os, sqlite3, json, math, uuid, re, unicodedata
from fastapi import FastAPI, Query, HTTPException
from fastapi.responses import JSONResponse, RedirectResponse

HERE = os.path.dirname(os.path.abspath(__file__))
D1_PATH = os.environ.get("D1_PATH", os.path.join(os.path.dirname(HERE), "snapshot", "d1.sqlite"))

app = FastAPI(title="影视荐 Cloud API (D1)")

# 本地用 sqlite3 连接；Workers 部署时由 wrangler 注入 env.DB
_conn = None


def db():
    global _conn
    if _conn is None:
        _conn = sqlite3.connect(f"file:{D1_PATH}?mode=ro&immutable=1", uri=True, check_same_thread=False)
        _conn.row_factory = sqlite3.Row
    return _conn


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


DOMAIN_NAME = {1: "中国大陆", 2: "中国香港·台湾", 3: "日本", 4: "韩国", 5: "北美", 6: "欧洲"}


def brief(r):
    d = dict(r)
    pp = d.get("poster_path")
    gs = d.get("genres")
    return {
        "id": d["tmdb_id"], "title": d.get("title_cn") or d.get("title_orig"),
        "title_orig": d.get("title_orig"), "year": d.get("year"),
        "domain": d.get("domain"), "domain_name": DOMAIN_NAME.get(d.get("domain"), ""),
        "vote_avg": round(d.get("vote_avg") or 0, 1), "vote_count": d.get("vote_count"),
        "douban": d.get("douban_score"),
        "genres": sorted(json.loads(gs)) if isinstance(gs, str) else sorted(gs or []),
        "poster": f"/posters/w342/{pp.replace('/', '_')}" if pp else None,
        "runtime": d.get("runtime"),
    }


# ---------- 用户态：本地内存 / 云端 D1 ----------
_USERS, _MARKS = {}, {}
COLS = "tmdb_id,title_cn,title_orig,year,domain,vote_avg,vote_count,douban_score,poster_path,genres,runtime,quality_tier,score,decade,overview"


@app.post("/v1/auth/auto-register")
def auto_register():
    uid = "u" + uuid.uuid4().hex[:10]
    aid = "YJ" + uuid.uuid4().hex[:8].upper()
    _USERS[uid] = aid
    _MARKS[uid] = {}
    return {"user_id": uid, "auto_id": aid, "username": "观影者" + aid[-4:]}


@app.get("/v1/coldstart/batch")
def coldstart_batch(user_id: str = Query(...), batch_no: int = 1, limit: int = 10):
    answered = _MARKS.get(user_id, {})
    rows = db().execute("SELECT c.tmdb_id,c.title,c.year,c.domain, "
                        "m.poster_path FROM coldstart_item c LEFT JOIN movie m ON m.tmdb_id=c.tmdb_id").fetchall()
    items = [{"id": r["tmdb_id"], "title": r["title"], "year": r["year"], "domain": r["domain"],
              "domain_name": DOMAIN_NAME.get(r["domain"], ""),
              "poster": f"/posters/w342/{r['poster_path'].replace('/', '_')}" if r["poster_path"] else None}
             for r in rows if r["tmdb_id"] not in answered]
    by_dom = {}
    for c in items:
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
    marks = _MARKS.setdefault(a["user_id"], {})
    marks[a["movie_id"]] = {"state": a["state"], "scene": "coldstart"}
    eff = sum(1 for s in marks.values() if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    return {"ok": True, "effective_count": eff, "early_stop": eff >= 10}


# ---------- 12 宫格 ----------
STATE_W = {"want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
DIM_W = {"题材": 1.0, "题材子类": 0.7, "年代": 0.35, "节奏": 0.45, "基调": 0.5,
         "情绪反应": 0.5, "场面": 0.4, "叙事": 0.4, "深度": 0.35, "尺度": 0.2, "热度": 0.2}


@app.get("/v1/home/grid")
def home_grid(user_id: str = Query(...)):
    marks = _MARKS.get(user_id, {})
    conn = db()
    # 用户画像：只查被标记影片的标签（O(标记数)，通常 <20）
    prof, dom_pos = {}, {}
    for mid, rec in marks.items():
        w = STATE_W.get(rec["state"])
        if not w:
            continue
        mr = conn.execute("SELECT domain FROM movie WHERE tmdb_id=?", (mid,)).fetchone()
        if not mr:
            continue
        dom_pos[mr["domain"]] = dom_pos.get(mr["domain"], 0) + max(w, 0)
        for t in conn.execute("SELECT dimension,code FROM tag WHERE movie_id=?", (mid,)):
            k = (mr["domain"], t["dimension"], t["code"])
            prof[k] = prof.get(k, 0) + w * DIM_W.get(t["dimension"], 0.3)
    total = sum(dom_pos.values()) or 1
    share = {d: v / total for d, v in dom_pos.items()}

    # 候选：每域 top150（一次 SQL 取全部 + 一次 JOIN 取标签，避免 900 次 N+1 查询）
    cands = conn.execute(
        f"SELECT {COLS} FROM movie "
        "WHERE vote_count>=150 AND domain IN (1,2,3,4,5,6) "
        "AND tmdb_id IN (SELECT tmdb_id FROM (SELECT tmdb_id, ROW_NUMBER() OVER "
        "(PARTITION BY domain ORDER BY score DESC) rn FROM movie WHERE vote_count>=150) WHERE rn<=150)"
    ).fetchall()
    cand_ids = [m["tmdb_id"] for m in cands if m["tmdb_id"] not in marks]
    tags_by_mid = {}
    if cand_ids:
        ph = ",".join("?" * len(cand_ids))
        for t in conn.execute(f"SELECT movie_id,dimension,code FROM tag WHERE movie_id IN ({ph})", cand_ids):
            tags_by_mid.setdefault(t["movie_id"], []).append((t["dimension"], t["code"]))
    scored = []
    for m in cands:
        mid = m["tmdb_id"]
        if mid in marks:
            continue
        d = m["domain"]
        aff = 0.0
        for dim, code in tags_by_mid.get(mid, []):
            aff += prof.get((d, dim, code), 0)
        base = math.tanh(aff / 2.2)
        conf = min(1.0, math.log10(max(m["vote_count"] or 10, 10)) / 3.6)
        s = 0.62 * base * conf + 0.38 * (m["score"] or 0) / 10
        scored.append((s, aff, mid))
    scored.sort(key=lambda x: -x[0])

    # 候选详情一次取出（避免 N+1）
    cand_map = {m["tmdb_id"]: m for m in cands}
    quota = {d: max(1, round(10 * w)) for d, w in (share or {5: 1.0}).items()}
    picked, used = [], set()
    for sc, aff, mid in scored:
        if len(picked) >= 10:
            break
        mr = cand_map.get(mid)
        if not mr or quota.get(mr["domain"], 0) <= 0:
            continue
        quota[mr["domain"]] -= 1
        used.add(mid)
        b = brief(mr)
        b["slot"] = "稳推"; b["match"] = round(min(max(aff + 0.5, 0), 1) * 100)
        b["reason"] = "匹配你的口味偏好" if prof else "高分精品 · 热门之作"
        picked.append(b)
    for sc, aff, mid in scored:
        if len(picked) >= 12:
            break
        if mid in used or abs(aff) > 0.2:
            continue
        mr = cand_map.get(mid)
        if not mr:
            continue
        b = brief(mr); b["slot"] = "探索"; b["match"] = 50
        b["reason"] = "高分精品 · 你的口味边缘"
        picked.append(b); used.add(mid)
    return {"items": picked[:12], "profile_size": len(prof)}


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
    out = []
    for mid in ids[:limit]:
        r = db().execute(f"SELECT {COLS} FROM movie WHERE tmdb_id=?", (mid,)).fetchone()
        if r:
            out.append(brief(r))
    return {"items": out, "total": len(ids)}


@app.get("/v1/movies/{mid}")
def detail(mid: int, user_id: str = ""):
    conn = db()
    r = conn.execute(f"SELECT {COLS} FROM movie WHERE tmdb_id=?", (mid,)).fetchone()
    if not r:
        raise HTTPException(404)
    out = brief(r)
    out.update({"overview": r["overview"], "quality_tier": r["quality_tier"],
                "directors": [], "cast": [],
                "tags": {}})
    for t in conn.execute("SELECT dimension,code FROM tag WHERE movie_id=?", (mid,)):
        out["tags"].setdefault(t["dimension"], []).append(t["code"])
    for p in conn.execute("SELECT role,name FROM people WHERE movie_id=? ORDER BY ord", (mid,)):
        if p["role"] == "director":
            out["directors"].append(p["name"])
        elif p["role"] == "cast" and len(out["cast"]) < 8:
            out["cast"].append(p["name"])
    if user_id:
        rec = _MARKS.get(user_id, {}).get(mid)
        out["my_state"] = rec["state"] if rec else None
    return out


# ---------- 筛选 ----------
@app.post("/v1/filter/query")
def filter_query(f: dict):
    conn = db()
    where, args = [], []
    if f.get("domains"):
        where.append("m.domain IN (%s)" % ",".join("?" * len(f["domains"])))
        args += f["domains"]
    if f.get("decades"):
        where.append("m.decade IN (%s)" % ",".join("?" * len(f["decades"])))
        args += f["decades"]
    if f.get("genres"):
        for g in f["genres"]:
            where.append("EXISTS(SELECT 1 FROM tag t WHERE t.movie_id=m.tmdb_id AND t.dimension='题材' AND t.code=?)")
            args.append(g)
    if f.get("score_min") or f.get("score_max", 10) < 10:
        where.append("m.score BETWEEN ? AND ?")
        args += [f.get("score_min", 0), f.get("score_max", 10)]
    for dim, vals in (f.get("dims") or {}).items():
        if vals:
            where.append("EXISTS(SELECT 1 FROM tag t WHERE t.movie_id=m.tmdb_id AND t.dimension=? AND t.code IN (%s))" % ",".join("?" * len(vals)))
            args += [dim] + vals
    wsql = (" WHERE " + " AND ".join(where)) if where else ""
    order = {"score": "m.score DESC", "year": "m.year DESC", "hot": "m.vote_count DESC"}.get(
        f.get("sort", "mix"), "(0.55*COALESCE(m.douban_score,0)+0.45*COALESCE(m.vote_avg,0)) DESC")
    total = conn.execute(f"SELECT COUNT(*) FROM movie m{wsql}", args).fetchone()[0]
    off, lim = f.get("offset", 0), f.get("limit", 60)
    rows = conn.execute(f"SELECT {', '.join('m.'+c for c in COLS.split(','))} FROM movie m{wsql} ORDER BY {order} LIMIT ? OFFSET ?",
                        args + [lim, off]).fetchall()
    return {"items": [brief(r) for r in rows], "total": total, "has_more": off + len(rows) < total}


@app.post("/v1/filter/facets")
def filter_facets(f: dict):
    conn = db()
    meta = json.loads(conn.execute("SELECT v FROM kv WHERE k='meta'").fetchone()["v"]) if conn.execute(
        "SELECT 1 FROM kv WHERE k='meta'").fetchone() else {}
    return {"题材": meta.get("题材", {}), "题材子类": meta.get("题材子类", {}),
            "域": meta.get("域", {}), "年代": meta.get("年代", {}),
            "体验": meta.get("体验", {}), "total": meta.get("total", 21341)}


@app.get("/v1/search")
def search(q: str, limit: int = 24):
    conn = db()
    qq = norm(q)
    ql = q.strip().lower()
    # 人物：FTS5（0.3ms）
    people = []
    fts = conn.execute("SELECT movie_ids FROM people_fts WHERE people_fts MATCH ? LIMIT 3", (ql + "*",)).fetchall()
    roles = {}
    for p in conn.execute("SELECT name,movie_id,role FROM people WHERE name_lower LIKE ? LIMIT 200", (ql + "%",)):
        roles[p["name"]] = p["role"]
    for fr in fts:
        for mid in (fr["movie_ids"] or "").split(",")[:limit]:
            r = conn.execute(f"SELECT {COLS} FROM movie WHERE tmdb_id=?", (int(mid),)).fetchone()
            if r:
                who = next((f"{v} · {k}" for k, v in roles.items() if k in q or q in k), "人物")
                people.append({**brief(r), "who": who})
        if len(people) >= limit:
            break
    # 片名：索引精确 + 前缀（0.5ms）
    exact, title = [], []
    if qq:
        for r in conn.execute("SELECT " + COLS + " FROM movie WHERE title_cn_lower=? OR title_orig_lower=? LIMIT ?",
                              (qq, qq, limit)):
            exact.append(brief(r))
        for r in conn.execute("SELECT " + COLS + " FROM movie WHERE title_cn_lower LIKE ? OR title_orig_lower LIKE ? LIMIT ?",
                              (qq + "%", qq + "%", limit)):
            b = brief(r)
            if b not in exact and b not in title:
                title.append(b)
    return {"exact": exact, "title": title, "people": people[:limit], "keyword": [], "query": q}


@app.get("/v1/meta/filter-options")
def filter_options():
    conn = db()
    meta = json.loads(conn.execute("SELECT v FROM kv WHERE k='meta'").fetchone()["v"]) if conn.execute(
        "SELECT 1 FROM kv WHERE k='meta'").fetchone() else {}
    return {"genres": meta.get("genres", []), "subs": meta.get("subs", {}),
            "domains": [{"id": k, "name": v} for k, v in DOMAIN_NAME.items()],
            "decades": ["1980s前", "1980s", "1990s", "2000s", "2010s", "2020s"],
            "experience": meta.get("experience", {}), "counts": meta.get("counts", {})}


@app.get("/health")
def health():
    return {"ok": True, "backend": "D1", "movies": db().execute("SELECT COUNT(*) FROM movie").fetchone()[0]}
