#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""增量更新总控：四类片库（日更）+ 演员导演（月更）。

  python inc_run_all.py --scope daily     # 电影 + 电视剧/综艺/动画
  python inc_run_all.py --scope monthly   # 演员/导演
  python inc_run_all.py --scope all       # 全部
  python inc_run_all.py --scope daily --dry-run

默认只产出增量包与回执，不覆盖生产快照、不上传 KV、不部署。
"""
import argparse
import ast
import json
import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import inc_common as C

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPTS = {
    "movies": ("inc_movies.py", ["--days"]),
    "shows": ("inc_shows.py", ["--days"]),
    "people": ("inc_people.py", ["--days"]),
}


def run_one(key, days, extra):
    fn, _ = SCRIPTS[key]
    cmd = [sys.executable, os.path.join(HERE, fn), "--days", str(days)] + extra
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=3600)
    tail = (p.stdout or "").strip().splitlines()
    receipt = None
    for line in reversed(tail):
        if line.startswith("回执:"):
            try:
                receipt = json.loads(line.split("回执:", 1)[1].strip())
            except Exception:
                try:
                    receipt = ast.literal_eval(line.split("回执:", 1)[1].strip())
                except Exception:
                    pass
            break
    return {
        "script": fn, "exit_code": p.returncode,
        "receipt": receipt, "tail": tail[-8:],
        "stderr": (p.stderr or "")[-600:],
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--scope", choices=["daily", "monthly", "all"], default="daily")
    ap.add_argument("--days", type=int, default=0, help="覆盖默认回溯天数（daily=3/7，monthly=30）")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--limit-ids", type=int, default=None,
                    help="仅透传给电影脚本（0=不限，自测用小值）")
    args = ap.parse_args()

    plan = []
    if args.scope in ("daily", "all"):
        plan.append(("movies", args.days or 3))
        plan.append(("shows", args.days or 7))
    if args.scope in ("monthly", "all"):
        plan.append(("people", args.days or 30))

    results = {}
    for key, days in plan:
        extra = []
        if args.dry_run:
            extra.append("--dry-run")
        if key == "movies" and args.limit_ids is not None:
            extra += ["--limit-ids", str(args.limit_ids)]
        print(f"=== {key} (--days {days}) ===", flush=True)
        r = run_one(key, days, extra)
        results[key] = r
        print(f"  exit={r['exit_code']} | {r['receipt']}", flush=True)
        if r["exit_code"] != 0:
            print("  STDERR:", r["stderr"][:400], flush=True)

    ts = C.now_iso().replace(":", "").replace("-", "")
    report = {"scope": args.scope, "dry_run": args.dry_run, "at": C.now_iso(), "results": results}
    path = os.path.join(C.INC_DIR, "run_report_%s.json" % ts)
    C.atomic_json(path, report)
    ok = all(r["exit_code"] == 0 for r in results.values())
    print(f"报告 {path} | ALL_OK={ok}", flush=True)
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
