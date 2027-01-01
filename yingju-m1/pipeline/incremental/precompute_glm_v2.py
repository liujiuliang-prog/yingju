# -*- coding: utf-8 -*-
"""第 4 步 · v2 精排（liu 8223167035）：读 recall_v2 的 Top30，GLM 只重排 Top10，不改分。

纪律：一次只跑一个子库 --bucket movie/en；默认 4 并发，--max-calls/--max-minutes 限额，
429 日额度耗尽立即停并保存游标；每子库独立 glm_{channel}_{lang}.jsonl，随时断点续跑；
失败条目分流 glm_{channel}_{lang}.failed.jsonl，不阻塞已完成部分。
用法：python precompute_glm.py --bucket movie/en
"""
import argparse
import concurrent.futures as cf
import json
import os
import sys
import threading
import time
import traceback

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import precompute_common as P
sys.path.insert(0, os.path.join(P.ROOT, "_verify"))
from llm_client import get_client, DailyQuotaExhausted

GENRE_ID_NAME = {
    16: "动画", 10759: "动作冒险", 35: "喜剧", 80: "犯罪", 99: "纪录", 18: "剧情",
    10751: "家庭", 10762: "儿童", 9648: "悬疑", 10763: "新闻", 10764: "真人秀",
    10765: "科幻奇幻", 10766: "肥皂剧", 10767: "脱口秀", 10768: "战争政治", 37: "西部",
    10749: "爱情", 36: "历史", 27: "恐怖", 53: "惊悚", 10402: "音乐", 14: "奇幻",
    878: "科幻", 12: "冒险", 28: "动作", 10752: "战争",
}
SYSTEM = (
    "你是影视相似度排序助手。给定目标作品与候选列表，按题材(genre)、题材子类（如 盗窃诈骗/推理破案/黑色幽默…）"
    "与体验层 7 维标签（基调/情绪反应/叙事/深度/节奏/场面/尺度）的综合相似程度，"
    "从候选中选出与目标最相似的 N 部（N 由提问给定，通常等于候选总数）。"
    "只返回 JSON：{\"top\":[\"key1\",\"key2\",...]}。"
    "key 必须逐字来自候选列表，不得编造、不得重复、不得包含目标自身，按相似度降序排列，数量必须恰好为 N。"
)
_lock = threading.Lock()
_stat = {"calls": 0, "ok": 0, "fail": 0}


def log(p, msg):
    line = "[%s] %s" % (P.now_iso(), msg)
    with _lock:
        with open(p, "a", encoding="utf-8") as f:
            f.write(line + "\n")
    print(line, flush=True)


def short_soft(soft):
    if not soft:
        return "未标注"
    parts = []
    for dim in P.DIMS:
        dd = soft.get(dim)
        if not dd:
            continue
        parts.append("%s:%s" % (dim[:2], ",".join("%s%d" % (k, v) for k, v in dd.items())))
    return " ".join(parts)


EXPDIMS = ["基调", "情绪反应", "叙事", "深度", "节奏", "场面", "尺度"]


def line_of(c):
    gn = "、".join(GENRE_ID_NAME.get(g, str(g)) for g in c.get("genre_ids") or []) or "未标注"
    sub = "、".join(c.get("sub") or []) or "未标注"
    parts = []
    for dim in EXPDIMS:
        v = (c.get("exp") or {}).get(dim)
        if v:
            parts.append("%s:%s" % (dim, "/".join(v)))
    return "%s|《%s》(%s)|题材:%s|子类:%s|体验:%s" % (
        c["key"], c.get("title") or c.get("orig") or "?", c.get("year") or "?", gn, sub,
        " ".join(parts) or "未标注")


def build_prompt(target, cands, k):
    return ("目标：%s\n候选（共 %d 部）：\n%s\n请输出最相似的 %d 个 key（JSON）。" %
            (line_of(target), len(cands), "\n".join(line_of(c) for c in cands), k))


def validate_top(top, allowed, target_key, k):
    if not isinstance(top, list):
        return None
    out, seen = [], set()
    for x in top:
        key = str(x).strip()
        if key not in allowed or key == target_key or key in seen:
            return None
        seen.add(key)
        out.append(key)
        if len(out) == k:
            break
    return out if len(out) == k else None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--bucket", required=True)
    ap.add_argument("--recall-tag", default="recall_v2", help="召回文件前缀，默认 recall")
    ap.add_argument("--workers", type=int, default=4)
    ap.add_argument("--max-calls", type=int, default=800)
    ap.add_argument("--max-minutes", type=float, default=25.0)
    ap.add_argument("--out", type=int, default=10)
    ap.add_argument("--backend", default="zhipu", choices=["zhipu", "gemini"])
    ap.add_argument("--key-index", type=int, default=-1,
                    help="-1=多 key 轮换池；0/1=固定某个 key（按频道并行分工用）")
    args = ap.parse_args()
    ch, lang = args.bucket.split("/")
    tag = "%s_%s" % (ch, lang)
    os.makedirs(P.OUT, exist_ok=True)
    cat = P.jload(os.path.join(P.OUT, "catalog.json"), {})["items"]
    idx = {x["key"]: x for x in cat}
    recall_p = os.path.join(P.OUT, "%s_%s.jsonl" % (args.recall_tag, tag))
    map_p = os.path.join(P.OUT, "glm_v2_%s.jsonl" % tag)
    fail_p = os.path.join(P.OUT, "glm_v2_%s.failed.jsonl" % tag)
    log_p = os.path.join(P.OUT, "glm_v2_%s.log" % tag)
    rec_p = os.path.join(P.OUT, "glm_v2_%s_receipt.json" % tag)
    done, failed = set(), set()
    for d in P.iter_jsonl(map_p):
        done.add(d["key"])
    for d in P.iter_jsonl(fail_p):
        failed.add(d["key"])
    main_ids = {"t%d" % int(x["id"]) for x in (P.jload(os.path.join(P.SNAP, "works_tv.json"), {}) or {}).get("items", [])}
    rows = []
    for d in P.iter_jsonl(recall_p):
        if d["key"] in done or d["key"] in failed:
            continue
        rows.append(d)
    # 主库优先：works_tv 主库条目先精排，补充库条目随后（符合「先保主库出表」）
    rows.sort(key=lambda r: (0 if r["key"] in main_ids else 1, r["key"]))
    total = sum(1 for _ in P.iter_jsonl(recall_p))
    print("GLM_BUCKET=%s total=%d todo=%d done=%d failed=%d workers=%d max_calls=%d" %
          (args.bucket, total, len(rows), len(done), len(failed), args.workers, args.max_calls), flush=True)
    log(log_p, "START bucket=%s total=%d todo=%d done=%d" % (args.bucket, total, len(rows), len(done)))
    t0 = time.time()
    hit_limit = quota = False
    tls = threading.local()

    _pinned_keys = None
    if args.key_index >= 0 and args.backend == "zhipu":
        from llm_client import load_zhipu_keys
        _pinned_keys = load_zhipu_keys()
        print("PINNED key_index=%d (n_keys=%d)" % (args.key_index, len(_pinned_keys)), flush=True)

    def get_c():
        c = getattr(tls, "c", None)
        if c is None:
            if _pinned_keys is not None:
                from llm_client import OpenAICompatibleClient
                c = OpenAICompatibleClient(
                    "zhipu", "glm-4-flash", _pinned_keys[args.key_index % len(_pinned_keys)],
                    "https://open.bigmodel.cn/api/paas/v4/chat/completions",
                    min_interval=0.15, fail_fast_429=False)
            else:
                c = get_client(args.backend, min_interval=0.15)
            tls.c = c
        return c

    def one(row):
        # 单条异常不得拖垮整个子库（如智谱内容安全 400 拒答）；仅日额度耗尽向上抛出
        try:
            target = idx[row["key"]]
            allowed = [x[0] for x in row["cands"] if x[0] in idx]
            cands = [idx[k] for k in allowed]
            allowed = [c["key"] for c in cands]
            k = min(args.out, len(allowed))
            if k <= 0:
                return {"key": target["key"], "top": []}
            prompt = build_prompt(target, cands, k)
            with _lock:
                _stat["calls"] += 1
            res = get_c().generate_json(prompt, system=SYSTEM, max_output_tokens=220, retries=3)
            top = validate_top(res if isinstance(res, list) else res.get("top"), allowed, target["key"], k)
            if top is None:
                with _lock:
                    _stat["calls"] += 1
                res = get_c().generate_json(
                    prompt + "\n注意：只输出 {\"top\":[...]}，恰好 %d 个 key 必须逐字来自候选列表且不得重复。" % k,
                    system=SYSTEM, max_output_tokens=220, retries=2)
                top = validate_top(res if isinstance(res, list) else res.get("top"), allowed, target["key"], k)
            if top is None:
                with _lock:
                    _stat["fail"] += 1
                return {"key": target["key"], "error": "INVALID_TOP"}
            with _lock:
                _stat["ok"] += 1
            return {"key": target["key"], "top": top}
        except DailyQuotaExhausted:
            raise
        except Exception as e:
            with _lock:
                _stat["fail"] += 1
            return {"key": row["key"], "error": "EXC:%s:%s" % (e.__class__.__name__, str(e)[:140])}

    try:
        with cf.ThreadPoolExecutor(max_workers=args.workers) as ex:
            futs = {ex.submit(one, r): r for r in rows}
            for i, fu in enumerate(cf.as_completed(futs), 1):
                d = fu.result()
                with _lock:
                    if d.get("error"):
                        with open(fail_p, "a", encoding="utf-8") as f:
                            f.write(json.dumps(d, ensure_ascii=False) + "\n")
                        failed.add(d["key"])
                    else:
                        with open(map_p, "a", encoding="utf-8") as f:
                            f.write(json.dumps(d, ensure_ascii=False) + "\n")
                        done.add(d["key"])
                if i % 100 == 0:
                    log(log_p, "progress %d/%d %s elapsed=%.1fm" %
                        (i, len(rows), dict(_stat), (time.time() - t0) / 60))
                if _stat["calls"] >= args.max_calls or (time.time() - t0) / 60 >= args.max_minutes:
                    hit_limit = True
                    log(log_p, "BATCH_LIMIT calls=%d minutes=%.1f" % (_stat["calls"], (time.time() - t0) / 60))
                    for f2 in futs:
                        f2.cancel()
                    break
    except DailyQuotaExhausted as e:
        quota = True
        log(log_p, "QUOTA_EXHAUSTED " + str(e)[:200])
    except Exception as e:
        log(log_p, "ABORT " + str(e)[:200] + "\n" + traceback.format_exc()[-500:])

    rec = {"bucket": args.bucket, "total": total, "done": len(done), "failed": len(failed),
           "remaining": max(0, total - len(done) - len(failed)),
           "percent": round(100.0 * (len(done) + len(failed)) / max(1, total), 1),
           "stat": dict(_stat), "hit_limit": hit_limit, "quota_exhausted": quota,
           "elapsed_min": round((time.time() - t0) / 60, 1),
           "updated_at": P.now_iso(), "pass": len(done) + len(failed) >= total}
    P.atomic_json(rec_p, rec)
    log(log_p, "END " + json.dumps(rec, ensure_ascii=False))


if __name__ == "__main__":
    main()
