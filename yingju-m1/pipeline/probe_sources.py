#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""实测影视仓接口源：list 可用性 + 精确搜索命中，输出优选 JSON。"""
import json
import os
import re
import sys
import time
from concurrent.futures import ThreadPoolExecutor, as_completed

import requests

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
YJ = os.path.join(ROOT, "yingju-demo", "static", "yj_sources.json")
UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124 Safari/537.36"}
QUERIES = ["欢迎来龙餐馆", "半泽直树", "盗梦空间"]
TIMEOUT = 12


def norm(s):
    return re.sub(r"[\s\W_]+", "", str(s or "")).lower()


def get(url):
    r = requests.get(url, headers=UA, timeout=TIMEOUT)
    r.raise_for_status()
    return r.text


def collect_apis():
    """从当前订阅 + 用户给出的订阅里收集候选 API。"""
    apis = {}
    cur = json.load(open(YJ, encoding="utf-8")) if os.path.isfile(YJ) else {}
    for s in cur.get("sites", []):
        if str(s.get("api", "")).startswith("http") and not str(s.get("api", "")).endswith(".py"):
            apis[s["api"]] = s.get("name") or s.get("key") or ""

    subs = [
        "https://www.iyouhun.com/tv/dc", "https://www.iyouhun.com/tv/yh",
        "https://9877.kstore.space/AnotherDS/api.json", "http://xhztv.top/dc/",
        "http://xhztv.top/DC.txt", "http://xmbjm.fh4u.org/dc.txt",
    ]
    for sub in subs:
        try:
            txt = get(sub)
        except Exception as e:
            print("[订阅不可达]", sub, str(e)[:60], file=sys.stderr)
            continue
        found = re.findall(r'https?://[^\s"\',\\]+?/api\.php/provide/vod/?', txt)
        for a in found:
            a = a.replace("\\/", "/").rstrip("/") + "/"
            apis.setdefault(a, sub.split("/")[2])
        for a in re.findall(r'https?://[^\s"\',\\]+?api\.php[^\s"\',\\]*', txt):
            a = a.replace("\\/", "/")
            if "provide/vod" in a:
                apis.setdefault(a.rstrip("/") + "/", sub.split("/")[2])
    return apis


def probe(api):
    """探测单个 API：list 是否有数据 + 精确搜索是否命中。"""
    out = {"api": api, "list": 0, "search": {}, "ok": False, "note": ""}
    base = api.rstrip("/") + "/"
    try:
        txt = get(base + "?ac=list")
        d = json.loads(txt)
        out["list"] = len(d.get("list") or [])
    except Exception as e:
        out["note"] = "list失败:" + str(e)[:60]
        return out
    hits = []
    for q in QUERIES:
        try:
            txt = get(base + "?ac=search&wd=" + requests.utils.quote(q))
            d = json.loads(txt)
            rows = d.get("list") or []
            nq = norm(q)
            good = [r for r in rows if nq in norm(r.get("vod_name"))]
            hits.append(1 if good else 0)
            out["search"][q] = {"total": len(rows), "exact": len(good),
                                "first": [r.get("vod_name") for r in (good or rows)[:3]]}
        except Exception as e:
            hits.append(0)
            out["search"][q] = {"error": str(e)[:50]}
    out["score"] = sum(hits)
    out["ok"] = out["list"] > 0 and out["score"] >= 2
    return out


def main():
    apis = collect_apis()
    print(f"候选 API {len(apis)} 个", file=sys.stderr)
    results = []
    with ThreadPoolExecutor(max_workers=12) as ex:
        futs = {ex.submit(probe, a): a for a in apis}
        for f in as_completed(futs):
            try:
                results.append(f.result())
            except Exception as e:
                print("probe失败", futs[f], str(e)[:60], file=sys.stderr)
    results.sort(key=lambda x: (-x.get("score", 0), -x.get("list", 0)))
    keep = [r for r in results if r["ok"]]
    print("\n=== 可用源 ===")
    for r in keep:
        print(f"{r['score']}/3 list={r['list']:<4} {r['api']}")
        for q, v in r["search"].items():
            print(f"    {q}: {v}")
    print("\n=== 剔除 ===")
    for r in results:
        if not r["ok"]:
            print(f"{r.get('score',0)}/3 list={r['list']:<4} {r['api']}  {r['note']}")
    json.dump({"kept": keep, "all": results}, open(os.path.join(ROOT, "yingju-m1", "data", "source_probe.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=2)


if __name__ == "__main__":
    main()
