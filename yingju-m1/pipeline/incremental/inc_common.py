#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""增量更新脚本公共库：TMDB 客户端、状态文件、原子写盘、回执。

约束：
  · 只读 TMDB，不覆盖生产快照、不上传 KV、不改 liu 的实现代码；
  · 所有产物落在 yingju-m1/data/incremental/，可断点续跑、可幂等重放；
  · 显式浏览器型 UA，避免 Cloudflare/WAF 拦截。
"""
import datetime as dt
import json
import os
import time

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
PIPELINE = os.path.dirname(HERE)
M1 = os.path.dirname(PIPELINE)
ROOT = os.path.dirname(M1)
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
DATA = os.path.join(M1, "data")
INC_DIR = os.path.join(DATA, "incremental")
STATE_DIR = os.path.join(INC_DIR, "state")
CONFIG = os.path.join(M1, "config.env")
API = "https://api.themoviedb.org/3"
UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"}

os.makedirs(INC_DIR, exist_ok=True)
os.makedirs(STATE_DIR, exist_ok=True)


def today():
    return dt.datetime.now().strftime("%Y-%m-%d")


def now_iso():
    return dt.datetime.now().isoformat(timespec="seconds")


def jload(path, default=None):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default if default is not None else {}


def atomic_json(path, obj):
    """原子写 JSON，避免半截文件。"""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, separators=(",", ":"))
    os.replace(tmp, path)
    return os.path.getsize(path)


def load_state(name):
    return jload(os.path.join(STATE_DIR, name + ".json"), {})


def save_state(name, obj):
    obj["updated_at"] = now_iso()
    return atomic_json(os.path.join(STATE_DIR, name + ".json"), obj)


def load_key():
    k = os.environ.get("TMDB_API_KEY")
    if k:
        return k.strip()
    if os.path.isfile(CONFIG):
        for line in open(CONFIG, encoding="utf-8"):
            if line.strip().startswith("TMDB_API_KEY="):
                return line.strip().split("=", 1)[1].strip().strip('"').strip("'")
    raise RuntimeError("缺少 TMDB_API_KEY：设置环境变量或写入 " + CONFIG)


class TMDB:
    """带限速、429/5xx 退避与重试的 TMDB v3 客户端。"""

    def __init__(self, key=None, rate=8.0, retries=4):
        self.key = key or load_key()
        self.rate = rate
        self.retries = retries
        self.session = requests.Session()
        self.session.headers.update(UA)
        self._last = 0.0
        self.calls = 0
        self.errors = 0

    def get(self, path, params=None, retries=None):
        p = dict(params or {})
        p["api_key"] = self.key
        n = self.retries if retries is None else retries
        for attempt in range(n):
            wait = 1.0 / self.rate - (time.time() - self._last)
            if wait > 0:
                time.sleep(wait)
            try:
                r = self.session.get(API + path, params=p, timeout=30)
                self._last = time.time()
                self.calls += 1
                if r.status_code == 200:
                    return r.json()
                if r.status_code == 404:
                    return None
                if r.status_code in (429, 500, 502, 503, 504):
                    time.sleep(min(2 ** attempt, 12))
                    continue
                self.errors += 1
                print(f"  ! HTTP {r.status_code} {path} {list((params or {}).keys())}", flush=True)
                return None
            except Exception as e:
                self._last = time.time()
                self.errors += 1
                if attempt == n - 1:
                    print(f"  ! EXC {path}: {str(e)[:120]}", flush=True)
                    return None
                time.sleep(min(2 ** attempt, 12))
        return None

    def changes(self, endpoint, start, end, max_pages=500):
        """遍历 /movie/changes 或 /person/changes，返回变更 ID 列表（按页去重）。"""
        out = []
        seen = set()
        for page in range(1, max_pages + 1):
            d = self.get("/" + endpoint + "/changes",
                         {"start_date": start, "end_date": end, "page": page})
            if not d:
                break
            rows = d.get("results") or []
            for x in rows:
                tid = int(x.get("id") or 0)
                if tid and tid not in seen:
                    seen.add(tid)
                    out.append(tid)
            if page >= int(d.get("total_pages") or 0) or not rows:
                break
            if page % 25 == 0:
                print(f"    {endpoint}/changes page {page}: {len(out)} ids", flush=True)
        return out


def date_windows(days, chunk=14):
    """把回溯天数切成 TMDB changes 允许的最大 14 天窗口，返回 [(start,end),...]。"""
    end = dt.date.today()
    start = end - dt.timedelta(days=max(1, days))
    out = []
    cur = start
    while cur <= end:
        nxt = min(end, cur + dt.timedelta(days=chunk - 1))
        out.append((cur.isoformat(), nxt.isoformat()))
        cur = nxt + dt.timedelta(days=1)
    return out


def receipt(name, **kw):
    r = {"script": name, "at": now_iso()}
    r.update(kw)
    return r
