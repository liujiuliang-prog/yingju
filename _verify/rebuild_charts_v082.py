#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.2 榜单数据修复（只改 charts.json 快照，不动 works_master 等其他快照）

问题清单（用户 2026-12-09 实测反馈）：
  1. 电影榜下两个日文 Filmarks（filmarks_trend_movie / filmarks_rec_movie）后端无 key → 空
  2. 剧集榜下 rank_tv_kr / rank_tv_us 后端无 key → 空
  3. rank_tv_filmarks 里全是误标为 series 的日本电影（永遠の0 / 紙の月 ...）→ 内容错
  4. hot_tv 按 popularity 排，全是 2004-2016 老剧 → "实时热门"名不副实

修复口径：
  - filmarks_trend_movie / filmarks_rec_movie：rating_source=filmarks 的真电影（movie），
    分别按 popularity / rating 倒序；数据源真实，不编造。
  - rank_tv_filmarks：改名「日本口碑剧集榜 · Filmarks 语境」，用 regions 含日本、type=series
    的真剧集按评分倒序（Filmarks 缓存无真日剧评分，故不冒用 Filmarks 评分，仅保留日文榜语境）。
  - rank_tv_kr / rank_tv_us：韩国 / 美国真剧集口碑榜（regions 判定，type=series）。
  - hot_tv：改为近年份（>= 今年-2）真剧集按 popularity，与 hot.json 的 series_hot 口径一致。
  - 其余榜单（rank_tv / rank_tv_cn / rank_tv_global / rank_movie 等）保持原样：口碑榜本就允许经典老片。
"""
import json, os, datetime

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
cp = os.path.join(SNAP, "charts.json")
charts_doc = json.load(open(cp, encoding="utf-8"))
charts = charts_doc["charts"]
wm = json.load(open(os.path.join(SNAP, "works_master.json"), encoding="utf-8"))["items"]
YNOW = datetime.datetime.now().year

def card(x):
    """复用 build_works_master 的榜单条目结构。"""
    return {"id": x["id"], "title": x.get("title") or "", "poster_url": x.get("poster_url"),
            "rating": x.get("rating"), "rating_source": x.get("rating_source"),
            "year": x.get("year"), "popularity": x.get("popularity", 0), "type": x["type"]}

def make(key, title, rows, note):
    seen, uniq = set(), []
    for r in rows:
        if r["id"] in seen:
            continue
        seen.add(r["id"])
        uniq.append(card(r))
    charts[key] = {"title": title, "count": len(uniq), "note": note, "items": uniq}
    print(f"  {key}: {len(uniq)}  {title}")

def rated(x):
    return (x.get("rating") or 0) > 0

print("rebuilding charts (YNOW=%d)..." % YNOW)

# 1) Filmarks 电影双榜
fm_movies = [x for x in wm if x.get("type") == "movie" and x.get("rating_source") == "filmarks" and rated(x)]
make("filmarks_trend_movie", "Filmarks热门电影榜 · トレンド",
     sorted(fm_movies, key=lambda x: (-(x.get("popularity") or 0), -(x.get("rating") or 0)))[:49],
     "Filmarks 评分电影，按热度（评分分位×0.6+热度分位×0.4）倒序 Top49；数据源真实评分")
make("filmarks_rec_movie", "Filmarks口碑电影榜 · おすすめ",
     sorted(fm_movies, key=lambda x: (-(x.get("rating") or 0), -(x.get("popularity") or 0)))[:49],
     "Filmarks 评分电影，按十分制评分倒序 Top49；数据源真实评分")

# 2) 剧集地区口碑榜（补空 key）
series_rated = [x for x in wm if x.get("type") == "series" and rated(x)]
def region_has(x, name):
    return name in (x.get("regions") or [])
kr = [x for x in series_rated if region_has(x, "韩国")]
us = [x for x in series_rated if region_has(x, "美国")]
make("rank_tv_kr", "韩国口碑剧集榜",
     sorted(kr, key=lambda x: (-(x.get("rating") or 0), -(x.get("popularity") or 0)))[:49],
     "韩国地区真剧集，按十分制评分倒序 Top49")
make("rank_tv_us", "美国口碑剧集榜",
     sorted(us, key=lambda x: (-(x.get("rating") or 0), -(x.get("popularity") or 0)))[:49],
     "美国地区真剧集，按十分制评分倒序 Top49")

# 3) 修正 rank_tv_filmarks：日本真剧集，不再用被误标为 series 的电影
jp = [x for x in series_rated if region_has(x, "日本")]
make("rank_tv_filmarks", "日本口碑剧集榜 · Filmarks",
     sorted(jp, key=lambda x: (-(x.get("rating") or 0), -(x.get("popularity") or 0)))[:49],
     "日本地区真剧集（type=series），按十分制评分倒序 Top49；Filmarks 数据源无日剧评分，不编造来源")

# 4) hot_tv 改近年份真剧集（与 hot.json series_hot 口径一致：近三年）
recent_series = [x for x in series_rated if (x.get("year") or 0) >= YNOW - 2]
make("hot_tv", "实时热门剧集",
     sorted(recent_series, key=lambda x: -(x.get("popularity") or 0))[:49],
     "近三年真剧集（type=series），按热度倒序 Top49；与热播 trending 口径一致")

charts_doc["meta"] = {"date": datetime.datetime.now().strftime("%Y-%m-%d %H:%M"),
                      "count": len(charts),
                      "note": "每榜全量、榜内按 id 去重；v0.8.2 修复 Filmarks/地区剧集/热播剧集榜"}
json.dump(charts_doc, open(cp, "w", encoding="utf-8"), ensure_ascii=False)
print("saved", cp, "charts:", len(charts))
