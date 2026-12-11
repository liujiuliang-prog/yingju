#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""剧集演员图 tv_rec_graph.json —— 与电影 rec_graph 同构。

目的：让电视剧推荐也能走「喜欢的影星/导演作品」「平替出演」的精确路径，
而不是因剧集库缺出演字段只能降级为「戏路相近」。

数据结构（与 build_rec_graph.py 产出的 rec_graph.json 完全同构）：
  pn : [人名]                —— 中文名（TMDB zh-CN credits）
  pr : ["演员"/"导演"]       —— 角色
  pm : [[剧集 tmdb_id, ...]] —— 按人物下标索引，该人出演/执导的剧集
  mp : {剧集id: [人物下标]}  —— 反查，一部剧的主创
  sim: [[人物下标, ...]]     —— 共现相似影人（平替回退用）
  th : {pool: {base, high}}  —— 剧集质量门槛（剧集统一 pool='tv'）

数据来源：works_tv.json 的 id 列表 → 逐部拉 TMDB /tv/{id}?append_to_response=credits。
构建期一次性运行（有 TMDB_API_KEY），产物由 kv_upload.py 上传 KV。
失败/429 的剧集跳过，不影响整体。电影推荐不受本脚本影响。

用法：
  python3 build_tv_rec_graph.py            # 全量
  python3 build_tv_rec_graph.py --limit 200  # 冒烟测试
"""
import argparse
import collections
import json
import os
import time

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
ROOT = os.path.dirname(M1)
CFG = os.path.join(M1, "config.env")
WORKS = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "works_tv.json")
OUT = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "tv_rec_graph.json")
CACHE = os.path.join(os.path.dirname(OUT), "_tv_rec_graph_credits.json")
API = "https://api.themoviedb.org/3"

MAX_PEOPLE_PER_SHOW = 16     # 单片最多保留主创数（演员取前 N + 导演）
MAX_SHOWS_PER_PERSON = 60    # 每人最多保留作品数
MIN_COOCCUR = 2              # 共现≥2 才算相似影人
MAX_SIM = 12
SELF_CHARS = {"self", "himself", "herself", "themselves", "本人", "自己", "主持人"}


def load_key():
    if os.environ.get("TMDB_API_KEY"):
        return os.environ["TMDB_API_KEY"].strip()
    for line in open(CFG, encoding="utf-8"):
        if line.strip().startswith("TMDB_API_KEY="):
            return line.strip().split("=", 1)[1].strip().strip('"').strip("'")
    raise SystemExit("缺少 TMDB_API_KEY（环境变量或 config.env）")


def load_cache():
    if os.path.isfile(CACHE):
        try:
            return {str(k): v for k, v in json.load(open(CACHE, encoding="utf-8")).items()}
        except Exception:
            pass
    return {}


def save_cache(cache):
    try:
        json.dump(cache, open(CACHE, "w", encoding="utf-8"), ensure_ascii=False)
    except Exception:
        pass


def fetch_credits(session, key, tid):
    """拉单部剧的中文 credits：返回 (cast名列表, 导演名列表)。失败返回 (None, None)。"""
    url = API + "/tv/" + str(tid)
    p = {"api_key": key, "language": "zh-CN", "append_to_response": "credits"}
    for attempt in range(3):
        try:
            r = session.get(url, params=p, timeout=25)
            if r.status_code == 200:
                d = r.json()
                cast = []
                for x in (d.get("credits") or {}).get("cast") or []:
                    nm = str(x.get("name") or "").strip()
                    ch = str(x.get("character") or "").strip().lower()
                    if not nm or ch in SELF_CHARS or x.get("order", 99) is None:
                        continue
                    if nm not in cast:
                        cast.append(nm)
                directors = [str(x.get("name") or "").strip()
                             for x in (d.get("created_by") or []) if x.get("name")]
                return cast[:MAX_PEOPLE_PER_SHOW], directors[:6]
            if r.status_code == 429:
                time.sleep(2 + attempt * 3)
                continue
            return None, None
        except Exception:
            time.sleep(1 + attempt)
    return None, None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--limit", type=int, default=0, help="只处理前 N 部（冒烟测试）")
    args = ap.parse_args()
    key = load_key()
    if not os.path.isfile(WORKS):
        raise SystemExit("缺少 works_tv.json：" + WORKS)
    works = json.load(open(WORKS, encoding="utf-8"))
    items = works.get("items") or []
    ids = [int(m["id"]) for m in items if m.get("id")]
    if args.limit:
        ids = ids[:args.limit]
    print(f"剧集演员图：共 {len(ids)} 部待抓 credits", flush=True)

    cache = load_cache()
    session = requests.Session()
    t0 = time.time()
    new = 0
    for i, tid in enumerate(ids, 1):
        k = str(tid)
        if k in cache:
            continue
        cast, directors = fetch_credits(session, key, tid)
        cache[k] = {"cast": cast or [], "dir": directors or []}
        new += 1
        if i % 200 == 0:
            print(f"  credits {i}/{len(ids)}（新抓 {new}）", flush=True)
            save_cache(cache)
    save_cache(cache)
    print(f"credits 抓取完成：新增 {new}，耗时 {time.time()-t0:.0f}s", flush=True)

    # 只保留在入库剧集里出现过的影人：人名 → 下标
    valid = set(ids)
    name_index, names, roles = {}, [], []
    show_people = {}
    for tid in ids:
        rec = cache.get(str(tid)) or {}
        ppl = []
        for nm in (rec.get("dir") or []) + (rec.get("cast") or []):
            nm = str(nm).strip()
            if not nm:
                continue
            if nm not in name_index:
                name_index[nm] = len(names)
                names.append(nm)
                roles.append("导演" if nm in (rec.get("dir") or []) else "演员")
            pi = name_index[nm]
            if pi not in ppl:
                ppl.append(pi)
        if ppl:
            show_people[tid] = ppl[:MAX_PEOPLE_PER_SHOW]

    # 人 → 作品（保留出现≥1 部；共现需要≥2 作品，故不过滤单部）
    person_shows = collections.defaultdict(list)
    for tid, ppl in show_people.items():
        for pi in ppl:
            person_shows[pi].append(tid)
    pm = [sorted(set(person_shows.get(i) or []))[:MAX_SHOWS_PER_PERSON]
          for i in range(len(names))]

    # 共现相似影人
    pair = collections.Counter()
    for ppl in show_people.values():
        for a in range(len(ppl)):
            for b in range(a + 1, len(ppl)):
                x, y = ppl[a], ppl[b]
                pair[(x, y) if x < y else (y, x)] += 1
    sim = [[] for _ in names]
    for (a, b), n in pair.items():
        if n < MIN_COOCCUR:
            continue
        sim[a].append((n, b))
        sim[b].append((n, a))
    sim = [[b for _, b in sorted(xs, reverse=True)[:MAX_SIM]] for xs in sim]

    # 剧集质量门槛（剧集库无 q 分位，用 vote_avg 反推同口径：base/high）
    qs = sorted(float(m.get("vote_avg") or 0) / 10.0 for m in items
                if float(m.get("vote_avg") or 0) > 0)
    th = {}
    if qs:
        n = len(qs)
        th = {"tv": {"base": round(qs[int(n * 0.30)], 4),
                     "high": round(qs[int(n * 0.60)], 4)}}

    out = {
        "meta": {"people": len(names), "shows": len(show_people),
                 "pairs": sum(len(x) for x in sim),
                 "rule": "cooccur>=%d" % MIN_COOCCUR,
                 "source": "TMDB /tv/{id} credits (zh-CN)"},
        "pn": names, "pr": roles, "pm": pm, "mp": show_people,
        "sim": sim, "th": th,
    }
    text = json.dumps(out, ensure_ascii=False, separators=(",", ":"))
    with open(OUT, "w", encoding="utf-8") as fh:
        fh.write(text)
    print(f"tv_rec_graph: {len(text.encode('utf-8'))/1048576:.2f} MB, "
          f"people={len(names)}, shows={len(show_people)}, pairs={out['meta']['pairs']} -> {OUT}")


if __name__ == "__main__":
    main()
