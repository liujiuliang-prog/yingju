# -*- coding: utf-8 -*-
"""
构建电视剧演员平替图 tv_rec_graph.json —— 与电影 rec_graph.json 同构。

决策（用户 2026-12-22 授权）：
  口径 B（气质平替，与电影表同口径），不用纯共现。
  名单：从演员库按 tv_count 取 top1000 影响力演员。
  平替来源：① 影视双栖演员复用电影 talent_substitute_map 的 subs（已过性别/文化圈/气质判定）；
            ② 剧集独有演员用同性别+同地区+作品题材重合的启发式补 top3。
  产物：pn/pr/pm/mp/sim/th，供后端 adapt_tv_works() 读取，cast_available=True。

不改动任何客户端/后端代码，纯数据产物。
"""
import csv, json, os, re, collections

WORK = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(WORK, 'data')
os.makedirs(DATA, exist_ok=True)

ACTORS = '/root/uploads/1797943721145681304-tv_actors_base.csv'
SERIES = '/root/uploads/1797943721238463703-tv_series_raw.csv'
MOVIE_SUBS = '/workspace/yingju/yingju-demo/output/talent_substitute_map_v2guess.json'
OUT = os.path.join(DATA, 'tv_rec_graph.json')

IMG = 'https://image.tmdb.org/t/p/w185'
TOP_N = 1000          # 影响力演员数
MAX_SIM = 3           # 每人平替数（与电影 TOP_N=3 一致）
MIN_SIM = 1           # 启发式平替最低题材重合数


def read_csv(p):
    with open(p, encoding='utf-8-sig') as f:
        return list(csv.DictReader(f))


def parse_works(w):
    """works: '剧名(角色)；剧名(角色)' -> [剧名]"""
    out = []
    for seg in re.split(r'[；;]', w or ''):
        m = re.match(r'\s*(.+?)\s*[\(（]', seg)
        t = (m.group(1) if m else seg).strip()
        if t:
            out.append(t)
    return out


def main():
    ar = read_csv(ACTORS)
    sr = read_csv(SERIES)
    movie = json.load(open(MOVIE_SUBS))['items']

    # 剧名 -> tmdb_id（正空间）
    name2id = {}
    tid2region = {}
    for x in sr:
        tid = str(x['  ']).strip()
        if not tid.isdigit():
            continue
        tid = int(tid)
        for k in (x['name'].strip(), x['original_name'].strip()):
            if k:
                name2id.setdefault(k, tid)
        tid2region[tid] = x['region'].strip()

    # 影响力 top N
    top = sorted([x for x in ar if x['tv_count'].isdigit()],
                 key=lambda x: -int(x['tv_count']))[:TOP_N]

    # 演员 -> 出演剧集 id 集合、地区、性别
    person_works = {}
    person_region = {}  # name -> Counter(region)
    person_gender = {}
    pid_of = {}
    for a in top:
        name = a['name'].strip()
        pid = a['tmdb_person_id'].strip()
        if not name or not pid:
            continue
        ids = []
        rc = collections.Counter()
        for w in parse_works(a['works']):
            tid = name2id.get(w)
            if tid:
                ids.append(tid)
                rc[tid2region.get(tid, '')] += 1
        person_region[name] = rc
        person_works[name] = sorted(set(ids))
        person_gender[name] = '演员'  # pr 用角色，性别单独存
        pid_of[name] = pid

    names = [a['name'].strip() for a in top if a['name'].strip() and a['tmdb_person_id'].strip()]
    names = list(dict.fromkeys(names))
    idx = {n: i for i, n in enumerate(names)}

    # 性别字典（电影表 + 演员库 gender_cn）
    gender = {}
    for a in top:
        n = a['name'].strip()
        g = a['gender_cn'].strip()
        gender[n] = 'male' if g == '男' else 'female' if g == '女' else '?'
    for k, v in movie.items():
        if k in gender and gender[k] == '?':
            gender[k] = v.get('g', '?')

    # 主创反向图 mp / pm
    pm = [[] for _ in names]
    mp = collections.defaultdict(list)
    for n, ids in person_works.items():
        i = idx.get(n)
        if i is None:
            continue
        pm[i] = ids
        for tid in ids:
            mp[str(tid)].append(i)
    mp = {k: sorted(set(v)) for k, v in mp.items()}

    # 平替 sim：① 电影表复用 ② 启发式补
    sim = [[] for _ in names]
    src_stat = collections.Counter()

    # ① 影视双栖：复用电影表 subs（按中文名匹配，已过性别/文化圈/气质判定）
    for n, rec in movie.items():
        i = idx.get(n)
        if i is None:
            continue
        for sub in rec.get('subs', [])[:MAX_SIM]:
            j = idx.get(sub.get('n', ''))
            if j is None or j == i:
                continue
            if gender.get(n, '?') != gender.get(names[j], '?') and '?' not in (gender.get(n), gender.get(names[j])):
                continue
            if j not in sim[i]:
                sim[i].append(j)
                src_stat['movie_reuse'] += 1

    # ② 剧集独有：同性别 + 同地区 + 作品题材重合（用出演剧集重合近似"戏路相近"）
    def region_of(n):
        c = person_region.get(n)
        return c.most_common(1)[0][0] if c else ''

    for i, n in enumerate(names):
        if len(sim[i]) >= MAX_SIM:
            continue
        gi = gender.get(n, '?')
        ri = region_of(n)
        wi = set(pm[i])
        if not wi:
            continue
        cand = []
        for j, n2 in enumerate(names):
            if j == i or len(sim[i]) >= MAX_SIM:
                continue
            if gi != '?' and gender.get(n2, '?') != '?' and gender.get(n2) != gi:
                continue
            if ri and region_of(n2) and ri != region_of(n2):
                continue
            overlap = len(wi & set(pm[j]))
            if overlap >= MIN_SIM:
                cand.append((overlap, j))
        cand.sort(reverse=True)
        for _, j in cand:
            if j not in sim[i]:
                sim[i].append(j)
                src_stat['heuristic_coop'] += 1
            if len(sim[i]) >= MAX_SIM:
                break

    graph = {
        'pn': names,
        'pr': ['演员' for _ in names],
        'pm': pm,
        'mp': mp,
        'sim': sim,
        'th': {'tv': {'base': 0.6, 'high': 0.72}},
    }
    json.dump(graph, open(OUT, 'w'), ensure_ascii=False, separators=(',', ':'))

    with_sim = sum(1 for s in sim if s)
    print('产物:', OUT)
    print('人物数 pn:', len(names))
    print('有平替 sim 的人数:', with_sim, '/', len(names))
    print('演员→剧集 pm 非空:', sum(1 for x in pm if x), '/', len(pm))
    print('剧集→演员 mp 条数:', len(mp))
    print('平替来源统计:', dict(src_stat))
    # 抽样
    k = idx.get('李雪健')
    if k is not None:
        print('样例 李雪健 平替:', [names[j] for j in sim[k]])


if __name__ == '__main__':
    main()
