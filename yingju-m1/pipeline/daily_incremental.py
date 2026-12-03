#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 M1 · 电影库每日增量更新（每日北京时间 00:00 由 GitHub Actions 调用）

数据源：TMDB /movie/changes —— 只取「上一次同步之后发生变更」的电影 ID，
而不是全量翻页，因此每天的请求量与新片数量成正比，是真正的增量。

流程：
  1. 读 sync_meta.last_sync（首次运行时用 --days 回溯窗口）
  2. GET /movie/changes?start_date=&end_date=  → 变更 ID 集合
  3. 对每个 ID 先 GET /movie/{id} 轻量判断：六域 + 6.2/40 门槛（豆瓣对齐片豁免）
  4. 通过的才 GET /movie/{id}?append_to_response=credits,keywords 拉详情
  5. UPSERT candidates / movie / people / tag（只动变更片，不碰其他片）
  6. 写 sync_log + 更新 sync_meta.last_sync

用法：
  python3 daily_incremental.py                 # 正常增量
  python3 daily_incremental.py --days 3        # 首次/补漏：回溯 3 天
  python3 daily_incremental.py --dry-run       # 只统计不写库
  python3 daily_incremental.py --baseline      # 只把 last_sync 设为当前，不抓取
"""
import argparse
import collections
import datetime as dt
import json
import os
import sqlite3
import sys
import time

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_mirror as BM          # DOMAIN_MAP / GENRE_MAP / decade / runtime_tag / heat_tag
import tagging_rules as TR         # SUBCAT / EXP_RULES / _kw_hit
import hy4_propagate as HP         # sim / SEED / MIN_SIM / TOP_K / CONF_BASE / ALL_DIMS

DATA_DIR = BM.DATA_DIR
MIRROR_DB = os.path.join(DATA_DIR, "mirror.db")
DOUBAN_DB = os.path.join(DATA_DIR, "douban.db")
API_BASE = "https://api.themoviedb.org/3"
TH_VA, TH_VC = 6.2, 40
RATE = 9.0            # 每秒请求数，留足余量
MAX_ITEMS = 12000     # 单日变更上限保护（TMDB changes 上限约 500 页 × 20 条）


def load_key():
    import re
    cands = []
    if os.environ.get("TMDB_API_KEY"):
        return os.environ["TMDB_API_KEY"]
    if os.environ.get("YINGJU_CONFIG"):
        cands.append(os.environ["YINGJU_CONFIG"])
    cands += [os.path.join(os.path.dirname(HERE), "tmdb.env"),
              os.path.join(os.path.dirname(HERE), "config.env"),
              os.path.join("/root/.config/yingju", "tmdb.env")]
    for p in cands:
        if p and os.path.isfile(p):
            for line in open(p, encoding="utf-8"):
                if line.strip().startswith("TMDB_API_KEY="):
                    return line.strip().split("=", 1)[1].strip()
    raise RuntimeError("缺少 TMDB_API_KEY，请设置环境变量或写入 config.env")


KEY = None
SESSION = requests.Session()
_last_call = [0.0]


def api_get(path, params, retries=4):
    """带限速与 429 退避的 TMDB GET。"""
    p = dict(params)
    p["api_key"] = KEY
    p.setdefault("language", "zh-CN")
    for attempt in range(retries):
        wait = 1.0 / RATE - (time.time() - _last_call[0])
        if wait > 0:
            time.sleep(wait)
        try:
            r = SESSION.get(API_BASE + path, params=p, timeout=30)
            _last_call[0] = time.time()
            if r.status_code == 200:
                return r.json()
            if r.status_code == 429:
                time.sleep(3 * (attempt + 1))
                continue
            if r.status_code in (404,):
                return None
            print(f"  HTTP {r.status_code} {path} params={params}", flush=True)
            time.sleep(1.5 * (attempt + 1))
        except requests.RequestException as e:
            print(f"  请求异常 {path}: {e}", flush=True)
            time.sleep(2 * (attempt + 1))
    return None


def ensure_meta_tables(db):
    db.execute("""CREATE TABLE IF NOT EXISTS sync_meta (
        k TEXT PRIMARY KEY, v TEXT)""")
    db.execute("""CREATE TABLE IF NOT EXISTS sync_log (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        started_at TEXT, finished_at TEXT, window_start TEXT, window_end TEXT,
        changed_ids INTEGER, passed INTEGER, added INTEGER, updated INTEGER,
        skipped INTEGER, failed INTEGER, note TEXT)""")
    db.execute("CREATE INDEX IF NOT EXISTS idx_movie_tmdb ON movie(tmdb_id)")
    db.execute("CREATE INDEX IF NOT EXISTS idx_tag_movie ON tag(movie_id)")
    db.execute("CREATE INDEX IF NOT EXISTS idx_people_movie ON people(movie_id)")
    db.commit()


def get_last_sync(db):
    r = db.execute("SELECT v FROM sync_meta WHERE k='last_sync'").fetchone()
    return r[0] if r else None


def set_meta(db, k, v):
    db.execute("INSERT OR REPLACE INTO sync_meta(k,v) VALUES(?,?)", (k, str(v)))
    db.commit()


def douban_scores():
    if not os.path.isfile(DOUBAN_DB):
        return {}
    d = sqlite3.connect(DOUBAN_DB)
    out = {}
    for did, tid in d.execute(
            "SELECT douban_id,tmdb_id FROM douban_align WHERE tmdb_id>0 AND tier IN ('high','medium')"):
        r = d.execute("SELECT rating FROM douban_pool WHERE douban_id=?", (did,)).fetchone()
        if r:
            out[tid] = r[0]
    d.close()
    return out


def domain_of(detail):
    for pc in detail.get("production_countries") or []:
        dom = BM.DOMAIN_MAP.get(pc.get("iso_3166_1"))
        if dom:
            return dom
    return None


def genres_of(detail):
    out = []
    for g in detail.get("genres") or []:
        name = BM.GENRE_MAP.get(g.get("id"))
        if name and name not in out:
            out.append(name)
    return out


def face_of(d):
    kws = [k["name"].lower() for k in (d.get("keywords") or {}).get("keywords") or []]
    gen = [g["name"] for g in d.get("genres") or []]
    crew = (d.get("credits") or {}).get("crew") or []
    dirs = [c["name"] for c in crew if c.get("job") == "Director"][:2]
    return {"kw": set(kws), "gen": set(gen), "dir": set(dirs)}


def rule_tags(tid, genres, year, runtime, vc, detail):
    """结构层 + 规则层标签，复用既有 tagging_rules。"""
    rows = []
    for g in genres:
        rows.append((tid, "题材", g, 1.0, "rule"))
    dec = BM.decade(year)
    if dec:
        rows.append((tid, "年代", dec, 1.0, "rule"))
    rt = BM.runtime_tag(runtime)
    if rt:
        rows.append((tid, "片长", rt, 1.0, "rule"))
    rows.append((tid, "热度", BM.heat_tag(vc), 1.0, "rule"))

    kws = " | ".join(k["name"].lower() for k in (detail.get("keywords") or {}).get("keywords") or [])
    gset = set(genres)
    subs = set()
    for gname in gset:
        for sub, pats in TR.SUBCAT.get(gname, {}).items():
            if sub in subs:
                continue
            if any(TR._kw_hit(p, kws) for p in pats):
                subs.add(sub)
            if len(subs) >= 2:
                break
        if len(subs) >= 2:
            break
    if len(subs) < 2:
        for gname, subs_map in TR.SUBCAT.items():
            if gname not in gset:
                continue
            for sub, pats in subs_map.items():
                if sub in subs:
                    continue
                if any(TR._kw_hit(p, kws) for p in pats):
                    subs.add(sub)
                if len(subs) >= 2:
                    break
            if len(subs) >= 2:
                break
    for s in subs:
        rows.append((tid, "题材子类", s, 0.9, "rule"))
    for dim, levels in TR.EXP_RULES.items():
        hits = [lv for lv, pats in levels.items()
                if pats and any(TR._kw_hit(p, kws) for p in pats)]
        limit = {"情绪反应": 3, "基调": 2, "叙事": 2}.get(dim, 1)
        for h in hits[:limit]:
            rows.append((tid, dim, h, 0.85, "rule"))
    return rows


def hy4_rows(tid, detail, db):
    """仅对新入库影片做 Hy4 种子传播；已有片不动。"""
    seed_path = HP.SEED
    if not os.path.isfile(seed_path):
        return []
    try:
        seeds = json.load(open(seed_path, encoding="utf-8"))
    except Exception:
        return []
    # 种子向量从本地 raw 缓存读取，缺则跳过（增量不额外拉种子）
    raw_dir = BM.RAW_DIR
    seed_map = {s["id"]: s for s in seeds}
    vecs = {}
    for sid in seed_map:
        fp = os.path.join(raw_dir, f"{sid}.json")
        if os.path.isfile(fp):
            try:
                vecs[sid] = face_of(json.load(open(fp, encoding="utf-8")))
            except Exception:
                pass
    if not vecs:
        return []
    va = face_of(detail)
    scored = [(HP.sim(va, vb), sid) for sid, vb in vecs.items()]
    scored = [x for x in scored if x[0] >= HP.MIN_SIM]
    if not scored:
        return []
    scored.sort(reverse=True)
    top = scored[:HP.TOP_K]
    votes = {dim: collections.Counter() for dim in HP.ALL_DIMS}
    weights = {dim: collections.defaultdict(float) for dim in HP.ALL_DIMS}
    for sc, sid in top:
        w = sc ** 1.5
        item = seed_map[sid]
        for dim in HP.ALL_DIMS:
            val = item.get(dim)
            if val is None:
                continue
            for v in (val if isinstance(val, list) else [val]):
                if v:
                    votes[dim][v] += 1
                    weights[dim][v] += w
    out = []
    for dim in HP.ALL_DIMS:
        if not votes[dim]:
            continue
        mx = max(weights[dim].values())
        for v, w in weights[dim].items():
            if w >= mx * 0.7 and not db.execute(
                    "SELECT 1 FROM tag WHERE movie_id=? AND dimension=? AND code=?",
                    (tid, dim, str(v))).fetchone():
                out.append((tid, dim, str(v), round(min(0.75, HP.CONF_BASE + top[0][0] * 0.25), 2), "hy4_prop"))
    return out


def write_movie(db, detail, domain, ds, existing):
    tid = detail["id"]
    va = detail.get("vote_average") or 0
    vc = detail.get("vote_count") or 0
    year = int((detail.get("release_date") or "0000")[:4] or 0)
    qtier = 1 if (va >= 7.0 or (ds or 0) >= 7.0) else 0
    genres = genres_of(detail)
    row = (tid, tid, detail.get("title"), detail.get("original_title"), year or None,
           detail.get("release_date"), domain, detail.get("runtime") or 0,
           va, vc, ds, "2025" if ds else None, qtier,
           (detail.get("overview") or "").strip(), detail.get("poster_path"),
           json.dumps(genres, ensure_ascii=False), 1,
           dt.datetime.now().strftime("%Y-%m-%d %H:%M:%S"))

    if existing:
        db.execute("""UPDATE movie SET title_cn=?,title_orig=?,year=?,release_date=?,domain=?,
                    runtime=?,vote_avg=?,vote_count=?,douban_score=?,douban_at=?,quality_tier=?,
                    overview=?,poster_path=?,genres=?,status=1,updated_at=? WHERE tmdb_id=?""",
                   (row[2], row[3], row[4], row[5], row[6], row[7], row[8], row[9],
                    row[10], row[11], row[12], row[13], row[14], row[15], row[17], tid))
        # 变更片的旧规则标签重算，保留 hy4 人工种子标记
        db.execute("DELETE FROM tag WHERE movie_id=? AND source IN ('rule','hy4_prop')", (tid,))
        db.execute("DELETE FROM people WHERE movie_id=?", (tid,))
    else:
        db.execute("INSERT OR REPLACE INTO movie VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", row)

    db.execute("""INSERT OR REPLACE INTO candidates
                  (tmdb_id,origin_domains,vote_average,vote_count,title,release_date,popularity,collected_v2)
                  VALUES(?,?,?,?,?,?,?,1)""",
               (tid, str(domain), va, vc, detail.get("title"),
                detail.get("release_date") or "", detail.get("popularity") or 0))

    people = []
    for c in (detail.get("credits") or {}).get("crew") or []:
        if c.get("job") == "Director" and c.get("name"):
            people.append((tid, "director", c["name"], c["name"].lower(), 0, c.get("id")))
    for i, c in enumerate((detail.get("credits") or {}).get("cast") or []):
        if c.get("name"):
            people.append((tid, "cast", c["name"], c["name"].lower(), i + 1, c.get("id")))
    for k in (detail.get("keywords") or {}).get("keywords") or []:
        if k.get("name"):
            people.append((tid, "keyword", k["name"], k["name"].lower(), 0, None))
    if people:
        db.executemany("INSERT OR IGNORE INTO people VALUES (?,?,?,?,?,?)", people)

    tags = rule_tags(tid, genres, year, detail.get("runtime") or 0, vc, detail)
    if not existing:
        tags += hy4_rows(tid, detail, db)
    db.executemany("INSERT OR IGNORE INTO tag VALUES (?,?,?,?,?)", tags)
    return len(tags)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--days", type=int, default=0, help="回溯天数；0=从 last_sync 起算")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--baseline", action="store_true", help="只写入 last_sync 基线")
    ap.add_argument("--max", type=int, default=MAX_ITEMS)
    args = ap.parse_args()

    global KEY
    KEY = load_key()
    db = sqlite3.connect(MIRROR_DB)
    ensure_meta_tables(db)

    now = dt.datetime.utcnow()
    if args.baseline:
        set_meta(db, "last_sync", now.strftime("%Y-%m-%d"))
        print(f"基线已设置：last_sync={now.strftime('%Y-%m-%d')}", flush=True)
        db.close()
        return

    last = get_last_sync(db)
    start = (dt.datetime.strptime(last, "%Y-%m-%d") if last else now - dt.timedelta(days=1))
    if args.days:
        start = now - dt.timedelta(days=args.days)
    # TMDB changes 最多支持 14 天窗口
    if (now - start).days > 14:
        start = now - dt.timedelta(days=14)
    end = now

    print(f"增量窗口：{start:%Y-%m-%d} → {end:%Y-%m-%d}（上次同步：{last or '无'}）", flush=True)
    started = now.strftime("%Y-%m-%d %H:%M:%S")
    changed_ids, page = set(), 1
    while True:
        data = api_get("/movie/changes", {
            "start_date": start.strftime("%Y-%m-%d"),
            "end_date": end.strftime("%Y-%m-%d"),
            "page": page})
        if not data or "results" not in data:
            print(f"变更列表第 {page} 页获取失败，提前结束", flush=True)
            break
        changed_ids.update(int(x["id"]) for x in data["results"] if x.get("id"))
        if page % 20 == 0:
            print(f"  变更列表 页{page} 累计 {len(changed_ids)} 个 ID", flush=True)
        if page >= min(data.get("total_pages", 1), 500):
            break
        page += 1
    changed_ids = sorted(changed_ids)
    if len(changed_ids) > args.max:
        print(f"⚠ 变更数 {len(changed_ids)} 超过上限 {args.max}，截断处理", flush=True)
        changed_ids = changed_ids[:args.max]

    db_scores = douban_scores()
    existing = {r[0] for r in db.execute("SELECT tmdb_id FROM movie")}
    stat = collections.Counter()
    stat["changed_ids"] = len(changed_ids)

    for i, tid in enumerate(changed_ids, 1):
        try:
            base = api_get(f"/movie/{tid}", {})
            if not base or not base.get("id"):
                stat["failed"] += 1
                continue
            dom = domain_of(base)
            va, vc = base.get("vote_average") or 0, base.get("vote_count") or 0
            ds = db_scores.get(tid)
            if not dom or not (va >= TH_VA and vc >= TH_VC) and ds is None:
                stat["skipped"] += 1
                continue
            detail = api_get(f"/movie/{tid}", {"append_to_response": "credits,keywords"})
            if not detail:
                stat["failed"] += 1
                continue
            if args.dry_run:
                stat["passed"] += 1
                continue
            existed = tid in existing
            n = write_movie(db, detail, dom, ds, existed)
            db.commit()
            stat["updated" if existed else "added"] += 1
            stat["passed"] += 1
            if not existed:
                existing.add(tid)
        except Exception as e:
            stat["failed"] += 1
            print(f"  [{i}/{len(changed_ids)}] tmdb={tid} 异常：{e}", flush=True)
        if i % 100 == 0:
            print(f"  进度 {i}/{len(changed_ids)}：{dict(stat)}", flush=True)

    if not args.dry_run:
        set_meta(db, "last_sync", end.strftime("%Y-%m-%d"))
        db.execute("""INSERT INTO sync_log
                      (started_at,finished_at,window_start,window_end,changed_ids,passed,
                       added,updated,skipped,failed,note)
                      VALUES(?,?,?,?,?,?,?,?,?,?,?)""",
                   (started, dt.datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
                    start.strftime("%Y-%m-%d"), end.strftime("%Y-%m-%d"),
                    stat["changed_ids"], stat["passed"], stat["added"], stat["updated"],
                    stat["skipped"], stat["failed"], "dry-run" if args.dry_run else ""))
        db.commit()
        print(f"\n已完成：movie 总数 {db.execute('SELECT COUNT(*) FROM movie').fetchone()[0]} 部", flush=True)
    print("统计：", dict(stat), flush=True)
    db.close()


if __name__ == "__main__":
    main()
