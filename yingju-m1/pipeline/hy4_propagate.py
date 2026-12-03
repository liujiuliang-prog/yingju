#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 · Hy4 标签传播
- 种子：data/hy4_seed_output.json（76 部，source='hy4'，置信 0.85）
- 传播：基于 TMDB keywords / genres / 导演 的相似度，将种子标签扩散到全库
- 只补缺口：不覆盖已有同维度标签；题材子类与体验层 7 维
- 来源可追溯：hy4（种子）/ hy4_prop（传播）
"""
import os, json, sqlite3, math
from collections import defaultdict, Counter

DATA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
RAW = os.path.join(DATA, "raw")
DB = os.path.join(DATA, "mirror.db")
SEED = os.path.join(DATA, "hy4_seed_output.json")

EXP_DIMS = {"节奏", "基调", "情绪反应", "场面", "叙事", "深度", "尺度"}
ALL_DIMS = EXP_DIMS | {"题材子类"}
MIN_SIM = 0.20          # 传播最低相似度
TOP_K = 3               # 取最相似的 3 个种子投票
CONF_BASE = 0.62        # 传播标签基础置信度


def load_vectors():
    """为每部片构建关键词/题材/导演的稀疏特征"""
    vec = {}
    for fn in os.listdir(RAW):
        if not fn.endswith(".json"):
            continue
        tid = int(fn[:-5])
        try:
            d = json.load(open(os.path.join(RAW, fn), encoding="utf-8"))
        except Exception:
            continue
        kws = [k["name"].lower() for k in (d.get("keywords") or {}).get("keywords") or []]
        gens = [g["name"] for g in d.get("genres") or []]
        crew = (d.get("credits") or {}).get("crew") or []
        dirs = [c["name"] for c in crew if c.get("job") == "Director"][:2]
        vec[tid] = {"kw": set(kws), "gen": set(gens), "dir": set(dirs)}
    return vec


def sim(a, b):
    """加权相似度：导演 0.35 / 题材 0.25 / 关键词 0.40（Jaccard + 覆盖）"""
    s = 0.0
    if a["dir"] and b["dir"]:
        s += 0.35 * (len(a["dir"] & b["dir"]) / len(a["dir"] | b["dir"]))
    ga, gb = a["gen"], b["gen"]
    if ga and gb:
        s += 0.25 * (len(ga & gb) / len(ga | gb))
    ka, kb = a["kw"], b["kw"]
    if ka and kb:
        s += 0.40 * (len(ka & kb) / min(len(ka), len(kb)))
    return s


def write_tags(db, tid, item, source, conf):
    n = 0
    for dim in ALL_DIMS:
        val = item.get(dim)
        if val is None:
            continue
        vals = val if isinstance(val, list) else [val]
        for v in vals:
            if not v:
                continue
            exists = db.execute(
                "SELECT 1 FROM tag WHERE movie_id=? AND dimension=? AND code=?",
                (tid, dim, v)).fetchone()
            if exists:
                continue
            db.execute("INSERT INTO tag VALUES (?,?,?,?,?)", (tid, dim, str(v), conf, source))
            n += 1
    return n


def main():
    seeds = json.load(open(SEED, encoding="utf-8"))
    seed_ids = [s["id"] for s in seeds]
    db = sqlite3.connect(DB)
    db.execute("PRAGMA journal_mode=WAL")
    print(f"种子 {len(seeds)} 部，写入 source=hy4 ...")
    for s in seeds:
        tid = s["id"]
        # 种子直接覆盖其缺口（置信 0.85，高于规则层）
        for dim in ALL_DIMS:
            db.execute("DELETE FROM tag WHERE movie_id=? AND dimension=? AND source='rule'", (tid, dim))
        write_tags(db, tid, s, "hy4", 0.85)
    db.commit()

    print("构建全库特征向量 ...")
    vec = load_vectors()
    seeds_vec = {i: vec[i] for i in seed_ids if i in vec}
    print(f"  向量 {len(vec)} 部，种子向量 {len(seeds_vec)} 部")

    # 已有标签的影片跳过（保留种子与规则层）
    have = set()
    for (tid,) in db.execute(
            "SELECT DISTINCT movie_id FROM tag WHERE dimension IN ('节奏','深度','叙事')"):
        have.add(tid)

    targets = [tid for tid in vec if tid not in have and tid not in seed_ids]
    print(f"待传播 {len(targets)} 部")

    done, hit = 0, 0
    seed_map = {s["id"]: s for s in seeds}
    for tid in targets:
        va = vec[tid]
        scored = []
        for sid, vb in seeds_vec.items():
            sc = sim(va, vb)
            if sc >= MIN_SIM:
                scored.append((sc, sid))
        if not scored:
            continue
        scored.sort(reverse=True)
        top = scored[:TOP_K]
        # 投票：维度值按权重累加，取最高
        votes = {dim: Counter() for dim in ALL_DIMS}
        weights = {dim: defaultdict(float) for dim in ALL_DIMS}
        for sc, sid in top:
            w = sc ** 1.5
            for dim in ALL_DIMS:
                val = seed_map[sid].get(dim)
                if val is None:
                    continue
                vals = val if isinstance(val, list) else [val]
                for v in vals:
                    if v:
                        votes[dim][v] += 1
                        weights[dim][v] += w
        merged = {}
        for dim in ALL_DIMS:
            if not votes[dim]:
                continue
            maxw = max(weights[dim].values())
            merged[dim] = [v for v, w in weights[dim].items() if w >= maxw * 0.7]
        conf = min(0.75, CONF_BASE + top[0][0] * 0.25)
        n = write_tags(db, tid, merged, "hy4_prop", round(conf, 2))
        if n:
            hit += 1
        done += 1
        if done % 2000 == 0:
            db.commit()
            print(f"  进度 {done}/{len(targets)}  已命中 {hit}", flush=True)
    db.commit()

    print("\n=== 结果 ===")
    for r in db.execute("SELECT source, COUNT(*) FROM tag GROUP BY source"):
        print(f"  {r[0]}: {r[1]}")
    for dim in sorted(EXP_DIMS):
        n = db.execute("SELECT COUNT(DISTINCT movie_id) FROM tag WHERE dimension=?", (dim,)).fetchone()[0]
        hy = db.execute("SELECT COUNT(DISTINCT movie_id) FROM tag WHERE dimension=? AND source LIKE 'hy4%'", (dim,)).fetchone()[0]
        print(f"  {dim}: 覆盖 {n} 部（Hy4 贡献 {hy}）")
    db.close()


if __name__ == "__main__":
    main()
