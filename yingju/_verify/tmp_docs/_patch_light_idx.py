# -*- coding: utf-8 -*-
"""2.62-39c：search() 改读 light_idx + light_card_* 分片，回退 _slim_ctx。"""
import io
import os

P = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..",
                                 "yingju-demo", "cloud", "src", "worker_entry.py"))
src = io.open(P, "r", encoding="utf-8").read()

HELPERS = '''# 2.62-39c：电影搜索专用「标题索引 + 按 id 分片详情」，避免 light_slim(~27MB) 与
# 其它端点已常驻的大快照叠加触发 1102。索引 1.13MB，详情分片最大 0.14MB，LRU 4 片。
LIGHT_IDX_SHARDS = 32
_LIGHT_CARD_CACHE = {}


async def _light_idx_rows(env):
    ent = CACHE.get("_light_idx_rows")
    if ent is not None:
        return ent
    try:
        raw = to_py(await env.KV.get("light_idx", "text"))
        if raw:
            rows = (json.loads(raw) or {}).get("rows") or []
            if rows:
                CACHE["_light_idx_rows"] = rows
                return rows
    except Exception:
        pass
    return None


async def _light_card_row(env, tid):
    h = abs(int(tid)) % LIGHT_IDX_SHARDS
    rows = _LIGHT_CARD_CACHE.get(h)
    if rows is None:
        raw = to_py(await env.KV.get("light_card_%d" % h, "text"))
        if not raw:
            return None
        rows = {int(r[0]): r for r in ((json.loads(raw) or {}).get("rows") or [])}
        if len(_LIGHT_CARD_CACHE) >= 4:
            _LIGHT_CARD_CACHE.pop(next(iter(_LIGHT_CARD_CACHE)))
        _LIGHT_CARD_CACHE[h] = rows
    return rows.get(int(tid))


class _LightCardIndex:
    __slots__ = ("env",)

    def __init__(self, env):
        self.env = env

    def get(self, tid):
        return _light_card_row(self.env, tid)


class _LightMapView:
    """与 _SlimMap 同接口，但按 tid 惰性读分片，不整份常驻 21,610 行。"""
    __slots__ = ("idx",)

    def __init__(self, env):
        self.idx = _LightCardIndex(env)

    def __contains__(self, k):
        return self.idx.get(k) is not None

    def __getitem__(self, k):
        r = self.idx.get(k)
        return _slim_row_to_m(r) if r is not None else None

    def get(self, k, default=None):
        r = self.idx.get(k)
        return _slim_row_to_m(r) if r is not None else default


'''
anchor = "async def _people_slim(env):"
assert anchor in src
if "_light_idx_rows" not in src:
    src = src.replace(anchor, HELPERS + anchor, 1)

old1 = '''    # 2.62-19b：只读 slim 紧凑表（约 3.5MB JSON / 解析约 27MB），不再解析 light/index/people
    # 大快照；原先 index 精确/前缀查表改为对归一化片名扫一遍（含大陆隐藏占位判定）。
    rows, by_id = await _slim_ctx(env, lang)'''
new1 = '''    # 2.62-39c：优先读 1.13MB 标题索引 + 命中详情分片；缺键回退 2.62-19b slim 紧凑表。
    idx = await _light_idx_rows(env)
    if idx is not None:
        rows, by_id = [], _LightMapView(env)
    else:
        rows, by_id = await _slim_ctx(env, lang)'''
assert old1 in src
src = src.replace(old1, new1, 1)

old2 = '''    if qq:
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
                title_rows.append(row)'''
new2 = '''    if qq:
        allow_title = len(qq) >= 2
        if idx is not None:
            for r in idx:
                tid, ncn, norg, sc, vc = r[0], r[1] or "", r[2] or "", r[3] or 0, r[4] or 0
                is_exact = qq == ncn or qq == norg or tid in aids
                if not is_exact and not (allow_title and (qq in ncn or qq in norg)):
                    continue
                if _cn_hidden(tid):
                    if tid not in seen_ids:
                        seen_ids.add(tid)
                        blocked_hits.append(blocked_card(tid))
                    continue
                if tid in seen_ids:
                    continue
                seen_ids.add(tid)
                (exact_rows if is_exact else title_rows).append((tid, sc, vc))
        else:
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
                    title_rows.append(row)'''
assert old2 in src
src = src.replace(old2, new2, 1)

old3 = '''    rank = lambda rs: sorted((_slim_row_to_m(r) for r in rs),
                             key=lambda m: (-(m.get("_score") or 0),
                                            -(m.get("vote_count") or 0)))[:limit]'''
new3 = '''    def _hit_to_m(r):
        if idx is not None:
            card = _light_card_row(env, r[0])
            return _slim_row_to_m(card) if card is not None else None
        return _slim_row_to_m(r)
    rank = lambda rs: sorted((m for m in (_hit_to_m(r) for r in rs) if m is not None),
                             key=lambda m: (-(m.get("_score") or 0),
                                            -(m.get("vote_count") or 0)))[:limit]'''
assert old3 in src
src = src.replace(old3, new3, 1)

io.open(P, "w", encoding="utf-8", newline="\r\n").write(src)
print("PATCHED", P)
