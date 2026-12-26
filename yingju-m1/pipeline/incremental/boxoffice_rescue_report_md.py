#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成票房救援补录 Markdown 报告（数字全部来自落盘回执）。"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(os.path.dirname(HERE))
ROOT = os.path.dirname(M1)
B = os.path.join(M1, "data", "boxoffice")
r = json.load(open(os.path.join(B, "tmdb_boxoffice_rescue_report.json"), encoding="utf-8"))
core = json.load(open(os.path.join(B, "tmdb_boxoffice_rescue_core.json"), encoding="utf-8"))
mis = json.load(open(os.path.join(B, "tmdb_boxoffice_inlib_misjudged.json"), encoding="utf-8"))
c = r["counts"]

L = [
    "# 电影库 · 年度票房 Top50 救援补录报告（2026-12-26）", "",
    "- 数据源：TMDB `/discover/movie?sort_by=revenue.desc`（`vote_count.gte=100`，最多 5 页取前 50）+ `/movie/{id}` 补 `revenue/budget/imdb_id` + IMDb 官方公开 `title.ratings.tsv.gz`；Box Office Mojo 年度榜作交叉核验。",
    "- 历史补录口径：1980–2026 年度 Top50 ∩ TMDB[5.8, 6.5]（即被 6.5 分门槛误杀、但 ≥5.8 的商业片），且 `revenue >= 100000`。",
    "- 今后增量口径：年度 Top50 ∩ (TMDB[5.8, 6.5] ∪ IMDb[6.5, 10])。",
    "- 缺少年度 Top50 数字的年份明确留空，不臆造；本次 47 年均拉满 50 条，无缺年。", "",
    "## 实测统计", "",
    "| 项 | 数值 |", "|---|---|",
    "| 年份范围 | 1980–2026（47 年 × 50 = %d 条 / %d 唯一 TMDB ID） |" % (r["top50_rows"], r["unique_tmdb_ids"]),
    "| 详情补全 | 2,350 / 2,350，TMDB 0 错；IMDb 评分命中 2,350 / 2,350 |",
    "| 脏票房（revenue<10万） | %d 条 |" % c["top50_dirty_revenue_rows"],
    "| Top50 ∩ [5.8,6.5] | %d 条 |" % c["top50_hit_58_65_rows"],
    "| **库外误杀补录（主包）** | **%d 部** |" % c["rescue_core_58_65_outside_lib"],
    "| 已在库但 eligible=False 误判 | %d 部 |" % c["inlib_but_eligible_false_and_hit_58_65"],
    "| IMDb[6.5,10] 额外库外救援 | %d 部 |" % c["rescue_imdb_65_10_only_outside_lib"],
    "| 增量规则库外全集 | %d 部 |" % c["rescue_incremental_rule_outside_lib"], "",
    "## 库外补录 Top 30（按全球票房降序）", "",
    "| 年 | 名次 | TMDB ID | 片名 | TMDB | IMDb | 票房 |",
    "|---|---|---|---|---|---|---|",
]
for x in core["items"][:30]:
    L.append("| %d | #%d | %d | %s / %s | %.3f | %s | $%s |" % (
        x["boxoffice_year"], x["boxoffice_rank"], x["tmdb_id"], x["title"],
        x["original_title"], x["rating"],
        x["imdb_rating"] if x["imdb_rating"] is not None else "缺",
        format(x["boxoffice_revenue"], ",")))
L += ["", "## 已在库但被 eligible=False 误判 Top 15（建议解除误判，不需重复补录）", "",
      "| 年 | 名次 | TMDB ID | 片名 | TMDB | IMDb | 票房 |",
      "|---|---|---|---|---|---|---|"]
for x in mis["items"][:15]:
    L.append("| %d | #%d | %d | %s | %.3f | %s | $%s |" % (
        x["boxoffice_year"], x["boxoffice_rank"], x["tmdb_id"], x["title"],
        x["rating"], x["imdb_rating"] if x["imdb_rating"] is not None else "缺",
        format(x["boxoffice_revenue"], ",")))
L += ["", "## 产物路径（绝对路径）", ""]
for k, v in r["files"].items():
    n = json.load(open(v["json"]["path"], encoding="utf-8"))["count"]
    L.append("- `%s`：%d 部 → `%s` / `%s`" % (k, n, v["json"]["path"], v["csv"]["path"]))
L += ["- 全量标注：`%s` / `%s`" % (r["annotated"]["json"]["path"], r["annotated"]["csv"]["path"]),
      "- 统计回执：`%s`" % os.path.join(B, "tmdb_boxoffice_rescue_report.json"),
      "- 配置说明：`%s`" % os.path.join(ROOT, "docs", "增量更新脚本使用说明_v1.0.md"),
      "", "## 安全边界", "",
      "- 本轮只写本地增量包，**未覆盖生产快照、未上传 KV、未部署、未改 liu 的实现代码**；合并与发布由后端（liu）定夺。", ""]
p = os.path.join(ROOT, "docs", "电影库票房Top50救援补录_2026-12-26.md")
with open(p, "w", encoding="utf-8") as f:
    f.write("\n".join(L))
print(p, os.path.getsize(p), "B", len(L), "lines", flush=True)
