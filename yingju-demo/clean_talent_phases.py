#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""通用可配置的影人阶段数据筛选 + 清洗导出脚本（离线预处理，不随 Worker 部署）。

用法：
    python3.11 clean_talent_phases.py                       # 用下方默认文件名
    python3.11 clean_talent_phases.py -i in.json -o out.json
    python3.11 clean_talent_phases.py --dropped-log dropped.jsonl   # 额外记录剔除明细

规则全部集中在 FILTER_RULES / CLEAN_RULES，按需开关调整即可。
导出时会同步更新顶层 count 统计（= 清洗后条目数），其余顶层字段原样保留。
"""
import argparse
import json
from copy import deepcopy
from pathlib import Path

INPUT_FILE = "talent_phases_v2.json"
OUTPUT_FILE = "talent_phases_v2_cleaned.json"

# 1. 筛选规则（按需修改）
FILTER_RULES = {
    "min_identity_confidence": 0.8,      # 剔除身份置信度过低的条目（如 0.6）
    "allowed_roles": ["Actor"],          # 仅保留指定角色，设为 None 则不限
    "exclude_bulk_template_only": False, # True = 剔除只有默认模板标签的条目
    "require_valid_phases": True,        # True = 清洗后至少保留 1 个有效 phase 才导出
}

# 2. 阶段（phase）清洗规则
CLEAN_RULES = {
    "min_start_year": 1950,              # 剔除起始年份早于 1950 的异常阶段（如 1900-1941）
    "max_span_years": 35,                # 剔除单阶段跨度超过 35 年的异常区间
    "drop_empty_milestone": True,        # 剔除 milestone 为空（如 "参考作品年份: "）的阶段
    "drop_suspicious_2026": True,        # 剔除结尾为 -2026 且参考年份也是 2026 的占位阶段
    "drop_single_year_phase": False,     # True = 剔除起止年份相同的单年阶段（如 2020-2020）
}

DEFAULT_VISUAL = {"Visual_Mature", "Visual_Classic"}
DEFAULT_VIBE = {"Vibe_IdealPartner"}


def is_default_template_item(item: dict) -> bool:
    """判断整条记录是否全由默认兜底标签组成。"""
    phases = item.get("phases", [])
    if not phases:
        return True
    for p in phases:
        tags = p.get("tags", {}) or {}
        if (
            set(tags.get("visual", [])) != DEFAULT_VISUAL
            or set(tags.get("vibe", [])) != DEFAULT_VIBE
            or p.get("emotional_anchor") != "Anchor_Melancholy"
        ):
            return False
    return True


def _parse_years(era: str):
    """解析 era_range，兼容 '1950-1960' / '1950 - 1960'；非法返回 None。"""
    parts = [p.strip() for p in str(era).split("-")]
    if len(parts) != 2:
        return None
    try:
        return int(parts[0]), int(parts[1])
    except ValueError:
        return None


def clean_phase(phase: dict) -> dict | None:
    """校验并清洗单个 phase，不合格返回 None。"""
    era = str(phase.get("era_range", "")).strip()
    milestone = str(phase.get("milestone", "")).strip()

    # 检查空 milestone
    if CLEAN_RULES["drop_empty_milestone"] and (
        not milestone or milestone.endswith(":") or milestone == "参考作品年份:"
    ):
        return None

    # 解析起止年份
    years = _parse_years(era)
    if years is None:
        return None
    start_y, end_y = years

    if start_y > end_y:
        return None
    if start_y < CLEAN_RULES["min_start_year"]:
        return None
    if (end_y - start_y) > CLEAN_RULES["max_span_years"]:
        return None
    if CLEAN_RULES["drop_single_year_phase"] and start_y == end_y:
        return None
    if (
        CLEAN_RULES["drop_suspicious_2026"]
        and end_y == 2026
        and milestone.endswith("2026")
    ):
        return None

    return deepcopy(phase)


def main():
    ap = argparse.ArgumentParser(description="影人阶段数据筛选清洗导出")
    ap.add_argument("-i", "--input", default=INPUT_FILE, help="输入 JSON 路径")
    ap.add_argument("-o", "--output", default=OUTPUT_FILE, help="输出 JSON 路径")
    ap.add_argument("--dropped-log", default=None, help="可选：剔除明细 jsonl 路径")
    args = ap.parse_args()

    with open(args.input, "r", encoding="utf-8") as f:
        raw = json.load(f)

    cleaned_items = []
    dropped_items = []

    for item in raw.get("items", []):
        tid = item.get("talent_id")
        name = item.get("name")

        # 身份置信度过滤
        if item.get("identity_confidence", 1.0) < FILTER_RULES["min_identity_confidence"]:
            dropped_items.append((tid, name, "low_identity_confidence"))
            continue

        # 角色过滤
        allowed_roles = FILTER_RULES["allowed_roles"]
        if allowed_roles and item.get("role") not in allowed_roles:
            dropped_items.append((tid, name, f"role_excluded:{item.get('role')}"))
            continue

        # 默认模板过滤
        if FILTER_RULES["exclude_bulk_template_only"] and is_default_template_item(item):
            dropped_items.append((tid, name, "default_template_only"))
            continue

        # 清洗 phases 并重新编号 P_01, P_02...
        valid_phases = []
        for p in item.get("phases", []):
            cp = clean_phase(p)
            if cp is not None:
                valid_phases.append(cp)

        if FILTER_RULES["require_valid_phases"] and not valid_phases:
            dropped_items.append((tid, name, "no_valid_phases_left"))
            continue

        for idx, p in enumerate(valid_phases, start=1):
            p["phase_id"] = f"P_{idx:02d}"

        new_item = deepcopy(item)
        new_item["phases"] = valid_phases
        cleaned_items.append(new_item)

    # 组装输出结构并同步更新顶层统计
    output_data = {k: v for k, v in raw.items() if k != "items"}
    output_data["count"] = len(cleaned_items)
    output_data["items"] = cleaned_items

    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(output_data, f, ensure_ascii=False, indent=2)

    # 可选：剔除明细落盘，便于复核口径
    if args.dropped_log:
        dp = Path(args.dropped_log)
        dp.parent.mkdir(parents=True, exist_ok=True)
        with open(dp, "w", encoding="utf-8") as f:
            for tid, name, reason in dropped_items:
                f.write(json.dumps({"talent_id": tid, "name": name, "reason": reason},
                                   ensure_ascii=False) + "\n")

    phase_total = sum(len(x["phases"]) for x in cleaned_items)
    print(f"原始条目: {len(raw.get('items', []))} -> 导出条目: {len(cleaned_items)}")
    print(f"导出 phases 总数: {phase_total}")
    print(f"剔除条目: {len(dropped_items)}")
    print(f"已保存至: {out_path}（顶层 count 已同步为 {len(cleaned_items)}）")


if __name__ == "__main__":
    main()
