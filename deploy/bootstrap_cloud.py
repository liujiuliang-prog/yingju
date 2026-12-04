#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 账号授权后的一键云端部署（Cloudflare KV 版，无需 R2/绑卡）

1. 校验 Token，读取 GitHub 用户名 / Cloudflare Account ID
2. 创建或复用 GitHub 私有仓库并 push
3. 写入 GitHub Secrets（TMDB_API_KEY / CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID）
4. 创建 KV 命名空间 yingju-snapshot-kv，用 REST API 上传快照
5. 创建 D1 数据库 yingju-users 并初始化用户表
6. 部署 FastAPI Worker（KV + D1），生成前端 API 地址配置
7. 部署 Pages 网页版

敏感信息只从本地 deploy/secrets.local.env 读取，日志中一律脱敏。
用法：python3 deploy/bootstrap_cloud.py [--github-only]
"""
import base64
import json
import os
import re
import subprocess
import sys

import requests
from nacl.public import PublicKey, SealedBox

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
SECRET_FILE = os.path.join(HERE, "secrets.local.env")
GH_API = "https://api.github.com"
CF_API = "https://api.cloudflare.com/client/v4"

REPO_NAME = "yingju"
KV_NAMESPACE = "yingju-snapshot-kv"
D1_NAME = "yingju-users"
WORKER_NAME = "yingju-api"
PAGES_PROJECT = "yingju-web"
ZONE_NAME = "truegrid.cc.cd"
CUSTOM_WEB_HOST = "truegrid.cc.cd"
CUSTOM_WWW_HOST = "www.truegrid.cc.cd"
CUSTOM_API_HOST = "api.truegrid.cc.cd"
SNAPSHOT_KEYS = ["catalog", "light", "index", "tags", "people", "pools", "meta", "coldstart"]

SECRETS_TO_REDACT = []


def _redact(text):
    for v in SECRETS_TO_REDACT:
        if v:
            text = text.replace(v, "***REDACTED***")
    return text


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
    for k in ("GITHUB_TOKEN", "CLOUDFLARE_API_TOKEN", "CLOUDFLARE_ACCOUNT_ID"):
        if env.get(k):
            SECRETS_TO_REDACT.append(env[k])
    return env


def tmdb_key():
    p = os.path.join(ROOT, "yingju-m1", "config.env")
    for line in open(p, encoding="utf-8"):
        if line.strip().startswith("TMDB_API_KEY="):
            return line.strip().split("=", 1)[1].strip()
    raise SystemExit("本地 yingju-m1/config.env 缺少 TMDB_API_KEY")


def run(cmd, cwd=None, check=True, env=None):
    print("$ " + _redact(" ".join(cmd)), flush=True)
    r = subprocess.run(cmd, cwd=cwd or ROOT, text=True, env=env,
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    if r.stdout.strip():
        print(_redact(r.stdout.rstrip()), flush=True)
    if check and r.returncode != 0:
        raise SystemExit(f"命令失败（{r.returncode}）：{_redact(' '.join(cmd))}")
    return r.returncode


def gh_headers(token):
    return {"Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28"}


def cf_headers(token):
    return {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}


def gh_get(session, token, path):
    return session.get(GH_API + path, headers=gh_headers(token), timeout=30)


def commit_and_push(user, token, message):
    r = subprocess.run(["git", "diff", "--cached", "--quiet"], cwd=ROOT)
    if r.returncode == 0:
        return
    run(["git", "-c", "user.name=Yingju Bot", "-c", "user.email=bot@local",
         "commit", "-q", "-m", message])
    url = f"https://x-access-token:{token}@github.com/{user}/{REPO_NAME}.git"
    run(["git", "push", url, "main"])
    run(["git", "remote", "set-url", "origin", f"https://github.com/{user}/{REPO_NAME}.git"])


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

    run(["git", "branch", "-M", "main"])
    url = f"https://x-access-token:{tok}@github.com/{user}/{REPO_NAME}.git"
    run(["git", "remote", "remove", "origin"], check=False)
    run(["git", "remote", "add", "origin", url])
    run(["git", "add", "-A"])
    commit_and_push(user, tok, "chore: 部署脚本调整")

    r = gh_get(s, tok, f"/repos/{user}/{REPO_NAME}/actions/secrets/public-key")
    if r.status_code != 200:
        raise SystemExit(f"读取 Secrets 公钥失败：{r.status_code} {r.text[:200]}")
    key_data = r.json()
    pub = PublicKey(base64.b64decode(key_data["key"]))
    secrets = {"TMDB_API_KEY": tmdb_key()}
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


def ensure_kv(s, tok, acc):
    r = s.get(f"{CF_API}/accounts/{acc}/storage/kv/namespaces",
              headers=cf_headers(tok), timeout=30)
    if r.status_code != 200:
        raise SystemExit(f"列出 KV 命名空间失败：{r.status_code} {r.text[:300]}")
    for ns in r.json().get("result", []):
        if ns.get("title") == KV_NAMESPACE:
            print(f"[Cloudflare] KV 命名空间 {KV_NAMESPACE} 已存在", flush=True)
            return ns["id"]
    r = s.post(f"{CF_API}/accounts/{acc}/storage/kv/namespaces",
               headers=cf_headers(tok), json={"title": KV_NAMESPACE}, timeout=30)
    if r.status_code != 200:
        raise SystemExit(f"创建 KV 失败：{r.status_code} {r.text[:300]}")
    ns_id = r.json()["result"]["id"]
    print(f"[Cloudflare] KV 命名空间 {KV_NAMESPACE} 已创建：{ns_id}", flush=True)
    return ns_id


def ensure_d1(s, tok, acc):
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

    schema = open(os.path.join(ROOT, "yingju-demo", "cloud", "schema_user.sql"),
                  encoding="utf-8").read()
    r = s.post(f"{CF_API}/accounts/{acc}/d1/database/{db_id}/query",
               headers=cf_headers(tok), json={"sql": schema}, timeout=60)
    if r.status_code != 200 or not r.json().get("success"):
        raise SystemExit(f"初始化 D1 用户表失败：{r.status_code} {r.text[:300]}")
    print("[Cloudflare] D1 用户表已初始化", flush=True)
    return db_id


def upload_kv(s, tok, acc, ns_id):
    snap = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
    for key in SNAPSHOT_KEYS:
        p = os.path.join(snap, key + ".json")
        if not os.path.isfile(p):
            raise SystemExit(f"缺少快照文件：{p}")
        size = os.path.getsize(p)
        if size > 25 * 1024 * 1024:
            raise SystemExit(f"快照 {key} 超过 KV 单值 25MiB 上限：{size}")
        url = f"{CF_API}/accounts/{acc}/storage/kv/namespaces/{ns_id}/values/{key}"
        with open(p, "rb") as f:
            r = s.put(url, headers={"Authorization": f"Bearer {tok}",
                                    "Content-Type": "application/octet-stream"},
                      data=f.read(), timeout=180)
        if r.status_code != 200 or not r.json().get("success"):
            raise SystemExit(f"上传 KV {key} 失败：{r.status_code} {r.text[:300]}")
        print(f"[Cloudflare] KV {key} 已上传（{size / 1048576:.2f}MB）", flush=True)


def api_put_file(user, tok, path, message):
    """用 GitHub Contents API 写单文件，避免带 Token 的 git push 命令。"""
    url = f"{GH_API}/repos/{user}/{REPO_NAME}/contents/{path}"
    s = requests.Session()
    r = s.get(url, headers=gh_headers(tok), timeout=30)
    payload = {"message": message,
               "content": base64.b64encode(open(os.path.join(ROOT, path), "rb").read()).decode()}
    if r.status_code == 200:
        payload["sha"] = r.json()["sha"]
    r2 = s.put(url, headers=gh_headers(tok), json=payload, timeout=60)
    if r2.status_code not in (200, 201):
        raise SystemExit(f"同步远端文件 {path} 失败：{r2.status_code} {r2.text[:200]}")
    print(f"[GitHub] 远端文件 {path} 已同步", flush=True)


def write_bindings(user, tok, db_id, kv_id):
    p = os.path.join(ROOT, "yingju-demo", "cloud", "wrangler.toml")
    text = open(p, encoding="utf-8").read()
    text2 = re.sub(r'(database_id\s*=\s*")[^"]*(")', rf"\g<1>{db_id}\g<2>", text)
    text2 = re.sub(r'(\nid\s*=\s*")[^"]*(")', rf"\g<1>{kv_id}\g<2>", text2, count=1)
    if text2 != text:
        open(p, "w", encoding="utf-8").write(text2)
    api_put_file(user, tok, "yingju-demo/cloud/wrangler.toml", "chore: 写入 D1 与 KV 资源 ID")
    print("[Cloudflare] 资源 ID 已写回", flush=True)


def worker_subdomain(s, tok, acc):
    url = f"{CF_API}/accounts/{acc}/workers/subdomain"
    r = s.get(url, headers=cf_headers(tok), timeout=30)
    if r.status_code == 200:
        try:
            return r.json()["result"]["subdomain"]
        except Exception:
            pass
    candidates = ["yingju-liujiuliang", "yingju-demo-" + acc[:6], "yingju-" + acc[:8]]
    for cand in candidates:
        r = s.put(url, headers=cf_headers(tok), json={"subdomain": cand}, timeout=30)
        if r.status_code == 200 and r.json().get("success"):
            sub = r.json()["result"]["subdomain"]
            print(f"[Cloudflare] workers.dev 子域已创建：{sub}", flush=True)
            return sub
    return None


def ensure_custom_domains(s, tok, acc):
    """绑定自有域名：Pages 根域 + Worker API 子域。返回前端访问地址。"""
    try:
        z = s.get(f"{CF_API}/zones", headers=cf_headers(tok),
                  params={"name": ZONE_NAME}, timeout=30).json().get("result") or []
        if not z or z[0].get("status") != "active":
            print(f"[Cloudflare] 域名 {ZONE_NAME} 未激活，跳过自定义域绑定", flush=True)
            return None
        zid = z[0]["id"]
    except Exception as e:
        print(f"[Cloudflare] 查询域名失败：{e}", flush=True)
        return None

    for host in (CUSTOM_WEB_HOST, CUSTOM_WWW_HOST):
        r = s.post(f"{CF_API}/accounts/{acc}/pages/projects/{PAGES_PROJECT}/domains",
                   headers=cf_headers(tok), json={"name": host}, timeout=60)
        if r.status_code in (200, 201):
            print(f"[Cloudflare] Pages 域名已登记：{host}", flush=True)
        else:
            print(f"[Cloudflare] Pages 域名登记失败：{host} {r.status_code} {r.text[:160]}", flush=True)

    r = s.put(f"{CF_API}/accounts/{acc}/workers/domains", headers=cf_headers(tok),
              json={"hostname": CUSTOM_API_HOST, "service": WORKER_NAME,
                    "environment": "production", "zone_id": zid}, timeout=60)
    if r.status_code in (200, 201):
        print(f"[Cloudflare] Worker API 域名已登记：{CUSTOM_API_HOST}", flush=True)
    else:
        print(f"[Cloudflare] Worker API 域名登记失败：{r.status_code} {r.text[:160]}", flush=True)
    return f"https://{CUSTOM_WEB_HOST}/"


def write_api_config(user, tok, subdomain, custom_base=None):
    base = custom_base or (
        f"https://{WORKER_NAME}.{subdomain}.workers.dev" if subdomain else None)
    if not base:
        print("[Cloudflare] 未取得 API 地址，前端配置留空", flush=True)
        return None
    p = os.path.join(ROOT, "yingju-demo", "static", "config.js")
    open(p, "w", encoding="utf-8").write(
        "// 部署脚本自动生成，指向云端 API Worker\n"
        f"window.YJ_API_BASE = {json.dumps(base.rstrip('/'))};\n")
    api_put_file(user, tok, "yingju-demo/static/config.js", "chore: 写入云端 API 地址")
    print(f"[Cloudflare] 前端 API 地址：{base}", flush=True)
    return base


def wrangler_cmd():
    try:
        if subprocess.run(["wrangler", "--version"], stdout=subprocess.DEVNULL,
                          stderr=subprocess.DEVNULL).returncode == 0:
            return ["wrangler"]
    except FileNotFoundError:
        pass
    return ["npx", "--yes", "wrangler@latest"]


def step_cloudflare(env, user):
    tok, acc = env["CLOUDFLARE_API_TOKEN"], env["CLOUDFLARE_ACCOUNT_ID"]
    s = requests.Session()

    r = s.get(f"{CF_API}/user/tokens/verify", headers=cf_headers(tok), timeout=30)
    if r.status_code != 200 or r.json().get("result", {}).get("status") != "active":
        raise SystemExit(f"Cloudflare Token 无效：{r.text[:300]}")
    print("[Cloudflare] Token 有效", flush=True)

    kv_id = ensure_kv(s, tok, acc)
    db_id = ensure_d1(s, tok, acc)
    upload_kv(s, tok, acc, kv_id)
    write_bindings(user, tok, db_id, kv_id)

    cf_env = dict(os.environ)
    cf_env["CLOUDFLARE_API_TOKEN"] = tok
    cf_env["CLOUDFLARE_ACCOUNT_ID"] = acc
    w = wrangler_cmd()
    run(w + ["deploy"], cwd=os.path.join(ROOT, "yingju-demo", "cloud"), env=cf_env)
    print("[Cloudflare] Worker 已部署", flush=True)

    custom_base = ensure_custom_domains(s, tok, acc)
    base = write_api_config(user, tok, worker_subdomain(s, tok, acc),
                            custom_base=f"https://{CUSTOM_API_HOST}" if custom_base else None)
    # 项目已存在时 create 会报错，忽略即可
    run(w + ["pages", "project", "create", PAGES_PROJECT,
             "--production-branch=main"], env=cf_env, check=False)
    run(w + ["pages", "deploy", "yingju-demo/static",
             "--project-name", PAGES_PROJECT, "--branch=main"], env=cf_env)
    print("[Cloudflare] Pages 已部署", flush=True)
    return base


def main():
    github_only = "--github-only" in sys.argv
    env = load_secrets(github_only=github_only)
    user = step_github(env)
    if github_only:
        print("\n=== GitHub 授权完成 ===", flush=True)
        print(f"仓库：https://github.com/{user}/{REPO_NAME}", flush=True)
        print("待 Cloudflare Token 填好后重跑完整脚本", flush=True)
        return
    base = step_cloudflare(env, user)
    print("\n=== 部署完成 ===", flush=True)
    print(f"仓库：https://github.com/{user}/{REPO_NAME}", flush=True)
    print(f"API：{base or '见 wrangler 部署输出'}", flush=True)
    print(f"每日构建：北京时间 00:00（UTC 16:00）", flush=True)
    print(f"网页版 Pages 项目：{PAGES_PROJECT}", flush=True)


if __name__ == "__main__":
    main()
