#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤2：详情拉取（多线程断点续跑）
8 线程并发拉取 /movie/{id}?append_to_response=keywords,credits（zh-CN；中文简介缺失补 en-US），
原始 JSON 存 data/raw/{id}.json。断点续跑：已存在 raw 文件的自动跳过。无 DB 依赖。
"""
import os, time, json, sqlite3
from concurrent.futures import ThreadPoolExecutor, as_completed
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
RAW_DIR = os.path.join(DATA_DIR, "raw")
THREADS, RATE_RPS = 8, 10  # 全局 ~10 rps，远低于 TMDB 50 rps 上限

def load_key():
    with open(ENV_PATH) as f:
        for line in f:
            if line.strip().startswith("TMDB_API_KEY="):
                return line.strip().split("=", 1)[1]
    raise SystemExit("缺少 TMDB_API_KEY")

KEY = load_key()
import threading
_gate_lock, _last = threading.Lock(), [0.0]
def throttle():
    """全局令牌：保证跨线程总速率不超过 RATE_RPS"""
    while True:
        with _gate_lock:
            now = time.time(); wait = _last[0] + 1.0 / RATE_RPS - now
            if wait <= 0:
                _last[0] = now; return
        time.sleep(max(wait, 0.01))

def fetch_one(mid, session):
    throttle()
    try:
        r = session.get(f"{API_BASE}/movie/{mid}",
                        params={"api_key": KEY, "language": "zh-CN",
                                "append_to_response": "keywords,credits"}, timeout=30)
        if r.status_code == 429:
            time.sleep(5); throttle()
            r = session.get(f"{API_BASE}/movie/{mid}",
                            params={"api_key": KEY, "language": "zh-CN",
                                    "append_to_response": "keywords,credits"}, timeout=30)
        if r.status_code != 200:
            return mid, None
        d = r.json()
        if not (d.get("overview") or "").strip():
            throttle()
            r2 = session.get(f"{API_BASE}/movie/{mid}",
                             params={"api_key": KEY, "language": "en-US"}, timeout=30)
            if r2.status_code == 200:
                d["overview_en"] = r2.json().get("overview") or ""
        return mid, d
    except requests.RequestException:
        return mid, None

def main():
    os.makedirs(RAW_DIR, exist_ok=True)
    db = sqlite3.connect(DB_PATH)
    todo = [r[0] for r in db.execute(
        "SELECT tmdb_id FROM candidates ORDER BY popularity DESC")]
    db.close()
    todo = [m for m in todo if not os.path.exists(
        os.path.join(RAW_DIR, f"{m}.json"))]
    total = len(todo)
    print(f"待拉取 {total} 部", flush=True)
    done = fail = 0
    t0 = time.time()
    with ThreadPoolExecutor(max_workers=THREADS) as ex:
        futs = {ex.submit(fetch_one, m, requests.Session()): m for m in todo}
        for fut in as_completed(futs):
            mid, d = fut.result()
            if d is None:
                fail += 1; continue
            tmp = os.path.join(RAW_DIR, f".{mid}.tmp")
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(d, f, ensure_ascii=False)
            os.replace(tmp, os.path.join(RAW_DIR, f"{mid}.json"))
            done += 1
            if (done + fail) % 1000 == 0:
                speed = (done + fail) / (time.time() - t0)
                eta = (total - done - fail) / max(speed, 0.1) / 60
                print(f"进度 {done+fail}/{total} 失败{fail} 速度{speed:.1f}/s 剩{eta:.0f}分钟", flush=True)
    print(f"完成：成功 {done} 失败 {fail} 耗时 {(time.time()-t0)/60:.0f} 分钟", flush=True)

if __name__ == "__main__":
    main()
