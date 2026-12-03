#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 cloud/snapshot/*.json 上传到 Cloudflare KV（供 GitHub Actions 调用）。

需要环境变量：
  CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID
KV namespace ID 从 yingju-demo/cloud/wrangler.toml 读取。
"""
import os
import re
import sys

import requests

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
API = "https://api.cloudflare.com/client/v4"
KEYS = ["catalog", "light", "index", "tags", "people", "pools", "meta", "coldstart"]


def main():
    tok = os.environ.get("CLOUDFLARE_API_TOKEN")
    acc = os.environ.get("CLOUDFLARE_ACCOUNT_ID")
    if not tok or not acc:
        raise SystemExit("缺少 CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID")
    toml = open(os.path.join(ROOT, "yingju-demo", "cloud", "wrangler.toml"),
                encoding="utf-8").read()
    m = re.search(r'\[\[kv_namespaces\]\][\s\S]*?\bid\s*=\s*"([^"]+)"', toml)
    if not m or m.group(1).startswith("REPLACE_"):
        raise SystemExit("wrangler.toml 中 KV namespace id 尚未写入")
    ns = m.group(1)

    snap = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
    s = requests.Session()
    for key in KEYS:
        p = os.path.join(snap, key + ".json")
        if not os.path.isfile(p):
            raise SystemExit("缺少快照：" + p)
        with open(p, "rb") as f:
            body = f.read()
        if len(body) > 25 * 1024 * 1024:
            raise SystemExit(f"{key} 超过 KV 单值 25MiB 上限")
        url = f"{API}/accounts/{acc}/storage/kv/namespaces/{ns}/values/{key}"
        r = s.put(url, headers={"Authorization": f"Bearer {tok}",
                                "Content-Type": "application/octet-stream"},
                  data=body, timeout=180)
        if r.status_code != 200 or not r.json().get("success"):
            raise SystemExit(f"上传 {key} 失败：{r.status_code} {r.text[:300]}")
        print(f"[KV] {key} 已上传（{len(body) / 1048576:.2f}MB）", flush=True)


if __name__ == "__main__":
    sys.exit(main())
