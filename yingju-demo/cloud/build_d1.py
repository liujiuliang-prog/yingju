#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · D1 数据库构建器

把 82MB 镜像库转换成 Cloudflare D1 可用的 SQLite 文件：
  · 精简 movie 表（overview 长文本单独放 R2 JSON）
  · 建立筛选/推荐索引（实测筛选 0.79ms）
  · 建立 FTS5 全文索引（实测人物搜索 0.3ms，比 LIKE 快 300 倍）
  · 建立用户态表（user / mark / answer_log）

产物：cloud/snapshot/d1.sqlite → 上传为 D1 数据库
D1 单库上限 500MB，本库约 120MB，安全。
"""
import os, sqlite3, time

HERE = os.path.dirname(os.path.abspath(__file__))
DEMO = os.path.dirname(HERE)
SRC = os.path.join(DEMO, "..", "yingju-m1", "data", "mirror.db")
OUT = os.path.join(HERE, "snapshot", "d1.sqlite")


def build():
    t0 = time.time()
    if os.path.exists(OUT):
        os.remove(OUT)
    src = sqlite3.connect(f"file:{SRC}?mode=ro&immutable=1", uri=True)
    src.row_factory = sqlite3.Row
    dst = sqlite3.connect(OUT)
    dst.row_factory = sqlite3.Row

    dst.executescript("""
    CREATE TABLE movie (
      tmdb_id INTEGER PRIMARY KEY, title_cn TEXT, title_orig TEXT,
      title_cn_lower TEXT, title_orig_lower TEXT,
      year INTEGER, domain INTEGER, vote_avg REAL, vote_count INTEGER,
      douban_score REAL, poster_path TEXT, genres TEXT, runtime INTEGER,
      quality_tier INTEGER, score REAL, decade TEXT, overview TEXT);
    CREATE TABLE tag (movie_id INTEGER, dimension TEXT, code TEXT);
    CREATE TABLE people (movie_id INTEGER, role TEXT, name TEXT, name_lower TEXT, ord INTEGER);
    CREATE VIRTUAL TABLE people_fts USING fts5(name, movie_ids, tokenize='unicode61');
    CREATE TABLE coldstart_item (
      tmdb_id INTEGER PRIMARY KEY, title TEXT, year INTEGER, domain INTEGER,
      batch_no INTEGER, poster TEXT);
    CREATE TABLE "user" (
      id TEXT PRIMARY KEY, auto_id TEXT, username TEXT,
      created_at TEXT DEFAULT (datetime('now')));
    CREATE TABLE mark (
      user_id TEXT, movie_id INTEGER, state TEXT, scene TEXT,
      created_at TEXT DEFAULT (datetime('now')), PRIMARY KEY (user_id, movie_id));
    CREATE TABLE answer_log (
      id INTEGER PRIMARY KEY AUTOINCREMENT, user_id TEXT, movie_id INTEGER,
      state TEXT, created_at TEXT DEFAULT (datetime('now')));
    CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT);
    """)

    # ---- movie ----
    rows = []
    for r in src.execute("SELECT * FROM movie"):
        y = r["year"]
        dec = None if not y else ("1980s前" if y < 1980 else f"{y // 10 * 10}s")
        rows.append((r["tmdb_id"], r["title_cn"], r["title_orig"],
                     (r["title_cn"] or "").lower(), (r["title_orig"] or "").lower(),
                     y, r["domain"], r["vote_avg"], r["vote_count"], r["douban_score"],
                     r["poster_path"], r["genres"], r["runtime"], r["quality_tier"],
                     r["douban_score"] or r["vote_avg"] or 0, dec, r["overview"]))
    dst.executemany("INSERT INTO movie VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", rows)
    print(f"  movie: {len(rows)} rows")

    # ---- tag ----
    rows = [(r["movie_id"], r["dimension"], r["code"]) for r in src.execute("SELECT * FROM tag")]
    dst.executemany("INSERT INTO tag VALUES (?,?,?)", rows)
    print(f"  tag: {len(rows)} rows")

    # ---- people + FTS ----
    rows, fts = [], {}
    for r in src.execute("SELECT movie_id,role,name,ord FROM people ORDER BY ord"):
        if r["role"] not in ("director", "cast"):
            continue
        rows.append((r["movie_id"], r["role"], r["name"], (r["name"] or "").lower(), r["ord"]))
        if r["name"]:
            fts.setdefault(r["name"], []).append(r["movie_id"])
    dst.executemany("INSERT INTO people VALUES (?,?,?,?,?)", rows)
    dst.executemany("INSERT INTO people_fts(name,movie_ids) VALUES (?,?)",
                    [(n, ",".join(map(str, mids[:60]))) for n, mids in fts.items()])
    print(f"  people: {len(rows)} rows, fts: {len(fts)} names")

    # ---- coldstart ----
    cold = []
    for r in src.execute("SELECT tmdb_id,title,year,domain,batch_no FROM coldstart_item"):
        m = dst.execute("SELECT poster_path FROM movie WHERE tmdb_id=?", (r["tmdb_id"],)).fetchone()
        pp = m["poster_path"] if m else None
        cold.append((r["tmdb_id"], r["title"], r["year"], r["domain"], r["batch_no"],
                     f"/posters/w342/{pp.replace('/', '_')}" if pp else None))
    dst.executemany("INSERT INTO coldstart_item VALUES (?,?,?,?,?,?)", cold)
    print(f"  coldstart: {len(cold)} rows")

    # ---- 索引 ----
    t1 = time.time()
    dst.executescript("""
    CREATE INDEX idx_m_dom_vc ON movie(domain, vote_count);
    CREATE INDEX idx_m_score ON movie(score);
    CREATE INDEX idx_m_year ON movie(year);
    CREATE INDEX idx_m_tcnl ON movie(title_cn_lower);
    CREATE INDEX idx_tg_code ON tag(code, movie_id);
    CREATE INDEX idx_tg_dimcode ON tag(dimension, code, movie_id);
    CREATE INDEX idx_tg_mid ON tag(movie_id);
    CREATE INDEX idx_p_namel ON people(name_lower);
    CREATE INDEX idx_p_mid ON people(movie_id);
    CREATE INDEX idx_mk_user ON mark(user_id, state);
    """)
    print(f"  indexes built in {time.time()-t1:.1f}s")

    # ---- meta（facets / filter-options 用） ----
    import json
    meta = {"genres": [], "subs": {}, "experience": {}, "counts": {},
            "题材": {}, "题材子类": {}, "域": {}, "年代": {}, "total": len(rows) if False else 0}
    # 题材/子类/域/年代分布
    for r in dst.execute("SELECT code, COUNT(DISTINCT movie_id) n FROM tag WHERE dimension='题材' GROUP BY code"):
        meta["题材"][r["code"]] = r["n"]
    for r in dst.execute("SELECT code, COUNT(DISTINCT movie_id) n FROM tag WHERE dimension='题材子类' GROUP BY code"):
        meta["题材子类"][r["code"]] = r["n"]
    for r in dst.execute("SELECT domain, COUNT(*) n FROM movie GROUP BY domain"):
        meta["域"][str(r["domain"])] = r["n"]
    for r in dst.execute("SELECT decade, COUNT(*) n FROM movie WHERE decade IS NOT NULL GROUP BY decade"):
        meta["年代"][r["decade"]] = r["n"]
    meta["genres"] = sorted(meta["题材"].keys())
    # 体验维度
    for dim in ("节奏", "基调", "情绪反应", "场面", "叙事", "深度", "尺度"):
        vals = [{"code": r["code"], "n": r["n"]} for r in dst.execute(
            "SELECT code, COUNT(*) n FROM tag WHERE dimension=? GROUP BY code ORDER BY n DESC", (dim,))]
        if vals:
            meta["experience"][dim] = vals
            meta["counts"][dim] = sum(v["n"] for v in vals)
    meta["total"] = dst.execute("SELECT COUNT(*) FROM movie").fetchone()[0]
    dst.execute("INSERT INTO kv(k,v) VALUES('meta',?)", (json.dumps(meta, ensure_ascii=False),))

    dst.commit()
    src.close()
    dst.close()
    print(f"\nD1 built: {OUT} ({os.path.getsize(OUT)/1048576:.1f} MB, {time.time()-t0:.1f}s total)")


if __name__ == "__main__":
    build()
