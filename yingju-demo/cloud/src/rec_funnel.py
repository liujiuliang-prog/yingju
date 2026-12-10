#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""推荐算法 v1.3 · 五级漏斗无限流（设计书《推荐算法与召回策略设计书 v1.3》）

解决 v2 枯竭根因：v2 只从 938 部 pools.json 固定顺序取前 N，offset 不参与排序，
故换两三次即见底。v1.3 改为：
  * 候选来自全库 by_id（约 2.1 万部），不再依赖 pools.json 的 938 部切片；
  * 用「会话种子 + 确定性哈希抖动」给每部片一个稳定序位，cursor 是该序列的下标；
    同一会话内序位稳定（不因 exclude 变化而整体错位），不同会话换种子即全库换序；
  * 五级漏斗拼接成一个长序列：L1 精准 → L2 降维 → L2.5 审美 → L3 全库高分兜底
    → L5 美好回忆；L4 大冒险按每 10 部插 1 部独立穿插；
  * 曝光/不喜欢/标记只做「跳过」，不缩短序列，故序列长度≈全库，永不枯竭。

纯函数模块：只吃快照上下文与用户信号，不碰 KV/D1，便于本地回归。
"""

import collections
import re

# 与 rec_engine 一致的软标签维度（避免循环 import，此处重复声明）
SOFT_DIMS = ("暴力程度", "节奏", "氛围", "智力参与", "叙事结构", "情感基调")
L1_OVERLAP = 4
BIG_ADVENTURE_EVERY = 10     # L4：每 10 部插 1 部
AESTHETIC_EVERY = 20         # L2.5：每 20 部插 1–2 部
FUNNELS = ("L1", "L2", "L25", "L3", "L5")

# 审美池：把种子库 persona/status 映射到设计书的 Gaze_/Vibe_ 语义
_GAZE = {
    "Vibe_Charming": "风情万种", "Graceful": "优雅从容", "Elegant": "矜持高贵",
    "Vibe_Mature": "岁月沉淀", "Cool": "酷感疏离", "Tough": "硬朗力量",
    "Sunny": "明媚阳光", "Vibe_FanBase": "偶像气场", "Visual_VisualKei": "视觉系美形",
    "Rebel": "叛逆不羁", "Gloomy": "忧郁气质", "Comic": "轻松喜感",
}


# ---------------------------------------------------------------- 确定性工具
def _hash(s):
    """FNV-1a 32bit：纯 Python、跨进程稳定（Python 内置 hash 对 str 有随机盐，不能用）。"""
    h = 2166136261
    for ch in str(s):
        h ^= ord(ch)
        h = (h * 16777619) & 0xFFFFFFFF
    return h


def _jitter(seed, mid):
    return _hash(str(seed) + "|" + str(mid)) / 4294967295.0


def parse_cursor(cursor, uid=""):
    """cursor = '<seed8>.<n>'。空/非法 → 新会话种子，n=0。"""
    if cursor:
        m = re.match(r"^([0-9a-f]{1,8})\.(\d{1,7})$", str(cursor).strip())
        if m:
            return m.group(1), int(m.group(2))
    seed = ("%08x" % (_hash(str(uid) + "|" + str(collections.OrderedDict())) & 0xFFFFFFFF))
    return seed, 0


def new_seed(uid="", salt=""):
    return "%08x" % (_hash(str(uid) + "|" + str(salt)) & 0xFFFFFFFF)


def make_cursor(seed, n):
    return "%s.%d" % (seed, n)


# ---------------------------------------------------------------- 信号补充
def _soft(tags, mid):
    t = tags.get(str(mid)) or tags.get(mid) or {}
    return {d: frozenset(t.get(d) or []) for d in SOFT_DIMS}


def _overlap(a, b):
    return sum(1 for d in SOFT_DIMS if a.get(d) and b.get(d) and (a[d] & b[d]))


def _q(m):
    return float(m.get("q") or 0)


def _pass(m, th, high=False):
    t = (th or {}).get(m.get("pool") or "en_other") or {}
    return _q(m) >= float(t.get("high") if high else t.get("base") or 0)


def _gs(m):
    g = m.get("_gs")
    if g is None:
        try:
            import json
            g = json.loads(m.get("genres") or "[]")
        except Exception:
            g = []
    return set(g or [])


def _names_of(ctx, mid):
    g = ctx.get("graph") or {}
    mp = g.get("mp") or {}
    idxs = mp.get(str(mid)) or mp.get(mid) or []
    pn = g.get("pn") or []
    return [pn[i] for i in idxs if isinstance(i, int) and i < len(pn)]


def _person_movies(graph, pi, limit):
    """graph.pm 是「按人物下标索引的列表」（不是 dict）；兼容 dict 兜底。"""
    pm = graph.get("pm") or []
    try:
        arr = pm[pi] if isinstance(pm, list) else (pm.get(str(pi)) or pm.get(pi) or [])
    except (IndexError, TypeError, KeyError):
        arr = []
    return list(arr or [])[:limit]


# ---------------------------------------------------------------- 池构建
def _seed_people(sig, ctx):
    """用户点名的影人 + 详情页点心影人（含别名归一）。"""
    out = set()
    for p in (getattr(sig, "people", None) or []):
        if isinstance(p, dict) and p.get("name"):
            out.add(str(p["name"]))
    for n in ((getattr(sig, "feedback", None) or {}).get("liked_people") or []):
        out.add(str(n))
    return out


def _similar_people(names, seeds, n=6):
    """借用 v1.2 种子库三级匹配：同温层 → 跨文化平替 → 东亚偶像生态。"""
    try:
        import rec_engine as RE
        out = []
        for name in list(names)[:8]:
            for other, tier in (RE._seed_similar(name, seeds, n=n) or []):
                out.append((other, tier))
        seen, uniq = set(), []
        for x in sorted(out, key=lambda t: t[1]):
            if x[0] in seen:
                continue
            seen.add(x[0])
            uniq.append(x[0])
        return uniq[:max(4, n)]
    except Exception:
        return []


def _build_pools(ctx, sig, exposure=None):
    """构建五级漏斗候选池。返回 dict[funnel] = list[(mid, score, reason_kind)]。"""
    by_id, tags, th = ctx["by_id"], ctx.get("tags") or {}, ctx.get("th") or {}
    graph, seeds = ctx.get("graph") or {}, ctx.get("seeds") or {}
    excluded = set(getattr(sig, "excluded", None) or [])
    exp = exposure or {}
    # name_idx：从 graph.pn 反查（worker 侧不预置该字段）
    if "_name_idx" not in graph:
        graph = dict(graph)
        graph["_name_idx"] = {str(n): i for i, n in enumerate(graph.get("pn") or [])}
    seed_ids = list(getattr(sig, "seed_ids", lambda: [])())[:12]
    liked_names = _seed_people(sig, ctx)
    gen = set(getattr(sig, "genres", None) or [])
    regs = set(getattr(sig, "regions", None) or [])
    langs = set(getattr(sig, "langs", None) or [])
    banned = set((getattr(sig, "feedback", None) or {}).get("banned_people") or [])
    pools = {k: [] for k in FUNNELS}
    hot_ids = ctx.get("hot_ids") or set()

    seed_sig = [_soft(tags, m) for m in seed_ids if m in by_id]
    seed_gs = set()
    seed_people = set()
    for m in seed_ids:
        seed_gs |= _gs(by_id.get(m) or {})
        seed_people |= set(_names_of(ctx, m))
    core = collections.Counter()
    for s in seed_sig:
        for d, vals in s.items():
            for v in vals:
                core[(d, v)] += 1
    core_pairs = {k for k, c in core.items() if c >= 1}

    # 相似影人（L2 用）；审美跨圈（L2.5 用）
    similar = _similar_people(liked_names, seeds, n=8)
    aesthetic_names = set()
    for name in list(liked_names)[:8]:
        rec = seeds.get(name) or {}
        t = rec.get("tags") or {}
        persona = set(t.get("persona") or [])
        status = set(t.get("status") or [])
        region = rec.get("region") or ""
        # 跨圈：年轻偶像 → 成熟大叔/风情女主（打破同题材同地区）
        if status & {"Eco_Idol", "Eco_MultiHyphenate"}:
            for other, orec in seeds.items():
                ot = orec.get("tags") or {}
                op = set(ot.get("persona") or [])
                if op & {"Vibe_Mature", "Vibe_Charming", "Graceful", "Elegant"}:
                    if (orec.get("region") or "") != region:
                        aesthetic_names.add(other)
        elif persona:
            for other, orec in seeds.items():
                if other == name:
                    continue
                op = set((orec.get("tags") or {}).get("persona") or [])
                if op & persona and (orec.get("level") in ("S", "A")):
                    aesthetic_names.add(other)
    for nm in similar:
        aesthetic_names.add(nm)

    def add(funnel, mid, score, kind):
        if mid in excluded:
            return
        m = by_id.get(mid)
        if not m or not _pass(m, th):
            return
        # 曝光降权：7 天内 -0.25，14 天内 -0.5（软降权，不直接从池里删除）
        age = exp.get(str(mid)) or exp.get(mid)
        if age is not None:
            try:
                d = int(age)
                if d < 7:
                    score -= 0.25
                elif d < 14:
                    score -= 0.5
            except Exception:
                pass
        pools[funnel].append((mid, score, kind))

    # L1 绝对精准：点名影人的作品 + 软标签 >=4 维重合 + 多题材/地区严格交集
    anchor_ids = set()
    for name in liked_names | seed_people:
        if name in banned:
            continue
        pi = (graph.get("_name_idx") or {}).get(name)
        if pi is not None:
            for mid in _person_movies(graph, pi, 60):
                anchor_ids.add(int(mid))
    for mid in anchor_ids:
        add("L1", mid, 3.0 + _q(by_id.get(mid) or {}), "anchor_person")
    # L2 相似影人平替：预先收集（受点名影人数量限制，很小）
    sim_ids = set()
    for name in similar:
        pi = (graph.get("_name_idx") or {}).get(name)
        if pi is None:
            continue
        for mid in _person_movies(graph, pi, 50):
            sim_ids.add(int(mid))
    for mid in sim_ids:
        add("L2", mid, 2.2 + _q(by_id.get(mid) or {}), "similar_person")

    # 单遍扫描全库：L1 精准 / L2 单维 / L3 高分兜底一次算完（避免 3 次遍历 2 万部）
    for mid in by_id:
        m = by_id[mid]
        if mid in excluded or not _pass(m, th):
            continue
        hit_best = 0
        if seed_sig:
            sm = _soft(tags, mid)
            for s in seed_sig:
                hit_best = max(hit_best, _overlap(s, sm))
        if hit_best >= L1_OVERLAP:
            add("L1", mid, 2.0 + hit_best * 0.2 + _q(m), "anchor_soft")
        elif gen and len(_gs(m) & gen) >= 2 and (not regs or (m.get("region") in regs)):
            add("L1", mid, 1.6 + _q(m), "strict_genre_region")
        else:
            one_genre = bool(gen and _gs(m) & gen)
            one_region = bool(regs and m.get("region") in regs)
            one_lang = bool(langs and set(m.get("lang_tags") or []) & langs)
            if (one_genre or one_region or one_lang) and _q(m) >= 0.5:
                add("L2", mid, (1.2 if one_genre else 1.0) + _q(m)
                    + (0.3 if (one_region or one_lang) else 0), "single_dim")
        # L3 高分降维兜底：全库及格片（关键修复：不再用 938 部 pools）
        add("L3", mid, _q(m), "high_score")

    # L2.5 审美/情绪池：跨题材跨地区，按气质标签 + 高分
    for name in aesthetic_names:
        pi = (graph.get("_name_idx") or {}).get(name)
        if pi is None:
            continue
        for mid in _person_movies(graph, pi, 40):
            m = by_id.get(int(mid))
            if not m:
                continue
            vibe = (tags.get(str(mid)) or {}).get("氛围") or []
            tag_txt = "、".join(_GAZE.get(v, v) for v in vibe[:2])
            add("L25", int(mid), 1.4 + _q(m), "aesthetic:" + (tag_txt or "气质相投"))

    # L5 美好回忆：喜欢库（允许已看，末尾专区）
    liked = list(dict.fromkeys(list(seed_ids) +
                               [m for m, r in (getattr(sig, "marks", None) or {}).items()
                                if (r or {}).get("state") == "want_watch"]))
    for i, mid in enumerate(liked):
        if mid in by_id:
            add("L5", mid, 5.0 - i * 0.01, "nostalgia")
    return pools


def _l4_pool(ctx, sig, exclusion):
    """L4 大冒险：命中核心软标签但题材/地区跳出舒适区；游客用近两年热播。"""
    by_id, tags, th = ctx["by_id"], ctx.get("tags") or {}, ctx.get("th") or {}
    graph = ctx.get("graph") or {}
    if "_name_idx" not in graph:
        graph = dict(graph)
        graph["_name_idx"] = {str(n): i for i, n in enumerate(graph.get("pn") or [])}
    gen = set(getattr(sig, "genres", None) or [])
    regs = set(getattr(sig, "regions", None) or [])
    seed_ids = list(getattr(sig, "seed_ids", lambda: [])())[:10]
    core = collections.Counter()
    for m in seed_ids:
        for d, vals in _soft(tags, m).items():
            for v in vals:
                core[(d, v)] += 1
    core_pairs = {k for k, c in core.items() if c >= 1}
    seed_gs, seed_people = set(), set()
    for m in seed_ids:
        seed_gs |= _gs(by_id.get(m) or {})
        seed_people |= set(_names_of(ctx, m))
    # 用局部 graph（含 _name_idx）覆盖，确保 _names_of 拿到正确索引
    ctx = dict(ctx)
    ctx["graph"] = graph
    out = []
    for mid in by_id:
        m = by_id[mid]
        if mid in exclusion or not _pass(m, th):
            continue
        gs = _gs(m)
        if gen and gs & gen:
            continue
        if len(gs & seed_gs) >= 2:
            continue
        if seed_people & set(_names_of(ctx, mid)):
            continue
        hit = 0
        for d, vals in _soft(tags, mid).items():
            for v in vals:
                if (d, v) in core_pairs:
                    hit += 1
        hot = bool(ctx.get("hot_ids") and mid in ctx["hot_ids"])
        if hit < 2 and not hot:
            continue
        out.append((mid, hit + (2 if hot else 0), 0.0))
    return out


# ---------------------------------------------------------------- 分页组装
def next_page(ctx, sig, cursor=None, limit=10, exposure=None, seed=None):
    """返回一页：items=[(mid, funnel, arg)]、next_cursor、has_more、meta。

    cursor 是「确定性洗牌序列」的下标，不是 SQL offset；exclude 变化只跳过个别项，
    不会让后续页整体错位。序列长度≈全库合格片，故 has_more 长期为 true。
    """
    if seed is None:
        seed, n = parse_cursor(cursor, getattr(sig, "uid", "") or "")
    else:
        n = parse_cursor(cursor)[1]
    limit = max(1, min(24, int(limit or 10)))
    exp = exposure or {}
    pools = _build_pools(ctx, sig, exp)
    skipped = set(getattr(sig, "excluded", None) or [])
    if getattr(sig, "uid", None):
        # 曝光过的片本会话不再重复出现（游客由前端 exclude 下推承担）
        for k in exp:
            skipped.add(int(k))

    # L4 独立池；每 10 部插 1 部
    l4 = _l4_pool(ctx, sig, skipped)
    l4.sort(key=lambda x: -(x[1] + _jitter(seed, x[0]) * 0.5))
    l4rank = [x[0] for x in l4]
    l4_ids = set(l4rank)

    # 每个漏斗内部按 (score + jitter) 确定性排序，会话内稳定
    ranked = {}
    for name in FUNNELS:
        arr = pools.get(name) or []
        arr.sort(key=lambda x: -(x[1] + _jitter(seed, x[0]) * 0.6))
        ranked[name] = [x[0] for x in arr if x[0] not in l4_ids]

    # 拼接长序列：按漏斗轮转取样（保证每页各层都有，而非先掏空 L1）
    # L4 的片从主序列剔除，避免同一部既当常规片又当探险者。
    # 轮转权重 L1:4 L2:3 L25:1 L3:4 L5:0(仅末尾)
    weights = {"L1": 4, "L2": 3, "L25": 1, "L3": 4}
    seq = []
    seq_seen = set()  # 全局去重：同一部片只进序列一次（优先高层漏斗），cursor 推进即不重复
    ptr = {k: 0 for k in ranked}
    while True:
        progressed = False
        for name, w in weights.items():
            arr = ranked.get(name) or []
            got = 0
            while ptr[name] < len(arr) and got < w:
                mid = arr[ptr[name]]
                ptr[name] += 1
                if mid in seq_seen:
                    continue
                seq_seen.add(mid)
                seq.append((mid, name))
                got += 1
                progressed = True
        if not progressed:
            break
    # L5 永远在最后（也去重）
    for mid in ranked.get("L5") or []:
        if mid not in seq_seen:
            seq_seen.add(mid)
            seq.append((mid, "L5"))
    total_len = len(seq)

    # 从游标 n 起跳过已排除项，凑满 limit 个普通位
    main_slots = limit - max(0, (limit // BIG_ADVENTURE_EVERY))
    picked, pos = [], n
    while pos < total_len and len(picked) < main_slots:
        mid, funnel = seq[pos]
        pos += 1
        if mid in skipped:
            continue
        skipped.add(mid)
        arg = {"funnel": funnel, "reason_kind": "high_score"}
        for fm, sc, kind in pools.get(funnel) or []:
            if fm == mid:
                arg["reason_kind"] = kind
                break
        if funnel == "L5":
            arg["reason"] = "重温你的品味基石"
        elif funnel == "L25":
            arg["reason"] = "为你匹配：那种历经岁月、依旧迷人的气质"
        elif funnel == "L3":
            arg["reason"] = "从全库 2 万部里为你挖到的高分佳作"
        elif funnel == "L2":
            arg["reason"] = "顺着你喜欢的口味，往相近处走了一步"
        else:
            arg["reason"] = "与你偏爱的作品气质相投"
        picked.append((mid, funnel, arg))

    # L4 大冒险：每 10 部插 1 部，插到第 3 位
    adv = []
    # n 每页推进 main_slots（不是 limit），探险者索引须按实际主位推进，否则第 2 页复用第 1 部。
    ap = n // max(1, main_slots)
    while len(adv) < max(0, limit // BIG_ADVENTURE_EVERY) and ap < len(l4rank):
        mid = l4rank[ap]
        ap += 1
        if mid in skipped:
            continue
        skipped.add(mid)
        adv.append((mid, "L4", {"funnel": "L4", "reason_kind": "adventure",
                                "reason": "跳出舒适区，但仍是你会喜欢的气质"}))
    # 不足则按序号继续往后找（跳过的片子不再回头）
    if len(adv) < max(0, limit // BIG_ADVENTURE_EVERY):
        for mid in l4rank[n:]:
            if mid in skipped:
                continue
            skipped.add(mid)
            adv.append((mid, "L4", {"funnel": "L4", "reason_kind": "adventure",
                                    "reason": "跳出舒适区，但仍是你会喜欢的气质"}))
            if len(adv) >= max(0, limit // BIG_ADVENTURE_EVERY):
                break

    items = list(picked)
    for i, a in enumerate(adv):
        idx = min(2 + i * BIG_ADVENTURE_EVERY, len(items))
        items.insert(idx, a)
    items = items[:limit]

    counts = collections.Counter(x[1] for x in items)
    meta = {
        "funnel_counts": dict(counts),
        "cursor_index": pos,
        "pool_size": total_len,
        "has_more": pos < total_len or any(pools.get(k) for k in FUNNELS),
        "explore_pct": round(min(1.0, pos / max(1, total_len)) * 100, 2),
        "algorithm": "funnel_v13",
    }
    return {"items": items, "next_cursor": make_cursor(seed, pos), "meta": meta}


def next_page_fast(seq_doc, cursor=None, limit=10, exclude=None, seed_hint="",
                   like_genres=None, strict=False):
    """v1.3 性能路径：从预计算通用序列快照直接切片，O(page)，不解析 22MB 快照。

    seq_doc = {"items":[[mid,tier,gs],...]}（质量降序 + 确定性洗牌，已去重）。
    tier 3=主线(L3)，4=大冒险(L4)。like_genres/strict 提供轻量个性化：
      strict=True  → 序列收窄为命中喜欢题材的片（+大冒险），严格推荐；
      strict=False → 命中喜欢题材的片轻微前置，其余按原质量序（宽松默认）。
    """
    if cursor:
        m = re.match(r"^([0-9a-f]{1,8})\.(\d{1,7})$", str(cursor).strip())
        seed, n = (m.group(1), int(m.group(2))) if m else ("0", 0)
    else:
        seed, n = ("0", 0)
    limit = max(1, min(24, int(limit or 10)))
    items = seq_doc.get("items") or []
    lg = set(like_genres or [])
    if lg:
        # 命中题材的片：strict 只留这些 + 大冒险；宽松则前置但不删其它
        def hit(row):
            return bool(set(row[2] or []) & lg) if len(row) > 2 else False
        if strict:
            items = [r for r in items if hit(r) or (len(r) > 1 and r[1] == 4)]
        else:
            hits = [r for r in items if hit(r)]
            rest = [r for r in items if not hit(r)]
            items = hits + rest
        # 视图由 like_genres 决定，只要偏好不变即稳定；n 自然推进，不 clamp。
    total = len(items)
    skipped = set(int(x) for x in (exclude or []))
    picked, pos = [], n
    adv_quota = max(0, limit // BIG_ADVENTURE_EVERY)
    main_slots = limit - adv_quota
    # 主线：按游标顺序取，跳过 exclude
    while pos < total and len(picked) < main_slots:
        mid, tier = items[pos][0], items[pos][1]
        pos += 1
        if int(mid) in skipped or tier == 4:
            continue
        skipped.add(int(mid))
        picked.append((int(mid), "L3", {"funnel": "L3", "reason_kind": "high_score",
                       "reason": "从全库 2 万部里为你挖到的高分佳作"}))
    # 大冒险：从 tier4 池按 seed 确定性取（跳过 exclude），插到第 3 位
    adv = []
    if adv_quota:
        ap = n // max(1, main_slots)
        step = 0
        while len(adv) < adv_quota and step < total:
            idx = (ap + step) % total
            mid, tier = items[idx][0], items[idx][1]
            step += 1
            if tier != 4 or int(mid) in skipped:
                continue
            skipped.add(int(mid))
            adv.append((int(mid), "L4", {"funnel": "L4", "reason_kind": "adventure",
                        "reason": "跳出舒适区，但仍是你会喜欢的气质"}))
    out = list(picked)
    for i, a in enumerate(adv):
        out.insert(min(2 + i * BIG_ADVENTURE_EVERY, len(out)), a)
    out = out[:limit]
    counts = collections.Counter(x[1] for x in out)
    meta = {"funnel_counts": dict(counts), "cursor_index": pos, "pool_size": total,
            "has_more": pos < total, "explore_pct": round(min(1.0, pos / max(1, total)) * 100, 2),
            "algorithm": "funnel_v13_fast"}
    return {"items": out, "next_cursor": make_cursor(seed or "0", pos), "meta": meta}


def briefs(specs, ctx, brief_fn, dn, lang):
    """把 (mid, funnel, arg) 转成前端卡片，携带情绪化理由与漏斗角标。"""
    out = []
    for mid, funnel, arg in specs:
        m = ctx["by_id"].get(mid)
        if not m:
            continue
        b = brief_fn(m, dn, lang)
        b["funnel"] = funnel
        b["tag"] = ("探险者" if funnel == "L4" else
                    "美好回忆" if funnel == "L5" else
                    "情绪匹配" if funnel == "L25" else
                    "为你精选" if funnel == "L1" else
                    "相近口味" if funnel == "L2" else "高分挖掘")
        b["reason"] = arg.get("reason") or ""
        b["reason_kind"] = arg.get("reason_kind") or ""
        out.append(b)
    return out
