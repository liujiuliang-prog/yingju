#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""离线生成「契约机制降级」平替预计算表 cloud/src/contract_subs.py。

运行：cd yingju-demo && python3.11 build_contract_subs.py

口径：严格按《前端推荐数据契约》机制（旧库降级）：
  · phase lock（era 圈层）   · 性别隔离（契约禁用标签表 + 名单）
  · 同文化 40/60 · 跨文化 10/30/40/20（显式加权，不造向量）
  · anchor 6 值 3 簇          · 同温层 60% + 跨文化 ≥2 席配额
用 talent_contract.find_similar(n=8) 计算后取前 4 位。

与旧的 talent_subs.py 区别：本表跨文化平替有独立配额（修复东亚→欧美=0），
且性别隔离更严（修复木村拓哉→秀兰·邓波儿）。v2 向量数据到位后，
用同样结构替换即可（优先级：contract_subs > talent_subs）。

产出：cloud/src/contract_subs.py —— CONTRACT_SUBS 常量字典，随 worker 部署。
      字段：[平替人名, tier, score, same_culture(0/1), hit_tags]
"""
import json
import os
import sys

BASE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(BASE, "cloud", "src"))
import talent_contract as CT  # noqa: E402

SEEDS = os.path.join(BASE, "cloud", "snapshot", "seed_talents.json")
OUT = os.path.join(BASE, "cloud", "src", "contract_subs.py")
KEEP = 4
# 旧库降级：用 n=8 的候选池防污染（避免 n=3 冒威尔·史密斯），但配额按最终 KEEP=4 分配
# （keep1=int(4*0.6)=2 同温层 + 2 跨文化），兼顾质量与跨文明镜像浮现。
# v2 向量数据到位后改为直接 cos 取 topN，无需防污染步骤。
CALC_N = 8

# 契约/设计书验收案例
# 2026-12-10 二维人设框架（帅不帅 × 演技强弱）：帅实力派/偶像派/不帅实力派 同类互配。
CHECKS = {
    "汤姆·克鲁斯": "小罗伯特·唐尼",   # 帅实力派互配
    "木村拓哉": "山下智久",           # 偶像派互配
    "皮尔斯·布鲁斯南": "肖恩·康纳利", # 帅实力派互配
    "梁朝伟": "金城武",               # 帅实力派互配
    "藤木直人": "高桥一生",           # 偶像派互配（二维人设后浮出）
    "摩根·弗里曼": "丹泽尔·华盛顿",   # 不帅实力派 / 黑人超一流实力派同圈互配
    "李雪健": "陈道明",               # 不帅实力派互配
    "威尔·史密斯": "丹泽尔·华盛顿",   # 黑人超一流实力派互配
}
# 一级人设硬约束：帅哥阵营（偶像派/帅实力派）源不得配到「不帅实力派」老戏骨
IDOL_VS_VETERAN = {
    "藤木直人": {"李雪健", "张丰毅", "陈道明"},
    "汤姆·克鲁斯": {"李雪健", "张丰毅", "陈道明"},
    "木村拓哉": {"李雪健", "张丰毅", "陈道明"},
    "张国荣": {"李雪健", "张丰毅", "陈道明"},
}
BANNED = {"汤姆·克鲁斯": {"威尔·史密斯"}, "木村拓哉": {"秀兰·邓波儿", "汤姆·汉克斯"}}


def main():
    seeds = json.load(open(SEEDS, encoding="utf-8"))["talents"]
    table = {}
    for name in seeds:
        subs = CT.find_similar(name, seeds, n=CALC_N, keep=KEEP)
        table[name] = [[s[0], s[1], s[2], 1 if s[3] else 0, s[4]] for s in subs]

    bad = []
    for src, expect in CHECKS.items():
        got = [x[0] for x in table.get(src, [])]
        if expect not in got:
            bad.append("期望 %s→%s，实际 %s" % (src, expect, got))
    for src, bans in BANNED.items():
        got = [x[0] for x in table.get(src, [])]
        if bans & set(got):
            bad.append("违规平替 %s→%s" % (src, bans & set(got)))
    # 2026-12-10 一级人设硬约束：偶像派源不得配到老戏骨（藤木旧错配李雪健/张丰毅）
    for src, vets in IDOL_VS_VETERAN.items():
        got = [x[0] for x in table.get(src, [])]
        if vets & set(got):
            bad.append("偶像派配老戏骨 %s→%s" % (src, vets & set(got)))
    # 2026-12-10 同文化圈判据分层：东亚按语言圈(华语/日/韩)，多种族国家按肤色。
    # 藤木(日本)同文化位必须全是 jp 圈，不得混入华语圈（旧 bug：race 同为 EastAsian 误判同类）。
    for src, real in {"藤木直人": "jp", "木村拓哉": "jp", "梁朝伟": "huayu",
                      "摩根·弗里曼": "Black", "汤姆·克鲁斯": "White"}.items():
        same_rows = [x[0] for x in table.get(src, []) if x[3] == 1]
        for nm in same_rows:
            if CT.culture_realm(seeds[nm]) != real:
                bad.append("同文化圈判据错 %s→%s(圈%s≠%s)" % (src, nm, CT.culture_realm(seeds[nm]), real))
    if bad:
        raise SystemExit("质量校验未通过:\n  " + "\n  ".join(bad))

    lines = [
        "#!/usr/bin/env python3", "# -*- coding: utf-8 -*-",
        '"""契约机制降级平替预计算表（自动生成，请勿手改）。',
        "",         "生成脚本：yingju-demo/build_contract_subs.py",
        "数据源：seed_talents v1.2（1041 人）",
        "优先级框架（用户 2026-12-10 定义）：性别/国别语言=硬过滤；人设(帅不帅×演技)=一级维度；",
        "  种族+外表=高权重；17维类型同温层=次级。跨人设阵营不进同温层（只降权不过滤）。",
        "二维人设四类：帅的实力派(张国荣周润发)/偶像派(帅但演技一般:藤木福山木村)/",
        "  不帅的实力派(李雪健张丰毅摩根丹泽尔)/路人。同类互配，跨阵营降权。",
        "  【黑人超一流实力派影星】摩根/丹泽尔/威尔·史密斯/西德尼·波蒂埃同圈互配。",
        "旧库无帅/演技字段：用显式名单(用户点名核心)+Visual_VisualKei标签+偶像/奖项标签兜底近似，",
        "  v2 数据外表/粉丝圈字段到位后自动失效。",
        "产地判断：不用任何产地先验加权，完全交给用户画像偏好产地硬过滤（2026-12-10 撤销势能）。",
        "同文化判据分层（2026-12-10 用户订正）：东亚有国家语言划分→按语言文化圈(华语/日/韩)，",
        "  种族在东亚圈内无区分力(全标EastAsian)；美国等移民多种族国家一国多肤色→按种族/肤色。",
        "  例：藤木(日)与李雪健(华语)不同文化圈(旧bug同)；摩根/丹泽尔同Black(同文化圈)。",
        "口径：talent_contract.find_similar(n=8) 取 top4；人设一致性主导，同文化圈+Visual 次之。",
        "字段：[平替人名, tier, score, same_culture(0/1), hit_tags]", '"""', "",
        "CONTRACT_SUBS = {",
    ]
    for name in sorted(table):
        row = json.dumps(table[name], ensure_ascii=False, separators=(",", ":"))
        lines.append("    %s: %s," % (json.dumps(name, ensure_ascii=False), row))
    lines.append("}")
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print("生成完成: %s (%d 人, %d KB)" % (os.path.relpath(OUT, BASE), len(table),
                                          os.path.getsize(OUT) // 1024))
    print("质量校验通过:", ", ".join("%s→%s" % (k, v) for k, v in CHECKS.items()))
    print("藤木直人:", [x[0] for x in table["藤木直人"]])


if __name__ == "__main__":
    main()
