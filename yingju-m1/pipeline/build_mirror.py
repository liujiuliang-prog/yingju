#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤5：镜像构建（idempotent，可重复运行）
- 从 raw/*.json 解析，按规格书 3.4 建 movie 表 + 结构层 tag 表；
- 六域归属：production_countries 第一出品国机械判定；六域外剔除；
- 门槛复验：TMDB 口径 vote_average≥6.5 且 vote_count≥50（详情数据为准）；
  华语例外：豆瓣对齐 ≥6.0 的华语片不受 TMDB 门槛限制（华语库独立口径）；
- 题材归并：TMDB 19 genre → 16 题材（规格书·标签体系提案）；
- 结构层标签：题材 / 年代 / 片长 / 热度 入 tag 表。
"""
import os, json, sqlite3, collections

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
RAW_DIR = os.path.join(DATA_DIR, "raw")

# ---- 九域：第一出品国机械判定 ----
DOMAIN_MAP = {"CN": 1, "HK": 2, "TW": 2, "JP": 3, "KR": 4, "US": 5, "CA": 5}
EUROPE = {"AL","AD","AT","BY","BE","BA","BG","HR","CZ","DK","EE","FI","FR","DE","GR","HU",
          "IS","IE","IT","LV","LI","LT","LU","MT","MD","MC","ME","NL","MK","NO","PL","PT",
          "RO","RU","SM","RS","SK","SI","ES","SE","CH","UA","GB"}
for c in EUROPE: DOMAIN_MAP.setdefault(c, 6)
# 拉美含墨西哥（MX 不并入美加）；东南亚按 ASEAN 11 国；印度单列。
LATAM = {"MX","BR","AR","CL","CO","PE","VE","EC","BO","PY","UY","CU","DO","HT",
         "GT","HN","SV","NI","CR","PA","PR","BZ"}
SOUTHEAST_ASIA = {"TH","VN","ID","MY","SG","PH","MM","KH","LA","BN","TL"}
INDIA = {"IN"}
for c in LATAM: DOMAIN_MAP.setdefault(c, 7)
for c in SOUTHEAST_ASIA: DOMAIN_MAP.setdefault(c, 8)
for c in INDIA: DOMAIN_MAP.setdefault(c, 9)

# ---- TMDB genre id → 题材 ----
# 2026-12-19：修复丢弃式合并 bug——西部(37)原被并入"剧情"导致西部片标签丢失
# （黄金三镖客/姜戈/与狼共舞等源数据带 Western/西部，入库后只剩剧情）。
# 西部独立成标签。悬疑惊悚/音乐歌舞保留规格书的有意合并，不动。
GENRE_MAP = {28:"动作", 12:"冒险", 16:"动画", 35:"喜剧", 80:"犯罪", 99:"纪录片", 18:"剧情",
             10751:"家庭", 14:"奇幻", 36:"历史", 27:"恐怖", 10402:"音乐歌舞",
             9648:"悬疑惊悚", 53:"悬疑惊悚", 10749:"爱情", 878:"科幻", 10752:"战争",
             10770:"剧情", 37:"西部"}

def decade(year):
    if not year: return None
    y = int(year)
    if y < 1980: return "1980s前"
    return f"{(y//10)*10}s"

def runtime_tag(rt):
    if not rt or rt <= 0: return None
    if rt <= 90: return "短片≤90"
    if rt <= 120: return "标准90-120"
    if rt <= 150: return "长120-150"
    return "史诗150+"

def heat_tag(vc):
    if vc >= 3000: return "高热"
    if vc >= 300: return "中等"
    return "冷门"

def main():
    mirror = sqlite3.connect(os.path.join(DATA_DIR, "mirror.db"))
    douban = sqlite3.connect(os.path.join(DATA_DIR, "douban.db"))
    mirror.execute("PRAGMA journal_mode=WAL")
    # 豆瓣评分映射（对齐 high/medium 层）
    db_score = {}
    for did, tid, tier in douban.execute(
            "SELECT douban_id, tmdb_id, tier FROM douban_align WHERE tmdb_id>0 AND tier IN ('high','medium')"):
        row = douban.execute("SELECT rating, release_date FROM douban_pool WHERE douban_id=?", (did,)).fetchone()
        if row: db_score[tid] = row[0]

    # 候选集之外的豆瓣对齐片（华语库补充拉取队列）
    cand_ids = {r[0] for r in mirror.execute("SELECT tmdb_id FROM candidates")}
    aligned_ids = set(db_score)
    extend_list = sorted(aligned_ids - cand_ids)
    with open(os.path.join(DATA_DIR, "extend_fetch.txt"), "w") as f:
        f.write("\n".join(str(i) for i in extend_list))
    print(f"豆瓣对齐片不在 TMDB 镜像候选内（需补拉详情）：{len(extend_list)} 部 → extend_fetch.txt")

    mirror.execute("DROP TABLE IF EXISTS movie")
    mirror.execute("DROP TABLE IF EXISTS tag")
    mirror.execute("""CREATE TABLE movie (
      id INTEGER PRIMARY KEY, tmdb_id INTEGER UNIQUE, title_cn TEXT, title_orig TEXT,
      year INTEGER, release_date TEXT, domain INTEGER, runtime INTEGER,
      vote_avg REAL, vote_count INTEGER, douban_score REAL, douban_at TEXT,
      quality_tier INTEGER, overview TEXT, poster_path TEXT,
      genres TEXT, status INTEGER, updated_at TEXT)""")
    mirror.execute("""CREATE TABLE tag (
      movie_id INTEGER, dimension TEXT, code TEXT,
      confidence REAL, source TEXT, PRIMARY KEY (movie_id, dimension, code))""")
    mirror.execute("CREATE INDEX IF NOT EXISTS idx_movie_domain ON movie(domain)")

    stats = collections.Counter()
    tags_buf = []
    for fn in os.listdir(RAW_DIR):
        if not fn.endswith(".json"): continue
        try:
            with open(os.path.join(RAW_DIR, fn), encoding="utf-8") as f:
                d = json.load(f)
        except Exception:
            stats["parse_fail"] += 1; continue
        tid = d.get("id")
        if not tid: continue
        pcs = d.get("production_countries") or []
        # origin_country 优先（避免合拍片按出品国顺序误判，如韩片《魔女》被判华语）；
        # origin 缺失/无法归属时才回退 production_countries 首个匹配国。
        origin = d.get("origin_country") or []
        domain = None
        for cc in origin:
            domain = DOMAIN_MAP.get(cc)
            if domain: break
        if domain is None:
            for pc in pcs:
                domain = DOMAIN_MAP.get(pc["iso_3166_1"])
                if domain: break
        if domain is None:
            stats["domain_excluded"] += 1; continue
        va, vc = d.get("vote_average") or 0, d.get("vote_count") or 0
        ds = db_score.get(tid)
        tmdb_pass = va >= 6.5 and vc >= 50
        if not tmdb_pass and ds is None:
            stats["threshold_excluded"] += 1; continue
        if not tmdb_pass and ds is not None:
            stats["douban_only"] += 1   # 华语库口径收录
        else:
            stats["tmdb_pass"] += 1
        year = int((d.get("release_date") or "0000")[:4] or 0)
        qtier = 1 if (va >= 7.0 or (ds or 0) >= 7.0) else 0
        overview = (d.get("overview") or d.get("overview_en") or "").strip()
        genres = []
        for g in d.get("genres") or []:
            name = GENRE_MAP.get(g["id"])
            if name and name not in genres: genres.append(name)
        mirror.execute("""INSERT OR REPLACE INTO movie VALUES
          (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,datetime('now'))""",
          (tid, tid, d.get("title"), d.get("original_title"), year or None,
           d.get("release_date"), domain, d.get("runtime") or 0,
           va, vc, ds, ("2025" if ds else None), qtier, overview,
           d.get("poster_path"), json.dumps(genres, ensure_ascii=False)))
        # 结构层标签
        for g in genres:
            tags_buf.append((tid, "题材", g, 1.0, "rule"))
        dec = decade(year)
        if dec: tags_buf.append((tid, "年代", dec, 1.0, "rule"))
        rt = runtime_tag(d.get("runtime"))
        if rt: tags_buf.append((tid, "片长", rt, 1.0, "rule"))
        tags_buf.append((tid, "热度", heat_tag(vc), 1.0, "rule"))
        # 地域维度由 movie.domain 承载（不再重复入 tag 表）

    mirror.executemany("INSERT OR REPLACE INTO tag VALUES (?,?,?,?,?)", tags_buf)
    mirror.commit()
    print("\n=== 镜像构建完成 ===")
    print("影片统计:", dict(stats))
    total = mirror.execute("SELECT COUNT(*) FROM movie").fetchone()[0]
    print("movie 表:", total, "部")
    for dom, n in mirror.execute("SELECT domain, COUNT(*) FROM movie GROUP BY domain ORDER BY domain"):
        print(f"  域{dom}: {n} 部")
    qt = mirror.execute("SELECT quality_tier, COUNT(*) FROM movie GROUP BY quality_tier").fetchall()
    print("精品档:", dict(qt))
    ntag = mirror.execute("SELECT COUNT(*) FROM tag").fetchone()[0]
    nmov = mirror.execute("SELECT COUNT(DISTINCT movie_id) FROM tag").fetchone()[0]
    print(f"tag 表: {ntag} 条标签，覆盖 {nmov} 部")
    db_with = mirror.execute("SELECT COUNT(*) FROM movie WHERE douban_score IS NOT NULL").fetchone()[0]
    print("含豆瓣评分影片:", db_with)

if __name__ == "__main__":
    main()
