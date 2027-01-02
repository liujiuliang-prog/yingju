# -*- coding: utf-8 -*-
"""2.62-34 自测：brief() 按 lang 取显示片名，中文优先中文译名、无中文名回退原名，其余四语按本地化字段。"""
import os
import sys
import types

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))


class _Resp:
    def __init__(self, data, status=200):
        self._data = data
        self.body = ""
        self.status = status

    async def json(self):
        return self._data


wk = types.ModuleType("workers")
wk.Response = _Resp
wk.WorkerEntrypoint = object
wk.fetch = None
sys.modules["workers"] = wk
import worker_entry as W

W.J = lambda data, status=200: _Resp(data, status)
W.Response = _Resp

OK = [0]
N = [0]


def check(name, cond, got=""):
    N[0] += 1
    if cond: OK[0] += 1
    print(("PASS " if cond else "FAIL ") + name + ("" if cond else "  got=" + repr(got)))


m = {"tmdb_id": 24, "title_cn": "杀死比尔", "title_orig": "Kill Bill: Vol. 1",
     "vote_avg": 8.1, "vote_count": 1000}
check("zh_cn_title", W.brief(m, None, "zh")["title"] == "杀死比尔")
check("zh_hant_cn_title", W.brief(m, None, "zh-Hant")["title"] == "杀死比尔")
check("zh_hk_cn_title", W.brief(m, None, "zh-HK")["title"] == "杀死比尔")
check("title_orig_unchanged", W.brief(m, None, "zh")["title_orig"] == "Kill Bill: Vol. 1")

# 英文占位（无中文译名）：中文界面回退原名，不伪造译名
m2 = {"tmdb_id": 987032, "title_cn": "The Way to the Heart", "title_orig": "The Way to the Heart"}
check("zh_no_cn_fallback_orig", W.brief(m2, None, "zh")["title"] == "The Way to the Heart")

# title_cn 缺失：回退原名
m3 = {"tmdb_id": 999, "title_orig": "Original Name"}
check("zh_missing_cn_fallback", W.brief(m3, None, "zh")["title"] == "Original Name")

# 预本地化快照：en/ja/ko 的 title_cn 已本地化
for lang, t in (("en", "Kill Bill: Vol. 1"), ("ja", "キル・ビル"), ("ko", "킬 빌")):
    ml = {"tmdb_id": 24, "title_cn": t, "title_orig": "Kill Bill: Vol. 1"}
    check("localized_%s" % lang, W.brief(ml, None, lang)["title"] == t)

# 繁体中文
m4 = {"tmdb_id": 24, "title_cn": "殺死比爾", "title_orig": "Kill Bill: Vol. 1"}
check("hant_title", W.brief(m4, None, "zh-Hant")["title"] == "殺死比爾")

# tmdb_brief 按 lang 透传
b = W.tmdb_brief({"id": 24, "title": "杀死比尔", "original_title": "Kill Bill: Vol. 1"}, {24: m}, None, "zh")
check("tmdb_brief_zh", b["title"] == "杀死比尔")
b2 = W.tmdb_brief({"id": 24, "title": "Kill Bill: Vol. 1", "original_title": "Kill Bill: Vol. 1"},
                  {24: {"tmdb_id": 24, "title_cn": "Kill Bill: Vol. 1", "title_orig": "Kill Bill: Vol. 1"}}, None, "en")
check("tmdb_brief_en", b2["title"] == "Kill Bill: Vol. 1")

print("RESULT %d/%d %s" % (OK[0], N[0], "ALL_PASS" if OK[0] == N[0] else "HAS_FAIL"))
sys.exit(0 if OK[0] == N[0] else 1)
