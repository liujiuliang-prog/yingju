# -*- coding: utf-8 -*-
"""2.62-19b：把 worker_entry.py 的搜索路径切到 slim 快照（light_slim_* + people_slim）。"""
import io
import os

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
P = os.path.join(ROOT, "yingju-demo", "cloud", "src", "worker_entry.py")
src = io.open(P, encoding="utf-8").read()

# ---------- 1) 替换旧助手（_search_name_index / _search_people_index）为 slim 助手 ----------
start = src.index("async def _search_name_index(env):")
end = src.index("def _works_title_rows(d):")
new_helpers = '''# 2.62-19b：slim 快照（数据侧 _build_search_slim.py 生成，KV 直读）。电影搜索只需卡片字段
# 与归一化片名，不需要整份 light(10.6MB→解析约 47MB)、index(4.5MB→32MB)、people(4MB→39MB)。
SLIM_KEYS = {"zh": "light_slim", "hant": "light_slim_hant", "en": "light_slim_en",
             "ja": "light_slim_ja", "ko": "light_slim_ko"}
SLIM_FIELDS = ("tmdb_id", "title_cn", "title_orig", "year", "domain", "vote_avg", "vote_count",
               "douban_score", "poster_path", "_gs", "runtime", "region", "countries",
               "lang_tags", "_score", "_n_cn", "_n_orig")


def _slim_row_to_m(row):
    """slim 数组行 → 与 light item 兼容的字典（brief/unified_score 直接可用）。"""
    return {"tmdb_id": row[0], "title_cn": row[1], "title_orig": row[2], "year": row[3],
            "domain": row[4], "vote_avg": row[5], "vote_count": row[6], "douban_score": row[7],
            "poster_path": row[8], "_gs": row[9], "runtime": row[10], "region": row[11],
            "countries": row[12], "lang_tags": row[13], "_score": row[14],
            "_n_cn": row[15], "_n_orig": row[16]}


class _SlimMap:
    """tmdb_id → slim 行的只读映射；取用时才转字典，避免为 2 万多条建整份 dict。"""
    __slots__ = ("rows", "idx")

    def __init__(self, rows):
        self.rows = rows
        self.idx = {r[0]: r for r in rows}

    def __contains__(self, k):
        return k in self.idx

    def __len__(self):
        return len(self.idx)

    def __getitem__(self, k):
        return _slim_row_to_m(self.idx[k])

    def get(self, k, default=None):
        r = self.idx.get(k)
        return _slim_row_to_m(r) if r is not None else default


async def _slim_ctx(env, lang="zh"):
    """2.62-19b：电影搜索上下文=(rows, _SlimMap)。KV 缺 slim 键时回退旧 light 快照派生。"""
    code = LANG_KEY.get(lang or "zh", "zh")
    ck = "_mslim_" + code
    if ck in CACHE:
        return CACHE[ck]
    key = SLIM_KEYS.get(code) or "light_slim"
    rows = None
    try:
        raw = to_py(await env.KV.get(key, "text"))
        if raw:
            d = json.loads(raw)
            if isinstance(d, dict) and isinstance(d.get("rows"), list):
                rows = d["rows"]
    except Exception:
        rows = None
    if rows is None:
        light = await kv_json(env, snap("light", lang))
        rows = [[m.get(k) for k in SLIM_FIELDS] for m in (light.get("items") or [])]
    out = (rows, _SlimMap(rows))
    CACHE[ck] = out
    return out


async def _people_slim(env):
    """2.62-19b：影人→作品 紧凑行 name_lower\\tname\\trole\\tids，逐行按需匹配，不解析 people 大字典。"""
    if "_people_slim" in CACHE:
        return CACHE["_people_slim"]
    try:
        raw = to_py(await env.KV.get("people_slim", "text"))
    except Exception:
        raw = ""
    lines = raw.split("\\n") if raw else []
    CACHE["_people_slim"] = lines
    return lines


'''
src = src[:start] + new_helpers + src[end:]

# ---------- 2) 替换 search() ----------
s0 = src.index("async def search(env, q, limit=24, offset=0, lang=\"zh\", _shared=None):")
s1 = src.index("async def unified_search(env, q, limit=24, offset=0, lang=\"zh\"):")
new_search = '''async def search(env, q, limit=24, offset=0, lang="zh", _shared=None):
    shared = _shared if _shared is not None else {}
    deadline = shared.get("deadline")
    if deadline is None:
        deadline = _time.time() + SEARCH_BUDGET_S
        shared["deadline"] = deadline
    # 2.62-19b：只读 slim 紧凑表（约 3.5MB JSON / 解析约 27MB），不再解析 light/index/people
    # 大快照；原先 index 精确/前缀查表改为对归一化片名扫一遍（含大陆隐藏占位判定）。
    rows, by_id = await _slim_ctx(env, lang)
    meta = await kv_json(env, "meta")
    dn = domain_names(meta)
    qq, ql = norm(q), q.strip().lower()
    aids = shared.get("aids")
    if aids is None:
        aids = await alias_ids(env, q)
        shared["aids"] = aids
    exact_rows, title_rows, blocked_hits = [], [], []
    seen_ids = set()
    if qq:
        allow_title = len(qq) >= 2
        for row in rows:
            tid = row[0]
            is_exact = qq == row[15] or qq == row[16] or tid in aids
            if not is_exact and not (allow_title and (qq in row[15] or qq in row[16])):
                continue
            if _cn_hidden(tid):
                if tid not in seen_ids:
                    seen_ids.add(tid)
                    blocked_hits.append(blocked_card(tid))
                continue
            if tid in seen_ids:
                continue
            seen_ids.add(tid)
            if is_exact:
                exact_rows.append(row)
            else:
                title_rows.append(row)
    key = await tmdb_key(env)
    hits = []
    # 2.62-19b：people_slim 逐行匹配（name_lower 含查询词 → 取其作品卡片）
    if ql:
        for ln in await _people_slim(env):
            tab = ln.find("\\t")
            if tab <= 0 or ql not in ln[:tab]:
                continue
            parts = ln.split("\\t")
            if len(parts) < 4:
                continue
            name, role, mids = parts[1], parts[2], parts[3]
            for sid in mids.split(",")[:limit]:
                try:
                    mid = int(sid)
                except ValueError:
                    continue
                mrow = by_id.idx.get(mid)
                if mrow is None:
                    continue
                hits.append({**brief(_slim_row_to_m(mrow)), "who": role + " · " + name})
            if len(hits) >= limit:
                break
    # 演职员名搜索走 TMDB 全网库：低分烂片在本地库被评分准入过滤后，仍应能通过演员名找到。
    # 只取前 2 个匹配演员的作品，CPU/延迟可控；失败静默降级为本地结果。
    # 人物本体（可点开简介）走独立 /v1/person/search，不进本函数，避免 scope=all 四路并发 CPU 超限。
    if key and q and len(hits) < limit and _time.time() <= deadline:
        try:
            pu = ("https://api.themoviedb.org/3/search/person?api_key=" + key +
                  "&language=" + TMDB_LANG.get(lang, "zh-CN") + "&query=" + quote(q) + "&page=1")
            pd = to_py(await (await fetch(pu)).json())
            for person in (pd.get("results") or [])[:2]:
                if _time.time() > deadline:
                    break
                pname, pid = person.get("name") or "", person.get("id")
                if not pid:
                    continue
                cu = ("https://api.themoviedb.org/3/person/" + str(pid) + "/movie_credits?api_key=" + key +
                      "&language=" + TMDB_LANG.get(lang, "zh-CN"))
                cd = to_py(await (await fetch(cu)).json())
                for x in (cd.get("cast") or [])[:limit]:
                    b = tmdb_brief(x, by_id, dn)
                    b["who"] = "演员 · " + pname
                    hits.append(b)
                if len(hits) >= limit:
                    break
        except Exception:
            pass
    rank = lambda rs: sorted((_slim_row_to_m(r) for r in rs),
                             key=lambda m: (-(m.get("_score") or 0),
                                            -(m.get("vote_count") or 0)))[:limit]
    exact_out = [brief(m, dn, lang) for m in rank(exact_rows)]
    # 大陆合规占位：合并进精确命中结果（去重），排在真实命中之后
    _seen_exact = {int(m["id"]) for m in exact_out}
    for b in blocked_hits:
        if int(b["id"]) not in _seen_exact:
            exact_out.append(b)
            _seen_exact.add(int(b["id"]))
    title_out = [brief(m, dn, lang) for m in rank(title_rows)]

    # 全网实时片名搜索：TMDB（豆瓣无公开搜索 API，豆瓣片库由本地快照提供）
    web, has_more, page = [], False, 1
    if key and q and _time.time() <= deadline:
        page = offset // 20 + 1
        try:
            url = ("https://api.themoviedb.org/3/search/movie?api_key=" + key +
                   "&language=" + TMDB_LANG.get(lang, "zh-CN") + "&query=" + quote(q) + "&page=" + str(page))
            resp = await fetch(url)
            data = to_py(await resp.json())
            for x in (data.get("results") or []):
                web.append(tmdb_brief(x, by_id, dn))
            has_more = page < (data.get("total_pages") or 1)
        except Exception:
            web = []
    seen = {m["id"] for m in exact_out + title_out}
    related = []
    for m in web:
        if m["id"] in seen:
            continue
        seen.add(m["id"])
        # 只有片名确实包含查询词（或其子集互为子串）才算"片名相关"；
        # TMDB 返回的相似类型片一律进"相关推荐"，不作为匹配结果，避免误选。
        cand = norm(m.get("title") or "") + "|" + norm(m.get("title_orig") or "")
        # 查询词必须是候选片名的子串（用户输"无间道"可命中"无间道风云"）；
        # 反过来查询词的前缀命中候选（输"无间道风云"命中"无间道"）不算匹配，
        # 否则相似片会被误当成选中项——这正是无间道风云国别投诉的根因。
        if qq in cand or m["id"] in aids:
            title_out.append(m)
        else:
            related.append(m)
    return {"exact": exact_out, "title": title_out, "related": related[:limit],
            "people": hits[:limit],
            "keyword": [], "query": q, "has_more": has_more or offset + limit < len(title_rows),
            "next_offset": offset + limit, "total": len(exact_out) + len(title_out) + len(hits),
            "source": "tmdb+local" if key else "local"}


'''
src = src[:s0] + new_search + src[s1:]

io.open(P, "w", encoding="utf-8", newline="\r\n").write(src)
print("patched ok", len(src))
