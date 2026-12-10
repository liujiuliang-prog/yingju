#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""【推测版】基于旧库 seed_talents v1.2 生成影人平替映射表。

注意：契约指定的 talent_library_v2_frontend.json（带性别 g + 预计算向量 s/c）
尚未下发。本脚本用旧库粗粒度标签 **推测** 一版，字段按契约 v2 口径组织，
等真数据到位后用同样的查表结构替换即可。

相对现有 talent_reco 算法，本推测版增加契约强调的三道护栏：
  1) 地域圈层 cohort 一致（华语/日韩/欧美/欧洲），挡掉 KR 女团→CN 老戏骨
  2) 偶像生态隔离（Eco_Idol 只配偶像）
  3) 已知性别软过滤（旧库无 g 字段，用一线名单推断，'? '表示未知）

输出：
  output/talent_substitute_map_v2guess.json  完整 1041 人映射表
  ../平替映射表_预览.html                      可视化预览（放 /workspace 根）
"""
import json
import os
import sys
from collections import Counter

BASE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(BASE, "cloud", "src"))
import talent_reco as TR  # noqa: E402

SEEDS = os.path.join(BASE, "cloud", "snapshot", "seed_talents.json")
OUT_JSON = os.path.join(BASE, "output", "talent_substitute_map_v2guess.json")
OUT_HTML = os.path.join(os.path.dirname(BASE), "平替映射表_预览.html")

TOP_N = 3
CALC_N = 60
# 给 S+A 级大牌生成映射（种子）；平替候选池用全库，但优先 S/A 级，避免大牌配到 B 级绿叶
SEED_LEVELS = {"S", "A"}
PREFERRED_SUB_LEVELS = {"S", "A"}

# region → 地域圈层（契约"同文化/跨文化"的旧库近似）
COHORT = {
    "CN": "cn", "HK": "cn", "TW": "cn",
    "JP": "jk", "KR": "jk",
    "US_CA": "west", "Europe": "west", "Other": "other",
}
# 已知女性一线名单（旧库无性别字段，仅用于软过滤+展示；v2 到位后直接用 g 字段）
KNOWN_FEMALE = set("""
Dahyun Beyoncé 玛丽亚·凯莉 哈里·贝瑞 滨崎步 新垣结衣 石原里美 长泽雅美
巩俐 章子怡 张曼玉 林青霞 王祖贤 舒淇 桂纶镁 汤唯 姚晨 周迅 赵薇 李冰冰 范冰冰
斯嘉丽·约翰逊 安吉丽娜·朱莉 娜塔莉·波特曼 妮可·基德曼 凯特·温斯莱特 梅丽尔·斯特里普
朱迪·福斯特 朱莉娅·罗伯茨 桑德拉·布洛克 詹妮弗·劳伦斯 艾玛·沃森 凯拉·奈特莉
奥黛丽·赫本 格蕾丝·凯利 英格丽·褒曼 费雯·丽 索菲亚·罗兰 卡特琳娜·德诺芙
天海祐希 松岛菜菜子 木村佳乃 广末凉子 苍井优 宫崎葵 北川景子 松隆子 田中裕子
风吹纯 树木希树 广濑铃 有村架纯 吉高由里子 石桥静河 玛丽莲·梦露 贝蒂·戴维斯
凯瑟琳·赫本 格蕾丝·凯利 朱迪·加兰 芭芭拉·斯坦威克 琼·克劳馥 奥利维亚·德哈维兰
""".split())
# 已知男性名单（旧库无性别；已知的一方只与同性或未知方匹配）
KNOWN_MALE = set("""
木村拓哉 山下智久 目黑莲 道枝骏佑 坂口健太郎 妻夫木聪 役所广司 本木雅弘 高仓健
西田敏行 小林薰 光石研 堺雅人 二宫和也 佐藤浩市 相叶雅纪 三浦春马
李雪健 陈道明 张丰毅 梁朝伟 金城武 刘德华 周润发 成龙 李连杰 周星驰 吴彦祖 谢霆锋 吴镇宇
汤姆·克鲁斯 小罗伯特·唐尼 克里斯·埃文斯 克里斯·海姆斯沃斯 丹泽尔·华盛顿 威尔·史密斯
马龙·白兰度 肖恩·康纳利 皮尔斯·布鲁斯南 乔治·克鲁尼 休·格兰特 克里斯托弗·诺兰
布拉德·皮特 奥兰多·布鲁姆 克拉克·盖博 加里·库珀 克林特·伊斯特伍德
""".split())


def cohort_of(rec):
    region = (rec or {}).get("region") or ""
    # Other 圈混杂：其中大量是欧美明星（妮可·基德曼/罗素·克劳/法斯宾德等），
    # region 标 Other 只是因为这个库按"配额来源"分圈。按 race 分流到对应文化圈。
    if region == "Other":
        race = TR.race_of(rec)
        if race in ("White", "Latino", "Black"):
            return "west"
        return "other"
    return COHORT.get(region, "other")


def gender_of(rec):
    name = (rec or {}).get("name") or ""
    if name in KNOWN_MALE:
        return "male"
    if name in KNOWN_FEMALE:
        return "female"
    # 启发式：旧库 persona 中带明显性别倾向的词（契约第五节性别隔离）
    persona = set((((rec or {}).get("tags") or {}).get("persona") or []))
    if persona & {"Visual_Glamour", "Visual_Sweet", "Vibe_Queen"}:
        return "female"
    if persona & {"Visual_Rugged", "Visual_Mature"}:
        return "male"
    return "?"


def is_idol(rec):
    return bool(set((((rec or {}).get("tags") or {}).get("status") or []))
                & {"Eco_Idol", "Eco_MultiHyphenate"})


def region_label(rec):
    return (rec or {}).get("region") or ""


def build():
    t = json.load(open(SEEDS, encoding="utf-8"))["talents"]
    mapping = {}
    for name, rec in t.items():
        # 种子只取大牌（S 级）
        if rec.get("level") not in SEED_LEVELS:
            continue
        src_cohort = cohort_of(rec)
        src_gender = gender_of(rec)
        src_idol = is_idol(rec)
        candidates = TR.find_similar(name, t, n=CALC_N)
        passed = []
        for sim_name, tier, sc, same, hits in candidates:
            dst = t.get(sim_name)
            if not dst:
                continue
            # 护栏1：地域圈层一致（跨文化平替也要求同一文化圈 west 内）
            if cohort_of(dst) != src_cohort:
                continue
            # 护栏2：偶像生态隔离
            if src_idol != is_idol(dst):
                continue
            # 护栏3：已知性别不一致（未知方不拦）
            dg = gender_of(dst)
            if src_gender != "?" and dg != "?" and dg != src_gender:
                continue
            # 软性排序：S/A 级大牌优先于 B 级；同级按相似度分。
            # 不再硬排除 B 级——A 级种子在同圈层 S/A 候选不足时（如日韩/other 圈），
            # 允许配同圈层 B 级实力派，避免大量实力派无平替。S 级种子仍优先 S/A。
            prefer = 0 if dst.get("level") in PREFERRED_SUB_LEVELS else 1
            passed.append((prefer, -sc, sim_name, tier, sc, same, hits, dst, dg))
        passed.sort(key=lambda x: (x[0], x[1]))
        picked = []
        for _, _, sim_name, tier, sc, same, hits, dst, dg in passed:
            reason = TR.humanize(name, sim_name, tier, same, hits)
            picked.append({
                "n": sim_name,
                "tier": tier,
                "score": round(sc, 2),
                "level": dst.get("level"),
                "same_culture": bool(same),
                "cohort": cohort_of(dst),
                "region": region_label(dst),
                "gender": dg,
                "hits": hits,
                "reason": reason,
            })
            if len(picked) >= TOP_N:
                break
        mapping[name] = {
            "n": name,
            "g": src_gender,
            "race": TR.race_of(rec),
            "cohort": src_cohort,
            "region": region_label(rec),
            "level": rec.get("level"),
            "idol": src_idol,
            "subs": picked,
        }
    return mapping


def write_json(mapping):
    os.makedirs(os.path.dirname(OUT_JSON), exist_ok=True)
    doc = {
        "_note": "推测版：基于 seed_talents v1.2 粗粒度标签，非契约 v2 向量数据。等 talent_library_v2_frontend.json 到位后替换。",
        "source": "seed_talents v1.2 (1041)",
        "seed_levels": sorted(SEED_LEVELS),
        "candidate_pool": "全库1041人，优先S/A级大牌",
        "count": len(mapping),
        "guards": ["cohort一致", "偶像生态隔离", "已知性别软过滤"],
        "items": mapping,
    }
    with open(OUT_JSON, "w", encoding="utf-8") as f:
        json.dump(doc, f, ensure_ascii=False, indent=2)


def write_html(mapping):
    # 展示用：优先经典用例 + 覆盖全表（折叠在 details 里）
    featured = ["汤姆·克鲁斯", "木村拓哉", "皮尔斯·布鲁斯南", "梁朝伟",
                "克里斯托弗·诺兰", "李雪健", "章子怡", "成龙"]

    def card(name):
        it = mapping.get(name)
        if not it:
            return ""
        subs = "".join(
            '<div class="sub"><span class="badge t%d">%s</span> '
            '<b>%s</b> <span class="lv">%s级</span> '
            '<span class="meta">%s · %s · score %s</span>'
            '<div class="reason">%s</div></div>'
            % (s["tier"], "同温层" if s["tier"] == 1 else "跨文化平替",
               s["n"], s.get("level", "?"), s["region"],
               "同文化" if s["same_culture"] else "跨文化",
               s["score"], s["reason"])
            for s in it["subs"]
        ) or '<div class="sub empty">（加护栏后无合格平替）</div>'
        return ('<div class="person"><h3>%s <small>%s · %s · %s · %s</small></h3>%s</div>'
                % (it["n"], it["g"], it["race"], it["cohort"], it["level"], subs))

    featured_html = "".join(card(n) for n in featured)
    all_html = "".join(card(n) for n in sorted(mapping))
    html = """<!doctype html><html lang="zh"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>影人平替映射表（推测版）</title>
<style>
:root{--bg:#0f1115;--fg:#e8eaed;--panel:#1a1d24;--border:#2a2f3a;--accent:#6ea8fe}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);
font:14px/1.6 -apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;padding:24px;max-width:960px;margin:auto}
h1{font-size:22px}h2{font-size:17px;margin-top:32px;border-left:3px solid var(--accent);padding-left:10px}
.notice{background:#2a2410;border:1px solid #5c4a12;color:#f0d98a;padding:12px 16px;border-radius:8px;margin:14px 0}
.person{background:var(--panel);border:1px solid var(--border);border-radius:10px;padding:14px 16px;margin:12px 0}
.person h3{margin:0 0 10px;font-size:15px}.person h3 small{font-weight:400;color:#9aa3af;font-size:12px}
.sub{padding:6px 0 6px 12px;border-left:2px solid var(--border);margin:6px 0}
.sub .meta{color:#9aa3af;font-size:12px}.reason{color:#c7cbd1;font-size:13px;margin-top:3px}
.sub .lv{font-size:11px;color:#7ee0a8;margin-left:4px}
.sub.empty{color:#9aa3af;font-style:italic}
.badge{display:inline-block;font-size:11px;padding:1px 7px;border-radius:10px;margin-right:6px}
.t1{background:#1e3a5f;color:#8ec5ff}.t2{background:#3a2f1e;color:#f0c987}
details{margin-top:30px}summary{cursor:pointer;color:var(--accent);font-size:16px;padding:8px 0}
.count{color:#9aa3af;font-size:13px}
</style></head><body>
<h1>影人平替映射表 · 推测版</h1>
<div class="notice">
<b>数据来源说明</b>：契约指定的 <code>talent_library_v2_frontend.json</code>（带性别 g + 预计算向量 s/c）
尚未下发。本表基于旧库 <code>seed_talents v1.2</code> 的粗粒度标签推测，字段按契约 v2 口径组织。
已加三道护栏：地域圈层一致、偶像生态隔离、已知性别软过滤。真数据到位后按同样结构替换即可。
</div>
<p class="count">种子：%s 级大牌 %d 人 · 候选池全库（优先 S/A 级）· 每人最多 %d 个平替</p>
<h2>经典用例抽查</h2>
%s
<details><summary>展开全部 %d 人映射表</summary>%s</details>
</body></html>
""" % ("/".join(sorted(SEED_LEVELS)), len(mapping), TOP_N, featured_html, len(mapping), all_html)
    with open(OUT_HTML, "w", encoding="utf-8") as f:
        f.write(html)


def main():
    mapping = build()
    write_json(mapping)
    write_html(mapping)
    # 覆盖率与质量抽查
    covered = sum(1 for v in mapping.values() if v["subs"])
    print("生成完成: %d 人，其中 %d 人有合格平替 (%.1f%%)"
          % (len(mapping), covered, 100.0 * covered / len(mapping)))
    print("每人平替数分布:", dict(Counter(len(v["subs"]) for v in mapping.values())))
    for n in ["汤姆·克鲁斯", "木村拓哉", "梁朝伟", "章子怡", "成龙"]:
        if n in mapping:
            print(n, "→", [(s["n"], s.get("level")) for s in mapping[n]["subs"]])
    print("JSON:", OUT_JSON)
    print("HTML:", OUT_HTML)


if __name__ == "__main__":
    main()
