# -*- coding: utf-8 -*-
"""2.62 批次本地自测：2.62-5 / 8 / 9 / 13 / 14 / 16。"""
import asyncio, json, os, sys, types

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
SRC = os.path.join(ROOT, "yingju-demo", "cloud", "src")
sys.path.insert(0, SRC)

class _Resp:
    def __init__(self, data, status=200):
        self._data = data
        self.body = data if isinstance(data, str) else json.dumps(data, ensure_ascii=False)
        self.status = status
    async def json(self): return self._data
    async def text(self): return self.body

wk = types.ModuleType("workers")
wk.Response = _Resp; wk.WorkerEntrypoint = object; wk.fetch = None
sys.modules["workers"] = wk
import worker_entry as W
import rec_engine as RE
W.J = lambda data, status=200: _Resp(data, status)
W.Response = _Resp

PASS = FAIL = 0
def check(name, cond, extra=""):
    global PASS, FAIL
    if cond: PASS += 1
    else:
        FAIL += 1; print("FAIL", name, extra)

SN = r"C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_verify/tmp_docs/kv_snap"
SNAP2 = r"C:/Users/wo92/AppData/Local/Temp/kvsnap2"

def jload(path):
    return json.load(open(path, encoding="utf-8"))

# ---- 2.62-13 系列去重回归 ----
def sk(title):
    return W.series_keys({"title_cn": title, "title_orig": ""})

hp1, hp2 = sk("哈利·波特与魔法石"), sk("哈利·波特与密室")
check("hp_series_same", bool(hp1 & hp2), (hp1, hp2))
dh1, dh2 = sk("大话西游之月光宝盒"), sk("大话西游之大圣娶亲")
check("dahua_series_same", bool(dh1 & dh2), (dh1, dh2))
ff1, ff2 = sk("速度与激情"), sk("速度与激情 2")
check("fast_series_same", bool(ff1 & ff2), (ff1, ff2))
hp_en1, hp_en2 = sk("Harry Potter and the Sorcerer's Stone"), sk("Harry Potter and the Chamber of Secrets")
check("hp_en_series_same", bool(hp_en1 & hp_en2), (hp_en1, hp_en2))
a, b = sk("速度与激情"), sk(" sociology")
check("normal_no_false_positive", not (sk("爱情故事") & sk("速度与激情")))
check("series_keys_nonempty", bool(hp1) and bool(dh1) and bool(ff1))

# ---- 2.62-8 头像字段 ----
p = W._clean_taste_profile({"spoken_likes": {"actors": [
    {"id": "汤姆·汉克斯", "name": "汤姆·汉克斯", "photo": "https://image.tmdb.org/t/p/w185/a.jpg"},
    {"id": "坏链", "name": "坏链", "photo": "javascript:alert(1)"},
]}})
arr = p["spoken_likes"]["actors"]
check("photo_whitelist_ok", arr[0]["photo"].endswith("a.jpg"), arr[0])
check("photo_whitelist_reject", arr[1]["photo"] == "", arr[1])

av = {"汤姆·汉克斯": "https://image.tmdb.org/t/p/w185/x.jpg"}
filled = W._fill_profile_photos({"spoken_likes": {"actors": [
    {"id": "汤姆·汉克斯", "name": "汤姆·汉克斯"},
    {"id": "无头像", "name": "无头像"}]}}, av, {W.norm(k): v for k, v in av.items()})
check("fill_photo_existing", filled["spoken_likes"]["actors"][0]["photo"].endswith("x.jpg"))
check("fill_photo_no_fake", filled["spoken_likes"]["actors"][1]["photo"] == "")

# ---- 2.62-5 hot_card overview ----
hc = W.hot_card({"tmdb_id": 123, "channel": "movie", "title": "甲", "overview": "简介内容"})
check("hot_card_overview", hc.get("overview") == "简介内容", hc.get("overview"))

# ---- 2.62-14 跨媒介桥接 ----
mg = jload(os.path.join(SNAP2, "movie_genres.json"))
W.CACHE["_movie_genres"] = mg
prof = {"spoken_likes": {"movies": ["2", "3", "not_a_movie"]}}
marks = {"99": {"state": "favorite"}, "-100": {"state": "favorite"}, "98": {"state": "dislike"}}
ids = W._positive_movie_ids(prof, marks)
check("positive_movie_ids", ids == {2, 3, 99}, ids)
bg, nh = asyncio.run(W._bridge_genres_from_movies(W, prof, marks))
check("bridge_genres", "剧情" in bg and "爱情" in bg and nh >= 2, (sorted(bg), nh))
check("bridge_no_zero_movie", 0 not in ids and -100 not in ids)

# strategy_hard：显式题材优先级高于桥接
ctx = {"by_id": {1: {"id": 1, "tmdb_id": 1, "q": 0.9, "p": 0.8,
                      "_gs": ["剧情", "动作"], "region": "us", "countries": ["US"],
                      "lang_tags": ["en"], "year": 2024, "popularity": 100},
                 2: {"id": 2, "tmdb_id": 2, "q": 0.8, "p": 0.7,
                      "_gs": ["科幻"], "region": "us", "countries": ["US"],
                      "lang_tags": ["en"], "year": 2023, "popularity": 50}},
       "pools": [{"id": 1, "q": 0.9, "p": 0.8}, {"id": 2, "q": 0.8, "p": 0.7}],
       "th": {"en_other": {"base": 0}}}
sig = RE.Signals(profile={}, taste={"genres": []}, marks={}, feedback={},
                 excluded=set(), lang="zh", year=2026)
sig.bridge_genres = {"剧情"}
out = RE.strategy_hard(ctx, sig, quota=6)
ids_out = [x[0] for x in out]
check("bridge_soft_recall", 1 in ids_out, ids_out)
check("bridge_only_when_no_explicit", all(x[2].get("bridge_only") for x in out), out)
sig2 = RE.Signals(profile={}, taste={}, marks={}, feedback={},
                  excluded=set(), lang="zh", year=2026)
sig2.genres = {"科幻"}
sig2.bridge_genres = {"剧情"}
out2 = RE.strategy_hard(ctx, sig2, quota=6)
check("explicit_overrides_bridge", [x[0] for x in out2] == [2] and
      not any(x[2].get("bridge_only") for x in out2), out2)

# ---- 2.62-16 + 2.62-9 基于生产快照的端到端 ----
FILES = {"light": "light.json", "tags": "tags.json", "meta": "meta.json",
         "pools": "pools.json", "rec_graph": "rec_graph.json",
         "seed_talents": "seed_talents.json", "hot": "hot.json",
         "works_tv": "works_tv.json", "works_tv_supp": "works_tv_supp.json",
         "taste_light": "taste_light.json", "taste_people": "taste_people.json",
         "charts": "charts.json", "movie_genres": "movie_genres.json"}
class KV:
    def __init__(self): self.store = {}; self.gets = []
    async def get(self, name, typ=None):
        self.gets.append(name)
        if name in self.store: return self.store[name]
        fp = os.path.join(SN, FILES[name]) if name in FILES else None
        if fp and os.path.isfile(fp):
            s = open(fp, encoding="utf-8").read(); self.store[name] = s; return s
        fp2 = os.path.join(SNAP2, name + ".json")
        if os.path.isfile(fp2):
            s = open(fp2, encoding="utf-8").read(); self.store[name] = s; return s
        return None
    async def put(self, k, v, opts=None): pass
class _DB:
    def prepare(self, sql): return self
    def bind(self, *args): return self
    async def all(self): return {"results": []}
    async def first(self): return None
    async def run(self): return {"success": True}
class Env: pass
env = Env(); env.KV = KV(); env.DB = _DB()

async def a_main():
    # 2.62-9 缓存
    W.CACHE.clear()
    await W.taste_ctx(env); n1 = len(env.KV.gets)
    await W.taste_ctx(env); n2 = len(env.KV.gets)
    check("taste_ctx_cached", n1 == 2 and n2 == 2, (n1, n2))
    await W._taste_chart_titles(env); n3 = len(env.KV.gets)
    await W._taste_chart_titles(env); n4 = len(env.KV.gets)
    check("chart_titles_cached", n3 == 3 and n4 == 3, (n3, n4))

    # 2.62-16 variety/anime 硬约束
    for ch in ("variety", "anime"):
        r = await (await W.filter_works(env, {"channel": ch, "sort": "hot",
            "regions": ["us", "jp"], "langTags": ["en", "ja"], "limit": 24})).json()
        it = r.get("items") or []
        check(ch + "_constrained_flag", r.get("constrained") is True and r.get("relaxed") == "")
        check(ch + "_pool_ok", r.get("candidate_pool", 0) >= 4000, r.get("candidate_pool"))
        ok = all(W._region_group_match(["us", "jp"], x.get("region"), x.get("countries"))
                 and (W._lang_matrix_match(["en", "ja"], x.get("lang_tags"))
                      or W.reco_lang_match(["en", "ja"], x)) for x in it)
        check(ch + "_hard_match", ok, [(x.get("title"), x.get("countries"), x.get("lang_tags")) for x in it[:3]])
        # 硬约束下 0 条的组合不得回退
        r0 = await (await W.filter_works(env, {"channel": ch, "sort": "hot",
            "regions": ["cn", "hk", "tw"], "langTags": ["ja"], "limit": 24})).json()
        it0 = r0.get("items") or []
        check(ch + "_no_unconstrained_fallback", all(
            W._region_group_match(["cn", "hk", "tw"], x.get("region"), x.get("countries")) for x in it0))
        print("  [POOL] %s us,jp+en,ja -> %d/%d | cn,hk,tw+ja -> %d" % (
            ch, len(it), r.get("total"), len(it0)))

    # 2.62-9 taste_candidates 端到端（回归保护：remaining 未定义曾致 500）
    r = await (await W.taste_candidates(env, {"step": 6, "token": "", "user_id": "guest"})).json()
    check("taste_candidates_200", len(r.get("items") or []) == 10, r.get("error") or len(r.get("items") or []))

    # 2.62-8 批量头像解析（离线表命中，不触发 TMDB）
    r = await (await W.taste_people_avatar(env, {"names": ["汤姆·汉克斯", "不存在的人"]})).json()
    check("avatar_api_shape", isinstance(r.get("items"), list) and "resolved" in r, r)
    check("avatar_api_no_fake", all(isinstance(x.get("photo"), str) for x in r["items"]))

asyncio.run(a_main())
print("RESULT PASS=%d FAIL=%d" % (PASS, FAIL))
sys.exit(1 if FAIL else 0)
