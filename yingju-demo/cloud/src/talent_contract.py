#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""《品味》推荐数据契约 · 旧库降级实现（严格按契约机制，不造标签/不造向量）。

设计依据：《前端推荐数据契约_给新搭档.md》（唯一权威入口，2026-12-10）。
契约的权威数据 talent_library_v2_frontend.json（17维同文化 s / 29维跨文化 c 向量、
1717 时间切片、g 性别）当前未下发到仓库。本模块在旧库 seed_talents v1.2 上按契约的
**机制口径**做等价降级——字段不同但算法思路逐条对齐，v2 数据到位后可无缝切换：

  契约机制                      → 旧库降级
  -------------------------------------------------------------------------
  phase lock（按作品年份锁切片） → era 圈层锁定（旧库无精确到年切片，era 是唯一时间维度）
  性别隔离 g + 禁用标签表        → 旧库无 g，用名单/词表派生性别 + 契约禁用标签表过滤
  同文化 s 向量 17维 40/60       → 显式 0.4*Visual + 0.6*Vibe（旧库无向量，打分时体现权重）
  跨文化 c 向量 29维 10/30/40/20 → 显式 0.1*Visual+0.3*Vibe+0.4*Anchor+0.2*Eco
  emotional_anchor 6值 3簇       → persona→6锚点（运行时派生，非重打标）+ 契约3簇
  Tag_Translation 人话           → humanize()：标签绝不外显

红线遵守：
  · 不新增/补写任何 persona/status 标签（只用旧库已有词）
  · 不自己造向量；权重在相似度打分时按契约显式应用
  · anchor 映射是「人话提示」派生（契约第四节允许），不是重新打标
  · 标签绝不直接显示给用户

纯函数、零 IO、无第三方依赖，便于 Worker 内复用与本地单测。
"""
import collections

# ============ 硬约束优先级框架（用户 2026-12-10 定义，最高准则）============
# 判断「某人是否可作某人的平替 / 是否值得推荐」，严格按以下优先级，不可颠倒：
#   【追星族看的是「物理的人」，物理特征优先级 > 17 维内在气质（用户 2026-12-10）】
#   ① 性别一致          —— 硬约束，不符直接淘汰（gender_ok）
#   ② 用户喜欢的国别/语言 —— 硬约束，不符直接淘汰（worker 侧 culture_scope；
#                            种子库无语言字段，产地圈即语言圈的近似）
#   ③ 物理特征：种族肤色(race) + 外表/偶像身份 —— 高权重，主导排序。
#      追星族先认脸/肤色/是不是偶像（如摩根·弗里曼 vs 汤姆·克鲁尼不该仅凭气质簇互配）。
#   ④ 类型同温层(Vibe/genre/persona) —— 其次，仅作次级加分，不主导
# 铁律：绝不能让「气质像」盖过「性别/国别不符」，也不能盖过「种族/外表/偶像身份」。
# 注意：本框架优先级高于契约文档默认的 40/60、10/30/40/20 权重；后者仅作维度口径参考。
PRIORITY_FRAMEWORK = (
    ("gender", "hard"),            # ① 性别：硬过滤
    ("country_language", "hard"),  # ② 国别/语言：硬过滤
    ("physical_race_visual_idol", "high"),  # ③ 物理特征：肤色+外表+偶像身份，高权重
    ("type_cohort", "low"),        # ④ 类型同温层：低权重（17维内在气质）
)

# ---- 【已废弃 2026-12-10】产地关注度势能 ----
# 用户明确撤销：不用「欧美>日>韩>港台>大陆」这类产地先验去推测/加权。
# 理由：这种梯度并非算法该有的偏见，而是「用户偏好某些产地」涌现出的结果。
# 产地判断只走一条确定信号——用户画像里的偏好产地硬过滤（worker 侧 culture_scope）。
# 下面的 PROVENANCE_TIER / provenance_score 保留仅为兼容旧引用，已不参与任何打分。
PROVENANCE_TIER = {
    "us": 4, "eu": 4,        # 欧美
    "jp": 3,                 # 日本
    "kr": 2,                 # 韩国
    "hk": 1, "tw": 1,        # 中国香港 / 中国台湾（华语圈内）
    "cn": 0,                 # 中国大陆（华语圈内）
}


def provenance_score(rec):
    """产地关注度势能分（软权重，同 tier tie-break 用）。未知产地取中性值。"""
    bucket = talent_region_bucket(rec)
    if bucket in ("us", "eu", "jp", "kr"):
        return PROVENANCE_TIER[bucket]
    # 华语圈细分：读 regions 里的具体 HK/TW/CN
    if bucket == "huayu":
        regions = (rec or {}).get("regions") or ([rec.get("region")] if rec.get("region") else [])
        codes = {str(r).strip().upper() for r in regions}
        if "HK" in codes or "TW" in codes:
            return 1
        return 0
    return 1  # other/未知：中性，不惩罚也不优待

# ============ 契约第四节：emotional_anchor 封闭 6 值 + 3 簇 ============
ANCHORS = ("Anchor_Mature", "Anchor_Elegant", "Anchor_Sunny",
           "Anchor_Rebel", "Anchor_Melancholy", "Anchor_Intense")
ANCHOR_CLUSTER = {
    "Cluster_MatureCharm": ("Anchor_Mature", "Anchor_Elegant", "Anchor_Intense"),
    "Cluster_Energy": ("Anchor_Sunny", "Anchor_Rebel"),
    "Cluster_Melancholy": ("Anchor_Melancholy",),
}
ANCHOR_OF_CLUSTER = {a: cl for cl, members in ANCHOR_CLUSTER.items() for a in members}

# 旧库 persona → 契约 6 锚点（运行时派生人话，非重打标；与词表语义对齐）
# 旧库 Vibe_Mature≈契约 Vibe_IdealPartner→Anchor_Mature；Elegant/Graceful→Elegant
PERSONA_ANCHOR = {
    "Vibe_Mature": "Anchor_Mature", "Elegant": "Anchor_Elegant",
    "Graceful": "Anchor_Elegant", "Vibe_Charming": "Anchor_Elegant",
    "Visual_Classic": "Anchor_Elegant", "Visual_VisualKei": "Anchor_Rebel",
    # 注意：Cool/Tough 是动作/硬汉「类型」词，不是情绪锚点。旧库降级时若映射到
    # Anchor_Intense(→MatureCharm 簇)，会把阿汤哥动作片误配成成熟魅力大叔（威尔·史密斯等）。
    # 契约 v2 的 29 维向量能精确区分，旧库宁可不映射也不乱映射。
    "Sunny": "Anchor_Sunny", "Comic": "Anchor_Sunny",
    "Rebel": "Anchor_Rebel", "Gloomy": "Anchor_Melancholy",
    "Drama": "Anchor_Melancholy",
}

# ============ 维度归类：旧库词 → 契约 Visual / Vibe / Eco ============
# 契约 v2: visual=Visual_*, vibe=Vibe_*, eco=Status_*/Eco_*
# 旧库无 Visual_* 前缀（除 Visual_VisualKei/Visual_Classic），按语义归入
VISUAL_WORDS = {"Visual_Classic", "Visual_VisualKei"}
VIBE_WORDS = {"Vibe_Mature", "Vibe_Charming", "Elegant", "Graceful", "Comic",
              "Rebel", "Cool", "Tough", "Sunny", "Gloomy", "Drama"}


def _tags(rec):
    return (rec or {}).get("tags") or {}


def dims_of(rec):
    """把旧库标签归入契约三维度（Visual/Vibe/Eco）。不新增标签，只分组。"""
    t = _tags(rec)
    persona = set(t.get("persona") or [])
    visual = {p for p in persona if p.startswith("Visual_")} | (persona & VISUAL_WORDS)
    vibe = {p for p in persona if p.startswith("Vibe_")} | (persona & VIBE_WORDS) - visual
    eco = set(t.get("status") or [])
    return visual, vibe, eco


def anchors_of(rec):
    """由 persona 派生锚点集合（契约允许的人话提示派生，非重打标）。"""
    if rec and rec.get("a"):  # v2 数据到位后直接读预计算锚点
        return set(rec["a"]) & set(ANCHORS)
    return {PERSONA_ANCHOR[p] for p in (_tags(rec).get("persona") or []) if p in PERSONA_ANCHOR}


def clusters_of(rec):
    return {ANCHOR_OF_CLUSTER[a] for a in anchors_of(rec) if a in ANCHOR_OF_CLUSTER}


# 【2026-12-10 升级】「主流偶像派」vs「实力派/老戏骨」的旧库近似信号（均来自已有字段，非造标签）。
# 真正的区分是契约 phase 时间切片（中年周润发≠小马哥周润发、《情人》梁家辉≠动作片梁家辉），
# 旧库一人一标签表达不了；这里用 persona + era + status + genre 做最小近似，v2 数据到位后自动失效。
#
# 【本轮修正】旧口径把 Tough/Cool 当「荷尔蒙老戏骨」扣 1 分，属误判：
#   汤姆·克鲁斯/小罗伯特·唐尼/威尔·史密斯/丹泽尔·华盛顿 都带 Tough/Cool，却都是主流偶像派。
#   用户明确指出「摩根·弗里曼→丹泽尔·华盛顿/威尔·史密斯，共性是没有黑人口音」
#   ——即主流化、去刻板的大众偶像身份，与「老戏骨」无关。
# 新口径：偶像/实力派由「粉丝圈/大众偶像工业身份」决定，气质词(Elegant/Sunny)只是弱佐证。
# 硬约束链：性别 > 国别语言 > 偶像身份 > 种族外表 > 17维气质（用户 2026-12-10 定义）。
_GENTLE_WORDS = {"Elegant", "Vibe_Charming", "Graceful", "Sunny"}  # 大众亲和气质（弱佐证）
# 偶像工业身份（强信号）：Eco_Idol 偶像 / Vibe_FanBase 粉丝圈 / Eco_MultiHyphenate 多栖 / Vibe_National 国民度
_IDOL_STATUS = {"Eco_Idol", "Vibe_FanBase", "Eco_MultiHyphenate", "Vibe_National"}
_IDOL_ERA = {"Era_AsiaNew", "Era_HKClassic"}  # 日韩新时代 / 港片黄金时代 = 偶像工业体系
# 实力派/老戏骨信号（强负）：大陆现实主义 era + 奖项派 + 历史正剧，三件套叠加即老戏骨。
_VETERAN_ERA = {"Era_CNMainland"}      # 大陆现实主义=实力派土壤
_VETERAN_STATUS = {"Status_Award"}     # 奖项派（无偶像工业标签时才是老戏骨信号）
_VETERAN_GENRE = {"History", "War"}    # 历史正剧/战争=老戏骨常见题材


def idol_uncle_score(rec):
    """主流偶像派倾向分（越高越「大众偶像/追星对象」，越低越「实力派/老戏骨」）。

    旧库没有「偶像/实力派」字段，用 era(偶像工业体系) + status(粉丝圈/国民度/奖项派)
    + genre(历史正剧) + persona(亲和气质弱佐证) 做最小近似（用户 2026-12-10：
    「偶像派和实力派应该是首先一个因素」「李雪健张丰毅完全不帅」）。
    v2 数据的population/fanbase 字段到位后自动失效。

    打分原则：偶像工业身份是主信号，气质词只做弱佐证；Tough/Cool 不再扣分
    （那是主流动作明星标配，不是老戏骨信号）。
    """
    t = _tags(rec or {})
    persona = set(t.get("persona") or [])
    st = set(t.get("status") or [])
    er = set(t.get("era") or [])
    gen = set(t.get("genre") or [])
    s = 0
    # ——偶像派正信号——
    # 【脏数据防御】Era_AsiaNew/Era_HKClassic 是东亚偶像工业标签，仅对东亚/港台产地计分。
    # 种子库里克里斯·埃文斯/道恩·强森(US_CA)被误标 Era_AsiaNew，若不设产地门槛会白拿
    # +2 偶像分、挤掉阿汤哥→唐尼这类真同档。产地用 region_bucket 判定，不改冻结数据源。
    bucket = talent_region_bucket(rec or {})
    idol_era_valid = (er & _IDOL_ERA) and bucket in ("jp", "kr", "huayu")
    if idol_era_valid:
        s += 2  # 偶像工业体系出身（日韩新时代/港片黄金时代）——强信号
    if st & _IDOL_STATUS:
        s += 2  # 偶像/粉丝圈/国民度/多栖——强信号
    if persona & _GENTLE_WORDS:
        s += 1  # 大众亲和气质——弱佐证
    # ——实力派/老戏骨负信号——
    # 大陆现实主义 era + 奖项派（且无偶像工业标签）= 老戏骨土壤
    if er & _VETERAN_ERA and not (st & _IDOL_STATUS):
        s -= 1
    if st & _VETERAN_STATUS and not (st & _IDOL_STATUS) and not (er & _IDOL_ERA):
        s -= 1  # 纯奖项派、非偶像工业出身（李雪健/张丰毅/陈道明）
    if gen & _VETERAN_GENRE:
        s -= 1  # 历史正剧/战争题材
    return s


# ============ 【2026-12-10 订正】二维人设分类：帅不帅 × 演技强弱 ============
# 用户订正：之前把「偶像派 vs 老戏骨」压在一根轴上是错的。正确是两根轴：
#   ① 帅不帅（外表，追星族第一信号）—— 偶像派的前提就是帅；
#   ② 演技强不强（实力）—— 与帅不帅正交。
# 四类人设（同类互配、跨类降权但不过滤）：
#   handsome_veteran 帅的实力派 —— 张国荣/周润发（既帅又有演技，最高档）
#   idol             偶像派     —— 藤木直人/福山雅治/木村拓哉（帅，演技一般至少年轻时）
#   plain_veteran    不帅实力派 —— 李雪健/张丰毅/陈道明/摩根·弗里曼/丹泽尔/西德尼·波蒂埃
#   extra            路人       —— 不帅且演技一般（不列入平替池）
# 【黑人超一流实力派影星】摩根/丹泽尔/威尔·史密斯/西德尼·波蒂埃属 plain_veteran 子类，
# 同圈互配（用户 2026-12-10 点名）。旧库无「帅/演技」字段（persona 只有 Vibe_* 气质词），
# 故用「显式名单(用户点名核心) + Visual_VisualKei 标签 + 偶像工业/奖项标签兜底」近似，
# v2 数据的外表/粉丝圈字段到位后自动失效。
PERSONA_HANDSOME_VETERAN = "帅的实力派"
PERSONA_IDOL = "偶像派"
PERSONA_PLAIN_VETERAN = "不帅的实力派"
PERSONA_EXTRA = "路人"

# 帅的实力派：既帅又有演技（用户点名张国荣/周润发 + 公认好莱坞/港台帅实力派）
_HANDSOME_VETERAN_NAMES = {
    "张国荣", "周润发", "梁朝伟", "金城武", "吴镇宇", "张震", "刘德华", "郭富城",
    "汤姆·克鲁斯", "小罗伯特·唐尼", "乔治·克鲁尼", "皮尔斯·布鲁斯南", "肖恩·康纳利",
    "布拉德·皮特", "休·格兰特", "基努·里维斯", "马特·达蒙", "克里斯·海姆斯沃斯",
    "约翰尼·德普", "莱昂纳多·迪卡普里奥", "本·阿弗莱克", "阿兰·德龙", "理查·基尔",
}
# 偶像派：帅但演技一般（至少年轻时）。Visual_VisualKei 标签者自动计入（木村/山下/鹿晗等）。
_IDOL_NAMES = {
    "藤木直人", "福山雅治", "高桥一生", "竹野内丰", "木村拓哉", "山下智久",
    "目黑莲", "道枝骏佑", "坂口健太郎", "李准基", "金在中", "允浩",
    "李易峰", "杨洋", "王俊凯", "鹿晗", "凤小岳", "言承旭", "松本润", "裴勇俊", "朴海镇",
}
# 黑人超一流实力派影星（用户 2026-12-10 点名）：归 plain_veteran，同圈互配
_BLACK_SUPER_VETERAN_NAMES = {
    "摩根·弗里曼", "丹泽尔·华盛顿", "威尔·史密斯", "西德尼·波蒂埃", "查德维克·博斯曼",
    "塞缪尔·L·杰克逊", "塞缪尔·杰克逊", "奥迪·墨菲", "哈里·贝瑞",
}
# 华语不帅老戏骨（用户点名）：归 plain_veteran
_CN_VETERAN_NAMES = {"李雪健", "张丰毅", "陈道明", "唐国强", "张嘉译", "靳东", "侯勇", "杜源"}


def persona_class(name, rec):
    """返回四类人设之一：帅实力派 / 偶像派 / 不帅实力派 / 路人。

    显式名单优先（用户点名核心人物精确分类），名单外按旧库标签近似：
      · 帅：Visual_VisualKei 标签 → 偶像派（日韩流量小生）
      · 演技强：Status_Award / 历史正剧 / 大陆现实主义 era，或 A 级及以上老牌
      · 否则：奖项派归不帅实力派（旧库 841/1041 人都带 Award，故需排除偶像工业标签）
    """
    t = _tags(rec or {})
    persona = set(t.get("persona") or [])
    st = set(t.get("status") or [])
    er = set(t.get("era") or [])
    gen = set(t.get("genre") or [])
    # ——显式名单（最高优先级）——
    if name in _HANDSOME_VETERAN_NAMES:
        return PERSONA_HANDSOME_VETERAN
    if name in _IDOL_NAMES or "Visual_VisualKei" in persona:
        return PERSONA_IDOL
    if name in _BLACK_SUPER_VETERAN_NAMES or name in _CN_VETERAN_NAMES:
        return PERSONA_PLAIN_VETERAN
    # ——标签兜底——
    idol_industry = bool(st & _IDOL_STATUS)
    if idol_industry:
        return PERSONA_IDOL  # 偶像工业体系出身、无公认演技证据 → 偶像派
    # 奖项派 + 非偶像工业 → 实力派；区分帅/不帅缺字段，用 Elegant/Charming/Classic 弱判帅
    acting = bool(st & {"Status_Award"}) or bool(gen & _VETERAN_GENRE) or bool(er & _VETERAN_ERA)
    if not acting:
        return PERSONA_EXTRA
    looks_like_handsome = bool(persona & {"Elegant", "Vibe_Charming", "Graceful", "Visual_Classic"})
    return PERSONA_HANDSOME_VETERAN if looks_like_handsome else PERSONA_PLAIN_VETERAN


def persona_compatible(pc_src, pc_dst):
    """人设是否同类可互配。帅实力派/偶像派都属「帅」阵营，可跨配；
    不帅实力派自成阵营；路人不参与。跨阵营不硬过滤，返回 False 由调用方降权。"""
    if pc_src == pc_dst:
        return True
    handsome_camp = {PERSONA_HANDSOME_VETERAN, PERSONA_IDOL}  # 都是帅哥阵营
    return pc_src in handsome_camp and pc_dst in handsome_camp


# ============ 契约第三节：phase lock（旧库降级为 era 圈层）============
ERA_LAYER = {
    "Era_HollywoodOld": "classic", "Era_HKClassic": "classic",
    "Era_HollywoodNew": "modern", "Era_CNMainland": "modern",
    "Era_AsiaNew": "modern", "Era_EuroIndie": "modern",
}


def phase_of(rec):
    """契约 pickPhase 的旧库降级：era→圈层。v2 到位后改为按年份取 ph.r 命中的切片。"""
    eras = _tags(rec).get("era") or []
    layers = {ERA_LAYER.get(e) for e in eras if e in ERA_LAYER}
    return layers or {"modern"}


# ============ 契约第五节：性别隔离（禁用标签表）============
MALE_BAN = {"Visual_Glamour", "Visual_Sweet", "Visual_Earthy", "Vibe_Queen", "Vibe_Intellectual"}
FEMALE_BAN = {"Visual_Rugged", "Visual_Mature"}
# 契约「男不用 female_only / 女不用 male_only」的补充：旧库 Visual_VisualKei（日系偶像少年）
# 属男性向气质；若对方是已知女演员则直接拒，避免木村拓哉→秀兰·邓波儿这类设计书明令禁止的错配。
# 注意：Vibe_Mature 覆盖旧库 589 人且男女通用，绝不能当男性提示（否则赞达亚/艾玛·罗伯茨误判为男）。
MALE_COHORT_HINT = {"Visual_VisualKei", "Visual_Mature", "Cool", "Tough"}

KNOWN_FEMALE = set("""
Dahyun Beyoncé 玛丽亚·凯莉 哈里·贝瑞 滨崎步 新垣结衣 石原里美 长泽雅美
巩俐 章子怡 张曼玉 林青霞 王祖贤 舒淇 桂纶镁 汤唯 姚晨 周迅 赵薇 李冰冰 范冰冰
斯嘉丽·约翰逊 安吉丽娜·朱莉 娜塔莉·波特曼 妮可·基德曼 凯特·温斯莱特 梅丽尔·斯特里普
朱迪·福斯特 朱莉娅·罗伯茨 桑德拉·布洛克 詹妮弗·劳伦斯 艾玛·沃森 凯拉·奈特莉
奥黛丽·赫本 格蕾丝·凯利 英格丽·褒曼 费雯·丽 索菲亚·罗兰 卡特琳娜·德诺芙
天海祐希 松岛菜菜子 木村佳乃 广末凉子 苍井优 宫崎葵 北川景子 松隆子 田中裕子
风吹纯 树木希树 广濑铃 有村架纯 吉高由里子 石桥静河 玛丽莲·梦露 贝蒂·戴维斯
凯瑟琳·赫本 朱迪·加兰 芭芭拉·斯坦威克 琼·克劳馥 奥利维亚·德哈维兰
秀兰·邓波儿 佐伊·索尔达娜 安娜·肯德里克 克里斯汀·斯图尔特 艾玛·斯通
安妮·海瑟薇 斯嘉丽·约翰逊 詹妮弗·康纳利 朱莉娅·罗伯茨 梅根·福克斯 斯嘉丽·约翰逊
米拉·乔沃维奇 凯拉·奈特莉 裴淳华 艾米莉·布朗特 玛丽昂·歌迪亚 蕾雅·赛杜
""".split())
KNOWN_MALE = set("""
木村拓哉 山下智久 目黑莲 道枝骏佑 坂口健太郎 妻夫木聪 役所广司 本木雅弘 高仓健
西田敏行 小林薰 光石研 堺雅人 二宫和也 佐藤浩市 相叶雅纪 三浦春马 藤木直人 福山雅治
织田裕二 竹野内丰 松坂桃李 反町隆史 柏原崇 泷泽秀明 木村达成 生田斗真 向井理
李雪健 陈道明 张丰毅 梁朝伟 金城武 刘德华 周润发 成龙 李连杰 周星驰 吴彦祖 谢霆锋 吴镇宇
梁家辉 张国荣 张智霖 吴启华 罗嘉良 古天乐 郭富城 黎明 吕良伟 苗侨伟 汤镇业
汤姆·克鲁斯 小罗伯特·唐尼 克里斯·埃文斯 克里斯·海姆斯沃斯 丹泽尔·华盛顿 威尔·史密斯
马龙·白兰度 肖恩·康纳利 皮尔斯·布鲁斯南 乔治·克鲁尼 休·格兰特 克里斯托弗·诺兰
布拉德·皮特 奥兰多·布鲁姆 克拉克·盖博 加里·库珀 克林特·伊斯特伍德 理查·基尔
凯文·科斯特纳 梅尔·吉布森 马特·达蒙 休·杰克曼
摩根·弗里曼 克里斯汀·贝尔 丹尼·德维托 阿尔·帕西诺 罗伯特·德尼罗 罗伯特·雷德福
格利高里·派克 威廉·霍尔登 加里·格兰特 詹姆斯·斯图尔特 亨利·方达 马龙·白兰度
乔治·卢卡斯 斯坦利·库布里克 史蒂文·斯皮尔伯格 昆汀·塔伦蒂诺 克里斯托弗·诺兰
吴慷仁 高桥一生 木村拓哉 反町隆史 柏原崇 陈坤 黄晓明 王凯 靳东 张嘉译 唐国强
""".split())


def gender_of(rec):
    if rec and rec.get("g"):
        return rec["g"]  # v2 数据到位后直接读
    name = (rec or {}).get("name") or ""
    if name in KNOWN_MALE:
        return "male"
    if name in KNOWN_FEMALE:
        return "female"
    persona = set(_tags(rec).get("persona") or [])
    if persona & {"Visual_Glamour", "Visual_Sweet", "Vibe_Queen", "Graceful"}:
        return "female"
    if persona & MALE_COHORT_HINT:
        return "male"
    return "?"


def gender_ok(src, dst):
    """契约性别隔离：已知性别不一致则拒绝；未知方放行。"""
    gs, gd = gender_of(src), gender_of(dst)
    if gs != "?" and gd != "?" and gs != gd:
        return False
    # 禁用标签：已知男不配带 female-only 标签的，反之亦然
    persona_d = set(_tags(dst).get("persona") or [])
    if gs == "male" and persona_d & MALE_BAN:
        return False
    if gs == "female" and persona_d & FEMALE_BAN:
        return False
    return True


def race_of(rec):
    return _tags(rec).get("race") or ""


# 【2026-12-10 用户订正】「同文化」不能一律用 race 判——那是把东亚和多种族国家混为一谈：
#   东亚有国家/语言划分，圈内 race 全是 EastAsian，用 race 判会把藤木直人(日本)和李雪健
#   (华语)当成同类（旧 bug），种族在这里根本没有区分力 → 按「语言文化圈」分：华语/日/韩。
#   美国等移民多种族国家一国之内多肤色，才按种族/肤色分（摩根/丹泽尔同为 Black 是同类）。
# 两套语境统一返回「圈键」，相等即同文化。
_EA_LANG_CODES = {"CN": "huayu", "HK": "huayu", "TW": "huayu",
                  "JP": "jp", "KR": "kr"}


def culture_realm(rec):
    """同文化圈键：东亚按语言文化圈(华语/日/韩)，多种族国家按种族/肤色。

    相等即为「同文化」。替代旧代码「race 相等 = 同文化」的错误判据。
    """
    if not rec:
        return ""
    race = race_of(rec)
    if race and race != "EastAsian":
        # 非东亚：美国等移民多种族国家，一国之内肤色是区分信号
        return race
    # 东亚：按语言文化圈。region 优先于 regions 顺序——修复金城武 region=HK 却因
    # regions=['JP','TW'] 被误判日本圈（他实为华语圈演员，梁朝伟平替）。
    region = (rec or {}).get("region")
    if region in _EA_LANG_CODES:
        return _EA_LANG_CODES[region]
    for r in ((rec or {}).get("regions") or []):
        if r in _EA_LANG_CODES:
            return _EA_LANG_CODES[r]
    return race or ""  # 其它东亚裔降级回 race（如东南亚，旧库极少）


def _jac(a, b):
    a, b = set(a), set(b)
    return len(a & b) / len(a | b) if a and b else 0.0


def similarity(src, dst, same_culture):
    """按「硬约束优先级框架」算相似度（旧库降级显式加权，不造向量）。

    权重遵循用户 2026-12-10 定义的优先级（见文件头 PRIORITY_FRAMEWORK）：
      种族(race) + 外表(Visual) 高权重 > 类型同温层(Vibe/genre) 低权重。
    契约文档默认 40/60、10/30/40/20 仅作维度口径参考，不再作为唯一权重来源。

    同文化：外表 Visual 主导 + 种子超同文化基准的种族一致性已在分层体现；
    跨文化：外表 + Anchor 簇 + Eco，Vibe 降为次级。
    返回 (score, hit_tags, matched_cluster)。
    """
    sv, svib, seco = dims_of(src)
    dv, dvib, deco = dims_of(dst)
    v_hit = sv & dv
    vib_hit = svib & dvib
    eco_hit = seco & deco
    if same_culture:
        # 优先级框架：外表(Visual)权重高于类型(Vibe)。旧库 Visual 词极少，
        # 命中即强信号——提到 0.6，Vibe 降为 0.4 次级。
        # 【2026-12-10 修复】同文化此前只比字面词，导致「藤木直人 Vibe_Mature」与
        # 「福山雅治 Elegant」明明同属 Cluster_MatureCharm 却 0 分、配不出真同温层。
        # 补上 anchor 簇命中：同簇即气质同类（契约 anchor 簇语义），给 0.5 强分。
        cl = clusters_of(src) & clusters_of(dst)
        cl_hit = 1 if cl else 0
        score = 0.6 * len(v_hit) + 0.4 * len(vib_hit) + 0.5 * cl_hit
        hits = sorted(v_hit) or sorted(vib_hit) or sorted(cl)
        return round(score, 4), hits[:3], (sorted(cl)[0] if cl else None)
    # 跨文化：外表 + Anchor 簇 + Eco 为主，Vibe 降为次级（类型同温层次之）。
    cl = clusters_of(src) & clusters_of(dst)
    cl_hit = 1 if cl else 0
    # Eco：Status_Award（实力派/获奖）与 Status_BoxOffice（票房派）各自成派，
    # 同派加分——让同气质的老牌戏骨（肖恩·康纳利/摩根·弗里曼）优先于同簇年轻偶像。
    eco_bonus = 0.2 * len(eco_hit)
    score = (0.2 * len(v_hit) + 0.2 * len(vib_hit)
             + 0.4 * cl_hit + eco_bonus)
    hits = sorted(cl) or sorted(v_hit) or sorted(vib_hit)
    return round(score, 4), hits[:3], (sorted(cl)[0] if cl else None)


# 东亚偶像生态圈（契约三级召回 tier3 / 旧库 v1.1 §四.1）：日韩圈 jk / 华语圈 cn
IDOL_CIRCLE = {"JP": "jk", "KR": "jk", "CN": "cn", "HK": "cn", "TW": "cn"}


def idol_circle_of(rec):
    regions = (rec or {}).get("regions") or []
    if not regions and (rec or {}).get("region"):
        regions = [rec.get("region")]
    for r in regions:
        if r in IDOL_CIRCLE:
            return IDOL_CIRCLE[r]
    return ""


def find_similar(src_name, seeds, n=8, cross_culture=True, keep=None):
    """契约三级召回（旧库降级）：tier1 同温层 / tier2 跨文化平替 / tier3 东亚生态。

    返回 [(name, tier, score, same_culture, hit_tags)]。
    cross_culture=True 时保证跨文化平替有独立配额，不被同温层挤光（修复线上东亚→欧美=0）。
    keep：最终保留数（配额按它算）；None 时等于 n。用 keep<n 可在 n=8 的防污染候选里
    按 keep=4 重新分配配额，兼顾「不冒违规平替」与「跨文化镜像浮现」。
    """
    keep = keep or n
    src = (seeds or {}).get(src_name)
    if not src:
        return []
    src_realm = culture_realm(src)
    src_status = set(_tags(src).get("status") or [])
    src_idol = bool(src_status & {"Eco_Idol", "Eco_MultiHyphenate"})
    src_circle = idol_circle_of(src) if src_idol else ""
    src_genre = set(_tags(src).get("genre") or [])
    sv, svib, _ = dims_of(src)
    src_iu = idol_uncle_score(src)
    src_pc = persona_class(src_name, src)
    out = []
    for name, dst in (seeds or {}).items():
        if name == src_name or not gender_ok(src, dst):
            continue
        # 【2026-12-10 用户订正】同文化判据分层：东亚按语言文化圈(华语/日/韩)，
        # 多种族国家(美国等)按肤色。不再一律用 race——后者把藤木(日本)和李雪健(华语)
        # 因同为 EastAsian 误判成同类。culture_realm 相等才叫同文化。
        same = bool(src_realm) and src_realm == culture_realm(dst)
        sc, hits, cl = similarity(src, dst, same_culture=same)
        dv, dvib, _ = dims_of(dst)
        cl_shared = clusters_of(src) & clusters_of(dst)
        dst_iu = idol_uncle_score(dst)
        # 【2026-12-10 二维人设订正】用「帅不帅×演技」四类判定同类互配，替代一维主流派判定。
        # 关键：摩根·弗里曼/丹泽尔是「不帅实力派」，藤木直人是「偶像派(帅)」——旧一维口径
        # 把摩根判成主流派、与藤木混为一类，导致「偶像派不配老戏骨」规则误伤摩根配丹泽尔。
        dst_pc = persona_class(name, dst)
        persona_ok = persona_compatible(src_pc, dst_pc)
        # 【2026-12-10 修复】同簇也算命中——藤木直人 Vibe_Mature 与福山雅治 Elegant
        # 字面词不同，但同属 Cluster_MatureCharm，此前被判 dim_hit=False 踢出 tier1。
        # 注：不让「同人设同肤色」直接进 dim_hit——那样会让所有同肤色主流派涌入 t1、
        # 挤掉真正气质匹配者（如阿汤哥→唐尼）。人设维度通过下面的 idol_affinity
        # 强加权与 tier 门槛体现，不污染维度命中集合。
        dim_hit = (sv & dv) or (svib & dvib) or cl_shared
        if sc <= 0 and not dim_hit:
            continue
        # phase lock：era 圈层一致为软加分，不硬门槛（契约 phase lock 降级）
        phase_bonus = 0.15 if (phase_of(src) & phase_of(dst)) else 0.0
        # 性别确定性软加权（旧库无 g 的降级）：源性别已知时，已知同性候选优先于性别未知候选。
        gender_bonus = 0.0
        gs = gender_of(src)
        if gs != "?" and gender_of(dst) == gs:
            gender_bonus = 0.2
        # 优先级框架 ③：同文化圈命中高权重——东亚按语言圈、多种族国家按肤色（见 culture_realm）。
        # same 已由 culture_realm 判定；这里给显式分值，让「物理的人」主导排序而非仅决定 tier。
        race_bonus = 0.5 if same else 0.0
        # 优先级框架 ④：类型同温层(genre/persona)降为次级佐证，权重从 0.25 降到 0.1，
        # 只用于区分同 persona 的不同人，不主导排序。
        genre_hit = len(src_genre & set(_tags(dst).get("genre") or []))
        genre_bonus = 0.1 * genre_hit
        # 优先级框架 ③：外表(Visual)命中额外加权，确保「像不像」先看脸/气质外表。
        visual_bonus = 0.3 * len(sv & dv)
        # 【2026-12-10 升级】人设一致性（帅不帅×演技四类）是「一级人设维度」，先于 17 维气质：
        #   同类互配（帅实力派↔帅实力派、偶像↔偶像、不帅实力派↔不帅实力派）强加分；
        #   跨阵营（偶像↔不帅实力派）= 人设失配，重罚沉底（只降权不过滤，仍留候选池补位）。
        # 注：摩根/丹泽尔同为不帅实力派→同类互配；藤木(偶像)配李雪健(不帅实力派)→失配沉底。
        # 同阵营内用一维 IU 浓度做次排序（同档优先），不主导跨阵营判定。
        if persona_ok:
            # 人设一致时：「同档优先 + 偶像浓度为次」。
            #   同档匹配奖励：IU 差越小越优先（阿汤哥0→唐尼0 > 埃文斯1，避免脏数据挤掉真同档）；
            #   浓度次要加分：同档内更偶像/更国民的（福山+5）略高于边缘派。
            # 单用 dst_iu 会让 Sunny 派(埃文斯+1)挤掉阿汤哥→唐尼；单用 min 会把藤木
            # 天花板卡平。两者混合兼顾核心验收案例与偶像浓度排序。
            # 注：曾试过再加「同产地圈+0.3」，会破坏康纳利/金城武案例，已回退；
            #     国别偏好由 worker 侧 culture_scope 硬过滤承担，不在此处加权。
            idol_affinity = 0.6 + 0.15 * (2 - abs(dst_iu - src_iu)) + 0.1 * dst_iu
        else:
            idol_affinity = -1.5  # 偶像派配老戏骨：重罚沉底（不过滤）
        # 产地判断已不使用任何先验势能：完全交给用户画像的偏好产地硬过滤（worker 侧
        # culture_scope）。这里不再按产地加权——所谓「欧美日优先」应是用户偏好的结果，
        # 不是算法偏见（用户 2026-12-10 明确撤销）。
        score = (sc + phase_bonus + gender_bonus + genre_bonus
                 + race_bonus + visual_bonus + idol_affinity)
        # tier 判定：【一级人设优先】跨人设阵营（如偶像配不帅实力派），即便气质/肤色命中
        # 也不得进 tier1 同温层——人设失配是硬伤，只能进跨层弱命中池（不过滤，保留补位）。
        dst_idol = bool(set(_tags(dst).get("status") or []) & {"Eco_Idol", "Eco_MultiHyphenate"})
        if not persona_ok:
            tier = 3  # 人设失配（跨阵营）：沉到弱命中池
        elif src_idol and dst_idol and src_circle and idol_circle_of(dst) == src_circle:
            tier = 1  # 同生态圈偶像（日韩/华语）——最强同温层
            score += 2.0 + 0.5 * len(dim_hit)
        elif same and dim_hit:
            tier = 1  # 同温层：同 race + Visual/Vibe 命中
        elif cl or dim_hit:
            tier = 2  # 跨文化平替：anchor 簇命中，或维度命中
        else:
            tier = 3  # 东亚生态等弱命中
        out.append((name, tier, round(score, 4), same, hits))
    out.sort(key=lambda x: (x[1], -x[2]))
    t1 = [x for x in out if x[1] == 1]
    src_eco = set(_tags(src).get("status") or []) & {"Status_Award", "Status_BoxOffice"}
    src_cl = clusters_of(src)
    # 跨文化配额是「高质量联想位」，必须同时满足：
    #   ① anchor 簇命中（契约跨文化核心 40%）
    #   ② 性别确定且同源同类（旧库无 g 时强要求，避免木村拓哉→女演员/汤姆·汉克斯错配）
    #   ③ 等级不低于源（S/A 大牌互配，不塞B级凑数）
    # 不合格的跨文化候选整条剔除（不是降级到 t3），避免凑数冒出威尔·史密斯。
    src_lvl = {"S": 3, "A": 2, "B": 1}.get(src.get("level"), 0)
    src_race = race_of(src)
    def cross_qualified(x):
        if x[1] != 2 or x[3]:
            return False
        rec = seeds[x[0]]
        if not (src_cl & clusters_of(rec)):
            return False
        if gender_of(src) == "?" or gender_of(rec) != gender_of(src):
            return False
        if {"S": 3, "A": 2, "B": 1}.get(rec.get("level"), 0) < src_lvl:
            return False
        # 【2026-12-10 物理特征优先】跨文化配额优先同肤色（跨国不同族仍是平替），
        # 避免「摩根·弗里曼(黑人)配汤姆·克鲁斯/克鲁尼(白人)」这类忽略肤色的错配。
        # 仅当该源同肤色跨文化候选不足时才放开跨肤色（由 eco_rank 排序兜底）。
        return True
    t2_cross = [x for x in out if cross_qualified(x)]
    t2_same = [x for x in out if x[1] == 2 and x[3]]
    cross_names = {x[0] for x in t2_cross}
    # 其余候选（含不合格跨文化）降为普通池，但整体分数已含簇/性别/题材加权
    t3 = [x for x in out if x[0] not in cross_names and x[1] != 1 and x not in t2_same]
    if cross_culture:
        # 跨文化配额内按契约 Eco 权重强化重排：同 Status 派系 + 高等级（资深镜像）优先，
        # 让「藤木直人→肖恩·康纳利/布鲁斯南」这类同气质老牌浮现，而非同簇年轻偶像淹没。
        src_eco = set(_tags(src).get("status") or []) & {"Status_Award", "Status_BoxOffice"}
        # 【2026-12-10 物理特征优先】追星族先看「物理的人」：人设同类 > 国别圈近邻
        # > Status 派系 > 等级。避免「摩根·弗里曼(不帅实力派)配汤姆·克鲁斯(帅实力派)」
        # 这类只按气质簇、忽略人设/肤色的错配。
        src_pc = persona_class(src_name, src)
        src_bucket = talent_region_bucket(src)
        src_realm = culture_realm(src)
        # 【2026-12-10 二维人设】跨文化位也按「帅不帅×演技」四类判人设同类，
        # 与 find_similar 的 persona_compatible 口径统一。摩根/丹泽尔同为不帅实力派→同类。
        def idol_consistent(x):
            return 1 if persona_compatible(src_pc, persona_class(x[0], seeds[x[0]])) else 0
        def same_bucket(x):
            return 1 if talent_region_bucket(seeds[x[0]]) == src_bucket else 0
        # 【2026-12-10 用户订正】「同文化圈」取代单纯 race：东亚按语言圈(华语/日/韩)，
        # 多种族国家(美国)按肤色。克鲁尼(White)给康纳利(White)而非弗里曼(Black)仍成立；
        # 藤木(日)跨文化位若配到东亚人，也优先同语言圈而非华语圈。
        def same_realm(x):
            return 1 if culture_realm(seeds[x[0]]) == src_realm else 0
        def eco_rank(x):
            rec = seeds[x[0]]
            eco = set(_tags(rec).get("status") or [])
            lvl = {"S": 3, "A": 2, "B": 1}.get(rec.get("level"), 0)
            # 【物理特征优先级】同文化圈(东亚=语言圈/美国=肤色) > 偶像身份一致 > 国别圈近邻
            # > Status派系 > 等级 > 分数。追星族认人先看「物理的人」。
            return (same_realm(x), idol_consistent(x), same_bucket(x),
                    len(eco & src_eco), lvl, x[2])
        t2_cross.sort(key=eco_rank, reverse=True)
        keep1 = max(1, int(keep * 0.6))
        cross_quota = min(max(1, keep - keep1), len(t2_cross))
        picked = t1[:keep1] + t2_cross[:cross_quota]
        # 补位优先级：同温层剩余 > 合格跨文化剩余 > 同文化次级 > 不合格跨文化(t3)。
        # 不合格跨文化（无簇命中的跨种族配对）排最后，避免阿汤哥→威尔·史密斯凑数。
        def unpickable(x):
            return 1 if (not x[3] and x[1] == 2 and x[0] not in cross_names) else 0
        t1_rest = sorted(t1[keep1:], key=lambda x: -x[2])
        t2_rest = sorted(t2_cross[cross_quota:], key=lambda x: -x[2])
        t2s_rest = sorted(t2_same, key=lambda x: -x[2])
        t3_rest = sorted(t3, key=lambda x: (unpickable(x), -x[2]))
        picked += (t1_rest + t2_rest + t2s_rest + t3_rest)[:keep - len(picked)]
        return picked[:keep]
    return (t1 + t2_same + t2_cross + t3)[:keep]


# ============ 契约第六节：Tag_Translation 人话文案（标签绝不外显）============
_ANCHOR_WORDS = {
    "Anchor_Mature": "克制、深情且带岁月故事感的成熟魅力",
    "Anchor_Elegant": "从容优雅、含蓄高级的气质",
    "Anchor_Sunny": "明亮温暖、不费力的快乐",
    "Anchor_Rebel": "不羁、反叛、带点锋芒的少年感",
    "Anchor_Melancholy": "带着破碎感和故事气质的忧郁",
    "Anchor_Intense": "强烈、紧绷、有压迫感的存在感",
}
_CLUSTER_WORDS = {
    "Cluster_MatureCharm": "那种克制深情、越品越有味道的成熟魅力",
    "Cluster_Energy": "那种明亮有劲、看着就畅快的能量",
    "Cluster_Melancholy": "那份带着破碎感的故事气质",
}
_VIBE_WORDS = {
    "Elegant": "从容优雅", "Graceful": "优雅得体", "Vibe_Mature": "成熟稳重",
    "Vibe_Charming": "迷人魅力", "Cool": "酷感", "Tough": "硬朗",
    "Sunny": "阳光", "Comic": "幽默", "Rebel": "反叛", "Gloomy": "忧郁",
}


def humanize(src_name, sim_name, tier, same_culture, hit_tags):
    """标签→人话（契约第六节）。标签绝不直接显示。"""
    if not same_culture and tier == 2:
        first = (hit_tags or [None])[0]
        cl = first if first in _CLUSTER_WORDS else ANCHOR_OF_CLUSTER.get(first)
        phrase = _CLUSTER_WORDS.get(cl) or "那种说不清但很对味的气质"
        return "你迷恋 {src} 身上的{phrase}；{sim} 虽隔着重洋，也有同样的回响。".format(
            src=src_name, phrase=phrase, sim=sim_name)
    word = None
    for h in (hit_tags or []):
        if h in _ANCHOR_WORDS:
            word = _ANCHOR_WORDS[h]
            break
        if h in _VIBE_WORDS:
            word = _VIBE_WORDS[h]
            break
        a = PERSONA_ANCHOR.get(h)
        if a:
            word = _ANCHOR_WORDS.get(a)
            break
    word = word or "那种独到的气质"
    return "你喜欢 {src} 的{word}；{sim} 也有相近的味道，或许正合你意。".format(
        src=src_name, word=word, sim=sim_name)


def person_signal(spoken):
    """从画像 spoken_likes 抽 (演员, 导演) 名字列表，兼容 dict / str。"""
    actors, directors = [], []
    for key, out in (("actors", actors), ("directors", directors)):
        for x in ((spoken or {}).get(key) or []):
            if isinstance(x, dict):
                nm = str(x.get("name") or "").strip()
            else:
                nm = str(x).strip()
            if nm:
                out.append(nm)
    return actors, directors


# ============ 用户产地圈约束（2026-12-10）============
# 原则：平替的「跨文化」参照系是用户，不是源影人。用户只接受自己喜欢的产地圈，
# 例如用户喜欢日本+美国 → 藤木直人的中国平替（李雪健/陈道明）不推，只留欧美。
# 口径统一走发现页 REGION_MATRIX 六档：huayu/us/eu/jp/kr/other（与前端一致）。
# 六档文化圈 → 该圈覆盖的国家/地区码（与前端 REGION_EXPAND、后端 _REGION_GROUPS 同口径）
CULTURE_BUCKET_CODES = {
    "huayu": {"cn", "hk", "tw"},
    "us": {"us"},
    "eu": {"eu"},
    "jp": {"jp"},
    "kr": {"kr"},
    "other": {"latam", "sea", "in", "other"},
}
# 任意产地码 → 六档文化圈（覆盖：画像国家码 / 11 桶码 / 种子库 CN/HK/US_CA/Europe 等）
_CODE_TO_BUCKET = {}
for _b, _codes in CULTURE_BUCKET_CODES.items():
    for _c in _codes:
        _CODE_TO_BUCKET[_c] = _b
# 种子库/regions 的补充写法（seed_talents 用 US_CA、Europe、大小写）
_CODE_TO_BUCKET.update({
    "us_ca": "us", "ca": "us", "america": "us", "usa": "us",
    "europe": "eu", "uk": "eu", "gb": "eu", "france": "eu", "fr": "eu",
    "de": "eu", "it": "eu", "es": "eu",
    "china": "huayu", "japan": "jp", "korea": "kr",
    "latam": "other", "sea": "other", "in": "other", "india": "other",
})


def code_bucket(code):
    """单个产地码 → 六档文化圈；未知返回 ''。"""
    return _CODE_TO_BUCKET.get(str(code or "").strip().lower(), "")


def talent_region_bucket(rec):
    """取种子库影人的六档文化圈（regions/region 顶层字段）。"""
    if not rec:
        return ""
    regions = rec.get("regions") or ([rec.get("region")] if rec.get("region") else [])
    for r in regions:
        b = code_bucket(r)
        if b:
            return b
    return ""


def user_culture_scope(profile, by_id=None):
    """从用户画像聚合「接受的产地圈」六档集合。

    信号（OR 合并，取用户明确表态过的）：
      1. preferred_directions.countries —— 偏好测试里勾选的国家（TASTE_COUNTRIES 码）
      2. preferred_regions              —— 显式选的 11 桶地区码
      3. by_id[喜欢电影id].region        —— 用户喜欢的电影产地（若有快照）
    返回六档集合；用户没表态任何产地时返回空集（调用方据此跳过过滤，降级保持现状）。
    """
    scope = set()
    p = profile or {}
    codes = []
    directions = p.get("preferred_directions") or {}
    codes += [str(x).lower() for x in (directions.get("countries") or [])]
    codes += [str(x).lower() for x in (p.get("preferred_regions") or [])]
    for c in codes:
        b = code_bucket(c)
        if b:
            scope.add(b)
    # 喜欢的电影产地：by_id 是 {tmdb_id: card} 快照，卡片带 region/countries
    if by_id:
        for mid in ((p.get("spoken_likes") or {}).get("movies") or []):
            card = by_id.get(int(mid)) if str(mid).lstrip("-").isdigit() else None
            if not card:
                continue
            for c in ([card.get("region")] + list(card.get("countries") or [])):
                b = code_bucket(c)
                if b:
                    scope.add(b)
    return scope
