#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤8：冷启动题库构建（约 100 部）
分层抽样规则（规格书第五章）：
- 六域全覆盖、经典与近期精品对半、题材分散；
- 双库高分（优先精品档）；
- 体验维度有代表（规则层有标签的片优先入选，保证画像盲区少）。
产出：coldstart_item 表 + coldstart_pool.csv（供人工过目）。
"""
import os, json, sqlite3, random

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
random.seed(20261116)

DOMAIN_QUOTA = {1: 18, 2: 16, 3: 20, 4: 14, 5: 18, 6: 14}  # 六域至少各 2~3 部/批 → 域配额合计 100

def pick(db, domain, quota):
    """域内配额：经典(2005前)与近期(2006后)对半，题材尽量分散，体验层标签优先"""
    half = quota // 2
    picked = []
    used_genres = set()
    for era_cond, lim in (("year < 2006", half), ("year >= 2006", quota - half)):
        rows = list(db.execute(
            f"""SELECT m.tmdb_id, m.title_cn, m.year, m.genres, m.vote_avg, m.douban_score,
                (SELECT COUNT(*) FROM tag t WHERE t.movie_id=m.tmdb_id
                 AND t.dimension IN ('节奏','基调','情绪反应','场面','叙事','深度','尺度')) AS exp_n
                FROM movie m WHERE m.domain={domain} AND {era_cond}
                AND (m.douban_score >= 7.5 OR (m.douban_score IS NULL AND m.vote_avg >= 7.2))
                AND m.tmdb_id NOT IN (SELECT tmdb_id FROM coldstart_item)
                ORDER BY (m.vote_avg + COALESCE(m.douban_score,0)/2) DESC LIMIT 300"""))
        # 题材分散 + 体验标签优先
        rows.sort(key=lambda r: (-r[6], 0 if json.loads(r[3])[0] not in used_genres else 1))
        for r in rows:
            gs = json.loads(r[3])
            if any(g in used_genres for g in gs) and len(picked) < lim * 3:
                continue
            picked.append(r)
            used_genres.update(gs)
            if len([p for p in picked]) >= lim + (quota - half if era_cond.startswith("year <") else 0):
                pass
            if sum(1 for p in picked) >= (half if era_cond.startswith("year <") else quota):
                break
        if len(picked) >= quota: break
    return picked[:quota]

def main():
    db = sqlite3.connect(os.path.join(DATA_DIR, "mirror.db"))
    db.execute("PRAGMA journal_mode=WAL")
    db.execute("DROP TABLE IF EXISTS coldstart_item")
    db.execute("""CREATE TABLE coldstart_item (
      tmdb_id INTEGER PRIMARY KEY, batch_no INTEGER, slot TEXT,
      title TEXT, year INTEGER, domain INTEGER, genres TEXT,
      vote_avg REAL, douban_score REAL)""")
    all_picked, n = [], 0
    for domain, quota in DOMAIN_QUOTA.items():
        picked = pick(db, domain, quota)
        if len(picked) < quota:
            # 高分池不够时放宽评分线补齐
            extra = list(db.execute(
                f"""SELECT tmdb_id, title_cn, year, genres, vote_avg, douban_score, 0
                    FROM movie WHERE domain={domain}
                    AND tmdb_id NOT IN (SELECT tmdb_id FROM coldstart_item)
                    ORDER BY vote_avg DESC LIMIT {quota-len(picked)}"""))
            picked += [(e[0], e[1], e[2], e[3], e[4], e[5], e[6]) for e in extra]
        for i, r in enumerate(picked):
            batch = 1 if i < 10 else 2  # 每批 20 部：域内前 10 进批1、其余进批2 轮换
            slot = f"域{domain}-第{batch}批"
            n += 1
            db.execute("INSERT OR REPLACE INTO coldstart_item VALUES (?,?,?,?,?,?,?,?,?)",
                       (r[0], batch, slot, r[1], r[2], domain, r[3], r[4], r[5]))
    db.commit()
    # 人工过目 CSV
    import csv
    with open(os.path.join(DATA_DIR, "coldstart_pool.csv"), "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["批", "tmdb_id", "片名", "年份", "域", "题材", "TMDB评分", "豆瓣评分"])
        for row in db.execute("SELECT batch_no, tmdb_id, title, year, domain, genres, vote_avg, douban_score "
                              "FROM coldstart_item ORDER BY domain, batch_no"):
            w.writerow([row[0], row[1], row[2], row[3], row[4], row[5], row[6], row[7]])
    print(f"冷启动题库：{n} 部 → coldstart_item 表 + coldstart_pool.csv（请人工过目）")
    for d in range(1, 7):
        c = db.execute("SELECT COUNT(*) FROM coldstart_item WHERE domain=?", (d,)).fetchone()[0]
        print(f"  域{d}: {c} 部")

if __name__ == "__main__":
    main()
