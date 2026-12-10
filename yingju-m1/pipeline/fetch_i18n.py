#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 推荐库多语言拉取

对入选推荐库的影片，从 TMDB 拉取 en-US / ja-JP / ko-KR 的
title / overview / poster_path。繁体中文在构建快照时用 OpenCC 从简体转换。

特性：
  - 断点续传：进度写到 data/i18n_raw.json，重跑只补缺的
  - 并发 + 429 退避重试
  - 只拉推荐库入选影片（与快照门槛一致）
"""
import os
import sys
import json
import time
import random
import sqlite3
import threading
from concurrent.futures import ThreadPoolExecutor, as_completed

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, ".."))
DATA = os.path.join(ROOT, "data")
OUT = os.path.join(DATA, "i18n_raw.json")
CONF = os.path.join(ROOT, "config.env")
API = "https://api.themoviedb.org/3/movie/"
LANGS = ("en-US", "ja-JP", "ko-KR")
MIN_VOTE = float(os.environ.get("SNAPSHOT_MIN_VOTE", "6.2"))
WORKERS = int(os.environ.get("I18N_WORKERS", "20"))

_lock = threading.Lock()
_local = threading.local()


def api_key():
    if not os.path.exists(CONF):
        raise SystemExit("缺少 " + CONF)
    for line in open(CONF, encoding="utf-8"):
        if line.strip().startswith("TMDB_API_KEY="):
            return line.split("=", 1)[1].strip().strip('"').strip("'")
    raise SystemExit("config.env 中缺少 TMDB_API_KEY")


def session():
    s = getattr(_local, "s", None)
    if s is None:
        s = requests.Session()
        s.trust_env = False
        s.headers.update({"User-Agent": "Mozilla/5.0 (yingju-i18n)"})
        _local.s = s
    return s


def candidate_ids():
    db = sqlite3.connect(os.path.join(DATA, "mirror.db"))
    ids = [r[0] for r in db.execute(
        "SELECT tmdb_id FROM movie WHERE COALESCE(vote_avg,0)>=? ORDER BY tmdb_id", (MIN_VOTE,))]
    db.close()
    return ids


def fetch_one(mid, key):
    out = {}
    for lang in LANGS:
        for attempt in range(5):
            try:
                r = session().get(API + str(mid),
                                  params={"api_key": key, "language": lang}, timeout=25)
                if r.status_code == 429:
                    time.sleep(min(30, 2 ** attempt) + random.random())
                    continue
                if r.status_code != 200:
                    break
                d = r.json()
                out[lang] = {
                    "t": d.get("title") or "",
                    "o": d.get("overview") or "",
                    "p": d.get("poster_path") or "",
                }
                break
            except Exception:
                time.sleep(1 + attempt)
        # 语言之间轻微错峰，降低 429 概率
        time.sleep(0.02)
    return mid, out


def main():
    key = api_key()
    ids = candidate_ids()
    have = {}
    if os.path.exists(OUT):
        try:
            have = json.load(open(OUT, encoding="utf-8"))
        except Exception:
            have = {}
    # 已有完整三语言的跳过
    todo = [i for i in ids if not all(l in (have.get(str(i)) or {}) for l in LANGS)]
    print(f"[i18n] 候选 {len(ids)} 部，已完成 {len(ids)-len(todo)} 部，待拉 {len(todo)} 部", flush=True)
    if not todo:
        print("[i18n] 无需拉取")
        return

    done = 0
    t0 = time.time()
    batch = {}
    with ThreadPoolExecutor(max_workers=WORKERS) as ex:
        futs = {ex.submit(fetch_one, mid, key): mid for mid in todo}
        for fut in as_completed(futs):
            mid, data = fut.result()
            have[str(mid)] = data
            done += 1
            if done % 200 == 0:
                with _lock:
                    json.dump(have, open(OUT, "w", encoding="utf-8"), ensure_ascii=False)
                el = time.time() - t0
                print(f"[i18n] {done}/{len(todo)}  {done/el:.1f}/s  预计剩余 "
                      f"{int((len(todo)-done)/(done/el)/60)} 分钟", flush=True)
    json.dump(have, open(OUT, "w", encoding="utf-8"), ensure_ascii=False)
    print(f"[i18n] 完成，用时 {int(time.time()-t0)} 秒，文件 {OUT}", flush=True)


if __name__ == "__main__":
    main()
