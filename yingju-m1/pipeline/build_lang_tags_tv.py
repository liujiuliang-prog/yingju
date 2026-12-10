#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""给剧集/综艺轻快照 works_tv.json 回补 lang_tags（14 桶语言矩阵）。

与 build_snapshot.py 的 lang_tags_of 完全同源（复制同一实现，避免跨目录 import）。
剧集快照没有 spoken_languages，只有 langs(original_language) + countries，
按"原声优先"路由：粤语认 orig=cn/yue 或 HK+zh；繁中认 TW；简中认 CN 非粤；
外语按 orig 精确映射；其余落其它。一部片可多标签。

用法：python build_lang_tags_tv.py
"""
import json
import os
import collections

SNAP = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..",
                                    "yingju-demo", "cloud", "snapshot", "works_tv.json"))

LANG_MATRIX = ("hans", "hant", "yue", "ja", "ko", "hi", "th",
               "en", "es", "fr", "de", "it", "ru", "other")
_ORIG_TO_BUCKET = {"ja": "ja", "ko": "ko", "hi": "hi", "th": "th", "en": "en",
                   "es": "es", "fr": "fr", "de": "de", "it": "it", "ru": "ru"}
_HUAYU_ORIG = {"zh", "cn", "yue", "chi", "zho"}


def lang_tags_of(orig, countries):
    orig = str(orig or "").strip().lower()
    cs = {str(c).strip().upper() for c in (countries or [])}
    tags = set()
    if orig in ("cn", "yue") or ("HK" in cs and orig in ("zh", "chi", "zho")):
        tags.add("yue")
    if "TW" in cs and (orig in _HUAYU_ORIG or not orig):
        tags.add("hant")
    if "CN" in cs and "yue" not in tags and (orig in _HUAYU_ORIG or not orig):
        tags.add("hans")
    if orig in _ORIG_TO_BUCKET:
        tags.add(_ORIG_TO_BUCKET[orig])
    if not tags:
        tags.add("other")
    return [k for k in LANG_MATRIX if k in tags]


def main():
    d = json.load(open(SNAP, encoding="utf-8"))
    items = d["items"]
    cnt = collections.Counter()
    for m in items:
        orig = (m.get("langs") or [""])[0]
        tags = lang_tags_of(orig, m.get("countries") or [])
        m["lang_tags"] = tags
        for t in tags:
            cnt[t] += 1
    tmp = SNAP + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, separators=(",", ":"))
    os.replace(tmp, SNAP)
    print(f"剧集/综艺 {len(items)} 部已回补 lang_tags：", dict(cnt))


if __name__ == "__main__":
    main()
