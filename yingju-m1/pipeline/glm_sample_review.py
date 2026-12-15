#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
GLM 补标 · 200 部样本审阅（只读，不写生产库）
================================================
目的：散人先用小样本验证 GLM 补标质量，人工审阅通过后再决定是否全量。
安全：全程只读 mirror.db / raw/*.json，绝不 INSERT/UPDATE；输出仅落到 data/review/ 下的 CSV。

key 来源（不落盘、不进仓库）：
  1) 环境变量 LLM_API_KEY（推荐：export 后运行）
  2) 同目录 config.env（已被 .gitignore 忽略，勿提交）
用法：
  export LLM_API_KEY='你的key'
  python3 glm_sample_review.py --limit 200
  python3 glm_sample_review.py --limit 200 --model glm-4-flash --out data/review/glm_sample_200.csv
"""
import os, sys, json, csv, time, argparse

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
DATA = os.path.join(M1, "data")


def load_conf():
    cfg = {"LLM_BASE_URL": "https://open.bigmodel.cn/api/paas/v4",
           "LLM_MODEL": "glm-4-flash"}
    path = os.environ.get("YINGJU_LLM_CONF") or os.path.join(HERE, "config.env")
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line and not line.startswith("#") and "=" in line:
                    k, v = line.split("=", 1)
                    cfg[k.strip()] = v.strip()
    # 环境变量优先级最高，key 只从环境或忽略文件读取
    for k in ("LLM_BASE_URL", "LLM_MODEL", "LLM_API_KEY"):
        if os.environ.get(k):
            cfg[k] = os.environ[k]
    key = cfg.get("LLM_API_KEY", "")
    if not key or key.startswith("<"):
        sys.exit("未配置 LLM_API_KEY：请 export LLM_API_KEY='...' 或在 config.env 填写（勿提交）")
    return cfg


def find_gaps(conn, limit):
    """只读：找题材子类或体验层任一缺失的影片（有简介优先）。"""
    rows = []
    # 与 ai_tagging.py 全量口径一致：题材子类或体验层 7 维任一缺失即为缺口。
    sql = ("SELECT m.tmdb_id, m.overview, m.title FROM movie m "
           "WHERE (NOT EXISTS (SELECT 1 FROM tag t WHERE t.movie_id=m.tmdb_id AND t.dimension='题材子类') "
           "OR NOT EXISTS (SELECT 1 FROM tag t WHERE t.movie_id=m.tmdb_id "
           "AND t.dimension IN ('节奏','基调','情绪反应','场面','叙事','深度','尺度'))) "
           "ORDER BY (m.overview IS NOT NULL AND m.overview<>'') DESC LIMIT ?")
    for tid, ov, title in conn.execute(sql, (limit,)):
        rows.append({"id": tid, "title": title or "", "overview": (ov or "")[:400]})
    return rows


def existing_tags(conn, tid):
    """只读：取该片现有 rule/hy4 标签，用于冲突比对。"""
    out = {}
    for dim, code, src in conn.execute(
            "SELECT dimension, code, source FROM tag WHERE movie_id=?", (tid,)):
        out.setdefault(dim, []).append(code)
    return out


def prompt():
    # 直接复用 ai_tagging.py 里已修复的 PROMPT，保证与全量脚本一致
    import re
    src = open(os.path.join(HERE, "ai_tagging.py"), encoding="utf-8").read()
    m = re.search(r'PROMPT\s*=\s*"""(.*?)"""', src, re.S)
    return m.group(1)


def call_glm(cfg, sys_prompt, movies):
    import requests
    mt = "\n".join(
        f"#{m['id']} 《{m['title']}》 {m['overview']}" for m in movies)
    r = requests.post(
        cfg["LLM_BASE_URL"].rstrip("/") + "/chat/completions",
        headers={"Authorization": "Bearer " + cfg["LLM_API_KEY"]},
        json={"model": cfg["LLM_MODEL"],
              "messages": [{"role": "system", "content": sys_prompt},
                           {"role": "user", "content": mt}],
              "temperature": 0.1, "max_tokens": 1600},
        timeout=120)
    if r.status_code != 200:
        raise RuntimeError(f"HTTP {r.status_code}: {r.text[:200]}")
    text = r.json()["choices"][0]["message"]["content"].strip()
    text = text[text.index("["):text.rindex("]") + 1]
    return json.loads(text)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--limit", type=int, default=200)
    ap.add_argument("--model", default=None)
    ap.add_argument("--out", default=None)
    args = ap.parse_args()

    import sqlite3
    cfg = load_conf()
    if args.model:
        cfg["LLM_MODEL"] = args.model
    out_path = args.out or os.path.join(DATA, "review", f"glm_sample_{args.limit}.csv")
    os.makedirs(os.path.dirname(out_path), exist_ok=True)

    db_path = os.path.join(DATA, "mirror.db")
    conn = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)  # 只读打开
    movies = find_gaps(conn, args.limit)
    print(f"待验证缺口（只读）：{len(movies)} 部；模型：{cfg['LLM_MODEL']}")
    sp = prompt()
    results, errors = [], 0
    B = 20
    batches = [movies[i:i + B] for i in range(0, len(movies), B)]
    for i, batch in enumerate(batches, 1):
        try:
            out = call_glm(cfg, sp, batch)
        except Exception as e:
            errors += 1
            print(f"  批次 {i}/{len(batches)} 失败：{str(e)[:100]}")
            continue
        for item in out:
            tid = item.get("id")
            if tid is None:
                continue
            old = existing_tags(conn, tid)
            conflicts = []
            for dim, val in item.items():
                if dim == "id" or val is None:
                    continue
                vals = val if isinstance(val, list) else [val]
                old_set = set(old.get(dim, []))
                for v in vals:
                    if v in old_set:
                        conflicts.append(f"{dim}={v}(一致)")
            results.append({
                "tmdb_id": tid,
                "标题": batch[[m["id"] for m in batch].index(tid)]["title"] if tid in [m["id"] for m in batch] else "",
                "glm_tags": json.dumps({k: v for k, v in item.items() if k != "id"}, ensure_ascii=False),
                "existing_rule_tags": json.dumps(old, ensure_ascii=False),
                "conflict": "；".join(conflicts) if conflicts else "无",
            })
        print(f"  批次 {i}/{len(batches)} 完成", flush=True)
        time.sleep(0.5)  # 轻度限速，避免触发免费额度 QPS
    conn.close()

    fields = ["tmdb_id", "标题", "glm_tags", "existing_rule_tags", "conflict"]
    with open(out_path, "w", newline="", encoding="utf-8-sig") as f:
        w = csv.DictWriter(f, fieldnames=fields)
        w.writeheader()
        w.writerows(results)
    print(f"\n完成：成功 {len(results)} 部 / 失败批次 {errors}；审阅表：{out_path}")
    print("融合方案（供审阅）：rule 与 ai 一致→保留 rule；不一致→取高置信；双低置信→入人工队列。")


if __name__ == "__main__":
    main()
