# -*- coding: utf-8 -*-
"""2.62-19 搜索 503 修复自测：单次 light、不解析 tags、index/people/标题缓存、TMDB 收敛、预算保护。"""
import asyncio
import json
import os
import sys
import types

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
DATA = os.environ.get("YJ_DATA_ROOT") or ROOT
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))


class _Resp:
    def __init__(self, data, status=200):
        self._data = data
        self.body = data if isinstance(data, str) else json.dumps(data, ensure_ascii=False)
        self.status = status

    async def json(self):
        return self._data

    async def text(self):
        return self.body


wk = types.ModuleType("workers")
wk.Response = _Resp
wk.WorkerEntrypoint = object
wk.fetch = None
sys.modules["workers"] = wk
import worker_entry as W

W.J = lambda data, status=200: _Resp(data, status)
W.Response = _Resp

SNAP = os.path.join(DATA, "yingju-demo", "cloud", "snapshot")
KVFILES = {
    "light": "light.json", "meta": "meta.json", "index": "index.json",
    "people": "people.json", "works_tv": "works_tv.json",
    "work_alias": "alias.json", "tags": "tags.json",
    "light_slim": "light_slim.json", "light_slim_en": "light_slim_en.json",
    "light_slim_hant": "light_slim_hant.json", "light_slim_ja": "light_slim_ja.json",
    "light_slim_ko": "light_slim_ko.json", "people_slim": "people_slim.txt",
}


class KV:
    def __init__(self):
        self.gets = []
        self.cache = {}

    async def get(self, name, typ=None):
        self.gets.append(name)
        if name not in self.cache:
            fp = os.path.join(SNAP, KVFILES.get(name, "__missing__"))
            self.cache[name] = open(fp, encoding="utf-8").read() if os.path.exists(fp) else ""
        return self.cache[name]

    async def put(self, *a, **k):
        pass


class _DB:
    def prepare(self, sql):
        return self

    def bind(self, *a):
        return self

    async def all(self):
        return {"results": []}

    async def first(self):
        return None

    async def run(self):
        return {"success": True}


class Env:
    pass


PASS = 0
FAIL = 0


def check(name, cond, extra=""):
    global PASS, FAIL
    if cond:
        PASS += 1
        print("PASS", name, extra if extra else "")
    else:
        FAIL += 1
        print("FAIL", name, extra)


FETCH_LOG = []


async def fake_fetch(url, *a, **k):
    FETCH_LOG.append(url)
    if "/search/person" in url:
        return _Resp({"results": [{"id": 999001, "name": "测试演员甲"}, {"id": 999002, "name": "测试演员乙"}]})
    if "/movie_credits" in url:
        return _Resp({"cast": [{"id": 555001, "title": "测试演员作品", "original_title": "Test Actor Work",
                                "release_date": "2020-01-01", "vote_average": 7.1, "vote_count": 50,
                                "poster_path": None, "popularity": 5.0}]})
    if "/search/movie" in url:
        return _Resp({"results": [
            {"id": 555002, "title": "螺旋测试片", "original_title": "Spiral Test", "release_date": "2021-05-01",
             "vote_average": 6.5, "vote_count": 20, "poster_path": None, "popularity": 3.0},
            {"id": 555003, "title": "无关相似片", "original_title": "Unrelated Similar", "release_date": "2022-01-01",
             "vote_average": 7.0, "vote_count": 300, "poster_path": None, "popularity": 9.0}],
            "total_pages": 1})
    if "/search/tv" in url:
        return _Resp({"results": [
            {"id": 555010, "name": "螺旋剧集", "original_name": "Spiral Show", "first_air_date": "2020-01-01",
             "vote_average": 7.0, "vote_count": 30, "genre_ids": [18], "origin_country": ["US"],
             "original_language": "en", "poster_path": None, "popularity": 2.0},
            {"id": 555011, "name": "无关动画", "original_name": "Unrelated Anime", "first_air_date": "2021-01-01",
             "vote_average": 7.5, "vote_count": 40, "genre_ids": [16], "origin_country": ["JP"],
             "original_language": "ja", "poster_path": None, "popularity": 4.0}]})
    return _Resp({})


async def _fake_key(env):
    return "faketmdbkey"


async def main():
    W.SEARCH_BUDGET_S = 60.0  # 功能测试用大预算；预算保护单测见后
    # 覆盖写内存：W.tmdb_key / W.fetch
    W.tmdb_key = _fake_key
    W.fetch = fake_fetch
    env = Env()
    env.KV = KV()
    env.DB = _DB()

    # --- 1) scope=all 第一次：KV 读取集合 ---
    r = await W.unified_search(env, "螺旋", 12, 0, "zh")
    gets1 = list(env.KV.gets)
    check("resp_shape", all(k in r for k in ("query", "exact", "title", "people", "related", "counts")), "")
    check("no_tags_parsed", "tags" not in gets1, gets1)
    check("no_big_light_parsed", "light" not in gets1, gets1)
    check("no_index_parsed", "index" not in gets1, gets1)
    check("no_people_parsed", "people" not in gets1, gets1)
    check("slim_loaded_once", gets1.count("light_slim") == 1, gets1)
    check("people_slim_once", gets1.count("people_slim") == 1, gets1)
    check("no_slim_other_lang", not any(k.startswith("light_slim_") for k in gets1), gets1)
    check("works_tv_once", gets1.count("works_tv") == 1, gets1)
    check("alias_once", gets1.count("work_alias") == 1, "")
    check("tmdb_tv_once", sum(1 for u in FETCH_LOG if "/search/tv" in u) == 1, FETCH_LOG)
    check("tmdb_person_once", sum(1 for u in FETCH_LOG if "/search/person" in u) == 1, "")
    check("tmdb_movie_once", sum(1 for u in FETCH_LOG if "/search/movie" in u) == 1, "")
    check("tmdb_total_le5", len(FETCH_LOG) <= 5, len(FETCH_LOG))

    # --- 2) 分组语义 ---
    t_titles = [x.get("title") for x in r["title"]]
    rel_titles = [x.get("title") for x in r["related"]]
    check("title_has_matching", "螺旋测试片" in t_titles, t_titles)
    check("related_no_title_substr", all("螺旋" not in (x.get("title") or "") for x in r["related"]), rel_titles[:3])
    check("related_nonempty", len(r["related"]) >= 1, len(r["related"]))

    # --- 3) 第二次：仅 light+meta ---
    n = len(env.KV.gets)
    FETCH_LOG.clear()
    await W.unified_search(env, "螺旋", 12, 0, "zh")
    gets2 = env.KV.gets[n:]
    check("second_req_no_reread", all(k not in gets2 for k in ("index", "people", "tags", "work_alias", "light_slim", "people_slim", "light")), gets2)
    check("second_req_tv_fetch_once", sum(1 for u in FETCH_LOG if "/search/tv" in u) == 1, "")

    # --- 4) 预算保护 ---
    W.SEARCH_BUDGET_S = -1.0
    FETCH_LOG.clear()
    r3 = await W.unified_search(env, "螺旋", 12, 0, "zh")
    check("budget_skips_tmdb", len(FETCH_LOG) == 0, FETCH_LOG)
    check("budget_still_returns_dict", isinstance(r3.get("exact"), list) and isinstance(r3.get("related"), list), "")
    W.SEARCH_BUDGET_S = 60.0

    # --- 5) 单频道 works_search ---
    r4 = await W.works_search(env, "螺旋", "series", 12, 0, "zh")
    check("works_search_keys", all(k in r4 for k in ("exact", "title", "related", "total", "has_more", "channel")), r4.get("total"))
    r5 = await W.works_search(env, "螺旋", "anime", 12, 0, "zh")
    check("works_search_anime_ok", isinstance(r5.get("title"), list) and r5.get("channel") == "anime", "")

    # --- 6) 空查询不报错 ---
    r6 = await W.search(env, "", 12, 0, "zh")
    check("empty_query_ok", r6.get("query") == "", "")
    print("\nRESULT", "ALL_PASS" if FAIL == 0 else "FAIL %d" % FAIL)


asyncio.run(main())
