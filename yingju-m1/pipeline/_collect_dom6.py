#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 候选增补（V2 扩容到 2 万部）
在既有 6.5/50 候选基础上，按 6.2/40 门槛对六域重新翻页：
- 新 ID 写入 candidates 表（保留原有 quorum 字段不动）
- 已存在的只追加 origin_domains，不覆盖评分/票数（保旧口径）
- 额外新增字段 collected_v2=1 便于区分，不影响下游
"""
import os, time, sqlite3, requests

def _find_env(fname="tmdb.env"):
    cands = []
    if os.environ.get("YINGJU_CONFIG"): cands.append(os.environ["YINGJU_CONFIG"])
    here = os.path.dirname(os.path.abspath(__file__))
    cands += [os.path.join(os.path.dirname(here), fname),
              os.path.join(os.path.dirname(here), "config.env"),
              os.path.join("/root/.config/yingju", fname)]
    for p in cands:
        if p and os.path.exists(p): return p
    return cands[-1]

KEY = None
for line in open(_find_env()):
    if line.strip().startswith("TMDB_API_KEY="):
        KEY = line.strip().split("=", 1)[1]
assert KEY, "缺少 TMDB_API_KEY"

API_BASE = "https://api.themoviedb.org/3"
DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
DB_PATH = os.path.join(DATA_DIR, "mirror.db")
DOMAINS = {
    1: "CN", 2: "HK|TW", 3: "JP", 4: "KR", 5: "US|CA",
    6: ("AL|AD|AT|BY|BE|BA|BG|HR|CZ|DK|EE|FI|FR|DE|GR|HU|IS|IE|IT|LV|LI|LT|LU|MT|MD|MC|ME|"
        "NL|MK|NO|PL|PT|RO|RU|SM|RS|SK|SI|ES|SE|CH|UA|GB"),
}
session = requests.Session()
RATE = 9

def api_get(path, params, retries=5):
    p = dict(params); p["api_key"] = KEY
    for a in range(retries):
        try:
            r = session.get(API_BASE + path, params=p, timeout=30)
            if r.status_code == 200:
                time.sleep(1.0 / RATE); return r.json()
            if r.status_code == 429: time.sleep(3 * (a + 1)); continue
            time.sleep(1.0 / RATE)
        except requests.RequestException:
            time.sleep(2 * (a + 1))
    return None

def main():
    db = sqlite3.connect(DB_PATH)
    cols = {r[1] for r in db.execute("PRAGMA table_info(candidates)")}
    if "collected_v2" not in cols:
        db.execute("ALTER TABLE candidates ADD COLUMN collected_v2 INTEGER DEFAULT 0")
    before = db.execute("SELECT COUNT(*) FROM candidates").fetchone()[0]
    print(f"扩充前候选 {before} 部", flush=True)
    for dom, countries in {6: DOMAINS[6]}.items():
        page, added = 1, 0
        while True:
            data = api_get("/discover/movie", {
                "vote_average.gte": 6.2, "vote_count.gte": 40,
                "with_origin_country": countries, "page": page,
                "sort_by": "popularity.desc", "language": "zh-CN"})
            if not data or "results" not in data:
                print(f"[域{dom}] 页{page}失败", flush=True); break
            for m in data["results"]:
                mid = m["id"]
                row = db.execute("SELECT origin_domains, collected_v2 FROM candidates WHERE tmdb_id=?", (mid,)).fetchone()
                if row:
                    ds = set((row[0] or "").split(",")); ds.add(str(dom))
                    db.execute("UPDATE candidates SET origin_domains=?, collected_v2=1 WHERE tmdb_id=?",
                               (",".join(sorted(ds)), mid))
                else:
                    db.execute("INSERT INTO candidates(tmdb_id,origin_domains,vote_average,vote_count,title,release_date,popularity,collected_v2) VALUES(?,?,?,?,?,?,?,1)",
                               (mid, str(dom), m["vote_average"], m["vote_count"], m["title"],
                                m.get("release_date") or "", m["popularity"]))
                    added += 1
            if page % 50 == 0:
                print(f"[域{dom}] 页{page} 新增{added}", flush=True)
            if page >= data.get("total_pages", 1): break
            page += 1
        db.commit()
        print(f"[域{dom}] 完成，新增 {added}，累计 {db.execute('SELECT COUNT(*) FROM candidates').fetchone()[0]}", flush=True)
    new = db.execute("SELECT COUNT(*) FROM candidates WHERE collected_v2=1").fetchone()[0]
    print(f"\n候选扩充完成：新增 {new} 部，总计 {db.execute('SELECT COUNT(*) FROM candidates').fetchone()[0]} 部", flush=True)
    db.close()

if __name__ == "__main__": main()
