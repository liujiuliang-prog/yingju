#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
GLM 补标 · 200 部样本审阅（只读，不写生产库）
================================================
目的：用 GLM 给缺口影片打体验层标签，产出审阅表，人工审阅通过后再决定是否全量。
安全：全程只读 mirror.db，绝不 INSERT/UPDATE；输出仅落到 data/review/ 下的 CSV + raw jsonl。

v2（软校验兜底）：
  - 程序侧白名单清洗：题材子类只保留 56 个合法子类（16 大类词一律丢弃）；
    其他维度只保留各自合法枚举值，枚举外值一律丢弃；清洗后为空则该维度置 null。
  - 理由：GLM 批量输出时会偷抄大类词/自造枚举值，仅靠 PROMPT 约束不住，必须程序兜底。
  - 记录原始响应到 raw jsonl，便于独立复核（不接受自报统计）。
  - 批量 20→10，JSON 解析失败重试 2 次，降低截断导致的丢批。

key 来源（不落盘、不进仓库）：
  1) 环境变量 LLM_API_KEY（推荐）
  2) 同目录 config.env（.gitignore 忽略，勿提交）
用法：
  export LLM_API_KEY='你的key'
  python3 glm_sample_review.py --limit 200
"""
import os, sys, json, csv, time, argparse

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
DATA = os.path.join(M1, "data")

# ---- 合法枚举白名单（与 ai_tagging.py PROMPT 一致）----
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
    """程序侧白名单清洗：只保留合法枚举值，杜绝大类词和枚举外臆造。"""
    out = {}
    # 题材子类：只留合法子类，且不能是大类词
    sub = tags.get("题材子类")
    if isinstance(sub, list):
        clean = [v for v in sub if v in VALID_SUB and v not in BIG_CLASSES][:CAPS["题材子类"]]
        out["题材子类"] = clean  # 可能为空（GLM 全给了大类词），置空即视为该片无合法子类
    else:
        out["题材子类"] = None
    # 其他维度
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
                # "成人向（暴力·惊悚·沉重）" 带注释，按前缀归一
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
        sys.exit("未配置 LLM_API_KEY：请 export LLM_API_KEY='...' 或在 config.env 填写（勿提交）")
    return cfg


def find_gaps(conn, limit, offset=0):
    """只读：找题材子类或体验层任一缺失的影片（有简介优先）。

    offset 游标用于全量分批：脚本只读、不写 tag 表，缺口集合固定，
    必须靠 LIMIT+OFFSET 推进，否则每次都取同一批前 N 部、无法覆盖全量。
    排序加 tmdb_id 作为唯一 tiebreaker，保证分页稳定不重复/不漏。
    """
    rows = []
    sql = ("SELECT m.tmdb_id, m.overview, m.title_cn AS title FROM movie m "
           "WHERE (NOT EXISTS (SELECT 1 FROM tag t WHERE t.movie_id=m.tmdb_id AND t.dimension='题材子类') "
           "OR NOT EXISTS (SELECT 1 FROM tag t WHERE t.movie_id=m.tmdb_id "
           "AND t.dimension IN ('节奏','基调','情绪反应','场面','叙事','深度','尺度'))) "
           "ORDER BY (m.overview IS NOT NULL AND m.overview<>'') DESC, m.tmdb_id "
           "LIMIT ? OFFSET ?")
    for tid, ov, title in conn.execute(sql, (limit, offset)):
        rows.append({"id": tid, "title": title or "", "overview": (ov or "")[:400]})
    return rows


def load_ids_from_file(path):
    """定向模式：从缺失清单 CSV 读取 tmdb_id 有序列表（缺口集合已变，不能再用 find_gaps+offset）。"""
    ids = []
    with open(path, encoding="utf-8-sig") as f:
        for row in csv.DictReader(f):
            v = (row.get("tmdb_id") or "").strip()
            if not v:
                continue
            try:
                ids.append(int(float(v)))
            except Exception:
                pass
    return ids


def find_by_ids(conn, ids):
    """定向：按给定 tmdb_id 列表从只读库取详情，保持清单顺序。"""
    rows = []
    for tid in ids:
        cur = conn.execute(
            "SELECT m.tmdb_id, m.overview, m.title_cn AS title FROM movie m WHERE m.tmdb_id=?",
            (tid,))
        r = cur.fetchone()
        if r:
            rows.append({"id": r[0], "title": r[2] or "", "overview": (r[1] or "")[:400]})
        else:
            rows.append({"id": tid, "title": "", "overview": ""})
    return rows


def existing_tags(conn, tid):
    out = {}
    for dim, code, src in conn.execute(
            "SELECT dimension, code, source FROM tag WHERE movie_id=?", (tid,)):
        out.setdefault(dim, []).append(code)
    return out


def prompt():
    import re
    src = open(os.path.join(HERE, "ai_tagging.py"), encoding="utf-8").read()
    m = re.search(r'PROMPT\s*=\s*"""(.*?)"""', src, re.S)
    return m.group(1)


def call_glm(cfg, sys_prompt, movies):
    import requests
    mt = "\n".join(f"#{m['id']} 《{m['title']}》 {m['overview']}" for m in movies)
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
    # 容错截取 JSON 数组；若截断到最后一个对象，逐个解析救回完整项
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
        raise RuntimeError("JSON 解析失败且无法救回对象")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--limit", type=int, default=200)
    ap.add_argument("--offset", type=int, default=0, help="全量分批游标：从第几部缺口开始取")
    ap.add_argument("--ids-file", default=None, help="定向模式：按缺失清单 CSV 的 tmdb_id 定向跑（缺口集合已变时必用，禁用 find_gaps+offset）")
    ap.add_argument("--model", default=None)
    ap.add_argument("--out", default=None)
    ap.add_argument("--raw", default=None)
    args = ap.parse_args()

    import sqlite3
    cfg = load_conf()
    if args.model:
        cfg["LLM_MODEL"] = args.model
    # 文件名带 offset 段，避免全量分批时相互覆盖
    seg = f"_o{args.offset}" if args.offset else ""
    out_path = args.out or os.path.join(DATA, "review", f"glm_sample_o{args.offset}_n{args.limit}.csv")
    raw_path = args.raw or out_path.replace(".csv", "_raw.jsonl")
    os.makedirs(os.path.dirname(out_path), exist_ok=True)

    db_path = os.path.join(DATA, "mirror.db")
    conn = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    if args.ids_file:
        all_ids = load_ids_from_file(args.ids_file)
        target = all_ids[args.offset:args.offset + args.limit]
        movies = find_by_ids(conn, target)
        print(f"定向缺口（只读）：清单 {len(all_ids)} 部，offset={args.offset} 取 {len(target)} 部；模型：{cfg['LLM_MODEL']}", flush=True)
    else:
        movies = find_gaps(conn, args.limit, args.offset)
        print(f"待验证缺口（只读）：offset={args.offset} 取 {len(movies)} 部；模型：{cfg['LLM_MODEL']}", flush=True)
    sp = prompt()
    results, errors, repaired = [], 0, 0
    B = 10  # 降批量，减少截断
    batches = [movies[i:i + B] for i in range(0, len(movies), B)]
    rawf = open(raw_path, "w", encoding="utf-8")
    for i, batch in enumerate(batches, 1):
        out = None
        for attempt in range(3):  # 失败重试 2 次
            try:
                out, rawtext = call_glm(cfg, sp, batch)
                rawf.write(json.dumps({"batch": i, "attempt": attempt,
                                       "ids": [m["id"] for m in batch],
                                       "raw": rawtext}, ensure_ascii=False) + "\n")
                rawf.flush()  # 实时落盘，避免缓冲导致进度丢失
                os.fsync(rawf.fileno())
                break
            except Exception as e:
                if attempt == 2:
                    errors += 1
                    print(f"  批次 {i}/{len(batches)} 失败(重试3次)：{str(e)[:100]}", flush=True)
                else:
                    time.sleep(1)
        if not out:
            continue
        title_by_id = {m["id"]: m["title"] for m in batch}
        for item in out:
            tid = item.get("id")
            if tid is None:
                continue
            try:
                tid = int(tid)
            except Exception:
                continue
            clean = sanitize(item)  # ← 软校验兜底
            old = existing_tags(conn, tid)
            conflicts = []
            for dim in VALID_DIMS:
                newv = clean.get(dim)
                if newv is None:
                    continue
                nv = newv if isinstance(newv, list) else [newv]
                ov = set(old.get(dim, []))
                for v in nv:
                    if v in ov:
                        conflicts.append(f"{dim}={v}(一致)")
            results.append({
                "tmdb_id": tid,
                "标题": title_by_id.get(tid, ""),
                "glm_tags": json.dumps(clean, ensure_ascii=False),
                "raw_tags": json.dumps({k: v for k, v in item.items() if k != "id"}, ensure_ascii=False),
                "existing_rule_tags": json.dumps(old, ensure_ascii=False),
                "conflict": "；".join(conflicts) if conflicts else "无",
            })
        print(f"  批次 {i}/{len(batches)} 完成", flush=True)
        time.sleep(0.4)
    rawf.close()
    conn.close()

    fields = ["tmdb_id", "标题", "glm_tags", "raw_tags", "existing_rule_tags", "conflict"]
    with open(out_path, "w", newline="", encoding="utf-8-sig") as f:
        w = csv.DictWriter(f, fieldnames=fields)
        w.writeheader()
        w.writerows(results)
    print(f"\n完成：成功 {len(results)} 部 / 失败批次 {errors}；审阅表：{out_path}", flush=True)
    print(f"原始响应：{raw_path}（便于独立复核）", flush=True)


if __name__ == "__main__":
    main()
