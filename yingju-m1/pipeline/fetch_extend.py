#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤3b：豆瓣对齐补充拉取（extend_fetch.txt 中的 tmdb_id）
对齐成功但不在 TMDB 镜像候选内的华语片：补拉详情，作为华语库数据来源。
"""
import os, json, time, sqlite3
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
RAW_DIR = os.path.join(DATA_DIR, "raw")
THREADS, RATE_RPS = 4, 4

def load_key():
    with open(ENV_PATH) as f:
        for line in f:
            if line.strip().startswith("TMDB_API_KEY="):
                return line.strip().split("=", 1)[1]

KEY = load_key()
import threading
_lock, _last = threading.Lock(), [0.0]
def throttle():
    while True:
        with _lock:
            now = time.time(); wait = _last[0] + 1.0 / RATE_RPS - now
            if wait <= 0:
                _last[0] = now; return
        time.sleep(max(wait, 0.01))

def fetch_one(mid):
    throttle()
    try:
        r = requests.get(f"{API_BASE}/movie/{mid}",
                         params={"api_key": KEY, "language": "zh-CN",
                                 "append_to_response": "keywords,credits"}, timeout=30)
        if r.status_code != 200: return mid, None
        d = r.json()
        if not (d.get("overview") or "").strip():
            throttle()
            r2 = requests.get(f"{API_BASE}/movie/{mid}",
                              params={"api_key": KEY, "language": "en-US"}, timeout=30)
            if r2.status_code == 200:
                d["overview_en"] = r2.json().get("overview") or ""
        return mid, d
    except requests.RequestException:
        return mid, None

def main():
    os.makedirs(RAW_DIR, exist_ok=True)
    with open(os.path.join(DATA_DIR, "extend_fetch.txt")) as f:
        ids = [int(x) for x in f.read().split() if x.strip()]
    ids = [i for i in ids if not os.path.exists(os.path.join(RAW_DIR, f"{i}.json"))]
    print(f"待补拉 {len(ids)} 部", flush=True)
    done = fail = 0
    with ThreadPoolExecutor(max_workers=THREADS) as ex:
        futs = [ex.submit(fetch_one, i) for i in ids]
        for fut in as_completed(futs):
            mid, d = fut.result()
            if d is None: fail += 1; continue
            with open(os.path.join(RAW_DIR, f"{mid}.json"), "w", encoding="utf-8") as f:
                json.dump(d, f, ensure_ascii=False)
            done += 1
    print(f"完成：成功 {done} 失败 {fail}", flush=True)

if __name__ == "__main__":
    main()
