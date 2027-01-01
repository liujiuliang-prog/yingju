#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""题材子类专项回补（剧集 + 电影均可）：GLM-4-Flash 多免费 key 轮换池，聚焦 57 子类词表，
20 条/批，断点续跑。
背景：主 12 维打标中 GLM 对剧集常返回大类词（剧情/犯罪/动画），被词表校验丢弃，
导致剧集 sub 覆盖偏低；部分电影同样缺子类。本脚本只补 题材子类：
  --scope tv    → tag12_tv_sub.jsonl     （merge_tag12_to_catalog.py：剧集子类以它为准）
  --scope movie → tag12_movie_sub.jsonl  （电影仅在无子类时兜底并入）
  --scope all   → 两者串行，共用同一 key 轮换池
"""
import argparse
import concurrent.futures as cf
import json
import os
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import precompute_tag12 as T

P = T.P

SCOPE_CFG = {
    "tv": {"out": "tag12_tv_sub.jsonl", "log": "tag12_tv_sub.log",
           "rec": "tag12_tv_sub_receipt.json", "noun": "剧集"},
    "movie": {"out": "tag12_movie_sub.jsonl", "log": "tag12_movie_sub.log",
              "rec": "tag12_movie_sub_receipt.json", "noun": "电影"},
}

SYSTEM = ("你是影视题材分类助手。只输出 JSON 对象 {\"items\":[{\"id\":\"...\",\"题材子类\":[\"...\"]}]}。\n"
          "题材子类必须从下面 57 个词中精确选取最多 2 个，逐字一致，绝对不能输出大类词"
          "（剧情/犯罪/动作/喜剧/动画/科幻/悬疑/爱情/奇幻/家庭/冒险/历史/战争/音乐歌舞/纪录片/动作冒险）：\n"
          + "、".join(T.VOCAB["题材子类"]) + "\n"
          "示例：《犯罪心理》→[\"推理破案\",\"警匪对决\"]；《辛普森一家》→[\"荒诞讽刺\",\"闹剧恶搞\"]；"
          "《指环王：力量之戒》→[\"剑与魔法\"]；《神秘博士》→[\"时间旅行\"]。")

LOCK = threading.Lock()
STAT = {"calls": 0, "ok": 0, "fail": 0, "items_ok": 0}


def log_to(logf, msg):
    line = "[%s] %s" % (P.now_iso(), msg)
    with LOCK:
        with open(logf, "a", encoding="utf-8") as f:
            f.write(line + "\n")
    print(line, flush=True)


def process(keys, ctx, c, noun="作品"):
    body = "\n".join(T.line_of(k, ctx[k]) for k in keys)
    prompt = "请为以下 %d 部%s各选 1-2 个精确子类（逐字取自 57 词表，禁大类）：\n%s" % (len(keys), noun, body)
    res = c.generate_json(prompt, system=SYSTEM, max_output_tokens=1200, retries=3)
    arr = res if isinstance(res, list) else (res.get("items") if isinstance(res, dict) else None)
    if not isinstance(arr, list):
        raise RuntimeError("BAD_SHAPE")
    want = set(keys)
    got = {}
    rej = {}
    subs = T.SETS["题材子类"]
    for it in arr:
        if not isinstance(it, dict):
            continue
        k = str(it.get("id") or "").strip().lstrip("#")
        if k not in want:
            continue
        v = it.get("题材子类")
        vals = v if isinstance(v, list) else ([v] if v else [])
        raw_vals = [x.strip() for x in vals if isinstance(x, str) and x.strip()]
        good = list(dict.fromkeys(x for x in raw_vals if x in subs))[:2]
        if good:
            got[k] = good
        elif raw_vals:
            # 词表外自造词（如「政治剧情」）：记录用于收敛，命中两次即不再重试
            rej[k] = raw_vals[:3]
    return got, rej


def run_scope(scope, args, cat, pool):
    cfg = SCOPE_CFG[scope]
    out = os.path.join(P.OUT, cfg["out"])
    logf = os.path.join(P.OUT, cfg["log"])
    recf = os.path.join(P.OUT, cfg["rec"])
    rejf = os.path.join(P.OUT, "tag12_sub_rejected_%s.jsonl" % scope)

    have = set()
    for d in P.iter_jsonl(out):
        if isinstance(d.get("sub"), list) and d["sub"]:
            have.add(d["key"])
    rejcnt = {}
    for d in P.iter_jsonl(rejf):
        k = d.get("key")
        if k:
            rejcnt[k] = rejcnt.get(k, 0) + 1
    excluded = {k for k, n in rejcnt.items() if n >= 2}
    ctx = T.load_tv_ctx() if scope == "tv" else T.load_movie_ctx()
    if scope == "tv":
        miss = [x["key"] for x in cat if x["origin"] != "movie" and not x.get("sub")]
    else:
        miss = [x["key"] for x in cat if x["origin"] == "movie" and not x.get("sub")]
    todo = [k for k in miss if k in ctx and k not in have and k not in excluded]
    log_to(logf, "START scope=%s todo=%d have=%d rejected_excluded=%d workers=%d batch=%d interval=%.2f" % (
        scope, len(todo), len(have), len(excluded), args.workers, args.batch, args.interval))

    batches = [todo[i:i + args.batch] for i in range(0, len(todo), args.batch)]
    t0 = time.time()
    quota = False

    def run_one(bk):
        for attempt in range(3):
            try:
                return ("ok", process(bk, ctx, pool, cfg["noun"]))
            except T.DailyQuotaExhausted as e:
                return ("quota", str(e)[:160])
            except Exception as e:
                if type(e).__name__ == "RateLimited" and attempt < 2:
                    time.sleep(2.0 + attempt * 2.0)
                    continue
                return ("fail", type(e).__name__ + ":" + str(e)[:140])
        return ("fail", "RateLimited")

    local_calls = 0
    try:
        with cf.ThreadPoolExecutor(max_workers=args.workers) as ex:
            futs = {ex.submit(run_one, bk): bk for bk in batches}
            for i, fu in enumerate(cf.as_completed(futs), 1):
                kind, a = fu.result()
                local_calls += 1
                with LOCK:
                    STAT["calls"] += 1
                if kind == "ok":
                    got, rej = a
                    with LOCK:
                        STAT["items_ok"] += len(got)
                        STAT["rej"] = STAT.get("rej", 0) + len(rej)
                        if len(got) == len(futs[fu]):
                            STAT["ok"] += 1
                    if got:
                        with open(out, "a", encoding="utf-8") as f:
                            for k, sub in got.items():
                                f.write(json.dumps({"key": k, "sub": sub}, ensure_ascii=False) + "\n")
                    if rej:
                        with open(rejf, "a", encoding="utf-8") as f:
                            for k, vals in rej.items():
                                f.write(json.dumps({"key": k, "raw": vals}, ensure_ascii=False) + "\n")
                elif kind == "fail":
                    with LOCK:
                        STAT["fail"] += 1
                else:
                    quota = True
                if i % 50 == 0:
                    log_to(logf, "progress %d/%d %s %.1f min" % (
                        i, len(batches), dict(STAT), (time.time() - t0) / 60))
                if quota or local_calls >= args.max_calls or (time.time() - t0) / 60 >= args.max_minutes:
                    for f2 in futs:
                        f2.cancel()
                    break
    except Exception as e:
        log_to(logf, "ABORT " + str(e)[:200])
    rec = {"updated_at": P.now_iso(), "scope": scope, "todo_at_start": len(todo), "stat": dict(STAT),
           "quota_exhausted": quota, "elapsed_min": round((time.time() - t0) / 60, 1),
           "pool": dict(getattr(pool, "stats", {}))}
    if hasattr(pool, "clients"):
        rec["per_key_ok"] = [c.stats.get("ok", 0) for c in pool.clients]
    P.atomic_json(recf, rec)
    log_to(logf, "END " + json.dumps(rec, ensure_ascii=False))
    return quota


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--scope", default="all", choices=["tv", "movie", "all"])
    ap.add_argument("--workers", type=int, default=8)
    ap.add_argument("--batch", type=int, default=20)
    ap.add_argument("--interval", type=float, default=0.05)
    ap.add_argument("--key-index", type=int, default=-1,
                    help="-1=全部 key 轮换池；0/1=固定某一个 key（按频道分工并行时用）")
    ap.add_argument("--max-calls", type=int, default=100000)
    ap.add_argument("--max-minutes", type=float, default=40.0)
    args = ap.parse_args()

    cat = json.load(open(os.path.join(P.OUT, "catalog.json"), encoding="utf-8"))["items"]
    if args.key_index >= 0:
        from llm_client import load_zhipu_keys, OpenAICompatibleClient
        ks = load_zhipu_keys()
        pool = OpenAICompatibleClient(
            "zhipu", "glm-4-flash", ks[args.key_index % len(ks)],
            "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            min_interval=args.interval, fail_fast_429=False)
    else:
        pool = T.get_client("zhipu", min_interval=args.interval)
    scopes = ["tv", "movie"] if args.scope == "all" else [args.scope]
    print("SCOPE", args.scope, "pool", type(pool).__name__, "n_keys", getattr(pool, "n_keys", 1), flush=True)
    for sc in scopes:
        if run_scope(sc, args, cat, pool):
            break


if __name__ == "__main__":
    main()
