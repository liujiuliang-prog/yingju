# -*- coding: utf-8 -*-
"""2.62-39c 续：卡片分片改「预取 + 同步查」，避免协程在同步 rank 中被调用。"""
import io
import os

P = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..",
                                 "yingju-demo", "cloud", "src", "worker_entry.py"))
src = io.open(P, "r", encoding="utf-8").read()

old_h = '''async def _light_card_row(env, tid):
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
        return _light_card_row(self.env, tid)'''
new_h = '''def _light_card_row_sync(tid):
    h = abs(int(tid)) % LIGHT_IDX_SHARDS
    rows = _LIGHT_CARD_CACHE.get(h)
    return rows.get(int(tid)) if rows is not None else None


async def _prefetch_light_cards(env, tids):
    hs = sorted({abs(int(t)) % LIGHT_IDX_SHARDS for t in tids if t})
    for h in hs:
        if h in _LIGHT_CARD_CACHE:
            continue
        try:
            raw = to_py(await env.KV.get("light_card_%d" % h, "text"))
        except Exception:
            continue
        if not raw:
            continue
        rows = {int(r[0]): r for r in ((json.loads(raw) or {}).get("rows") or [])}
        if len(_LIGHT_CARD_CACHE) >= 16:
            _LIGHT_CARD_CACHE.pop(next(iter(_LIGHT_CARD_CACHE)))
        _LIGHT_CARD_CACHE[h] = rows


class _LightCardIndex:
    __slots__ = ()

    def get(self, tid):
        return _light_card_row_sync(tid)'''
assert old_h in src
src = src.replace(old_h, new_h, 1)

src = src.replace('self.idx = _LightCardIndex(env)', 'self.idx = _LightCardIndex()', 1)

old_people = '''    if ql:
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
                break'''
new_people = '''    if ql:
        pm = []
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
                pm.append((name, role, mid))
            if len(pm) >= limit:
                break
        if idx is not None:
            await _prefetch_light_cards(env, [x[2] for x in pm])
        for name, role, mid in pm:
            mrow = by_id.idx.get(mid)
            if mrow is None:
                continue
            hits.append({**brief(_slim_row_to_m(mrow)), "who": role + " · " + name})
            if len(hits) >= limit:
                break'''
assert old_people in src
src = src.replace(old_people, new_people, 1)

src = src.replace('                cd = to_py(await (await fetch(cu)).json())\n                for x in (cd.get("cast") or [])[:limit]:',
                  '                cd = to_py(await (await fetch(cu)).json())\n                if idx is not None:\n                    await _prefetch_light_cards(env, [int(x.get("id") or 0) for x in (cd.get("cast") or [])[:limit]])\n                for x in (cd.get("cast") or [])[:limit]:', 1)

old_rank = '''    def _hit_to_m(r):
        if idx is not None:
            card = _light_card_row(env, r[0])
            return _slim_row_to_m(card) if card is not None else None
        return _slim_row_to_m(r)
    rank = lambda rs: sorted((m for m in (_hit_to_m(r) for r in rs) if m is not None),
                             key=lambda m: (-(m.get("_score") or 0),
                                            -(m.get("vote_count") or 0)))[:limit]
    exact_out = [brief(m, dn, lang) for m in rank(exact_rows)]'''
new_rank = '''    def _rank_ids(rs):
        return sorted(rs, key=lambda r: (-(r[1] or 0), -(r[2] or 0)))[:limit] if idx is not None else \\
            sorted(rs, key=lambda r: (-(r.get("_score") or 0), -(r.get("vote_count") or 0)))[:limit]

    top_exact, top_title = _rank_ids(exact_rows), _rank_ids(title_rows)
    if idx is not None:
        await _prefetch_light_cards(env, [r[0] for r in top_exact + top_title])

    def rank(rs):
        out_m = []
        for r in rs:
            row = _light_card_row_sync(r[0]) if idx is not None else r
            if row is not None:
                out_m.append(_slim_row_to_m(row))
        return out_m
    exact_out = [brief(m, dn, lang) for m in rank(top_exact)]'''
assert old_rank in src
src = src.replace(old_rank, new_rank, 1)
src = src.replace('title_out = [brief(m, dn, lang) for m in rank(title_rows)]',
                  'title_out = [brief(m, dn, lang) for m in rank(top_title)]', 1)

src = src.replace('            data = to_py(await resp.json())\n            for x in (data.get("results") or []):',
                  '            data = to_py(await resp.json())\n            if idx is not None:\n                await _prefetch_light_cards(env, [int(x.get("id") or 0) for x in (data.get("results") or [])])\n            for x in (data.get("results") or []):', 1)

src = src.replace('sorted(rs, key=lambda r: (-(r.get("_score") or 0), -(r.get("vote_count") or 0)))[:limit]',
                  'sorted(rs, key=lambda r: (-(r[14] or 0), -(r[6] or 0)))[:limit]', 1)

io.open(P, "w", encoding="utf-8", newline="\r\n").write(src)
print("PATCHED2")
