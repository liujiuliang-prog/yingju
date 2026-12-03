#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 series.db 导出为前端可读的静态 JSON（放 static/data/series.json）

网页版直接 fetch 该文件渲染剧集档位，无需后端改动。
"""
import os, json, sqlite3

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
SRC = os.path.join(M1, "data", "series.db")
OUT = os.path.join(os.path.dirname(M1), "yingju-demo", "static", "data", "series.json")


def main():
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    db = sqlite3.connect(SRC)
    db.row_factory = sqlite3.Row
    items = []
    for r in db.execute("SELECT * FROM series WHERE filtered_reason IS NULL ORDER BY score DESC"):
        d = dict(r)
        pp = d.get("poster_path")
        d["poster"] = f"/posters/w342/{pp.replace('/', '_')}" if pp else None
        d["genres"] = json.loads(d.get("genres") or "[]")
        items.append(d)
    regions = {}
    for r in db.execute("SELECT region,COUNT(*) n FROM series WHERE filtered_reason IS NULL GROUP BY region"):
        regions[r["region"]] = r["n"]
    db.close()
    out = {"items": items, "regions": regions, "total": len(items)}
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    print(f"导出 {len(items)} 部剧集 -> {OUT}")


if __name__ == "__main__":
    main()
