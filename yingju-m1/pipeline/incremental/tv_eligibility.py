#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""电视剧 eligible 判定（用户提供《eligibility.py.txt》原算法）。

判定口径（base 6.5 + 兜底）：
  1. 基本盘：vote_average >= 6.5
  2. 兜底区间：[5.8, 6.5) 且 vote_count >= 50，且满足以下任一：
       - 按首播年份 vote_count Top 50（等价于电影的“年度票房 Top”）
       - 近 2 年 popularity Top 50（缓解新剧票数累积慢）
       - 东亚 JP/KR/CN/TW/HK 按 (年份, 国家) popularity Top 50（缓解欧美站打分偏少）
       - 最高单季均分 >= 7.0（单季高分兜底，经典老剧）

compute_tv_eligibility 与原附件语义完全一致；compute_tv_eligibility_detail
额外返回命中理由，并用断言保证与前者逐条一致。
"""
from collections import defaultdict
from dataclasses import dataclass
from typing import Iterable, List, Optional, Set, Tuple


@dataclass
class TVShow:
    tmdb_id: int
    first_air_year: Optional[int]      # 首播年份，如 2016
    vote_average: float                 # TMDB 总均分
    vote_count: int                     # 评分人数
    popularity: float                   # TMDB 热度
    origin_country: List[str]           # 如 ["US"], ["JP"], ["KR"], ["CN"]
    max_season_rating: Optional[float] = None  # 可选：最高单季均分


def _build_top_sets(show_list, *, current_year=2026, yearly_top_n=50,
                    recent_years_window=2, recent_pop_top_n=50,
                    asia_pop_top_n=50):
    by_year = defaultdict(list)
    for s in show_list:
        if s.first_air_year is not None:
            by_year[s.first_air_year].append(s)

    yearly_top_ids: Set[int] = set()
    for _, group in by_year.items():
        ranked = sorted(group, key=lambda x: (x.vote_count, x.popularity), reverse=True)
        for s in ranked[:yearly_top_n]:
            yearly_top_ids.add(s.tmdb_id)

    recent_shows = [
        s for s in show_list
        if s.first_air_year is not None and (current_year - s.first_air_year) <= recent_years_window
    ]
    recent_top_ids: Set[int] = {
        s.tmdb_id
        for s in sorted(recent_shows, key=lambda x: x.popularity, reverse=True)[:recent_pop_top_n]
    }

    asia_codes = {"JP", "KR", "CN", "TW", "HK"}
    asia_by_year: dict[Tuple[int, str], List[TVShow]] = defaultdict(list)
    for s in show_list:
        if s.first_air_year is not None:
            for c in s.origin_country:
                if c in asia_codes:
                    asia_by_year[(s.first_air_year, c)].append(s)

    asia_top_ids: Set[int] = set()
    for _, group in asia_by_year.items():
        ranked = sorted(group, key=lambda x: x.popularity, reverse=True)
        for s in ranked[:asia_pop_top_n]:
            asia_top_ids.add(s.tmdb_id)

    return yearly_top_ids, recent_top_ids, asia_top_ids


def compute_tv_eligibility(
    shows: Iterable[TVShow],
    *,
    current_year: int = 2026,
    base_min_rating: float = 6.5,
    fallback_min_rating: float = 5.8,
    yearly_top_n: int = 50,
    recent_years_window: int = 2,
    recent_pop_top_n: int = 50,
    asia_pop_top_n: int = 50,
    season_peak_min_rating: float = 7.0,
    min_vote_count_for_fallback: int = 50,
    top_sets: Optional[dict] = None,
) -> dict[int, bool]:
    show_list = list(shows)
    if top_sets is None:
        yearly_top_ids, recent_top_ids, asia_top_ids = _build_top_sets(
            show_list, current_year=current_year, yearly_top_n=yearly_top_n,
            recent_years_window=recent_years_window,
            recent_pop_top_n=recent_pop_top_n, asia_pop_top_n=asia_pop_top_n)
    else:
        yearly_top_ids = set(top_sets.get("yearly_top_ids") or [])
        recent_top_ids = set(top_sets.get("recent_top_ids") or [])
        asia_top_ids = set(top_sets.get("asia_top_ids") or [])

    results: dict[int, bool] = {}
    for s in show_list:
        if s.vote_average >= base_min_rating:
            results[s.tmdb_id] = True
            continue
        in_band = (
            fallback_min_rating <= s.vote_average < base_min_rating
            and s.vote_count >= min_vote_count_for_fallback
        )
        if not in_band:
            results[s.tmdb_id] = False
            continue
        is_season_peak_hit = (
            s.max_season_rating is not None and s.max_season_rating >= season_peak_min_rating
        )
        results[s.tmdb_id] = (
            s.tmdb_id in yearly_top_ids
            or s.tmdb_id in recent_top_ids
            or s.tmdb_id in asia_top_ids
            or is_season_peak_hit
        )
    return results


def compute_tv_eligibility_detail(
    shows: Iterable[TVShow],
    **kwargs,
) -> dict[int, dict]:
    """与 compute_tv_eligibility 同源，返回 {tmdb_id: {eligible, reason, hits}}。"""
    show_list = list(shows)
    plain = compute_tv_eligibility(show_list, **kwargs)
    cur = kwargs.get("current_year", 2026)
    base = kwargs.get("base_min_rating", 6.5)
    floor = kwargs.get("fallback_min_rating", 5.8)
    min_vc = kwargs.get("min_vote_count_for_fallback", 50)
    peak = kwargs.get("season_peak_min_rating", 7.0)
    top_sets = kwargs.get("top_sets")
    if top_sets is None:
        yearly_top_ids, recent_top_ids, asia_top_ids = _build_top_sets(
            show_list, current_year=cur,
            yearly_top_n=kwargs.get("yearly_top_n", 50),
            recent_years_window=kwargs.get("recent_years_window", 2),
            recent_pop_top_n=kwargs.get("recent_pop_top_n", 50),
            asia_pop_top_n=kwargs.get("asia_pop_top_n", 50),
        )
    else:
        yearly_top_ids = set(top_sets.get("yearly_top_ids") or [])
        recent_top_ids = set(top_sets.get("recent_top_ids") or [])
        asia_top_ids = set(top_sets.get("asia_top_ids") or [])
    out = {}
    for s in show_list:
        hits = []
        if s.vote_average >= base:
            hits.append("base>=6.5")
        else:
            in_band = floor <= s.vote_average < base and s.vote_count >= min_vc
            if in_band:
                if s.tmdb_id in yearly_top_ids:
                    hits.append("yearly_vote_top50")
                if s.tmdb_id in recent_top_ids:
                    hits.append("recent_pop_top50")
                if s.tmdb_id in asia_top_ids:
                    hits.append("asia_year_country_pop_top50")
                if s.max_season_rating is not None and s.max_season_rating >= peak:
                    hits.append("season_peak>=7.0")
        ok = bool(hits)
        assert ok == plain[s.tmdb_id], "detail 与算法判定不一致: %s" % s.tmdb_id
        out[s.tmdb_id] = {"eligible": ok, "reason": "|".join(hits) or "rejected", "hits": hits}
    return out
