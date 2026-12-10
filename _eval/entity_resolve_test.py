# -*- coding: utf-8 -*-
"""自由输入实体识别 · 本地算法验证（用 curl 模拟 Worker 的 fetch）。

验证四个译名写法是否都能归一到同一实体、图片是否可取、是否映射回本地画像实体。
"""
import json, subprocess, urllib.parse, sys, os, re

PROXY = "http://127.0.0.1:61696"
UA = "YingjuApp/1.0 (contact: yingju@example.com)"
CLOUD = r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/cloud"

def curl(url):
    r = subprocess.run(["curl", "-s", "-m", "25", "--ssl-no-revoke", "-x", PROXY,
                        "-A", UA, url], capture_output=True, text=True)
    try:
        return json.loads(r.stdout)
    except Exception:
        return {}

def wiki_search(lang, q):
    url = (f"https://{lang}.wikipedia.org/w/api.php?action=query&generator=search"
           f"&gsrsearch={urllib.parse.quote(q)}&gsrlimit=5&prop=pageimages%7Cpageprops"
           f"&piprop=thumbnail&pithumbsize=240&format=json")
    d = curl(url); out = []
    for p in (d.get("query", {}).get("pages", {}) or {}).values():
        qid = (p.get("pageprops") or {}).get("wikibase_item")
        if qid:
            out.append({"qid": qid, "title": p.get("title"), "lang": lang,
                        "image": (p.get("thumbnail") or {}).get("source", "")})
    return out

def wikidata_search(q):
    """Wikidata alias 搜索，命中片假名/别名。"""
    variants = []
    for v in (q, re.sub(r"\s+", "・", q.strip()), re.sub(r"[\s・·]+", "", q)):
        if v and v not in variants: variants.append(v)
    found = []
    for v in variants[:3]:
        url = ("https://www.wikidata.org/w/api.php?action=wbsearchentities&search=" +
               urllib.parse.quote(v) + "&language=ja&format=json&limit=5")
        d = curl(url)
        for x in (d.get("search") or [])[:5]:
            if x.get("id"): found.append(x["id"])
        if found: break
    return found

def wikidata(qids):
    if not qids: return {}
    sf = "zhwiki|enwiki|jawiki|kowiki"
    url = ("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=" + "|".join(qids[:20]) +
           f"&props=sitelinks%7Clabels&sitefilter={sf}&languages=zh|en|ja|ko&format=json")
    d = curl(url); out = {}
    site = {"zh": "zhwiki", "en": "enwiki", "ja": "jawiki", "ko": "kowiki"}
    for qid, ent in (d.get("entities") or {}).items():
        titles = {}
        for l, s in site.items():
            sl = (ent.get("sitelinks") or {}).get(s)
            if sl: titles[l] = sl["title"]
        labels = {k: v["value"] for k, v in (ent.get("labels") or {}).items() if v.get("value")}
        out[qid] = {"titles": titles, "labels": labels}
    return out

def norm(s):
    return re.sub(r"\s+", "", (s or "").lower())

people = json.load(open(os.path.join(CLOUD,"snapshot/people.json"), encoding="utf-8"))
print("="*70)
print("译名归一测试：姜文 / Jiang Wen / Wen Jiang / ジャン・ウエン")
print("="*70)

all_qids = []
inputs = ["姜文", "Jiang Wen", "Wen Jiang", "ジャン・ウエン"]
for q in inputs:
    by_qid = {}
    for lang in ["zh", "en", "ja", "ko"]:
        for h in wiki_search(lang, q):
            e = by_qid.setdefault(h["qid"], {"images": [], "hits": []})
            if h["image"]: e["images"].append((lang, h["image"]))
            e["hits"].append((lang, h["title"]))
    if not by_qid:
        print(f"\n[{q}] 无维基结果 → 本地兜底")
        continue
    wd = wikidata(list(by_qid)[:6])
    print(f"\n[{q}] 候选 {len(by_qid)} 个:")
    for qid, e in list(by_qid.items())[:4]:
        titles = wd.get(qid, {}).get("titles", {})
        zh = titles.get("zh") or wd.get(qid, {}).get("labels", {}).get("zh", "")
        local = "★命中" if zh in people else "—"
        imgs = len(e["images"])
        print(f"   {qid:12s} 中文名={zh or '(无)':12s} 本地人库={local} 图片数={imgs}")
        if zh in people:
            all_qids.append(qid)

print("\n" + "="*70)
print("结论：四个写法 + Wikidata alias 搜索后的归属")
print("="*70)
for q in inputs:
    hits = {}
    for lang in ["zh", "en", "ja", "ko"]:
        for h in wiki_search(lang, q):
            hits.setdefault(h["qid"], 0)
            hits[h["qid"]] += 1
    wdq = wikidata_search(q)
    for qid in wdq:
        hits[qid] = hits.get(qid, 0) + 3   # Wikidata alias 命中加权
    top = sorted(hits.items(), key=lambda x: -x[1])[:2]
    hit_target = "★归一到姜文" if top and top[0][0] == "Q716069" else ""
    print(f"  {q:16s} → {top}  {hit_target}")
