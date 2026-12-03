#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤1：六域候选收集
discover/movie 按六域拉取评分≥6.5 + 票数≥50 的候选 ID，写入 SQLite candidates 表。
"""
import os, sys, time, json, sqlite3
import requests

def _find_env(fname="tmdb.env"):
    """按优先级定位配置文件：环境变量 > 项目内 config.env > 旧沙箱路径"""
    cands = []
    if os.environ.get("YINGJU_CONFIG"):
        cands.append(os.environ["YINGJU_CONFIG"])
    here = os.path.dirname(os.path.abspath(__file__))
    cands += [os.path.join(os.path.dirname(here), fname),
              os.path.join(os.path.dirname(here), "config.env"),
              os.path.join("/root/.config/yingju", fname)]
    for p in cands:
        if p and os.path.exists(p):
            return p
    return cands[-1]


ENV_PATH = _find_env()
API_BASE = "https://api.themoviedb.org/3"
DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
DB_PATH = os.path.join(DATA_DIR, "mirror.db")

def load_key():
    with open(ENV_PATH) as f:
        for line in f:
            line = line.strip()
            if line.startswith("TMDB_API_KEY="):
                return line.split("=", 1)[1]
    raise SystemExit("缺少 TMDB_API_KEY")

KEY = load_key()

DOMAINS = {
    1: "CN",                          # 中国大陆
    2: "HK|TW",                       # 中国香港·台湾
    3: "JP",                          # 日本
    4: "KR",                          # 韩国
    5: "US|CA",                       # 北美
    6: ("AL|AD|AT|BY|BE|BA|BG|HR|CZ|DK|EE|FI|FR|DE|GR|HU|IS|IE|IT|LV|LI|LT|LU|MT|MD|MC|ME|"
        "NL|MK|NO|PL|PT|RO|RU|SM|RS|SK|SI|ES|SE|CH|UA|GB"),  # 欧洲
}

session = requests.Session()
RATE_RPS = 8  # 限速（TMDB 上限 ~50/s，留足余量）

def api_get(path, params, retries=5):
    params = dict(params); params["api_key"] = KEY
    for attempt in range(retries):
        try:
            r = session.get(API_BASE + path, params=params, timeout=30)
            if r.status_code == 200:
                time.sleep(1.0 / RATE_RPS)
                return r.json()
            if r.status_code == 429:
                time.sleep(3 * (attempt + 1)); continue
            time.sleep(1.0 / RATE_RPS)
        except requests.RequestException:
            time.sleep(2 * (attempt + 1))
    return None

def main():
    os.makedirs(DATA_DIR, exist_ok=True)
    db = sqlite3.connect(DB_PATH)
    db.execute("""CREATE TABLE IF NOT EXISTS candidates (
        tmdb_id INTEGER PRIMARY KEY, origin_domains TEXT, vote_average REAL,
        vote_count INTEGER, title TEXT, release_date TEXT, popularity REAL)""")
    total_seen = 0
    for domain, countries in DOMAINS.items():
        page, collected, seen_before = 1, 0, db.execute(
            "SELECT COUNT(*) FROM candidates").fetchone()[0]
        while True:
            data = api_get("/discover/movie", {
                "vote_average.gte": 6.5, "vote_count.gte": 50,
                "with_origin_country": countries, "page": page,
                "sort_by": "popularity.desc", "language": "zh-CN"})
            if not data or "results" not in data:
                print(f"[域{domain}] 第{page}页失败，停止该域"); break
            results = data["results"]
            for m in results:
                prev = db.execute(
                    "SELECT origin_domains FROM candidates WHERE tmdb_id=?",
                    (m["id"],)).fetchone()
                if prev:  # 跨域合拍片：追加域号
                    ds = set(prev[0].split(",")); ds.add(str(domain))
                    db.execute("UPDATE candidates SET origin_domains=? WHERE tmdb_id=?",
                               (",".join(sorted(ds)), m["id"]))
                else:
                    db.execute("INSERT INTO candidates VALUES (?,?,?,?,?,?,?)",
                                (m["id"], str(domain), m["vote_average"],
                                 m["vote_count"], m["title"],
                                 m.get("release_date") or "", m["popularity"]))
            collected += len(results); total_seen += len(results)
            db.commit()
            if page % 50 == 0:
                print(f"[域{domain}] 已 {collected} 部 ...", flush=True)
            if page >= data.get("total_pages", 1):
                break
            page += 1
        now = db.execute("SELECT COUNT(*) FROM candidates").fetchone()[0]
        print(f"[域{domain}] 完成：本域翻页 {collected} 条，库内候选累计 {now}", flush=True)
    n = db.execute("SELECT COUNT(*) FROM candidates").fetchone()[0]
    print(f"\n候选收集完成：共 {n} 部（含跨域合并），API 调用 {total_seen} 条记录")

if __name__ == "__main__":
    main()
