"""验证种子库三级匹配：布鲁斯南→肖恩康纳利，而不是威尔·史密斯。"""
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))
import rec_engine as RE  # noqa: E402

seeds = json.load(open(os.path.join(ROOT, "yingju-demo", "cloud", "snapshot",
                                    "seed_talents.json"), encoding="utf-8"))["talents"]

cases = [
    ("布鲁斯南", "皮尔斯·布鲁斯南", ["肖恩·康纳利", "乔治·克鲁尼"], ["威尔·史密斯"]),
    ("阿汤哥", "汤姆·克鲁斯", ["丹泽尔·华盛顿"], []),
    ("木村拓哉", "木村拓哉", ["山下智久", "李准基"], []),
]
ok = True
for label, name, expect_in, expect_out in cases:
    got = RE._seed_similar(name, seeds, n=10)
    names = [x[0] for x in got]
    print("%s (%s) -> %s" % (label, name, [(n, t) for n, t in got[:8]]))
    for e in expect_in:
        hit = e in names
        print("   期望命中", e, "=>", "PASS" if hit else "FAIL")
        ok = ok and hit
    for e in expect_out:
        hit = e in names
        print("   不应命中", e, "=>", "FAIL" if hit else "PASS")
        ok = ok and not hit

# 布鲁斯南：肖恩康纳利必须排在威尔史密斯前（威尔·史密斯是 Black/Sunny+Tough，persona 无交集）
b = [x[0] for x in RE._seed_similar("皮尔斯·布鲁斯南", seeds, n=20)]
if "肖恩·康纳利" in b and "威尔·史密斯" in b:
    print("   排名检查: 康纳利#%d < 史密斯#%d => %s" % (
        b.index("肖恩·康纳利"), b.index("威尔·史密斯"),
        "PASS" if b.index("肖恩·康纳利") < b.index("威尔·史密斯") else "FAIL"))

print("\n%s" % ("PASS: 种子库三级匹配符合规范" if ok else "FAIL"))
sys.exit(0 if ok else 1)
