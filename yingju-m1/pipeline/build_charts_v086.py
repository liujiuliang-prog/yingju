#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""榜单快照重建（v0.8.6）：Filmarks 推荐双榜 + 日本/韩国电影票房榜 + 日本/韩国经典剧集榜。

调用位置：GitHub Actions 每日构建在 build_hot.py 之后、kv_upload.py 之前。
设计原则：
  1. 只使用本地已收录作品（works_master），不编造评分/海报；缺片直接跳过。
  2. Filmarks 两榜参照官方 trend 页（今話題のおすすめ映画 / 今話題のおすすめドラマ），
     抓取失败或本地未收录时用近三年本地新片补足；note 中写清楚口径，不冒用 Filmarks 评分。
  3. 电影票房榜：日本/韩国分开，排名依据公开本土历史票房榜（豆瓣相关讨论与豆瓣评分并用），
     本站只展示片库已收录条目，评分来自本站快照。
  4. 经典剧集榜：参考豆瓣高分日剧/韩剧豆列与「日韩剧集 TOP250」的口碑口径，
     按本站评分 + 热度排序（口碑榜允许经典老片，不受近三年硬闸限制）。
  5. 其余榜单键保留原样，不破坏既有入口与缓存。
"""
import datetime
import json
import os
import re
import sys
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
CHARTS = os.path.join(SNAP, "charts.json")
WORKS = os.path.join(SNAP, "works_master.json")
YNOW = datetime.datetime.now().year

FILM_TREND = "https://filmarks.com/list/trend"
TV_TREND = "https://filmarks.com/list-drama/trend"

# 日本本土历史票房代表作（按公开票房量级降序）；只作为排序依据，评分仍取本站快照。
JP_BOX = [
    ("千与千寻", 308.0), ("你的名字。", 251.7), ("哈尔的移动城堡", 196.0),
    ("幽灵公主", 194.0), ("铃芽之旅", 148.7),
    ("鬼灭之刃：无限列车篇", 140.0), ("咒术回战0", 137.5),
    ("王者天下", 130.0), ("东京复仇者", 120.0),
]
# 日本/韩国口碑经典剧精选（豆瓣高分经典豆列与日韩剧集 TOP250 中本站已收录者）。
JP_CLASSIC_TV = ["白色巨塔", "非自然死亡", "重启人生", "胜者即是正义", "悠长假期",
                 "求婚大作战", "东京大饭店", "半泽直树", "东京爱情故事", "麻辣教师",
                 "深夜食堂", "四重奏", "仁医"]
KR_CLASSIC_TV = ["请回答1988", "机智的医生生活", "未生", "黑暗荣耀", "我叫金三顺", "大长今",
                 "秘密森林", "信号", "来自星星的你", "请回答1997", "请回答1994", "鱿鱼游戏"]
# 韩国本土历史票房代表作（按观影人次/票房量级降序）。
KR_BOX = [
    ("鸣梁海战", 1761), ("极限职业", 1626), ("与神同行：罪与罚", 1441),
    ("国际市场", 1426), ("老手", 1341), ("首尔之春", 1312),
    ("犯罪都市2", 1312), ("汉江怪物", 1301), ("7号房的礼物", 1286),
    ("辩护人", 1136), ("素媛", 1135), ("破墓", 1151),
    ("熔炉", 1107), ("犯罪都市4", 1100), ("寄生虫", 1031),
    ("白头山", 698),
]


def load_works():
    """读取本地片库白名单（works_master.json）。

    2026-12-25：该文件不在 git 里（.gitignore 排除整个 cloud/snapshot/），
    只在生产 KV 中存在，由 daily-hot.yml 前置的 `deploy/kv_download.py
    works_master` 拉回本地。缺失时必须**显式失败**而不是静默产出空榜 ——
    空榜会被上传并覆盖线上正常数据。
    """
    if not os.path.isfile(WORKS):
        raise SystemExit(
            "缺少片库主数据 %s：请先执行 `python3 deploy/kv_download.py works_master` "
            "从生产 KV 拉取（榜单依赖它做「本地已收录」校验与排序，缺失时拒绝产出）。"
            % WORKS
        )
    return json.load(open(WORKS, encoding="utf-8"))["items"]


def card(x):
    return {"id": x["id"], "title": x.get("title") or "", "poster_url": x.get("poster_url"),
            "rating": x.get("rating"), "rating_source": x.get("rating_source"),
            "year": x.get("year"), "popularity": x.get("popularity", 0), "type": x["type"]}


def make(charts, key, title, rows, note):
    seen, uniq = set(), []
    for r in rows:
        if r["id"] in seen:
            continue
        seen.add(r["id"])
        uniq.append(card(r))
    charts[key] = {"title": title, "count": len(uniq), "note": note, "items": uniq}
    print("  %-24s %3d  %s" % (key, len(uniq), title), flush=True)


def filmarks_titles(url):
    """从 Filmarks trend 页取「### 作品名」列表（仅供参考排序，失败返回空）。"""
    try:
        req = urllib.request.Request("https://r.jina.ai/" + url,
                                     headers={"User-Agent": "Mozilla/5.0"})
        txt = urllib.request.urlopen(req, timeout=25).read().decode("utf-8", "ignore")
        names = []
        for line in txt.splitlines():
            m = re.match(r"^###\s+(.+?)\s*$", line)
            if m and m.group(1) not in names:
                names.append(m.group(1))
        return names
    except Exception as e:
        print("  [warn] Filmarks 抓取失败：%s" % e, flush=True)
        return []


def exact_hits(works, names):
    idx = {}
    for x in works:
        for k in ("original_title", "title"):
            v = (x.get(k) or "").strip()
            if v:
                idx.setdefault(v, x)
    hit, seen = [], set()
    for n in names:
        w = idx.get(n)
        if w and w["id"] not in seen:
            seen.add(w["id"])
            hit.append(w)
    return hit


def box_list(works, pairs):
    """按票房排名匹配本地片库；一部作品只出现一次。"""
    out = []
    for name, gross in sorted(pairs, key=lambda p: -p[1]):
        cand = [x for x in works if x.get("title") == name]
        if not cand:
            cand = [x for x in works if name in (x.get("title") or "")]
        if not cand:
            continue
        cand = [x for x in cand if x.get("type") in ("movie", "anime")]
        if not cand:
            continue
        # 同名真人版优先于动画版（如「王者天下」2019 真人电影 vs 2012 动画）
        cand = sorted(cand, key=lambda z: (z.get("type") != "movie", abs((z.get("year") or 0) - 2019)))
        x = dict(cand[0])
        x["box_rank"] = gross
        out.append(x)
    return out


def classic_list(works, names):
    """按豆瓣高分经典名单顺序取本站已收录的真剧集，避免新剧/特摄误入。"""
    out, seen = [], set()
    for name in names:
        cand = [x for x in works if x.get("title") == name and x.get("type") == "series"
                and (x.get("year") or 0) <= YNOW - 3]
        if not cand:
            continue
        x = sorted(cand, key=lambda z: -(z.get("rating") or 0))[0]
        if x["id"] in seen:
            continue
        seen.add(x["id"])
        out.append(x)
    return out


def region_has(x, name):
    return name in (x.get("regions") or [])


def rebuild_hot_charts(charts, works, hot_path):
    """B6：实时热门三榜改为取 hot.json 对应 trending 组原始顺序 + 年份闸。

    根因（liu 8280702008）：charts 里的 hot_movie / hot_variety 是 build_works_master
    按 popularity 倒序写死的历史底稿（含 40% 评分权重、无时间窗），导致《教父》1972
    排「实时热门电影」第 3。换 sort 不能救底稿，必须按 hot.json 的 trending 口径重建。
    """
    if not os.path.isfile(hot_path):
        print("  [warn] 缺少 %s，跳过实时热门三榜重建" % hot_path, flush=True)
        return
    hot = json.load(open(hot_path, encoding="utf-8")) or {}
    groups = hot.get("groups") or {}
    by_id = {}
    for x in works:
        if x.get("tmdb_id") and x.get("id"):
            by_id[(x["type"], int(x["tmdb_id"]))] = x
    specs = (
        ("hot_movie", "实时热门电影", "movie_hot", "movie", YNOW - 2),
        ("hot_tv", "实时热门剧集", "series_hot", "series", YNOW - 2),
        ("hot_variety", "实时热门综艺", "variety_hot", "variety", YNOW - 1),
    )
    for key, title, gk, vtype, year_min in specs:
        seen, rows = set(), []
        for i, r in enumerate(groups.get(gk) or []):
            tid = int(r.get("tmdb_id") or 0)
            yr = int(r.get("year") or 0)
            if not tid or tid in seen or (yr and yr < year_min):
                continue
            w = by_id.get((vtype, tid)) or {}
            pu = str(r.get("poster") or w.get("poster_url") or "").replace("/w342/", "/w780/")
            seen.add(tid)
            rows.append({
                "id": w.get("id") or "%s%d" % (vtype[0], tid),
                "title": w.get("title") or r.get("title") or "",
                "poster_url": pu or None,
                "rating": w.get("rating") if w.get("rating") is not None else r.get("score"),
                "rating_source": w.get("rating_source") or r.get("source") or "tmdb",
                "year": yr or w.get("year"),
                # 非实时热度，仅用于组内序位与旧字段兼容（不再以 popularity 名义展示）
                "popularity": round(100.0 - min(len(rows), 49) * 1.5, 1),
                "type": vtype,
            })
            if len(rows) >= 49:
                break
        note = "TMDB 本周趋势（含当日趋势与近 30 天新片权重）+ 近 %d 年窗口" % (YNOW - year_min + 1)
        make(charts, key, title, rows, note)
    # B6 顺带复核：week_movie 标题「一周口碑电影」但 note 写「近一年作品」且按评分+热度混排
    wm = charts.get("week_movie")
    if wm:
        wm["note"] = "近一年作品，评分倒序（口碑榜，非热播趋势）"
        wm["items"] = sorted(wm.get("items") or [], key=lambda x: -(x.get("rating") or 0))[:49]
        wm["count"] = len(wm["items"])
        print("  %-24s %3d  %s（口径对齐）" % ("week_movie", wm["count"], wm.get("title")), flush=True)


def main():
    doc = json.load(open(CHARTS, encoding="utf-8"))
    charts = doc["charts"]
    works = load_works()
    print("charts rebuild v0.8.6 (YNOW=%d, works=%d)..." % (YNOW, len(works)), flush=True)
    rebuild_hot_charts(charts, works, os.path.join(SNAP, "hot.json"))

    # 1) Filmarks 推荐电影榜：参照 /list/trend；本地近三年新片（含动画）按热度+评分。
    trend_m = filmarks_titles(FILM_TREND)
    hit_m = [x for x in exact_hits(works, trend_m) if (x.get("year") or 0) >= YNOW - 3]
    pool_m = [x for x in works if x.get("type") in ("movie", "anime")
              and region_has(x, "日本") and (x.get("year") or 0) >= YNOW - 3
              and (x.get("rating") or 0) > 0]
    pool_m = sorted(pool_m, key=lambda x: (-(x.get("popularity") or 0), -(x.get("rating") or 0)))
    rows_m = hit_m + [x for x in pool_m if x["id"] not in {h["id"] for h in hit_m}]
    make(charts, "filmarks_rec_movie", "Filmarks推荐电影榜", rows_m[:49],
         "榜单选题参照 Filmarks「今話題のおすすめ映画」(filmarks.com/list/trend)；"
         "仅展示本站已收录的近三年新片，评分与海报取自本站片库，不冒用 Filmarks 评分。"
         + ("本次官方榜单抓取到 %d 部，本地命中 %d 部。" % (len(trend_m), len(hit_m)) if trend_m else "本次官方榜单抓取失败，按本地近三年新片生成。"))

    # 2) Filmarks 推荐电视剧榜：参照 /list-drama/trend；本地近三年真剧集按热度+评分。
    trend_t = filmarks_titles(TV_TREND)
    hit_t = exact_hits(works, trend_t)
    hit_t = [x for x in hit_t if x.get("type") == "series" and (x.get("year") or 0) >= YNOW - 3]
    pool_t = [x for x in works if x.get("type") == "series" and region_has(x, "日本")
              and (x.get("year") or 0) >= YNOW - 3 and (x.get("rating") or 0) > 0]
    pool_t = sorted(pool_t, key=lambda x: (-(x.get("popularity") or 0), -(x.get("rating") or 0)))
    rows_t = hit_t + [x for x in pool_t if x["id"] not in {h["id"] for h in hit_t}]
    make(charts, "rank_tv_filmarks", "Filmarks推荐电视剧榜", rows_t[:49],
         "榜单选题参照 Filmarks「今話題のおすすめドラマ」(filmarks.com/list-drama/trend)；"
         "仅展示本站已收录的近三年真剧集，评分与海报取自本站片库，不冒用 Filmarks 评分。"
         + ("本次官方榜单抓取到 %d 部，本地命中 %d 部。" % (len(trend_t), len(hit_t)) if trend_t else "本次官方榜单抓取失败，按本地近三年剧集生成。"))

    # 3) 日本 / 韩国电影票房榜（分开），依公开本土历史票房榜排序。
    make(charts, "box_jp_movie", "日本电影票房榜", box_list(works, JP_BOX),
         "日本本土电影历史票房代表作，按公开票房量级降序；豆瓣相关电影榜与本站评分并用，"
         "只展示本站已收录作品，评分来自本站片库快照。")
    make(charts, "box_kr_movie", "韩国电影票房榜", box_list(works, KR_BOX),
         "韩国本土电影历史票房代表作，按公开观影人次/票房量级降序；豆瓣相关电影榜与本站评分并用，"
         "只展示本站已收录作品，评分来自本站片库快照。")

    # 4) 日本 / 韩国经典剧集榜：口碑口径，允许经典老片。
    for key, title, names, region in (
        ("classic_jp_tv", "日本经典剧集榜", JP_CLASSIC_TV, "日本"),
        ("classic_kr_tv", "韩国经典剧集榜", KR_CLASSIC_TV, "韩国"),
    ):
        pool = classic_list(works, names)
        make(charts, key, title, pool[:49],
             "参考豆瓣高分%s剧集豆列与「日韩剧集 TOP250」的口碑经典口径，"
             "只列本站已收录的口碑代表作；口碑榜不设近三年硬闸，评分来自本站片库快照。" % region)

    # 2026-12-25：日期同时写到顶层与 meta.date。
    # 历史上只写 meta.date，而 hot.json / hot_search.json 写的是顶层 date，
    # 上传前的「快照日期必须是今天」校验只查顶层 → charts 永远被判「无日期」
    # → 榜单重建成功却被拦下、整条日更失败（实测 run 51779128491）。
    # 顶层补一份，与其他产线口径统一；meta.date 保留向后兼容。
    _now = datetime.datetime.now().strftime("%Y-%m-%d %H:%M")
    doc["date"] = _now
    doc["meta"] = {"date": _now,
                   "count": len(charts),
                   "note": "每日构建自动更新；v0.8.6 Filmarks 推荐双榜 / 日韩票房榜 / 日韩经典剧集榜"}
    json.dump(doc, open(CHARTS, "w", encoding="utf-8"), ensure_ascii=False)
    print("saved", CHARTS, "charts:", len(charts), flush=True)


if __name__ == "__main__":
    sys.exit(main())
