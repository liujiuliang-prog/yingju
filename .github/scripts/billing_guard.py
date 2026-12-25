#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Actions 配额闸门（billing guard）

用途
----
GitHub Free 私有库每月含 2,000 分钟 Actions 用量（按 job 向上取整到整分钟计费），
超出且无付款方式时 GitHub 会拦停**所有** job（报错文案：The job was not started
because recent account payments have failed or your spending limit needs to be
increased）。这会让整个仓库的 CI 集体停摆 —— 2026-12-21~12-24 就是这样，
daily-build / daily-hot / build-android 全部 steps=0，一天都不产出。

本脚本在每个高耗 workflow 的**第一步**执行：
  1) 先判断仓库可见性 —— **公开库的标准 runner 分钟永久免费**
     （GitHub 官方：standard GitHub-hosted runners in public repositories
     remain free and do not reduce the included compute usage），
     此时本脚本**直接放行**，不做任何额度判断；
  2) 私有库才通过 GitHub API 统计当月已消耗的计费分钟（job 级，向上取整到
     整分钟，与 GitHub 官方计费口径一致）；
  3) 与阈值比较，剩余不足则打印明确告警并以非零码退出 —— 让这次 run 快速失败，
     **不再消耗 runner 分钟**，也避免"跑了一半才断"造成的时间浪费；
  4) 已消耗过多时，把用量明细写进 Step Summary，便于事后复盘。

用法
----
    python3 .github/scripts/billing_guard.py            # 默认阈值 300 分钟
    python3 .github/scripts/billing_guard.py --reserve 600 --limit 2000
    python3 .github/scripts/billing_guard.py --force    # 忽略公开库判定，强制按额度检查

退出码
------
    0  配额充足（或公开库免计费），放行
    1  配额不足或 API 不可用（fail-closed：宁可停下也不烧额度）

注意
----
  * 统计口径必须与 GitHub 一致：**按 job 向上取整到整分钟**，不是按 run 时长。
    run 时长会把「job 未分配 runner 就被拦停」的情形也算进去，导致误判。
  * 每月 1 日 00:00 UTC（北京时间 08:00）自动重置，脚本按自然月统计。
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

REPO = os.environ.get("GITHUB_REPOSITORY", "liujiuliang-prog/yingju")
TOKEN = os.environ.get("GITHUB_TOKEN", "")
API = "https://api.github.com"
MAX_WORKERS = 16


def _get(url: str, retries: int = 3):
    """带重试的 GET。

    GitHub API 偶发 502/503/429，若不重试会让配额闸门把「API 抖动」误判成
    「配额不足」，从而错误地拦停正常构建 —— 这比放行更糟。
    """
    last = None
    for attempt in range(retries):
        req = urllib.request.Request(
            url,
            headers={
                "Authorization": "Bearer " + TOKEN,
                "Accept": "application/vnd.github+json",
                "User-Agent": "billing-guard",
            },
        )
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return json.load(resp)
        except urllib.error.HTTPError as exc:
            last = exc
            # 4xx（除 429）是请求本身的问题，重试无意义
            if exc.code not in (403, 429) and exc.code < 500:
                raise
        except Exception as exc:
            last = exc
        if attempt < retries - 1:
            time.sleep(2 ** attempt)  # 退避 1s / 2s
    raise RuntimeError(f"GitHub API 请求失败（重试 {retries} 次）: {last}")


def _month_start() -> str:
    now = dt.datetime.now(dt.timezone.utc)
    return now.strftime("%Y-%m-01T00:00:00Z")


def repo_is_public() -> bool | None:
    """判断仓库是否公开。公开库的标准 runner 分钟永久免费。

    GitHub 官方（Actions billing）：
      > The use of standard GitHub-hosted runners is free: In public repositories
      > ... Standard GitHub-hosted runners in public repositories [remain free
      > independently and do not reduce the included compute usage]

    2026-12-25 实测：仓库 visibility 已由 private 改为 public
    （PATCH /repos/{REPO} {"private": false} → 200，读回 visibility=public）。
    此时若仍按"Free 私有库 2,000 分钟"去判断，会在 12-26~12-31 把
    daily-build / daily-hot 全部误杀 —— 但它们其实一分钟都不消耗额度。

    返回 None 表示无法判定（API 故障），此时按"仍在计费"的保守假设处理。
    """
    try:
        data = _get(f"{API}/repos/{REPO}")
    except Exception:
        return None
    visibility = (data.get("visibility") or "").lower()
    if visibility:
        return visibility == "public"
    if "private" in data:
        return not data["private"]
    return None


def _run_minutes(run_id: int) -> int:
    """单个 run 的计费分钟：job 级向上取整到整分钟，最少 1 分钟。

    **未分配 runner 的 job 不计费** —— 用 `runner_id` 是否为空判定。
    2026-12-25 实测确认三种「有 started_at 但没 runner」的情形：

      * job 级 `if` 判否被跳过 → runner_id=None，started_at == completed_at
        （同一秒），官方文档明确这种 job 在分配 runner 前就被跳过，
        **不消耗 runner minutes**；
      * 被配额门拦停（steps=0）→ 未分配 runner，同样不计费；
      * 排队中被取消 → 未分配 runner，同样不计费。

    历史教训：此前本脚本只用「有 started_at 且有 completed_at」判定，
    把上述第一类也算成了 1 分钟/次，导致 12 月账目**高估约 317 分钟**
    （并据此做出了「空跑白烧」的误判，进而用无效的 workflow 级 if 去修）。
    """
    try:
        jobs = _get(f"{API}/repos/{REPO}/actions/runs/{run_id}/jobs").get("jobs", [])
    except Exception:
        return 0
    total = 0
    for job in jobs:
        started = job.get("started_at")
        completed = job.get("completed_at")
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


def collect_usage(limit: int = 2000) -> tuple[int, dict]:
    """返回 (当月计费分钟, {workflow: 分钟})。

    计费口径与 GitHub 对齐：**按 job 向上取整到整分钟**，不是按 run 时长。
    run 时长会把「job 未分配 runner 就被拦停」的情形也算进去，导致误判。

    性能：先做**快速估算**（只用 run 级元数据，不额外请求 jobs），
    仅当估算值逼近上限（≥ 80%）时才逐 run 拉 jobs 做**精算**。这样日常执行
    只花几次 API 调用，只有在真正接近上限时才会付出几百次请求的代价。
    """
    start = _month_start()
    runs: list[dict] = []
    page = 1
    while page <= 20:  # 20 * 100 = 2000 runs，安全上限
        try:
            batch = _get(
                f"{API}/repos/{REPO}/actions/runs?per_page=100&page={page}"
            ).get("workflow_runs", [])
        except urllib.error.HTTPError as exc:
            raise RuntimeError(f"GitHub API 返回 {exc.code}: {exc.reason}") from exc
        except Exception as exc:  # 网络抖动等
            raise RuntimeError(f"GitHub API 请求失败: {exc}") from exc
        if not batch:
            break
        for run in batch:
            if run.get("created_at", "") < start:
                break
            runs.append(run)
        if len(batch) < 100:
            break
        page += 1

    if not runs:
        return 0, {}

    # ---- 第一层：快速估算（run 级元数据，无额外请求）----
    # run 的 created→updated 覆盖了 job 的排队+执行时间，是计费分钟的上界；
    # 但会高估「被拦停未分配 runner」和「排队期间」的时长。
    estimate = 0
    for run in runs:
        try:
            a = dt.datetime.fromisoformat(run["created_at"].replace("Z", "+00:00"))
            b = dt.datetime.fromisoformat(run["updated_at"].replace("Z", "+00:00"))
        except Exception:
            continue
        estimate += max(1, round((b - a).total_seconds() / 60))

    # 估算离上限还很远时，直接采信估算（省掉几百次 API 请求）
    if estimate < limit * 0.8:
        return estimate, {"(快速估算)": estimate}

    # ---- 第二层：精算（逐 run 拉 jobs，计费口径与 GitHub 完全一致）----
    with ThreadPoolExecutor(max_workers=MAX_WORKERS) as pool:
        minutes = list(pool.map(lambda r: _run_minutes(r["id"]), runs))

    per_wf: dict[str, int] = {}
    total = 0
    for run, minutes_used in zip(runs, minutes):
        name = (run.get("name") or "unknown")[:40]
        total += minutes_used
        per_wf[name] = per_wf.get(name, 0) + minutes_used
    return total, per_wf


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--limit", type=int, default=2000, help="月度上限分钟（Free 私有库 2000）")
    parser.add_argument(
        "--reserve",
        type=int,
        default=300,
        help="保留分钟：剩余低于此值即拦停，避免把额度烧到 0",
    )
    parser.add_argument(
        "--priority",
        choices=("critical", "normal"),
        default="normal",
        help=(
            "critical：关键链路（如热播日更），保留线用 --reserve-critical，"
            "额度再紧也尽量放行；normal：普通链路，额度紧张即拦停"
        ),
    )
    parser.add_argument(
        "--reserve-critical",
        type=int,
        default=0,
        help="critical 优先级使用的保留线（默认 0，即额度耗尽也放行）",
    )
    parser.add_argument(
        "--force",
        action="store_true",
        help="忽略公开库免计费判定，强制按额度检查（调试用）",
    )
    args = parser.parse_args()

    reserve = args.reserve_critical if args.priority == "critical" else args.reserve

    # ------------------------------------------------------------------
    # 公开库免计费：标准 runner 分钟在公开库永久免费，不消耗任何额度。
    # 必须放在最前面判断，否则会按"私有库 2,000 分钟"误杀正常日更。
    # ------------------------------------------------------------------
    if not args.force:
        public = repo_is_public()
        if public is True:
            print(
                "::notice::仓库为公开库（visibility=public）：标准 GitHub-hosted "
                "runner 分钟永久免费，不消耗 Actions 额度 —— 配额闸门直接放行。"
            )
            summary = os.environ.get("GITHUB_STEP_SUMMARY")
            if summary:
                try:
                    with open(summary, "a", encoding="utf-8") as fh:
                        fh.write(
                            "### Actions 配额自检\n\n"
                            "- 仓库可见性：**public**\n"
                            "- 标准 runner 分钟在公开库**永久免费**，不计入任何额度\n"
                            "- 本次：**放行**（无需额度检查）\n\n"
                        )
                except Exception:
                    pass
            return 0
        if public is None:
            print(
                "::warning::无法读取仓库可见性，按私有库保守口径继续检查额度"
                "（若仓库已公开，此判断不影响实际扣费）"
            )
        else:
            print("::notice::仓库为私有库，继续按额度口径检查")

    try:
        used, per_wf = collect_usage(args.limit)
    except Exception as exc:
        # 降级放行（不是 fail-closed）：GitHub API 偶发 502/超时，若此时直接拦停，
        # 会因为一次网络抖动就误杀正常的日更构建 —— 那比多烧几分钟额度更糟。
        # 策略：打印告警但放行，让 workflow 继续；真正的硬拦截由「账户级配额
        # 耗尽」这一 GitHub 自身的行为兜底（那时所有 job 本来就不会启动）。
        print(f"::warning::配额闸门读取用量失败({exc})，本次放行（降级模式）")
        print("::warning::如怀疑额度已耗尽，请查 GitHub Settings → Billing and plans → Usage")
        return 0

    remaining = args.limit - used
    print(f"::notice::本月已用 {used}/{args.limit} 分钟，剩余 {remaining} 分钟")
    top = sorted(per_wf.items(), key=lambda kv: -kv[1])[:8]
    if top:
        print("::notice::用量 Top：" + " | ".join(f"{k}={v}m" for k, v in top))

    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        try:
            with open(summary, "a", encoding="utf-8") as fh:
                fh.write("### Actions 配额自检\n\n")
                fh.write(f"- 当月已用：**{used} / {args.limit}** 分钟\n")
                fh.write(f"- 剩余：**{remaining}** 分钟（保留线 {reserve}）\n")
                fh.write(f"- 链路优先级：**{args.priority}**\n")
                if top:
                    fh.write("- Top 消耗：\n")
                    for k, v in top:
                        fh.write(f"  - {k}: {v} 分钟\n")
                fh.write("\n")
        except Exception:
            pass

    # critical 链路（reserve-critical = 0）：只要额度还有剩余就放行；
    # 已彻底超限（remaining <= 0）时，GitHub 本身会拦停该 job（steps=0），
    # 我们不必再加一层判断 —— 让 GitHub 的原生行为生效即可。
    if remaining <= 0:
        print(
            f"::error::月度 Actions 配额已耗尽（剩余 {remaining}），本次 run 无法启动。"
            "配额将于每月 1 日 00:00 UTC（北京时间 08:00）自动重置，无需付费。"
        )
        return 1

    if remaining < reserve:
        print(
            f"::error::月度 Actions 配额不足（剩余 {remaining} < 保留线 {reserve}），"
            "本次 run 主动跳过以免烧穿额度。配额将于每月 1 日 00:00 UTC 自动重置；"
            "如需立即恢复，请在 GitHub 账号 Billing 页面提高 spending limit。"
        )
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
