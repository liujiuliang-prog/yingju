"""构建推荐算法 v2 专用图谱快照 rec_graph.json。

设计书《推荐算法与召回策略设计书 v1.0》需要：
  - 策略 A：从点名影片提取导演/主演 → light 快照没有 credits，people.json 只有
    「影人 → 作品」正向映射，这里反转为「作品 → 影人」。
  - 策略 B：相似影人（共同合作 ≥2 次）→ 离线共现计算，避免 Worker 实时算。
  - 策略 C/D：分圈质量门槛 → 按语区 q 分位数预计算。

产出 cloud/snapshot/rec_graph.json，由 kv_upload.py 上传 KV。
只保留在 light 中有对应作品的影人，避免图谱膨胀。
"""

import collections
import json
import os
import time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
MAX_FILMS_PER_PERSON = 60      # 与 worker 里 fav_people_movies 的 [:60] 对齐
MAX_PEOPLE_PER_FILM = 24       # 单片最多保留的主创数，控制图谱体积
MIN_COOCCUR = 2                # 设计书：共同合作 ≥2 次才算相似影人
MAX_SIM = 12                   # 每个影人最多保留 12 个相似影人


def load(name):
    with open(os.path.join(SNAP, name + ".json"), encoding="utf-8") as fh:
        return json.load(fh)


def main():
    t0 = time.time()
    light = load("light")["items"]
    valid_ids = {int(m["tmdb_id"]) for m in light}
    people = load("people")

    # 1) 影人白名单：至少 2 部有效作品，避免单部小角色污染共现
    names, roles, person_movies = [], [], []
    name_index = {}
    for name, rec in people.items():
        mids = [int(x) for x in (rec.get("m") or [])[:MAX_FILMS_PER_PERSON]
                if int(x) in valid_ids]
        if len(mids) < 2:
            continue
        name_index[name] = len(names)
        names.append(name)
        roles.append("导演" if "导演" in str(rec.get("r") or "") else "演员")
        person_movies.append(mids)

    # 2) 反转为 作品 → 影人索引
    movie_people = collections.defaultdict(list)
    for pi, mids in enumerate(person_movies):
        for mid in mids:
            movie_people[mid].append(pi)
    movie_people = {mid: pis[:MAX_PEOPLE_PER_FILM]
                    for mid, pis in movie_people.items() if pis}

    # 3) 共现：两影人在同一部作品中出现即 +1，≥2 次才算相似
    pair = collections.Counter()
    for pis in movie_people.values():
        if len(pis) < 2:
            continue
        for i in range(len(pis)):
            for j in range(i + 1, len(pis)):
                a, b = pis[i], pis[j]
                pair[(a, b) if a < b else (b, a)] += 1
    sim = [[] for _ in names]
    for (a, b), n in pair.items():
        if n < MIN_COOCCUR:
            continue
        sim[a].append((n, b))
        sim[b].append((n, a))
    sim = [[b for _, b in sorted(xs, reverse=True)[:MAX_SIM]] for xs in sim]

    # 4) 分圈质量门槛：按语区 q 分位数（设计书的豆瓣/Filmarks/Watcha/IMDb
    #    分圈门槛在本地数据里没有全覆盖，统一分 q 是等价的同圈相对质量分）。
    by_pool = collections.defaultdict(list)
    for m in light:
        q = float(m.get("q") or 0)
        if q > 0:
            by_pool[m.get("pool") or "en_other"].append(q)
    threshold = {}
    for pool, qs in by_pool.items():
        qs.sort()
        n = len(qs)
        threshold[pool] = {
            "base": round(qs[int(n * 0.30)], 4),   # 常规推荐门槛：同圈前 70%
            "high": round(qs[int(n * 0.60)], 4),   # 小众高分门槛：同圈前 40%
        }

    out = {
        "meta": {
            "date": time.strftime("%Y-%m-%d"),
            "people": len(names), "movies": len(movie_people),
            "pairs": sum(len(x) for x in sim),
            "rule": "cooccur>=%d" % MIN_COOCCUR,
        },
        "pn": names,
        "pr": roles,
        "pm": person_movies,
        "mp": movie_people,
        "sim": sim,
        "th": threshold,
    }
    text = json.dumps(out, ensure_ascii=False, separators=(",", ":"))
    path = os.path.join(SNAP, "rec_graph.json")
    with open(path, "w", encoding="utf-8") as fh:
        fh.write(text)
    print("rec_graph: %.2f MB, people=%d, movies=%d, sim_pairs=%d, %.1fs -> %s" % (
        len(text.encode("utf-8")) / 1024 / 1024, len(names), len(movie_people),
        out["meta"]["pairs"], time.time() - t0, path))
    print("thresholds:", json.dumps(threshold, ensure_ascii=False))


if __name__ == "__main__":
    main()
