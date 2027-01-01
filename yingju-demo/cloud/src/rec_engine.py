#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""推荐算法 v2 · 5 策略召回与组装（设计书《推荐算法与召回策略设计书 v1.0》）

纯函数模块：只吃离线快照与用户信号，不碰 KV/D1，便于本地回归。
  A 单点锚定        4–6 部：点名影片的主创 / 软标签 ≥4 维重合
  B 覆盖度定向      固定 2 部：按 coverage 分支推代表作 / 小众高分 / 相似影人
  C 时效性题材      穿插在 A 中：近 5 年占比 >40% 求新，否则怀旧同圈冷门
  D 大冒险破圈      固定 2 部，最高保留权，穿插到第 3、第 7 位
  E 美好回忆        仅常规池不足 10 部时增量补齐，允许已看，独立专区

红线：常规池绝不重复强信号本体；D 的 2 部绝不因池子枯竭被替换；
      E 只补差不替换；凑不满 10 部允许留空，不强凑烂片。
"""

import collections
import json

SOFT_DIMS = ("暴力程度", "节奏", "氛围", "智力参与", "叙事结构", "情感基调")
SOFT_MIN_OVERLAP = 4          # 设计书：至少 4 个维度枚举值重合才算软标签匹配
REC_TOTAL = 12
ADVENTURE_QUOTA = 2
ADVENTURE_POS = (2, 6)        # 第 3、第 7 位（0-based）

# 软标签降权：不喜欢只在「当前影片及其独有软标签」生效，不封杀大题材
DISLIKE_TAG_W = -0.8
BAN_AFTER = 3                 # 同一影人 3 部不同作品连续不喜欢 → 负向池 3 个月
BAN_DAYS = 90


# ---------------------------------------------------------------- 工具
def _soft_sig(tags, mid):
    t = tags.get(str(mid)) or tags.get(mid) or {}
    return {d: frozenset(t.get(d) or []) for d in SOFT_DIMS}


def _overlap(a, b):
    return sum(1 for d in SOFT_DIMS if a.get(d) and b.get(d) and (a[d] & b[d]))


def _q(m):
    return float(m.get("q") or 0)


def _pool_of(m):
    return m.get("pool") or "en_other"


def _pass_quality(m, th, high=False):
    t = (th or {}).get(_pool_of(m)) or {}
    floor = float(t.get("high") if high else t.get("base") or 0)
    return _q(m) >= floor


def _uniq(items):
    seen, out = set(), []
    for mid, kind, arg in items:
        if mid in seen:
            continue
        seen.add(mid)
        out.append((mid, kind, arg))
    return out


# ---------------------------------------------------------------- 信号
class Signals:
    """把 L1/L3 显式数据整理成召回信号。"""

    def __init__(self, profile=None, taste=None, marks=None, feedback=None,
                 excluded=None, lang="zh", year=2026, learned=None):
        p = profile or {}
        spoken = p.get("spoken_likes") or {}
        directions = p.get("preferred_directions") or {}
        self.movies = [int(x) for x in (spoken.get("movies") or []) if str(x).isdigit()]
        self.series = [int(x) for x in (spoken.get("series") or []) if str(x).isdigit()]
        self.people = []
        for key in ("directors", "actors"):
            for x in (spoken.get(key) or []):
                if isinstance(x, dict) and (x.get("name") or x.get("id")):
                    self.people.append({
                        "name": str(x.get("name") or x.get("id")),
                        "role": "director" if key == "directors" else "actor",
                        "coverage": x.get("coverage") or "partial",
                    })
        genre_cn = {gid: cn for gid, cn in (
            (28, "动作"), (12, "冒险"), (16, "动画"), (35, "喜剧"), (80, "犯罪"),
            (99, "纪录片"), (9648, "悬疑"), (18, "剧情"), (10751, "家庭"), (14, "奇幻"),
            (36, "历史"), (27, "恐怖"), (10402, "音乐"), (10749, "爱情"), (878, "科幻"),
            (10770, "电视电影"), (53, "惊悚"), (10752, "战争"), (37, "西部"))}
        self.genres = set()
        # 2.62-14：跨媒介桥接题材（喜欢的电影 → 剧集软信号），权限低于显式 genres
        self.bridge_genres = set()
        self.disliked_genres = set()   # v1.47：显式「不喜欢」题材，一票否决，强信号不推荐
        self.disliked_gids = set()     # 数字 id，供按 id 判断的候选池过滤
        for x in (directions.get("genres") or []):
            if isinstance(x, dict):
                gid = int(x.get("genre_id") or 0)
                cn = genre_cn.get(gid)
                st = str(x.get("strength") or "")
                if st == "dislike":
                    if cn:
                        self.disliked_genres.add(cn)
                    if gid:
                        self.disliked_gids.add(gid)
                elif cn and st in ("love", "ok", ""):
                    self.genres.add(cn)
        self.regions = set(str(x) for x in (directions.get("countries") or []))
        self.langs = set(str(x) for x in ((taste or {}).get("preferred_langs") or []))
        self.marks = {int(k): v for k, v in (marks or {}).items()}
        # 设计书策略 E 只从「标记为喜欢/超爱」的库提取；watched 不算喜欢，
        # 只参与常规池的排除，不进美好回忆。
        self.liked = [mid for mid, rec in self.marks.items()
                      if rec.get("state") in ("favorite", "want_watch")]
        # 四态强正种子：口述最爱 spoken_likes.movies 与四向「超爱」同级
        self.favorites = set(self.movies) | {mid for mid, rec in self.marks.items()
                                            if rec.get("state") == "favorite"}
        self.excluded = {int(x) for x in (excluded or [])}
        self.excluded |= {int(x) for x in ((profile or {}).get("excluded_ids") or [])}
        self.excluded |= set(self.marks)
        self.feedback = feedback or {}
        # v1.25 反馈学习层：把 like 沉淀的正向题材/地区/语言/影人并入召回信号，
        # 点赞的大冒险片题材就此「转正」进常规档；dislike 权重归零自然退出。
        # 学习信号只做「正向并入」，绝不伪造显式档案；负向规避仍走 rec_ban/banned_people。
        self.learned = learned or {}
        for g, sc in (self.learned.get("genre") or {}).items():
            if float(sc) >= 0.5:
                self.genres.add(str(g))
        for r, sc in (self.learned.get("region") or {}).items():
            if float(sc) >= 0.5:
                self.regions.add(str(r).lower())
        for l, sc in (self.learned.get("lang") or {}).items():
            if float(sc) >= 0.5:
                self.langs.add(str(l).lower())
        known_people = {p["name"] for p in self.people}
        for name, sc in (self.learned.get("person") or {}).items():
            if float(sc) >= 0.5 and name not in known_people:
                self.people.append({"name": str(name), "role": "actor", "coverage": "learned"})
        # v1.27：学习层软标签（点过赞的电影/电视剧累积的 6 维气质）并入「推测」。
        # tag 的 val 形如 "维度|取值"（如 "节奏|紧凑"）；只取正分做正向召回，
        # 负分沿用 tag_penalty 规避，绝不伪造显式档案。
        self.learned_soft = {}
        for tv, sc in (self.learned.get("tag") or {}).items():
            if float(sc) >= 0.5 and "|" in str(tv):
                d, v = str(tv).split("|", 1)
                if d in SOFT_DIMS and v:
                    self.learned_soft.setdefault(d, set()).add(v)
        self.lang = lang
        self.year = year

    def seed_ids(self):
        # 剧集种子纳入锚定：有演员图时 strategy_a 能从喜欢的剧反查主创；
        # 电影侧 graph.mp 不含剧集 id，查不到主创，天然无害。
        return list(dict.fromkeys(self.movies + self.series + self.liked))

    def recent_ratio(self, by_id):
        years = []
        for mid in self.seed_ids()[:40]:
            m = by_id.get(mid)
            if m and int(m.get("year") or 0) >= 1900:
                years.append(int(m["year"]))
        if not years:
            return None
        recent = sum(1 for y in years if y >= self.year - 5)
        return recent / len(years)


def expand_like_reasons(sig, profile, ctx=None):
    """v1.45：把偏好测试里「喜欢某作品的原因」展开成召回信号——把握用户为什么喜欢。

    - genre    → 该作品题材并入 sig.genres（走硬偏好/戏路题材召回）
    - actor/director → 该作品主创并入 sig.people（走本人作品 + 契约平替）
    - other    → 只记录（写入 sig.like_reasons），不擅自归因、不放大任何一路
    只做「正向并入」，绝不新增显式档案；查不到作品/主创时安全跳过，异常不外抛。
    """
    lr = (profile or {}).get("like_reasons") or []
    sig.like_reasons = list(lr)  # 供文案/调试读取；不参与打分
    if not lr or not ctx:
        return sig
    by_id = ctx.get("by_id") or {}
    graph = ctx.get("graph") or {}
    pn = graph.get("pn") or []
    mp = graph.get("mp") or {}
    gcn = {28: "动作", 12: "冒险", 16: "动画", 35: "喜剧", 80: "犯罪", 99: "纪录片",
           9648: "悬疑", 18: "剧情", 10751: "家庭", 14: "奇幻", 36: "历史", 27: "恐怖",
           10402: "音乐", 10749: "爱情", 878: "科幻", 10770: "电视电影", 53: "惊悚",
           10752: "战争", 37: "西部"}
    known = {str(p.get("name") or "") for p in sig.people}
    for item in lr:
        if not isinstance(item, dict):
            continue
        try:
            mid = int(item.get("id") or 0)
        except (TypeError, ValueError):
            continue
        reasons = item.get("reasons") or []
        m = by_id.get(mid) or {}
        if "genre" in reasons:
            for g in _m_genres(m):
                cn = None
                if str(g).lstrip("-").isdigit():
                    cn = gcn.get(int(g))
                elif str(g):
                    cn = str(g)  # 剧集库直接是中文题材
                if cn:
                    sig.genres.add(cn)
        if "actor" in reasons or "director" in reasons:
            idxs = mp.get(str(mid)) or mp.get(mid) or []
            for pi in idxs:
                try:
                    name = pn[int(pi)]
                except (ValueError, IndexError, TypeError):
                    continue
                name = str(name or "").strip()
                if name and name not in known:
                    known.add(name)
                    sig.people.append({"name": name, "role": "reason", "coverage": "reason"})
    return sig


# ---------------------------------------------------------------- 策略 A/B/C/D/E
def strategy_a(ctx, sig, n=6):
    """单点锚定：点名影片的主创其它作品 + 软标签 ≥4 维重合的高分作品。"""
    by_id, graph, tags, th = ctx["by_id"], ctx["graph"], ctx["tags"], ctx["th"]
    name_idx = ctx["name_idx"]
    banned = set(sig.feedback.get("banned_people") or [])
    tag_pen = sig.feedback.get("tag_penalty") or {}
    out = []
    seeds = sig.seed_ids()[:10]
    for mid in seeds:
        seed = by_id.get(mid)
        if not seed:
            continue
        sig_a = _soft_sig(tags, mid)
        # 同导演 / 同主演的其它作品
        for pi in (graph["mp"].get(str(mid)) or graph["mp"].get(mid) or []):
            name = graph["pn"][pi]
            if name in banned:
                continue
            for other in (graph["pm"][pi] or [])[:22]:
                if other in sig.excluded or other == mid:
                    continue
                m = by_id.get(other)
                if not m or not _pass_quality(m, th):
                    continue
                reason = "因为你喜欢 %s 的作品" % name
                out.append((other, "anchor_person", {"seed": mid, "seed_title": seed.get("title_cn"),
                                                     "person": name, "reason": reason}))
        # 软标签匹配（候选池自带 6 维标签）
        for p in ctx["pools"]:
            other = int(p["id"])
            if other in sig.excluded or other == mid:
                continue
            m = by_id.get(other)
            if not m or not _pass_quality(m, th):
                continue
            sig_b = _soft_sig(tags, other)
            hit = _overlap(sig_a, sig_b)
            if hit < SOFT_MIN_OVERLAP:
                continue
            pen = sum(tag_pen.get(c, 0) for d in SOFT_DIMS for c in sig_b[d])
            reason = "因为你喜欢《%s》的气质" % (seed.get("title_cn") or seed.get("title_orig") or "")
            out.append((other, "anchor_soft", {"seed": mid, "seed_title": seed.get("title_cn"),
                                               "overlap": hit, "pen": pen, "reason": reason}))
    # 打分：软标签重合优先，负反馈降权，质量分兜底
    scored = []
    for mid, kind, arg in _uniq(out):
        m = by_id.get(mid) or {}
        score = (arg.get("overlap") or 2) * 0.35 + _q(m) - max(0, -(arg.get("pen") or 0))
        if kind == "anchor_person":
            score += 0.35
        scored.append((score, mid, kind, arg))
    scored.sort(key=lambda x: -x[0])
    return [(mid, kind, arg) for _, mid, kind, arg in scored[:n]]


def _seed_similar(name, seeds, n=8):
    """《一线影人/导演种子库规范 v1.0》§5 三级优先级找相似影人。

    1 同温层：Race 全等 + Persona 交集>=1 + Era 接近
    2 跨文化平替：Race 不同但 Persona+Genre 重合度高（如阿汤哥→丹泽尔）
    3 东亚生态：目标带 Eco_Idol/Eco_MultiHyphenate 时强匹配同类生态
    关键：绝不用偶然共现——布鲁斯南应匹配肖恩康纳利，不是威尔史密斯。
    返回 [(影人名, 优先级, 分数)]。
    """
    src = (seeds or {}).get(name)
    if not src:
        return []
    st = src.get("tags") or {}
    src_race = st.get("race") or ""
    src_persona = set(st.get("persona") or [])
    src_genre = set(st.get("genre") or [])
    src_status = set(st.get("status") or [])
    src_era = set(st.get("era") or [])
    src_idol = bool(src_status & {"Eco_Idol", "Eco_MultiHyphenate"})
    src_award = "Status_Award" in src_status
    # v1.1 §四.1 跨地域身份：东亚偶像分「日韩圈 / 华语圈」两个生态，
    # 同圈内平替优先（木村拓哉→山下智久/李准基，而不是大陆流量偶像）。
    IDOL_CIRCLE = {"JP": "jk", "KR": "jk", "CN": "cn", "HK": "cn", "TW": "cn"}
    def idol_circle(rec):
        for r in (rec.get("regions") or [rec.get("region")] or []):
            if r in IDOL_CIRCLE:
                return IDOL_CIRCLE[r]
        return ""
    src_circle = idol_circle(src) if src_idol else ""
    out = []
    for other, rec in (seeds or {}).items():
        if other == name:
            continue
        ot = rec.get("tags") or {}
        op, og = set(ot.get("persona") or []), set(ot.get("genre") or [])
        os_, oe = set(ot.get("status") or []), set(ot.get("era") or [])
        persona_hit = len(src_persona & op)
        genre_hit = len(src_genre & og)
        era_hit = len(src_era & oe)
        race_same = bool(src_race) and src_race == (ot.get("race") or "")
        other_idol = bool(os_ & {"Eco_Idol", "Eco_MultiHyphenate"})
        tier, score = 0, 0.0
        # 规范 §5 优先级是硬顺序：同温层(1) 先给足，不够才降级跨文化(2)；
        # 东亚偶像生态(3) 对带 idol 属性的目标视为强匹配，提到最前。
        award_kindred = src_award and "Status_Award" in os_  # 同奖项派/戏骨优先于商业巨星
        if src_idol and other_idol:
            tier = 1  # 生态强匹配按最高优先
            score = 12 + persona_hit * 2 + (2 if og & src_genre else 0)
            if src_circle and idol_circle(rec) == src_circle:
                score += 3  # 同生态圈（日韩/华语）优先，避免木村→大陆流量
        elif race_same and persona_hit >= 1:
            tier = 1
            score = 10 + persona_hit * 2 + era_hit * 1.5 + genre_hit * 0.5
            if src_idol and other_idol and src_circle and idol_circle(rec) == src_circle:
                score += 3
        elif persona_hit >= 1:
            # 跨文化平替：Persona 是核心；Era/Status 作次级排序。
            # 阿汤哥(Tough/Cool) → 丹泽尔(Status_Award) 优先于威尔史密斯(Status_BoxOffice)
            tier = 2
            # 跨文化平替以 Persona（气质人设）为主，Genre 只作弱参考：
            # 阿汤哥与丹泽尔同为硬汉(Elegant/Tough)，虽题材不同也应优先于威尔史密斯。
            score = 5 + persona_hit * 4 + genre_hit * 0.3 + era_hit + (3 if award_kindred else 0)
        else:
            continue
        if score > 0:
            out.append((other, tier, score))
    # 严格按优先级升序（1 最优先），同级按分数降序；杜绝 tier2 因分数高挤掉 tier1。
    out.sort(key=lambda x: (x[1], -x[2]))
    # 同温层优先但保留少量跨文化平替：每批最多 60% tier1，其余给 tier2，
    # 既满足「同温层先给足」，又保证阿汤哥→丹泽尔这类平替不被完全挤掉。
    t1 = [x for x in out if x[1] == 1]
    t2 = [x for x in out if x[1] != 1]
    keep1 = max(1, int(n * 0.6))
    return [(x[0], x[1]) for x in (t1[:keep1] + t2)[:n]]


def strategy_b(ctx, sig, n=2):
    """覆盖度定向：saturated 转相似影人（种子库三级匹配）；high 推小众高分；其余推高分代表作。"""
    graph, by_id, th = ctx["graph"], ctx["by_id"], ctx["th"]
    name_idx = ctx["name_idx"]
    seeds = ctx.get("seeds") or {}
    banned = set(sig.feedback.get("banned_people") or [])
    if not sig.people or not name_idx:
        return []
    out = []
    for person in sig.people:
        name = person["name"]
        if name in banned:
            continue
        pi = name_idx.get(name)
        if pi is None:
            continue
        cov = person["coverage"]
        pool_ids = []
        if cov == "saturated":
            # 用户看过该影人大部分作品 → 用种子库按气质/戏路/生态找平替，不用共现。
            similar = _seed_similar(name, seeds, n=8)
            if similar:
                for sim_name, tier in similar:
                    spi = name_idx.get(sim_name)
                    if spi is None or sim_name in banned:
                        continue
                    for mid in (graph["pm"][spi] or [])[:18]:
                        m = by_id.get(mid)
                        if m and _pass_quality(m, th, high=True):
                            pool_ids.append((mid, "similar_person", sim_name, tier))
            if not pool_ids:
                # 种子库无此影人：回退共现，避免比旧版更差
                for spi in (graph["sim"][pi] or [])[:6]:
                    sim_name = graph["pn"][spi]
                    if sim_name in banned:
                        continue
                    for mid in (graph["pm"][spi] or [])[:18]:
                        m = by_id.get(mid)
                        if m and _pass_quality(m, th, high=True):
                            pool_ids.append((mid, "similar_person", sim_name, 0))
        else:
            for mid in (graph["pm"][pi] or [])[:40]:
                m = by_id.get(mid)
                if not m or not _pass_quality(m, th):
                    continue
                pop = float(m.get("p") or 0.5)
                if cov == "high":
                    if not (_q(m) >= (th.get(_pool_of(m)) or {}).get("high", 0.6) and pop < 0.75):
                        continue
                    pool_ids.append((mid, "niche_high", name, 0))
                elif cov == "new_to_work":
                    if pop < 0.45:
                        continue
                    pool_ids.append((mid, "representative", name, 0))
                else:
                    pool_ids.append((mid, "representative", name, 0))
        for mid, kind, who, tier in pool_ids:
            if mid in sig.excluded:
                continue
            arg = {"person": name, "kind": kind, "reason": "因为你喜欢 %s" % name}
            if kind == "similar_person":
                arg = {"person": name, "similar": who, "kind": kind, "tier": tier,
                       "reason": "因为你喜欢 {person}，试试气质相近的 {similar}"}
            out.append((mid, "coverage_" + kind, arg))
    scored = []
    for mid, kind, arg in _uniq(out):
        m = by_id.get(mid) or {}
        # 种子库三级优先级越高越靠前（tier 3 生态 > 1 同温层 > 2 跨文化按规范顺序，
        # 但分数上同温层/生态都强于无 tier 的共现回退）。
        tier_bonus = (0.6 - 0.12 * arg["tier"]) if "tier" in arg and arg["tier"] > 0 else 0
        scored.append((_q(m) + tier_bonus
                       + (0.2 if arg.get("kind") == "representative" else 0), mid, kind, arg))
    scored.sort(key=lambda x: -x[0])
    return [(mid, kind, arg) for _, mid, kind, arg in scored[:n]]


def strategy_c(ctx, sig, n=2):
    """时效性题材：求新派推近 3 年高分，怀旧派推同年代同文化圈冷门佳作。"""
    by_id, tags, th = ctx["by_id"], ctx["tags"], ctx["th"]
    ratio = sig.recent_ratio(by_id)
    want_new = ratio is not None and ratio > 0.4
    seeds = sig.seed_ids()[:12]
    seed_years = [int(by_id[m]["year"]) for m in seeds if by_id.get(m) and by_id[m].get("year")]
    mode_year = collections.Counter((y // 10) * 10 for y in seed_years).most_common(1)
    decade = mode_year[0][0] if mode_year else None
    out = []
    for p in ctx["pools"]:
        mid = int(p["id"])
        if mid in sig.excluded:
            continue
        m = by_id.get(mid)
        if not m or not _pass_quality(m, th):
            continue
        year = int(m.get("year") or 0)
        region = str(m.get("region") or "other")
        if want_new:
            if year < sig.year - 3 or year > sig.year:
                continue
            reason = "近三年高分新片"
            kind = "timely_new"
        else:
            if decade is None or not (decade <= year < decade + 10):
                continue
            if sig.regions and region not in sig.regions and m.get("pool") not in sig.langs:
                continue
            if float(m.get("p") or 0.5) >= 0.7:
                continue
            if not _pass_quality(m, th, high=True):
                continue
            reason = "同年代同文化圈的冷门佳作"
            kind = "timely_classic"
        out.append((mid, kind, {"reason": reason, "overlap": 0}))
    return out[:n]


def strategy_d(ctx, sig, n=None):
    """大冒险：脱离常用题材/影人，但命中核心软标签；或近期全站破圈爆款。"""
    n = ADVENTURE_QUOTA if n is None else n
    by_id, tags, th, graph = ctx["by_id"], ctx["tags"], ctx["th"], ctx["graph"]
    banned = set(sig.feedback.get("banned_people") or [])
    core = collections.Counter()
    seed_ids = sig.seed_ids()[:10]
    for mid in seed_ids:
        for d, vals in _soft_sig(tags, mid).items():
            for v in vals:
                core[(d, v)] += 1
    # v1.27：把学习层软标签（喜欢电影/电视剧点赞沉淀的正向气质）并入推测核心，
    # 让「点赞过的片子是什么气质」真正参与大冒险召回；负分已被 Signals 过滤掉。
    for d, vals in (getattr(sig, "learned_soft", None) or {}).items():
        for v in vals:
            core[(d, v)] += 1
    core_pairs = {k for k, c in core.items() if c >= 1}
    user_people = {p["name"] for p in sig.people}
    # 破圈必须真的破圈：点名影片的主创与题材不算「舒适区外」。
    # 否则点名《无间道》会把《无间道Ⅱ》当大冒险推给用户。
    seed_people = set()
    seed_genres = set()
    for sm in seed_ids:
        for pi in (graph["mp"].get(str(sm)) or graph["mp"].get(sm) or []):
            seed_people.add(pi)
        sm_m = by_id.get(sm) or {}
        seed_genres |= set(sm_m.get("_gs") or [])
    out = []
    for p in ctx["pools"]:
        mid = int(p["id"])
        if mid in sig.excluded:
            continue
        m = by_id.get(mid)
        if not m or not _pass_quality(m, th):
            continue
        # 游客没有核心软标签：用近两年全站热播当破圈爆款，
        # 保证「大冒险 2 部」在新用户身上同样是硬配额。
        if not core_pairs and not seed_ids:
            year0 = int(m.get("year") or 0)
            if mid in (ctx.get("hot_ids") or set()) and year0 >= sig.year - 2:
                out.append((mid, "adventure", {"reason": "全站热议的破圈爆款",
                                               "hot": True, "hit": 0}))
            continue
        genres = set(m.get("_gs") or [])
        if genres and genres & sig.genres:
            continue
        if genres and len(genres & seed_genres) >= 2:
            continue
        pis = set(graph["mp"].get(str(mid)) or graph["mp"].get(mid) or [])
        if seed_people & pis:
            continue
        year = int(m.get("year") or 0)
        hit = 0
        sig_b = _soft_sig(tags, mid)
        for d, vals in sig_b.items():
            for v in vals:
                if (d, v) in core_pairs:
                    hit += 1
        hot = bool(ctx.get("hot_ids") and mid in ctx["hot_ids"] and year >= sig.year - 2)
        if hit < 2 and not hot:
            continue
        reason = "全站热议的破圈爆款" if hot else "符合你气质、但不在舒适区"
        out.append((mid, "adventure", {"reason": reason, "hot": hot, "hit": hit}))
    out.sort(key=lambda x: -(x[2].get("hit") or 0) - (2 if x[2].get("hot") else 0))
    return out[:n]


def strategy_e(ctx, sig, need):
    """美好回忆：从喜欢库提取权重最高影片，允许已看，只补差不替换。"""
    if need <= 0:
        return []
    by_id = ctx["by_id"]
    liked = list(dict.fromkeys(sig.movies + sig.liked))
    scored = []
    for mid in liked:
        m = by_id.get(mid)
        if not m:
            continue
        state = (sig.marks.get(mid) or {}).get("state")
        w = 2.0 if (mid in sig.movies or state == "favorite") else (1.2 if state == "want_watch" else 0.8)
        scored.append((w * (0.5 + _q(m)), mid))
    scored.sort(reverse=True)
    return [(mid, "nostalgia", {"reason": "你的品味基石"})
            for _, mid in scored[:need]]


# ---------------------------------------------------------------- 组装
def assemble(ctx, sig, adventure_n=None):
    """按设计书组装：常规 → +D → 枯竭补E → D穿插第3/7 → E底部专区。"""
    d_quota = ADVENTURE_QUOTA if adventure_n is None else adventure_n
    A = strategy_a(ctx, sig, n=8)
    B = strategy_b(ctx, sig, n=2)
    C = strategy_c(ctx, sig, n=2)

    # 游客/无信号兜底：冷启动按同圈质量分+热度给一批高分佳作，
    # 保证新用户也有「常规推荐」，大冒险仍走独立策略。
    if not sig.seed_ids() and not sig.people and not sig.genres:
        ranked = sorted(ctx["pools"],
                        key=lambda p: -(float(p.get("q") or 0) * 0.65 + float(p.get("p") or 0) * 0.35))
        for p in ranked:
            mid = int(p["id"])
            m = ctx["by_id"].get(mid)
            if m and _pass_quality(m, ctx["th"]) and mid not in sig.excluded:
                A.append((mid, "coldstart_hot", {"reason": "高分佳作"}))
            if len(A) >= 10:
                break

    # B 是固定 2 部硬配额，必须先占位，否则会被 A 的高分片吃掉。
    normal = list(B)
    seen = {x[0] for x in normal}
    # C 穿插在 A 中（不额外占配额）
    C = [x for x in C if x[0] not in seen]
    if C:
        A = [x for x in A if x[0] not in {c[0] for c in C}][:4] + C[:2] + \
            [x for x in A if x[0] not in {c[0] for c in C}][4:]
    for x in A:
        if x[0] in seen:
            continue
        seen.add(x[0])
        normal.append(x)
        if len(normal) >= 8:
            break

    D = strategy_d(ctx, sig, n=d_quota)
    if len(D) < d_quota:
        # 配额硬约束：大冒险不足只能用美好回忆增量补齐，绝不替换常规推荐。
        # 这里先保留已有的 D，差额记入 meta，由 E 在末尾补位（设计书 §5）。
        pass

    d_ids = {d[0] for d in D}
    main = [x for x in normal if x[0] not in d_ids][:REC_TOTAL - len(D)]
    # D 与常规池去重后可能出现缺口：从 A 的剩余候选补位，不替换 D、不动 E 的增量语义。
    if len(main) < REC_TOTAL - len(D):
        used = {x[0] for x in main} | d_ids
        for x in A:
            if x[0] in used:
                continue
            main.append(x)
            used.add(x[0])
            if len(main) >= REC_TOTAL - len(D):
                break
    d_items = list(D[:d_quota])
    main += d_items

    # 打散：D 移到第 3、第 7 位，避免连看两个大冒险
    if d_items:
        rest = [x for x in main if x not in d_items]
        for pos, item in zip(ADVENTURE_POS, d_items):
            if item in rest:
                rest.remove(item)
            idx = min(pos, len(rest))
            rest.insert(idx, item)
        main = rest[:REC_TOTAL]

    nostalgia = []
    if len(main) < REC_TOTAL:
        used = {x[0] for x in main}
        need = REC_TOTAL - len(main)
        nostalgia = [x for x in strategy_e(ctx, sig, need) if x[0] not in used]

    counts = collections.Counter(k for _, k, _ in main)
    counts.update(collections.Counter("nostalgia" for _ in nostalgia))
    return {
        "items": main,
        "nostalgia": nostalgia,
        "meta": {
            "strategy_counts": dict(counts),
            "adventure_quota": d_quota,
            "adventure_kept": len([x for x in main if x[1] == "adventure"]),
            "nostalgia_triggered": bool(nostalgia),
            "main_count": len(main),
        },
    }


def to_items(specs, by_id, brief_fn, dn, lang, zone="main"):
    """把策略元组转成前端卡片：tag / reason_key / reason_args 都带齐。"""
    out = []
    for mid, kind, arg in specs:
        m = by_id.get(mid)
        if not m:
            continue
        b = brief_fn(m, dn, lang)
        b["tag"] = "大冒险" if kind == "adventure" else ("美好回忆" if kind == "nostalgia" else "常规推荐")
        b["tag_key"] = kind
        b["reason"] = arg.get("reason") or ""
        b["reason_args"] = {k: v for k, v in arg.items() if k not in ("reason",)}
        b["zone"] = zone
        out.append(b)
    return out


# ================================================================ 有限精选配比 v3
# 产品初心：有限选择里提高命中率，而非无限全库。一次恰好 20 部，配比固定：
#   hard=12   硬偏好：国别/语言/题材全中；题材严格度 严格交集→部分交集→合集 递减
#   person=6  喜欢的影星/导演作品（用户强调：喜欢的演员/导演要占一部分）
#   substitute=3 喜欢影星的平替出演影片
#   adventure=3  测试边界的大冒险
# v1.33：总数 20→24（竖版 8×3、横版 6×4 都整齐），配比按比例放大并保持影人份额。
CURATED_TOTAL = 24
CURATED_QUOTA = {"hard": 12, "person": 6, "substitute": 3, "adventure": 3}
# 硬偏好 12 部内部题材严格度梯度：5 严格交集 + 4 部分交集 + 3 合集
HARD_TIERS = (("strict", 5), ("partial", 4), ("union", 3))


def _m_genres(m):
    gs = m.get("_gs")
    if gs is None:
        try:
            gs = json.loads(m.get("genres") or "[]")
        except Exception:
            gs = []
    return set(gs) if isinstance(gs, list) else set()


def _m_regions(m):
    out = {str(m.get("region") or "").lower()}
    out |= {str(c).lower() for c in (m.get("countries") or [])}
    out.discard("")
    return out


def _m_langs(m):
    return {str(x).lower() for x in (m.get("lang_tags") or []) if str(x)}


def _geo_ok(m, want_r, want_l):
    """用户填了国别就要求命中，填了语言就要求命中；没填的维度视为不设限。"""
    rs = _m_regions(m)
    ls = _m_langs(m)
    if want_r and not (rs & want_r):
        # 国别码常见 us/cn/jp/kr；lang_tags 桶也可辅助判定华语
        if not (want_r & ls):
            return False
    if want_l and not (ls & want_l):
        # region 反推语言：cn/hk/tw→hans/hant/yue, jp→ja, kr→ko, us→en
        back = {"cn": "hans", "hk": "yue", "tw": "hant", "jp": "ja", "kr": "ko", "us": "en"}
        if not any(back.get(r) in want_l for r in rs):
            return False
    return True


def strategy_hard(ctx, sig, quota=CURATED_QUOTA["hard"]):
    """硬偏好：国别/语言/题材全中，按题材严格度三档配额取。

    题材交集>=2 且 国别语言全中 = strict；题材交集>=1 且国别语言全中 = partial；
    题材交集>=1（国别/语言放宽）= union。用户未填的维度视为不设限，不伪造命中。
    严格度梯度：4 strict + 3 partial + 3 union = 10。
    """
    by_id, th = ctx["by_id"], ctx["th"]
    want_g = set(sig.genres)
    bridge_g = set(getattr(sig, "bridge_genres", None) or ()) - want_g
    want_r = {str(x).lower() for x in (sig.regions or []) if str(x)}
    want_l = {str(x).lower() for x in (sig.langs or []) if str(x)}
    buckets = {"strict": [], "partial": [], "union": []}
    for p in ctx["pools"]:
        mid = int(p["id"])
        if mid in sig.excluded:
            continue
        m = by_id.get(mid)
        if not m or not _pass_quality(m, th):
            continue
        gs = _m_genres(m)
        n_hit = len(gs & want_g) if want_g else 0
        b_hit = len(gs & bridge_g) if bridge_g else 0
        if want_g:
            if n_hit < 1:
                continue  # 显式题材是硬偏好核心，无交集不进
            geo = _geo_ok(m, want_r, want_l)
            if n_hit >= 2 and geo:
                tier = "strict"
            elif n_hit >= 1 and geo:
                tier = "partial"
            else:
                tier = "union"
            reason = {"strict": "题材多项交集 · 国别语言全中",
                      "partial": "命中你的题材 · 主要偏好相符",
                      "union": "题材相关 · 放宽匹配"}[tier]
            arg = {"reason": reason, "overlap": n_hit, "tier": tier}
            if b_hit:
                # 桥接题材只做小幅加权（低于一个显式题材重合），不改变显式档位
                arg["bridge_hit"] = b_hit
            buckets[tier].append((mid, "hard_" + tier, arg))
        elif b_hit >= 1:
            # 2.62-14：用户没填显式题材，但有喜欢的电影题材 → 软推断（不标「全中」）
            geo = _geo_ok(m, want_r, want_l)
            tier = "partial" if (b_hit >= 2 and geo) else "union"
            buckets[tier].append((mid, "hard_" + tier, {
                "reason": "根据你喜欢的电影题材推测", "overlap": b_hit, "tier": tier,
                "label": "按电影口味推测", "bridge_only": True}))
    # 各档按质量分排序后按梯度取，档内不足则把余额顺延到下一档
    # 2.62-14：显式题材命中为主；桥接命中仅作小幅加分（≤0.12），权重明显低于显式
    def _sort_key(x):
        _m = by_id.get(x[0]) or {}
        _bh = min(2, int((x[2] or {}).get("bridge_hit") or 0))
        return -(_q(_m) + 0.06 * _bh)
    for tier in buckets:
        buckets[tier].sort(key=_sort_key)
    out = []
    carry = 0
    for tier, need in HARD_TIERS:
        take = buckets[tier][:need + carry]
        out += take
        carry = (need + carry) - len(take)
    # 仍不足（题材池太小）：从所有档剩余里按质量补齐，保证硬偏好尽量接近 10
    if len(out) < quota:
        used = {x[0] for x in out}
        for tier in ("strict", "partial", "union"):
            for x in buckets[tier]:
                if x[0] in used:
                    continue
                out.append(x)
                used.add(x[0])
                if len(out) >= quota:
                    break
            if len(out) >= quota:
                break
    return out[:quota]


# 用户偏好语言存的是宏观码（zh/ja/ko/en_other），影片 lang_tags 是 14 桶细码。
# 展开后再匹配，避免拿 zh 直接撞 hans 而全部落空（旧 _geo_ok 的隐性口径坑）。
_MACRO_LANG_EXPAND = {
    "zh": ("hans", "hant", "yue"), "ja": ("ja",), "ko": ("ko",),
    "en_other": ("en", "fr", "de", "it", "es", "ru", "pt", "nl", "sv", "da", "tr", "th", "other"),
}


def _expand_want_langs(codes):
    out = set()
    for c in (codes or []):
        c = str(c).strip().lower()
        if not c:
            continue
        for x in _MACRO_LANG_EXPAND.get(c, (c,)):
            out.add(x)
    return out


def strategy_hard_exact(ctx, sig, quota=CURATED_QUOTA["hard"], min_genre=2):
    """硬偏好·单档充分展开（注册用户物化推荐库专用）。

    min_genre=2 → 严格档：多题材交集(>=2) ∩ 地区合集 ∩ 偏好语言；
    min_genre=1 → 合集档：题材合集(>=1) ∩ 产地合集 ∩ 语言合集。
    三个维度都按「合集命中」判定（命中用户偏好之一即可），未填的维度不设限。
    与 strategy_hard 的区别：只出一档、按质量充分展开到 quota，供物化库
    按优先级串行消费——严格档枯竭后还有合集档缓冲，避免过早见底。
    """
    by_id, th = ctx["by_id"], ctx["th"]
    want_g = set(sig.genres)
    want_r = {str(x).lower() for x in (sig.regions or []) if str(x)}
    want_l = _expand_want_langs(sig.langs)
    if not (want_g or want_r or want_l):
        return []
    if min_genre >= 2 and not want_g:
        return []  # 严格档必须有多题材信号
    out = []
    for p in ctx["pools"]:
        mid = int(p["id"])
        if mid in sig.excluded:
            continue
        m = by_id.get(mid)
        if not m or not _pass_quality(m, th):
            continue
        n_hit = len(_m_genres(m) & want_g)
        if want_g and n_hit < min_genre:
            continue
        # 地区/语言各按「合集命中」：用户填了就要求命中其一，没填不设限。
        rs, ls = _m_regions(m), _m_langs(m)
        if want_r and not (rs & want_r):
            continue
        if want_l and not (ls & want_l):
            continue
        if min_genre >= 2:
            out.append((mid, "hard_strict",
                        {"reason": "题材多项交集 · 国别语言全中", "overlap": n_hit, "tier": "strict"}))
        else:
            out.append((mid, "hard_partial",
                        {"reason": "题材/产地/语言都合你意", "overlap": n_hit, "tier": "collection"}))
    out.sort(key=lambda x: -_q(by_id.get(x[0]) or {}))
    return out[:quota]


def _persona_recall(ctx, sig, n, kind):
    """样本无演员/导演出演字段时的统一戏路降级路径（电影/剧集共用）。

    触发条件只有一个：ctx['cast_available'] is False——由样本决定，不按媒介硬编码。
    kind=person 走用户喜欢影人的戏路题材（persona_genres）；
    kind=substitute 额外并入用户点名喜欢作品的题材（anchor_genres），当作"相近戏路"。
    """
    by_id, th = ctx["by_id"], ctx["th"]
    pg = set(ctx.get("persona_genres") or [])
    if kind == "substitute":
        pg |= set(ctx.get("anchor_genres") or [])
    if not pg:
        return []
    hint = ctx.get("persona_hint") or ""
    reason = (hint or "戏路题材相近（样本无出演信息）") if kind == "person" \
        else "相近戏路的作品（样本无出演信息）"
    out = []
    for p in ctx["pools"]:
        mid = int(p["id"])
        if mid in sig.excluded:
            continue
        m = by_id.get(mid)
        if not m or not _pass_quality(m, th):
            continue
        hit = len(_m_genres(m) & pg)
        if not hit:
            continue
        out.append((mid, kind, {"reason": reason, "overlap": hit,
                                "degraded": True, "label": "戏路相近",
                                "cast_unavailable": True}))
    out.sort(key=lambda x: -_q(by_id.get(x[0]) or {}) - min(5, x[2]["overlap"]) * 0.1)
    return out[:n]


def strategy_person(ctx, sig, n=CURATED_QUOTA["person"]):
    """喜欢的影星/导演作品。样本带出演字段走精确主创；否则统一走戏路降级。"""
    if ctx.get("cast_available") is False:
        return _persona_recall(ctx, sig, n, "person")
    src = strategy_a(ctx, sig, n=n * 3)
    picked = [x for x in src if x[1] == "anchor_person"][:n]
    if len(picked) < n:
        used = {x[0] for x in picked}
        for x in src:
            if x[0] in used:
                continue
            picked.append(x)
            used.add(x[0])
            if len(picked) >= n:
                break
    # 统一 bucket 归类
    return [(mid, "person", {**arg, "reason": arg.get("reason") or "你喜欢的影人作品"})
            for mid, _, arg in picked[:n]]


def strategy_substitute(ctx, sig, n=CURATED_QUOTA["substitute"]):
    """喜欢影星的平替出演。样本带出演字段走相似影人；否则统一走戏路降级。"""
    if ctx.get("cast_available") is False:
        return _persona_recall(ctx, sig, n, "substitute")
    src = strategy_b(ctx, sig, n=max(n * 4, 8))
    subs = [x for x in src if "similar" in str(x[1]) or (x[2].get("kind") == "similar_person")][:n]
    if len(subs) < n:
        used = {x[0] for x in subs}
        for x in src:
            if x[0] in used:
                continue
            subs.append(x)
            used.add(x[0])
            if len(subs) >= n:
                break
    return [(mid, "substitute",
             {**arg, "reason": arg.get("reason") or "你喜欢的影人的平替出演"})
            for mid, _, arg in subs[:n]]


def assemble_curated(ctx, sig):
    """有限精选统一入口：严格 12+6+3+3=24，带 bucket/中文标签，去重后不足按档补齐。

    电影与电视剧共用本函数，区别只在喂进来的样本（ctx）：
      - 样本带演员/导演图 → cast_available=True，person/substitute 走精确主创/平替；
      - 样本无出演字段   → cast_available=False，person/substitute 走戏路题材降级，
        策略内部已如实标注 degraded/label，这里不再按媒介做二次软化。
    """
    # v1.47：显式「不喜欢」题材一票否决——含这些题材的作品在任何 bucket 都不推荐。
    by_id = ctx.get("by_id") or {}
    def blocked(mid):
        if not sig.disliked_gids and not sig.disliked_genres:
            return False
        m = by_id.get(int(mid)) or {}
        if _m_genres(m) & sig.disliked_gids:
            return True
        # 兼容题材以中文名存储的数据（genres_cn / _gs 文案）。
        try:
            gs = json.loads(m.get("genres") or "[]")
            if isinstance(gs, list) and (set(map(str, gs)) & sig.disliked_genres):
                return True
        except Exception:
            pass
        return False

    no_cast = ctx.get("cast_available") is False
    quota = dict(CURATED_QUOTA)
    if no_cast:
        # 2.54-15：无演员图时降级结果不冒充 person/substitute 配额，
        # 名额转给有效信号（hard +6 / adventure +3），meta 如实标注。
        quota["person"] = 0
        quota["substitute"] = 0
        quota["hard"] += 6
        quota["adventure"] += 3
    H = strategy_hard(ctx, sig)
    P = [] if no_cast else strategy_person(ctx, sig)
    S = [] if no_cast else strategy_substitute(ctx, sig)
    A = strategy_d(ctx, sig, n=quota["adventure"])

    groups = [("hard", H), ("person", P), ("substitute", S), ("adventure", A)]
    used = set()
    picked = {k: [] for k, _ in groups}
    for k, items in groups:
        for x in items:
            if x[0] in used or blocked(x[0]):
                continue
            used.add(x[0])
            picked[k].append(x)

    # 冷启动兜底池：游客/无信号时所有策略候选皆空，按质量分+热度排序补位，
    # 保持电影/剧集同一口径（旧 assemble 的冷启动逻辑收敛到这里）。
    ranked = sorted(
        [x for x in ctx["pools"]
         if int(x["id"]) not in sig.excluded
         and not blocked(int(x["id"]))
         and _pass_quality(ctx["by_id"].get(int(x["id"])) or {}, ctx["th"])],
        key=lambda x: -(float(x.get("q") or 0) * 0.65 + float(x.get("p") or 0) * 0.35))

    # 配额硬约束：某类不足，从其它类的余额按优先级补齐，保持总数 20
    order = ["hard", "adventure"] if no_cast else ["hard", "person", "adventure", "substitute"]
    for k in order:
        need = quota[k] - len(picked[k])
        while need > 0:
            donor = None
            for d in order:
                if d == k:
                    continue
                # 只从超额的类里借（这里各池独立，借用其原始候选）
                extra = {
                    "hard": lambda: [x for x in strategy_hard(ctx, sig, quota=quota["hard"]) if x[0] not in used and not blocked(x[0])],
                    "person": lambda: [] if no_cast else [x for x in strategy_person(ctx, sig, n=20) if x[0] not in used and not blocked(x[0])],
                    "substitute": lambda: [] if no_cast else [x for x in strategy_substitute(ctx, sig, n=20) if x[0] not in used and not blocked(x[0])],
                    "adventure": lambda: [x for x in strategy_d(ctx, sig, n=20) if x[0] not in used and not blocked(x[0])],
                }
                cand = extra[d]()
                if cand:
                    donor = cand[0]
                    break
            from_cold = False
            if donor is None:
                # 所有策略候选枯竭 → 用冷启动池按质量补齐，标签如实标「高分佳作」
                for rp in ranked:
                    rid = int(rp["id"])
                    if rid in used:
                        continue
                    donor = (rid, "coldstart", {"reason": "高分佳作"})
                    from_cold = True
                    break
            if donor is None:
                break
            newx = (donor[0], k, {**donor[2], "borrowed": True})
            if from_cold:
                newx = (donor[0], k, {**newx[2], "label": "高分佳作", "coldstart": True})
            elif ctx.get("cast_available") is False and k in ("person", "substitute"):
                newx = (donor[0], k, {**newx[2], "degraded": True,
                                       "label": "戏路相近",
                                       "reason": ctx.get("persona_hint") or "戏路题材相近（样本无出演信息）"})
            picked[k].append(newx)
            used.add(donor[0])
            need -= 1

    # 组装：按 每类的位置穿插，避免同类扎堆；保持 bucket 可数
    main = []
    seq = [
        ("hard", 0), ("hard", 1), ("person", 0), ("hard", 2),
        ("adventure", 0), ("hard", 3), ("substitute", 0), ("person", 1),
        ("hard", 4), ("hard", 5), ("adventure", 1), ("person", 2),
        ("hard", 6), ("substitute", 1), ("person", 3), ("hard", 7),
        ("adventure", 2), ("person", 4), ("hard", 8), ("hard", 9),
        ("person", 5), ("hard", 10), ("substitute", 2), ("hard", 11),
    ]
    emitted = set()
    for k, idx in seq:
        if idx < len(picked[k]) and (k, idx) not in emitted:
            main.append(picked[k][idx])
            emitted.add((k, idx))
    # 兜底：序列没排满时把剩余项顺序补上
    for k in [x[0] for x in groups]:
        for i, x in enumerate(picked[k]):
            if (k, i) not in emitted:
                main.append(x)
                emitted.add((k, i))
    main = main[:CURATED_TOTAL]

    counts = {}
    for _, bucket, _ in main:
        counts[bucket] = counts.get(bucket, 0) + 1
    return {
        "items": main,
        "meta": {
            "curated": True,
            "total": len(main),
            "bucket_counts": counts,
            "quota": quota,
            "cast_available": bool(ctx.get("cast_available", True)),
            "person_signal": not no_cast,
        },
    }


# 有限精选的 bucket → 中文标签。细分 hard 档也给可读标签。
CURATED_TAG = {
    "hard_strict": "硬偏好·全中",
    "hard_partial": "硬偏好",
    "hard_union": "硬偏好·拓展",
    "person": "你喜欢的影人",
    "substitute": "平替出演",
    "adventure": "大冒险",
}


def to_items_curated(specs, by_id, brief_fn, dn, lang, zone="main"):
    """有限精选卡片：每部带 bucket / 中文标签 / 解释文案，供前端角标展示。"""
    out = []
    for mid, bucket, arg in specs:
        m = by_id.get(mid)
        if not m:
            continue
        b = brief_fn(m, dn, lang)
        b["tag"] = arg.get("label") or CURATED_TAG.get(bucket, "为你精选")
        b["bucket"] = bucket
        b["tag_key"] = bucket
        b["reason"] = arg.get("reason") or ""
        b["reason_args"] = {k: v for k, v in arg.items() if k not in ("reason",)}
        b["degraded"] = bool(arg.get("degraded"))
        b["zone"] = zone
        out.append(b)
    return out


# ---------------------------------------------------------------- 样本适配层
# 产品原则：电影/电视剧推荐机制与算法完全一致，区别仅在于喂进去的样本。
# 本函数把剧集样本翻译成与电影 pools/by_id 同构的结构，之后两条路径都调用
# 同一个 assemble_curated + to_items_curated，不再各写一套打分/配额/换批。
def adapt_tv_works(works, persona_genres=None, persona_hint="", anchor_genres=None,
                   th=None, lang_tags_of=None, hot_ids=None,
                   tv_graph=None, seeds=None):
    """剧集样本 → 统一 ctx。

    - 题材 genres_cn → _gs（与电影中文题材同源）
    - 质量分 vote_avg/10 → q；热度 vote_count → p；统一 pool='tv'
    - 保留原始字段供 work_brief 生成卡片
    - tv_graph（剧集演员图，与 rec_graph 同构）：
        有有效图 → cast_available=True，person/substitute 走精确主创/平替；
        无图      → cast_available=False，策略层自动走戏路降级（前向兼容）。
    """
    by_id, pools = {}, []
    for w in works:
        tid = int(w.get("id") or w.get("tmdb_id") or 0)
        if not tid:
            continue
        gs = set(w.get("genres_cn") or w.get("genres") or [])
        countries = [str(c).upper() for c in (w.get("countries") or w.get("country_names") or [])]
        region = str(w.get("region") or (countries[0] if countries else "")).lower()
        lt = w.get("lang_tags")
        if not lt and lang_tags_of:
            try:
                lt = lang_tags_of(w)
            except Exception:
                lt = []
        q = round(max(0, min(1, float(w.get("vote_avg") or 0) / 10.0)), 4)
        p = round(min(1, float(w.get("vote_count") or 0) / 30000.0), 4)
        # 以原始样本为底，补充电影侧同名字段；work_brief 依赖的原始字段原样保留
        m = dict(w)
        m.update({
            "id": tid, "tmdb_id": tid,
            "_gs": sorted(gs), "genres": sorted(gs),
            "region": region, "countries": countries,
            "lang_tags": sorted(str(x).lower() for x in (lt or []) if str(x)),
            "year": w.get("year") or 0,
            "q": q, "p": p, "pool": "tv",
            "title_cn": w.get("title_cn") or w.get("title_orig"),
            "title_orig": w.get("title_orig") or "",
            "type": w.get("type") or "series",
        })
        by_id[tid] = m
        pools.append({"id": tid, "q": q, "p": p, "pool": "tv"})
    g = tv_graph or {}
    pn = g.get("pn") or []
    has_graph = bool(pn) and bool(g.get("pm")) and bool(g.get("mp"))
    # 有效演员图：复用图的门槛；无图：默认门槛并走戏路降级（前向兼容）
    graph = {
        "mp": g.get("mp") or {}, "pm": g.get("pm") or [],
        "pn": pn, "sim": g.get("sim") or [], "th": g.get("th") or {},
    }
    # ctx["th"] 始终是 {pool: {base, high}}；优先用演员图自带的剧集门槛
    graph_th = (g.get("th") or {}).get("tv")
    th_eff = dict(th) if th else {}
    if graph_th:
        th_eff["tv"] = graph_th
    th_eff.setdefault("tv", {"base": 0.6, "high": 0.72})
    name_idx = {str(n): i for i, n in enumerate(pn)}
    return {
        "by_id": by_id, "pools": pools, "th": th_eff,
        "graph": graph,
        "tags": {}, "name_idx": name_idx, "seeds": seeds or {},
        "hot_ids": set(hot_ids or []),
        "cast_available": has_graph,
        "persona_genres": set(persona_genres or []),
        "persona_hint": persona_hint or "",
        "anchor_genres": set(anchor_genres or []),
    }
