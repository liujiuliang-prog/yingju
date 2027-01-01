#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""一次性上传 precompute/tables 下全部 sim_* / ppl_* / trend_* 到 Cloudflare KV。

按 liu 8249585692 口径：GLM v2 精排 51 桶全部完成后一次性上传，不触发 Worker 部署
（最终重载由 liu 统一安排）。键名 = 文件名去 .json，含 sim_movie_en__p0/__p1 分片。
"""
import concurrent.futures
import os
import re
import sys
import time

import requests

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
sys.path.insert(0, os.path.join(ROOT, "deploy"))
import kv_upload as K  # noqa: E402

API = "https://api.cloudflare.com/client/v4"
LIMIT = 25 * 1024 * 1024
TAB = os.path.join(ROOT, "yingju-m1", "data", "precompute", "tables")


def load_secrets():
    p = os.path.join(ROOT, "deploy", "secrets.local.env")
    if os.path.isfile(p):
        for line in open(p, encoding="utf-8"):
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            os.environ.setdefault(k.strip(), v.strip().strip('"').strip("'"))


def main():
    load_secrets()
    tok = os.environ.get("CLOUDFLARE_API_TOKEN")
    acc = os.environ.get("CLOUDFLARE_ACCOUNT_ID")
    if not tok or not acc:
        raise SystemExit("缺少 CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID")
    toml = open(os.path.join(ROOT, "yingju-demo", "cloud", "wrangler.toml"), encoding="utf-8").read()
    ns = re.search(r'\[\[kv_namespaces\]\][\s\S]*?\bid\s*=\s*"([^"]+)"', toml).group(1)
    url = f"{API}/accounts/{acc}/storage/kv/namespaces/{ns}/values/"

    files = sorted(f for f in os.listdir(TAB) if f.endswith(".json"))
    only = os.environ.get("ONLY_PREFIX", "")
    pref = (only,) if only else ("sim_", "ppl_", "trend_")
    wanted = [f for f in files if f.startswith(pref)]
    if not wanted:
        raise SystemExit("tables 目录无 sim_/ppl_/trend_ 文件")

    groups = {"sim": 0, "ppl": 0, "trend": 0}
    for f in wanted:
        groups[f.split("_", 1)[0]] += 1
    print("UPLOAD_START files=%d sim=%d ppl=%d trend=%d ns=%s" %
          (len(wanted), groups["sim"], groups["ppl"], groups["trend"], ns[:8] + "***"), flush=True)

    s = requests.Session()
    s.headers.update({"Authorization": "Bearer " + tok, "Content-Type": "application/octet-stream"})

    def put(fn):
        key = fn[:-5]
        body = open(os.path.join(TAB, fn), "rb").read()
        if len(body) > LIMIT:
            return key, False, "over 25MiB"
        last = ""
        for i in range(8):
            try:
                r = s.put(url + key, data=body, timeout=180)
                if r.status_code == 200 and r.json().get("success"):
                    return key, True, "%.2fMB" % (len(body) / 1048576)
                last = "%s %s" % (r.status_code, r.text[:160])
            except Exception as e:
                last = str(e)[:160]
            time.sleep(2 + i * 2)
        return key, False, last

    ok, fail = [], []
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as ex:
        futs = {ex.submit(put, fn): fn for fn in wanted}
        for n, fut in enumerate(concurrent.futures.as_completed(futs), 1):
            key, good, info = fut.result()
            (ok if good else fail).append((key, info))
            if not good or n % 20 == 0 or n == len(futs):
                print("  [%d/%d] %s %s %s" % (n, len(futs), "OK" if good else "FAIL", key, info), flush=True)

    total = sum(float(i.rstrip("MB")) for _, i in ok if i.endswith("MB"))
    print("UPLOAD_DONE ok=%d fail=%d total_mb=%.1f" % (len(ok), len(fail), total), flush=True)
    for k, info in fail:
        print("  FAIL", k, info, flush=True)
    return 1 if fail else 0


if __name__ == "__main__":
    sys.exit(main())
