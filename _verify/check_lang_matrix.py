#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""验证语言矩阵：14 桶覆盖、多标签、无外语误入粤语、query/count 同源。"""
import json
import os
import collections

BASE = r"C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju"
SNAP = os.path.join(BASE, "yingju-demo", "cloud", "snapshot")
MATRIX = ["hans", "hant", "yue", "ja", "ko", "hi", "th",
          "en", "es", "fr", "de", "it", "ru", "other"]


def matrix_match(wanted, tags):
    want = {str(x).lower() for x in (wanted or [])}
    if not want:
        return True
    return bool(want & {str(x).lower() for x in (tags or [])})


def check(name, items, idkey):
    print(f"\n=== {name} ({len(items)} 部) ===")
    no_tag = sum(1 for m in items if not m.get("lang_tags"))
    print("无 lang_tags:", no_tag)
    cnt = collections.Counter(t for m in items for t in (m.get("lang_tags") or []))
    for k in MATRIX:
        print(f"  {k:6} {cnt[k]:6}")
    # 多标签
    multi = collections.Counter(len(m.get("lang_tags") or []) for m in items)
    print("标签数分布:", dict(sorted(multi.items())))
    # 抽查指定片
    return cnt


light = json.load(open(os.path.join(SNAP, "light.json"), encoding="utf-8"))["items"]
tv = json.load(open(os.path.join(SNAP, "works_tv.json"), encoding="utf-8"))["items"]
mc = check("电影", light, "tmdb_id")
tc = check("剧集/综艺", tv, "id")

# 错标复查：粤语桶不应出现英语原声大片
print("\n=== 粤语桶抽查（不应有英/日/韩原声）===")
bad = []
for m in light:
    if "yue" in (m.get("lang_tags") or []):
        langs = set(m.get("langs") or [])
        if langs & {"en", "ja", "ko", "fr", "de", "es", "it", "ru", "hi", "th"}:
            bad.append((m["tmdb_id"], m["title_cn"], m.get("langs"), m.get("countries"), m.get("lang_tags")))
print("粤语桶内非华语原声:", len(bad), bad[:5])

# 指定片复查
print("\n=== 指定片 lang_tags ===")
mp = {m["tmdb_id"]: m for m in light}
for tid, name in [(78, "银翼杀手(en,不应粤语)"), (129, "千与千寻(ja)"),
                  (27205, "星际穿越(en)"), (843, "花样年华(HK/粤语)"),
                  (146, "卧虎藏龙(HK/TW,繁中+粤语)")]:
    m = mp.get(tid)
    print(f"  {tid} {name}: {m.get('lang_tags') if m else '不在库'} {m.get('countries') if m else ''}")

# query/count 同源：同一 match 函数过滤总数
print("\n=== query/count 同源计数（电影 + 剧集）===")
for f in (["hans"], ["hant"], ["yue"], ["ja"], ["en"], ["fr"], ["other"],
          ["hans", "hant"], ["ja", "ko"], ["en", "fr"]):
    a = sum(1 for m in light if matrix_match(f, m.get("lang_tags")))
    b = sum(1 for m in tv if matrix_match(f, m.get("lang_tags")))
    print(f"  {f}: 电影 {a}, 剧集 {b}")
print("\nDONE")
