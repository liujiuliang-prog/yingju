# -*- coding: utf-8 -*-
"""
刻板印象标签分组 —— 用户 v3 思路
不再用脸相似度，改用「有共同人话标签就放一组，同组互为平替」。
所有判定只用 v2 数据里已有的客观字段（种族/性别/派别/外观/气质/生态/年代/幽默），
口音、具体语言无字段，用「作品圈」做代理并如实标注，不瞎猜。
"""
import json, csv, collections, os

BASE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(BASE, "output")
WS = "/workspace"

full = json.load(open(os.path.join(OUT, "talent_library_v2.json"), encoding="utf-8"))

# ---------- 1. 按人聚合所有切片的标签 ----------
people = []
for it in full["items"]:
    visual, vibe, eco, era, humor, anchors, ats = set(), set(), set(), set(), set(), set(), set()
    for ph in it.get("phases", []):
        tg = ph.get("tags", {})
        visual |= set(tg.get("visual", []))
        vibe   |= set(tg.get("vibe", []))
        eco    |= set(tg.get("eco", []))
        era    |= set(tg.get("era", []))
        humor  |= set(tg.get("humor", []))
        if ph.get("emotional_anchor"):
            anchors.add(ph["emotional_anchor"])
        if ph.get("actor_type"):
            ats.add(ph["actor_type"])
    if ats == {"CHAMELEON"}:
        camp = "实力派(戏骨)"
    elif ats == {"FIXED"}:
        camp = "偶像派"
    elif ats:
        camp = "混合派"
    else:
        camp = "未知"
    # 作品圈（语言代理，按优先级取主圈）
    if "Era_HKClassic" in era:
        circle = "粤语/繁中圈(港片)"
    elif "Era_CNMainland" in era:
        circle = "简中圈(大陆)"
    elif "Era_HollywoodNew" in era or "Era_HollywoodOld" in era:
        circle = "英语圈(好莱坞)"
    elif "Era_EuroIndie" in era:
        circle = "欧洲圈"
    elif it.get("race") == "EastAsian":
        circle = "东亚圈(未细分语种)"
    else:
        circle = "其他"
    people.append({
        "id": it.get("talent_id"), "name": it["name"],
        "g": it.get("gender"), "race": it.get("race"), "camp": camp,
        "visual": visual, "vibe": vibe, "eco": eco, "era": era,
        "humor": humor, "anchor": anchors, "circle": circle,
    })

# 打印 anchor 全集供核对
print("anchor 全集:", sorted({a for p in people for a in p["anchor"]}))

# ---------- 2. 刻板印象组规则 ----------
RACE_CN = {"Black": "黑人", "White": "白人", "EastAsian": "东亚人", "SSEA": "东南亚人", "Latino": "拉丁裔", "Other": "其他"}

def male(p): return p["g"] == "male"
def female(p): return p["g"] == "female"

GROUPS = [
    ("charm_gentleman", "魅力老绅士（迷人老白男）",
     lambda p: p["race"] == "White" and male(p) and bool(p["visual"] & {"Visual_Mature", "Visual_Classic", "Visual_Striking"})
               and bool(p["vibe"] & {"Vibe_Charming", "Vibe_IdealPartner"}) and bool(p["eco"] & {"Status_Award", "Status_BoxOffice"}),
     "白人男 + 成熟/古典/惊艳外观 + 魅力/理想伴侣气质 + 获奖或票房身份 → 布鲁斯南/肖恩·康纳利/乔治·克鲁尼"),
    ("black_star", "黑人影星",
     lambda p: p["race"] == "Black",
     "种族=Black（口音数据缺失，无法按‘标准英语口音’细筛）→ 摩根·弗里曼/丹泽尔·华盛顿/威尔·史密斯"),
    ("hardman", "硬汉动作派",
     lambda p: male(p) and "Visual_Rugged" in p["visual"] and "Status_BoxOffice" in p["eco"],
     "男性 + 硬朗粗粝外观 + 票房身份 → 史泰龙/成龙/丹泽尔"),
    ("character_actor", "老戏骨实力派",
     lambda p: p["camp"] == "实力派(戏骨)" and "Visual_Mature" in p["visual"] and "Status_Award" in p["eco"],
     "实力派(变色龙) + 成熟外观 + 获奖身份 → 演技挂老戏骨"),
    ("comedian", "喜剧人",
     lambda p: bool(p["humor"]),
     "带任一幽默标签(机智/自嘲/肢体) → 徐峥/周星驰/成龙/吴孟达"),
    ("slapstick", "肢体喜剧人",
     lambda p: "Humor_Physical" in p["humor"],
     "肢体喜剧标签 → 周星驰式无厘头"),
    ("selfdep", "自嘲型谐星",
     lambda p: "Humor_SelfDep" in p["humor"],
     "自嘲幽默标签 → 徐峥式自嘲"),
    ("muse_goddess", "国民女神/缪斯",
     lambda p: female(p) and "Visual_Classic" in p["visual"]
               and ("Status_Muse" in p["eco"] or "Vibe_Queen" in p["vibe"]),
     "女性 + 古典端正外观 + 缪斯/女王气质 → 刘亦菲式国民女神"),
    ("sweet_flower", "甜心小花（四小花旦候选）",
     lambda p: female(p) and bool(p["visual"] & {"Visual_Sweet", "Visual_Glamour", "Visual_Classic"}) and "Eco_Idol" in p["eco"],
     "年轻女 + 甜美/明艳/古典外观 + 偶像身份；再按‘简中圈’筛即得四小花旦候选 → 杨幂/赵丽颖/唐嫣/刘亦菲"),
    ("idol_star", "偶像小生/少女偶像",
     lambda p: male(p) and "Eco_Idol" in p["eco"] and bool(p["visual"] & {"Visual_Soft", "Visual_Cool"}),
     "男性 + 偶像身份 + 柔和/冷峻外观 → 木村拓哉/山下智久/鹿晗"),
    ("melancholy_artist", "忧郁文艺男",
     lambda p: male(p) and "Visual_Soft" in p["visual"] and "Vibe_Gloomy" in p["vibe"],
     "男性 + 柔和外观 + 忧郁气质 → 清冷忧郁系（弃用已塌陷的 Melancholy 锚，改窄判据）"),
    ("rebel", "叛逆不羁",
     lambda p: "Vibe_Rebel" in p["vibe"],
     "叛逆气质标签 → 反叛型角色专业户"),
    ("sensual", "性感符号",
     lambda p: "Vibe_Sensual" in p["vibe"],
     "性感气质标签 → 性感路线"),
    ("award_actress", "实力女星/影后",
     lambda p: female(p) and "Status_Award" in p["eco"] and p["camp"] == "实力派(戏骨)",
     "女性 + 获奖身份 + 实力派 → 影后挂"),
]

# 打标
for p in people:
    p["groups"] = []
    for key, name, fn, why in GROUPS:
        try:
            hit = fn(p)
        except Exception:
            hit = False
        if hit:
            p["groups"].append(key)

group_meta = {k: {"name": n, "why": w} for k, n, w, why in GROUPS}
members = collections.defaultdict(list)
for p in people:
    for k in p["groups"]:
        members[k].append(p["name"])

# ---------- 3. 输出 CSV ----------
def wcsv(path, header, rows):
    with open(path, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f); w.writerow(header); w.writerows(rows)

# 组总览
rows = []
for k, name, fn, why in GROUPS:
    mem = members[k]
    rows.append([name, len(mem), why, " / ".join(mem)])
wcsv(os.path.join(WS, "刻板印象平替_组总览.csv"),
     ["刻板印象组", "人数", "判定依据(人话)", "成员名单"], rows)

# 艺人明细：每人列出所属组 + 每组同组平替
rows = []
for p in sorted(people, key=lambda x: (x["name"])):
    glabels = "；".join(group_meta[k]["name"] for k in p["groups"]) or "（未命中任何刻板印象组）"
    subs = []
    for k in p["groups"]:
        others = [m for m in members[k] if m != p["name"]]
        subs.append(f"【{group_meta[k]['name']}】" + ("、".join(others[:8]) + ("…" if len(others) > 8 else "") if others else "（仅此人）"))
    rows.append([p["name"], RACE_CN.get(p["race"], p["race"]), "男" if p["g"] == "male" else ("女" if p["g"] == "female" else "未知"),
                 p["camp"], p["circle"], glabels, " ｜ ".join(subs) if subs else "—"])
wcsv(os.path.join(WS, "刻板印象平替_艺人明细.csv"),
     ["艺人", "种族", "性别", "派别", "作品圈(语言代理)", "所属刻板印象组", "各组同组平替"], rows)

# 展平表：便于按组/圈筛选
rows = []
for p in people:
    for k in p["groups"]:
        rows.append([p["name"], group_meta[k]["name"], len(members[k]),
                     RACE_CN.get(p["race"], p["race"]),
                     "男" if p["g"] == "male" else ("女" if p["g"] == "female" else "未知"),
                     p["camp"], p["circle"]])
wcsv(os.path.join(WS, "刻板印象平替_按标签筛选.csv"),
     ["艺人", "刻板印象组", "同组人数", "种族", "性别", "派别", "作品圈(语言代理)"], rows)

# ---------- 4. JSON 供 HTML ----------
payload = {
    "meta": {"count": len(people), "note": "刻板印象标签分组；口音/具体语言无字段，作品圈为代理"},
    "groups": [{"key": k, "name": n, "why": why, "members": members[k]} for k, n, fn, why in GROUPS],
    "people": [{"name": p["name"], "groups": [group_meta[k]["name"] for k in p["groups"]],
                "circle": p["circle"], "race": RACE_CN.get(p["race"], p["race"]),
                "camp": p["camp"]} for p in people],
}
json.dump(payload, open(os.path.join(OUT, "stereotype_groups.json"), "w", encoding="utf-8"), ensure_ascii=False)

# ---------- 5. 摘要 ----------
print("\n=== 各组人数 ===")
for k, name, fn, why in GROUPS:
    print(f"  {name}: {len(members[k])}")
covered = sum(1 for p in people if p["groups"])
print(f"\n覆盖艺人: {covered}/{len(people)}；未命中: {len(people)-covered}")
for t in ["摩根·弗里曼", "丹泽尔·华盛顿", "威尔·史密斯", "皮尔斯·布鲁斯南", "肖恩·康纳利", "乔治·克鲁尼", "赵丽颖", "唐嫣", "周星驰"]:
    p = next((x for x in people if x["name"] == t), None)
    if p:
        print(f"  例 {t}: {[group_meta[k]['name'] for k in p['groups']]}")
print("\nCSV 已写入 /workspace/")
