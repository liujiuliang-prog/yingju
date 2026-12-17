#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 GLM 补标产物（yingju-m1/data/review/glm_*.csv）净新增写入 mirror.db 的 tag 表。

口径（与 v1.66/v1.67 报告一致）：
  - 只写 source='ai'，只填"该影片该维度原本为空"的标签，绝不覆盖 rule/hy4 已有值；
  - 跳过 551653（巴拿马文件，政治敏感，无产物）；
  - 产物仅取审阅表 glm_*.csv（排除 *_missing_ids / *_failed_* / *_one_* 清单文件）；
  - 按 (movie_id, dimension, code) 去重，INSERT OR IGNORE 天然幂等，可反复执行。

用法：
  python3 import_glm_tags.py --dry-run          # 只读统计，不写库
  python3 import_glm_tags.py --backup           # 备份 mirror.db（写入前必做）
  python3 import_glm_tags.py --apply            # 实际写入 source='ai'
  python3 import_glm_tags.py --apply --db PATH  # 指定库路径
"""
import os, sys, csv, json, glob, sqlite3, argparse, shutil, datetime

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.normpath(os.path.join(HERE, "..", "data"))
REVIEW = os.path.join(DATA, "review")
DEFAULT_DB = os.path.join(DATA, "mirror.db")
SKIP_IDS = {551653}  # 政治敏感，大陆合规隐藏，永不入库

# 体验层 7 维 + 题材子类；值可能是 str / list[str]
DIMS = ["题材子类", "节奏", "基调", "情绪反应", "场面", "叙事", "深度", "尺度"]


def is_product_csv(path):
    base = os.path.basename(path)
    if not (base.startswith("glm_") and base.endswith(".csv")):
        return False
    # 排除清单/失败列表/单部重试清单，这些不是审阅产物
    bad = ("missing_ids", "failed", "_one_", "gapB_192", "gapA_failed")
    return not any(k in base for k in bad)


def load_products():
    """返回 {tmdb_id: {dimension: [code,...]}}，多产物按 id 合并、维度内去重。"""
    merged = {}
    files = sorted(p for p in glob.glob(os.path.join(REVIEW, "glm_*.csv")) if is_product_csv(p))
    for fp in files:
        with open(fp, encoding="utf-8-sig") as f:
            for row in csv.DictReader(f):
                try:
                    tid = int(float(row["tmdb_id"]))
                except (ValueError, KeyError, TypeError):
                    continue
                if tid in SKIP_IDS:
                    continue
                try:
                    tags = json.loads(row["glm_tags"])
                except (ValueError, KeyError, TypeError):
                    continue
                d = merged.setdefault(tid, {})
                for dim in DIMS:
                    v = tags.get(dim)
                    if v in (None, "", []):
                        continue
                    vals = v if isinstance(v, list) else [v]
                    bucket = d.setdefault(dim, [])
                    for x in vals:
                        x = str(x).strip()
                        if x and x not in bucket:
                            bucket.append(x)
    return merged, files


def existing_dims(conn, tid):
    """该影片在非 ai 来源（rule/hy4）已有标签的维度集合——这些维度绝不覆盖。"""
    return {r[0] for r in conn.execute(
        "SELECT DISTINCT dimension FROM tag WHERE movie_id=? AND source!='ai'", (tid,))}


def compute(conn, products):
    """返回 (insert_rows, stats)：只填原本为空的维度。"""
    inserts = []
    stat = {"movies": 0, "dims_filled": 0, "rows": 0, "skipped_dims": 0}
    for tid, dims in products.items():
        # 影片必须在 movie 表存在，避免孤儿标签
        if not conn.execute("SELECT 1 FROM movie WHERE tmdb_id=?", (tid,)).fetchone():
            continue
        have = existing_dims(conn, tid)
        touched = False
        for dim, codes in dims.items():
            if dim in have:
                stat["skipped_dims"] += 1
                continue  # 该维度库里已有值（rule/hy4/旧ai），绝不覆盖
            for code in codes:
                inserts.append((tid, dim, code, 0.75, "ai"))
                stat["rows"] += 1
            stat["dims_filled"] += 1
            touched = True
        if touched:
            stat["movies"] += 1
    return inserts, stat


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", default=DEFAULT_DB)
    ap.add_argument("--dry-run", action="store_true", help="只统计不写库")
    ap.add_argument("--backup", action="store_true", help="写库前备份")
    ap.add_argument("--apply", action="store_true", help="清空旧 ai 层并从 review CSV 全量重建（幂等）")
    ap.add_argument("--purge", action="store_true", help="只清空 source='ai'（回滚用），不导入")
    args = ap.parse_args()

    products, files = load_products()
    print(f"产物文件 {len(files)} 个；唯一影片 {len(products)} 部（已排除 {sorted(SKIP_IDS)}）")

    if not os.path.exists(args.db):
        print(f"库不存在：{args.db}"); sys.exit(2)
    conn = sqlite3.connect(args.db)
    conn.execute("PRAGMA journal_mode=WAL")

    inserts, stat = compute(conn, products)
    print("=== 净新增计划（不覆盖已有维度）===")
    print(f"  涉及影片：{stat['movies']} 部")
    print(f"  新增维度：{stat['dims_filled']} 个（影片×维度）")
    print(f"  新增行数：{stat['rows']} 行 source='ai'")
    print(f"  跳过维度：{stat['skipped_dims']} 个（库里已有 value，保留原值）")
    by_dim = {}
    for r in inserts:
        by_dim[r[1]] = by_dim.get(r[1], 0) + 1
    print("  分维度新增行数：", dict(sorted(by_dim.items())))

    # --purge 优先处理（独立于 --apply，回滚用）
    if args.purge:
        before = conn.execute("SELECT count(*) FROM tag WHERE source='ai'").fetchone()[0]
        conn.execute("DELETE FROM tag WHERE source='ai'")
        conn.commit()
        print(f"\n[PURGE] 已清空 source='ai'：{before} → 0 行")
        conn.close(); return

    if args.dry_run or not args.apply:
        print("\n[DRY-RUN] 未写库。确认无误后加 --apply 执行。")
        conn.close(); return

    if args.backup:
        ts = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
        bak = f"{args.db}.bak.{ts}"
        shutil.copy2(args.db, bak)
        print(f"\n已备份：{bak}")

    # --apply：先清空旧 ai 层，再从 review CSV 全量重建，保证 review 是唯一真相源、幂等
    before = conn.execute("SELECT count(*) FROM tag WHERE source='ai'").fetchone()[0]
    conn.execute("DELETE FROM tag WHERE source='ai'")
    conn.executemany("INSERT OR IGNORE INTO tag VALUES (?,?,?,?,?)", inserts)
    conn.commit()
    after = conn.execute("SELECT count(*) FROM tag WHERE source='ai'").fetchone()[0]
    print(f"\n[APPLY] 清空旧ai层后全量重建：{before} → {after} 行（净 {after-before:+d}）")
    print("[APPLY] 非 ai 来源(rule/hy4)标签未被触碰；551653 未入库。")
    conn.close()


if __name__ == "__main__":
    main()
