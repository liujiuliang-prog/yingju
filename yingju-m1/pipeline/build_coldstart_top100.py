#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 冷启动题库 v2（用户定案：豆瓣 Top100 + 六域补齐）
- 底：豆瓣 Top250 前 100（按榜单顺序）
- 映射：豆瓣片名+年份 → 影视荐库 tmdb_id（中文标题精确匹配，年份 ±1）
- 补齐：每域至少 8 部；不足处从库内精品档高分片按域补充（AI 推荐）
- 落库：coldstart_item（batch_no 按域内顺序两批轮换）+ coldstart_pool.csv
"""
import os, re, csv, json, sqlite3

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
TOP_CSV = os.path.join(DATA_DIR, "douban_top250_movies.csv")

DOMAIN_NAME = {1: "中国大陆", 2: "中国香港·台湾", 3: "日本", 4: "韩国", 5: "北美", 6: "欧洲"}
MIN_PER_DOMAIN = 8

# 六域补齐推荐（精品档高分 + 类型覆盖；豆瓣未进 Top100 的口碑片）
SUPPLEMENT = {
    1: ["霸王别姬", "活着", "阳光灿烂的日子", "让子弹飞", "我不是药神", "大红灯笼高高挂", "一一", "牯岭街少年杀人事件"],
    2: ["无间道", "英雄本色", "重庆森林", "花样年华", "大话西游之大圣娶亲", "食神", "功夫", "甜蜜蜜"],
    3: ["千与千寻", "七武士", "东京物语", "罗生门", "情书", "菊次郎的夏天", "入殓师", "小偷家族"],
    4: ["寄生虫", "杀人回忆", "熔炉", "素媛", "老男孩", "辩护人", "出租车司机", "燃烧"],
    5: ["教父", "肖申克的救赎", "阿甘正传", "星际穿越", "盗梦空间", "蝙蝠侠：黑暗骑士", "低俗小说", "楚门的世界"],
    6: ["这个杀手不太冷", "天堂电影院", "美丽人生", "海上钢琴师", "两杆大烟枪", "猜火车", "西西里的美丽传说", "触不可及"],
}

def norm_title(s):
    s = (s or "").replace(" ", "").replace("：", ":").replace("·", "")
    s = re.sub(r"[！!？?（）()《》\[\]【】,，.。:：'\"“”‘’]", "", s)
    return s.strip()

_IDX = None
def build_index(db):
    global _IDX
    _IDX = {}
    for tid, tc, yr in db.execute("SELECT tmdb_id, title_cn, year FROM movie"):
        n = norm_title(tc)
        if n and n not in _IDX: _IDX[n] = (tid, yr)
    return _IDX

def find_id(db, title, year):
    idx = _IDX or build_index(db)
    t = norm_title(title)
    if not t: return None
    if t in idx:
        return idx[t][0]
    for n, (tid, yr) in idx.items():
        if len(n) >= 4 and (t in n or n in t):
            if year and yr and abs(yr - int(year)) <= 1: return tid
    for n, (tid, yr) in idx.items():
        if len(n) >= 4 and (t in n or n in t): return tid
    return None

def main():
    db = sqlite3.connect(os.path.join(DATA_DIR, "mirror.db"))
    db.execute("PRAGMA journal_mode=WAL")
    db.execute("DROP TABLE IF EXISTS coldstart_item")
    db.execute("""CREATE TABLE coldstart_item (
      tmdb_id INTEGER PRIMARY KEY, batch_no INTEGER, slot TEXT,
      title TEXT, year INTEGER, domain INTEGER, genres TEXT,
      vote_avg REAL, douban_score REAL, source TEXT)""")

    rows = list(csv.DictReader(open(TOP_CSV, encoding="utf-8-sig")))
    rows = [{ (k.lstrip("\ufeff")): v for k, v in r.items()} for r in rows][:100]
    picked, miss = {}, []
    for i, r in enumerate(rows, 1):
        year = (r.get("release_date") or "")[:4]
        tid = find_id(db, r.get("title"), year)
        if not tid:
            miss.append((i, r.get("title"), year)); continue
        picked[tid] = {"douban": float(r["rating"]), "rank": i, "title": r.get("title")}
    print(f"Top100 命中影视荐库：{len(picked)} 部；未命中 {len(miss)} 部 {miss[:5]}")

    # 六域补齐
    by_domain = {}
    for tid in picked:
        d = db.execute("SELECT domain FROM movie WHERE tmdb_id=?", (tid,)).fetchone()
        if d: by_domain.setdefault(d[0], []).append(tid)
    for dom, names in SUPPLEMENT.items():
        cur = len(by_domain.get(dom, []))
        if cur >= MIN_PER_DOMAIN: continue
        for name in names:
            if cur >= MIN_PER_DOMAIN: break
            tid = find_id(db, name, None)
            if not tid or tid in picked: continue
            d = db.execute("SELECT domain FROM movie WHERE tmdb_id=?", (tid,)).fetchone()
            if not d or d[0] != dom: continue
            picked[tid] = {"douban": None, "rank": 999, "title": name, "source": "AI补齐"}
            by_domain.setdefault(dom, []).append(tid); cur += 1
    print(f"补齐后题库：{len(picked)} 部")

    # 落库：按域分组，域内按榜单序/评分排，两批轮换（每批 ≤10 部/域）
    order = sorted(picked.items(), key=lambda kv: (kv[1]["rank"]))
    per_domain_count = {}
    result = []
    for tid, meta in order:
        m = db.execute("SELECT title_cn, year, domain, genres, vote_avg, douban_score FROM movie WHERE tmdb_id=?",
                       (tid,)).fetchone()
        if not m: continue
        dom = m[2]
        n = per_domain_count.get(dom, 0); per_domain_count[dom] = n + 1
        batch = 1 if n < 10 else 2
        src = meta.get("source") or ("豆瓣Top100 #%d" % meta["rank"])
        result.append((tid, batch, f"域{dom}-第{batch}批", m[0], m[1], dom, m[3],
                       m[4], m[5] if m[5] is not None else meta["douban"], src))
    db.executemany("INSERT OR REPLACE INTO coldstart_item VALUES (?,?,?,?,?,?,?,?,?,?)", result)
    db.commit()
    with open(os.path.join(DATA_DIR, "coldstart_pool.csv"), "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["批", "tmdb_id", "片名", "年份", "域", "题材", "TMDB评分", "豆瓣评分", "来源"])
        for r in result:
            w.writerow([r[1], r[0], r[3], r[4], DOMAIN_NAME.get(r[5]), r[6], r[7], r[8], r[9]])
    print("冷启动题库落库：", len(result), "部")
    for d in sorted(per_domain_count):
        print(f"  {DOMAIN_NAME[d]}: {per_domain_count[d]} 部")

if __name__ == "__main__":
    main()
