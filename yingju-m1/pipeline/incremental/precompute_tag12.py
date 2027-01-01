#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""方案 1 · 12 维全量补标（题材子类 + 体验层 7 维），GLM-4-Flash，20 条/次（liu 8223167035）。
词表直接取自 pipeline/ai_tagging.py 的 PROMPT（parse_vocab 现场解析，57 项；词表行不改）。
产物：
  data/precompute/tag12_works.jsonl   {"key","origin","data":{dim:value}}（断点续跑）
  data/precompute/tag12_failed.jsonl  {"key", "err"}
  data/precompute/tag12_receipt.json
用法：python precompute_tag12.py --workers 8 --max-calls 500 --max-minutes 40
"""
import argparse
import concurrent.futures as cf
import json
import os
import sys
import threading
import time
import traceback

HERE = os.path.dirname(os.path.abspath(__file__))
PIPE = os.path.dirname(HERE)
sys.path.insert(0, HERE)
sys.path.insert(0, PIPE)
import precompute_common as P

sys.path.insert(0, os.path.join(P.ROOT, "_verify"))
from llm_client import get_client, DailyQuotaExhausted

OUT = P.OUT
TAGS = os.path.join(OUT, "tag12_works.jsonl")
FAILED = os.path.join(OUT, "tag12_failed.jsonl")
LOGF = os.path.join(OUT, "tag12_run.log")
RECEIPT = os.path.join(OUT, "tag12_receipt.json")

# ---------- 词表（从 ai_tagging.py 的 PROMPT 解析，与 validate_review_tags 同源） ----------
import re as _re


def load_vocab():
    src = open(os.path.join(PIPE, "ai_tagging.py"), encoding="utf-8").read()
    m = _re.search(r"题材子类[^\n]*?：(.+)", src)
    subs = []
    for group in m.group(1).split("；"):
        if ":" in group:
            subs += [x.strip() for x in group.split(":", 1)[1].split("/") if x.strip()]
    vocab = {"题材子类": subs}
    for dim in ["节奏", "基调", "情绪反应", "场面", "叙事", "深度", "尺度"]:
        mm = _re.search(rf"{dim}（[^）]*）：(.+)", src)
        vals = []
        for token in mm.group(1).split("/"):
            token = _re.sub(r"（.*$", "", token.strip()).strip()
            if token:
                vals.append(token)
        vocab[dim] = vals
    return vocab


VOCAB = load_vocab()
SETS = {k: set(v) for k, v in VOCAB.items()}
MAXN = {"题材子类": 3, "节奏": 1, "基调": 2, "情绪反应": 3, "场面": 2, "叙事": 2, "深度": 1, "尺度": 1}

# ---------- prompt ----------
AI_SRC = open(os.path.join(PIPE, "ai_tagging.py"), encoding="utf-8").read()
_m = _re.search(r'PROMPT = """(.*?)"""', AI_SRC, _re.S)
BASE_PROMPT = _m.group(1)
SYSTEM = (BASE_PROMPT
          .replace("对下列每部电影", "对下列每部影视作品（电影或剧集）")
          .replace('仅输出 JSON 数组：[{"id":<tmdb_id>,"题材子类":[...],"节奏":"...","基调":[...],"情绪反应":[...],"场面":[...],"叙事":[...],"深度":"...","尺度":"..."}]',
                   '仅输出 JSON 对象：{"items":[{"id":"<条目编号>","题材子类":[...],"节奏":"...","基调":[...],"情绪反应":[...],"场面":[...],"叙事":[...],"深度":"...","尺度":"..."}]}')
          + "\n【批次要求】用户消息里给出多条作品（每行以 # 开头的条目编号），id 字段必须原样返回该编号（如 m1844 / t119051），不得遗漏、不得编造 id；只输出上述 JSON 对象。")

_lock = threading.Lock()
_stat = {"calls": 0, "ok": 0, "fail": 0, "items_ok": 0}


def log(msg):
    line = "[%s] %s" % (P.now_iso(), msg)
    with _lock:
        with open(LOGF, "a", encoding="utf-8") as f:
            f.write(line + "\n")
    print(line, flush=True)


def clean_item(it):
    out = {}
    for dim in ["题材子类", "节奏", "基调", "情绪反应", "场面", "叙事", "深度", "尺度"]:
        v = it.get(dim)
        if v is None:
            continue
        vals = v if isinstance(v, list) else [v]
        good = []
        for x in vals:
            if not isinstance(x, str):
                continue
            x = x.strip()
            if x in SETS[dim] and x not in good:
                good.append(x)
        if good:
            out[dim] = good[:MAXN[dim]]
    return out


def load_movie_ctx():
    """电影侧：已有标签（判断缺口）+ prompt 上下文（raw 详情）。"""
    db = __import__("sqlite3").connect(os.path.join(P.DATA, "mirror.db"))
    have = {}
    for mid, dim, src in db.execute("SELECT movie_id, dimension, source FROM tag"):
        if dim == "节奏" and src == "psych_v2":
            continue
        if dim in SETS:
            have.setdefault(mid, set()).add(dim)
    db.close()
    ctx = {}
    for x in json.load(open(os.path.join(OUT, "catalog.json"), encoding="utf-8"))["items"]:
        if x["origin"] != "movie":
            continue
        tid = x["tid"]
        p = os.path.join(P.DATA, "raw", "%s.json" % tid)
        ctx[x["key"]] = {"x": x, "have": have.get(tid, set()), "raw_path": p if os.path.isfile(p) else None}
    return ctx


def load_tv_ctx():
    """剧集侧：详情（tv_details + tv_supp details），tag_tv 现有标签（只有 rule 盗窃诈骗）。"""
    tv_have = {}
    dbp = os.path.join(P.DATA, "mirror.db")
    import sqlite3
    try:
        db = sqlite3.connect(dbp)
        for mt, tid, dim in db.execute("SELECT media_type, tmdb_id, dimension FROM tag_tv"):
            tv_have.setdefault(tid, set()).add(dim)
        db.close()
    except Exception:
        pass
    det = {}
    for fn in (os.path.join(P.DATA, "similarity", "tv_details.jsonl"), os.path.join(P.TV_SUPP, "details.jsonl")):
        if not os.path.isfile(fn):
            continue
        for l in open(fn, encoding="utf-8"):
            try:
                d = json.loads(l)
            except Exception:
                continue
            tid = int(d["id"])
            if tid in det:
                continue
            kws = d.get("keywords")
            if isinstance(kws, dict):
                kws = [k.get("name") for k in (kws.get("results") or [])]
            det[tid] = {
                "title": d.get("title") or d.get("name") or d.get("orig") or "",
                "orig": d.get("orig") or d.get("original_name") or "",
                "year": d.get("year") or int(str(d.get("first_air_date") or "0")[:4] or 0),
                "genres": [g if isinstance(g, str) else (g.get("name") or "") for g in (d.get("genres") or [])],
                "keywords": [str(k) for k in (kws or [])][:8],
                "overview": (d.get("overview") or "").replace("\n", " ")[:260],
            }
    ctx = {}
    for x in json.load(open(os.path.join(OUT, "catalog.json"), encoding="utf-8"))["items"]:
        if x["origin"] != "tv":
            continue
        ctx[x["key"]] = {"x": x, "have": tv_have.get(x["tid"], set()), "det": det.get(x["tid"])}
    return ctx


def line_of(key, c, no_ov=False):
    x = c["x"]
    tag = "电影" if x["origin"] == "movie" else "剧集"
    if x["origin"] == "movie":
        try:
            d = json.load(open(c["raw_path"], encoding="utf-8")) if c["raw_path"] else {}
        except Exception:
            d = {}
        title = x["title"]
        orig = x.get("orig") or ""
        year = x.get("year") or ""
        genres = "、".join(x.get("genres") or []) or ""
        kws = "、".join(k.get("name", "") for k in (d.get("keywords") or {}).get("keywords") or [])[:8]
        ov = (d.get("overview") or "").replace("\n", " ")[:260]
    else:
        d = c.get("det") or {}
        title = x["title"]
        orig = x.get("orig") or d.get("orig") or ""
        year = x.get("year") or d.get("year") or ""
        genres = "、".join(d.get("genres") or x.get("genres") or [])[:6]
        kws = "、".join(d.get("keywords") or [])
        ov = d.get("overview") or ""
    seg = "#%s 《%s》" % (x["key"], title)
    if orig and orig != title:
        seg += "(%s)" % orig
    seg += "[%s|%s|题材:%s]" % (year, tag, genres or "未标注")
    if kws:
        seg += " 关键词:%s" % kws
    if ov and not no_ov:
        seg += " 简介:%s" % ov
    return seg


def call_batch(client, batch_keys, ctx, no_ov=False, max_out=2600):
    body = "\n".join(line_of(k, ctx[k], no_ov=no_ov) for k in batch_keys)
    prompt = "共 %d 条作品，逐条按 12 维词表输出 JSON 对象 {\"items\":[...]}：\n%s" % (len(batch_keys), body)
    res = client.generate_json(prompt, system=SYSTEM, max_output_tokens=max_out, retries=3)
    return res


def process(batch_keys, ctx):
    """一条批次：先带简介，失败退化为去简介；再不行拆半。返回 {key: data} 或抛异常。"""
    c = client()
    try:
        res = call_batch(c, batch_keys, ctx)
    except Exception:
        res = call_batch(c, batch_keys, ctx, no_ov=True)
    if not isinstance(res, list):
        res = res.get("items") if isinstance(res, dict) else None
    if not isinstance(res, list):
        raise RuntimeError("BAD_SHAPE:" + str(res)[:120])
    want = set(batch_keys)
    got = {}
    for it in res:
        if not isinstance(it, dict):
            continue
        k = str(it.get("id") or "").strip().lstrip("#")
        if k in want:
            clean = clean_item(it)
            if clean:
                got[k] = clean
    return got


tls = threading.local()


def client():
    c = getattr(tls, "c", None)
    if c is None:
        c = get_client("zhipu", min_interval=0.05)
        tls.c = c
    return c


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--workers", type=int, default=8)
    ap.add_argument("--max-calls", type=int, default=500)
    ap.add_argument("--max-minutes", type=float, default=40.0)
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--batch", type=int, default=20)
    args = ap.parse_args()

    mv = load_movie_ctx()
    tv = load_tv_ctx()
    ctx = {}
    ctx.update(mv)
    ctx.update(tv)

    done = set()
    for d in P.iter_jsonl(TAGS):
        if isinstance(d.get("data"), dict) and d["data"]:
            done.add(d["key"])

    todo = []
    stat_gap = {"movie_sub": 0, "movie_exp": 0, "tv": 0}
    for k, c in ctx.items():
        if k in done:
            continue
        have = c["have"]
        has_sub = "题材子类" in have
        has_exp = any(d in have for d in ["基调", "情绪反应", "场面", "叙事", "深度", "尺度", "节奏"])
        if c["x"]["origin"] == "movie":
            if not has_sub:
                stat_gap["movie_sub"] += 1
            if not has_exp:
                stat_gap["movie_exp"] += 1
            if has_sub and has_exp:
                continue
        else:
            stat_gap["tv"] += 1
        todo.append(k)
    if args.limit:
        todo = todo[:args.limit]
    # 排序：剧集先？电影先？ liu 说 plausible 类别优先，不折腾，保持 catalog 顺序
    print("TAG12 todo=%d (movie_sub_missing=%d movie_exp_missing=%d tv=%d) done=%d batch=%d" % (
        len(todo), stat_gap["movie_sub"], stat_gap["movie_exp"], stat_gap["tv"], len(done), args.batch), flush=True)
    log("START todo=%d done=%d workers=%d max_calls=%d" % (len(todo), len(done), args.workers, args.max_calls))

    batches = [todo[i:i + args.batch] for i in range(0, len(todo), args.batch)]
    t0 = time.time()
    hit = False
    quota = False
    lock2 = threading.Lock()

    def run_one(bk):
        try:
            got = process(bk, ctx)
        except DailyQuotaExhausted as e:
            return ("quota", str(e)[:160], bk)
        except Exception as e:
            got = {}
            err = type(e).__name__ + ":" + str(e)[:160]
            with _lock:
                _stat["fail"] += 1
            return ("fail", err, bk)
        # 未返回的 key 记 fail
        missing = [k for k in bk if k not in got]
        out = []
        for k, data in got.items():
            out.append({"key": k, "origin": ctx[k]["x"]["origin"], "data": data})
        return ("ok", out, missing)

    try:
        with cf.ThreadPoolExecutor(max_workers=args.workers) as ex:
            futs = []
            it = iter(batches)
            # 限流：最多在飞 workers*2 个批次
            pending = {}
            for _ in range(args.workers * 2):
                try:
                    bk = next(it)
                except StopIteration:
                    break
                pending[ex.submit(run_one, bk)] = bk
            finished = 0
            while pending:
                donef, _ = cf.wait(list(pending), return_when=cf.FIRST_COMPLETED)
                for fu in donef:
                    bk = pending.pop(fu)
                    try:
                        kind, a, b = fu.result()
                    except Exception as e:
                        kind, a, b = ("fail", str(e)[:160], bk)
                    with _lock:
                        _stat["calls"] += 1
                    if kind == "ok":
                        with _lock:
                            _stat["items_ok"] += len(a)
                            if len(a) == len(bk):
                                _stat["ok"] += 1
                            else:
                                _stat["fail"] += 0  # partial
                        with open(TAGS, "a", encoding="utf-8") as f:
                            for r in a:
                                f.write(json.dumps(r, ensure_ascii=False) + "\n")
                        if b:
                            with open(FAILED, "a", encoding="utf-8") as f:
                                for k in b:
                                    f.write(json.dumps({"key": k, "err": "MISSING_IN_BATCH"}, ensure_ascii=False) + "\n")
                    elif kind == "fail":
                        with open(FAILED, "a", encoding="utf-8") as f:
                            f.write(json.dumps({"keys": b, "err": a}, ensure_ascii=False) + "\n")
                    else:
                        quota = True
                        with open(FAILED, "a", encoding="utf-8") as f:
                            for k in b:
                                f.write(json.dumps({"key": k, "err": "QUOTA:" + a[:100]}, ensure_ascii=False) + "\n")
                    finished += 1
                    if finished % 10 == 0:
                        log("progress batches=%d items=%d calls=%d ok=%d fail=%d %.1f min" % (
                            finished, _stat["items_ok"], _stat["calls"], _stat["ok"], _stat["fail"],
                            (time.time() - t0) / 60))
                    if (not quota) and _stat["calls"] >= args.max_calls or (time.time() - t0) / 60 >= args.max_minutes:
                        hit = True
                    if hit:
                        continue
                    try:
                        bk2 = next(it)
                        pending[ex.submit(run_one, bk2)] = bk2
                    except StopIteration:
                        pass
                if hit:
                    break
            # 收尾：若 hit，取消剩余
            if hit:
                for fu in pending:
                    fu.cancel()
                log("BATCH_LIMIT calls=%d minutes=%.1f" % (_stat["calls"], (time.time() - t0) / 60))
    except Exception as e:
        log("ABORT " + str(e)[:200] + "\n" + traceback.format_exc()[-500:])

    total_items = len(done) + _stat["items_ok"]
    total_need = len(mv) + len(tv)
    rec = {"schema": "tag12_v1", "updated_at": P.now_iso(), "todo": len(todo), "batch": args.batch,
           "stat": _stat, "done_lines": sum(1 for _ in P.iter_jsonl(TAGS)),
           "hit_limit": hit, "quota_exhausted": quota,
           "elapsed_min": round((time.time() - t0) / 60, 1),
           "gap_at_start": stat_gap, "vocab_subs": len(VOCAB["题材子类"])}
    P.atomic_json(RECEIPT, rec)
    log("END " + json.dumps(rec, ensure_ascii=False))


if __name__ == "__main__":
    main()
