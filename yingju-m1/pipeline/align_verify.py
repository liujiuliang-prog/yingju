#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤3c：对齐结果复验（零 API 成本）
主拉取完成后重跑：用 raw/{id}.json 的 credits 对 medium/low 层做导演校验，
命中则升级为 high；仍无导演数据的保持原层级。同时重生成人工抽检 CSV。
"""
import os, re, json, csv, sqlite3

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
RAW_DIR = os.path.join(DATA_DIR, "raw")

def norm(s):
    if not s: return ""
    s = re.sub(r"[-—_\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》]", "", str(s).lower())
    return re.sub(r"(剧场版|电影版|数码重映|修复版|重映版)$", "", s)

def main():
    db = sqlite3.connect(os.path.join(DATA_DIR, "douban.db"))
    rows = list(db.execute(
        "SELECT a.douban_id, a.tmdb_id, a.score, a.tier, p.title, p.director, p.release_date "
        "FROM douban_align a JOIN douban_pool p ON a.douban_id=p.douban_id "
        "WHERE a.tmdb_id > 0 AND a.tier IN ('medium','low')"))
    upgraded = 0
    for did, tid, score, tier, title, director, rdate in rows:
        path = os.path.join(RAW_DIR, f"{tid}.json")
        if not os.path.exists(path): continue
        with open(path, encoding="utf-8") as f:
            d = json.load(f)
        crew = (d.get("credits") or {}).get("crew") or []
        tdirs = set()
        for c in crew:
            if c.get("job") == "Director":
                tdirs.add(norm(c.get("name"))); tdirs.add(norm(c.get("original_name")))
        # 中文导演名 vs TMDB 中文名/原名
        ddirs = {norm(x) for x in re.split(r"[、/,\s]+", director or "") if x.strip()}
        if tdirs & ddirs:
            db.execute("UPDATE douban_align SET tier='high', score=score+2, note='导演校验通过(升级)' "
                       "WHERE douban_id=?", (did,))
            upgraded += 1
    db.commit()
    # 汇总 + 重新生成人工抽检 CSV
    stats = {}
    for tier, n in db.execute("SELECT tier, COUNT(*) FROM douban_align GROUP BY tier"):
        stats[tier] = n
    manual = []
    for did, tid, title, director, rdate, mt in db.execute(
            "SELECT a.douban_id, a.tmdb_id, p.title, p.director, p.release_date, a.matched_title "
            "FROM douban_align a JOIN douban_pool p ON a.douban_id=p.douban_id WHERE a.tier IN ('low','none')"):
        manual.append((did, title, director, rdate, tid, mt))
    with open(os.path.join(DATA_DIR, "douban_manual_review.csv"), "w",
              encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["douban_id", "豆瓣片名", "导演", "上映", "疑似tmdb_id", "TMDB片名"])
        w.writerows(manual)
    print(f"复验完成：升级 {upgraded} 部；分层 {stats}；人工抽检队列 {len(manual)} 部")

if __name__ == "__main__":
    main()
