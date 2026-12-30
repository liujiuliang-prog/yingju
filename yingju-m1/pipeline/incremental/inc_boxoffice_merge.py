#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把年度票房 Top50 救援影片正式并入本地电影库（可回退、幂等、逐项校验）。

入库链路与现有每日构建完全对齐：
  1) 备份将要改动的文件（mirror.db / works_master.json / light*.json）
  2) 320 部详情 JSON → yingju-m1/data/raw/{tmdb_id}.json（供 raw_geo 取原声/产地，避免塌 other）
  3) 320 部 → mirror.db 的 movie 表（字段严格对齐 build_mirror.py）
  4) 运行 build_snapshot.py 重建中文主链路 light/catalog/index/tags/pools/meta 等
  5) works_master.json：插入 320 部（eligible=True, threshold=5.8）+ 修正 252 部已在库误判
  6) 多语 light_en/hant/ja/ko.json：追加 320 部（无译名按既定口径用英文原名兜底）
  7) 逐项校验：raw / mirror / works_master / light / 多语 light 全覆盖，无重复，输出回执

安全边界：不上传 KV、不部署、不改 liu 的实现代码；发布由后端（liu）验收定夺。
"""
import argparse
import json
import os
import shutil
import sqlite3
import subprocess
import sys
from datetime import datetime

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import inc_common as C

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(os.path.dirname(HERE))
ROOT = os.path.dirname(M1)
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
RAW = os.path.join(M1, "data", "raw")
DETAIL_DIR = os.path.join(M1, "data", "boxoffice", "tmdb_details")
BO = os.path.join(M1, "data", "boxoffice")
MIRROR = os.path.join(M1, "data", "mirror.db")
MASTER = os.path.join(SNAP, "works_master.json")
BUILD_SNAPSHOT = os.path.join(ROOT, "yingju-demo", "cloud", "build_snapshot.py")

# 复用 build_snapshot.py 的口径常量与纯函数，保持派生字段严格一致
sys.path.insert(0, os.path.dirname(BUILD_SNAPSHOT))
import build_snapshot as S  # noqa: E402


def stamp():
    return datetime.now().strftime("%Y%m%d_%H%M%S")


def backup_files(tag):
    bdir = os.path.join(BO, "backup_" + tag)
    os.makedirs(bdir, exist_ok=True)
    targets = [MIRROR, MASTER] + [os.path.join(SNAP, fn) for fn in
                                  ("light.json", "light_en.json", "light_hant.json",
                                   "light_ja.json", "light_ko.json", "index.json",
                                   "catalog.json", "tags.json", "meta.json")]
    made = []
    for p in targets:
        if os.path.isfile(p):
            dst = os.path.join(bdir, os.path.basename(p))
            shutil.copy2(p, dst)
            made.append({"path": dst, "bytes": os.path.getsize(dst)})
    return bdir, made


def write_raw(core):
    added, existed = 0, 0
    for x in core:
        tid = int(x["tmdb_id"])
        dst = os.path.join(RAW, "%d.json" % tid)
        if os.path.isfile(dst):
            existed += 1
            continue
        src = os.path.join(DETAIL_DIR, "%d.json" % tid)
        if not os.path.isfile(src):
            raise RuntimeError("缺 TMDB 详情缓存: %s" % src)
        with open(src, "rb") as f:
            payload = f.read()
        d = json.loads(payload.decode("utf-8"))
        if int(d.get("id") or 0) != tid:
            raise RuntimeError("详情 ID 不符: %s" % src)
        with open(dst, "wb") as f:
            f.write(payload)
        added += 1
    return added, existed


def insert_mirror(core):
    c = sqlite3.connect(MIRROR)
    before = c.execute("SELECT COUNT(*) FROM movie").fetchone()[0]
    added, existed = 0, 0
    for x in core:
        tid = int(x["tmdb_id"])
        d = C.jload(os.path.join(DETAIL_DIR, "%d.json" % tid), {})
        rel = d.get("release_date") or x.get("release_date") or ""
        genres = [g.get("name") for g in (d.get("genres") or []) if g.get("name")]
        pp = d.get("poster_path")
        if pp and not str(pp).startswith("/"):
            pp = "/" + str(pp)
        row = (tid, x.get("title") or d.get("title"), d.get("original_title") or x.get("original_title"),
               int(x.get("year") or (rel[:4] if rel[:4].isdigit() else 0)),
               rel or None, x.get("domain"), int(d.get("runtime") or 0),
               float(d.get("vote_average") or 0), int(d.get("vote_count") or 0),
               None, None, 0, (d.get("overview") or "").strip() or None, pp,
               json.dumps(genres, ensure_ascii=False), 1, C.now_iso())
        cur = c.execute("SELECT 1 FROM movie WHERE tmdb_id=?", (tid,))
        if cur.fetchone():
            existed += 1
            continue
        c.execute("""INSERT INTO movie (tmdb_id, title_cn, title_orig, year, release_date, domain,
                     runtime, vote_avg, vote_count, douban_score, douban_at, quality_tier,
                     overview, poster_path, genres, status, updated_at)
                     VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", row)
        added += 1
    c.commit()
    after = c.execute("SELECT COUNT(*) FROM movie").fetchone()[0]
    c.close()
    return before, after, added, existed


def run_build_snapshot():
    env = dict(os.environ)
    env["SNAPSHOT_MIN_VOTE"] = "0"
    p = subprocess.run([sys.executable, BUILD_SNAPSHOT], cwd=os.path.dirname(BUILD_SNAPSHOT),
                       env=env, capture_output=True, text=True, timeout=1800)
    if p.returncode != 0:
        raise RuntimeError("build_snapshot.py 失败:\n" + p.stdout[-2000:] + "\n" + p.stderr[-2000:])
    return (p.stdout or "").strip().splitlines()[-12:]


def patch_works_master(core, misjudged):
    d = C.jload(MASTER, {})
    items = d.get("items") or []
    by_tid = {int(x.get("tmdb_id") or 0): x for x in items if x.get("tmdb_id")}
    inserted, fixed = 0, 0
    for x in core:
        tid = int(x["tmdb_id"])
        if tid in by_tid:
            it = by_tid[tid]
            it["eligible"] = True
            it["threshold"] = 5.8
            it["source"] = x.get("source") or "tmdb_discover_top50_rescue"
            it["rescue_reason"] = x.get("rescue_reason")
        else:
            items.append(dict(x))
            by_tid[tid] = items[-1]
            inserted += 1
    for x in misjudged:
        tid = int(x["tmdb_id"])
        it = by_tid.get(tid)
        if it and it.get("eligible") is False:
            it["eligible"] = True
            it["threshold"] = 5.8
            it["rescue_reason"] = x.get("rescue_reason") or "已在库但eligible=False，TMDB Top50∩[5.8,6.5]"
            it["rescue_source"] = "tmdb_discover_top50_rescue"
            fixed += 1
    from collections import Counter
    d["items"] = items
    meta = d.get("meta") or {}
    meta["date"] = C.today()
    meta["total"] = len(items)
    meta["by_type"] = dict(Counter(x.get("type") for x in items))
    meta["eligible_by_type"] = dict(Counter(x.get("type") for x in items if x.get("eligible")))
    meta["boxoffice_rescue"] = {
        "date": C.today(), "inserted": inserted, "eligible_fixed": fixed,
        "threshold": 5.8,
        "formula": "年度Top50 ∩ TMDB[5.8,6.5]（历史补录）；年度Top50 ∩ (TMDB[5.8,6.5] ∪ IMDb[6.5,10])（增量）",
    }
    d["meta"] = meta
    C.atomic_json(MASTER, d)
    return len(items), inserted, fixed


def patch_i18n_lights(core_ids):
    """多语 light 追加 320 部：无译名按既定口径用英文原名兜底，不编造译名。"""
    zh = C.jload(os.path.join(SNAP, "light.json"), {})
    by_tid = {int(x["tmdb_id"]): x for x in zh.get("items", []) if x.get("tmdb_id")}
    out = {}
    for lang in ("en", "hant", "ja", "ko"):
        p = os.path.join(SNAP, "light_%s.json" % lang)
        d = C.jload(p, {})
        items = d.get("items") or []
        have = {int(x["tmdb_id"]) for x in items if x.get("tmdb_id")}
        # 与该文件既有条目键集合保持一致（hant 为旧版精简字段）
        keys = list(items[0].keys()) if items else list(zh["items"][0].keys())
        added = 0
        for tid in core_ids:
            if tid in have or tid not in by_tid:
                continue
            base = by_tid[tid]
            row = {k: base.get(k) for k in keys}
            row["title_cn"] = base.get("title_orig") or base.get("title_cn")
            row["title_orig"] = base.get("title_orig")
            row["_n_cn"] = S.norm(row["title_cn"])
            items.append(row)
            added += 1
        d["items"] = items
        C.atomic_json(p, d)
        out[lang] = {"total": len(items), "added": added, "bytes": os.path.getsize(p)}
    return out


def verify(core_ids, mis_ids):
    master = C.jload(MASTER, {})
    mitems = master.get("items") or []
    mids = [int(x["tmdb_id"]) for x in mitems if x.get("tmdb_id")]
    mm = {int(x["tmdb_id"]): x for x in mitems if x.get("tmdb_id")}
    light = C.jload(os.path.join(SNAP, "light.json"), {})
    litems = light.get("items") or []
    lids = [int(x["tmdb_id"]) for x in litems if x.get("tmdb_id")]
    lm = {int(x["tmdb_id"]): x for x in litems if x.get("tmdb_id")}
    c = sqlite3.connect("file:" + MIRROR + "?mode=ro&immutable=1", uri=True)
    db_ids = {int(r[0]) for r in c.execute("SELECT tmdb_id FROM movie")}
    c.close()

    checks = {
        "core_in_raw": sum(1 for t in core_ids if os.path.isfile(os.path.join(RAW, "%d.json" % t))),
        "core_in_mirror": len(set(core_ids) & db_ids),
        "core_in_works_master": len(set(core_ids) & set(mids)),
        "core_in_works_master_eligible": sum(1 for t in core_ids if mm.get(t, {}).get("eligible") is True),
        "core_in_light": len(set(core_ids) & set(lids)),
        "core_in_light_qualify_floor": sum(1 for t in core_ids
                                           if lm.get(t, {}).get("vote_avg", 0) >= 5.8
                                           and lm.get(t, {}).get("vote_count", 0) >= 30),
        "misjudged_fixed_eligible": sum(1 for t in mis_ids if mm.get(t, {}).get("eligible") is True),
        "works_master_duplicate_ids": len(mids) - len(set(mids)),
        "light_duplicate_ids": len(lids) - len(set(lids)),
    }
    i18n = {}
    for lang in ("en", "hant", "ja", "ko"):
        d = C.jload(os.path.join(SNAP, "light_%s.json" % lang), {})
        ids = {int(x["tmdb_id"]) for x in d.get("items", []) if x.get("tmdb_id")}
        i18n[lang] = len(set(core_ids) & ids)
    checks["core_in_i18n_lights"] = i18n
    # 历史 works_master 存在 392 个重复 tmdb_id（同一 ID 的 movie/anime 双条目），
    # 与本次补录无关；只校验本次补录未引入任何新重复。
    from collections import Counter
    mc = Counter(mids)
    checks["core_new_duplicates"] = sum(1 for t in core_ids if mc.get(t, 0) > 1)
    checks["works_master_historical_duplicate_ids"] = checks.pop("works_master_duplicate_ids")
    return {
        "counts": checks,
        "totals": {"mirror_movie": len(db_ids), "works_master": len(mitems), "light": len(litems),
                   "works_master_eligible_movie": sum(1 for x in mitems
                                                      if x.get("type") == "movie" and x.get("eligible"))},
        "pass": (checks["core_in_raw"] == len(core_ids)
                 and checks["core_in_mirror"] == len(core_ids)
                 and checks["core_in_works_master"] == len(core_ids)
                 and checks["core_in_works_master_eligible"] == len(core_ids)
                 and checks["core_in_light"] == len(core_ids)
                 and checks["core_in_light_qualify_floor"] == len(core_ids)
                 and checks["misjudged_fixed_eligible"] == len(mis_ids)
                 and checks["core_new_duplicates"] == 0
                 and checks["light_duplicate_ids"] == 0
                 and all(v == len(core_ids) for v in i18n.values())),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--skip-rebuild", action="store_true", help="跳过 build_snapshot.py（仅调试）")
    ap.add_argument("--no-backup", action="store_true")
    args = ap.parse_args()

    core = C.jload(os.path.join(BO, "tmdb_boxoffice_rescue_core.json"), {}).get("items") or []
    mis = C.jload(os.path.join(BO, "tmdb_boxoffice_inlib_misjudged.json"), {}).get("items") or []
    core_ids = [int(x["tmdb_id"]) for x in core]
    mis_ids = [int(x["tmdb_id"]) for x in mis]
    assert len(core_ids) == len(set(core_ids)) == 320, "主补录包应为 320 唯一 ID"
    assert len(mis_ids) == len(set(mis_ids)) == 252, "误判包应为 252 唯一 ID"
    assert not (set(core_ids) & set(mis_ids)), "两包 ID 不应重叠"

    tag = stamp()
    bdir, backups = (None, []) if args.no_backup else backup_files(tag)
    print("备份:", bdir, len(backups), "文件", flush=True)

    a, e = write_raw(core)
    print("raw 补写: 新增 %d / 已有 %d" % (a, e), flush=True)

    before, after, ma, me = insert_mirror(core)
    print("mirror.db: %d -> %d（新增 %d / 已有 %d）" % (before, after, ma, me), flush=True)

    tail = [] if args.skip_rebuild else run_build_snapshot()
    for line in tail:
        print("  build_snapshot:", line, flush=True)

    wm_total, wm_ins, wm_fix = patch_works_master(core, mis)
    print("works_master: 总数 %d / 新增 %d / 解除误判 %d" % (wm_total, wm_ins, wm_fix), flush=True)

    i18n = patch_i18n_lights(core_ids)
    print("多语 light:", json.dumps(i18n, ensure_ascii=False), flush=True)

    v = verify(core_ids, mis_ids)
    print("校验:", json.dumps(v, ensure_ascii=False, indent=2), flush=True)
    receipt = {
        "date": C.today(), "time": datetime.now().isoformat(timespec="seconds"),
        "backup_dir": bdir, "backups": backups,
        "core_count": len(core_ids), "misjudged_count": len(mis_ids),
        "raw_added": a, "mirror_added": ma, "works_master_inserted": wm_ins,
        "works_master_eligible_fixed": wm_fix, "i18n_lights": i18n,
        "build_snapshot_tail": tail, "verify": v,
        "safety": "仅本地电影库快照；未上传 KV、未部署、未改 liu 实现代码",
    }
    rp = os.path.join(BO, "boxoffice_merge_receipt.json")
    C.atomic_json(rp, receipt)
    print("回执:", rp, os.path.getsize(rp), "B", flush=True)
    if not v["pass"]:
        sys.exit(2)


if __name__ == "__main__":
    main()
