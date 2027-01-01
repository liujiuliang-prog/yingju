#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 12 维标签合并进 catalog.json（v2 公式的输入）：
- 电影：mirror.db.tag（题材子类 + 体验层7维，节奏排除 psych_v2）+ tag12 GLM 结果只补缺失维度
- 剧集：tag_tv（rule 盗窃诈骗）+ tag12 GLM 结果（题材子类以 GLM 为准，GLM 缺则留 rule）
- 输出 item["sub"]=list, item["exp"]={dim:[codes]}
- 首次写前备份 catalog.json → catalog_pre_v2_backup.json（只备一次）
幂等：每次从 mirror.db/tag_tv/tag12_works.jsonl 重算，可随时重跑（补标未完成时也可跑，缺的就没有）。
用法：python merge_tag12_to_catalog.py
"""
import json
import os
import sqlite3
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import precompute_common as P

PIPE = os.path.dirname(HERE)
VOCAB_FILE = os.path.join(PIPE, "ai_tagging.py")
EXPDIMS = ["基调", "情绪反应", "叙事", "深度", "节奏", "场面", "尺度"]


def load_vocab():
    import re
    src = open(VOCAB_FILE, encoding="utf-8").read()
    m = re.search(r"题材子类[^\n]*?：(.+)", src)
    subs = []
    for group in m.group(1).split("；"):
        if ":" in group:
            subs += [x.strip() for x in group.split(":", 1)[1].split("/") if x.strip()]
    vocab = {"题材子类": set(subs)}
    for dim in EXPDIMS:
        mm = re.search(rf"{dim}（[^）]*）：(.+)", src)
        vals = set()
        for token in mm.group(1).split("/"):
            token = re.sub(r"（.*$", "", token.strip()).strip()
            if token:
                vals.add(token)
        vocab[dim] = vals
    return vocab


def main():
    vocab = load_vocab()
    catp = os.path.join(P.OUT, "catalog.json")
    bak = os.path.join(P.OUT, "catalog_pre_v2_backup.json")
    if not os.path.isfile(bak):
        import shutil
        shutil.copyfile(catp, bak)
        print("backup ->", bak)
    cat = json.load(open(catp, encoding="utf-8"))
    items = cat["items"]

    # mirror.db 电影标签
    dbp = os.path.join(P.DATA, "mirror.db")
    db = sqlite3.connect(dbp)
    mov = {}
    for mid, dim, code, src in db.execute(
            "SELECT movie_id, dimension, code, source FROM tag WHERE dimension='题材子类' OR dimension IN "
            "('基调','情绪反应','叙事','深度','节奏','场面','尺度')"):
        if dim == "节奏" and src == "psych_v2":
            continue
        if code not in vocab.get(dim, set()):
            continue
        mov.setdefault(mid, {}).setdefault(dim, set()).add(code)
    tvt = {}
    try:
        for mt, tid, dim, code, src in db.execute("SELECT media_type, tmdb_id, dimension, code, source FROM tag_tv"):
            if code not in vocab.get(dim, set()):
                continue
            tvt.setdefault(tid, {}).setdefault(dim, set()).add(code)
    except Exception as e:
        print("tag_tv read issue:", e)
    db.close()

    # tag12 结果（GLM）
    t12 = {}
    n_t12 = 0
    for d in P.iter_jsonl(os.path.join(P.OUT, "tag12_works.jsonl")):
        if d.get("key") and isinstance(d.get("data"), dict) and d["data"]:
            t12[d["key"]] = d["data"]
            n_t12 += 1
    # 剧集子类专项回补（precompute_tag12_tv_sub.py）：覆盖主打标中被词表丢弃的大类词
    tv_sub = {}
    for d in P.iter_jsonl(os.path.join(P.OUT, "tag12_tv_sub.jsonl")):
        if d.get("key") and isinstance(d.get("sub"), list) and d["sub"]:
            tv_sub[d["key"]] = d["sub"]
    # 电影子类专项回补（precompute_tag12_tv_sub.py --scope movie）：仅补无子类者
    movie_sub = {}
    for d in P.iter_jsonl(os.path.join(P.OUT, "tag12_movie_sub.jsonl")):
        if d.get("key") and isinstance(d.get("sub"), list) and d["sub"]:
            movie_sub[d["key"]] = d["sub"]

    stat = {"movie": {"sub": 0, "exp": 0, "both": 0}, "tv": {"sub": 0, "exp": 0, "both": 0}}
    for x in items:
        key = x["key"]
        ex = mov.get(x["tid"], {}) if x["origin"] == "movie" else tvt.get(x["tid"], {})
        g = t12.get(key) or {}
        # 题材子类
        if x["origin"] == "movie":
            subs = set(ex.get("题材子类", set()))
            gsubs = [s for s in (g.get("题材子类") or []) if s in vocab["题材子类"]]
            # GLM 结果只在 GLM 明确给出「盗窃诈骗」或现有为空时并入
            for s in gsubs:
                if s == "盗窃诈骗" and s not in subs and len(subs) < 3:
                    subs.add(s)
            if not subs and gsubs:
                subs = set(gsubs[:3])
            if not subs:
                msubs = [s for s in (movie_sub.get(key) or []) if s in vocab["题材子类"]]
                if msubs:
                    subs = set(msubs[:3])
        else:
            gsubs = [s for s in (tv_sub.get(key) or g.get("题材子类") or []) if s in vocab["题材子类"]]
            if gsubs:
                subs = set(gsubs[:3])
            else:
                subs = set(ex.get("题材子类", set()))
        # 体验层 7 维
        exp = {}
        for dim in EXPDIMS:
            cur = ex.get(dim)
            if cur:
                exp[dim] = sorted(cur)
                continue
            gv = g.get(dim)
            if gv:
                vals = [v for v in (gv if isinstance(gv, list) else [gv]) if v in vocab[dim]]
                if vals:
                    exp[dim] = vals
        x["sub"] = sorted(subs)
        x["exp"] = exp
        side = "movie" if x["origin"] == "movie" else "tv"
        if x["sub"]:
            stat[side]["sub"] += 1
        if exp:
            stat[side]["exp"] += 1
        if x["sub"] and exp:
            stat[side]["both"] += 1

    cat["schema"] = "catalog_v2"
    cat["tags12_merged_at"] = P.now_iso()
    json.dump(cat, open(catp, "w", encoding="utf-8"), ensure_ascii=False)
    tot = {"movie": sum(1 for x in items if x["origin"] == "movie"),
           "tv": sum(1 for x in items if x["origin"] != "movie")}
    rep = {"updated_at": P.now_iso(), "tag12_lines": n_t12, "tv_sub_lines": len(tv_sub),
           "movie_sub_lines": len(movie_sub), "total": tot, "stat": stat}
    P.atomic_json(os.path.join(P.OUT, "catalog_tag12_merge_report.json"), rep)
    print(json.dumps(rep, ensure_ascii=False))


if __name__ == "__main__":
    main()
