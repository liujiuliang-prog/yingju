#!/usr/bin/env python3
"""流水线终局自动上报（GitHub Actions 定时调用，不依赖会话守护）。

扫描 review 目录全部批次产物 -> 逐批硬校验 -> 判定结论类型：
  - 终局（b01~b39 全落地且 100% 通过）或 拦截（任一批失败）→ 发 Issue 结论；
  - 进度（还有批次未落地）→ 静默返回，不刷屏。
幂等：以 per-type marker 检查已有评论，同类结论只发一次；
      若先拦截后修复为终局，终局 marker 不同，会正常补发终局结论。
只读产物、不改任何文件；仅通过 GitHub API 在 Issue 发一条结论评论。
"""
import os
import json
import urllib.request
from finalize_pipeline_report import scan_batches, validate_one, TOTAL_BATCHES

REPO = "liujiuliang-prog/yingju"
ISSUE = 3
API = "https://api.github.com"


def api(method, path, token, data=None):
    url = f"{API}{path}"
    headers = {
        "Authorization": f"token {token}",
        "Accept": "application/vnd.github+json",
    }
    body = None
    if data is not None:
        body = json.dumps(data).encode()
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=body, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.status, json.loads(r.read().decode())


def main():
    token = os.environ.get("GITHUB_TOKEN", "")
    if not token:
        print("无 GITHUB_TOKEN，跳过上报")
        return 0

    batches = scan_batches()
    lines = []
    fail = 0
    for no, p in batches.items():
        ok, summary = validate_one(p)
        lines.append(f"{'✅' if ok else '❌'} b{no:02d}: {summary}")
        if not ok:
            fail += 1

    present = set(batches)
    expected = set(range(1, TOTAL_BATCHES + 1))
    missing = sorted(expected - present)

    if fail > 0:
        ctype, title = "拦截", "🔴 流水线熔断结论：拦截"
    elif missing:
        print(f"进度 {len(present)}/{TOTAL_BATCHES} 批，非终局，跳过上报")
        return 0
    else:
        ctype, title = "终局", "🟢 流水线终局熔断结论：全部通过"

    marker = f"[流水线报告:{ctype}]"
    _, comments = api("GET", f"/repos/{REPO}/issues/{ISSUE}/comments?per_page=100", token)
    if any(marker in c.get("body", "") for c in comments):
        print(f"已上报过 {marker}，跳过（幂等）")
        return 0

    body = f"{marker} [Dev Leader: liu]\n\n{title}\n\n"
    body += f"扫描批次产物 {len(present)}/{TOTAL_BATCHES}，硬校验失败 {fail} 批。\n\n"
    body += "逐批复核：\n" + "\n".join(lines) + "\n\n"
    if ctype == "终局":
        body += "全批次产物落地且 100% 硬校验通过，可进入全量入库决策。\n"
    else:
        body += "暂停后续派发、保留现场，待 liu 定位处置（不入库、不 merge main）。\n"
    body += "—— 本结论由 CI 定时巡检自动生成，不依赖会话守护。\n"

    st, resp = api("POST", f"/repos/{REPO}/issues/{ISSUE}/comments", token, {"body": body})
    print(f"上报成功 status={st} comment_id={resp.get('id')}")
    return 0


if __name__ == "__main__":
    main()
