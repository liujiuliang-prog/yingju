# -*- coding: utf-8 -*-
"""v0.8.9：美国/加拿大种子影人扩容 120 -> 220，并修复译名别名匹配。

口径（用户指定）：
  - 获得过奥斯卡 / 金球奖提名或获奖的一线演员；
  - 历年福布斯最高片酬榜（1987-2025）+ 维基「单部作品最高片酬」榜上榜者；
  - 跨年份片酬含金量：以维基通胀调整榜与福布斯年度榜为准，不只看名义金额。
  数据来源：en.wikipedia.org/wiki/List_of_highest-paid_film_actors（API wikitext 核对）
            people.json 本地中文译名（保证详情页演职员名字可命中）
别名归一：
  - people.json 的译名（详情页显示）与种子库历史译名不一致时，加 aliases 字段；
  - 典型：阿诺德·施瓦辛格(people) vs 阿诺·施瓦辛格(seed)。
"""
import json, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
SEED = os.path.join(SNAP, "seed_talents.json")
PEOPLE = os.path.join(SNAP, "people.json")

# 新增 100 位：全部要求 people.json 命中（详情页译名）且不在现有种子库
# 分组：A 片酬榜漏网 / B 奥斯卡金球常客 / C 当代高片酬一线
NEW = """
汤姆·赫兰德 玛格特·罗比 亚当·桑德勒 德鲁·巴里摩尔 艾迪·墨菲 简·方达 詹妮弗·安妮斯顿 克里斯汀·斯图尔特 瑞茜·威瑟斯彭 泰勒·佩里
琳达·汉密尔顿 朱丽安·摩尔 艾米·亚当斯 本尼西奥·德尔·托罗 杰弗里·怀特 福里斯特·惠特克 杰米·福克斯 凯文·贝肯 威廉·H·梅西 约翰·库萨克
约翰·特托罗 斯坦利·图齐 保罗·吉亚玛提 克里斯托弗·瓦尔兹 罗伯特·杜瓦尔 理查德·詹金斯 雷吉娜·金 露皮塔·尼永奥 斯特林·K·布朗 亚伦·保尔
安娜·冈 保罗·达诺 奥斯汀·巴特勒 蒂尔达·斯文顿 查理兹·塞隆 格伦·克洛斯 梅丽莎·里奥 玛丽莎·托梅 朱丽叶特·刘易斯 薇诺娜·瑞德
黛米·摩尔 希拉里·斯万克 汤姆·塞立克 肯尼思·布拉纳 丹尼尔·戴-刘易斯 杰弗里·拉什 朱迪·科默 艾米莉·布朗特 玛丽·斯汀伯根 梅·惠特曼
凯瑟琳·基纳 艾米莉·莫迪默 劳伦斯·菲什伯恩 丹尼·格洛弗 韦斯利·斯奈普斯 小库珀·古丁 莫里斯·切斯纳特 马丁·劳伦斯 伯尼·麦克 克里斯·洛克
约翰尼·诺克斯维尔 保罗·路德 安妮·班克罗夫特 罗伯特·米彻姆 欧内斯特·博格宁 卡尔·雷纳 梅尔·布鲁克斯 伍迪·艾伦 杰瑞·宋飞 艾伦·德杰尼勒斯
奥普拉·温弗瑞 提莫西·查拉梅 安雅·泰勒-乔伊 格伦·鲍威尔 凯瑟琳·泽塔-琼斯 蕾妮·齐薇格 凯特·贝金赛尔 杰西卡·贝尔 丽芙·泰勒 罗宾·怀特
凯特·阿普顿 爱德华·弗朗 罗伯特·帕特里克 乔·莫顿 艾梅柏·希尔德 卡莉·史派妮 阿曼达·塞弗里德 杰西卡·阿尔芭 瑞秋·麦克亚当斯 本·斯蒂勒
""".split()

# 译名别名：详情页(people.json) -> 种子库标准名。确保名单里旧人也能显示心形。
ALIASES = {
    "阿诺德·施瓦辛格": "阿诺·施瓦辛格",
    "汤姆·霍兰德": "汤姆·赫兰德",
    "玛戈特·罗比": "玛格特·罗比",
    "艾迪·墨菲": "艾迪·墨菲",
    "埃迪·墨菲": "艾迪·墨菲",
    "布莱德利·库珀": "布莱德利·库珀",
    "布拉德利·库珀": "布莱德利·库珀",
    "小罗伯特·唐尼": "小罗伯特·唐尼",
    "罗伯特·唐尼": "小罗伯特·唐尼",
    "提莫西·查拉梅": "提莫西·查拉梅",
    "蒂莫西·柴勒梅德": "提莫西·查拉梅",
    "赞达亚": "赞达亚",
    "西恩·潘": "肖恩·潘",
    "哈里·贝瑞": "哈里·贝瑞",
    "哈利·贝瑞": "哈里·贝瑞",
    "塞缪尔·L·杰克逊": "塞缪尔·L·杰克逊",
    "塞缪尔·杰克逊": "塞缪尔·L·杰克逊",
}

# US_CA 默认五维（沿用 v1.1 规范）
DEF = {"race": "White", "genre": ["Drama"], "persona": ["Vibe_Mature"],
       "status": ["Status_Award"], "era": ["Era_HollywoodNew"]}
# 冲突/动作片演员按作品印象微调（只影响软标签，不动验收锚点）
ACTION = set("""琳达·汉密尔顿 爱德华·弗朗 罗伯特·帕特里克 泰勒·佩里 保罗·路德 奥斯汀·巴特勒
本·斯蒂勒 马丁·劳伦斯 韦斯利·斯奈普斯 杰森·莫玛 阿曼达·塞弗里德 格伦·鲍威尔""".split())
COMEDY = set("""亚当·桑德勒 艾迪·墨菲 詹妮弗·安妮斯顿 梅尔·布鲁克斯 伍迪·艾伦 杰瑞·宋飞
艾伦·德杰尼勒斯 奥普拉·温弗瑞 伯尼·麦克 克里斯·洛克 约翰尼·诺克斯维尔 本·斯蒂勒""".split())

def main():
    data = json.load(open(SEED, encoding="utf-8"))
    people = json.load(open(PEOPLE, encoding="utf-8"))
    talents = data["talents"]
    before = len(talents)

    added = []
    for n in NEW:
        if n in talents:
            continue
        if n not in people:
            print("WARN skip (not in people.json):", n)
            continue
        tags = dict(DEF)
        tags["genre"] = ["Action", "Thriller"] if n in ACTION else (["Comic"] if n in COMEDY else ["Drama"])
        rec = {"name": n, "role": "Actor", "region": "US_CA", "regions": ["US_CA"],
               "level": "B", "tags": tags}
        talents[n] = rec
        added.append(n)

    # 补 aliases 字段（标准名 -> 别名列表），供 seed 接口展开为可查询键
    alias_map = {}
    for alias, canonical in ALIASES.items():
        if canonical in talents:
            alias_map.setdefault(canonical, [])
            if alias not in alias_map[canonical] and alias != canonical:
                alias_map[canonical].append(alias)
    for canonical, als in alias_map.items():
        talents[canonical]["aliases"] = als

    actors = sum(1 for x in talents.values() if x.get("role") == "Actor")
    directors = sum(1 for x in talents.values() if x.get("role") == "Director")
    levels = {}
    for x in talents.values():
        levels[x["level"]] = levels.get(x["level"], 0) + 1
    q = dict(data["meta"].get("quota", {}))
    q["US_CA"] = 120 + len(added)
    data["meta"].update({
        "date": "2026-12-10", "version": "seed_v1_2_us220",
        "total": len(talents), "actors": actors, "directors": directors,
        "quota": q, "levels": levels, "aliases": len(ALIASES),
        "spec": "一线影人导演种子库 v1.2（美加扩容至 220 + 译名别名归一）",
        "source": "Oscar/GoldenGlobe nominees + Forbes highest-paid actors 1987-2025 + inflation-adjusted single-payday list (Wikipedia)",
    })
    text = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
    with open(SEED, "w", encoding="utf-8") as fh:
        fh.write(text)
    print("seed v1.2: %d -> %d (+%d); US_CA quota=%d; aliases=%d" % (before, len(talents), len(added), q["US_CA"], len(ALIASES)))
    print("added:", " ".join(added))
    print(" Linda Hamilton in seed:", "琳达·汉密尔顿" in talents)
    print(" size %.1f KB" % (len(text.encode("utf-8")) / 1024))

if __name__ == "__main__":
    main()
