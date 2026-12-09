#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.7：账号偏好（推荐强度 / 已看显示）后端接口与推荐链路消费。"""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
P = os.path.join(ROOT, "yingju-demo", "cloud", "src", "worker_entry.py")
s = open(P, encoding="utf-8").read()

ANCHOR = """_WATCHED_READY = False
"""
NEW_FUNCS = '''_WATCHED_READY = False

_PREFS_READY = False


async def ensure_user_prefs_table(env):
    """账号偏好：rec_mode=strict|loose；hide_watched=0|1。"""
    global _PREFS_READY
    if _PREFS_READY:
        return
    try:
        await d1_run(env,
            "CREATE TABLE IF NOT EXISTS user_pref ("
            "user_id TEXT PRIMARY KEY, rec_mode TEXT DEFAULT 'loose', "
            "hide_watched INTEGER DEFAULT 0, updated_at TEXT DEFAULT (datetime('now')))")
        _PREFS_READY = True
    except Exception:
        pass


async def user_prefs(env, uid):
    out = {"rec_mode": "loose", "hide_watched": False}
    if not uid:
        return out
    await ensure_user_prefs_table(env)
    try:
        rows = await d1_all(env,
            "SELECT rec_mode, hide_watched FROM user_pref WHERE user_id=?", (uid,))
        if rows:
            out["rec_mode"] = "strict" if rows[0]["rec_mode"] == "strict" else "loose"
            out["hide_watched"] = bool(rows[0]["hide_watched"])
    except Exception:
        pass
    return out


async def save_user_prefs(env, b):
    """登录用户写入偏好；游客只回传默认值（不落库）。"""
    uid = await resolve_uid(env, b)
    if not uid:
        return J({"error": "缺少用户身份"}, 400)
    mode = "strict" if str((b or {}).get("rec_mode") or "") == "strict" else "loose"
    hide = 1 if (b or {}).get("hide_watched") else 0
    await ensure_user_prefs_table(env)
    try:
        await d1_run(env,
            "INSERT INTO user_pref(user_id,rec_mode,hide_watched,updated_at) VALUES(?,?,?,datetime('now')) "
            "ON CONFLICT(user_id) DO UPDATE SET rec_mode=excluded.rec_mode, "
            "hide_watched=excluded.hide_watched, updated_at=datetime('now')",
            (uid, mode, hide))
    except Exception as e:
        return J({"error": "偏好保存失败", "detail": str(e)[:80]}, 500)
    return J({"ok": True, "rec_mode": mode, "hide_watched": bool(hide)})
'''
assert ANCHOR in s
s = s.replace(ANCHOR, NEW_FUNCS, 1)

# 推荐链路：读取偏好；严格模式只保留命中喜欢题材/影人的作品；隐藏已看则排除 watched id。
OLD = '''    ctx = {"by_id": by_id, "graph": graph, "tags": tags or {}, "pools":
           [x for bucket in pools.values() for x in bucket],
           "th": graph.get("th") or {}, "name_idx": {n: i for i, n in enumerate(graph.get("pn") or [])},
           "hot_ids": hot_ids, "seeds": seed_talents}
'''
if OLD not in s:
    OLD = '''    ctx = {"by_id": by_id, "graph": graph, "tags": tags or {}, "pools":
           [x for bucket in pools.values() for x in bucket],
           "th": graph.get("th") or {}, "name_idx": {n: i for i, n in enumerate(graph.get("pn") or [])},
           "hot_ids": hot_ids, "seeds": seed_talents}
'''
assert OLD in s, "ctx anchor"
OLD = '''    ctx = {"by_id": by_id, "graph": graph, "tags": tags or {}, "pools":
           [x for bucket in pools.values() for x in bucket],
           "th": graph.get("th") or {}, "name_idx": {n: i for i, n in enumerate(graph.get("pn") or [])},
           "hot_ids": hot_ids, "seeds": seed_talents}'''
NEW = OLD + '''
    prefs = await user_prefs(env, uid)
    if prefs["hide_watched"] and uid:
        for w in await watched_of(env, uid):
            sig.excluded.add(int(w))
    if prefs["rec_mode"] == "strict":
        # 严格推荐：只保留与「喜欢的题材或影人」有交集的候选。
        # 题材来自偏好测试的 preferred_directions，影人来自偏好测试与详情页点心。
        liked_names = {str(x.get("name") or "").strip() for x in sig.people if x.get("name")}
        try:
            fav_people = json.loads((taste or {}).get("fav_people") or "[]")
            for x in fav_people:
                nm = (x.get("name") if isinstance(x, dict) else x)
                if nm:
                    liked_names.add(str(nm).strip())
        except Exception:
            pass
        try:
            extra = await d1_all(env, "SELECT name FROM person_like WHERE user_id=?", (uid,))
            for r in extra:
                if r.get("name"):
                    liked_names.add(str(r["name"]).strip())
        except Exception:
            pass
        pn = graph.get("pn") or []
        mp = graph.get("mp") or {}
        genres_liked = set(sig.genres)

        def strict_hit(mid):
            m = by_id.get(int(mid)) or {}
            gs = m.get("genres") or []
            if isinstance(gs, str):
                try:
                    gs = json.loads(gs)
                except Exception:
                    gs = []
            if genres_liked and set(gs) & genres_liked:
                return True
            idxs = mp.get(str(mid)) or mp.get(mid) or []
            for i in idxs:
                try:
                    if i < len(pn) and str(pn[i]).strip() in liked_names:
                        return True
                except Exception:
                    pass
            return False

        rig["items"] = [x for x in rig["items"] if strict_hit(x[0])]
        rig["nostalgia"] = []
        rig["meta"]["strict_mode"] = True
        rig["meta"]["liked_genres"] = sorted(genres_liked)[:12]
        rig["meta"]["liked_people"] = sorted(liked_names)[:12]'''
s = s.replace(OLD, NEW, 1)

# 路由：GET/POST /v1/user/prefs
OLD_ROUTE = '''        if path == "/v1/user/stats":
            return await user_stats(env, {"user_id": g("user_id"), "token": g("token")})'''
NEW_ROUTE = '''        if path == "/v1/user/prefs":
            uid = await resolve_uid(env, {"user_id": g("user_id"), "token": g("token")})
            return J(await user_prefs(env, uid))
        if method == "POST" and path == "/v1/user/prefs/update":
            return await save_user_prefs(env, to_py(await request.json()))
        if path == "/v1/user/stats":
            return await user_stats(env, {"user_id": g("user_id"), "token": g("token")})'''
assert OLD_ROUTE in s
s = s.replace(OLD_ROUTE, NEW_ROUTE, 1)

open(P, "w", encoding="utf-8", newline="").write(s)
print("patched", P, len(s))
