#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤4：海报下载（多线程断点续跑）
从 image.tmdb.org 下载 w185（宫格缩略）与 w342（详情页）两档海报。
"""
import os, time, sqlite3
from concurrent.futures import ThreadPoolExecutor, as_completed
import requests

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
RAW_DIR = os.path.join(DATA_DIR, "raw")
P_DIR = os.path.join(DATA_DIR, "posters")
THREADS, RATE_RPS = 8, 15

import threading
_gate_lock, _last = threading.Lock(), [0.0]
def throttle():
    while True:
        with _gate_lock:
            now = time.time(); wait = _last[0] + 1.0 / RATE_RPS - now
            if wait <= 0:
                _last[0] = now; return
        time.sleep(max(wait, 0.01))

def download(path_t, sizes):
    out = []
    for size in sizes:
        dest = os.path.join(P_DIR, size, path_t.replace("/", "_"))
        if os.path.exists(dest) and os.path.getsize(dest) > 0:
            out.append(True); continue
        throttle()
        try:
            r = requests.get(f"https://image.tmdb.org/t/p/{size}{path_t}", timeout=30)
            if r.status_code == 200 and len(r.content) > 100:
                tmp = dest + ".tmp"
                with open(tmp, "wb") as f: f.write(r.content)
                os.replace(tmp, dest)
                out.append(True)
            else:
                out.append(False)
        except requests.RequestException:
            out.append(False)
    return all(out)

def main():
    for s in ("w185", "w342"): os.makedirs(os.path.join(P_DIR, s), exist_ok=True)
    paths = set()
    for fn in os.listdir(RAW_DIR):
        if not fn.endswith(".json"): continue
        with open(os.path.join(RAW_DIR, fn), encoding="utf-8") as f:
            try: d = json.load(f)
            except Exception: continue
        if d.get("poster_path"): paths.add(d["poster_path"])
    paths = sorted(paths)
    print(f"待下载海报 {len(paths)} 张 ×2 档", flush=True)
    done = fail = 0; t0 = time.time()
    with ThreadPoolExecutor(max_workers=THREADS) as ex:
        futs = {ex.submit(download, p, ("w185", "w342")): p for p in paths}
        for fut in as_completed(futs):
            if fut.result(): done += 1
            else: fail += 1
            if (done + fail) % 2000 == 0:
                print(f"进度 {done+fail}/{len(paths)} 失败{fail} 耗时{(time.time()-t0)/60:.0f}分", flush=True)
    print(f"完成：成功 {done} 失败 {fail}", flush=True)

import json
if __name__ == "__main__":
    main()
