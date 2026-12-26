#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""演员 / 导演月度增量库更新（TMDB /person/changes）。

与 output/actor_director_v1.0/演员总表.csv、导演总表.csv 的 tmdb_person_id 做差集，
按 known_for_department 分演员/导演，产出增量 JSON + 两个 delta CSV（UTF-8 BOM），
字段对齐 v1.0 总表关键列，不覆盖既有总表。

用法：
  python inc_people.py                 # 回溯 30 天（月度）
  python inc_people.py --days 7        # 周度补漏
  python inc_people.py --dry-run
"""
import argparse
import csv
import datetime as dt
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import inc_common as C

BASE = os.path.join(C.ROOT, "output", "actor_director_v1.0")
ACTORS = os.path.join(BASE, "演员总表.csv")
DIRECTORS = os.path.join(BASE, "导演总表.csv")

ACTOR_COLS = ["tmdb_person_id", "entity_key", "name", "original_name", "gender_cn",
              "category", "group", "macro", "source", "role", "birth_year", "gen_zh",
              "country_code", "country_zh", "profile_path", "known_for", "popularity",
              "biography_zh", "birthday", "place_of_birth"]
DIRECTOR_COLS = ["tmdb_person_id", "entity_key", "name", "original_name", "gender_cn",
                 "category", "group", "source", "role", "birthday", "place_of_birth",
                 "profile_path", "known_for", "also_known_as", "biography_zh", "popularity"]


def known_ids():
    out = set()
    for p in (ACTORS, DIRECTORS):
        if not os.path.isfile(p):
            continue
        with open(p, encoding="utf-8-sig", newline="") as f:
            for r in csv.DictReader(f):
                try:
                    out.add(int(r.get("tmdb_person_id") or 0))
                except (TypeError, ValueError):
                    pass
    out.discard(0)
    return out


def gender_cn(g):
    return {1: "男", 2: "女"}.get(g, "未知")


def to_rows(d):
    pid = int(d.get("id") or 0)
    dept = d.get("known_for_department") or ""
    kf_raw = d.get("known_for") or []
    if isinstance(kf_raw, dict):
        kf_raw = kf_raw.get("results") or []
    kf = " | ".join(x.get("title") or x.get("name") or ""
                    for x in (kf_raw[:6] if isinstance(kf_raw, list) else [])
                    if isinstance(x, dict) and (x.get("title") or x.get("name")))
    common = {
        "tmdb_person_id": str(pid),
        "entity_key": "tmdb:%d" % pid,
        "name": d.get("name") or "",
        "original_name": d.get("original_name") or "",
        "gender_cn": gender_cn(d.get("gender")),
        "profile_path": d.get("profile_path") or "",
        "known_for": kf,
        "popularity": d.get("popularity") or 0,
        "biography_zh": (d.get("biography") or "")[:300],
        "birthday": d.get("birthday") or "",
        "place_of_birth": d.get("place_of_birth") or "",
        "also_known_as": " | ".join(d.get("also_known_as") or []),
    }
    if dept == "Acting":
        common.update({"category": "演员增量", "group": "", "macro": "", "source": "TMDB",
                       "role": "Actor", "birth_year": (d.get("birthday") or "")[:4],
                       "gen_zh": "", "country_code": "", "country_zh": ""})
        return "actors", {k: common.get(k, "") for k in ACTOR_COLS}
    if dept == "Directing":
        common.update({"category": "导演增量", "group": "", "source": "TMDB", "role": "Director"})
        return "directors", {k: common.get(k, "") for k in DIRECTOR_COLS}
    return None, None


def write_csv(path, cols, rows):
    with open(path, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=cols)
        w.writeheader()
        w.writerows(rows)
    return os.path.getsize(path)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--days", type=int, default=30)
    ap.add_argument("--min-pop", type=float, default=1.0)
    ap.add_argument("--limit-ids", type=int, default=1500,
                    help="最多拉多少条人物详情（默认 1500 保护 TMDB 额度；0=不限）")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    cli = C.TMDB()
    known = known_ids()
    changed = []
    for s, e in C.date_windows(args.days, chunk=14):
        part = cli.changes("person", s, e)
        print(f"  /person/changes {s}..{e}: {len(part)} ids", flush=True)
        changed.extend(part)
    changed = list(dict.fromkeys(changed))
    new_ids = [i for i in changed if i not in known]
    unknown_total = len(new_ids)
    print(f"变更人物 {len(changed)}，库外新 ID {unknown_total}（既有 {len(known)}）", flush=True)
    if args.limit_ids:
        new_ids = new_ids[:args.limit_ids]

    actors, directors = [], []
    skipped, failed = 0, 0
    for n, pid in enumerate(new_ids, 1):
        d = cli.get("/person/%d" % pid, {"language": "zh-CN",
                                         "append_to_response": "known_for"})
        if d is None:
            failed += 1
            continue
        if float(d.get("popularity") or 0) < args.min_pop:
            skipped += 1
            continue
        kind, row = to_rows(d)
        if kind == "actors":
            actors.append(row)
        elif kind == "directors":
            directors.append(row)
        else:
            skipped += 1
        if n % 100 == 0:
            print(f"  人物详情 {n}/{len(new_ids)}：演员 {len(actors)} / 导演 {len(directors)}", flush=True)

    ym = dt.date.today().strftime("%Y-%m")
    summary = {
        "month": ym, "days": args.days, "changed_ids": len(changed),
        "unknown_ids": unknown_total, "detail_capped": unknown_total > len(new_ids),
        "added_actors": len(actors),
        "added_directors": len(directors), "skipped": skipped, "failed": failed,
        "tmdb_calls": cli.calls, "tmdb_errors": cli.errors,
    }
    if not args.dry_run:
        p_json = os.path.join(C.INC_DIR, "people_%s.json" % ym)
        C.atomic_json(p_json, {"month": ym, "source": "TMDB /person/changes",
                               "summary": summary, "actors": actors, "directors": directors})
        p_a = os.path.join(C.INC_DIR, "actors_delta_%s.csv" % ym)
        p_d = os.path.join(C.INC_DIR, "directors_delta_%s.csv" % ym)
        write_csv(p_a, ACTOR_COLS, actors)
        write_csv(p_d, DIRECTOR_COLS, directors)
        state = C.load_state("people")
        if not summary["detail_capped"]:
            state["last_sync"] = C.today()
        state["last_counts"] = summary
        C.save_state("people", state)
        print(f"写出 {p_json} / {p_a} / {p_d}", flush=True)
    else:
        print("DRY-RUN：未写盘", flush=True)
    print("回执:", C.receipt("inc_people", **summary), flush=True)


if __name__ == "__main__":
    main()
