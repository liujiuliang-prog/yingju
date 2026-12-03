#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 M1 · 初始电影库整理（幂等，可重复运行）

只整理电影库 mirror.db，为每日增量与云端快照做准备：
  1. 结构自检：必须表、必须字段
  2. 数据修复：movie.id 与 tmdb_id 对齐；删除孤立 tag/people/coldstart_item
  3. 索引补齐：movie/tag/people/candidates/coldstart_item
  4. 元数据：sync_meta / sync_log 表；无 last_sync 则写基线
  5. 输出报告：按域、质量档、标签覆盖、人物覆盖统计
不删除任何有效电影，不重写 overview/评分，只做无损修复。
"""
import json
import os
import sqlite3
import sys
import datetime as dt

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_mirror as BM

DB_PATH = os.path.join(BM.DATA_DIR, "mirror.db")

REQUIRED = {
    "movie": {"id", "tmdb_id", "title_cn", "domain", "vote_avg", "vote_count",
              "poster_path", "genres", "status", "updated_at"},
    "tag": {"movie_id", "dimension", "code"},
    "people": {"movie_id", "role", "name"},
    "candidates": {"tmdb_id"},
    "coldstart_item": {"tmdb_id"},
}


def cols(db, table):
    return {r[1] for r in db.execute(f"PRAGMA table_info({table})")}


def main():
    db = sqlite3.connect(DB_PATH)
    db.execute("PRAGMA journal_mode=WAL")
    print(f"数据库：{DB_PATH}", flush=True)

    # 1. 结构自检
    existing_tables = {r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type='table'")}
    for t, need in REQUIRED.items():
        if t not in existing_tables:
            raise SystemExit(f"缺少必需表：{t}")
        miss = need - cols(db, t)
        if miss:
            raise SystemExit(f"表 {t} 缺少字段：{sorted(miss)}")
    print("结构自检：通过", flush=True)

    # 2. 数据修复：先统计，再动刀
    before = {t: db.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0] for t in REQUIRED}
    fixed = {}
    bad_id = db.execute("SELECT COUNT(*) FROM movie WHERE id != tmdb_id").fetchone()[0]
    if bad_id:
        # 只在 id 与主 id 冲突可解时改，避免破坏主键
        db.execute("UPDATE movie SET id=tmdb_id WHERE id != tmdb_id AND tmdb_id NOT IN (SELECT id FROM movie)")
        fixed["movie.id 对齐"] = bad_id

    movie_ids = {r[0] for r in db.execute("SELECT tmdb_id FROM movie")}
    for table, col in (("tag", "movie_id"), ("people", "movie_id"), ("coldstart_item", "tmdb_id")):
        orphans = db.execute(f"DELETE FROM {table} WHERE {col} NOT IN (SELECT tmdb_id FROM movie)").rowcount
        if orphans:
            fixed[f"{table} 孤立行"] = orphans

    # poster_path 空值统一为 NULL，避免下游拼接出 /posters/None
    n = db.execute("UPDATE movie SET poster_path=NULL WHERE poster_path='' ").rowcount
    if n:
        fixed["空海报归一"] = n
    # genres 非法 JSON 修复为空数组
    bad_genres = 0
    for tid, g in db.execute("SELECT tmdb_id,genres FROM movie WHERE genres IS NOT NULL").fetchall():
        try:
            json.loads(g)
        except Exception:
            db.execute("UPDATE movie SET genres='[]' WHERE tmdb_id=?", (tid,))
            bad_genres += 1
    if bad_genres:
        fixed["非法 genres 修复"] = bad_genres

    # 3. 索引补齐
    indexes = [
        ("idx_movie_domain", "movie(domain)"),
        ("idx_movie_tmdb", "movie(tmdb_id)"),
        ("idx_movie_quality", "movie(quality_tier,vote_count)"),
        ("idx_tag_movie", "tag(movie_id)"),
        ("idx_tag_dim_code", "tag(dimension,code)"),
        ("idx_people_movie", "people(movie_id)"),
        ("idx_people_name", "people(name_lower)"),
        ("idx_cold_tmdb", "coldstart_item(tmdb_id)"),
        ("idx_cand_v2", "candidates(collected_v2)"),
    ]
    for name, spec in indexes:
        db.execute(f"CREATE INDEX IF NOT EXISTS {name} ON {spec}")
    print(f"索引补齐：{len(indexes)} 个", flush=True)

    # 4. 元数据表
    db.execute("""CREATE TABLE IF NOT EXISTS sync_meta (
        k TEXT PRIMARY KEY, v TEXT)""")
    db.execute("""CREATE TABLE IF NOT EXISTS sync_log (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        started_at TEXT, finished_at TEXT, window_start TEXT, window_end TEXT,
        changed_ids INTEGER, passed INTEGER, added INTEGER, updated INTEGER,
        skipped INTEGER, failed INTEGER, note TEXT)""")
    if not db.execute("SELECT 1 FROM sync_meta WHERE k='last_sync'").fetchone():
        db.execute("INSERT INTO sync_meta(k,v) VALUES('last_sync',?)",
                   (dt.datetime.utcnow().strftime("%Y-%m-%d"),))
    db.execute("INSERT OR REPLACE INTO sync_meta(k,v) VALUES('initialized','1')")
    db.commit()
    print(f"数据修复：{fixed or '无需修复'}", flush=True)

    # 5. 报告
    print("\n=== 初始电影库报告 ===", flush=True)
    after = {t: db.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0] for t in REQUIRED}
    for t in REQUIRED:
        print(f"  {t}: {before[t]} → {after[t]}", flush=True)
    print("  六域分布：", db.execute(
        "SELECT domain,COUNT(*) FROM movie GROUP BY domain ORDER BY domain").fetchall(), flush=True)
    print("  质量档：", db.execute(
        "SELECT quality_tier,COUNT(*) FROM movie GROUP BY quality_tier").fetchall(), flush=True)
    print("  标签覆盖：", db.execute(
        "SELECT COUNT(DISTINCT movie_id) FROM tag").fetchone()[0], "部", flush=True)
    print("  人物覆盖：", db.execute(
        "SELECT COUNT(DISTINCT movie_id) FROM people").fetchone()[0], "部", flush=True)
    print("  有海报：", db.execute(
        "SELECT COUNT(*) FROM movie WHERE poster_path IS NOT NULL").fetchone()[0], "部", flush=True)
    print("  last_sync：", db.execute(
        "SELECT v FROM sync_meta WHERE k='last_sync'").fetchone()[0], flush=True)

    report = {
        "generated_at": dt.datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "tables": after, "fixed": fixed,
        "domains": dict(db.execute("SELECT domain,COUNT(*) FROM movie GROUP BY domain").fetchall()),
        "quality": dict(db.execute("SELECT quality_tier,COUNT(*) FROM movie GROUP BY quality_tier").fetchall()),
        "last_sync": db.execute("SELECT v FROM sync_meta WHERE k='last_sync'").fetchone()[0],
    }
    rp = os.path.join(BM.DATA_DIR, "initial_db_report.json")
    with open(rp, "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)
    print(f"\n报告写入：{rp}", flush=True)
    db.close()


if __name__ == "__main__":
    main()
