#!/usr/bin/env python3
"""
流水线熔断结论生成器（只读）。
扫描 review 目录所有批次产物，逐批跑硬校验，汇总为终局熔断结论。
用途：全流水线跑完后（或熔断时）自动生成"放行/拦截"结论报告。
不写生产库、不改任何产物，只输出报告文本。
"""
import os
import re
import csv
import subprocess
import sys
from pathlib import Path

REVIEW = Path(__file__).resolve().parent.parent / "data" / "review"
VALIDATOR = Path(__file__).resolve().parent / "validate_review_tags.py"
TOTAL_BATCHES = 39  # b01~b39


def scan_batches():
    """找出所有 glm_bNN_nNN.csv 产物，按批次号排序。"""
    out = {}
    pat = re.compile(r"glm_b(\d+)_n(\d+)\.csv$")
    for p in REVIEW.glob("glm_b*_n*.csv"):
        m = pat.match(p.name)
        if not m:
            continue
        batch_no = int(m.group(1))
        out[batch_no] = p
    return dict(sorted(out.items()))


def validate_one(csv_path: Path):
    """对单个产物跑硬校验，返回 (pass: bool, 摘要行)。"""
    raw = REVIEW / (csv_path.stem + "_raw.jsonl")
    cmd = [sys.executable, str(VALIDATOR), "--csv", str(csv_path),
           "--source", "ai_tagging.py", "--profile", "auto"]
    if raw.exists():
        cmd += ["--raw", str(raw)]
    r = subprocess.run(cmd, cwd=str(VALIDATOR.parent),
                       capture_output=True, text=True)
    text = r.stdout + r.stderr
    ok = (r.returncode == 0)
    # 提取行数字样
    m = re.search(r"解析行数:\s*(\d+)", text)
    rows = m.group(1) if m else "?"
    concl = "通过" if ok else "不通过"
    return ok, f"{csv_path.name}: {rows}行, {concl}"


def main():
    batches = scan_batches()
    print("=" * 60)
    print("流水线熔断结论报告（自动生成）")
    print("=" * 60)
    print(f"扫描到批次产物: {len(batches)} 个 (b{min(batches) if batches else '-'}~b{max(batches) if batches else '-'})")
    print(f"计划总批次: b01~b{TOTAL_BATCHES}")
    print()

    if not batches:
        print("结论: ⚠️ 无批次产物 —— 无法放行")
        return 1

    fail = 0
    lines = []
    for no, p in batches.items():
        ok, summary = validate_one(p)
        flag = "✅" if ok else "❌"
        lines.append(f"  {flag} b{no:02d}: {summary}")
        if not ok:
            fail += 1
    print("逐批复核:")
    print("\n".join(lines))
    print()

    present = set(batches.keys())
    expected = set(range(1, TOTAL_BATCHES + 1))
    missing = sorted(expected - present)

    if fail > 0:
        print(f"🔴 熔断结论: 拦截 —— {fail} 个批次硬校验不通过，暂停入库，保留现场待定位")
        return 1
    if missing:
        miss_s = ",".join(f"b{n:02d}" for n in missing[:12])
        more = f" 等{len(missing)}批" if len(missing) > 12 else ""
        print(f"🟡 进度结论: 已落地 {len(present)}/{TOTAL_BATCHES} 批，全部已落地批次校验通过；缺 {miss_s}{more}")
        print("   流水线仍在推进中，非终局。")
        return 0
    print(f"🟢 终局熔断结论: 全 {TOTAL_BATCHES} 批产物落地且 100% 硬校验通过 —— 可进入全量入库决策")
    return 0


if __name__ == "__main__":
    sys.exit(main())
