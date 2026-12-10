#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""离线生成影人平替预计算表 cloud/src/talent_subs.py。

运行：cd yingju-demo && python3.11 build_talent_subs.py

口径：对 seed_talents v1.2 全库 1041 人，每人用 talent_reco.find_similar(n=8)
      计算后取前 3 位作为预计算平替。

为什么不能直接 n=3 算：
  find_similar 的同温层配额是 int(n*0.6)。n=3 时只留 1 个同温层，跨文化平替
  挤占 2 席，会冒出设计书明令禁止的「威尔·史密斯」（阿汤哥）和「秀兰·邓波儿」
  （木村拓哉）。n=8 算完取前 3 与线上实测一致（唐尼/埃文斯/海姆斯沃斯）。

产出：cloud/src/talent_subs.py —— SUBSTITUTES 常量字典，随 worker 部署。
      运行时 O(1) 查表，不再在请求内做 O(N) 全库相似度计算。
"""
import json
import os
import sys

BASE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(BASE, "cloud", "src"))
import talent_reco as TR  # noqa: E402

SEEDS = os.path.join(BASE, "cloud", "snapshot", "seed_talents.json")
OUT = os.path.join(BASE, "cloud", "src", "talent_subs.py")
KEEP = 3
CALC_N = 8

# 经典平替验收（设计书/契约口径）：期望人名必须出现在 top3
CHECKS = {
    "汤姆·克鲁斯": "小罗伯特·唐尼",
    "木村拓哉": "山下智久",
    "皮尔斯·布鲁斯南": "肖恩·康纳利",
    "梁朝伟": "金城武",
}
# 严禁出现的违规平替（设计书明确「绝不威尔·史密斯」等）
BANNED = {"汤姆·克鲁斯": {"威尔·史密斯"}, "木村拓哉": {"秀兰·邓波儿", "汤姆·汉克斯"}}


def main():
    seeds = json.load(open(SEEDS, encoding="utf-8"))["talents"]
    table = {}
    for name in seeds:
        subs = TR.find_similar(name, seeds, n=CALC_N)[:KEEP]
        # same_culture 存 0/1，保证 json 串是合法 Python 字面量
        table[name] = [[s[0], s[1], s[2], 1 if s[3] else 0, s[4]] for s in subs]

    # 质量校验
    bad = []
    for src, expect in CHECKS.items():
        got = [x[0] for x in table.get(src, [])]
        if expect not in got:
            bad.append("期望 %s→%s，实际 %s" % (src, expect, got))
    for src, bans in BANNED.items():
        got = [x[0] for x in table.get(src, [])]
        hit = bans & set(got)
        if hit:
            bad.append("违规平替 %s→%s" % (src, hit))
    if bad:
        raise SystemExit("质量校验未通过:\n  " + "\n  ".join(bad))

    # 写文件：每人一行，便于审阅与 git diff
    lines = [
        "#!/usr/bin/env python3",
        "# -*- coding: utf-8 -*-",
        '"""影人平替预计算表（自动生成，请勿手改）。',
        "",
        "生成脚本：yingju-demo/build_talent_subs.py",
        "数据源：seed_talents v1.2（1041 人）",
        "口径：talent_reco.find_similar(n=8) 取 top3；同温层/跨文化配额见生成脚本说明。",
        "字段：[平替人名, tier, score, same_culture(0/1), hit_tags]",
        '"""',
        "",
        "SUBSTITUTES = {",
    ]
    for name in sorted(table):
        row = json.dumps(table[name], ensure_ascii=False, separators=(",", ":"))
        lines.append("    %s: %s," % (json.dumps(name, ensure_ascii=False), row))
    lines.append("}")
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")

    size = os.path.getsize(OUT) // 1024
    print("生成完成: %s (%d 人, %d KB)" % (os.path.relpath(OUT, BASE), len(table), size))
    print("质量校验通过:", ", ".join("%s→%s" % (k, v) for k, v in CHECKS.items()))


if __name__ == "__main__":
    main()
