#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
补标审阅产物硬校验（SOP 固化 · Issue #3 十部验收沉淀）

把人工肉眼核对清单固化成脚本，供后续每一批（39 批）复用，失败即非零退出，
CI / workflow 据此自动卡死，不再依赖人肉核对。

单一真源：合法词表从 ai_tagging.py 的 PROMPT 现场解析，词表漂移即报错退出，
宁可卡死也不放过。

校验项：
  1) 表头字段完整、行数 == 期望
  2) 维度齐全（题材子类/节奏/基调/情绪反应/场面/叙事/深度/尺度）
  3) 枚举合法：每个取值单元在 ai_tagging.py 合法词表内，无臆造词
  4) 限幅达标：题材<=2 节奏=1 基调<=2 情绪<=3 场面<=2 叙事<=2 深度=1 尺度=1
  5) 单值维度（节奏/深度/尺度）为标量字符串，非数组
  6) 大类误用：题材子类不得输出冒号前的大类名
  7) 仅补空缺不覆盖：existing_rule_tags 已填维度，glm_tags 不得重复覆盖
  8) conflict 等级标注合法：无 / A / B / C / 人工修订(...)
  9) 人工修订有据：提供 raw.jsonl 时，人工修订取值须在 DS 原值内（本轮 1991 场面）

用法：
  python3 validate_review_tags.py \
      --csv ../data/review/glm_gap10_final.csv \
      --raw ../data/review/glm_gap10_final_raw.jsonl \
      --expect 10 \
      --source ai_tagging.py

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

    # 题材子类：冒号分组，取每组半角冒号后的子类，斜杠分隔
    m = re.search(r"题材子类[^\n]*?：(.+)", text)
    if not m:
        raise ValueError("ai_tagging.py 未找到题材子类词表行")
    subs = []
    for group in m.group(1).split("；"):
        if ":" in group:
            subs += [x.strip() for x in group.split(":", 1)[1].split("/") if x.strip()]
    vocab["题材子类"] = subs
    # 大类（冒号前）——用于大类误用检查
    vocab["_big_categories"] = [g.split(":", 1)[0].strip() for g in m.group(1).split("；") if ":" in g]

    # 其余维度：全角冒号后斜杠分隔；尺度含括号说明需截断
    for dim in ["节奏", "基调", "情绪反应", "场面", "叙事", "深度", "尺度"]:
        mm = re.search(rf"{dim}（[^）]*）：(.+)", text)
        if not mm:
            raise ValueError(f"ai_tagging.py 未找到 {dim} 词表行")
        vals = []
        for token in mm.group(1).split("/"):
            token = token.strip()
            token = re.sub(r"（.*$", "", token).strip()  # 去掉括号说明，如 成人向（暴力·...）
            if token:
                vals.append(token)
        vocab[dim] = vals

    for d in DIMS:
        if not vocab.get(d):
            raise ValueError(f"{d} 词表解析为空，拒绝继续")
    return vocab


# ---------- 2. 单个标签对象硬校验 ----------
def check_tag_obj(obj, label, rep, vocab):
    if not isinstance(obj, dict):
        rep.err(f"{label}: 标签对象不是 JSON 字典 -> {type(obj).__name__}")
        return
    for d in DIMS:
        if d not in obj:
            rep.err(f"{label}: 缺维度 {d}")
            continue
        val = obj[d]
        cap, is_scalar = DIMS[d]
        allowed = vocab[d]
        # null 视为未填，合法（不覆盖场景）
        if val is None:
            continue
        if is_scalar:
            if not isinstance(val, str):
                rep.err(f"{label}.{d}: 单值维度应为标量字符串，实际 {type(val).__name__}={val!r}")
                continue
            if val not in allowed:
                rep.err(f"{label}.{d}: 枚举外取值 {val!r}（合法: {allowed}）")
        else:
            if not isinstance(val, list):
                rep.err(f"{label}.{d}: 多值维度应为数组，实际 {type(val).__name__}={val!r}")
                continue
            if len(val) > cap:
                rep.err(f"{label}.{d}: 超限 {len(val)}>{cap} -> {val}")
            for item in val:
                if item not in allowed:
                    rep.err(f"{label}.{d}: 枚举外取值 {item!r}")
                if d == "题材子类" and item in vocab.get("_big_categories", []):
                    rep.err(f"{label}.{d}: 大类误用 {item!r}（应输出冒号后子类）")


# ---------- 3. conflict 等级标注校验 ----------
def check_conflict(conflict, label, rep):
    if conflict in ("无", "", None):
        return
    parts = [p.strip() for p in conflict.split(";") if p.strip()]
    for part in parts:
        if "=" not in part:
            rep.err(f"{label}.conflict: 段 {part!r} 缺 '='（应形如 维度=等级）")
            continue
        dim, grade = part.split("=", 1)
        if dim not in DIMS:
            rep.err(f"{label}.conflict: 未知维度 {dim!r}")
        if not (grade in ("A", "B", "C") or grade.startswith("人工修订")):
            rep.err(f"{label}.conflict: 未知等级 {grade!r}（应 A/B/C/人工修订(...)）")


# ---------- 4. 人工修订有据校验（raw 交叉） ----------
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
        return  # JSON 错误已在别处报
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
    ap.add_argument("--csv", required=True, help="待校验 final.csv 路径")
    ap.add_argument("--raw", help="raw.jsonl 路径（用于人工修订有据校验，可选）")
    ap.add_argument("--source", default="ai_tagging.py", help="合法词表真源 ai_tagging.py 路径")
    ap.add_argument("--expect", type=int, default=None, help="期望行数（默认不校验）")
    args = ap.parse_args()

    rep = Report()

    # 解析词表真源
    source = args.source
    if not os.path.isabs(source):
        source = os.path.join(os.path.dirname(os.path.abspath(__file__)), source)
    try:
        vocab = parse_vocab(source)
        rep.ok(f"词表真源解析成功: {source}（题材子类 {len(vocab['题材子类'])} 项）")
    except Exception as e:
        print(f"[FATAL] 词表真源解析失败，拒绝继续（宁可卡死不放过）: {e}", file=sys.stderr)
        return 1

    # raw 交叉表
    raw_by_id = {}
    if args.raw:
        try:
            with open(args.raw, encoding="utf-8") as f:
                for line in f:
                    line = line.strip()
                    if not line:
                        continue
                    rec = json.loads(line)
                    raw_by_id[str(rec.get("tmdb_id"))] = rec
            rep.ok(f"raw.jsonl 载入 {len(raw_by_id)} 条")
        except Exception as e:
            rep.err(f"raw.jsonl 载入失败: {e}")

    # 读 CSV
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
        rep.err(f"行数 {len(rows)} != 期望 {args.expect}")

    unit_count = 0
    for i, row in enumerate(rows, 1):
        tid = str(row.get("tmdb_id", "")).strip()
        label = f"row{i}(tmdb_id={tid})"
        if not tid.isdigit():
            rep.err(f"{label}: tmdb_id 非数字（疑似 IMDb tt 号静默丢行 bug 复发）-> {tid!r}")
        col_map = {}
        for col in ("glm_tags", "raw_tags", "existing_rule_tags"):
            raw = row.get(col, "")
            try:
                col_map[col] = json.loads(raw) if raw.strip() else {}
            except Exception as e:
                rep.err(f"{label}.{col}: JSON 解析失败 {e} -> {raw[:80]!r}")
                col_map[col] = None

        for col in ("glm_tags", "raw_tags"):
            obj = col_map.get(col)
            if obj is not None:
                before = len(rep.errors)
                check_tag_obj(obj, f"{label}.{col}", rep, vocab)
                # 统计取值单元数
                for d, val in obj.items():
                    if val is None:
                        continue
                    unit_count += len(val) if isinstance(val, list) else 1
                if len(rep.errors) == before:
                    pass

        # 仅补空缺不覆盖
        existing = col_map.get("existing_rule_tags")
        glm = col_map.get("glm_tags")
        if isinstance(existing, dict) and isinstance(glm, dict):
            for d, ev in existing.items():
                if ev not in (None, [], "") and d in glm and glm[d] not in (None, [], ""):
                    rep.err(f"{label}: 覆盖已有 rule 标签维度 {d}（existing={ev}, glm={glm[d]}），违反'仅补空缺不覆盖'")

        check_conflict(row.get("conflict", ""), label, rep)
        check_manual_revision(row, row.get("conflict", ""), label, rep, raw_by_id)

    rep.ok(f"共校验取值单元: {unit_count}")

    # 输出
    print("=" * 64)
    print("补标审阅产物硬校验报告")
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
