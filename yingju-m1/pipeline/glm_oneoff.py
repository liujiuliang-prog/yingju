#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""一次性 GLM 打标：对指定的增量影片（内联信息）打 8 维软标签，纯 GET/POST 到 GLM，
只读 ai_tagging.py 的 PROMPT，不碰 mirror.db / 生产库。token 从 env LLM_API_KEY（CI secret）读。
输出：JSON 打到 stdout 并写 $GITHUB_STEP_SUMMARY。
"""
import os, re, json, sys, requests

HERE = os.path.dirname(os.path.abspath(__file__))
# 影片清单：优先读环境变量 MOVIES_JSON，否则用内置复仇者联盟5
MOVIES = json.loads(os.environ.get("MOVIES_JSON", "[]")) or [
    {"id": 1003596, "title": "复仇者联盟5 (Avengers: Doomsday)",
     "genres": "科幻/动作/冒险",
     "overview": "Beloved heroes from three distinct universes are set on a deadly collision course and face an existential threat unlike anything they've ever encountered."}
]

def load_prompt():
    # workflow 里 ai_tagging.py 位于 yingju-m1/pipeline/
    paths = [os.path.join(HERE, "ai_tagging.py"),
             "yingju-m1/pipeline/ai_tagging.py",
             os.path.join(os.environ.get("GITHUB_WORKSPACE", "."), "yingju-m1/pipeline/ai_tagging.py")]
    for p in paths:
        if os.path.isfile(p):
            src = open(p, encoding="utf-8").read()
            m = re.search(r'PROMPT\s*=\s*"""(.*?)"""', src, re.S)
            if m:
                return m.group(1)
    raise RuntimeError("未能从 ai_tagging.py 提取 PROMPT")

def main():
    key = os.environ.get("LLM_API_KEY", "")
    if not key:
        sys.exit("LLM_API_KEY 未注入")
    base = os.environ.get("LLM_BASE_URL", "https://open.bigmodel.cn/api/paas/v4")
    model = os.environ.get("LLM_MODEL", "glm-4-flash-250414")
    sp = load_prompt()
    mt = "\n".join(f"#{m['id']} 《{m['title']}》[题材:{m.get('genres','')}] {m.get('overview','')}" for m in MOVIES)
    r = requests.post(base.rstrip("/") + "/chat/completions",
        headers={"Authorization": "Bearer " + key},
        json={"model": model,
              "messages": [{"role": "system", "content": sp}, {"role": "user", "content": mt}],
              "temperature": 0.1, "max_tokens": 1600}, timeout=120)
    if r.status_code != 200:
        raise RuntimeError(f"HTTP {r.status_code}: {r.text[:300]}")
    text = r.json()["choices"][0]["message"]["content"].strip()
    seg = text[text.index("["):text.rindex("]")+1] if ("[" in text and "]" in text) else text
    out = json.loads(seg)
    result = {"model": model, "movies_in": MOVIES, "glm_tags": out, "raw": text}
    print(json.dumps(result, ensure_ascii=False, indent=2))
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write("## GLM 一次性打标结果\n\n```json\n")
            f.write(json.dumps(result, ensure_ascii=False, indent=2))
            f.write("\n```\n")
    # 同时落文件供 artifact
    with open("glm_oneoff_result.json", "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)

if __name__ == "__main__":
    main()
