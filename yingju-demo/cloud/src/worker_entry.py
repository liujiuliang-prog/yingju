#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 原生 Python Worker（无第三方依赖）

所有数据来自 KV 快照；用户态来自 D1。用普通 `wrangler deploy` 即可部署，
不需要 pywrangler / uv / FastAPI 打包。
"""
import hashlib
import json
import math
import re
import unicodedata
import uuid
from urllib.parse import parse_qs, urlsplit

from workers import Response, WorkerEntrypoint

TMDB_IMG = "https://image.tmdb.org/t/p/w342"
CACHE = {}
STATE_W = {"want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
DIM_W = {"题材": 1.0, "题材子类": 0.7, "年代": 0.35, "节奏": 0.45, "基调": 0.5,
         "情绪反应": 0.5, "场面": 0.4, "叙事": 0.4, "深度": 0.35, "尺度": 0.2, "热度": 0.2}


# ------------------------------------------------------------------ 数据层
def to_py(v):
    """Pyodide JsProxy → 原生 Python 对象。"""
    return v.to_py() if hasattr(v, "to_py") else v


async def kv_json(env, name):
    if name in CACHE:
        return CACHE[name]
    raw = await env.KV.get(name, "text")
    if raw is None:
        raise RuntimeError("KV 缺少快照：" + name)
    data = json.loads(to_py(raw))
    CACHE[name] = data
    return data


def _rows(res):
    res = to_py(res)
    if not res:
        return []
    if isinstance(res, dict):
        return list(res.get("results") or [])
    return list(getattr(res, "results", None) or [])


async def d1_all(env, sql, args=()):
    return _rows(await env.DB.prepare(sql).bind(*args).all())


async def d1_run(env, sql, args=()):
    return await env.DB.prepare(sql).bind(*args).run()


async def marks_of(env, uid):
    rows = await d1_all(env, "SELECT movie_id,state,scene FROM mark WHERE user_id=?", (uid,))
    return {int(r["movie_id"]): {"state": r["state"], "scene": r["scene"]} for r in rows}


async def set_mark(env, uid, mid, state, scene):
    mid = int(mid)
    if state is None:
        await d1_run(env, "DELETE FROM mark WHERE user_id=? AND movie_id=?", (uid, mid))
        return
    await d1_run(env,
        "INSERT INTO mark(user_id,movie_id,state,scene,created_at) VALUES(?,?,?,?,datetime('now')) "
        "ON CONFLICT(user_id,movie_id) DO UPDATE SET state=excluded.state, "
        "scene=excluded.scene, created_at=datetime('now')",
        (uid, mid, state, scene))
    if scene == "coldstart":
        await d1_run(env,
            "INSERT INTO answer_log(user_id,movie_id,state,created_at) "
            "VALUES(?,?,?,datetime('now'))", (uid, mid, state))


async def light_ctx(env):
    light = await kv_json(env, "light")
    meta = await kv_json(env, "meta")
    index = await kv_json(env, "index")
    tags = await kv_json(env, "tags")
    return light, meta, index, tags, {m["tmdb_id"]: m for m in light["items"]}


def poster_url(p):
    if not p:
        return None
    p = str(p)
    if p.startswith("http"):
        return p
    if p.startswith("/posters/"):
        return TMDB_IMG + "/" + p.split("/")[-1].lstrip("_")
    return TMDB_IMG + (p if p.startswith("/") else "/" + p)


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


def brief(m, dn=None):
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
        "domain_name": dn.get(m.get("domain"), "") if dn else "",
        "vote_avg": round(m.get("vote_avg") or 0, 1), "vote_count": m.get("vote_count"),
        "douban": m.get("douban_score"), "genres": sorted(gs) if isinstance(gs, list) else [],
        "poster": poster_url(m.get("poster_path")), "runtime": m.get("runtime"),
    }


def domain_names(meta):
    return {int(d["id"]): d["name"] for d in meta.get("domains", [])}


CORS = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization",
    "Access-Control-Max-Age": "86400",
}


def J(data, status=200):
    return Response.json(data, status=status, headers=CORS)


def OPTIONS():
    return Response("", status=204, headers=CORS)


# ------------------------------------------------------------------ 业务
def pw_encode(pw, salt=None):
    """轻量加盐摘要（Worker CPU 有限，不引入第三方库）。"""
    salt = salt or uuid.uuid4().hex[:12]
    h = hashlib.sha256((salt + "|" + pw).encode("utf-8")).hexdigest()
    for _ in range(800):
        h = hashlib.sha256((h + salt).encode("utf-8")).hexdigest()
    return salt + "$" + h


def pw_verify(pw, stored):
    if not stored or "$" not in stored:
        return False
    salt = stored.split("$", 1)[0]
    return pw_encode(pw, salt) == stored


def valid_username(name):
    s = str(name or "").strip()
    return 2 <= len(s) <= 20 and bool(re.fullmatch(r"[\w\u4e00-\u9fa5.-]+", s))


async def user_by_name(env, name):
    rows = await d1_all(env,
        "SELECT id,auto_id,username,password_hash,email,phone,calibrated FROM app_user "
        "WHERE username=? COLLATE NOCASE", (name,))
    return rows[0] if rows else None


async def new_session(env, uid):
    token = uuid.uuid4().hex + uuid.uuid4().hex[:8]
    await d1_run(env,
        "INSERT INTO session(token,user_id,created_at,expires_at) "
        "VALUES(?,?,datetime('now'),datetime('now','+180 day'))", (token, uid))
    return token


def auth_payload(r):
    return {"user_id": r["id"], "auto_id": r["auto_id"], "username": r["username"],
            "calibrated": int(r["calibrated"] or 0),
            "email": r["email"] or "", "phone": r["phone"] or ""}


async def auto_register(env):
    uid = "u" + uuid.uuid4().hex[:10]
    aid = "YJ" + uuid.uuid4().hex[:8].upper()
    name = "观影者" + aid[-4:]
    await d1_run(env, "INSERT INTO app_user(id,auto_id,username) VALUES(?,?,?)", (uid, aid, name))
    return J({"user_id": uid, "auto_id": aid, "username": name, "calibrated": 0, "guest": True})


async def register(env, b):
    name = str(b.get("username") or "").strip()
    pw = str(b.get("password") or "")
    pw2 = str(b.get("password2") or "")
    if not valid_username(name):
        return J({"error": "用户名需 2-20 位，仅限中英文、数字、点、横线"}, 400)
    if len(pw) < 6:
        return J({"error": "密码至少 6 位"}, 400)
    if pw != pw2:
        return J({"error": "两次输入的密码不一致"}, 400)
    if await user_by_name(env, name):
        return J({"error": "用户名已被占用"}, 409)
    uid = "u" + uuid.uuid4().hex[:10]
    aid = "YJ" + uuid.uuid4().hex[:8].upper()
    email = str(b.get("email") or "").strip()[:120]
    phone = str(b.get("phone") or "").strip()[:30]
    if email:
        dup = await d1_all(env, "SELECT id FROM app_user WHERE email=? LIMIT 1", (email,))
        if dup:
            return J({"error": "邮箱已被注册"}, 409)
    if phone:
        dup = await d1_all(env, "SELECT id FROM app_user WHERE phone=? LIMIT 1", (phone,))
        if dup:
            return J({"error": "手机号已被注册"}, 409)
    await d1_run(env,
        "INSERT INTO app_user(id,auto_id,username,password_hash,email,phone,calibrated) "
        "VALUES(?,?,?,?,?,?,0)", (uid, aid, name, pw_encode(pw), email, phone))
    token = await new_session(env, uid)
    return J({**auth_payload({"id": uid, "auto_id": aid, "username": name,
                              "calibrated": 0, "email": email, "phone": phone}),
              "token": token})


async def login(env, b):
    name = str(b.get("username") or "").strip()
    pw = str(b.get("password") or "")
    r = await user_by_name(env, name)
    if not r or not pw_verify(pw, r.get("password_hash") or ""):
        return J({"error": "用户名或密码错误"}, 401)
    token = await new_session(env, r["id"])
    return J({**auth_payload(r), "token": token})


async def session_user(env, token):
    rows = await d1_all(env,
        "SELECT u.id,u.auto_id,u.username,u.email,u.phone,u.calibrated "
        "FROM session s JOIN app_user u ON u.id=s.user_id "
        "WHERE s.token=? AND s.expires_at>datetime('now')", (token,))
    return rows[0] if rows else None


async def set_calibrated(env, uid, flag):
    await d1_run(env, "UPDATE app_user SET calibrated=? WHERE id=?", (1 if flag else 0, uid))
    return J({"ok": True, "calibrated": 1 if flag else 0})


async def profile(env, uid):
    r = await d1_all(env,
        "SELECT username,email,phone,calibrated,created_at FROM app_user WHERE id=?", (uid,))
    if not r:
        return J({"error": "用户不存在"}, 404)
    out = dict(r[0])
    out["calibrated"] = int(out.get("calibrated") or 0)
    out["marks"] = len(await marks_of(env, uid))
    return J(out)


async def get_marks(env, uid):
    ms = await marks_of(env, uid)
    return J([{"movie_id": k, "state": v["state"], "scene": v.get("scene")} for k, v in ms.items()])


async def user_list(env, uid, kind, limit):
    # 前端传 kind=want / kind=hist；兼容旧的 watchlist
    want = "watched" if kind in ("hist", "watched", "history") else "want_watch"
    rows = await d1_all(env, "SELECT movie_id FROM mark WHERE user_id=? AND state=?", (uid, want))
    ids = [int(r["movie_id"]) for r in rows]
    _, meta, _, _, by_id = await light_ctx(env)
    dn = domain_names(meta)
    return J({"items": [brief(by_id[i], dn) for i in ids if i in by_id][:limit], "total": len(ids)})


async def cold_batch(env, uid, limit):
    cold = await kv_json(env, "coldstart")
    answered = await marks_of(env, uid)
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
    return J({"items": mixed, "effective_count": eff, "answered": done, "early_stop": eff >= 10})


async def cold_answer(env, body):
    await set_mark(env, body["user_id"], body["movie_id"], body["state"], "coldstart")
    marks = await marks_of(env, body["user_id"])
    eff = sum(1 for s in marks.values()
              if s.get("scene") == "coldstart" and s["state"] in ("want_watch", "not_watch"))
    return J({"ok": True, "effective_count": eff, "early_stop": eff >= 10})


async def home_grid(env, uid):
    light, meta, _, tags, by_id = await light_ctx(env)
    pools = await kv_json(env, "pools")
    marks = await marks_of(env, uid)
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
    dn = domain_names(meta)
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
    return J({"items": picked[:12], "profile_size": len(prof)})


async def filter_query(env, f):
    light, meta, index, _, by_id = await light_ctx(env)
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
    dn = domain_names(meta)
    return J({"items": [brief(m, dn) for m in rows[off:off + lim]], "total": len(rows),
              "has_more": off + lim < len(rows)})


async def filter_facets(env):
    meta = await kv_json(env, "meta")
    out = {"题材": {}, "题材子类": {}, "域": {}, "年代": {}, "体验": {}, "total": meta.get("total", 0)}
    for k, v in meta.get("gdist", {}).items():
        dim, code = k.split("|", 1)
        if dim in out and isinstance(out[dim], dict):
            out[dim][code] = v
    for code, n in meta.get("subdist", {}).items():
        out["题材子类"][code] = n
    for dim, vals in meta.get("experience", {}).items():
        out["体验"][dim] = {v["code"]: v["n"] for v in vals}
    return J(out)


async def filter_options(env):
    light, meta, _, _, _ = await light_ctx(env)
    return J({"genres": sorted({g for m in light["items"] for g in m.get("_gs", [])}),
              "subs": {}, "domains": meta.get("domains", []),
              "decades": meta.get("decades", []),
              "experience": meta.get("experience", {}), "counts": meta.get("counts", {})})


async def search(env, q, limit):
    light, meta, index, _, by_id = await light_ctx(env)
    people = await kv_json(env, "people")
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
    dn = domain_names(meta)
    rank = lambda rs: sorted(rs, key=lambda m: (-m.get("_score", 0),
                                                 -(m.get("vote_count") or 0)))[:limit]
    return J({"exact": [brief(m, dn) for m in rank(exact)],
              "title": [brief(m, dn) for m in rank(title)],
              "people": hits[:limit], "keyword": [], "query": q})


async def people_reverse(env):
    if "_people_rev" in CACHE:
        return CACHE["_people_rev"]
    people = await kv_json(env, "people")
    rev = {}
    for name, rec in people.items():
        for mid in rec["m"][:80]:
            rev.setdefault(mid, []).append((rec["r"], name))
    CACHE["_people_rev"] = rev
    return rev


async def detail(env, mid, uid):
    if "_catalog_by_id" not in CACHE:
        CACHE["_catalog_by_id"] = {m["tmdb_id"]: m for m in await kv_json(env, "catalog")}
    m = CACHE["_catalog_by_id"].get(mid)
    if not m:
        return J({"detail": "movie not found"}, 404)
    tags = await kv_json(env, "tags")
    meta = await kv_json(env, "meta")
    dn = domain_names(meta)
    out = brief(m, dn)
    out.update({"overview": m.get("overview"), "quality_tier": m.get("quality_tier"),
                "directors": [], "cast": [], "tags": tags.get(str(mid), {})})
    for role, name in (await people_reverse(env)).get(mid, []):
        if role == "导演" and len(out["directors"]) < 5:
            out["directors"].append(name)
        elif role == "演员" and len(out["cast"]) < 8:
            out["cast"].append(name)
    if uid:
        marks = await marks_of(env, uid)
        out["my_state"] = marks.get(mid, {}).get("state")
    return J(out)


# ------------------------------------------------------------------ 路由
class Default(WorkerEntrypoint):
    async def fetch(self, request):
        try:
            return await self.route(request)
        except Exception as e:
            return J({"error": str(e)}, 500)

    async def route(self, request):
        env = self.env
        u = urlsplit(request.url)
        path = u.path.rstrip("/") or "/"
        q = parse_qs(u.query)
        g = lambda k, d="": (q.get(k) or [d])[0]
        method = request.method.upper()
        if method == "OPTIONS":
            return OPTIONS()

        if path == "/health":
            return J({"ok": True, "backend": "native-kv-d1", "cached": len(CACHE)})
        if path == "/v1/meta/filter-options":
            return await filter_options(env)
        if method == "POST" and path == "/v1/auth/auto-register":
            return await auto_register(env)
        if method == "POST" and path == "/v1/auth/register":
            return await register(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/auth/login":
            return await login(env, to_py(await request.json()))
        if path == "/v1/auth/session":
            r = await session_user(env, g("token"))
            return J(auth_payload(r)) if r else J({"error": "会话无效"}, 401)
        if path == "/v1/user/profile":
            return await profile(env, g("user_id"))
        if method == "POST" and path == "/v1/user/calibrated":
            b = to_py(await request.json())
            return await set_calibrated(env, b.get("user_id"), b.get("calibrated", True))
        if method == "POST" and path == "/v1/marks":
            b = to_py(await request.json())
            await set_mark(env, b["user_id"], b["movie_id"], b.get("state"), b.get("scene", "detail"))
            return J({"ok": True})
        if path == "/v1/user/marks":
            return await get_marks(env, g("user_id"))
        if path == "/v1/user/list":
            return await user_list(env, g("user_id"), g("kind", g("type", "watchlist")),
                                   int(g("limit", "120")))
        if path == "/v1/coldstart/batch":
            return await cold_batch(env, g("user_id"), int(g("limit", "10")))
        if method == "POST" and path == "/v1/coldstart/answer":
            return await cold_answer(env, to_py(await request.json()))
        if path == "/v1/home/grid":
            return await home_grid(env, g("user_id"))
        if method == "POST" and path == "/v1/filter/query":
            return await filter_query(env, to_py(await request.json()))
        if method == "POST" and path == "/v1/filter/facets":
            return await filter_facets(env)
        if path == "/v1/search":
            return await search(env, g("q"), int(g("limit", "24")))
        if path.startswith("/v1/movies/"):
            try:
                mid = int(path.split("/")[-1])
            except ValueError:
                return J({"detail": "bad id"}, 404)
            return await detail(env, mid, g("user_id"))
        return J({"detail": "not found"}, 404)
