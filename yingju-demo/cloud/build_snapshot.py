#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 云端快照构建器

把 engine.py 中所有「请求时重计算」前置到构建期：
  1. 影片主表 + 预计算字段（归一片名 / 题材集合 / 评分 / 年代）
  2. 标签字典（推荐打分用）
  3. 人物倒排索引（搜索用）
  4. 冷启动题库
  5. 全局 facets + 筛选元数据
  6. 推荐候选池（每域 Top-N，供 Workers 10ms CPU 内完成宫格打分）

产物：cloud/snapshot/*.json（gzip 可选，产物直接上传 R2）
运行期 worker.py 只读这些文件，不再加载 82MB SQLite。
"""
import os, sys, json, gzip, math, unicodedata, re, argparse, collections

HERE = os.path.dirname(os.path.abspath(__file__))
DEMO = os.path.dirname(HERE)
sys.path.insert(0, DEMO)

from engine import DIM_EXPERIENCE, DIM_WEIGHT, DOMAIN_NAME  # noqa: E402

MIRROR = os.path.join(DEMO, "..", "yingju-m1", "data", "mirror.db")
OUT = os.path.join(HERE, "snapshot")

POOL_PER_DOMAIN = 150   # 每域推荐候选数，6 域共 900 部（宫格只需 12）
SEARCH_LIMIT = 24

# Demo 精简：快照只收 TMDB 评分 >= 此值的影片；原库 mirror.db 不受影响。
# 想恢复全量时设 SNAPSHOT_MIN_VOTE=0 即可。
MIN_VOTE = float(os.environ.get("SNAPSHOT_MIN_VOTE", "7.0"))


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


def decade_of(year):
    if not year:
        return None
    if year < 1980:
        return "1980s前"
    return f"{year // 10 * 10}s"


def jdump(obj, name, gz=True):
    raw = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    path = os.path.join(OUT, name + ".json")
    with open(path, "wb") as f:
        f.write(raw)
    if gz:
        with gzip.open(path + ".gz", "wb", compresslevel=9) as f:
            f.write(raw)
    print(f"  {name}: {len(raw)/1048576:.2f} MB"
          + (f" -> {os.path.getsize(path+'.gz')/1048576:.2f} MB gz" if gz else ""))
    return raw


def build():
    import sqlite3
    db = sqlite3.connect(f"file:{MIRROR}?mode=ro&immutable=1", uri=True)
    db.row_factory = sqlite3.Row

    # ---------- 1. 影片主表（Demo 门槛过滤） ----------
    cols = ("tmdb_id, title_cn, title_orig, year, domain, vote_avg, vote_count, "
            "douban_score, poster_path, genres, runtime, overview, quality_tier")
    catalog = []
    for r in db.execute(f"SELECT {cols} FROM movie WHERE COALESCE(vote_avg,0) >= ?", (MIN_VOTE,)):
        m = dict(r)
        m["_n_cn"] = norm(m["title_cn"])
        m["_n_orig"] = norm(m["title_orig"])
        m["_gs"] = sorted(json.loads(m["genres"] or "[]"))
        m["_score"] = m["douban_score"] or m["vote_avg"] or 0
        m["_dec"] = decade_of(m["year"])
        catalog.append(m)
    by_id = {m["tmdb_id"]: m for m in catalog}
    allowed = set(by_id)   # 派生数据只保留入选影片，避免孤立 id
    print(f"  Demo 门槛 TMDB >= {MIN_VOTE}：入选 {len(catalog)} 部", flush=True)
    jdump(catalog, "catalog")

    # 1a. 精简影片表（去掉 overview 长文本，供筛选/搜索；约 4MB）
    keep = ("tmdb_id", "title_cn", "title_orig", "year", "domain", "vote_avg", "vote_count",
            "douban_score", "poster_path", "genres", "runtime", "quality_tier",
            "_n_cn", "_n_orig", "_gs", "_score", "_dec")
    jdump({"items": [{k: m.get(k) for k in keep} for m in catalog]}, "light")

    # 1b. 倒排索引（把全表扫描变成集合交集）
    inv_genre, inv_dim, inv_dec, inv_score = {}, {}, {}, {}
    for m in catalog:
        mid = m["tmdb_id"]
        for g in m["_gs"]:
            inv_genre.setdefault(g, []).append(mid)
        if m["_dec"]:
            inv_dec.setdefault(m["_dec"], []).append(mid)
        s = m["_score"] or 0
        for band in (f"{int(s//10*10):02d}", f"{int(s//5*5):02d}"):
            inv_score.setdefault(band, []).append(mid)
    for t in db.execute("SELECT movie_id, dimension, code FROM tag"):
        if t["movie_id"] in allowed:
            inv_dim.setdefault(t["dimension"] + "|" + t["code"], []).append(t["movie_id"])
    # 归一片名 → id（精确匹配）；2 字前缀 → id（包含匹配先粗筛，限制每条 40 部防爆体积）
    name_exact, name_p2 = {}, {}
    for m in catalog:
        mid = m["tmdb_id"]
        for key in (m["_n_cn"], m["_n_orig"]):
            if not key:
                continue
            name_exact.setdefault(key, []).append(mid)
            if len(key) >= 2 and len(name_p2.get(key[:2], [])) < 40:
                name_p2.setdefault(key[:2], []).append(mid)
    jdump({"genre": inv_genre, "dim": inv_dim, "dec": inv_dec,
           "score": inv_score, "name_exact": name_exact, "name_p2": name_p2}, "index")

    # ---------- 2. 标签 ----------
    tags = {}
    for t in db.execute("SELECT movie_id, dimension, code FROM tag"):
        if t["movie_id"] not in allowed:
            continue
        tags.setdefault(t["movie_id"], {}).setdefault(t["dimension"], []).append(t["code"])
    jdump(tags, "tags")

    # ---------- 3. 人物倒排 ----------
    dirs, casts = {}, {}
    for p in db.execute("SELECT movie_id, role, name, ord FROM people ORDER BY ord"):
        if p["movie_id"] not in allowed:
            continue
        if p["role"] == "director":
            dirs.setdefault(p["name"], []).append(p["movie_id"])
        elif p["role"] == "cast":
            casts.setdefault(p["name"], []).append(p["movie_id"])
    people = {}
    for name, mids in dirs.items():
        people[name] = {"r": "导演", "m": mids[:60]}
    for name, mids in casts.items():
        if name in people:
            continue
        people[name] = {"r": "演员", "m": mids[:60]}
    jdump(people, "people")

    # ---------- 4. 冷启动 ----------
    cold = [dict(r) for r in db.execute(
        "SELECT tmdb_id, title, year, domain, batch_no FROM coldstart_item")]
    coldout = []
    for r in cold:
        if r["tmdb_id"] not in allowed:
            continue
        m = by_id.get(r["tmdb_id"])
        coldout.append({
            "id": r["tmdb_id"], "title": r["title"], "year": r["year"],
            "domain": r["domain"],
            "domain_name": DOMAIN_NAME.get(r["domain"], ""),
            "poster": f"/posters/w342/{m['poster_path'].replace('/', '_')}" if m and m["poster_path"] else None,
        })
    jdump(coldout, "coldstart", gz=False)

    # ---------- 5. 元数据 + 全局 facets ----------
    exp, exp_n = {}, {}
    for dim in DIM_EXPERIENCE:
        # 用过滤后的 tags 字典统计，保证与入选影片一致
        cnt = collections.Counter()
        for td in tags.values():
            for code in td.get(dim, []):
                cnt[code] += 1
        vals = [{"code": c, "n": n} for c, n in cnt.most_common()]
        if vals:
            exp[dim] = vals
            exp_n[dim] = sum(1 for td in tags.values() if td.get(dim))
    gdist = {}
    for m in catalog:
        for g in m["_gs"]:
            gdist["题材|" + g] = gdist.get("题材|" + g, 0) + 1
        gdist["域|" + str(m["domain"])] = gdist.get("域|" + str(m["domain"]), 0) + 1
        if m["_dec"]:
            gdist["年代|" + m["_dec"]] = gdist.get("年代|" + m["_dec"], 0) + 1
    subdist = {}
    for t in db.execute("SELECT movie_id, code FROM tag WHERE dimension='题材子类'"):
        if t["movie_id"] in allowed:
            subdist[t["code"]] = subdist.get(t["code"], 0) + 1
    meta = {
        "domains": [{"id": k, "name": v} for k, v in DOMAIN_NAME.items()],
        "decades": ["1980s前", "1980s", "1990s", "2000s", "2010s", "2020s"],
        "experience": exp, "counts": exp_n,
        "gdist": gdist, "subdist": subdist,
        "total": len(catalog),
    }
    jdump(meta, "meta")

    # ---------- 6. 推荐候选池（预计算静态质量分） ----------
    def static_score(m):
        conf = min(1.0, math.log10(max(m["vote_count"] or 10, 10)) / 3.6)
        quality = min(max(((m["vote_avg"] or 0) - 6.5) / 2.0, 0), 1)
        if m["douban_score"]:
            quality = max(quality, min((m["douban_score"] - 6.0) / 3.0, 1))
        return round(0.62 * conf + 0.38 * quality, 4)

    pools = {}
    for d in DOMAIN_NAME:
        cands = [m for m in catalog if m["domain"] == d and (m["vote_count"] or 0) >= 150
                 and "纪录片" not in m["_gs"] and "音乐歌舞" not in m["_gs"]]
        cands.sort(key=lambda m: -static_score(m))
        pools[str(d)] = [{
            "id": m["tmdb_id"], "s": static_score(m),
            "t": m["_gs"], "tags": tags.get(m["tmdb_id"], {}),
        } for m in cands[:POOL_PER_DOMAIN]]
    jdump(pools, "pools")

    db.close()
    print(f"\n快照完成，产物目录：{OUT}")


if __name__ == "__main__":
    build()
