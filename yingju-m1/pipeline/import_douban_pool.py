#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 douban_all_movies.csv 中尚未入库的华语片补进 douban_pool（只 INSERT，不改旧行）。"""
import csv
import os
import sqlite3

DATA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
CSV = os.path.join(DATA, "douban_all_movies.csv")
DB = os.path.join(DATA, "douban.db")


def is_cn(r):
    text = (r.get("countries") or "") + " " + (r.get("languages") or "")
    return any(k in text for k in ["中国", "香港", "台湾", "汉语", "国语", "粤语"])


DDL_POOL = """
CREATE TABLE IF NOT EXISTS douban_pool (
  douban_id TEXT PRIMARY KEY, title TEXT, rating REAL, ratings_count INTEGER,
  director TEXT, release_date TEXT, countries TEXT, genres TEXT,
  runtime TEXT, summary TEXT, link TEXT)
"""
DDL_ALIGN = """
CREATE TABLE IF NOT EXISTS douban_align (
  douban_id TEXT PRIMARY KEY, tmdb_id INTEGER, score REAL,
  tier TEXT, matched_title TEXT, note TEXT)
"""


def ensure_tables(db):
    """CI 缓存未命中时可能只有空库，先建表，避免 no such table 连坐停更。"""
    db.execute(DDL_POOL)
    db.execute(DDL_ALIGN)
    db.commit()


def main():
    if not os.path.isfile(CSV):
        print(f"跳过：豆瓣底册 CSV 不存在 {CSV}")
        return
    db = sqlite3.connect(DB)
    ensure_tables(db)
    have = {r[0] for r in db.execute("SELECT douban_id FROM douban_pool")}
    rows = []
    for r in csv.DictReader(open(CSV, encoding="utf-8-sig")):
        if not is_cn(r) or r["movie_id"] in have:
            continue
        rating = float(r.get("rating") or 0) or None
        rows.append((r["movie_id"], r["title"], rating, int(r.get("total_ratings") or 0),
                     r.get("directors"), r.get("release_date"), r.get("countries"),
                     r.get("genres"), r.get("runtime"), r.get("summary"), r.get("link")))
    db.executemany("INSERT OR IGNORE INTO douban_pool VALUES (?,?,?,?,?,?,?,?,?,?,?)", rows)
    db.commit()
    print(f"新增豆瓣华语片 {len(rows)} 部；douban_pool 共 {db.execute('SELECT COUNT(*) FROM douban_pool').fetchone()[0]} 部")
    db.close()


if __name__ == "__main__":
    main()
