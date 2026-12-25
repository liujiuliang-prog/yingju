#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从 Cloudflare KV 下载指定 key 的快照到本地 snapshot 目录。

用途
----
`build_charts_v086.py` 需要 `works_master.json` 作为「本地片库白名单」
（只展示本站已收录的作品，不编造条目）。但该文件：

  * 从未进入 git（`.gitignore` 排除了整个 `cloud/snapshot/`，只放行 charts.json）；
  * 不是 `daily-build` 的产出物（那条链路只恢复 mirror.db 与 i18n 缓存）；
  * 只在**生产 KV** 里有一份完整的（25,424 条）。

所以独立链路 `daily-hot.yml` 跑榜单重建时，本地没有这个文件 →
`build_charts_v086.py` 抛 FileNotFoundError → 榜单快照无法重建 →
上传步骤的日期校验会把陈旧的 charts.json 挡下来 → 整条日更失败。

本脚本在 daily-hot 中于榜单重建**之前**执行，把生产 KV 里的 works_master
拉回本地作为只读白名单。拉不到时由调用方决定是跳过榜单还是放行。

用法
----
    python3 deploy/kv_download.py works_master
    python3 deploy/kv_download.py works_master --out /path/to/file.json

环境变量
--------
    CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID
"""
import argparse
import os
import re
import sys

import requests

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
API = "https://api.cloudflare.com/client/v4"
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("key", help="要下载的 KV key")
    ap.add_argument("--out", default="", help="输出路径（默认 snapshot/<key>.json）")
    ap.add_argument("--required", action="store_true", help="缺失时以非零码退出")
    args = ap.parse_args()

    tok = os.environ.get("CLOUDFLARE_API_TOKEN")
    acc = os.environ.get("CLOUDFLARE_ACCOUNT_ID")
    if not tok or not acc:
        print("[KV↓] 缺少 CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID，跳过下载")
        return 1 if args.required else 0

    toml_path = os.path.join(ROOT, "yingju-demo", "cloud", "wrangler.toml")
    toml = open(toml_path, encoding="utf-8").read()
    m = re.search(r'\[\[kv_namespaces\]\][\s\S]*?\bid\s*=\s*"([^"]+)"', toml)
    if not m or m.group(1).startswith("REPLACE_"):
        print("[KV↓] wrangler.toml 中 KV namespace id 尚未写入，跳过下载")
        return 1 if args.required else 0
    ns = m.group(1)

    url = f"{API}/accounts/{acc}/storage/kv/namespaces/{ns}/values/{args.key}"
    try:
        r = requests.get(url, headers={"Authorization": f"Bearer {tok}"}, timeout=180)
    except Exception as exc:
        print(f"[KV↓] 请求失败：{exc}")
        return 1 if args.required else 0

    if r.status_code != 200 or not r.content:
        print(f"[KV↓] {args.key} 不存在于 KV（HTTP {r.status_code}）")
        return 1 if args.required else 0

    out = args.out or os.path.join(SNAP, args.key + ".json")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "wb") as f:
        f.write(r.content)
    print(f"[KV↓] {args.key} 已下载（{len(r.content) / 1048576:.2f}MB）→ {out}", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
