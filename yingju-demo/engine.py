#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 检索推荐引擎 v2

相比 v1 增加：
  · 内存索引（movie / tag / 导演 / 演员 / 关键词）——单次查询 < 60ms
  · 分面筛选 facets（每个选项带「加入后会剩多少」的真实计数）
  · 多字段搜索 search_multi（精确标题 / 标题近似 / 导演演员作品）
  · 推荐理由 reason（同导演 / 同演员 / 命中的偏好标签）
"""
import os, json, math, re, sqlite3, unicodedata

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "yingju-m1", "data")
MIRROR = os.path.join(DATA_DIR, "mirror.db")

DIM_WEIGHT = {"题材": 1.0, "题材子类": 0.7, "年代": 0.35, "节奏": 0.45,
              "基调": 0.5, "情绪反应": 0.5, "场面": 0.4, "叙事": 0.4,
              "深度": 0.35, "尺度": 0.2, "热度": 0.2}
STATE_W = {"want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
DOMAIN_NAME = {1: "中国大陆", 2: "中国香港·台湾", 3: "日本", 4: "韩国", 5: "美加", 6: "欧洲",
               7: "拉丁美洲", 8: "东南亚", 9: "印度"}

# 体验层维度（可参与筛选）
DIM_EXPERIENCE = ["节奏", "基调", "情绪反应", "场面", "叙事", "深度", "尺度"]


def norm(s):
    """片名归一化：全角→半角、去空格与标点、小写"""
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


class Engine:
    def __init__(self):
        self.db = sqlite3.connect(MIRROR, check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self._load_index()

    # ================= 索引 =================
    def _load_index(self):
        cols = ("tmdb_id, title_cn, title_orig, year, domain, vote_avg, vote_count, "
                "douban_score, poster_path, genres, runtime, overview, quality_tier")
        self.rows = [dict(r) for r in self.db.execute(f"SELECT {cols} FROM movie")]
        self.by_id = {r["tmdb_id"]: r for r in self.rows}
        for r in self.rows:
            r["_n_cn"] = norm(r["title_cn"])
            r["_n_orig"] = norm(r["title_orig"])
            r["_gs"] = set(json.loads(r["genres"] or "[]"))
            r["_score"] = r["douban_score"] or r["vote_avg"] or 0

        self.tags = {}          # mid -> {dim: [code]}
        self.tag_set = {}       # mid -> {dim: set(code)}
        for t in self.db.execute("SELECT movie_id, dimension, code FROM tag"):
            d = self.tags.setdefault(t["movie_id"], {})
            d.setdefault(t["dimension"], []).append(t["code"])
            self.tag_set.setdefault(t["movie_id"], {}).setdefault(t["dimension"], set()).add(t["code"])

        self.dirs = {}          # mid -> [director]
        self.casts = {}         # mid -> [actor]
        for p in self.db.execute("SELECT movie_id, role, name, ord FROM people ORDER BY ord"):
            if p["role"] == "director":
                self.dirs.setdefault(p["movie_id"], []).append(p["name"])
            elif p["role"] == "cast":
                self.casts.setdefault(p["movie_id"], []).append(p["name"])
        # 反向索引：人物 → 作品
        self.dir_films, self.cast_films = {}, {}
        for mid, names in self.dirs.items():
            for n in names:
                self.dir_films.setdefault(n, []).append(mid)
        for mid, names in self.casts.items():
            for n in names:
                self.cast_films.setdefault(n, []).append(mid)

        # 全局分布（无筛选时的 facet 基数，免重算）
        self._gdist = {}
        for r in self.rows:
            for g in r["_gs"]:
                self._gdist[("题材", g)] = self._gdist.get(("题材", g), 0) + 1
            self._gdist[("域", r["domain"])] = self._gdist.get(("域", r["domain"]), 0) + 1
            self._gdist[("年代", self.decade_of(r["year"]))] = self._gdist.get(("年代", self.decade_of(r["year"])), 0) + 1
            for dim, codes in self.tags.get(r["tmdb_id"], {}).items():
                for c in codes:
                    self._gdist[(dim, c)] = self._gdist.get((dim, c), 0) + 1

    @staticmethod
    def decade_of(year):
        if not year: return None
        if year < 1980: return "1980s前"
        return f"{year // 10 * 10}s"

    # ================= 偏好 =================
    def build_profile(self, user_marks):
        prof, dom_pos = {}, {}
        for mid, state in user_marks:
            w = STATE_W.get(state)
            if not w: continue
            r = self.by_id.get(mid)
            if not r: continue
            dom = r["domain"]
            dom_pos[dom] = dom_pos.get(dom, 0) + max(w, 0)
            for dim, codes in self.tags.get(mid, {}).items():
                for c in codes:
                    k = (dom, dim, c)
                    prof[k] = prof.get(k, 0) + w * DIM_WEIGHT.get(dim, 0.3)
        total = sum(dom_pos.values()) or 1
        return prof, {d: v / total for d, v in dom_pos.items()}

    def score(self, r, prof):
        s = 0.0
        for dim, codes in self.tags.get(r["tmdb_id"], {}).items():
            for c in codes:
                k = (r["domain"], dim, c)
                if k in prof: s += prof[k]
        base = math.tanh(s / 2.2)
        conf = min(1.0, math.log10(max(r["vote_count"] or 10, 10)) / 3.6)
        quality = min(max(((r["vote_avg"] or 0) - 6.5) / 2.0, 0), 1)
        if r["douban_score"]: quality = max(quality, min((r["douban_score"] - 6.0) / 3.0, 1))
        return 0.62 * base * conf + 0.38 * quality, base * conf

    # ================= 推荐理由 =================
    def reason(self, r, prof, liked_ids, slot="稳推"):
        if slot == "探索":
            return "高分精品 · 你的口味边缘"
        # 同导演
        for d in self.dirs.get(r["tmdb_id"], []):
            for mid in liked_ids:
                if mid != r["tmdb_id"] and d in self.dirs.get(mid, []):
                    return f"同导演 · {d}"
        # 同演员
        for a in self.casts.get(r["tmdb_id"], [])[:3]:
            for mid in liked_ids:
                if mid != r["tmdb_id"] and a in self.casts.get(mid, [])[:3]:
                    return f"同主演 · {a}"
        # 命中偏好标签：只用题材/子类（基调情绪层规则标注噪声较大，不用于解释）
        hits = []
        for dim, boost in (("题材子类", 1.25), ("题材", 1.0)):
            for c in self.tags.get(r["tmdb_id"], {}).get(dim, []):
                w = prof.get((r["domain"], dim, c))
                if w and w > 0: hits.append((w * boost, c))
        if hits:
            hits.sort(reverse=True)
            seen, words = set(), []
            for w, c in hits:
                if c in seen: continue
                seen.add(c); words.append(c)
                if len(words) >= 2: break
            return "因为你偏好 · " + " / ".join(words)
        return "匹配你的整体口味"

    # ================= 12 宫格 =================
    def grid(self, user_marks, exclude_ids):
        prof, share = self.build_profile(user_marks)
        liked_ids = [m for m, s in user_marks if s in ("want_watch", "watched")]
        empty = not prof
        cands = []
        for r in self.rows:
            if r["tmdb_id"] in exclude_ids: continue
            if empty and (r["vote_count"] or 0) < 500: continue
            sc, aff = self.score(r, prof)
            cands.append((sc, aff, r))
        pref_special = any(dim == "题材" and c in ("纪录片", "音乐歌舞") for (_, dim, c) in prof)
        if not pref_special:
            cands = [c for c in cands if not (c[2]["_gs"] & {"纪录片", "音乐歌舞"})]
        if prof:
            cands = [c for c in cands if (c[2]["vote_count"] or 0) >= 150] or cands
        cands.sort(key=lambda x: -x[0])

        # 「剧情」是泛题材，几乎每片都有，不参与同质化限制
        SOFT = {"剧情"}
        def ess(r): return r["_gs"] - SOFT
        picked, genre_cnt = [], {}
        quota = {d: max(1, round(10 * w)) for d, w in (share or {5: 1.0}).items()}
        fixed, rest = [], []
        for sc, aff, r in cands[:1200]:
            d = r["domain"]
            if quota.get(d, 0) > 0 and len(fixed) < 10 and not any(genre_cnt.get(g, 0) >= 3 for g in ess(r)):
                fixed.append((sc, aff, r)); quota[d] -= 1
                for g in ess(r): genre_cnt[g] = genre_cnt.get(g, 0) + 1
            else:
                rest.append((sc, aff, r))
        picked = fixed[:10]
        taken = {r["tmdb_id"] for _, _, r in picked}
        for sc, aff, r in rest:
            if len(picked) >= 10: break
            if r["tmdb_id"] in taken: continue
            if any(genre_cnt.get(g, 0) >= 3 for g in ess(r)): continue
            if empty and (r["_gs"] & {"纪录片", "音乐歌舞"}) and genre_cnt.get("_sp", 0) >= 1: continue
            if empty and (r["_gs"] & {"纪录片", "音乐歌舞"}): genre_cnt["_sp"] = genre_cnt.get("_sp", 0) + 1
            picked.append((sc, aff, r)); taken.add(r["tmdb_id"])
            for g in ess(r): genre_cnt[g] = genre_cnt.get(g, 0) + 1

        top_genres = set().union(*[ess(r) for _, _, r in picked[:5]]) if picked else set()
        explore = []
        for sc, aff, r in cands[:1200]:
            if len(explore) >= 2: break
            if r["tmdb_id"] in taken: continue
            if r["quality_tier"] != 1: continue
            if r["_gs"] & {"纪录片", "音乐歌舞"}: continue
            if aff >= 0.30 or aff <= -0.15: continue
            if (r["vote_count"] or 0) < 800: continue
            if ess(r) == top_genres: continue
            if any(e[2]["domain"] == r["domain"] for e in explore): continue
            explore.append((sc, aff, r)); taken.add(r["tmdb_id"])

        if len(explore) < 2:
            for sc, aff, r in cands[:1200]:
                if len(explore) >= 2: break
                if r["tmdb_id"] in taken or r["quality_tier"] != 1: continue
                if r["_gs"] & {"纪录片", "音乐歌舞"}: continue
                if (r["vote_count"] or 0) < 500: continue
                if aff >= 0.45 or aff <= -0.35: continue
                if any(e[2]["domain"] == r["domain"] for e in explore): continue
                explore.append((sc, aff, r)); taken.add(r["tmdb_id"])

        if len(picked) + len(explore) < 12:
            seen = {r["tmdb_id"] for _, _, r in picked + explore}
            sg, sd = {}, {}
            for _, _, r in picked:
                for g in ess(r): sg[g] = sg.get(g, 0) + 1
                sd[r["domain"]] = sd.get(r["domain"], 0) + 1
            for sc, aff, r in cands:
                if len(picked) + len(explore) >= 12: break
                if r["tmdb_id"] in seen: continue
                if (r["vote_count"] or 0) < 300 or (r["vote_avg"] or 0) < 7.5: continue
                if any(sg.get(g, 0) >= 2 for g in ess(r)): continue
                if sd.get(r["domain"], 0) >= 4: continue
                explore.append((sc, aff, r)); seen.add(r["tmdb_id"])
                for g in ess(r): sg[g] = sg.get(g, 0) + 1
                sd[r["domain"]] = sd.get(r["domain"], 0) + 1
        return picked, explore, prof, liked_ids

    # ================= 筛选 =================
    def _match(self, r, cond):
        """cond: dict(genres, subs, domains, decades, score_min, score_max, dims{维度:[值]})"""
        if cond.get("domains") and r["domain"] not in cond["domains"]: return False
        if cond.get("decades"):
            ds = {self.decade_of(r["year"]) for _ in (0,)}
            if (self.decade_of(r["year"]) or "") not in cond["decades"]: return False
        if cond.get("genres") and not cond["genres"].issubset(r["_gs"]): return False
        sc = r["_score"]
        if sc < cond.get("score_min", 0) or sc > cond.get("score_max", 10): return False
        ts = self.tag_set.get(r["tmdb_id"], {})
        if cond.get("subs"):
            if not (ts.get("题材子类", set()) & cond["subs"]): return False
        for dim, vals in (cond.get("dims") or {}).items():
            if vals and not (ts.get(dim, set()) & vals): return False
        return True

    @staticmethod
    def _build_cond(genres, subs, domains, decades, score_min, score_max, dims):
        return {"genres": set(genres or []), "subs": set(subs or []),
                "domains": set(domains or []), "decades": set(decades or []),
                "score_min": score_min if score_min is not None else 0,
                "score_max": score_max if score_max is not None else 10,
                "dims": {k: set(v) for k, v in (dims or {}).items() if v}}

    def filter_ex(self, genres=None, subs=None, domains=None, decades=None,
                  score_min=0, score_max=10, dims=None, sort="mix",
                  limit=60, offset=0, people=None):
        cond = self._build_cond(genres, subs, domains, decades, score_min, score_max, dims)
        rows = [r for r in self.rows if self._match(r, cond)]
        if people:
            rows = [r for r in rows if people in self.dirs.get(r["tmdb_id"], [])
                    or people in self.casts.get(r["tmdb_id"], [])]
        key = {
            "mix": lambda r: -(0.55 * (r["douban_score"] or 0) + 0.45 * (r["vote_avg"] or 0)),
            "score": lambda r: -r["_score"],
            "year": lambda r: -(r["year"] or 0),
            "hot": lambda r: -(r["vote_count"] or 0),
            "douban": lambda r: -(r["douban_score"] or 0),
        }.get(sort, lambda r: -r["_score"])
        rows.sort(key=key)
        return rows[offset:offset + limit], len(rows)

    def facets(self, genres=None, subs=None, domains=None, decades=None,
               score_min=0, score_max=10, dims=None, sub_map=None):
        """分面计数：每个选项 = 「在其他条件不变、只把这一项加进来」的结果数"""
        cond = self._build_cond(genres, subs, domains, decades, score_min, score_max, dims)
        base = [r for r in self.rows if self._match(r, cond)]
        out = {"题材": {}, "题材子类": {}, "域": {}, "年代": {}, "体验": {}, "total": len(base)}

        # 无任何条件时直接用全局分布，避免全表重算
        pure = not (cond["genres"] or cond["subs"] or cond["domains"] or cond["decades"]
                    or cond["dims"] or cond["score_min"] > 0 or cond["score_max"] < 10)
        if pure:
            for (dim, code), n in self._gdist.items():
                if dim == "题材": out["题材"][code] = n
                elif dim == "域": out["域"][code] = n
                elif dim == "年代": out["年代"][code] = n
                elif dim in DIM_EXPERIENCE: out["体验"].setdefault(dim, {})[code] = n
            for mid, ts in self.tag_set.items():
                for c in ts.get("题材子类", ()):
                    out["题材子类"][c] = out["题材子类"].get(c, 0) + 1
            return out

        for r in base:
            for g in r["_gs"]:
                out["题材"][g] = out["题材"].get(g, 0) + 1
            out["域"][r["domain"]] = out["域"].get(r["domain"], 0) + 1
            dc = self.decade_of(r["year"])
            if dc: out["年代"][dc] = out["年代"].get(dc, 0) + 1
            for dim, codes in self.tag_set.get(r["tmdb_id"], {}).items():
                if dim == "题材子类":
                    for c in codes: out["题材子类"][c] = out["题材子类"].get(c, 0) + 1
                elif dim in DIM_EXPERIENCE:
                    for c in codes:
                        out["体验"].setdefault(dim, {})
                        out["体验"][dim][c] = out["体验"][dim].get(c, 0) + 1
        return out

    # ================= 搜索 =================
    def search_multi(self, q, limit=24):
        qq = norm(q)
        if not qq:
            return {"exact": [], "title": [], "people": [], "keyword": []}
        exact, title_hit, people_hit = [], [], []
        for r in self.rows:
            cn, orig = r["_n_cn"], r["_n_orig"]
            if cn == qq or (orig and orig == qq):
                exact.append(r); continue
            if qq in cn or (orig and qq in orig):
                title_hit.append(r)
        # 人物（导演/演员）
        ql = str(q).strip().lower()
        hits = []
        for name, mids in self.dir_films.items():
            if ql in name.lower():
                hits.append((name, "导演", mids))
        for name, mids in self.cast_films.items():
            if ql in name.lower():
                hits.append((name, "演员", mids))
        hits.sort(key=lambda x: (x[1] != "导演", -len(x[2])))
        seen_films, who_by_film = set(), {}
        for name, role, mids in hits[:3]:
            films = sorted([self.by_id[m] for m in mids if m in self.by_id],
                           key=lambda r: -r["_score"])
            for f in films:
                if f["tmdb_id"] in seen_films: continue
                seen_films.add(f["tmdb_id"])
                people_hit.append({**f, "_who": f"{role} · {name}"})
        # 关键词
        kw_hit = []
        for p in self.db.execute("SELECT movie_id, name FROM people WHERE role='keyword' AND name_lower LIKE ? LIMIT 400",
                                 (f"%{ql}%",)):
            r = self.by_id.get(p["movie_id"])
            if r: kw_hit.append({**r, "_who": f"关键词 · {p['name']}"})
        kw_hit.sort(key=lambda r: -r["_score"])

        def rank(rs, prefix_bonus=True):
            return sorted(rs, key=lambda r: (0 if (prefix_bonus and (r["_n_cn"].startswith(qq) or r["_n_orig"].startswith(qq))) else 1,
                                             -r["_score"], -(r["vote_count"] or 0)))
        return {"exact": rank(exact)[:limit], "title": rank(title_hit)[:limit],
                "people": people_hit[:limit], "keyword": kw_hit[:limit]}

    # ================= 详情 =================
    def detail(self, mid):
        r = self.by_id.get(mid)
        if not r: return None
        d = dict(r)
        d["tags"] = self.tags.get(mid, {})
        d["directors"] = self.dirs.get(mid, [])
        d["cast"] = self.casts.get(mid, [])[:8]
        d.pop("_gs", None); d.pop("_n_cn", None); d.pop("_n_orig", None); d.pop("_score", None)
        return d

    # 兼容 v1 接口
    def filter(self, genres=None, domains=None, decades=None, score_min=6.5, score_max=10.0, subs=None, limit=60):
        rows, _ = self.filter_ex(genres, subs, domains, decades, score_min, score_max, None, "mix", limit, 0)
        return rows

    def search(self, q, limit=24):
        s = self.search_multi(q, limit)
        return s["exact"] + s["title"], s["people"]
