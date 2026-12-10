"""Build a Netflix-style backdrop wall from OUR OWN catalog.

Selection rule: high vote count + quality floor, capped per region and per
franchise, so the wall is made of popular titles from our 21k library and
never copies another service's featured rows. TMDB is used only to resolve
landscape backdrop paths for the selected movies.
"""
import json
import os
import re
import time
from concurrent.futures import ThreadPoolExecutor, as_completed

import requests

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
CATALOG = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "catalog.json")
OUTS = [
    os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "wall_stills.json"),
    os.path.join(ROOT, "yingju-demo", "static", "wall_stills.json"),
]
ENV = os.path.join(ROOT, "yingju-m1", "config.env")
PER_DOMAIN = 12
TOTAL = 60

# Avoid a single franchise visually taking over the wall.
FRANCHISES = [
    "复仇者联盟", "钢铁侠", "美国队长", "雷神", "星球大战", "哈利波特", "哈利·波特",
    "蝙蝠侠", "超人", "速度与激情", "碟中谍", "007", "变形金刚", "侏罗纪公园",
    "侏罗纪世界", "指环王", "霍比特人", "教父", "终结者", "异形", "加勒比海盗",
]


def api_key():
    if os.environ.get("TMDB_API_KEY"):
        return os.environ["TMDB_API_KEY"].strip()
    for line in open(ENV, encoding="utf-8"):
        if line.startswith("TMDB_API_KEY="):
            return line.split("=", 1)[1].strip().strip('"').strip("'")
    raise RuntimeError("TMDB_API_KEY missing in yingju-m1/config.env")


def franchise_of(title):
    t = re.sub(r"[\s:：·\-—()、，,]", "", title or "")
    for f in FRANCHISES:
        key = re.sub(r"[\s:：·\-—()、，,]", "", f)
        if key in t:
            return key
    return t[:4]


def choose(catalog):
    pool = [m for m in catalog
            if (m.get("vote_count") or 0) >= 3000
            and (m.get("vote_avg") or 0) >= 6.5
            and m.get("year") and m["year"] <= 2026]
    pool.sort(key=lambda m: -(m.get("vote_count") or 0))
    picked, used_id, per_dom, per_fr, per_decade = [], set(), {}, {}, {}
    for m in pool:
        mid, dom = m["tmdb_id"], m.get("domain")
        fr = franchise_of(m.get("title_cn") or m.get("title_orig") or "")
        dec = (m["year"] // 10) * 10
        if mid in used_id or per_dom.get(dom, 0) >= PER_DOMAIN \
                or per_fr.get(fr, 0) >= 2 or per_decade.get(dec, 0) >= 16:
            continue
        used_id.add(mid)
        per_dom[dom] = per_dom.get(dom, 0) + 1
        per_fr[fr] = per_fr.get(fr, 0) + 1
        per_decade[dec] = per_decade.get(dec, 0) + 1
        picked.append({"id": mid, "title": m.get("title_cn") or m.get("title_orig"),
                       "title_orig": m.get("title_orig"), "year": m.get("year"),
                       "domain": dom, "vote_count": m.get("vote_count")})
        if len(picked) >= TOTAL:
            break
    return picked


def enrich(item, key, session):
    for attempt in range(3):
        try:
            r = session.get(f"https://api.themoviedb.org/3/movie/{item['id']}",
                            params={"api_key": key, "language": "zh-CN"}, timeout=20)
            if r.status_code == 429:
                time.sleep(2 ** attempt)
                continue
            r.raise_for_status()
            d = r.json()
            if d.get("backdrop_path"):
                item["backdrop"] = d["backdrop_path"]
            if d.get("title"):
                item["title"] = d["title"]
            return item
        except Exception:
            time.sleep(1 + attempt)
    return None


def main():
    key = api_key()
    catalog = json.load(open(CATALOG, encoding="utf-8"))
    chosen = choose(catalog)
    s = requests.Session()
    s.trust_env = False
    out = []
    with ThreadPoolExecutor(max_workers=6) as ex:
        futs = {ex.submit(enrich, m, key, s): m for m in chosen}
        for f in as_completed(futs):
            m = f.result()
            if m and m.get("backdrop"):
                out.append(m)
    out.sort(key=lambda m: -(m.get("vote_count") or 0))
    for p in OUTS:
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8") as fp:
            json.dump(out, fp, ensure_ascii=False, separators=(",", ":"))
    print("wall stills:", len(out), "of", len(chosen), "candidates")
    print("domains:", {d: sum(1 for m in out if m["domain"] == d)
                       for d in sorted({m["domain"] for m in out})})
    print("sample:", [(m["title"], m["year"]) for m in out[:10]])


if __name__ == "__main__":
    main()
