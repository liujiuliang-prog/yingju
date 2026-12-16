#!/usr/bin/env python3
"""issue_check.py — /check 延迟复核。

由 .github/workflows/pipeline-issue-check.yml 在 sleep 600 之后调用：
读取 Issue #3 的完整评论内容，输出一份「复核结果」并作为评论发回该 Issue，
同时写入 $GITHUB_STEP_SUMMARY 便于在 Actions 页面直接查看。

用法:
    python3 issue_check.py --dry-run   # 只打印拟发正文，不发送（本地验证用）
    python3 issue_check.py --post      # 读取并发送评论（workflow 用）

环境变量:
    GITHUB_TOKEN         仓库 token（必需）
    CHECK_TRIGGER_ID     触发本次检查的 /check 评论 id（可选，用于定位时间线）
    CHECK_TRIGGER_USER   触发者 login（可选，用于 @）
    ISSUE_NUMBER         Issue 编号，默认 3

红线: 只读取 Issue / 发送一条结果评论；不改产物、不派发 batch、不入库、不碰生产库。
"""
import os
import sys
import json
import urllib.request
import urllib.error

REPO = os.environ.get("GITHUB_REPO", "liujiuliang-prog/yingju")
ISSUE = os.environ.get("ISSUE_NUMBER", "3")
API = "https://api.github.com"
MARKER = "[check复核]"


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
    token = os.environ.get("GITHUB_TOKEN", "")
    if not token:
        print("ERROR: GITHUB_TOKEN 未设置")
        sys.exit(2)

    trigger_id = os.environ.get("CHECK_TRIGGER_ID", "")
    trigger_user = os.environ.get("CHECK_TRIGGER_USER", "")

    comments = api("GET", f"/repos/{REPO}/issues/{ISSUE}/comments?per_page=100", token)
    if isinstance(comments, dict) and "message" in comments:
        print("ERROR: 读取评论失败:", comments.get("message"))
        sys.exit(3)
    comments.sort(key=lambda c: c["id"])
    if not comments:
        print("ERROR: Issue 无评论")
        sys.exit(4)

    latest = comments[-1]
    total = len(comments)

    # 定位触发评论，统计其之后的新评论
    trig = next((c for c in comments if str(c["id"]) == str(trigger_id)), None)
    after = []
    if trig:
        after = [c for c in comments if c["id"] > trig["id"]]

    lines = []
    lines.append(f"{MARKER} 延迟复核结果（/check 触发后 10 分钟自动读取 Issue #{ISSUE}）")
    lines.append("")
    lines.append(f"- 评论总数：**{total}**")
    lines.append(f"- 最新评论：ID `{latest['id']}` / {latest['user']['login']} / {latest['created_at']}")
    if trig:
        lines.append(f"- 触发评论：ID `{trig['id']}` / {trig['user']['login']} / {trig['created_at']}")
        lines.append(f"- 触发后新增评论数：**{len(after)}**")
        if after:
            for c in after[-5:]:
                snippet = (c.get("body") or "").replace("\n", " ")[:160]
                lines.append(f"  - {c['created_at']} {c['user']['login']}: {snippet}")
        else:
            lines.append("- 触发后无新增评论。")
    else:
        lines.append("- （未定位到触发评论，可能为手动执行。）")

    lines.append("")
    lines.append("> 本条由 CI 自动发出，仅做 Issue 内容复核；不改产物、不派发 batch、不入库。")
    body = "\n".join(lines)

    summary = os.environ.get("GITHUB_STEP_SUMMARY", "")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(body + "\n")

    if dry:
        print("===== DRY-RUN：以下为拟发评论，未发送 =====")
        print(body)
        return

    res = api("POST", f"/repos/{REPO}/issues/{ISSUE}/comments", token, {"body": body})
    print("结果评论已发布 ID:", res.get("id"))
    if trigger_user:
        print("触发者:", trigger_user)


if __name__ == "__main__":
    main()
