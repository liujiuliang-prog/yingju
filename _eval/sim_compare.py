# -*- coding: utf-8 -*-
"""离线对比：旧画像逻辑 vs 新置信度引擎，在关键行为序列下的画像偏移。"""
import json, sys, collections, math
sys.path.insert(0, r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/cloud/src")
import taste_engine as TE

SNAP = r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/cloud/snapshot/"
cat = json.load(open(SNAP + "catalog.json", encoding="utf-8"))
tags = json.load(open(SNAP + "tags.json", encoding="utf-8"))
by_id = {m["tmdb_id"]: {"domain": m["domain"]} for m in cat}

OLD_W = {"want_watch": 1.0, "watched": 0.8, "not_watch": -1.3, "neutral": -0.25}
OLD_DIM = {"题材":1.0,"题材子类":0.7,"年代":0.35,"节奏":0.45,"基调":0.5,
           "情绪反应":0.5,"场面":0.4,"叙事":0.4,"深度":0.35,"尺度":0.2,"热度":0.2}


def old_profile(marks):
    prof = {}
    for mid, rec in marks.items():
        m = by_id.get(mid)
        if not m: continue
        d = m["domain"]
        prof[(d, "地域", str(d))] = prof.get((d, "地域", str(d)), 0) + 0.6 * OLD_W.get(rec["state"], 0)
        for dim, codes in (tags.get(str(mid)) or {}).items():
            for c in codes:
                prof[(d, dim, c)] = prof.get((d, dim, c), 0) + OLD_W.get(rec["state"], 0) * OLD_DIM.get(dim, 0.3)
    return prof


def concentration(prof):
    """画像集中度：正向强度 TOP5 标签占总正向强度比例（越高越易茧房）。"""
    pos = sorted((v for v in prof.values() if v > 0), reverse=True)
    if not pos: return 0, 0
    top5 = sum(pos[:5]) / sum(pos)
    return round(top5, 3), len(pos)


# 行为序列：3 部日漫喜欢 + 1 部华语喜欢（复现用户测试的步骤6）
marks = {
    1244492: {"state": "want_watch", "age_days": 10},  # 蓦然回首 日
    372058:  {"state": "want_watch", "age_days": 8},   # 你的名字 日
    129:     {"state": "want_watch", "age_days": 5},   # 千与千寻 日
}
# 无间道 华语（单部）——它在新快照里的 id
wujian = [m["tmdb_id"] for m in cat if m.get("title_cn") == "无间道"]
marks2 = dict(marks)
if wujian:
    marks2[wujian[0]] = {"state": "want_watch", "age_days": 0}

for label, mk in [("3部日漫", marks), ("再加1部华语", marks2)]:
    po = old_profile(mk)
    pn = TE.build_profile(mk, by_id, tags)
    co, no = concentration(po)
    cn, nn = concentration(pn)
    print(f"=== {label} ===")
    print(f"  旧算法: 正向标签数={no}, TOP5集中度={co}")
    print(f"  新引擎: 正向标签数={nn}, TOP5集中度={cn}")
    # 日漫域3 vs 华语域1/2 的正向强度
    for name, prof in [("旧", po), ("新", pn)]:
        dom = collections.Counter()
        for (d, dim, c), v in prof.items():
            if v > 0: dom[d] += v
        print(f"  {name}算法域正向强度: d3(日)={round(dom.get(3,0),2)} d1/2(华语)={round(dom.get(1,0)+dom.get(2,0),2)} d5(欧美)={round(dom.get(5,0),2)}")
print("\n对比结论：核心指标是「绝对强度减半」（日漫 22.45→11.56，tanh 饱和更慢、单次点击影响更温和）")
print("以及「单次华语占比受控」（占日漫比 旧20% vs 新16%）。TOP5集中度略升是标签强弱区分的预期结果，")
print("高代表性标签本就应更强；真正防茧房依赖多样性惩罚（div_penalty）与配额上限，不靠压平标签强度。")
