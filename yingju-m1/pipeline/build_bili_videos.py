#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""构建期抓取 B 站人气影评 / 片花 BV 号。

Cloudflare Worker 出口 IP 访问 bilibili.com 会被 412 拦截，因此本脚本在本机
（或 GitHub Actions）执行，结果写入 data/bili_video.json，由 build_snapshot.py
拆桶后上传 KV，Worker 只读取快照，不再在请求期访问 B 站。

支持断点续传：已抓取的影片 ID 会跳过。
"""
import json
import os
import random
import re
import sqlite3
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from urllib.parse import quote

import requests

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
DATA = os.path.join(ROOT, "data")
SHARD = int(os.environ.get("BILI_SHARD", "0"))
TOTAL = int(os.environ.get("BILI_TOTAL", "1"))
OUT = os.path.join(DATA, "bili_video.json" if TOTAL == 1 else f"bili_video_{SHARD}.json")
DB = os.path.join(DATA, "mirror.db")
MIN_VOTE = float(os.environ.get("BILI_MIN_VOTE", os.environ.get("SNAPSHOT_MIN_VOTE", "6.2")))
WORKERS = int(os.environ.get("BILI_WORKERS", "24"))
LIMIT = int(os.environ.get("BILI_LIMIT", "0"))
MAX = int(os.environ.get("BILI_MAX", "0"))
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
HEADERS = {"User-Agent": UA, "Referer": "https://www.bilibili.com/",
           "Accept": "application/json, text/plain, */*"}
API = "https://api.bilibili.com/x/web-interface/search/type"
_write_lock = threading.Lock()


def plain(s):
    return re.sub(r"\s+", "", re.sub(r"<[^>]+>", "", s or ""))


def title_key(s):
    s = plain(s)
    s = re.sub(r"[：:·•\-—()（）\[\]【】《》\"'!,，。！？\s]", "", s)
    return s[:5]


def candidates():
    c = sqlite3.connect(DB)
    rows = c.execute(
        "SELECT tmdb_id,title_cn,title_orig,vote_count,douban_score FROM movie "
        "WHERE coalesce(vote_avg,0)>=? ORDER BY coalesce(douban_score,0) DESC, "
        "coalesce(vote_count,0) DESC", (MIN_VOTE,)).fetchall()
    c.close()
    return [{"id": int(r[0]), "cn": r[1] or "", "orig": r[2] or ""} for r in rows]


def search(kw, tries=4):
    url = API + "?search_type=video&order=click&page=1&keyword=" + quote(kw)
    for i in range(tries):
        try:
            r = requests.get(url, headers=HEADERS, timeout=20)
            if r.status_code == 412:
                time.sleep(1.2 * (i + 1) + random.random())
                continue
            j = r.json()
            if j.get("code") == 0:
                return (j.get("data") or {}).get("result") or []
            if j.get("code") in (-412, -509):
                time.sleep(1.5 * (i + 1))
                continue
        except Exception:
            time.sleep(0.8 * (i + 1))
    return []


def one(m):
    best = None
    seen = set()
    titles = [x for x in (m["cn"], m["orig"]) if x]
    for t in titles:
        key = title_key(t)
        if not key or key in seen:
            continue
        seen.add(key)
        for suffix in ("影评", "预告"):
            rows = search(t + " " + suffix)
            for v in rows[:20]:
                if not isinstance(v, dict) or not v.get("bvid"):
                    continue
                vt = plain(v.get("title"))
                if key[:4] not in vt and not any(
                        w in vt for w in ("影评", "解说", "预告", "片花")):
                    continue
                item = {"bvid": v["bvid"], "title": vt[:160],
                        "author": plain(v.get("author"))[:80],
                        "play": int(v.get("play") or 0), "kind": suffix,
                        "embed": "https://player.bilibili.com/player.html?bvid=" +
                                 v["bvid"] + "&page=1&high_quality=1&danmaku=0",
                        "url": "https://www.bilibili.com/video/" + v["bvid"]}
                if best is None or item["play"] > best["play"]:
                    best = item
    return m["id"], best


def save(data):
    with _write_lock:
        tmp = OUT + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
        os.replace(tmp, OUT)


def main():
    data = {}
    if os.path.isfile(OUT):
        try:
            data = json.load(open(OUT, encoding="utf-8"))
        except Exception:
            data = {}
    all_items = candidates()
    if MAX:
        all_items = all_items[:MAX]
    if TOTAL > 1:
        all_items = all_items[SHARD::TOTAL]
    items = [m for m in all_items if str(m["id"]) not in data]
    if LIMIT:
        items = items[:LIMIT]
    print(f"[Bili] 待抓取 {len(items)} 部（已有 {len(data)}） workers={WORKERS}", flush=True)
    t0 = time.time()
    done = 0
    with ThreadPoolExecutor(max_workers=WORKERS) as ex:
        futs = [ex.submit(one, m) for m in items]
        for fu in as_completed(futs):
            try:
                mid, found = fu.result()
            except Exception:
                mid, found = 0, None
            if mid and found:
                data[str(mid)] = found
            done += 1
            if done % 200 == 0:
                save(data)
                el = time.time() - t0
                print(f"[Bili] {done}/{len(items)} 命中 {len(data)} "
                      f"{done / max(el, 1):.1f}/s 用时 {int(el)}s", flush=True)
    save(data)
    print(f"[Bili] 完成 {done} 部，命中 {len(data)}，用时 {int(time.time() - t0)}s", flush=True)


if __name__ == "__main__":
    main()
