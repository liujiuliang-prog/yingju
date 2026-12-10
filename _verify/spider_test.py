# -*- coding: utf-8 -*-
"""模拟 FongMi 调用 Spider：验证 home/category/search/detail/player 输出结构。"""
import importlib.util
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
P = os.path.join(ROOT, "yingju-demo", "static", "spider.py")
spec = importlib.util.spec_from_file_location("yjspider", P)
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

ok = 0


def check(name, cond):
    global ok
    print(("PASS " if cond else "FAIL ") + name)
    ok += 1 if cond else 0


s = m.Spider()
s.init(json.dumps({"api": "https://api.truegrid.cc.cd",
                   "source_api": "https://example.invalid/api.php/provide/vod?ac=videolist&wd={q}"}))

home = s.homeContent(True)
classes = home.get("class") or []
check("home classes == 9", len(classes) == 9)
check("home filters on each", all(str(c["type_id"]) in home["filters"] for c in classes))
names = [c["type_name"] for c in classes]
check("nine category names", all(n in names for n in
      ("热播电影", "热播电视剧", "热播综艺", "筛选电影", "筛选电视剧", "筛选综艺", "电影榜单", "电视剧榜单", "综艺榜单")))
check("filter class has mode", any(x["key"] == "mode" for x in home["filters"]["4"]))

# 热播电影（id=1）走 /v1/hot
cat = s.categoryContent("1", "1", True, {})
rows = cat.get("list") or []
check("hot category list nonempty", len(rows) > 0)
check("hot pagecount >= 1", cat.get("pagecount", 0) >= 1)
check("vod fields complete", all(all(k in r for k in ("vod_id", "vod_name", "vod_pic", "vod_remarks", "vod_id")) for r in rows[:2]))
check("vod_id encoded", rows and rows[0]["vod_id"][:1] in ("m", "s", "v", "a") and "|" in rows[0]["vod_id"])

# 筛选电视剧（id=5）交集模式
cat_f = s.categoryContent("5", "1", True, {"score": "7", "year": "2020", "mode": "and", "sort": "hot"})
frows = cat_f.get("list") or []
check("filter category works", len(frows) >= 0 and cat_f.get("pagecount", 0) >= 1)

# 榜单（id=8）电视剧榜单
cat_r = s.categoryContent("8", "1", True, {})
rrows = cat_r.get("list") or []
check("rank category works", len(rrows) >= 0 and cat_r.get("pagecount", 0) >= 1)

search = s.searchContent("半泽直树", False, "1")
srows = search.get("list") or []
check("search list nonempty", len(srows) > 0)
check("search badge", any("搜索" in r.get("vod_remarks", "") for r in srows[:5]))

det = s.detailContent([rows[0]["vod_id"]]) if rows else {"list": []}
drows = det.get("list") or []
check("detail returns one", len(drows) == 1)
check("detail has play url", bool(drows and drows[0].get("vod_play_url")))

p = s.playerContent("源站", drows[0]["vod_play_url"].split("$", 1)[-1], [])
check("player returns dict", isinstance(p, dict))
check("player parse=0", p.get("parse") == 0)
check("player graceful on bad source", ("msg" in p) or ("url" in p))

# 无源站配置时提示
m.SOURCE_API = ""
p2 = s.playerContent("源站", "", [])
check("player warns without source", "未配置源站" in p2.get("msg", ""))

# urllib 兜底路径
m.requests = None
try:
    cat2 = s.categoryContent("1", "1", True, {})
    check("urllib fallback works", len(cat2.get("list") or []) > 0)
except Exception as e:
    print("urllib fallback error:", str(e)[:200])
    check("urllib fallback works", False)

print("\n%d/%d passed" % (ok, 19))
sys.exit(0 if ok == 19 else 1)
