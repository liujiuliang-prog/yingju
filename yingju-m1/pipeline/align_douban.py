#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤3：豆瓣底册 ↔ TMDB 对齐（片名+年份+导演三元校验）
- TMDB /search/movie 检索候选；
- 打分：中文片名/原名精确/近似 + 年份 + 导演（镜像 raw 详情已存在时零成本校验）；
- 置信分层：high(自动入库) / medium(自动入库标记) / low(人工抽检队列 douban_manual_review.csv)。
结果存 douban.db 的 douban_align 表。
"""
import os, re, csv, json, time, sqlite3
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
RAW_DIR = os.path.join(DATA_DIR, "raw")
RATE_RPS = 4  # 与主拉取并行的保守限速

def load_key():
    with open(ENV_PATH) as f:
        for line in f:
            if line.strip().startswith("TMDB_API_KEY="):
                return line.strip().split("=", 1)[1]
    raise SystemExit("缺少 TMDB_API_KEY")

KEY = load_key()
session = requests.Session()

def api_get(path, params, retries=4):
    params = dict(params); params["api_key"] = KEY
    for attempt in range(retries):
        try:
            r = session.get(API_BASE + path, params=params, timeout=30)
            time.sleep(1.0 / RATE_RPS)
            if r.status_code == 200:
                return r.json()
            if r.status_code == 429:
                time.sleep(5)
        except requests.RequestException:
            time.sleep(2 * (attempt + 1))
    return None

def norm(s):
    """片名归一化：去空白/标点/常见装饰词"""
    if not s: return ""
    s = re.sub(r"[-—_\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》]", "", str(s).lower())
    s = re.sub(r"(剧场版|电影版|数码重映|修复版|重映版)$", "", s)
    return s

def title_score(d_title, cand):
    dt = norm(d_title)
    zh, orig = norm(cand.get("title")), norm(cand.get("original_title"))
    best = 0
    for ct, w in ((zh, 2), (orig, 2)):
        if not ct: continue
        if dt == ct: best = max(best, w)
        elif dt and (dt in ct or ct in dt): best = max(best, 1)
        else:
            from difflib import SequenceMatcher
            r = SequenceMatcher(None, dt, ct).ratio()
            if r >= 0.9: best = max(best, 1.5)
    return best

def director_check(tmdb_id, douban_directors):
    """导演校验：优先用已镜像的 raw 详情（零 API 成本）"""
    if not douban_directors: return None
    path = os.path.join(RAW_DIR, f"{tmdb_id}.json")
    if not os.path.exists(path): return None  # 无本地数据则跳过校验（不加分）
    with open(path, encoding="utf-8") as f:
        d = json.load(f)
    crew = (d.get("credits") or {}).get("crew") or []
    tmdb_dirs = {norm(c.get("name")) for c in crew if c.get("job") == "Director"}
    tmdb_dirs |= {norm(c.get("original_name")) for c in crew if c.get("job") == "Director"}
    dd = {norm(x) for x in re.split(r"[、/,\s]+", douban_directors) if x.strip()}
    if tmdb_dirs & dd: return 2
    # 中文名 vs 拼音原名无法直接比对，列为未知
    return 0 if tmdb_dirs else None

def main():
    db = sqlite3.connect(os.path.join(DATA_DIR, "douban.db"))
    db.execute("""CREATE TABLE IF NOT EXISTS douban_align (
      douban_id TEXT PRIMARY KEY, tmdb_id INTEGER, score REAL,
      tier TEXT, matched_title TEXT, note TEXT)""")
    db.commit()
    done_ids = {r[0] for r in db.execute("SELECT douban_id FROM douban_align")}
    pool = list(db.execute("SELECT douban_id, title, director, release_date FROM douban_pool"))
    todo = [p for p in pool if p[0] not in done_ids]
    print(f"待对齐 {len(todo)} 部", flush=True)
    stats = {"high": 0, "medium": 0, "low": 0, "none": 0}
    manual_rows = []
    for i, (did, title, director, rdate) in enumerate(todo, 1):
        year = rdate[:4] if rdate and len(rdate) >= 4 else None
        res = api_get("/search/movie", {"query": title, "language": "zh-CN",
                                        **({"year": year} if year else {})})
        cands = (res or {}).get("results") or []
        if year and not cands:  # 年份过滤过严 → 放宽重查
            res = api_get("/search/movie", {"query": title, "language": "zh-CN"})
            cands = (res or {}).get("results") or []
        best, best_c, best_sc = None, None, (0, -1, 0)
        for c in cands[:6]:
            ts = title_score(title, c)
            cy = (c.get("release_date") or "")[:4]
            ys = 1.0 if (year and cy == year) else (0.5 if year and cy and abs(int(cy) - int(year)) <= 1 else 0)
            ds = director_check(c["id"], director)
            total = ts + ys + (ds or 0)
            if total > best_sc[0]:
                best, best_c, best_sc = c, c.get("title"), (total, ts, ds or 0)
        if best is None or best_sc[0] < 2.5:
            tier = "none" if best is None else "low"
            if tier == "none": stats["none"] += 1
            else:
                stats["low"] += 1
                manual_rows.append((did, title, director, rdate, best["id"], best_c, round(best_sc[0], 2)))
            db.execute("INSERT OR REPLACE INTO douban_align VALUES (?,?,?,?,?,?)",
                       (did, 0 if best is None else best["id"], best_sc[0], tier, best_c or "", "需人工核对"))
        elif best_sc[0] >= 4:
            tier = "high"; stats["high"] += 1
            db.execute("INSERT OR REPLACE INTO douban_align VALUES (?,?,?,?,?,?)",
                       (did, best["id"], best_sc[0], tier, best_c, "三元强匹配"))
        else:
            tier = "medium"; stats["medium"] += 1
            db.execute("INSERT OR REPLACE INTO douban_align VALUES (?,?,?,?,?,?)",
                       (did, best["id"], best_sc[0], tier, best_c, "自动入库·低置信标记"))
        if i % 100 == 0:
            db.commit()
            print(f"对齐进度 {i}/{len(todo)}  {stats}", flush=True)
    db.commit()
    if manual_rows:
        with open(os.path.join(DATA_DIR, "douban_manual_review.csv"), "w",
                  encoding="utf-8-sig", newline="") as f:
            w = csv.writer(f)
            w.writerow(["douban_id", "豆瓣片名", "导演", "上映", "疑似tmdb_id", "TMDB片名", "匹配分"])
            w.writerows(manual_rows)
    print(f"对齐完成：{stats}，人工抽检队列 {len(manual_rows)} 部 → douban_manual_review.csv", flush=True)

if __name__ == "__main__":
    main()
