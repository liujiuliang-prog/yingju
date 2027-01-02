#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 cloud/snapshot/*.json 上传到 Cloudflare KV（供 GitHub Actions 调用）。

需要环境变量：
  CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID
KV namespace ID 从 yingju-demo/cloud/wrangler.toml 读取。
"""
import argparse
import os
import re
import sys

import requests

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
API = "https://api.cloudflare.com/client/v4"
KEYS = ["catalog", "light", "index", "tags", "tag_strength", "people", "pools", "meta", "coldstart", "cold_ids", "works_tv", "works_variety", "hot", "hot_search", "works_master", "works_detail", "charts", "taste_light", "taste_people", "rec_graph", "tv_rec_graph", "work_alias", "seed_talents", "watch_options"]
LANGS = ["en", "ja", "ko", "hant"]
for _l in LANGS:
    KEYS += [f"catalog_{_l}", f"light_{_l}", f"coldstart_{_l}"]
# 详情分桶表：zh + 4 语言 × 24 桶，Worker 详情接口只读一个桶
for _l in ["zh"] + LANGS:
    KEYS += [f"dbucket_{_l}_{_i}" for _i in range(24)]
# B 站人气影评预生成数据（由 build-bili.yml 产出）
KEYS += ["bili_video_v2"]
# 题材 / 体验标签多语言字典（由 build_i18n_tags.py 产出）
KEYS += ["i18n_tags"]
# v1.3 性能修复：预计算通用漏斗序列快照（由 build_recseq_v13.py 产出）
for _l in ["zh", "en", "ja", "ko", "hant"]:
    KEYS += [f"recseq_{_l}"]
# 区域趋势库 trend_{region}（Issue #8 liu 8245238124 / 8246787338）
# catalog_precompute 是 precompute/catalog.json 的 CI 日更白名单（与旧版 catalog 键区分）
TREND_REGIONS = ["cn", "hk", "tw", "jp", "kr", "us", "eu", "latam", "sea", "in", "other"]
TREND_KEYS = [f"trend_{r}" for r in TREND_REGIONS]
KEYS += TREND_KEYS
KEYS += ["catalog_precompute"]
# 2.62-14：电影 tmdb_id → 中文题材（跨媒介桥接软信号，由 build_movie_genres.py 产出）
KEYS += ["movie_genres"]
KEYS += ["works_tv_opt"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="", help="只上传指定 key（逗号分隔），用于单快照快速更新")
    only = {k.strip() for k in ap.parse_args().only.split(",") if k.strip()}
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
        if only and key not in only:
            continue
        p = os.path.join(snap, key + ".json")
        # build_trend_region.py 的产出目录是 yingju-m1/data/precompute/tables/，
        # 不在 snapshot/；2026-12-31 修正路径映射，避免 11 个 trend_* 被静默跳过。
        if key in TREND_KEYS:
            p = os.path.join(ROOT, "yingju-m1", "data", "precompute", "tables", key + ".json")
        if key == "catalog_precompute":
            p = os.path.join(ROOT, "yingju-m1", "data", "precompute", "catalog.json")
        if key == "works_tv_opt":
            p = os.path.join(ROOT, "yingju-m1", "data", "precompute", "works_tv_opt.json")
        if key == "bili_video_v2":
            p = os.path.join(ROOT, "yingju-m1", "data", "bili_video.json")
            if not os.path.isfile(p):
                print("[KV] 跳过缺失的 B 站视频数据：bili_video_v2", flush=True)
                continue
        if not os.path.isfile(p):
            # 由独立流水线/周更任务产出的快照（works_tv / hot / works_detail / tv_rec_graph /
            # work_alias / taste_light 等）在每日电影链路里可能不存在：跳过并保留 KV 旧值，
            # 避免单个缺失快照阻断整条每日上传与部署链路。
            print(f"[KV] 跳过缺失的快照（保留 KV 旧值）：{key}", flush=True)
            continue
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

    # 实时搜索用的 TMDB key：只写入 KV，不下发前端
    cfg = os.path.join(ROOT, "yingju-m1", "config.env")
    tmdb_key = ""
    if os.path.isfile(cfg) and (not only or "tmdb_key" in only):
        for line in open(cfg, encoding="utf-8"):
            if line.strip().startswith("TMDB_API_KEY="):
                tmdb_key = line.strip().split("=", 1)[1].strip().strip('"').strip("'")
                break
    if tmdb_key:
        import json
        url = f"{API}/accounts/{acc}/storage/kv/namespaces/{ns}/values/tmdb_key"
        r = s.put(url, headers={"Authorization": f"Bearer {tok}",
                                "Content-Type": "application/octet-stream"},
                  data=json.dumps(tmdb_key).encode(), timeout=30)
        if r.status_code == 200 and r.json().get("success"):
            print("[KV] tmdb_key 已上传（实时搜索）", flush=True)
        else:
            print(f"[KV] tmdb_key 上传失败：{r.status_code} {r.text[:200]}", flush=True)


if __name__ == "__main__":
    sys.exit(main())
