#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""GLM 补标 · 内容审核失败片单片脱敏重试（只读，不写生产库）

背景：glm_sample_review.py 10 部混批时，任一简介含敏感词（性虐待/妓女/血腥/暗杀等）
触发智谱 contentFilter(error 1301, HTTP 400)，整批被拒，连累另外 9 部。
本脚本专救这些尾部失败片：
  1) 单片请求（1 次只发 1 部，杜绝连累）；
  2) 简介三级脱敏兜底：原文 -> 前60字 -> 仅片名（片名一般不含触发词，必过）；
  3) 复用与主脚本完全一致的 sanitize 白名单 + 校验口径；
  4) 产物落 data/review/glm_gap_retry_*.csv + raw，供独立复核。

key 来源（不落盘、不进仓库）：环境变量 LLM_API_KEY。用法：
  python3 glm_gap_retry.py --ids-file ../data/review/glm_gapA_failed_40.csv \
      --out ../data/review/glm_gapA_retry40.csv --raw ../data/review/glm_gapA_retry40_raw.jsonl
"""
import os, sys, json, csv, time, argparse

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
DATA = os.path.join(M1, "data")

# 与主脚本 sanitize 完全一致的合法枚举（保证校验口径统一）
BIG_CLASSES = set("喜剧 犯罪 动作 科幻 悬疑惊悚 恐怖 爱情 剧情 战争 历史 奇幻 动画 家庭 冒险 音乐歌舞 纪录片".split())
VALID_SUB = set("""黑色幽默 荒诞讽刺 闹剧恶搞 浪漫爱情喜剧 黑帮枭雄 推理破案 盗窃诈骗 警匪对决
功夫武侠 枪战火拼 追逐飙车 超英动作 硬核科幻 太空歌剧 赛博朋克 末日废土 时间旅行 本格推理 心理惊悚
密室困局 超自然灵异 血浆杀戮 心理恐怖 怪物僵尸 青春纯爱 都市爱情 悲恋虐心 爱情喜剧 现实主义 传记人物
家庭伦理 社会议题 战争史诗 战场写实 敌后谍战 历史正剧 古装传奇 历史人物 剑与魔法 神话志怪 现代奇幻
黑暗童话 日式剧场 欧美全家欢 国漫 艺术动画 亲子成长 合家欢 探险寻宝 生存冒险 音乐传记 歌舞爱情
纪实演出 自然地理 人文历史 社会纪实 人物传记""".split())
VALID_DIMS = {
    "节奏": set("快 张弛有度 慢热".split()),
    "基调": set("热血燃 温暖治愈 轻松幽默 冷峻严肃 黑暗压抑 悲情催泪".split()),
    "情绪反应": set("爽 紧张悬疑 恐惧惊悚 欢笑 感动 思考回味".split()),
    "场面": set("视效大片 动作武打 实景质感 室内戏剧 质朴小成本".split()),
    "叙事": set("线性流畅 多线群像 非线性烧脑 反转驱动 开放结局".split()),
    "深度": set("爆米花娱乐 均衡 作者表达".split()),
    "尺度": set("全龄安全 中等 成人向".split()),
}
SINGLE_DIMS = {"节奏", "深度", "尺度"}
CAPS = {"基调": 2, "情绪反应": 3, "场面": 2, "叙事": 2, "题材子类": 2}


def sanitize(tags):
    out = {}
    sub = tags.get("题材子类")
    if isinstance(sub, list):
        out["题材子类"] = [v for v in sub if v in VALID_SUB and v not in BIG_CLASSES][:CAPS["题材子类"]]
    else:
        out["题材子类"] = None
    for dim, legal in VALID_DIMS.items():
        v = tags.get(dim)
        if v is None:
            out[dim] = None
            continue
        vals = v if isinstance(v, list) else [v]
        clean = []
        for x in vals:
            if x in legal:
                clean.append(x)
            elif dim == "尺度" and isinstance(x, str):
                for l in legal:
                    if x.startswith(l):
                        clean.append(l)
                        break
        cap = 1 if dim in SINGLE_DIMS else CAPS.get(dim, len(clean))
        clean = clean[:cap]
        out[dim] = clean[0] if (dim in SINGLE_DIMS and clean) else (clean if not isinstance(v, str) else (clean[0] if clean else None))
    return out


def load_conf():
    cfg = {"LLM_BASE_URL": "https://open.bigmodel.cn/api/paas/v4",
           "LLM_MODEL": "glm-4-flash-250414"}
    path = os.environ.get("YINGJU_LLM_CONF") or os.path.join(HERE, "config.env")
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line and not line.startswith("#") and "=" in line:
                    k, v = line.split("=", 1)
                    cfg[k.strip()] = v.strip()
    for k in ("LLM_BASE_URL", "LLM_MODEL", "LLM_API_KEY"):
        if os.environ.get(k):
            cfg[k] = os.environ[k]
    key = cfg.get("LLM_API_KEY", "")
    if not key or key.startswith("<"):
        sys.exit("未配置 LLM_API_KEY")
    return cfg


def prompt():
    import re
    src = open(os.path.join(HERE, "ai_tagging.py"), encoding="utf-8").read()
    m = re.search(r'PROMPT\s*=\s*"""(.*?)"""', src, re.S)
    return m.group(1)


def load_ids(path):
    ids = []
    with open(path, encoding="utf-8-sig") as f:
        for row in csv.DictReader(f):
            v = (row.get("tmdb_id") or "").strip()
            if v:
                try:
                    ids.append(int(float(v)))
                except Exception:
                    pass
    return ids


def movie_info(conn, tid):
    r = conn.execute("SELECT tmdb_id, overview, title_cn AS title FROM movie WHERE tmdb_id=?", (tid,)).fetchone()
    if not r:
        return {"id": tid, "title": "", "overview": ""}
    return {"id": r[0], "title": r[2] or "", "overview": (r[1] or "")[:400]}


def call_one(cfg, sys_prompt, movie, overview):
    """单片请求，返回解析后的对象列表。"""
    import requests
    line = f"#{movie['id']} 《{movie['title']}》 {overview}"
    r = requests.post(
        cfg["LLM_BASE_URL"].rstrip("/") + "/chat/completions",
        headers={"Authorization": "Bearer " + cfg["LLM_API_KEY"]},
        json={"model": cfg["LLM_MODEL"],
              "messages": [{"role": "system", "content": sys_prompt},
                           {"role": "user", "content": line}],
              "temperature": 0.1, "max_tokens": 400},
        timeout=90)
    if r.status_code != 200:
        raise RuntimeError(f"HTTP {r.status_code}: {r.text[:160]}")
    text = r.json()["choices"][0]["message"]["content"].strip()
    seg = text[text.index("["):text.rindex("]") + 1] if ("[" in text and "]" in text) else text
    try:
        return json.loads(seg), text
    except Exception:
        objs = []
        depth = 0; start = None
        for i, ch in enumerate(seg):
            if ch == "{":
                if start is None:
                    start = i
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0 and start is not None:
                    try:
                        objs.append(json.loads(seg[start:i + 1]))
                    except Exception:
                        pass
                    start = None
        if objs:
            return objs, text
        raise RuntimeError("JSON 解析失败")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--ids-file", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--raw", required=True)
    ap.add_argument("--model", default=None)
    args = ap.parse_args()

    import sqlite3
    cfg = load_conf()
    if args.model:
        cfg["LLM_MODEL"] = args.model
    ids = load_ids(args.ids_file)
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    conn = sqlite3.connect(f"file:{os.path.join(DATA,'mirror.db')}?mode=ro", uri=True)
    sp = prompt()
    results, failed = [], []
    rawf = open(args.raw, "w", encoding="utf-8")

    for i, tid in enumerate(ids, 1):
        m = movie_info(conn, tid)
        ov = m["overview"]
        # 三级脱敏：原文 -> 前60字 -> 仅片名
        levels = [ov, ov[:60], ""]
        # 去重（简介不足60字时第2级与原文相同）
        levels = list(dict.fromkeys(levels))
        done, last_err, used_lvl = None, "", -1
        for lvl, use_ov in enumerate(levels):
            for attempt in range(2):
                try:
                    out, rawtext = call_one(cfg, sp, m, use_ov)
                    rawf.write(json.dumps({"id": tid, "level": lvl, "attempt": attempt,
                                           "overview_used": use_ov, "raw": rawtext},
                                          ensure_ascii=False) + "\n")
                    rawf.flush(); os.fsync(rawf.fileno())
                    # 取出 id 匹配项
                    for item in out:
                        try:
                            if int(item.get("id")) == tid:
                                done = item
                                break
                        except Exception:
                            pass
                    used_lvl = lvl
                    break
                except Exception as e:
                    last_err = str(e)[:100]
                    if "contentFilter" not in last_err and "400" not in last_err:
                        # 非审核类错误（超时/解析），重试一次即可
                        time.sleep(1)
            if done is not None:
                break
        if done is None:
            failed.append(tid)
            print(f"  [{i}/{len(ids)}] id={tid} 失败(三级均拒): {last_err}", flush=True)
            continue
        clean = sanitize(done)
        results.append({
            "tmdb_id": tid,
            "标题": m["title"],
            "glm_tags": json.dumps(clean, ensure_ascii=False),
            "raw_tags": json.dumps({k: v for k, v in done.items() if k != "id"}, ensure_ascii=False),
            "existing_rule_tags": "{}",
            "conflict": "无",
            "脱敏级": used_lvl,  # 0=原文 1=前60字 2=仅片名
        })
        print(f"  [{i}/{len(ids)}] id={tid} 成功(脱敏级{used_lvl})", flush=True)
        time.sleep(0.2)
    rawf.close(); conn.close()

    fields = ["tmdb_id", "标题", "glm_tags", "raw_tags", "existing_rule_tags", "conflict", "脱敏级"]
    with open(args.out, "w", newline="", encoding="utf-8-sig") as f:
        w = csv.DictWriter(f, fieldnames=fields)
        w.writeheader(); w.writerows(results)
    print(f"\n完成：成功 {len(results)} / 失败 {len(failed)}；失败ids={failed}", flush=True)
    print(f"产物：{args.out}", flush=True)


if __name__ == "__main__":
    main()
