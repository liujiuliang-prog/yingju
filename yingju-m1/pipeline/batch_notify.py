#!/usr/bin/env python3
"""batch_notify.py — GLM 补标批次完成/失败即时回帖 Issue #3。

由 glm_tagging.yml 调用：
    python3 batch_notify.py --post --status success   # 批次成功，发完成简报
    python3 batch_notify.py --post --status failure   # 任一步失败（含硬校验熔断），发告警

红线: 只发送 Issue 评论；不 dispatch、不改产物、不入库、不碰生产库/KV。
用法:
    python3 batch_notify.py --dry-run --status success   # 本地验证，不发送
环境变量: GITHUB_TOKEN(必需), BATCH, OFFSET, LIMIT_N, MODEL, RUN_ID, RUN_URL,
          FAILED_STEP(失败步骤名，可选), ISSUE_NUMBER(默认3)
"""
import os
import sys
import json
import urllib.request
import urllib.error

REPO = os.environ.get("GITHUB_REPO", "liujiuliang-prog/yingju")
ISSUE = os.environ.get("ISSUE_NUMBER", "3")
API = "https://api.github.com"
MARKER_SUCCESS = "[补标批次完成]"
MARKER_FAIL = "[补标熔断告警]"


def api(method, path, token, data=None):
    url = f"{API}{path}"
    headers = {
        "Authorization": f"token {token}",
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    body = None
    if data is not None:
        body = json.dumps(data).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=body, method=method, headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def main():
    dry = "--dry-run" in sys.argv
    status = "failure" if "--status" in sys.argv and sys.argv[sys.argv.index("--status") + 1] == "failure" else "success"
    token = os.environ.get("GITHUB_TOKEN", "")
    if not token:
        print("ERROR: GITHUB_TOKEN 未设置")
        sys.exit(2)

    batch = os.environ.get("BATCH", "") or f"o{os.environ.get('OFFSET','0')}"
    limit_n = os.environ.get("LIMIT_N", "?")
    model = os.environ.get("MODEL", "?")
    run_id = os.environ.get("RUN_ID", "?")
    run_url = os.environ.get("RUN_URL", "")
    failed_step = os.environ.get("FAILED_STEP", "")

    # failure 时从 run 的 jobs 里定位失败步骤名，便于 leader 一眼看到断在哪
    if status == "failure" and not failed_step and run_id != "?":
        try:
            jobs = api("GET", f"/repos/{REPO}/actions/runs/{run_id}/jobs", token)
            for job in jobs.get("jobs", []):
                for step in job.get("steps", []):
                    if step.get("conclusion") == "failure":
                        failed_step = step.get("name", "")
                        break
                if failed_step:
                    break
        except Exception as e:
            print("WARN: 定位失败步骤失败（不影响告警发送）:", e)

    if status == "success":
        body = (
            f"{MARKER_SUCCESS} {batch}（{limit_n} 部）\n\n"
            f"- 硬校验通过，产物已提交，自动接力触发下一批。\n"
            f"- 模型：{model}\n"
            f"- Run：{run_url or run_id}\n\n"
            f"> 本条由 CI 自动发出，仅通报进度；产物请 liu 独立审阅后再定入库。"
        )
    else:
        body = (
            f"{MARKER_FAIL} {batch} @oniichanjl\n\n"
            f"补标批次在校验/提交阶段失败，链路已熔断、未接力。\n\n"
            f"- 失败步骤：{failed_step or '（见 run 日志）'}\n"
            f"- 模型：{model}\n"
            f"- Run：{run_url or run_id}\n\n"
            f"请按当前熔断流程核口径（若为枚举外值，先定数据修正或词表归并），"
            f"修好后重跑本批，接力会从下一批续上。\n"
            f"> 本条由 CI 自动发出（失败即时告警，非事后巡检）；不改产物、不入库。"
        )

    summary = os.environ.get("GITHUB_STEP_SUMMARY", "")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(body + "\n")

    if dry:
        print(f"===== DRY-RUN status={status}，以下拟发评论未发送 =====")
        print(body)
        return

    res = api("POST", f"/repos/{REPO}/issues/{ISSUE}/comments", token, {"body": body})
    print(f"结果评论已发布 ID: {res.get('id')} status={status}")


if __name__ == "__main__":
    main()
