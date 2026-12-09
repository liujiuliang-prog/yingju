#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 增量扩容（15.5k -> ~21k），保护既有数据
原则：只 INSERT 新片及其标签，全程 INSERT OR IGNORE / 存在性检查，
     绝不 DROP / DELETE 任何已有 movie 与 tag 行。
步骤：
  1) 从 raw/*.json 找不在 movie 表的新片，六域判定 + 6.2/40 门槛（豆瓣对齐片豁免）
  2) 插入 movie + 结构层标签（题材/年代/片长/热度）
  3) 规则层子类/体验层标签（复用 tagging_rules.SUBCAT/EXP_RULES）
  4) Hy4 种子相似度传播（复用 hy4_propagate.sim，仅新片）
"""
import sys, os, json, sqlite3, collections
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_mirror as BM
import tagging_rules as TR
import hy4_propagate as HP

DATA = BM.DATA_DIR
RAW = BM.RAW_DIR
MIRROR_DB = os.path.join(DATA, "mirror.db")
DOUBAN_DB = os.path.join(DATA, "douban.db")
SEED = HP.SEED

TH_VA, TH_VC = 6.2, 40

def face_of(d):
    kws = [k["name"].lower() for k in (d.get("keywords") or {}).get("keywords") or []]
    gen = [g["name"] for g in d.get("genres") or []]
    crew = (d.get("credits") or {}).get("crew") or []
    dirs = [c["name"] for c in crew if c.get("job") == "Director"][:2]
    return {"kw": set(kws), "gen": set(gen), "dir": set(dirs)}

def main():
    mirror = sqlite3.connect(MIRROR_DB)
    mirror.execute("PRAGMA journal_mode=WAL")
    douban = sqlite3.connect(DOUBAN_DB)

    # 豆瓣对齐分（high/medium）
    db_score = {}
    for did, tid, tier in douban.execute(
            "SELECT douban_id,tmdb_id,tier FROM douban_align WHERE tmdb_id>0 AND tier IN ('high','medium')"):
        row = douban.execute("SELECT rating FROM douban_pool WHERE douban_id=?", (did,)).fetchone()
        if row: db_score[tid] = row[0]
    douban.close()

    existing = {r[0] for r in mirror.execute("SELECT tmdb_id FROM movie")}
    print(f"现有 movie {len(existing)} 部，开始扫描 raw ...", flush=True)

    new_info = {}
    movie_rows = []
    stat = collections.Counter()
    for fn in os.listdir(RAW):
        if not fn.endswith(".json"): continue
        tid = int(fn[:-5])
        if tid in existing: continue
        try:
            d = json.load(open(os.path.join(RAW, fn), encoding="utf-8"))
        except Exception:
            stat["parse_fail"] += 1; continue
        if not d.get("id"): continue
        pcs = d.get("production_countries") or []
        # origin_country 优先；缺失/无法归属时才回退 production_countries
        origin = d.get("origin_country") or []
        domain = None
        for cc in origin:
            domain = BM.DOMAIN_MAP.get(cc)
            if domain: break
        if domain is None:
            for pc in pcs:
                domain = BM.DOMAIN_MAP.get(pc["iso_3166_1"])
                if domain: break
        if domain is None:
            stat["domain_excluded"] += 1; continue
        va = d.get("vote_average") or 0
        vc = d.get("vote_count") or 0
        ds = db_score.get(tid)
        tmdb_pass = va >= TH_VA and vc >= TH_VC
        if not tmdb_pass and ds is None:
            stat["threshold_excluded"] += 1; continue
        if not tmdb_pass: stat["douban_only"] += 1
        else: stat["tmdb_pass"] += 1
        year = int((d.get("release_date") or "0000")[:4] or 0)
        qtier = 1 if (va >= 7.0 or (ds or 0) >= 7.0) else 0
        overview = (d.get("overview") or d.get("overview_en") or "").strip()
        genres = []
        for g in d.get("genres") or []:
            name = BM.GENRE_MAP.get(g["id"])
            if name and name not in genres: genres.append(name)
        movie_rows.append((tid, tid, d.get("title"), d.get("original_title"), year or None,
            d.get("release_date"), domain, d.get("runtime") or 0, va, vc, ds,
            ("2025" if ds else None), qtier, overview, d.get("poster_path"),
            json.dumps(genres, ensure_ascii=False)))
        new_info[tid] = {"genres": genres, "year": year, "runtime": d.get("runtime") or 0,
                         "vc": vc, "face": face_of(d)}
    print(f"扫描完成：新片 {len(movie_rows)} 部，排除统计 {dict(stat)}", flush=True)

    # 1) 插入 movie
    mirror.executemany(
        "INSERT OR IGNORE INTO movie VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,datetime('now'))",
        movie_rows)
    mirror.commit()
    print(f"movie 插入完成，当前 {mirror.execute('SELECT COUNT(*) FROM movie').fetchone()[0]} 部", flush=True)

    # 2) 结构层标签
    tag_rows = []
    for tid, info in new_info.items():
        for g in info["genres"]:
            tag_rows.append((tid, "题材", g, 1.0, "rule"))
        dec = BM.decade(info["year"])
        if dec: tag_rows.append((tid, "年代", dec, 1.0, "rule"))
        rt = BM.runtime_tag(info["runtime"])
        if rt: tag_rows.append((tid, "片长", rt, 1.0, "rule"))
        tag_rows.append((tid, "热度", BM.heat_tag(info["vc"]), 1.0, "rule"))
    mirror.executemany("INSERT OR IGNORE INTO tag VALUES (?,?,?,?,?)", tag_rows)
    mirror.commit()
    print(f"结构层标签 {len(tag_rows)} 条", flush=True)

    # 3) 规则层子类 + 体验层（仅新片）
    rule_rows = []
    for fn in os.listdir(RAW):
        if not fn.endswith(".json"): continue
        tid = int(fn[:-5])
        if tid not in new_info: continue
        try:
            d = json.load(open(os.path.join(RAW, fn), encoding="utf-8"))
        except Exception:
            continue
        kws = " | ".join(k["name"].lower() for k in (d.get("keywords") or {}).get("keywords") or [])
        genre_names = set(new_info[tid]["genres"])
        subs = set()
        for gname in genre_names:
            for sub, pats in TR.SUBCAT.get(gname, {}).items():
                for p in pats:
                    if TR._kw_hit(p, kws) and sub not in subs:
                        subs.add(sub); break
                if len(subs) >= 2: break
            if len(subs) >= 2: break
        if len(subs) < 2:
            for gname, subs_map in TR.SUBCAT.items():
                if gname not in genre_names: continue
                for sub, pats in subs_map.items():
                    if sub in subs: continue
                    for p in pats:
                        if TR._kw_hit(p, kws): subs.add(sub); break
                    if len(subs) >= 2: break
                if len(subs) >= 2: break
        for s in subs:
            rule_rows.append((tid, "题材子类", s, 0.9, "rule"))
        for dim, levels in TR.EXP_RULES.items():
            hits = []
            for level, pats in levels.items():
                if not pats: continue
                if any(TR._kw_hit(p, kws) for p in pats): hits.append(level)
            limit = {"情绪反应": 3, "基调": 2, "叙事": 2}.get(dim, 1)
            for h in hits[:limit]:
                rule_rows.append((tid, dim, h, 0.85, "rule"))
    mirror.executemany("INSERT OR IGNORE INTO tag VALUES (?,?,?,?,?)", rule_rows)
    mirror.commit()
    print(f"规则层新增 {len(rule_rows)} 条", flush=True)

    # 4) Hy4 相似度传播（仅新片，种子向量从 raw 读）
    seeds = json.load(open(SEED, encoding="utf-8"))
    seed_map = {s["id"]: s for s in seeds}
    seeds_vec = {}
    for sid in seed_map:
        fp = os.path.join(RAW, f"{sid}.json")
        if os.path.exists(fp):
            try: seeds_vec[sid] = face_of(json.load(open(fp, encoding="utf-8")))
            except Exception: pass
    print(f"Hy4 种子 {len(seeds_vec)} 部向量就绪，对 {len(new_info)} 部新片传播 ...", flush=True)
    prop_rows, hit = [], 0
    for tid, info in new_info.items():
        va = info["face"]
        scored = []
        for sid, vb in seeds_vec.items():
            sc = HP.sim(va, vb)
            if sc >= HP.MIN_SIM: scored.append((sc, sid))
        if not scored: continue
        scored.sort(reverse=True)
        top = scored[:HP.TOP_K]
        votes = {dim: collections.Counter() for dim in HP.ALL_DIMS}
        weights = {dim: collections.defaultdict(float) for dim in HP.ALL_DIMS}
        for sc, sid in top:
            w = sc ** 1.5
            item = seed_map[sid]
            for dim in HP.ALL_DIMS:
                val = item.get(dim)
                if val is None: continue
                vals = val if isinstance(val, list) else [val]
                for v in vals:
                    if v:
                        votes[dim][v] += 1; weights[dim][v] += w
        merged = {}
        for dim in HP.ALL_DIMS:
            if not votes[dim]: continue
            mx = max(weights[dim].values())
            merged[dim] = [v for v, w in weights[dim].items() if w >= mx * 0.7]
        conf = round(min(0.75, HP.CONF_BASE + top[0][0] * 0.25), 2)
        # 存在性检查：同 movie+dimension+code 已有则跳过（保护规则层/其他来源）
        n = 0
        for dim, vals in merged.items():
            for v in vals:
                exists = mirror.execute(
                    "SELECT 1 FROM tag WHERE movie_id=? AND dimension=? AND code=?",
                    (tid, dim, v)).fetchone()
                if not exists:
                    prop_rows.append((tid, dim, str(v), conf, "hy4_prop")); n += 1
        if n: hit += 1
    mirror.executemany("INSERT OR IGNORE INTO tag VALUES (?,?,?,?,?)", prop_rows)
    mirror.commit()
    print(f"Hy4 传播覆盖 {hit} 部，新增 {len(prop_rows)} 条", flush=True)

    # 汇总
    print("\n=== 增量扩容完成 ===", flush=True)
    print("movie:", mirror.execute("SELECT COUNT(*) FROM movie").fetchone()[0], "部")
    print("tag:", dict(mirror.execute("SELECT source,COUNT(*) FROM tag GROUP BY source").fetchall()))
    for dom, n in mirror.execute("SELECT domain,COUNT(*) FROM movie GROUP BY domain ORDER BY domain"):
        print(f"  域{dom}: {n} 部")
    print("质量档:", dict(mirror.execute("SELECT quality_tier,COUNT(*) FROM movie GROUP BY quality_tier").fetchall()))
    mirror.close()

if __name__ == "__main__": main()
