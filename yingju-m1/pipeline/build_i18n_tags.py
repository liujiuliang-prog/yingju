#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 · 题材 / 体验标签多语言字典

把中文题材与体验标签预翻译为 en / ja / ko / zh-Hant，输出 JSON 供 Worker
读取（KV 键 i18n_tags）。译名以「用户能看懂」为准，不追求逐字直译。
"""
import json
import os

OUT = os.path.abspath(os.path.join(
    os.path.dirname(__file__), "..", "..", "yingju-demo", "cloud", "snapshot", "i18n_tags.json"))

GENRES = {
    "动作": ("Action", "アクション", "액션"),
    "冒险": ("Adventure", "アドベンチャー", "모험"),
    "动画": ("Animation", "アニメ", "애니메이션"),
    "喜剧": ("Comedy", "コメディ", "코미디"),
    "犯罪": ("Crime", "クライム", "범죄"),
    "纪录片": ("Documentary", "ドキュメンタリー", "다큐멘터리"),
    "剧情": ("Drama", "ドラマ", "드라마"),
    "家庭": ("Family", "ファミリー", "가족"),
    "奇幻": ("Fantasy", "ファンタジー", "판타지"),
    "历史": ("History", "歴史", "역사"),
    "恐怖": ("Horror", "ホラー", "공포"),
    "音乐歌舞": ("Music & Musical", "ミュージカル", "뮤지컬"),
    "悬疑惊悚": ("Mystery / Thriller", "ミステリー・スリラー", "미스터리·스릴러"),
    "爱情": ("Romance", "ラブストーリー", "로맨스"),
    "科幻": ("Sci-Fi", "SF", "SF"),
    "电视电影": ("TV Movie", "テレビ映画", "TV 영화"),
    "惊悚": ("Thriller", "スリラー", "스릴러"),
    "战争": ("War", "戦争", "전쟁"),
    "西部": ("Western", "ウエスタン", "서부"),
}

TAGS = {
    # 叙事
    "反转驱动": ("Twist-driven", "どんでん返し", "반전 중심"),
    "多线群像": ("Multi-thread ensemble", "複線群像劇", "다선 군상극"),
    "开放结局": ("Open ending", "オープンエンディング", "열린 결말"),
    "线性流畅": ("Smooth & linear", "なだらかな一本線", "매끄러운 전개"),
    "非线性烧脑": ("Non-linear & mind-bending", "非線形・頭脳派", "비선형 두뇌 서스펜스"),
    # 场面
    "动作武打": ("Martial arts", "アクション・武闘", "무술 액션"),
    "实景质感": ("Practical & grounded", "ロケ中心の質感", "실감나는 로케이션"),
    "室内戏剧": ("Chamber drama", "室内劇", "실내 극"),
    "视效大片": ("Visual spectacle", "視覚効果大作", "시각적 볼거리"),
    "质朴小成本": ("Modest indie", "素朴な低予算", "소박한 저예산"),
    # 基调
    "冷峻严肃": ("Cold & serious", "冷徹な硬調", "냉철하고 진지한"),
    "悲情催泪": ("Tearjerker", "涙腺崩壊", "눈물나는"),
    "温暖治愈": ("Warm & healing", "温かい癒し", "따뜻한 힐링"),
    "热血燃": ("Uplifting", "熱血燃える", "가슴 뜨거운"),
    "轻松幽默": ("Light & funny", "軽快なユーモア", "가볍고 유쾌한"),
    "黑暗压抑": ("Dark & oppressive", "暗く重い", "어둡고 답답한"),
    # 尺度
    "中等": ("Moderate", "中程度", "보통"),
    "全龄安全": ("Family-safe", "全年齢向け", "전 연령"),
    "成人向": ("Adults only", "成人向け", "성인용"),
    # 情绪反应
    "思考回味": ("Thought-provoking", "考えさせる", "생각하게 하는"),
    "恐惧惊悚": ("Scary", "恐怖・スリル", "공포스러운"),
    "感动": ("Moving", "感動的", "감동적인"),
    "欢笑": ("Laugh-out-loud", "爆笑", "웃음 가득"),
    "爽": ("Exhilarating", "爽快", "통쾌한"),
    "紧张悬疑": ("Suspenseful", "緊張感ある謎解き", "긴장감 있는"),
    # 深度
    "作者表达": ("Auteur statement", "作家性あふれる", "작가적 표현"),
    "均衡": ("Well-balanced", "バランス良し", "균형 잡힌"),
    "爆米花娱乐": ("Popcorn fun", "ポップコーン映画", "팝콘 오락"),
    # 节奏
    "张弛有度": ("Well-paced", "緩急つけた展開", "완급 조절"),
    "快": ("Fast-paced", "テンポ速め", "빠른 전개"),
    "慢热": ("Slow burn", "じっくり効く", "천천히 몰입"),
    # 年代 / 片长 / 热度
    "1980s前": ("Pre-1980s", "1980年代以前", "1980년대 이전"),
    "1980s": ("1980s", "1980年代", "1980년대"),
    "1990s": ("1990s", "1990年代", "1990년대"),
    "2000s": ("2000s", "2000年代", "2000년대"),
    "2010s": ("2010s", "2010年代", "2010년대"),
    "2020s": ("2020s", "2020年代", "2020년대"),
    "史诗150+": ("Epic 150+ min", "叙事詩 150分以上", "서사적 150분+"),
    "标准90-120": ("Standard 90-120 min", "標準 90〜120分", "표준 90~120분"),
    "短片≤90": ("Short ≤90 min", "短編 90分以下", "단편 90분 이하"),
    "长120-150": ("Long 120-150 min", "長編 120〜150分", "장편 120~150분"),
    "高热": ("Highly popular", "大人気", "큰 인기"),
    "冷门": ("Hidden gem", "隠れた良作", "숨겨진 명작"),
    # 题材子类
    "亲子成长": ("Family & growing up", "親子の成長", "부모와 자녀의 성장"),
    "人文历史": ("History & humanity", "歴史と人間", "역사와 인간"),
    "人物传记": ("Biography", "人物伝記", "인물 전기"),
    "传记人物": ("Biographical", "伝記もの", "전기 인물"),
    "剑与魔法": ("Sword & sorcery", "剣と魔法", "검과 마법"),
    "功夫武侠": ("Kung fu / Wuxia", "カンフー・武侠", "쿵푸·무협"),
    "历史人物": ("Historical figure", "歴史人物", "역사 인물"),
    "历史正剧": ("Historical drama", "歴史大作", "정통 사극"),
    "古装传奇": ("Costume legend", "時代劇伝奇", "고장 전설"),
    "合家欢": ("Family fun", "家族で楽しむ", "온 가족이 즐기는"),
    "国漫": ("Chinese animation", "中国アニメ", "중국 애니메이션"),
    "太空歌剧": ("Space opera", "宇宙オペラ", "우주 오페라"),
    "家庭伦理": ("Family ethics", "家庭倫理", "가족 윤리"),
    "密室困局": ("Trapped room", "密室サスペンス", "밀실 서스펜스"),
    "心理恐怖": ("Psychological horror", "心理ホラー", "심리 공포"),
    "心理惊悚": ("Psychological thriller", "心理スリラー", "심리 스릴러"),
    "怪物僵尸": ("Monsters & zombies", "怪物・ゾンビ", "괴물·좀비"),
    "悲恋虐心": ("Heartbreaking romance", "切ない恋", "애절한 사랑"),
    "战争史诗": ("War epic", "戦争叙事詩", "전쟁 서사시"),
    "战场写实": ("Realistic warfare", "リアル戦場", "사실적인 전장"),
    "探险寻宝": ("Adventure & treasure", "探検と宝探し", "탐험과 보물찾기"),
    "推理破案": ("Detective mystery", "推理・事件解決", "추리 수사"),
    "敌后谍战": ("Spy thriller", "諜報戦", "첩보전"),
    "日式剧场": ("Japanese cinema", "日本映画", "일본 영화"),
    "时间旅行": ("Time travel", "タイムトラベル", "시간 여행"),
    "末日废土": ("Post-apocalyptic", "荒廃した世界", "종말 이후"),
    "本格推理": ("Classic whodunit", "本格推理", "본격 추리"),
    "枪战火拼": ("Gunfight", "銃撃戦", "총격전"),
    "欧美全家欢": ("Western family film", "洋画ファミリー", "서양 가족영화"),
    "歌舞爱情": ("Musical romance", "ミュージカル恋愛", "뮤지컬 로맨스"),
    "浪漫爱情喜剧": ("Rom-com", "ロマンティックコメディ", "로맨틱 코미디"),
    "爱情喜剧": ("Romantic comedy", "恋愛コメディ", "사랑 코미디"),
    "现代奇幻": ("Modern fantasy", "現代ファンタジー", "현대 판타지"),
    "现实主义": ("Realism", "リアリズム", "사실주의"),
    "生存冒险": ("Survival adventure", "サバイバル冒険", "생존 모험"),
    "盗窃诈骗": ("Heist & con", "強盗・詐欺", "절도와 사기"),
    "硬核科幻": ("Hard sci-fi", "ハードSF", "하드 SF"),
    "社会纪实": ("Social documentary", "社会ドキュメント", "사회 다큐멘터리"),
    "社会议题": ("Social issues", "社会問題", "사회 문제"),
    "神话志怪": ("Myth & folklore", "神話・怪談", "신화와 괴담"),
    "纪实演出": ("Docudrama", "ドキュドラマ", "다큐드라마"),
    "自然地理": ("Nature & geography", "自然・地理", "자연과 지리"),
    "艺术动画": ("Art-house animation", "芸術アニメ", "예술 애니메이션"),
    "荒诞讽刺": ("Absurdist satire", "不条理な風刺", "부조리 풍자"),
    "血浆杀戮": ("Slasher", "スラッシャー", "슬래셔"),
    "警匪对决": ("Cops vs criminals", "刑事と犯人", "경찰과 범인"),
    "赛博朋克": ("Cyberpunk", "サイバーパンク", "사이버펑크"),
    "超自然灵异": ("Supernatural", "超自然現象", "초자연 현상"),
    "超英动作": ("Superhero action", "スーパーヒーロー", "슈퍼히어로 액션"),
    "追逐飙车": ("Chase & racing", "カーチェイス", "추격과 레이싱"),
    "都市爱情": ("Urban romance", "都市の恋", "도시의 사랑"),
    "闹剧恶搞": ("Slapstick & parody", "ドタバタ・パロディ", "코미디와 패러디"),
    "青春纯爱": ("Youth romance", "青春純愛", "청춘 순애"),
    "音乐传记": ("Music biography", "音楽家の伝記", "음악가 전기"),
    "黑帮枭雄": ("Gangster epic", "ギャング超大作", "갱스터 서사"),
    "黑暗童话": ("Dark fairy tale", "ダークファンタジー", "어두운 동화"),
    "黑色幽默": ("Dark comedy", "ブラックユーモア", "블랙 코미디"),
    # 用户心理分析：维度 × 有限枚举（2026-12-07 锁定，强度另存 tag_strength）
    "无": ("None", "なし", "없음"),
    "暗示": ("Implied", "示唆", "암시"),
    "适度": ("Moderate", "適度", "적당함"),
    "血腥": ("Bloody", "血なまぐさい", "피투성이"),
    "慢": ("Slow", "遅い", "느림"),
    "中": ("Medium", "中", "보통"),
    "快": ("Fast", "速い", "빠름"),
    "轻松": ("Light", "軽い", "가벼움"),
    "紧张": ("Tense", "緊張", "긴장감"),
    "压抑": ("Oppressive", "息苦しい", "답답함"),
    "温暖": ("Warm", "温かい", "따뜻함"),
    "冷峻": ("Cold", "冷たい", "냉철함"),
    "荒诞": ("Absurd", "不条理", "부조리"),
    "治愈": ("Healing", "癒し", "힐링"),
    "致郁": ("Depressing", "鬱", "우울함"),
    "爆米花": ("Popcorn", "ポップコーン", "팝콘"),
    "轻度": ("Light", "軽度", "가벼움"),
    "高智商博弈": ("High-IQ game", "知略駆け引き", "고지능 게임"),
    "线性": ("Linear", "線形", "선형"),
    "非线性": ("Non-linear", "非線形", "비선형"),
    "群像": ("Ensemble", "群像", "군상"),
    "单线": ("Single-thread", "単線", "단선"),
    "爽感": ("Exhilarating", "爽快", "통쾌함"),
    "烧脑": ("Mind-bending", "頭を使う", "두뇌 자극"),
    "热血": ("Passionate", "熱血", "열혈"),
    "悬疑": ("Suspenseful", "サスペンス", "서스펜스"),
    "温情": ("Warmhearted", "温情", "따뜻한 정서"),
}

DIMENSIONS = {
    "题材": ("Genre", "ジャンル", "장르"),
    "题材子类": ("Sub-genre", "サブジャンル", "세부 장르"),
    "年代": ("Decade", "年代", "연대"),
    "节奏": ("Pacing", "テンポ", "템포"),
    "氛围": ("Atmosphere", "雰囲気", "분위기"),
    "暴力程度": ("Violence", "暴力度", "폭력 수위"),
    "情感基调": ("Emotional tone", "感情トーン", "감정 톤"),
    "基调": ("Tone", "調べ", "분위기"),
    "情绪反应": ("Mood", "感情", "감정 반응"),
    "场面": ("Spectacle", "スペクタクル", "스펙터클"),
    "叙事": ("Narrative", "物語", "서사"),
    "叙事结构": ("Narrative structure", "物語構造", "서사 구조"),
    "智力参与": ("Intellectual engagement", "知的参加度", "지적 참여도"),
    "深度": ("Depth", "深み", "깊이"),
    "尺度": ("Maturity", "過激度", "수위"),
    "片长": ("Runtime", "上映時間", "상영 시간"),
    "热度": ("Popularity", "人気", "인기"),
}

REGIONS = {
    "中国大陆": ("Mainland China", "中国大陸", "중국 본토"),
    "中国香港·台湾": ("Hong Kong & Taiwan, China", "中国香港・台湾", "중국 홍콩·대만"),
    "日本": ("Japan", "日本", "일본"),
    "韩国": ("South Korea", "韓国", "한국"),
    "美加": ("US & Canada", "米加", "미국·캐나다"),
    "欧洲": ("Europe", "欧州", "유럽"),
    "拉丁美洲": ("Latin America", "ラテンアメリカ", "라틴아메리카"),
    "东南亚": ("Southeast Asia", "東南アジア", "동남아시아"),
    "印度": ("India", "インド", "인도"),
    "全网": ("Worldwide", "全世界", "전 세계"),
}


def pack(d):
    out = {}
    for k, (en, ja, ko) in d.items():
        out[k] = {"en": en, "ja": ja, "ko": ko}
    return out


def main():
    try:
        import opencc
        conv = opencc.OpenCC("s2t")
    except Exception:
        conv = None
    data = {"genres": pack(GENRES), "tags": pack(TAGS),
            "dimensions": pack(DIMENSIONS), "regions": pack(REGIONS)}
    if conv:
        for group in data.values():
            for k, v in group.items():
                v["hant"] = conv.convert(k)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    print(f"[i18n-tags] {OUT}  genres={len(GENRES)} tags={len(TAGS)}")


if __name__ == "__main__":
    main()
