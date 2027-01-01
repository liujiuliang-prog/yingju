# -*- coding: utf-8 -*-
"""2.62-1 重开 + B6 热播合并批次本地自测（无 TMDB key，纯逻辑 + 生产快照）。"""
import json
import os
import sys
from datetime import date, timedelta

ROOT = r"C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/_wt_262"
sys.path.insert(0, os.path.join(ROOT, "yingju-m1", "pipeline"))
sys.path.insert(0, os.path.join(ROOT, "yingju-m1", "pipeline", "incremental"))
import build_hot as BH
import build_charts_v086 as BC
import build_trend_region as TR

SNAP2 = r"C:/Users/wo92/AppData/Local/Temp/kvsnap2"
hot_path = os.path.join(SNAP2, "hot.json")
charts_path = os.path.join(SNAP2, "charts.json")
OK = FAIL = 0


def check(name, cond, detail=""):
    global OK, FAIL
    if cond:
        OK += 1
        print("  PASS", name, detail)
    else:
        FAIL += 1
        print("  FAIL", name, detail)


print("== 1. apply_freshness 新片权重 ==")
hot = json.load(open(hot_path, encoding="utf-8"))
rows = [dict(r) for r in hot["groups"]["movie_hot"]]
# 构造 10 部近 30 天新片，追加到池尾，验证能被提到前 20 的 6~8 席
today = date.today()
for i in range(10):
    d = (today - timedelta(days=i * 2)).isoformat()
    rows.append({"tmdb_id": 900000 + i, "title": "NEW%d" % i, "release_date": d,
                 "trend_source": "discover_zh", "score": 8.0, "rank": len(rows) + 1})
before20 = [r["tmdb_id"] for r in rows[:20]]
out = BH.apply_freshness(rows, today=today)
after20 = out[:20]
recent_n = sum(1 for r in after20 if str(r.get("release_date") or "")[:10] >=
               (today - timedelta(days=30)).isoformat())
check("前20新片席数 6~8", 6 <= recent_n <= 8, "recent=%d" % recent_n)
check("原前20项不删除", len({r["tmdb_id"] for r in out}) == len({r["tmdb_id"] for r in rows}),
      "in=%d out=%d" % (len(rows), len(out)))
check("rank 连续", [r["rank"] for r in out] == list(range(1, len(out) + 1)))
check("新片分散非扎堆", len({i for i, r in enumerate(after20) if r["tmdb_id"] >= 900000}) >= 5)
# 真实池（无新增模拟）不硬凑
out2 = BH.apply_freshness([dict(r) for r in hot["groups"]["movie_hot"]], today=today)
real_recent = sum(1 for r in out2[:20] if str(r.get("release_date") or "")[:10] >=
                  (today - timedelta(days=30)).isoformat())
check("真实池不足时不硬凑", real_recent <= 8, "real_recent=%d" % real_recent)

print("== 2. B6 实时热门三榜重建 ==")
doc = json.load(open(charts_path, encoding="utf-8"))
charts = doc["charts"]
works = [{"id": "m%d" % r["tmdb_id"], "tmdb_id": r["tmdb_id"], "type": "movie",
          "title": r["title"], "poster_url": r["poster"], "rating": r["score"],
          "rating_source": r["source"], "year": r["year"]}
         for r in hot["groups"]["movie_hot"]]
BC.rebuild_hot_charts(charts, works, hot_path)
for key, gk, vtype, ymin in (("hot_movie", "movie_hot", "movie", BH.HOT_YEAR_MIN),
                             ("hot_tv", "series_hot", "series", BH.HOT_YEAR_MIN),
                             ("hot_variety", "variety_hot", "variety", BH.VARIETY_YEAR_MIN)):
    c = charts[key]
    items = c["items"]
    check(key + " note 不含 popularity 倒序", "popularity" not in c["note"], c["note"])
    check(key + " 条数<=49", 0 < len(items) <= 49, "count=%d" % len(items))
    check(key + " 首条过年份闸", (items[0].get("year") or 0) >= ymin,
          "first=%s %s" % (items[0].get("title"), items[0].get("year")))
    check(key + " type 正确", all(x["type"] == vtype for x in items))
    check(key + " 与 hot.json 同源同序",
          [x["id"] for x in items[:10]] == ["%s%d" % (vtype[0], r["tmdb_id"])
                                           for r in hot["groups"][gk][:10]
                                           if (r.get("year") or 0) >= ymin][:10])
check("week_movie note 对齐", "评分倒序" in charts["week_movie"]["note"])
check("week_movie 评分同序", all(
    (charts["week_movie"]["items"][i].get("rating") or 0) >=
    (charts["week_movie"]["items"][i + 1].get("rating") or 0)
    for i in range(len(charts["week_movie"]["items"]) - 1)))

print("== 3. cn 区域限定新片补充 ==")
old_fetch = TR.HS.fetch_cached


def fake_fetch(path, params, pages=1):
    if params.get("with_origin_country") == "CN":
        return [
            {"id": 800001, "title": "新片A", "original_title": "New A", "original_language": "en",
             "release_date": (today - timedelta(days=5)).isoformat(), "vote_average": 7.5,
             "vote_count": 200, "genre_ids": [18], "poster_path": "/a.jpg", "overview": "x"},
            {"id": 800002, "title": "新片B", "original_title": "New B", "original_language": "zh",
             "release_date": (today - timedelta(days=8)).isoformat(), "vote_average": 7.2,
             "vote_count": 200, "genre_ids": [18], "poster_path": "/b.jpg", "overview": "y"},
            {"id": 800003, "title": "未来片", "original_title": "Future", "original_language": "zh",
             "release_date": (today + timedelta(days=3)).isoformat(), "vote_average": 8.0,
             "vote_count": 200, "genre_ids": [18], "poster_path": "/c.jpg", "overview": "z"},
            {"id": 800004, "title": "动画", "original_title": "Anime", "original_language": "zh",
             "release_date": (today - timedelta(days=2)).isoformat(), "vote_average": 8.0,
             "vote_count": 200, "genre_ids": [16], "poster_path": "/d.jpg", "overview": "w"},
        ]
    return []


TR.HS.fetch_cached = fake_fetch
got = TR.recent_new_rows("cn", "zh", "movie", today)
check("中文新片优先", [r["tmdb_id"] for r in got[:2]] == [800002, 800001], [r["tmdb_id"] for r in got])
check("剔除未来片与动画", all(r["tmdb_id"] not in (800003, 800004) for r in got))
check("非 cn 不补充", TR.recent_new_rows("us", "en", "movie", today) == [])
it = TR.make_item(got[0], "movie", {}, ({}, {}), "hot", "2027-01-01T00:00:00+08:00",
                  "2027-01-01", 1, allow_recent=True)
check("region_recent 豁免 catalog 白名单", it is not None and it["tmdb_id"] == 800002,
      (it or {}).get("title"))
check("普通条目仍受 catalog 白名单", TR.make_item(got[0], "movie", {}, ({}, {}),
      "hot", "2027-01-01T00:00:00+08:00", "2027-01-01", 1) is None)
TR.HS.fetch_cached = old_fetch

print("\nRESULT OK=%d FAIL=%d" % (OK, FAIL))
sys.exit(0 if FAIL == 0 else 1)
