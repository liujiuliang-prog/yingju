#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Actions 当月用量报告（按 workflow × 触发者分账）

用途
----
私有库 Actions 的分钟数**计费给仓库属主**，与「谁点的」无关 ——
所以仓库里所有协作者（属主本人、代码侧、数据侧、端上开发）跑出来的
run 全部吃**同一份** 2,000 分钟/月 免费额度。任何人的高频触发都会
把其他人的日更一起拖停（2026-12-21~12-24 就是这样全仓 steps=0）。

本脚本输出当月用量的**分账表**，让三方看到同一本账：
  * 按 workflow 聚合 → 哪些链路最烧；
  * 按触发者聚合 → 谁点了、点了多少；
  * 定时任务单列为「无人值守」→ 不算到任何个人头上，避免误伤。

口径
----
默认用 **run 级元数据**（created → updated）估算，是计费分钟的**上界**，
只花约 10 次 API 调用即可出全表，适合日常自查。
需要与 GitHub 完全一致的精确值时加 `--exact`：逐 run 拉 jobs，
按 job 向上取整到整分钟（与官方计费口径对齐），代价是数百次 API 调用。

用法
----
    python3 .github/scripts/billing_report.py              # 估算版（默认）
    python3 .github/scripts/billing_report.py --exact      # 精确版（贵）
    python3 .github/scripts/billing_report.py --month 2026-12  # 指定月份
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import urllib.error
import urllib.request
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor

REPO = os.environ.get("GITHUB_REPOSITORY", "liujiuliang-prog/yingju")
TOKEN = os.environ.get("GITHUB_TOKEN", "")
API = "https://api.github.com"
MAX_WORKERS = 12
MAX_PAGES = 25  # 25 * 100 = 2500 runs，安全上限


def _get(url: str, retries: int = 3):
    last = None
    for attempt in range(retries):
        req = urllib.request.Request(
            url,
            headers={
                "Authorization": "Bearer " + TOKEN,
                "Accept": "application/vnd.github+json",
                "User-Agent": "billing-report",
            },
        )
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return json.load(resp)
        except urllib.error.HTTPError as exc:
            last = exc
            if exc.code not in (403, 429) and exc.code < 500:
                raise
        except Exception as exc:
            last = exc
        if attempt < retries - 1:
            import time

            time.sleep(2 ** attempt)
    raise RuntimeError(f"GitHub API 请求失败（重试 {retries} 次）: {last}")


def _month_bounds(month: str | None) -> tuple[str, str]:
    """返回 [start, end) 的 UTC ISO 字符串。"""
    if month:
        year, mon = (int(x) for x in month.split("-"))
        start = dt.datetime(year, mon, 1, tzinfo=dt.timezone.utc)
    else:
        now = dt.datetime.now(dt.timezone.utc)
        start = now.replace(day=1, hour=0, minute=0, second=0, microsecond=0)
    end = (start.replace(day=28) + dt.timedelta(days=4)).replace(day=1)
    return start.strftime("%Y-%m-%dT%H:%M:%SZ"), end.strftime("%Y-%m-%dT%H:%M:%SZ")


def _fetch_runs(start: str, end: str) -> list[dict]:
    runs: list[dict] = []
    page = 1
    while page <= MAX_PAGES:
        try:
            batch = _get(
                f"{API}/repos/{REPO}/actions/runs?per_page=100&page={page}"
                f"&created=%3E%3D{start}&created=%3C{end}"
            ).get("workflow_runs", [])
        except urllib.error.HTTPError as exc:
            raise RuntimeError(f"GitHub API 返回 {exc.code}: {exc.reason}") from exc
        if not batch:
            break
        runs.extend(batch)
        if len(batch) < 100:
            break
        page += 1
    return runs


def _estimate_minutes(run: dict) -> int:
    """run 级估算（计费上界）。"""
    try:
        a = dt.datetime.fromisoformat(run["created_at"].replace("Z", "+00:00"))
        b = dt.datetime.fromisoformat(run["updated_at"].replace("Z", "+00:00"))
    except Exception:
        return 0
    return max(1, round((b - a).total_seconds() / 60))


def _exact_minutes(run_id: int) -> int:
    """job 级精确计费：每个 job 向上取整到整分钟。

    **未分配 runner 的 job 不计费** —— 用 `runner_id` 是否为空判定。
    2026-12-25 实测确认：

      * job 级 `if` 判否被跳过 → runner_id=None，started_at == completed_at
        （同一秒）→ 官方文档明确这种 job 在分配 runner 前就被跳过，
        **不消耗 runner minutes**；
      * 被配额门拦停（steps=0，7 秒即失败）→ runner_id=0、runner_name 为空
        → 同样**没有真正分配 runner**，不计费；
      * 排队中被取消 → runner_id=0 → 同样不计费。

    历史教训：此前只用「有 started_at 且有 completed_at」判定，把上述两类
    都算成了 1 分钟/次，导致 12 月账目**高估约 485 分钟**（2,403 → 1,918），
    并据此做出了「停摆期也在烧额度、空跑白烧 317 分钟」的双重误判。
    """
    try:
        jobs = _get(f"{API}/repos/{REPO}/actions/runs/{run_id}/jobs").get("jobs", [])
    except Exception:
        return 0
    total = 0
    for job in jobs:
        started, completed = job.get("started_at"), job.get("completed_at")
        if not started or not completed:
            continue
        if not job.get("runner_id"):
            continue  # 未分配 runner → 不计费（2026-12-25 实测口径）
        try:
            a = dt.datetime.fromisoformat(started.replace("Z", "+00:00"))
            b = dt.datetime.fromisoformat(completed.replace("Z", "+00:00"))
        except Exception:
            continue
        total += max(1, round((b - a).total_seconds() / 60))
    return total


def _actor_of(run: dict) -> str:
    """取触发者。定时任务单列，不记到个人头上。"""
    if run.get("event") == "schedule":
        return "（定时任务·无人值守）"
    actor = (run.get("triggering_actor") or run.get("actor") or {}).get("login")
    return actor or "（未知）"


def build_report(month: str | None, exact: bool) -> str:
    start, end = _month_bounds(month)
    runs = _fetch_runs(start, end)
    if not runs:
        return f"{start[:7]}：本月无 run 记录。"

    if exact:
        with ThreadPoolExecutor(max_workers=MAX_WORKERS) as pool:
            minutes = list(pool.map(lambda r: _exact_minutes(r["id"]), runs))
        mode = "精确（job 级向上取整，与官方计费口径一致）"
    else:
        minutes = [_estimate_minutes(r) for r in runs]
        mode = "估算（run 级上界，约 10 次 API 调用；--exact 可取精确值）"

    by_wf: dict[str, int] = defaultdict(int)
    by_actor: dict[str, int] = defaultdict(int)
    by_actor_wf: dict[str, dict[str, int]] = defaultdict(lambda: defaultdict(int))
    runs_by_actor: dict[str, int] = defaultdict(int)
    total = 0

    for run, mins in zip(runs, minutes):
        name = (run.get("name") or "unknown")[:40]
        actor = _actor_of(run)
        total += mins
        by_wf[name] += mins
        by_actor[actor] += mins
        by_actor_wf[actor][name] += mins
        runs_by_actor[actor] += 1

    lines: list[str] = []
    label = start[:7]
    lines.append(f"# Actions 用量分账 · {label}")
    lines.append("")
    lines.append(f"- 仓库：`{REPO}`（私有）· 统计口径：{mode}")
    lines.append(
        "- **计费归属：仓库属主**。无论谁触发，分钟数都记在属主账户的同一份额度上。"
    )
    lines.append(f"- run 总数：**{len(runs)}** · 计费分钟合计：**{total}**")
    lines.append("")

    lines.append("## 按触发者")
    lines.append("")
    lines.append("| 触发者 | run 数 | 分钟 | 占比 |")
    lines.append("|---|---:|---:|---:|")
    for actor, mins in sorted(by_actor.items(), key=lambda kv: -kv[1]):
        share = f"{mins * 100 // total}%" if total else "-"
        lines.append(f"| {actor} | {runs_by_actor[actor]} | {mins} | {share} |")
    lines.append("")

    lines.append("## 按 workflow")
    lines.append("")
    lines.append("| workflow | 分钟 |")
    lines.append("|---|---:|")
    for name, mins in sorted(by_wf.items(), key=lambda kv: -kv[1]):
        lines.append(f"| {name} | {mins} |")
    lines.append("")

    lines.append("## 明细：谁点了哪条链路")
    lines.append("")
    for actor in sorted(by_actor, key=lambda a: -by_actor[a]):
        lines.append(f"### {actor} · {by_actor[actor]} 分钟 / {runs_by_actor[actor]} runs")
        lines.append("")
        for name, mins in sorted(by_actor_wf[actor].items(), key=lambda kv: -kv[1])[:12]:
            lines.append(f"- {name}: {mins} 分钟")
        lines.append("")

    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--month", help="统计月份 YYYY-MM，默认当前自然月")
    parser.add_argument(
        "--exact",
        action="store_true",
        help="逐 run 拉 jobs 精算（数百次 API 调用，精确但慢）",
    )
    parser.add_argument(
        "--output",
        help="写入文件路径；默认打印到 stdout",
    )
    args = parser.parse_args()

    if not TOKEN:
        print("::error::未提供 GITHUB_TOKEN，无法统计用量")
        return 1

    try:
        report = build_report(args.month, args.exact)
    except Exception as exc:
        print(f"::error::统计失败：{exc}")
        return 1

    if args.output:
        with open(args.output, "w", encoding="utf-8") as fh:
            fh.write(report)
        print(f"已写入 {args.output}")
    else:
        print(report)

    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        try:
            with open(summary, "a", encoding="utf-8") as fh:
                fh.write(report)
                fh.write("\n")
        except Exception:
            pass
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
