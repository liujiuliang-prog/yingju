#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.4 后端新增：
1) /v1/talents/seed  —— 种子库 951 人精简名单（名字->role/level），供详情演职员显示心形。
2) /v1/taste/like-person —— 登录用户点心影人，增补/移除 user_taste_profile 的 actors/directors 并即时派生 user_taste。
不改动既有 save_taste_profile 流程。
"""
import io

P = "yingju-demo/cloud/src/worker_entry.py"
s = io.open(P, encoding="utf-8").read()

# ---------- 1. 新增两个函数，插在 get_taste_profile 之后 ----------
anchor = '''    return J({"profile": data, "updated_at": rows[0].get("updated_at") or ""})


async def cold_options(env, lang="zh"):'''
assert anchor in s, "anchor get_taste_profile not found"

new_funcs = '''    return J({"profile": data, "updated_at": rows[0].get("updated_at") or ""})


# ------------------------------------------------------------------ 演职员喜欢（v0.8.4）
async def seed_talents_list(env):
    """种子库精简名单：名字 -> {role, level}。只回名字/角色/等级，约 30KB，供详情演职员判断是否显示心形。"""
    talents = (await kv_json(env, "seed_talents")).get("talents") or {}
    out = {name: {"r": v.get("role"), "l": v.get("level")} for name, v in talents.items()}
    return J({"total": len(out), "talents": out, "version": (await kv_json(env, "seed_talents")).get("meta", {}).get("version", "")})


async def taste_like_person(env, b):
    """详情演职员「喜欢就点心」：写显式偏好档案(user_taste_profile)的 actors/directors，
    并即时派生 user_taste(L3)，与偏好测试「说出口的喜欢」同源。取消喜欢则移除。
    影人以名字为标识（详情接口只回名字，无人物 id），拒绝空名与超长文本。"""
    token = str((b or {}).get("token") or "")
    r = await session_user(env, token)
    if not r:
        return J({"error": "请先登录后再评价影人"}, 401)
    name = str((b or {}).get("name") or "").strip()[:80]
    role = str((b or {}).get("role") or "actor")
    action = str((b or {}).get("action") or "like")
    if not name:
        return J({"error": "缺少影人姓名"}, 400)
    if role not in ("actor", "director"):
        role = "actor"
    like = (action == "like")
    uid = r["id"]

    await ensure_taste_profile_table(env)
    rows = await d1_all(env, "SELECT data FROM user_taste_profile WHERE user_id=?", (uid,))
    p = None
    if rows:
        try:
            p = json.loads(rows[0].get("data") or "null")
        except Exception:
            p = None
    if not isinstance(p, dict):
        # 未做过偏好测试的用户：仅带影人喜欢的极小档案；demographics 留空不伪造。
        p = {"profile_version": "taste_v1_1",
             "demographics": {"age_band": "", "gender": "undisclosed"},
             "spoken_likes": {"movies": [], "series": [], "actors": [], "directors": []},
             "preferred_directions": {"genres": [], "countries": []},
             "guess_feedback": [], "excluded_ids": [], "session_meta": {}}
    spoken = p.setdefault("spoken_likes", {})
    key = "actors" if role == "actor" else "directors"
    arr = spoken.setdefault(key, [])
    if not isinstance(arr, list):
        arr = []
    arr = [x for x in arr if isinstance(x, dict) and str(x.get("name") or x.get("id") or "") != name]
    if like:
        arr.append({"id": name, "name": name, "coverage": None})
    spoken[key] = arr[:100]
    p["spoken_likes"] = spoken

    await d1_run(env,
        "INSERT INTO user_taste_profile(user_id,profile_version,data,updated_at) "
        "VALUES(?,?,?,datetime('now')) ON CONFLICT(user_id) DO UPDATE SET "
        "profile_version=excluded.profile_version, data=excluded.data, "
        "updated_at=datetime('now')",
        (uid, "taste_v1_1", json.dumps(p, ensure_ascii=False)))
    await _sync_user_taste_from_profile(env, uid, p)
    return J({"ok": True, "name": name, "role": role, "liked": like,
              "count": len(spoken[key]), "total_people": len(spoken.get("actors", [])) + len(spoken.get("directors", []))})


async def cold_options(env, lang="zh"):'''
s = s.replace(anchor, new_funcs, 1)

# ---------- 2. 路由注册 ----------
route_anchor = '''        if method == "GET" and path == "/v1/taste/profile":
            return await get_taste_profile(env, {"token": g("token", "")})'''
assert route_anchor in s, "route anchor not found"
route_new = '''        if method == "GET" and path == "/v1/taste/profile":
            return await get_taste_profile(env, {"token": g("token", "")})
        if path == "/v1/talents/seed":
            return await seed_talents_list(env)
        if method == "POST" and path == "/v1/taste/like-person":
            return await taste_like_person(env, to_py(await request.json()))'''
s = s.replace(route_anchor, route_new, 1)

io.open(P, "w", encoding="utf-8").write(s)
print("patched worker_entry.py: +seed_talents_list, +taste_like_person, +2 routes")
