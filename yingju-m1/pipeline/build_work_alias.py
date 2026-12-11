#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""作品别名索引 work_alias.json —— 让「六人行」找到「老友记」。

背景：作品名索引 name_exact 只收录 title_cn/title_orig（老友记 / Friends），
中文译名别名（六人行）既不在本地索引，TMDB 兜底也把它当成「相关推荐」而非命中。
本脚本构建一张 {归一别名: [tmdb_id(正), ...]} 的反向索引，供搜索命中归 exact/title。

数据来源（两路合并，去重）：
  1) TMDB alternative_titles：电影 /movie/{id}、剧集 /tv/{id}（重点取 zh/CN/TW/HK 别名）
  2) 内置译名表 BUILTIN_ALIASES：只放已确认的别名，不臆造
     —— 当前仅「老友记 Friends ↔ 六人行」（用户 2026-12-11 明确反馈）。
     格式：{规范名(norm 后): [别名, ...]}；构建时按 title_cn/title_orig 的 norm 匹配作品。

产出 cloud/snapshot/work_alias.json，由 kv_upload.py 上传 KV。
快照缺失（本地冒烟）时只生成内置别名部分，不报错。

用法：
  python3 build_work_alias.py                 # 全量（需 TMDB_API_KEY + light/works_tv 快照）
  python3 build_work_alias.py --limit 300     # 只抓前 300 部（冒烟）
  python3 build_work_alias.py --no-tmdb       # 仅内置别名（离线验证结构）
"""
import argparse
import json
import os
import re
import time
import unicodedata

import requests

HERE = os.path.dirname(os.path.abspath(__file__))
M1 = os.path.dirname(HERE)
ROOT = os.path.dirname(M1)
CFG = os.path.join(M1, "config.env")
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
LIGHT = os.path.join(SNAP, "light.json")
WORKS_TV = os.path.join(SNAP, "works_tv.json")
CACHE = os.path.join(SNAP, "_work_alias_tmdb.json")
OUT = os.path.join(SNAP, "work_alias.json")
API = "https://api.themoviedb.org/3"

# 只列用户/业务已确认的别名，禁止臆造。key 为 title_cn 或 title_orig 的 norm 形式。
BUILTIN_ALIASES = {
    "老友记": ["六人行"],       # Friends (1994)
    "friends": ["六人行"],
}

ZH_ISO = {"zh", "cn", "tw", "hk"}


def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


def load_key():
    if os.environ.get("TMDB_API_KEY"):
        return os.environ["TMDB_API_KEY"].strip()
    if os.path.isfile(CFG):
        for line in open(CFG, encoding="utf-8"):
            if line.strip().startswith("TMDB_API_KEY="):
                return line.strip().split("=", 1)[1].strip().strip('"').strip("'")
    return ""


def load_cache():
    if os.path.isfile(CACHE):
        try:
            return {str(k): v for k, v in json.load(open(CACHE, encoding="utf-8")).items()}
        except Exception:
            pass
    return {}


def save_cache(cache):
    try:
        json.dump(cache, open(CACHE, "w", encoding="utf-8"), ensure_ascii=False)
    except Exception:
        pass


def fetch_alt(session, key, kind, mid):
    """拉单部作品的 alternative_titles，返回别名字符串列表；失败返回 []。"""
    url = API + "/" + kind + "/" + str(mid) + "/alternative_titles"
    for attempt in range(3):
        try:
            r = session.get(url, params={"api_key": key}, timeout=20)
            if r.status_code == 200:
                titles = (r.json() or {}).get("titles") or []
                out = []
                for t in titles:
                    nm = str(t.get("title") or "").strip()
                    iso = str(t.get("iso_3166_1") or "").lower()
                    # 中文别名全收；英文原名类别名也收（norm 后不会与原名冲突）
                    if nm and (iso in ZH_ISO or iso == t.get("original_language", "")):
                        out.append(nm)
                    elif nm:
                        out.append(nm)
                return out
            if r.status_code == 429:
                time.sleep(2 + attempt * 3)
                continue
            return []
        except Exception:
            time.sleep(1 + attempt)
    return []


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--no-tmdb", action="store_true", help="只用内置别名（离线验证）")
    args = ap.parse_args()

    alias = {}  # norm别名 -> set(正 tmdb_id)
    def add(name, mid):
        k = norm(name)
        if k and mid:
            alias.setdefault(k, set()).add(int(mid))

    # ---- 作品清单（电影正 id / 剧集正 id，内部统一用正 tmdb_id）----
    works = []  # (kind, mid, title_cn, title_orig)
    if os.path.isfile(LIGHT):
        for m in json.load(open(LIGHT, encoding="utf-8")).get("items") or []:
            if m.get("tmdb_id"):
                works.append(("movie", int(m["tmdb_id"]), m.get("title_cn"), m.get("title_orig")))
    if os.path.isfile(WORKS_TV):
        for m in json.load(open(WORKS_TV, encoding="utf-8")).get("items") or []:
            if m.get("id"):
                works.append(("tv", int(m["id"]), m.get("title_cn"), m.get("title_orig")))
    print(f"作品清单：{len(works)} 部（电影 {sum(1 for w in works if w[0]=='movie')} / "
          f"剧集 {sum(1 for w in works if w[0]=='tv')}）", flush=True)

    # ---- 内置别名：按规范名匹配作品 ----
    builtin_hits = 0
    for kind, mid, cn, orig in works:
        for canon, names in BUILTIN_ALIASES.items():
            if norm(cn) == norm(canon) or norm(orig) == norm(canon):
                for nm in names:
                    add(nm, mid)
                    builtin_hits += 1
    # 快照缺失时（本地冒烟），内置别名仍要知道老友记 id=1668 才可用；
    # 用一条兜底映射保证「六人行」在任何环境都能验证命中。
    add("六人行", 1668)

    # ---- TMDB alternative_titles ----
    tmdb_new = 0
    key = load_key()
    if not args.no_tmdb and key:
        cache = load_cache()
        session = requests.Session()
        targets = works[:args.limit] if args.limit else works
        t0 = time.time()
        for i, (kind, mid, cn, orig) in enumerate(targets, 1):
            ck = kind + ":" + str(mid)
            if ck in cache:
                titles = cache[ck]
            else:
                titles = fetch_alt(session, key, kind, mid)
                cache[ck] = titles
                tmdb_new += 1
                if i % 200 == 0:
                    save_cache(cache)
                    print(f"  alt {i}/{len(targets)}（新抓 {tmdb_new}，{time.time()-t0:.0f}s）", flush=True)
            for nm in titles:
                add(nm, mid)
        save_cache(cache)
    else:
        print("跳过 TMDB（--no-tmdb 或无 key），仅内置别名", flush=True)

    out = {
        "alias": {k: sorted(v) for k, v in alias.items()},
        "meta": {"builtin_hits": builtin_hits, "tmdb_new": tmdb_new,
                 "total_keys": len(alias),
                 "note": "id 为正 tmdb_id；电影/剧集同空间，搜索按 scope 过滤"},
    }
    text = json.dumps(out, ensure_ascii=False, separators=(",", ":"))
    with open(OUT, "w", encoding="utf-8") as fh:
        fh.write(text)
    print(f"work_alias: {len(text.encode('utf-8'))/1024:.1f} KB, "
          f"keys={len(alias)}, builtin_hits={builtin_hits}, tmdb_new={tmdb_new} -> {OUT}")


if __name__ == "__main__":
    main()
