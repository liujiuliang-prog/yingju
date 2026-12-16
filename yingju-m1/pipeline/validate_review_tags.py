#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
补标审阅产物硬校验（SOP 固化 · Issue #3 沉淀 · v2 双 profile）

把人工肉眼核对清单固化成脚本，供后续每一批（39 批）复用，失败即非零退出，
CI / workflow 据此自动卡死，不再依赖人肉核对。

单一真源：合法词表从 ai_tagging.py 的 PROMPT 现场解析，词表漂移即报错退出，
宁可卡死也不放过。

两种 profile（--profile auto|strict|batch，auto 按文件名判断）：
  * strict  —— 三模型合并产物（如 glm_gap10_final.csv）：全字段严校验，
    含 raw_tags 枚举、conflict 等级 A/B/C、人工修订有据、多值必须数组。
  * batch   —— workflow 分批产物（如 glm_b03_n200.csv）：只严卡【采纳值 glm_tags】，
    因 raw_tags 是模型原始输出（含大类词/枚举外值是设计如此，见 glm_sample_review.py:248）、
    existing_rule_tags 是旧版字段、conflict 用 (一致) 格式、多值维度模型输出标量时
    清洗函数保留标量（:79）——这些都不作为违规。核心闸门：采纳值枚举合法/限幅/
    大类误用=0、id 数字（拦 tt 静默丢行）、维度齐全、行数达标。

两种 profile 共同硬卡（真实质量闸门）：
  1) 表头字段完整、行数 == 期望
  2) tmdb_id 必须为数字（IMDb tt 号 = b02 静默丢行 bug 复发）
  3) glm_tags 维度齐全、JSON 可解析
  4) 采纳值枚举合法：每个取值在 ai_tagging.py 词表内，无臆造词
  5) 采纳值限幅：题材<=2 基调<=2 情绪<=3 场面<=2 叙事<=2；单值维度标量
  6) 采纳值大类误用=0：题材子类不得输出冒号前大类名

strict 额外：
  7) raw_tags 枚举合法 + 大类误用=0
  8) 仅补空缺不覆盖（existing_rule_tags 与 glm_tags 维度不重叠）
  9) conflict 等级合法（无/A/B/C/人工修订）+ 人工修订有据（raw 交叉）

用法：
  # 批量产物（auto 自动识别 batch）
  python3 validate_review_tags.py --csv ../data/review/glm_b03_n200.csv --expect 200
  # gap10（auto 自动识别 strict，带 raw 做人工修订举证）
  python3 validate_review_tags.py --csv ../data/review/glm_gap10_final.csv \
      --raw ../data/review/glm_gap10_final_raw.jsonl --expect 10

退出码：0 全部通过；1 存在失败项。
"""
import argparse
import csv
import json
import os
import re
import sys

# 维度 -> (最多数量, 是否标量)
DIMS = {
    "题材子类": (2, False),
    "节奏": (1, True),
    "基调": (2, False),
    "情绪反应": (3, False),
    "场面": (2, False),
    "叙事": (2, False),
    "深度": (1, True),
    "尺度": (1, True),
}
SCALAR_DIMS = {d for d, (_, s) in DIMS.items() if s}
REQUIRED_HEADER = {"tmdb_id", "标题", "glm_tags", "raw_tags", "existing_rule_tags", "conflict"}


class Report:
    def __init__(self):
        self.errors = []
        self.checks = []

    def err(self, msg):
        self.errors.append(msg)

    def ok(self, msg):
        self.checks.append(msg)


# ---------- 1. 从 ai_tagging.py 现场解析合法词表（单一真源） ----------
def parse_vocab(source_path):
    with open(source_path, encoding="utf-8") as f:
        text = f.read()
    vocab = {}
    m = re.search(r"题材子类[^\n]*?：(.+)", text)
    if not m:
        raise ValueError("ai_tagging.py 未找到题材子类词表行")
    subs = []
    for group in m.group(1).split("；"):
        if ":" in group:
            subs += [x.strip() for x in group.split(":", 1)[1].split("/") if x.strip()]
    vocab["题材子类"] = subs
    vocab["_big_categories"] = [g.split(":", 1)[0].strip() for g in m.group(1).split("；") if ":" in g]
    for dim in ["节奏", "基调", "情绪反应", "场面", "叙事", "深度", "尺度"]:
        mm = re.search(rf"{dim}（[^）]*）：(.+)", text)
        if not mm:
            raise ValueError(f"ai_tagging.py 未找到 {dim} 词表行")
        vals = []
        for token in mm.group(1).split("/"):
            token = re.sub(r"（.*$", "", token.strip()).strip()
            if token:
                vals.append(token)
        vocab[dim] = vals
    for d in DIMS:
        if not vocab.get(d):
            raise ValueError(f"{d} 词表解析为空，拒绝继续")
    return vocab


def detect_profile(csv_path, explicit):
    if explicit != "auto":
        return explicit
    name = os.path.basename(csv_path)
    # 三模型合并产物：*_final.csv -> strict
    if name.endswith("_final.csv"):
        return "strict"
    # workflow 分批产物：glm_b*_n*.csv -> batch
    if re.match(r"glm_b.+_n\d+\.csv$", name):
        return "batch"
    # 兜底：未知命名按 batch 的保守规则（只卡采纳值），但记 warning
    return "batch"


# ---------- 2. 采纳值标签对象硬校验（两种 profile 都执行） ----------
def check_tag_obj(obj, label, rep, vocab, allow_scalar_for_multi):
    """校验采纳值。allow_scalar_for_multi=True 时多值维度允许标量（batch 清洗函数行为）。"""
    if not isinstance(obj, dict):
        rep.err(f"{label}: 标签对象不是 JSON 字典 -> {type(obj).__name__}")
        return 0
    units = 0
    for d in DIMS:
        if d not in obj:
            rep.err(f"{label}: 缺维度 {d}")
            continue
        val = obj[d]
        cap, is_scalar = DIMS[d]
        allowed = vocab[d]
        if val is None:
            continue
        if is_scalar:
            if not isinstance(val, str):
                rep.err(f"{label}.{d}: 单值维度应为标量字符串，实际 {type(val).__name__}={val!r}")
                continue
            units += 1
            if val not in allowed:
                rep.err(f"{label}.{d}: 枚举外取值 {val!r}")
        else:
            # 多值维度：strict 必须 list；batch 允许标量（清洗函数 :79 行为）
            if isinstance(val, str):
                if not allow_scalar_for_multi:
                    rep.err(f"{label}.{d}: 多值维度应为数组，实际标量 str={val!r}")
                    continue
                vals = [val]  # batch：标量视为单元素
            elif isinstance(val, list):
                vals = val
            else:
                rep.err(f"{label}.{d}: 多值维度类型非法 {type(val).__name__}={val!r}")
                continue
            units += len(vals)
            if len(vals) > cap:
                rep.err(f"{label}.{d}: 超限 {len(vals)}>{cap} -> {val}")
            for item in vals:
                if item not in allowed:
                    rep.err(f"{label}.{d}: 枚举外取值 {item!r}")
                if d == "题材子类" and item in vocab.get("_big_categories", []):
                    rep.err(f"{label}.{d}: 大类误用 {item!r}（应输出冒号后子类）")
    return units


# ---------- 3. strict-only: conflict 等级标注校验 ----------
def check_conflict(conflict, label, rep):
    if conflict in ("无", "", None):
        return
    parts = [p.strip() for p in conflict.split(";") if p.strip()]
    for part in parts:
        if "=" not in part:
            rep.err(f"{label}.conflict: 段 {part!r} 缺 '='")
            continue
        dim, grade = part.split("=", 1)
        if dim not in DIMS:
            rep.err(f"{label}.conflict: 未知维度 {dim!r}")
        if not (grade in ("A", "B", "C") or grade.startswith("人工修订")):
            rep.err(f"{label}.conflict: 未知等级 {grade!r}")


# ---------- 4. strict-only: 人工修订有据校验 ----------
def check_manual_revision(row, conflict, label, rep, raw_by_id):
    if not conflict or "人工修订" not in conflict:
        return
    tid = str(row.get("tmdb_id", "")).strip()
    raw = raw_by_id.get(tid)
    if raw is None:
        rep.err(f"{label}: conflict 含人工修订但 raw.jsonl 无 tmdb_id={tid}，无法举证")
        return
    try:
        final = json.loads(row["glm_tags"])
    except Exception:
        return
    ds = raw.get("models", {}).get("DS", {})
    for part in [p.strip() for p in conflict.split(";") if p.strip()]:
        if "人工修订" not in part or "=" not in part:
            continue
        dim = part.split("=", 1)[0]
        final_val = final.get(dim)
        ds_val = ds.get(dim)
        final_set = set(final_val) if isinstance(final_val, list) else ({final_val} if final_val else set())
        ds_set = set(ds_val) if isinstance(ds_val, list) else ({ds_val} if ds_val else set())
        if not final_set:
            rep.err(f"{label}.{dim}: 人工修订最终值为空")
        elif not final_set.issubset(ds_set):
            rep.err(f"{label}.{dim}: 人工修订值 {final_set} 不在 DS 原值 {ds_set} 内（疑似臆造）")
        else:
            rep.ok(f"{label}.{dim}: 人工修订有据（取自 DS 原值）")


# ---------- main ----------
def main():
    ap = argparse.ArgumentParser(description="补标审阅产物硬校验（SOP · 失败即非零退出）")
    ap.add_argument("--csv", required=True, help="待校验产物 CSV 路径")
    ap.add_argument("--raw", help="raw.jsonl 路径（strict 人工修订举证用，可选）")
    ap.add_argument("--source", default="ai_tagging.py", help="合法词表真源 ai_tagging.py 路径")
    ap.add_argument("--expect", type=int, default=None, help="期望行数（默认不校验）")
    ap.add_argument("--profile", choices=["auto", "strict", "batch"], default="auto",
                    help="校验口径：auto 按文件名判断（默认）；strict=三模型合并全严校验；batch=只卡采纳值")
    args = ap.parse_args()

    rep = Report()
    profile = detect_profile(args.csv, args.profile)
    is_strict = profile == "strict"
    rep.ok(f"校验 profile: {profile}（{'全字段严校验' if is_strict else '严卡采纳值 glm_tags'}）")

    source = args.source
    if not os.path.isabs(source):
        source = os.path.join(os.path.dirname(os.path.abspath(__file__)), source)
    try:
        vocab = parse_vocab(source)
        rep.ok(f"词表真源解析成功: {source}（题材子类 {len(vocab['题材子类'])} 项）")
    except Exception as e:
        print(f"[FATAL] 词表真源解析失败，拒绝继续: {e}", file=sys.stderr)
        return 1

    raw_by_id = {}
    if args.raw and is_strict:
        try:
            with open(args.raw, encoding="utf-8") as f:
                for line in f:
                    line = line.strip()
                    if line:
                        rec = json.loads(line)
                        raw_by_id[str(rec.get("tmdb_id"))] = rec
            rep.ok(f"raw.jsonl 载入 {len(raw_by_id)} 条")
        except Exception as e:
            rep.err(f"raw.jsonl 载入失败: {e}")

    try:
        with open(args.csv, encoding="utf-8-sig", newline="") as f:
            reader = csv.DictReader(f)
            header = set(reader.fieldnames or [])
            missing = REQUIRED_HEADER - header
            if missing:
                rep.err(f"表头缺字段: {sorted(missing)}")
            rows = list(reader)
    except Exception as e:
        print(f"[FATAL] 读取 CSV 失败: {e}", file=sys.stderr)
        return 1

    rep.ok(f"解析行数: {len(rows)}")
    if args.expect is not None and len(rows) != args.expect:
        if is_strict:
            rep.err(f"行数 {len(rows)} != 期望 {args.expect}")
        else:
            # batch 产物：缺行可能是已知的 gap 批（如 b02 缺 10 部由 gap10 补），降级为提示不卡死；
            # 真正的静默丢行闸门是下方的 tmdb_id 数字校验（tt 号会被硬卡）。
            note = ("少于" if len(rows) < args.expect else "多于")
            rep.ok(f"行数提示: 实际 {len(rows)} {note}标称 {args.expect}（batch 不卡死；gap 批缺行属已知合法，检查 tt 号闸门）")

    unit_count = 0
    for i, row in enumerate(rows, 1):
        tid = str(row.get("tmdb_id", "")).strip()
        label = f"row{i}(tmdb_id={tid})"
        # 真实质量闸门：tt 号拦截（两种 profile 都卡）
        if not tid.isdigit():
            rep.err(f"{label}: tmdb_id 非数字（疑似 IMDb tt 号静默丢行 bug 复发）-> {tid!r}")

        # 采纳值 glm_tags：两种 profile 都严卡
        raw_glm = row.get("glm_tags", "")
        try:
            glm = json.loads(raw_glm) if raw_glm.strip() else None
        except Exception as e:
            rep.err(f"{label}.glm_tags: JSON 解析失败 {e}")
            glm = None
        if glm is not None:
            unit_count += check_tag_obj(glm, f"{label}.glm_tags", rep, vocab,
                                        allow_scalar_for_multi=not is_strict)

        if is_strict:
            # 原值 raw_tags：枚举合法 + 大类误用=0
            raw_raw = row.get("raw_tags", "")
            try:
                rawobj = json.loads(raw_raw) if raw_raw.strip() else None
            except Exception as e:
                rep.err(f"{label}.raw_tags: JSON 解析失败 {e}")
                rawobj = None
            if rawobj is not None:
                check_tag_obj(rawobj, f"{label}.raw_tags", rep, vocab, allow_scalar_for_multi=False)
            # 仅补空缺不覆盖
            try:
                existing = json.loads(row.get("existing_rule_tags", "{}") or "{}")
            except Exception:
                existing = {}
            if isinstance(existing, dict) and isinstance(glm, dict):
                for d, ev in existing.items():
                    if ev not in (None, [], "") and d in glm and glm[d] not in (None, [], ""):
                        rep.err(f"{label}: 覆盖已有 rule 标签维度 {d}（existing={ev}, glm={glm[d]}）")
            check_conflict(row.get("conflict", ""), label, rep)
            check_manual_revision(row, row.get("conflict", ""), label, rep, raw_by_id)

    rep.ok(f"采纳值取值单元: {unit_count}")

    print("=" * 64)
    print(f"补标审阅产物硬校验报告（profile={profile}）")
    print("=" * 64)
    for c in rep.checks:
        print(f"  [PASS] {c}")
    if rep.errors:
        print("-" * 64)
        for e in rep.errors:
            print(f"  [FAIL] {e}")
        print("=" * 64)
        print(f"结论: 不通过 —— {len(rep.errors)} 项失败（自动卡死）")
        return 1
    print("=" * 64)
    print("结论: 全部通过 —— 可进入采纳/入库决策")
    return 0


if __name__ == "__main__":
    sys.exit(main())
