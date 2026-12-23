#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""补跑产物独立复核（只读）：覆盖 392/392、与清单一一对应、大类0/枚举外0/JSON异常0、批间无重叠、净新增统计。"""
import os, sys, csv, glob, json, sqlite3

DATA = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
REV = os.path.join(DATA, "review")

# 合法词表（与 glm_sample_review.sanitize 一致）
BIG = set("喜剧 犯罪 动作 科幻 悬疑惊悚 恐怖 爱情 剧情 战争 历史 奇幻 动画 家庭 冒险 音乐歌舞 纪录片".split())
VALID_SUB = set("""黑色幽默 荒诞讽刺 闹剧恶搞 浪漫爱情喜剧 黑帮枭雄 推理破案 盗窃诈骗 警匪对决
功夫武侠 枪战火拼 追逐飙车 超英动作 硬核科幻 太空歌剧 赛博朋克 末日废土 时间旅行 本格推理 心理惊悚
密室困局 超自然灵异 血浆杀戮 心理恐怖 怪物僵尸 青春纯爱 都市爱情 悲恋虐心 爱情喜剧 现实主义 传记人物
家庭伦理 社会议题 战争史诗 战场写实 敌后谍战 历史正剧 古装传奇 历史人物 剑与魔法 神话志怪 现代奇幻
黑暗童话 日式剧场 欧美全家欢 国漫 艺术动画 亲子成长 合家欢 探险寻宝 生存冒险 音乐传记 歌舞爱情
纪实演出 自然地理 人文历史 社会纪实 人物传记""".split())
DIMS = {
    "节奏": set("快 张弛有度 慢热".split()),
    "基调": set("热血燃 温暖治愈 轻松幽默 冷峻严肃 黑暗压抑 悲情催泪".split()),
    "情绪反应": set("爽 紧张悬疑 恐惧惊悚 欢笑 感动 思考回味".split()),
    "场面": set("视效大片 动作武打 实景质感 室内戏剧 质朴小成本".split()),
    "叙事": set("线性流畅 多线群像 非线性烧脑 反转驱动 开放结局".split()),
    "深度": set("爆米花娱乐 均衡 作者表达".split()),
    "尺度": set("全龄安全 中等 成人向".split()),
}

def main():
    # 清单
    want = []
    with open(os.path.join(REV, "glm_gap_missing_ids.csv"), encoding="utf-8-sig") as f:
        for row in csv.DictReader(f):
            want.append(int(row["tmdb_id"]))
    want_set = set(want)

    # gap 产物
    files = sorted(glob.glob(os.path.join(REV, "glm_gap[AB]_n*.csv")))
    print("gap 产物文件:", [os.path.basename(x) for x in files])
    got = []
    per_file = {}
    bad_json = big_err = enum_err = 0
    dim_filled = {d: 0 for d in DIMS}
    for fp in files:
        ids = []
        with open(fp, encoding="utf-8-sig") as f:
            for row in csv.DictReader(f):
                tid = int(float(row["tmdb_id"]))
                ids.append(tid)
                try:
                    tags = json.loads(row["glm_tags"])
                except Exception:
                    bad_json += 1
                    continue
                for v in (tags.get("题材子类") or []):
                    if v in BIG: big_err += 1
                    if v not in VALID_SUB: enum_err += 1
                for d, legal in DIMS.items():
                    v = tags.get(d)
                    vals = v if isinstance(v, list) else ([v] if v is not None else [])
                    for x in vals:
                        if x not in legal: enum_err += 1
                    if vals: dim_filled[d] += 1
        per_file[os.path.basename(fp)] = ids
        got += ids

    got_set = set(got)
    print("\n=== 覆盖与对应 ===")
    print("清单:", len(want), "唯一", len(want_set))
    print("产出:", len(got), "唯一", len(got_set))
    print("缺失(清单有产出无):", len(want_set - got_set), sorted(want_set - got_set)[:20])
    print("多余(产出有清单无):", len(got_set - want_set))

    print("\n=== 批间重叠 ===")
    names = list(per_file)
    for i in range(len(names)):
        for j in range(i + 1, len(names)):
            ov = set(per_file[names[i]]) & set(per_file[names[j]])
            print(f"  {names[i]} ∩ {names[j]}: {len(ov)}")

    print("\n=== 质量 ===")
    print("JSON异常:", bad_json, "| 大类误用:", big_err, "| 枚举外:", enum_err)
    print("\n=== 7维净填充(产物中被填该维度的行数) ===")
    for d, c in dim_filled.items():
        print(f"  {d}: {c}")

    ok = (not (want_set - got_set) and not (got_set - want_set)
          and bad_json == 0 and big_err == 0 and enum_err == 0)
    print("\n结论:", "✅ 全部通过" if ok else "❌ 存在问题，见上")
    return 0 if ok else 1

if __name__ == "__main__":
    sys.exit(main())
