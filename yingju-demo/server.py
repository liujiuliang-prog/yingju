#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 云端 API v2（FastAPI + SQLite）

评估端（/tvbox）与原型端（/）共用同一套接口。
"""
import os, json, uuid, sqlite3
from fastapi import FastAPI, Request, HTTPException, Query
from fastapi.responses import FileResponse, RedirectResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel
from typing import List, Optional, Dict

from engine import Engine, DATA_DIR, DOMAIN_NAME, DIM_EXPERIENCE

BASE = os.path.dirname(os.path.abspath(__file__))
DB = os.path.join(BASE, "demo.db")
POSTERS = os.path.join(DATA_DIR, "posters")

app = FastAPI(title="影视荐 API v2")
engine = Engine()


def db():
    c = sqlite3.connect(DB, check_same_thread=False)
    c.row_factory = sqlite3.Row
    return c


def init():
    c = db()
    c.executescript("""
    CREATE TABLE IF NOT EXISTS user (
      id TEXT PRIMARY KEY, auto_id TEXT, username TEXT, created_at TEXT DEFAULT (datetime('now')));
    CREATE TABLE IF NOT EXISTS mark (
      user_id TEXT, movie_id INTEGER, state TEXT, scene TEXT,
      created_at TEXT DEFAULT (datetime('now')), PRIMARY KEY (user_id, movie_id));
    CREATE TABLE IF NOT EXISTS answer_log (
      id INTEGER PRIMARY KEY AUTOINCREMENT, user_id TEXT, movie_id INTEGER, state TEXT,
      created_at TEXT DEFAULT (datetime('now')));
    """)
    c.commit(); c.close()


init()


def brief(r):
    if isinstance(r, sqlite3.Row): r = dict(r)
    pp = r.get("poster_path")
    return {
        "id": r["tmdb_id"], "title": r.get("title_cn") or r.get("title_orig"),
        "title_orig": r.get("title_orig"),
        "year": r.get("year"), "domain": r.get("domain"),
        "domain_name": DOMAIN_NAME.get(r.get("domain"), ""),
        "vote_avg": round(r.get("vote_avg") or 0, 1),
        "vote_count": r.get("vote_count"),
        "douban": r.get("douban_score"),
        "genres": sorted(json.loads(r.get("genres") or "[]")) if isinstance(r.get("genres"), str) else sorted(r.get("_gs") or []),
        "poster": f"/posters/w342/{pp.replace('/', '_')}" if pp else None,
        "runtime": r.get("runtime"),
        "who": r.get("_who"),
    }


class AnswerIn(BaseModel):
    user_id: str
    movie_id: int
    state: str


class MarkIn(BaseModel):
    user_id: str
    movie_id: int
    state: Optional[str] = None
    scene: str = "detail"


class FilterIn(BaseModel):
    user_id: str = ""
    genres: List[str] = []
    subs: List[str] = []
    domains: List[int] = []
    decades: List[str] = []
    score_min: float = 0
    score_max: float = 10
    dims: Dict[str, List[str]] = {}
    sort: str = "mix"
    limit: int = 60
    offset: int = 0


# ---------- 账号 ----------
@app.post("/v1/auth/auto-register")
def auto_register():
    c = db()
    uid = "u" + uuid.uuid4().hex[:10]
    auto_id = "YJ" + uuid.uuid4().hex[:8].upper()
    uname = "观影者" + auto_id[-4:]
    c.execute("INSERT INTO user (id, auto_id, username) VALUES (?,?,?)", (uid, auto_id, uname))
    c.commit(); c.close()
    return {"user_id": uid, "auto_id": auto_id, "username": uname}


# ---------- 冷启动 ----------
@app.get("/v1/coldstart/batch")
def coldstart_batch(user_id: str = Query(...), batch_no: int = 1, limit: int = 10):
    c = db()
    answered = {r[0] for r in c.execute("SELECT movie_id FROM mark WHERE user_id=?", (user_id,))}
    rows = engine.db.execute(
        "SELECT tmdb_id, title, year, domain, genres, vote_avg, douban_score, batch_no "
        "FROM coldstart_item").fetchall()
    c.close()
    items = [r for r in rows if r["tmdb_id"] not in answered]
    by_dom = {}
    for r in items: by_dom.setdefault(r["domain"], []).append(r)
    mixed, d_order = [], sorted(by_dom, key=lambda d: -len(by_dom[d]))
    while any(by_dom.values()) and len(mixed) < limit:
        for d in d_order:
            if by_dom[d] and len(mixed) < limit:
                mixed.append(by_dom[d].pop(0))
    out = []
    for r in mixed:
        m = engine.by_id.get(r["tmdb_id"])
        out.append({"id": r["tmdb_id"], "title": r["title"], "year": r["year"],
                    "domain_name": DOMAIN_NAME.get(r["domain"], ""),
                    "poster": f"/posters/w342/{m['poster_path'].replace('/', '_')}" if m and m["poster_path"] else None})
    c = db()
    eff = c.execute("SELECT COUNT(*) FROM mark WHERE user_id=? AND scene='coldstart' "
                    "AND state IN ('want_watch','not_watch')", (user_id,)).fetchone()[0]
    done = c.execute("SELECT COUNT(*) FROM mark WHERE user_id=? AND scene='coldstart'", (user_id,)).fetchone()[0]
    c.close()
    return {"items": out, "effective_count": eff, "answered": done, "early_stop": eff >= 10}


@app.post("/v1/coldstart/answer")
def coldstart_answer(a: AnswerIn):
    c = db()
    c.execute("INSERT OR REPLACE INTO mark (user_id, movie_id, state, scene) VALUES (?,?,?,'coldstart')",
              (a.user_id, a.movie_id, a.state))
    c.execute("INSERT INTO answer_log (user_id, movie_id, state) VALUES (?,?,?)",
              (a.user_id, a.movie_id, a.state))
    c.commit()
    eff = c.execute("SELECT COUNT(*) FROM mark WHERE user_id=? AND scene='coldstart' "
                    "AND state IN ('want_watch','not_watch')", (a.user_id,)).fetchone()[0]
    c.close()
    return {"ok": True, "effective_count": eff, "early_stop": eff >= 10}


# ---------- 首页 12 宫格 ----------
@app.get("/v1/home/grid")
def home_grid(user_id: str = Query(...)):
    c = db()
    marks = [(r["movie_id"], r["state"]) for r in c.execute(
        "SELECT movie_id, state FROM mark WHERE user_id=?", (user_id,))]
    c.close()
    exclude = {m for m, s in marks if s in ("watched", "not_watch", "want_watch")}
    picked, explore, prof, liked = engine.grid(marks, exclude)
    items = []
    for sc, aff, r in picked:
        b = brief(r); b["slot"] = "稳推"; b["reason"] = engine.reason(r, prof, liked, "稳推")
        b["match"] = round(min(max(aff, 0), 1) * 100)
        items.append(b)
    for i, (sc, aff, r) in enumerate(explore):
        b = brief(r)
        b["slot"] = "探索" if i < 2 else "精选"
        b["reason"] = engine.reason(r, prof, liked, "探索" if i < 2 else "稳推")
        b["match"] = round(min(max(aff, 0), 1) * 100)
        items.append(b)
    return {"items": items[:12], "profile_size": len(prof)}


# ---------- 标记 ----------
@app.post("/v1/marks")
def set_mark(m: MarkIn):
    c = db()
    if m.state is None:
        c.execute("DELETE FROM mark WHERE user_id=? AND movie_id=?", (m.user_id, m.movie_id))
    else:
        c.execute("INSERT OR REPLACE INTO mark (user_id, movie_id, state, scene) VALUES (?,?,?,?)",
                  (m.user_id, m.movie_id, m.state, m.scene))
    c.commit(); c.close()
    return {"ok": True}


@app.get("/v1/user/marks")
def get_marks(user_id: str):
    c = db()
    rows = [dict(r) for r in c.execute("SELECT movie_id, state, scene FROM mark WHERE user_id=?", (user_id,))]
    c.close()
    return rows


@app.get("/v1/user/list")
def user_list(user_id: str, type: str = "watchlist", limit: int = 120):
    c = db()
    state = "want_watch" if type == "watchlist" else "watched"
    ids = [r[0] for r in c.execute(
        "SELECT movie_id FROM mark WHERE user_id=? AND state=? ORDER BY created_at DESC", (user_id, state))]
    c.close()
    items = [brief(engine.by_id[m]) for m in ids if m in engine.by_id]
    return {"items": items[:limit], "total": len(items)}


# ---------- 详情 ----------
@app.get("/v1/movies/{mid}")
def detail(mid: int, user_id: str = ""):
    d = engine.detail(mid)
    if not d: raise HTTPException(404)
    out = brief(d)
    out.update({"overview": d["overview"], "tags": d["tags"], "quality_tier": d["quality_tier"],
                "directors": d["directors"], "cast": d["cast"]})
    if user_id:
        c = db()
        row = c.execute("SELECT state FROM mark WHERE user_id=? AND movie_id=?", (user_id, mid)).fetchone()
        out["my_state"] = row["state"] if row else None
        c.close()
    return out


# ---------- 筛选 ----------
@app.post("/v1/filter/query")
def filter_query(f: FilterIn):
    rows, total = engine.filter_ex(f.genres, f.subs, f.domains, f.decades,
                                   f.score_min, f.score_max, f.dims, f.sort, f.limit, f.offset)
    return {"items": [brief(r) for r in rows], "total": total,
            "has_more": f.offset + len(rows) < total}


@app.post("/v1/filter/facets")
def filter_facets(f: FilterIn):
    return engine.facets(f.genres, f.subs, f.domains, f.decades,
                         f.score_min, f.score_max, f.dims)


# ---------- 搜索 ----------
@app.get("/v1/search")
def search(q: str, limit: int = 24):
    s = engine.search_multi(q, limit)
    out = {k: [brief(r) for r in v] for k, v in s.items()}
    out["query"] = q
    return out


# ---------- 元数据 ----------
@app.get("/v1/meta/filter-options")
def filter_options():
    genres = ["动作", "喜剧", "犯罪", "剧情", "爱情", "悬疑惊悚", "科幻", "奇幻", "恐怖",
              "战争", "历史", "家庭", "冒险", "动画", "纪录片", "音乐歌舞"]
    subs = {"喜剧": ["黑色幽默", "荒诞讽刺", "闹剧恶搞", "浪漫爱情喜剧", "无厘头（港式）"],
            "犯罪": ["黑帮枭雄", "推理破案", "盗窃诈骗", "警匪对决"],
            "动作": ["功夫武侠", "枪战火拼", "追逐飙车", "超英动作"],
            "科幻": ["硬核科幻", "太空歌剧", "赛博朋克", "末日废土", "时间旅行"],
            "悬疑惊悚": ["本格推理", "心理惊悚", "密室困局"],
            "恐怖": ["超自然灵异", "血浆杀戮", "心理恐怖", "怪物僵尸"],
            "爱情": ["青春纯爱", "都市爱情", "悲恋虐心", "爱情喜剧"],
            "剧情": ["现实主义", "传记人物", "家庭伦理", "社会议题"],
            "战争": ["战争史诗", "战场写实", "敌后谍战"],
            "历史": ["历史正剧", "古装传奇", "历史人物"],
            "奇幻": ["剑与魔法", "神话志怪", "现代奇幻", "黑暗童话"],
            "动画": ["日式剧场", "欧美全家欢", "国漫", "艺术动画"],
            "家庭": ["亲子成长", "合家欢"], "冒险": ["探险寻宝", "生存冒险"],
            "音乐歌舞": ["音乐传记", "歌舞爱情", "纪实演出"],
            "纪录片": ["自然地理", "人文历史", "社会纪实", "人物传记"]}
    exp, exp_n = {}, {}
    for dim in DIM_EXPERIENCE:
        vals = [{"code": r[0], "n": r[1]} for r in engine.db.execute(
            "SELECT code, COUNT(*) FROM tag WHERE dimension=? GROUP BY code ORDER BY COUNT(*) DESC", (dim,))]
        if vals:
            exp[dim] = vals
            exp_n[dim] = engine.db.execute(
                "SELECT COUNT(DISTINCT movie_id) FROM tag WHERE dimension=?", (dim,)).fetchone()[0]
    return {"genres": genres, "subs": subs,
            "domains": [{"id": k, "name": v} for k, v in DOMAIN_NAME.items()],
            "decades": ["1980s前", "1980s", "1990s", "2000s", "2010s", "2020s"],
            "experience": exp,
            "counts": exp_n}


# ---------- 海报：本地优先，缺失时回源 TMDB CDN ----------
TMDB_IMG = "https://image.tmdb.org/t/p"


@app.get("/posters/{size}/{name}")
def poster(size: str, name: str):
    if size not in ("w92", "w154", "w185", "w342", "w500", "original") or ".." in name or "/" in name:
        raise HTTPException(404)
    local = os.path.join(POSTERS, size, name)
    if os.path.isfile(local):
        return FileResponse(local, headers={"Cache-Control": "public, max-age=2592000"})
    if not name.startswith("_"):
        raise HTTPException(404)
    return RedirectResponse(f"{TMDB_IMG}/{size}/{name[1:]}", status_code=302)


# ---------- 静态 ----------
app.mount("/static", StaticFiles(directory=os.path.join(BASE, "static")), name="static")


@app.get("/")
def index(request: Request, page: str = ""):
    """统一到新版 index.html：手机 UA 进竖版、其余进 TV 横版；保留 ?sharecode= 等查询参数。
    旧版 mobile.html/tvbox.html 已下线（存档于 _verify/legacy/），不再有独立页面。"""
    q = request.url.query
    mode = 'tv' if page == 'tv' else ('mobile' if page == 'mobile' else '')
    if not mode:
        ua = (request.headers.get("user-agent") or "").lower()
        is_mobile = any(x in ua for x in ("mobile", "iphone", "ipad", "ipod", "android", "windows phone"))
        mode = 'mobile' if is_mobile else 'tv'
    target = "/index.html?mode=" + mode
    return RedirectResponse(target + (("&" + q) if q else ""), status_code=307)


@app.get("/mobile")
@app.get("/tvbox")
@app.get("/legacy-demo")
def legacy_redirect(request: Request):
    """旧入口 307 到新版对应模式，避免本地开发出现 404。"""
    q = request.url.query
    mode = 'mobile' if request.url.path == '/mobile' else 'tv'
    target = "/index.html?mode=" + mode
    return RedirectResponse(target + (("&" + q) if q else ""), status_code=307)
