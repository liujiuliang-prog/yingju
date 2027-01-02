# -*- coding: utf-8 -*-
"""2.62-38：/v1/search?scope=all 同时返回 TMDB 人物本体（persons + people 前置）与该人出演/导演作品。"""
import io
import os

P = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..",
                                 "yingju-demo", "cloud", "src", "worker_entry.py"))
src = io.open(P, "r", encoding="utf-8").read()

old1 = '''            pd = to_py(await (await fetch(pu)).json())
            for person in (pd.get("results") or [])[:2]:'''
new1 = '''            pd = to_py(await (await fetch(pu)).json())
            shared["person_data"] = pd   # 2.62-38：供 unified_search 复用，不重复请求 TMDB
            for person in (pd.get("results") or [])[:2]:'''
assert old1 in src
src = src.replace(old1, new1, 1)

old2 = '''    out = {"query": q, "exact": [], "title": [], "people": [], "related": [],
           "has_more": any(d.get("has_more") for d in (movie, series, variety, anime)),
           "next_offset": offset + limit, "source": "all",
           "counts": {"movie": movie.get("total", 0), "series": series.get("total", 0),
                      "variety": variety.get("total", 0), "anime": anime.get("total", 0)}}
    seen_all = set()
    for group in ("exact", "title", "people", "related"):
        for typ, d in (("movie", movie), ("series", series), ("variety", variety), ("anime", anime)):
            for item in d.get(group) or []:
                key = item.get("id")
                if key in seen_all:
                    continue
                seen_all.add(key)
                if not item.get("work_type"):
                    item = {**item, "work_type": typ}
                out[group].append(item)
    return out'''
new2 = '''    out = {"query": q, "exact": [], "title": [], "people": [], "persons": [], "related": [],
           "has_more": any(d.get("has_more") for d in (movie, series, variety, anime)),
           "next_offset": offset + limit, "source": "all",
           "counts": {"movie": movie.get("total", 0), "series": series.get("total", 0),
                      "variety": variety.get("total", 0), "anime": anime.get("total", 0)}}
    seen_all = set()
    for group in ("exact", "title", "people", "related"):
        for typ, d in (("movie", movie), ("series", series), ("variety", variety), ("anime", anime)):
            for item in d.get(group) or []:
                key = ("w", item.get("id"))
                if key in seen_all:
                    continue
                seen_all.add(key)
                if not item.get("work_type"):
                    item = {**item, "work_type": typ}
                out[group].append(item)
    # 2.62-38：人物本体卡（/v1/person/search 同结构），前端按 isPersonCard 分入「相关人物」，
    # 其余 people 分组作品卡进「相关作品」；related 语义不变。
    persons = []
    pd = shared.get("person_data")
    if pd:
        for x in (pd.get("results") or [])[:limit]:
            pid = x.get("id")
            if not pid:
                continue
            pp = x.get("profile_path")
            persons.append({"tmdb_id": int(pid), "name": x.get("name") or "",
                            "role": x.get("known_for_department") or "演员",
                            "profile": (TMDB_IMG + pp) if pp else None,
                            "known_for": [y.get("title") or y.get("name") for y in (x.get("known_for") or [])[:3]],
                            "kind": "person", "source": "tmdb"})
    elif q and _time.time() <= shared["deadline"]:
        try:
            r = await person_search(env, q, limit, lang)
            persons = list(r._data.get("persons") or [])
        except Exception:
            persons = []
    for pc in persons:
        pk = ("p", pc.get("tmdb_id"))
        if pk in seen_all:
            continue
        seen_all.add(pk)
        out["persons"].append(pc)
    if out["persons"]:
        out["people"] = out["persons"] + out["people"]
    return out'''
assert old2 in src
src = src.replace(old2, new2, 1)

io.open(P, "w", encoding="utf-8", newline="\r\n").write(src)
print("PATCHED 2.62-38")
