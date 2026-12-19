#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""一次性回填：给库内西部片补"西部"题材标签（幂等）。

背景：build_mirror.py 的 GENRE_MAP 曾把 TMDB 西部(37) 并入"剧情"，
导致西部片标签在入库时被抹掉（黄金三镖客/姜戈/与狼共舞等）。
本脚本用 TMDB /discover/movie?with_genres=37 拉西部片全集，
与 mirror.db 库内 tmdb_id 求交集，给命中片补"西部"标签。

写入点（与 build_mirror.py 保持一致）：
  - movie.genres（JSON 数组，追加"西部"）
  - tag 表 dimension='题材' code='西部'（INSERT OR IGNORE，幂等）

幂等：已带"西部"标签的片跳过；可重复运行。
只写 movie.genres 与 tag 题材，不碰其他字段/表。
"""
import os, sys, json, time, sqlite3, argparse
import requests

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)  # yingju-m1
DB_PATH = os.path.join(ROOT, "data", "mirror.db")
API_BASE = "https://api.themoviedb.org/3"
WESTERN_ID = 37
WESTERN_CN = "西部"
MAX_PAGES = 100  # 保护：100 页 × 20 = 2000 部西部片，足够


def load_key():
    k = os.environ.get("TMDB_API_KEY", "").strip()
    if k:
        return k
    for p in [os.path.join(ROOT, "config.env"), os.path.join(ROOT, "tmdb.env")]:
        if os.path.isfile(p):
            for line in open(p, encoding="utf-8"):
                if line.strip().startswith("TMDB_API_KEY="):
                    return line.strip().split("=", 1)[1].strip().strip('"').strip("'")
    raise SystemExit("缺少 TMDB_API_KEY")


def api_get(session, key, path, params, retries=4):
    p = dict(params)
    p["api_key"] = key
    for a in range(retries):
        try:
            r = session.get(API_BASE + path, params=p, timeout=30)
            if r.status_code == 200:
                return r.json()
            if r.status_code == 429:
                time.sleep(2 * (a + 1))
                continue
        except Exception as e:
            print(f"  retry {a+1}: {e}", file=sys.stderr)
            time.sleep(1)
    return None


def fetch_western_ids(session, key):
    """分页拉 TMDB 西部片全集 tmdb_id。"""
    ids = set()
    for page in range(1, MAX_PAGES + 1):
        d = api_get(session, key, "/discover/movie",
                    {"with_genres": WESTERN_ID, "page": page,
                     "sort_by": "popularity.desc"})
        if not d:
            print(f"  第 {page} 页失败，停止")
            break
        results = d.get("results") or []
        for m in results:
            ids.add(int(m["id"]))
        total_pages = d.get("total_pages") or 1
        if page % 10 == 0 or page == 1:
            print(f"  西部片 discover 第 {page}/{total_pages} 页，累计 {len(ids)} 部", flush=True)
        if page >= total_pages:
            break
        time.sleep(0.12)
    return ids


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dry-run", action="store_true", help="只统计不写入")
    args = ap.parse_args()

    key = load_key()
    print(f"[key] 已加载（长度 {len(key)}）")

    db = sqlite3.connect(DB_PATH)
    db.execute("PRAGMA journal_mode=WAL")
    lib_ids = {r[0] for r in db.execute("SELECT tmdb_id FROM movie")}
    print(f"[库] mirror.db 共 {len(lib_ids)} 部电影")

    session = requests.Session()
    print("[TMDB] 拉取西部片全集（genre 37）...")
    western_ids = fetch_western_ids(session, key)
    print(f"[TMDB] 西部片全集 {len(western_ids)} 部")

    inter = western_ids & lib_ids
    print(f"[交集] 库内西部片 {len(inter)} 部")

    # 统计当前已带西部标签的
    already = set()
    for tid, gs in db.execute("SELECT tmdb_id, genres FROM movie WHERE tmdb_id IN (%s)" %
                              ",".join("?" * len(inter)) if inter else "SELECT tmdb_id, genres FROM movie WHERE 0",
                              tuple(inter) if inter else ()):
        try:
            if WESTERN_CN in json.loads(gs or "[]"):
                already.add(tid)
        except Exception:
            pass
    print(f"[现状] 已带西部标签 {len(already)} 部，待补 {len(inter) - len(already)} 部")

    if args.dry_run:
        print("[dry-run] 不写入。样例待补 tmdb_id:", sorted(inter - already)[:20])
        db.close()
        return

    changed = 0
    tag_added = 0
    batch = sorted(inter)
    for i, tid in enumerate(batch):
        row = db.execute("SELECT id, genres FROM movie WHERE tmdb_id=?", (tid,)).fetchone()
        if not row:
            continue
        mid, gs_raw = row
        try:
            gs = json.loads(gs_raw or "[]")
        except Exception:
            gs = []
        if WESTERN_CN not in gs:
            gs.append(WESTERN_CN)
            db.execute("UPDATE movie SET genres=? WHERE tmdb_id=?",
                       (json.dumps(gs, ensure_ascii=False), tid))
            changed += 1
        cur = db.execute("INSERT OR IGNORE INTO tag (movie_id,dimension,code,confidence,source) "
                         "VALUES (?,?,?,?,?)", (mid, "题材", WESTERN_CN, 1.0, "rule"))
        tag_added += cur.rowcount
        if (i + 1) % 200 == 0:
            db.commit()
            print(f"  处理 {i+1}/{len(batch)}，已补 movie {changed} / tag {tag_added}", flush=True)

    db.commit()
    print(f"[完成] movie.genres 补西部 {changed} 部；tag 补西部 {tag_added} 条")

    # 验证
    n_movie = db.execute(
        "SELECT COUNT(*) FROM movie WHERE genres LIKE '%西部%'").fetchone()[0]
    n_tag = db.execute(
        "SELECT COUNT(*) FROM tag WHERE dimension='题材' AND code='西部'").fetchone()[0]
    print(f"[验证] 库内含西部标签电影 {n_movie} 部；tag 西部 {n_tag} 条")
    # 抽检经典西部片
    for r in db.execute(
            "SELECT tmdb_id,title_cn,genres FROM movie WHERE tmdb_id IN (429,543,39879,34673)"):
        print("  抽检:", r)
    db.close()


if __name__ == "__main__":
    main()
