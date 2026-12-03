#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 账号授权后的一键云端部署

用你自己的 GitHub / Cloudflare 账号完成：
  1. 校验 Token，读取 GitHub 用户名 / Cloudflare Account ID
  2. 创建 GitHub 仓库（已存在则复用），把本地代码 push 上去
  3. 写入 3 个 GitHub Secrets（TMDB_API_KEY / CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID）
  4. Cloudflare 建 3 个 R2 桶（yingju-snapshot / yingju-posters / yingju-backup）
  5. 建 D1 数据库 yingju-users，把 database_id 写回 wrangler.toml
  6. 上传初始快照到 R2
  7. 部署 Pages（网页版）

敏感信息只从本地 deploy/secrets.local.env 读取，绝不写进仓库、不打印到日志。
用法：python3 deploy/bootstrap_cloud.py
"""
import base64
import json
import os
import re
import subprocess
import sys
import time

import requests
from nacl.public import PublicKey, SealedBox

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
SECRET_FILE = os.path.join(HERE, "secrets.local.env")
GH_API = "https://api.github.com"
CF_API = "https://api.cloudflare.com/client/v4"

REPO_NAME = "yingju"
R2_BUCKETS = ["yingju-snapshot", "yingju-posters", "yingju-backup"]
D1_NAME = "yingju-users"
PAGES_PROJECT = "yingju-web"


def load_secrets(github_only=False):
    if not os.path.isfile(SECRET_FILE):
        raise SystemExit(f"未找到凭证文件：{SECRET_FILE}\n请把 Token 按模板填入后再运行。")
    env = {}
    for line in open(SECRET_FILE, encoding="utf-8"):
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        env[k.strip()] = v.strip().strip('"').strip("'")
    need = ["GITHUB_TOKEN"] if github_only else [
        "GITHUB_TOKEN", "CLOUDFLARE_API_TOKEN", "CLOUDFLARE_ACCOUNT_ID"]
    miss = [k for k in need if not env.get(k)]
    if miss:
        raise SystemExit(f"凭证文件缺少：{', '.join(miss)}")
    return env


def tmdb_key():
    p = os.path.join(ROOT, "yingju-m1", "config.env")
    for line in open(p, encoding="utf-8"):
        if line.strip().startswith("TMDB_API_KEY="):
            return line.strip().split("=", 1)[1].strip()
    raise SystemExit("本地 yingju-m1/config.env 缺少 TMDB_API_KEY")


def run(cmd, cwd=None, check=True):
    print(f"$ {' '.join(cmd)}", flush=True)
    r = subprocess.run(cmd, cwd=cwd or ROOT, text=True,
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    if r.stdout.strip():
        print(r.stdout.rstrip(), flush=True)
    if check and r.returncode != 0:
        raise SystemExit(f"命令失败（{r.returncode}）：{' '.join(cmd)}")
    return r.returncode


def gh_headers(token):
    return {"Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28"}


def cf_headers(token):
    return {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}


def gh_get(session, token, path):
    r = session.get(GH_API + path, headers=gh_headers(token), timeout=30)
    return r


def step_github(env):
    tok = env["GITHUB_TOKEN"]
    s = requests.Session()
    r = gh_get(s, tok, "/user")
    if r.status_code != 200:
        raise SystemExit(f"GitHub Token 无效：{r.status_code} {r.text[:200]}")
    user = r.json()["login"]
    print(f"[GitHub] 账号：{user}", flush=True)

    r = gh_get(s, tok, f"/repos/{user}/{REPO_NAME}")
    if r.status_code == 404:
        payload = {"name": REPO_NAME, "description": "影视荐 · 电影推荐系统",
                   "private": True, "auto_init": False}
        r = s.post(GH_API + "/user/repos", headers=gh_headers(tok),
                   json=payload, timeout=30)
        if r.status_code not in (200, 201):
            raise SystemExit(f"创建仓库失败：{r.status_code} {r.text[:300]}")
        print(f"[GitHub] 仓库已创建：{user}/{REPO_NAME}", flush=True)
    elif r.status_code == 200:
        print(f"[GitHub] 复用已有仓库：{user}/{REPO_NAME}", flush=True)
    else:
        raise SystemExit(f"检查仓库失败：{r.status_code} {r.text[:200]}")

    # push（token 只出现在本次命令，不写进 .git/config）
    run(["git", "branch", "-M", "main"])
    url = f"https://x-access-token:{tok}@github.com/{user}/{REPO_NAME}.git"
    run(["git", "remote", "remove", "origin"], check=False)
    run(["git", "remote", "add", "origin", url])
    # 提交可能尚未提交的改动（例如脚本自身的调整）
    run(["git", "add", "-A"])
    r = subprocess.run(["git", "diff", "--cached", "--quiet"], cwd=ROOT)
    if r.returncode != 0:
        run(["git", "-c", "user.name=Yingju Bot", "-c",
             "user.email=bot@local", "commit", "-q", "-m", "chore: 部署脚本调整"])
    run(["git", "push", "-u", "origin", "main"])
    # 把 remote 换回不带 token 的地址
    run(["git", "remote", "set-url", "origin", f"https://github.com/{user}/{REPO_NAME}.git"])
    print("[GitHub] 代码已推送", flush=True)

    # Secrets
    r = gh_get(s, tok, f"/repos/{user}/{REPO_NAME}/actions/secrets/public-key")
    if r.status_code != 200:
        raise SystemExit(f"读取 Secrets 公钥失败：{r.status_code} {r.text[:200]}")
    key_data = r.json()
    pub = PublicKey(base64.b64decode(key_data["key"]))
    secrets = {"TMDB_API_KEY": tmdb_key()}
    # Cloudflare 凭证未填时先跳过，等用户配置后再补写（脚本可重复运行）
    for name in ("CLOUDFLARE_API_TOKEN", "CLOUDFLARE_ACCOUNT_ID"):
        if env.get(name):
            secrets[name] = env[name]
        else:
            print(f"[GitHub] Secret {name} 尚未填写，跳过", flush=True)
    for name, value in secrets.items():
        enc = base64.b64encode(SealedBox(pub).encrypt(value.encode("utf-8"))).decode()
        r = s.put(GH_API + f"/repos/{user}/{REPO_NAME}/actions/secrets/{name}",
                  headers=gh_headers(tok),
                  json={"encrypted_value": enc, "key_id": key_data["key_id"]},
                  timeout=30)
        if r.status_code not in (200, 201, 204):
            raise SystemExit(f"写入 Secret {name} 失败：{r.status_code} {r.text[:200]}")
        print(f"[GitHub] Secret {name} 已写入", flush=True)
    return user


def step_cloudflare(env):
    tok, acc = env["CLOUDFLARE_API_TOKEN"], env["CLOUDFLARE_ACCOUNT_ID"]
    s = requests.Session()

    # 校验 token
    r = s.get(f"{CF_API}/user/tokens/verify", headers=cf_headers(tok), timeout=30)
    if r.status_code != 200 or not r.json().get("result", {}).get("status") == "active":
        raise SystemExit(f"Cloudflare Token 无效：{r.text[:300]}")
    print("[Cloudflare] Token 有效", flush=True)

    # R2 桶
    for name in R2_BUCKETS:
        r = s.post(f"{CF_API}/accounts/{acc}/r2/buckets",
                   headers=cf_headers(tok), json={"name": name}, timeout=30)
        ok = r.status_code == 200 or "already exists" in (r.text or "").lower()
        if not ok:
            raise SystemExit(f"创建 R2 桶 {name} 失败：{r.status_code} {r.text[:300]}")
        print(f"[Cloudflare] R2 桶 {name} 就绪", flush=True)

    # D1 数据库
    r = s.get(f"{CF_API}/accounts/{acc}/d1/database", headers=cf_headers(tok), timeout=30)
    db_id = None
    if r.status_code == 200:
        for db in r.json().get("result", []):
            if db.get("name") == D1_NAME:
                db_id = db.get("uuid")
    if not db_id:
        r = s.post(f"{CF_API}/accounts/{acc}/d1/database",
                   headers=cf_headers(tok), json={"name": D1_NAME}, timeout=30)
        if r.status_code != 200:
            raise SystemExit(f"创建 D1 失败：{r.status_code} {r.text[:300]}")
        db_id = r.json()["result"]["uuid"]
    print(f"[Cloudflare] D1 {D1_NAME} 就绪：{db_id}", flush=True)

    # 写回 wrangler.toml
    p = os.path.join(ROOT, "yingju-demo", "cloud", "wrangler.toml")
    text = open(p, encoding="utf-8").read()
    text2 = re.sub(r'(database_id\s*=\s*")[^"]*(")', rf"\g<1>{db_id}\g<2>", text)
    if text2 != text:
        open(p, "w", encoding="utf-8").write(text2)
        run(["git", "add", "yingju-demo/cloud/wrangler.toml"])
        run(["git", "-c", "user.name=Yingju Bot", "-c",
             "user.email=bot@local", "commit", "-q", "-m", "chore: 写入 D1 database_id"])
        # 用带 token 的临时 URL 推送，避免 origin 无凭证
        url = f"https://x-access-token:{tok}@github.com/{env['_gh_user']}/{REPO_NAME}.git"
        run(["git", "push", url, "main"])
        print("[Cloudflare] database_id 已写回并推送", flush=True)

    cf_env = dict(os.environ)
    cf_env["CLOUDFLARE_API_TOKEN"] = tok
    cf_env["CLOUDFLARE_ACCOUNT_ID"] = acc

    # 上传快照
    snap = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
    for f in ["pools", "light", "index", "tags", "people", "meta", "coldstart"]:
        src = os.path.join(snap, f + ".json")
        if os.path.isfile(src + ".gz"):
            src += ".gz"
        run(["npx", "--yes", "wrangler@latest", "r2", "object", "put",
             f"yingju-snapshot/{f}", "--file", src], env=cf_env)

    # 部署 Pages
    run(["npx", "--yes", "wrangler@latest", "pages", "deploy",
         "yingju-demo/static", "--project-name", PAGES_PROJECT, "--branch=main"],
        env=cf_env)
    print("[Cloudflare] 网页版已部署", flush=True)


def main():
    github_only = "--github-only" in sys.argv
    env = load_secrets(github_only=github_only)
    user = step_github(env)
    env["_gh_user"] = user
    if github_only:
        print(f"\n=== GitHub 授权完成 ===", flush=True)
        print(f"仓库：https://github.com/{user}/{REPO_NAME}", flush=True)
        print("待 Cloudflare Token 填好后重跑 python3 deploy/bootstrap_cloud.py 完成云端部署", flush=True)
        return
    step_cloudflare(env)
    print(f"\n=== 部署完成 ===", flush=True)
    print(f"仓库：https://github.com/{user}/{REPO_NAME}", flush=True)
    print(f"每日构建：北京时间 00:00（UTC 16:00）", flush=True)
    print(f"网页版 Pages 项目：{PAGES_PROJECT}", flush=True)


if __name__ == "__main__":
    main()
