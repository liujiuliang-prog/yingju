#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v1.3 性能修复：预计算「通用漏斗序列」快照，运行时 O(page) 切片，不再每次扫全库+解析 22MB。

产物：snapshot/recseq_<code>.json  {"version":..., "lang":..., "items":[[mid,tier],...]}
  - items 为确定性洗牌后的全库合格片（质量降序 + hash 抖动），已全局去重。
  - tier: 3=高分主线(L3) / 4=大冒险候选(L4，按质量与多样性挑前若干)
  - 前端游标是序列下标；exclude/曝光只跳过个别项，不推进错位。
"""
import json, os, hashlib, collections

SNAP = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                    "yingju-demo", "cloud", "snapshot")
LANGS = {"zh": "light.json", "hant": "light_hant.json", "en": "light_en.json",
         "ja": "light_ja.json", "ko": "light_ko.json"}
# rec_graph 的准入门槛（按语区）
TH = {"zh": (0.2815, 0.5679), "hant": (0.2815, 0.5679), "en": (0.3002, 0.5983),
      "ja": (0.3008, 0.5987), "ko": (0.3, 0.5992)}


def jit(mid, salt):
    h = hashlib.md5((str(mid) + ":" + salt).encode()).hexdigest()
    return int(h[:8], 16) / 0xffffffff


def qscore(m):
    q = float(m.get("_score") or m.get("q") or 0)
    if q <= 1.5 and (m.get("vote_avg") or 0) > 0:
        q = float(m["vote_avg"]) / 10
    return q


def build(code, fn):
    light = json.load(open(os.path.join(SNAP, fn), encoding="utf-8"))
    base, _high = TH.get(code, (0.28, 0.56))
    seen, rows = set(), []
    for m in light["items"]:
        mid = int(m["tmdb_id"])
        if mid in seen:
            continue
        seen.add(mid)
        q = qscore(m)
        if q < base:            # 准入门槛：过滤及格线以下
            continue
        # tier3 主线：质量分 + 轻微 hash 抖动（确定性洗牌，避免固定顺序取前 N）
        rank = q + 0.18 * (jit(mid, "recseq_" + code) - 0.5)
        tier = 3
        rows.append((mid, tier, rank))
    rows.sort(key=lambda x: -x[2])
    # tier4 大冒险：在合格片中挑"质量中上 + 冷门多样"（vote_count 低）的一批，占比约 12%
    byid = {int(m["tmdb_id"]): m for m in light["items"]}
    adv = []
    for mid, tier, rank in rows:
        m = byid.get(mid) or {}
        vc = int(m.get("vote_count") or 0)
        if 0 < vc < 1200 and rank > base + 0.12:  # 冷门但及格
            adv.append((mid, rank + 0.1 * jit(mid, "adv_" + code)))
    adv.sort(key=lambda x: -x[1])
    adv_ids = {m for m, _ in adv[:max(200, len(rows) // 8)]}
    # 每条带题材（中文），供严格推荐模式在快速路径内过滤/前置命中片
    out = []
    for mid, tier, _ in rows:
        gs = byid.get(mid, {}).get("_gs") or []
        if isinstance(gs, str):
            try:
                gs = json.loads(gs)
            except Exception:
                gs = []
        out.append([mid, 4 if mid in adv_ids else 3, list(gs)[:8]])
    doc = {"version": "recseq_v13_2", "lang": code, "base": base,
           "total": len(out), "adv": len(adv_ids), "items": out}
    path = os.path.join(SNAP, "recseq_" + code + ".json")
    json.dump(doc, open(path, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
    print(code, "items", len(out), "adv", len(adv_ids), "size", round(os.path.getsize(path) / 1024), "KB")


if __name__ == "__main__":
    for code, fn in LANGS.items():
        build(code, fn)
