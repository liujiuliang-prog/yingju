# -*- coding: utf-8 -*-
"""B4 hot_search.json 本地验收（对照 Issue #8 liu 8055297252 第 5 节判定标准）。"""
import json
import os
from collections import Counter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
P = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "hot_search.json")
OUT = os.path.join(ROOT, "_verify", "hot_search_validate_report.json")

d = json.load(open(P, encoding="utf-8"))
data = d.get("data") or {}
issues = []
totals = Counter()
sources = Counter()
region_lang_samples = {}

for key, cell in data.items():
    r, l, g = key.split("|")
    items = cell.get("items") or []
    totals[len(items)] += 1
    if cell.get("total") != len(items):
        issues.append(f"{key}: total != len(items)")
    for i, it in enumerate(items, 1):
        if it.get("rank") != i:
            issues.append(f"{key}: rank mismatch at {i}")
        if not (it.get("title_orig") or "").strip():
            issues.append(f"{key}: empty title_orig at {i}")
        if not (it.get("title") or "").strip():
            issues.append(f"{key}: empty title at {i}")
        if it.get("keyword") != it.get("title"):
            issues.append(f"{key}: keyword != title at {i}")
        tid = it.get("tmdb_id") or 0
        wid = it.get("id") or 0
        if g == "movie" and wid != tid:
            issues.append(f"{key}: movie id should be positive tmdb_id")
        if g != "movie" and wid != -tid:
            issues.append(f"{key}: {g} id should be negative")
        if it.get("work_type") != g:
            issues.append(f"{key}: work_type mismatch")
        sources[(it.get("source") or "").split("+")[0]] += 1
        if "+relaxed" in (it.get("source") or ""):
            sources["relaxed"] += 1

# 语言与区域解耦抽验：同区域不同语言标题应不同；同一格 id 集合在跨语言时应高度重合
for key in ("cn|zh|movie", "cn|en|movie", "cn|ja|movie", "jp|en|movie", "tw|zh-Hant|movie", "in|zh|movie"):
    c = data.get(key)
    region_lang_samples[key] = {
        "total": (c or {}).get("total", 0),
        "titles": [x["title"] for x in (c or {}).get("items", [])[:3]],
        "countries": [x.get("country_names") for x in (c or {}).get("items", [])[:3]],
    }

# 验收 5 条 curl 对应的格子是否齐备
checks = ["zh|cn", "en|jp", "zh-Hant|tw", "zh|in"]
probe = {f"{l}|{r}": {g: (data.get(f"{r}|{l}|{g}") or {}).get("total", 0)
                       for g in d["groups"]} for l, r in (x.split("|") for x in checks)}

report = {
    "file": P,
    "size_mib": round(os.path.getsize(P) / 1048576, 3),
    "under_25mib": os.path.getsize(P) < 25 * 1024 * 1024,
    "date": d.get("date"), "ready": d.get("ready"), "version": d.get("version"),
    "regions": len(d.get("regions") or []), "langs": len(d.get("langs") or []),
    "groups": d.get("groups"),
    "expected_cells": len(d["regions"]) * len(d["langs"]) * len(d["groups"]),
    "actual_cells": len(data),
    "items_per_cell_distribution": dict(totals),
    "source_distribution": dict(sources),
    "probe_5_curl_cells": probe,
    "region_lang_samples": region_lang_samples,
    "issues": issues[:30],
    "issue_count": len(issues),
    "pass": (not issues and len(data) == len(d["regions"]) * len(d["langs"]) * len(d["groups"])
             and os.path.getsize(P) < 25 * 1024 * 1024),
}
with open(OUT, "w", encoding="utf-8") as fh:
    json.dump(report, fh, ensure_ascii=False, indent=2)
print("PASS:", report["pass"], "| cells:", report["actual_cells"], "/", report["expected_cells"],
      "| size:", report["size_mib"], "MiB | issues:", report["issue_count"])
print("items_per_cell:", report["items_per_cell_distribution"], "| sources:", report["source_distribution"])
print("probe:", json.dumps(probe, ensure_ascii=False))
print("report:", OUT)
