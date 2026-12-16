#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤6：规则层打标（12 维中的可规则化部分）
- 题材子类（58 个）：TMDB keywords 英文映射 + 港式无厘头等特例；每片最多 2 个子类；
- 体验层（部分）：节奏/基调/情绪/场面/叙事/深度/尺度 中可由 keywords 判定的枚举值；
- source='rule'，confidence=0.9；无命中维度留给 AI 层补标。
idempotent：重跑会清空 rule 来源的体验层/子类标签后重建。
"""
import os, json, sqlite3, collections

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
RAW_DIR = os.path.join(DATA_DIR, "raw")

# ---------- 题材子类：keywords（小写、子串匹配）→ 子类 ----------
import re as _re
def _kw_hit(pattern, text):
    """词边界匹配，避免 darkness 命中 dark、warrior 命中 war"""
    return _re.search(r"(?<![a-z])" + _re.escape(pattern) + r"(?![a-z])", text) is not None

SUBCAT = {
    "喜剧": {
        "黑色幽默": ["dark comedy", "black comedy", "black humour", "dark humor"],
        "荒诞讽刺": ["satire", "satirical", "absurdist", "absurd", "mockumentary"],
        # 无厘头（周星驰/mo lei tau）、金凯瑞式癫狂、荒诞闹剧统一归入「闹剧恶搞」，不再单列"无厘头（港式）"
        "闹剧恶搞": ["slapstick", "parody", "spoof", "farce", "gross-out comedy", "mo lei tau", "nonsensical", "hong kong comedy"],
        "浪漫爱情喜剧": ["romantic comedy", "rom com", "romcom"],
    },
    "犯罪": {
        "黑帮枭雄": ["gangster", "triad", "mafia", "yakuza", "mob", "crime boss", "crime syndicate"],
        "推理破案": ["detective", "private investigator", "investigation", "whodunit"],
        "盗窃诈骗": ["heist", "con artist", "con game", "scam", "caper", "bank robbery", "swindle"],
        "警匪对决": ["police", "cop", "police officer", "cops", "law enforcement"],
    },
    "动作": {
        "功夫武侠": ["martial arts", "kung fu", "wuxia", "karate", "sword fight", "brawl"],
        "枪战火拼": ["gunfight", "shootout", "gun battle", "machine gun", "shoot 'em up"],
        "追逐飙车": ["car chase", "car race", "street racing", "highway", "chase"],
        "超英动作": ["superhero", "super power", "superhuman"],
    },
    "科幻": {
        "硬核科幻": ["hard science fiction", "hard sci-fi", "space travel", "space mission", "astronaut"],
        "太空歌剧": ["space opera", "galaxy", "interstellar", "starship", "alien invasion", "space war"],
        "赛博朋克": ["cyberpunk", "cyborg", "hacker", "virtual reality", "dystopia"],
        "末日废土": ["post apocalypse", "post-apocalyptic", "apocalypse", "end of the world", "wasteland"],
        "时间旅行": ["time travel", "time loop", "time machine", "time paradox"],
    },
    "悬疑惊悚": {
        "本格推理": ["whodunit", "locked room", "private detective", "deduction"],
        "心理惊悚": ["psychological thriller", "mind game", "unreliable narrator"],
        "密室困局": ["locked room", "trapped", "escape room", "cabin"],
    },
    "恐怖": {
        "超自然灵异": ["supernatural", "ghost", "haunted", "haunting", "spirit", "exorcism", "paranormal", "demon"],
        "血浆杀戮": ["slasher", "splatter", "gore", "serial killer", "body count", "torture"],
        "心理恐怖": ["psychological horror", "creepy", "unsettling"],
        "怪物僵尸": ["zombie", "monster", "creature", "vampire", "werewolf", "kaiju"],
    },
    "爱情": {
        "青春纯爱": ["first love", "teenage love", "school romance", "puppy love", "youth"],
        "都市爱情": ["urban romance", "city romance", "office romance"],
        "悲恋虐心": ["tragic romance", "unrequited love", "melodrama", "illness", "terminal"],
        "爱情喜剧": ["romantic comedy", "romcom", "love comedy"],
    },
    "剧情": {
        "现实主义": ["realism", "social realism", "kitchen sink", "working class", "poverty"],
        "传记人物": ["biography", "biopic", "based on a true story", "based on true story", "based on real events"],
        "家庭伦理": ["family drama", "dysfunctional family", "family secret", "parent child relationship", "sibling"],
        "社会议题": ["social issues", "social commentary", "class conflict", "injustice", "discrimination", "immigration"],
    },
    "战争": {
        "战争史诗": ["epic", "world war ii", "world war i", "war epic", "battle"],
        "战场写实": ["trench", "battlefield", "combat", "soldier"],
        "敌后谍战": ["spy", "espionage", "resistance", "undercover", "double agent", "spy thriller"],
    },
    "历史": {
        "历史正剧": ["historical drama", "period drama", "period piece", "history"],
        "古装传奇": ["costume drama", "ancient china", "dynasty", "imperial china", "kingdom"],
        "历史人物": ["historical figure", "queen", "emperor", "monarch", "king", "royal"],
    },
    "奇幻": {
        "剑与魔法": ["sword and sorcery", "high fantasy", "wizard", "magic", "sorcery"],
        "神话志怪": ["mythology", "myth", "folklore", "legend", "ghost story", "chinese mythology"],
        "现代奇幻": ["urban fantasy", "secret world", "hidden world"],
        "黑暗童话": ["dark fantasy", "fairy tale", "dark fairy tale", "grimms"],
    },
    "动画": {
        "日式剧场": ["anime", "japanese animation", "studio ghibli"],
        "欧美全家欢": ["family animation", "computer animation", "pixar", "dreamworks", "3d animation"],
        "国漫": ["chinese animation", "donghua"],
        "艺术动画": ["stop motion", "claymation", "art animation", "experimental animation", "rotoscoping"],
    },
    "家庭": {
        "亲子成长": ["coming of age", "child", "childhood", "parent", "single parent", "grandparent"],
        "合家欢": ["family friendly", "wholesome", "feel-good", "family"],
    },
    "冒险": {
        "探险寻宝": ["treasure", "treasure hunt", "quest", "expedition", "lost city", "archaeologist"],
        "生存冒险": ["survival", "wilderness", "cast away", "island", "stranded", "mountaineering"],
    },
    "音乐歌舞": {
        "音乐传记": ["music", "musician", "band", "singer", "rock", "biography"],
        "歌舞爱情": ["musical", "musical romance", "dance", "dancer"],
        "纪实演出": ["concert", "concert film", "live performance", "rockumentary"],
    },
    "纪录片": {
        "自然地理": ["nature", "wildlife", "ocean", "environment", "conservation", "animal"],
        "人文历史": ["history", "civilization", "art", "architecture", "culture"],
        "社会纪实": ["social", "poverty", "war documentary", "journalism", "true crime"],
        "人物传记": ["biographical", "portrait", "interview", "memoir"],
    },
}

# ---------- 体验层：keywords → 维度枚举（可规则化的部分） ----------
EXP_RULES = {
    "节奏": {
        "快": ["action packed", "fast paced", "nonstop", "thrill ride", "high octane"],
        "张弛有度": ["slow burn"],  # 实际 slow burn 更接近慢热，见下
        "慢热": ["slow burn", "slow paced", "meditative", "contemplative", "slow cinema", "slice of life"],
    },
    "基调": {
        "热血燃": ["inspiring", "inspirational", "underdog", "sports", "perseverance", "triumph"],
        "温暖治愈": ["heartwarming", "feel good", "wholesome", "healing", "cozy", "uplifting"],
        "轻松幽默": ["light-hearted", "lighthearted", "comedy", "fun", "playful", "witty"],
        "冷峻严肃": ["serious", "grim", "stark", "realism", "social realism", "bleak"],
        "黑暗压抑": ["depressing", "hopeless", "tragedy", "dark and gritty", "nihilistic"],
        "悲情催泪": ["tearjerker", "tragic", "sad", "heartbreaking", "loss", "grief", "mourning"],
    },
    "情绪反应": {
        "爽": ["crowd pleaser", "revenge", "vigilante", "action hero", "badass", "one man army"],
        "紧张悬疑": ["suspense", "tense", "gripping", "edge of your seat", "page turner"],
        "恐惧惊悚": ["horror", "scary", "frightening", "creepy"],
        "欢笑": ["funny", "hilarious", "laugh out loud", "comedy"],
        "感动": ["touching", "moving", "emotional", "heartfelt", "sentimental"],
        "思考回味": ["thought provoking", "philosophical", "existential", "cerebral", "allegory"],
    },
    "场面": {
        "视效大片": ["visually striking", "special effects", "vfx", "spectacle", "epic scale", "imax", "blockbuster"],
        "动作武打": ["martial arts", "fight", "brawl", "stunt", "choreography"],
        "实景质感": ["location shooting", "practical effects", "on location", "natural light"],
        "室内戏剧": ["chamber drama", "chamber piece", "one room", "single location", "stage play"],
        "质朴小成本": ["low budget", "independent film", "indie", "minimalist", "mumblecore"],
    },
    "叙事": {
        "线性流畅": ["linear", "straightforward"],
        "多线群像": ["ensemble", "anthology", "multiple storylines", "interlocking", "portmanteau"],
        "非线性烧脑": ["nonlinear", "non-linear", "fragmented", "dreamlike", "surreal"],
        "反转驱动": ["plot twist", "twist ending", "surprise ending", "unreliable narrator"],
        "开放结局": ["open ending", "ambiguous ending", "ambiguous"],
    },
    "深度": {
        "爆米花娱乐": ["popcorn", "popcorn flick", "escapism", "summer blockbuster", "crowd pleaser"],
        "均衡": [],
        "作者表达": ["art house", "arthouse", "auteur", "festival", "film festival", "personal film", "avant-garde", "experimental"],
    },
    "尺度": {
        "全龄安全": ["family friendly", "wholesome", "suitable for children", "kids"],
        "中等": [],
        "成人向": ["violence", "graphic violence", "brutal", "disturbing", "sexual content", "nudity", "drug", "gore", "profanity"],
    },
}

def main():
    db = sqlite3.connect(os.path.join(DATA_DIR, "mirror.db"))
    db.execute("PRAGMA journal_mode=WAL")
    # 清空历史 rule 层子类/体验标签（保留题材/年代/片长/热度结构层）
    db.execute("DELETE FROM tag WHERE dimension='题材子类' OR dimension IN "
               "('节奏','基调','情绪反应','场面','叙事','深度','尺度')")
    db.commit()

    stats = collections.Counter()
    sub_movies, exp_movies = set(), set()
    rows = []
    for fn in os.listdir(RAW_DIR):
        if not fn.endswith(".json"): continue
        try:
            with open(os.path.join(RAW_DIR, fn), encoding="utf-8") as f:
                d = json.load(f)
        except Exception:
            continue
        tid = d.get("id")
        if not tid: continue
        kws = " | ".join(k["name"].lower() for k in (d.get("keywords") or {}).get("keywords") or [])
        genres = set()
        for g in d.get("genres") or []:
            from importlib import import_module
            genres.add(g.get("name"))
        # 题材（zh）需从 tag 表拿中文名，这里直接读 movie 表
        row = db.execute("SELECT genres, domain FROM movie WHERE tmdb_id=?", (tid,)).fetchone()
        genre_names = set(json.loads(row[0])) if row and row[0] else set()

        # ---- 子类：题材选中才展开，每片最多 2 个 ----
        subs, sub_src = set(), set()
        for gname in genre_names:
            for sub, pats in SUBCAT.get(gname, {}).items():
                for p in pats:
                    if _kw_hit(p, kws) and sub not in subs:
                        subs.add(sub); sub_src.add(gname)
                        if len(subs) >= 2: break
                if len(subs) >= 2: break
            if len(subs) >= 2: break
        # 犯罪/动作类 keywords 直接命中也计入（避免题材名不匹配）
        if len(subs) < 2:
            for gname, subs_map in SUBCAT.items():
                if gname not in genre_names: continue
                for sub, pats in subs_map.items():
                    if sub in subs: continue
                    for p in pats:
                        if _kw_hit(p, kws):
                            subs.add(sub)
                            if len(subs) >= 2: break
                    if len(subs) >= 2: break
                if len(subs) >= 2: break
        for s in subs:
            rows.append((tid, "题材子类", s, 0.9, "rule")); sub_movies.add(tid)

        # ---- 体验层 ----
        for dim, levels in EXP_RULES.items():
            hits = []
            for level, pats in levels.items():
                if not pats: continue
                if any(_kw_hit(p, kws) for p in pats):
                    hits.append(level)
            # 多值维度限幅：基调≤2 情绪≤3 叙事≤2（提案口径）
            limit = {"情绪反应": 3, "基调": 2, "叙事": 2}.get(dim, 1)
            for h in hits[:limit]:
                rows.append((tid, dim, h, 0.85, "rule")); exp_movies.add(tid)

        stats["done"] += 1

    db.executemany("INSERT OR REPLACE INTO tag VALUES (?,?,?,?,?)", rows)
    db.commit()
    # 用户心理分析 7 维标签（每维一个主标签），不对外暴露；规则见 build_psych_tags.py
    try:
        from build_psych_tags import build as build_psych
        build_psych(db)
    except Exception as e:
        print("心理标签层跳过：", e)
    total = db.execute("SELECT COUNT(*) FROM movie").fetchone()[0]
    print(f"规则层打标完成：处理 {stats['done']} 部")
    print(f"  子类覆盖：{len(sub_movies)}/{total} 部（{len(sub_movies)*100//max(total,1)}%）")
    print(f"  体验层覆盖：{len(exp_movies)}/{total} 部（{len(exp_movies)*100//max(total,1)}%）——缺口留给 AI 层")
    print(f"  新增标签 {len(rows)} 条")

if __name__ == "__main__":
    main()
