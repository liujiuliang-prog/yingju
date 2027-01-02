# -*- coding: utf-8 -*-
"""2.62-19b 搜索 slim 快照构建（数据侧）：从 light*.json / people.json 派生搜索专用紧凑表。

背景：电影搜索走 light(10.6MB→解析约 47MB 常驻) + index(4.5MB→32MB) + people(4MB→39MB) +
works_tv(2MB→10MB) 叠加超过 Workers 128MB 内存，触发 1102。本脚本产出：
  light_slim.json / light_slim_hant|en|ja|ko.json  —— 仅卡片所需 17 字段的数组行（约 3.5MB）
  people_slim.txt                                  —— name_lower\tname\trole\tid,id,...（约 3.15MB）
供 Worker 搜索路径直读 KV；不改动任何现有快照文件。

用法：YJ_DATA_ROOT=<含 yingju-demo/cloud/snapshot 的仓库根> python _build_search_slim.py
"""
import json
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
DATA = os.environ.get("YJ_DATA_ROOT") or ROOT
SNAP = os.path.join(DATA, "yingju-demo", "cloud", "snapshot")

LANGS = [("zh", "light.json"), ("hant", "light_hant.json"), ("en", "light_en.json"),
         ("ja", "light_ja.json"), ("ko", "light_ko.json")]
FIELDS = ["tmdb_id", "title_cn", "title_orig", "year", "domain", "vote_avg", "vote_count",
          "douban_score", "poster_path", "_gs", "runtime", "region", "countries",
          "lang_tags", "_score", "_n_cn", "_n_orig"]


def build_light():
    for code, fn in LANGS:
        fp = os.path.join(SNAP, fn)
        if not os.path.exists(fp):
            print("SKIP missing", fp)
            continue
        d = json.load(open(fp, encoding="utf-8"))
        rows = [[m.get(k) for k in FIELDS] for m in (d.get("items") or [])]
        out = {"v": 1, "lang": code, "fields": FIELDS, "rows": rows}
        name = "light_slim.json" if code == "zh" else "light_slim_%s.json" % code
        raw = json.dumps(out, ensure_ascii=False, separators=(",", ":"))
        with open(os.path.join(SNAP, name), "w", encoding="utf-8") as f:
            f.write(raw)
        print("light_slim", code, "rows", len(rows), "%.2fMB" % (len(raw) / 1e6))


def build_people():
    fp = os.path.join(SNAP, "people.json")
    if not os.path.exists(fp):
        print("SKIP missing", fp)
        return
    p = json.load(open(fp, encoding="utf-8"))
    lines = []
    for nm, rec in p.items():
        if not isinstance(rec, dict):
            continue
        nm = str(nm)
        mids = rec.get("m") or []
        lines.append("%s\t%s\t%s\t%s" % (nm.lower(), nm, rec.get("r") or "",
                                          ",".join(str(x) for x in mids)))
    raw = "\n".join(lines)
    with open(os.path.join(SNAP, "people_slim.txt"), "w", encoding="utf-8") as f:
        f.write(raw)
    print("people_slim lines", len(lines), "%.2fMB" % (len(raw) / 1e6))


if __name__ == "__main__":
    build_light()
    build_people()
    sys.exit(0)
