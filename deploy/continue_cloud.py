#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""云端续跑：KV/D1 已创建、快照已上传时，只部署 Worker + 写前端配置 + 部署 Pages。

不执行任何 git push，避免 Token 出现在命令行。
"""
import json
import os
import subprocess
import sys

import requests

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bootstrap_cloud import (  # noqa: E402
    CF_API, PAGES_PROJECT, ROOT, WORKER_NAME, cf_headers, load_secrets, run,
    worker_subdomain,
)


def main():
    env = load_secrets()
    tok, acc = env["CLOUDFLARE_API_TOKEN"], env["CLOUDFLARE_ACCOUNT_ID"]
    s = requests.Session()

    r = s.get(f"{CF_API}/user/tokens/verify", headers=cf_headers(tok), timeout=30)
    if r.status_code != 200 or r.json().get("result", {}).get("status") != "active":
        raise SystemExit("Cloudflare Token 无效")

    subdomain = worker_subdomain(s, tok, acc)
    if not subdomain:
        # 账号从未打开过 Workers & Pages 页时没有 workers.dev 子域，可用 API 创建。
        candidates = ["yingju-liujiuliang", "yingju-demo-" + acc[:6],
                      "yingju-" + acc[:8]]
        for cand in candidates:
            r = s.put(f"{CF_API}/accounts/{acc}/workers/subdomain",
                      headers=cf_headers(tok), json={"subdomain": cand}, timeout=30)
            if r.status_code == 200 and r.json().get("success"):
                subdomain = r.json()["result"]["subdomain"]
                print(f"[Cloudflare] workers.dev 子域已创建：{subdomain}", flush=True)
                break
            print(f"[Cloudflare] 子域 {cand} 不可用：{r.status_code}", flush=True)
    if not subdomain:
        raise SystemExit("未取得 workers.dev 子域，无法生成前端 API 地址")
    base = f"https://{WORKER_NAME}.{subdomain}.workers.dev"
    cfg = os.path.join(ROOT, "yingju-demo", "static", "config.js")
    open(cfg, "w", encoding="utf-8").write(
        "// 部署脚本自动生成，指向云端 API Worker\n"
        f"window.YJ_API_BASE = {json.dumps(base)};\n")
    print(f"[Cloudflare] 前端 API 地址：{base}", flush=True)

    cf_env = dict(os.environ)
    cf_env["CLOUDFLARE_API_TOKEN"] = tok
    cf_env["CLOUDFLARE_ACCOUNT_ID"] = acc
    try:
        wrangler = "wrangler" if subprocess.run(
            ["wrangler", "--version"], stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL).returncode == 0 else "npx"
    except FileNotFoundError:
        wrangler = "npx"
    cloud_dir = os.path.join(ROOT, "yingju-demo", "cloud")

    cmd = [wrangler] + ([] if wrangler == "wrangler" else ["--yes", "wrangler@latest"]) + ["deploy"]
    rc = run(cmd, cwd=cloud_dir, env=cf_env, check=False)
    print(f"[Cloudflare] Worker 部署退出码：{rc}", flush=True)

    rc = run([wrangler, "pages", "deploy", "yingju-demo/static",
              "--project-name", PAGES_PROJECT, "--branch=main"],
             env=cf_env, check=False)
    print(f"[Cloudflare] Pages 部署退出码：{rc}", flush=True)
    print(f"\nAPI：{base}", flush=True)


if __name__ == "__main__":
    main()
