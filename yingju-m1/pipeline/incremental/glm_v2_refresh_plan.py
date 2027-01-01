#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""题材子类补标后 · v2 链路增量刷新计划器。

背景：merge_tag12_to_catalog.py 把新的 sub 并入 catalog 后，precompute_recall_v2.py 会覆盖
recall_v2_{ch}_{lang}.jsonl；而 glm_v2_{ch}_{lang}.jsonl 里已完成的精排 top 是按【旧】召回候选集
排的。build_sim_v2.py 用 `simmap.get(k, 0.0)` 取分 → 旧 top 里若含新召回已剔除的 key 会写出
raw_sim=0 的坏条目。故先做差异审计，再只对受影响源重跑 GLM 精排。

用法：
  python glm_v2_refresh_plan.py --backup   # 合并前快照 recall_v2_* + catalog.json（只备一次）
  python glm_v2_refresh_plan.py --plan     # 对比备份/现文件，写 glm_v2_refresh_plan.json
  python glm_v2_refresh_plan.py --apply    # 把需重跑的 key 从 glm_v2_*.jsonl 摘出另存，原文件只留有效条
重跑：对 plan 里 buckets 逐个 `python precompute_glm_v2.py --bucket ch/lang`
"""
import argparse
import collections
import json
import os
import shutil
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import precompute_common as P

BACKUP = os.path.join(P.OUT, "backup_pre_sub")
PLAN = os.path.join(P.OUT, "glm_v2_refresh_plan.json")


def iter_jsonl(p):
    if not os.path.isfile(p):
        return
    for l in open(p, encoding="utf-8"):
        l = l.strip()
        if l:
            try:
                yield json.loads(l)
            except Exception:
                continue


def buckets():
    cat = P.jload(os.path.join(P.OUT, "catalog.json"), {})["items"]
    bs = sorted({(x["channel"], x["lang"]) for x in cat})
    return bs


def do_backup():
    os.makedirs(BACKUP, exist_ok=True)
    n = 0
    for ch, lang in buckets():
        tag = "%s_%s" % (ch, lang)
        for pref in ("recall_v2", "glm_v2"):
            src = os.path.join(P.OUT, "%s_%s.jsonl" % (pref, tag))
            dst = os.path.join(BACKUP, "%s_%s.jsonl" % (pref, tag))
            if os.path.isfile(src) and not os.path.isfile(dst):
                shutil.copyfile(src, dst)
                n += 1
        fc = os.path.join(P.OUT, "catalog.json")
        dc = os.path.join(BACKUP, "catalog.json")
        if os.path.isfile(fc) and not os.path.isfile(dc):
            shutil.copyfile(fc, dc)
            n += 1
    print("backup files=%d -> %s" % (n, BACKUP))


def sub_map(path):
    m = {}
    if path.endswith(".json"):
        for x in (P.jload(path, {}) or {}).get("items", []):
            m[x["key"]] = set(x.get("sub") or [])
        return m
    for d in iter_jsonl(path):
        m[d["key"]] = set(d.get("sub") or [])
    return m


def do_plan(apply=False):
    old_cat = sub_map(os.path.join(BACKUP, "catalog.json"))
    new_cat = sub_map(os.path.join(P.OUT, "catalog.json"))
    gained = {k for k in new_cat if new_cat[k] - old_cat.get(k, set())}
    print("catalog sub gained=%d" % len(gained))

    plan = {"generated_at": P.now_iso(), "gained_sub": len(gained), "buckets": {}, "need_rerun": []}
    for ch, lang in buckets():
        tag = "%s_%s" % (ch, lang)
        op = os.path.join(BACKUP, "recall_v2_%s.jsonl" % tag)
        np_ = os.path.join(P.OUT, "recall_v2_%s.jsonl" % tag)
        if not os.path.isfile(op) or not os.path.isfile(np_):
            continue
        old = {}
        for d in iter_jsonl(op):
            old[d["key"]] = {k for k, _ in (d.get("cands") or [])}
        new = {}
        for d in iter_jsonl(np_):
            new[d["key"]] = {k for k, _ in (d.get("cands") or [])}

        n_hard = n_candchg = n_meta = 0
        hard, candchg, meta = set(), set(), set()
        glm_p = os.path.join(P.OUT, "glm_v2_%s.jsonl" % tag)
        recs = {}
        for d in iter_jsonl(glm_p):
            recs[d["key"]] = d

        for k, nc in new.items():
            oc = old.get(k, set())
            r = recs.get(k)
            top = (r or {}).get("top") or []
            is_hard = any(t not in nc for t in top) if top else False
            is_chg = oc != nc
            # 元数据变化：源自身或任一候选本次新拿到子类（GLM 看到的 子类: 字段变了）
            is_meta = (k in gained) or bool(nc & gained)
            if is_hard:
                hard.add(k)
            if is_chg:
                candchg.add(k)
            if is_meta:
                meta.add(k)
        # 召回新出现、glm 还没做的 key 由 precompute_glm_v2.py 自动补（不在 done 里）
        need = hard | candchg
        # 仅元数据变化（候选集没变）：分数重算即可，顺序可留；是否需要重排另列统计
        meta_only = meta - need
        entry = {
            "bucket": "%s/%s" % (ch, lang), "sources": len(new), "glm_done": len(recs),
            "hard_invalid": len(hard), "candset_changed": len(candchg),
            "meta_changed": len(meta), "meta_only": len(meta_only),
            "need_rerun": len(need),
        }
        plan["buckets"][tag] = entry
        if need:
            plan["need_rerun"].append(tag)
            plan["buckets"][tag]["need_keys"] = sorted(need)
        if apply:
            _apply_bucket(tag, need)
        print("  %-14s src=%-5d done=%-5d hard=%-4d chg=%-4d meta=%-5d meta_only=%-5d rerun=%-5d" % (
            tag, len(new), len(recs), len(hard), len(candchg), len(meta), len(meta_only), len(need)), flush=True)

    P.atomic_json(PLAN, plan)
    print("PLAN ->", PLAN, "| buckets_need_rerun=%d sources=%d" % (
        len(plan["need_rerun"]), sum(plan["buckets"][t]["need_rerun"] for t in plan["need_rerun"])))


def _apply_bucket(tag, need):
    """把 need 里的 key 从 glm_v2_{tag}.jsonl 摘出存到 backup/rerun_{tag}.jsonl，原文件保留有效条。"""
    glm_p = os.path.join(P.OUT, "glm_v2_%s.jsonl" % tag)
    if not os.path.isfile(glm_p):
        return
    side = os.path.join(BACKUP, "rerun_glm_v2_%s.jsonl" % tag)
    keep, dropped = [], []
    for d in iter_jsonl(glm_p):
        (dropped if d["key"] in need else keep).append(d)
    if not dropped:
        return
    with open(side, "w", encoding="utf-8") as f:
        for d in dropped:
            f.write(json.dumps(d, ensure_ascii=False) + "\n")
    tmp = glm_p + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        for d in keep:
            f.write(json.dumps(d, ensure_ascii=False) + "\n")
    os.replace(tmp, glm_p)
    print("  applied %s dropped=%d kept=%d" % (tag, len(dropped), len(keep)), flush=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--backup", action="store_true")
    ap.add_argument("--plan", action="store_true")
    ap.add_argument("--apply", action="store_true")
    a = ap.parse_args()
    if a.backup:
        do_backup()
    if a.plan or a.apply:
        do_plan(apply=a.apply)


if __name__ == "__main__":
    main()
