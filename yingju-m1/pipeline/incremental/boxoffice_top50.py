#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Box Office Mojo 年度全球票房 Top50 采集（1980 年至今）。

用途：为「商业成功但被 TMDB 评分门槛误杀」的救援规则提供权威年度票房榜。
产物：yingju-m1/data/boxoffice/bom_world_top50_1980_YYYY.json
      yingju-m1/data/boxoffice/bom_world_top50_1980_YYYY.csv
逐年缓存，重跑不重复请求；缺失年份明确记录，不臆造数字。
"""
import argparse
import csv
import html
import json
import os
import re
import time

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
PIPELINE = os.path.dirname(HERE)
M1 = os.path.dirname(PIPELINE)
OUT_DIR = os.path.join(M1, "data", "boxoffice")
START_YEAR = 1980
UA = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"}


def money(s):
    m = re.search(r"\$([\d,]+)", s or "")
    return int(m.group(1).replace(",", "")) if m else None


def parse_year(html_text, year, topn=50):
    """解析 BOM 年度 worldwide 表，返回前 topn 名。"""
    i = html_text.find('<table class="a-bordered')
    if i < 0:
        i = html_text.find("<table")
    if i < 0:
        return []
    trs = re.findall(r"<tr>(.*?)</tr>", html_text[i:], re.S)
    out = []
    for tr in trs[1:]:
        tds = re.findall(r"<td[^>]*>(.*?)</td>", tr, re.S)
        if len(tds) < 3:
            continue
        cl = [html.unescape(re.sub(r"<[^>]+>", "", x)).strip() for x in tds]
        if not cl[0].isdigit():
            continue
        rank = int(cl[0])
        if rank > topn:
            break
        href = re.search(r'href="([^"]+)"', tds[1])
        out.append({
            "year": year,
            "rank": rank,
            "title": cl[1],
            "worldwide_gross": money(cl[2]),
            "domestic_gross": money(cl[3]) if len(cl) > 3 else None,
            "international_gross": money(cl[5]) if len(cl) > 5 else None,
            "release_group_url": ("https://www.boxofficemojo.com" + href.group(1).split("?")[0])
            if href else None,
        })
    return out


def fetch_year(session, year, topn=50, force=False):
    cache = os.path.join(OUT_DIR, "year_%d.json" % year)
    if os.path.isfile(cache) and not force:
        with open(cache, encoding="utf-8") as f:
            d = json.load(f)
        if d.get("rows"):
            return d
    url = "https://www.boxofficemojo.com/year/world/%d/" % year
    err = None
    for attempt in range(4):
        try:
            r = session.get(url, timeout=30)
            if r.status_code == 200:
                rows = parse_year(r.text, year, topn)
                d = {"year": year, "source": url, "count": len(rows), "rows": rows}
                os.makedirs(OUT_DIR, exist_ok=True)
                tmp = cache + ".tmp"
                with open(tmp, "w", encoding="utf-8") as f:
                    json.dump(d, f, ensure_ascii=False, separators=(",", ":"))
                os.replace(tmp, cache)
                return d
            err = "HTTP %s" % r.status_code
        except Exception as e:
            err = str(e)[:120]
        time.sleep(min(2 ** attempt, 8))
    return {"year": year, "source": url, "count": 0, "rows": [], "error": err}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--from", dest="y0", type=int, default=START_YEAR)
    ap.add_argument("--to", dest="y1", type=int, default=time.localtime().tm_year)
    ap.add_argument("--force", action="store_true")
    args = ap.parse_args()

    s = requests.Session()
    s.headers.update(UA)
    years, errors = {}, []
    for y in range(args.y0, args.y1 + 1):
        d = fetch_year(s, y, force=args.force)
        years[str(y)] = d
        if d.get("error") or d["count"] < 50:
            errors.append((y, d.get("error") or "only %d rows" % d["count"]))
        print("  %d: %d 条 %s" % (y, d["count"], d.get("error") or ""), flush=True)
        time.sleep(0.25)

    end = args.y1
    out = {
        "source": "Box Office Mojo /year/world/{year}/",
        "range": [args.y0, end],
        "topn": 50,
        "years": years,
        "missing_years": [str(e[0]) for e in errors],
    }
    os.makedirs(OUT_DIR, exist_ok=True)
    jp = os.path.join(OUT_DIR, "bom_world_top50_%d_%d.json" % (args.y0, end))
    cp = os.path.join(OUT_DIR, "bom_world_top50_%d_%d.csv" % (args.y0, end))
    with open(jp, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    with open(cp, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["year", "rank", "title", "worldwide_gross", "domestic_gross",
                    "international_gross", "release_group_url"])
        for y in range(args.y0, end + 1):
            for r in years[str(y)]["rows"]:
                w.writerow([r["year"], r["rank"], r["title"], r["worldwide_gross"],
                            r["domestic_gross"], r["international_gross"], r["release_group_url"]])
    total = sum(len(years[str(y)]["rows"]) for y in range(args.y0, end + 1))
    print("写出 %s (%d B) / %s (%d B)，共 %d 条，缺年 %s"
          % (jp, os.path.getsize(jp), cp, os.path.getsize(cp), total, out["missing_years"]), flush=True)


if __name__ == "__main__":
    main()
