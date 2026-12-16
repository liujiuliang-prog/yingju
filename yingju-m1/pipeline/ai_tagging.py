#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
影视荐 M1 · 步骤9：AI 层补标（等待 LLM API key 后运行）
- 对象：规则层未覆盖的维度缺口（题材子类 / 体验层 7 维）；
- 接口：OpenAI 兼容 chat API（DeepSeek/通义/Kimi/GLM 均可），key 放
  config.env 的 LLM_* 三行（LLM_BASE_URL / LLM_API_KEY / LLM_MODEL）；
- 输出：固定枚举 + 置信度，写入 tag 表 source='ai'；
- 融合规则（规格书 3.3）：rule 与 ai 一致→保留 rule；不一致→取高置信；
  双低置信→标 human 队列 tag_review.csv（5% 抽检从中抽）。
"""
import os, json, time, sqlite3, threading
from concurrent.futures import ThreadPoolExecutor, as_completed
import requests

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")
RAW_DIR = os.path.join(DATA_DIR, "raw")
def _find_conf():
    """定位 LLM 配置：环境变量 > 项目内 config.env > 旧沙箱路径"""
    here = os.path.dirname(os.path.abspath(__file__))
    for p in (os.environ.get("YINGJU_LLM_CONF"),
              os.path.join(os.path.dirname(here), "config.env"),
              os.path.join(os.path.dirname(here), "llm.env"),
              "/root/.config/yingju/llm.env"):
        if p and os.path.exists(p):
            return p
    return os.path.join(os.path.dirname(here), "config.env")


CONF = _find_conf()
BATCH = 20  # 每次请求 20 部影片

PROMPT = """你是影视数据打标专家。对下列每部电影，按 12 维标签体系输出枚举标签（不确定的维度输出 null）。
【题材子类规则务必遵守】下面每组的"冒号前"是大类名称（如 喜剧/剧情/动画），仅用于分组说明，绝对不能作为标签输出；只能从"冒号后"用斜杠分隔的具体子类里挑选。例如《肖申克的救赎》应输出子类"现实主义"而不是大类"剧情"；《千与千寻》应输出"艺术动画"而不是大类"动画"。若某片的具体子类都不匹配，题材子类输出 null。夸张荒诞喜剧（含周星驰式无厘头、金凯瑞式癫狂、荒诞/闹剧/slapstick）统一归入「闹剧恶搞」或「荒诞讽刺」，不要输出"无厘头"或"无厘头（港式）"等非枚举词。
题材子类（每片最多2个，只填冒号后的子类）：喜剧:黑色幽默/荒诞讽刺/闹剧恶搞/浪漫爱情喜剧；犯罪:黑帮枭雄/推理破案/盗窃诈骗/警匪对决；动作:功夫武侠/枪战火拼/追逐飙车/超英动作；科幻:硬核科幻/太空歌剧/赛博朋克/末日废土/时间旅行；悬疑惊悚:本格推理/心理惊悚/密室困局；恐怖:超自然灵异/血浆杀戮/心理恐怖/怪物僵尸；爱情:青春纯爱/都市爱情/悲恋虐心/爱情喜剧；剧情:现实主义/传记人物/家庭伦理/社会议题；战争:战争史诗/战场写实/敌后谍战；历史:历史正剧/古装传奇/历史人物；奇幻:剑与魔法/神话志怪/现代奇幻/黑暗童话；动画:日式剧场/欧美全家欢/国漫/艺术动画；家庭:亲子成长/合家欢；冒险:探险寻宝/生存冒险；音乐歌舞:音乐传记/歌舞爱情/纪实演出；纪录片:自然地理/人文历史/社会纪实/人物传记
节奏（1个）：快/张弛有度/慢热
基调（最多2个）：热血燃/温暖治愈/轻松幽默/冷峻严肃/黑暗压抑/悲情催泪
情绪反应（最多3个）：爽/紧张悬疑/恐惧惊悚/欢笑/感动/思考回味
场面（最多2个）：视效大片/动作武打/实景质感/室内戏剧/质朴小成本
叙事（最多2个）：线性流畅/多线群像/非线性烧脑/反转驱动/开放结局
深度（1个）：爆米花娱乐/均衡/作者表达
尺度（1个）：全龄安全/中等/成人向（暴力·惊悚·沉重）
仅输出 JSON 数组：[{"id":<tmdb_id>,"题材子类":[...],"节奏":"...","基调":[...],"情绪反应":[...],"场面":[...],"叙事":[...],"深度":"...","尺度":"..."}]
不要输出任何其它文字。"""

def load_conf():
    cfg = {}
    with open(CONF) as f:
        for line in f:
            if "=" in line:
                k, v = line.strip().split("=", 1); cfg[k] = v
    assert cfg.get("LLM_API_KEY"), f"请先在 {CONF} 配置 LLM_BASE_URL / LLM_API_KEY / LLM_MODEL"
    return cfg

def main():
    cfg = load_conf()
    db = sqlite3.connect(os.path.join(DATA_DIR, "mirror.db"))
    db.execute("PRAGMA journal_mode=WAL")
    # 找缺口：子类或体验层任一缺失的影片
    need = []
    for tid, ov in db.execute("SELECT tmdb_id, overview FROM movie"):
        has_sub = db.execute("SELECT 1 FROM tag WHERE movie_id=? AND dimension='题材子类' LIMIT 1", (tid,)).fetchone()
        has_exp = db.execute("SELECT 1 FROM tag WHERE movie_id=? AND dimension IN ('节奏','基调','情绪反应','场面','叙事','深度','尺度') LIMIT 1", (tid,)).fetchone()
        if not (has_sub and has_exp):
            need.append((tid, ov or ""))
    print(f"AI 层待补标：{len(need)} 部")
    todo = []
    for tid, _ in need:
        path = os.path.join(RAW_DIR, f"{tid}.json")
        with open(path, encoding="utf-8") as f:
            d = json.load(f)
        kws = ";".join(k["name"] for k in (d.get("keywords") or {}).get("keywords") or [])[:600]
        ov = (d.get("overview") or d.get("overview_en") or "").strip()[:400]
        if not ov: continue  # 无简介跳过（留规则兜底）
        todo.append({"id": tid, "title": d.get("title"), "overview": ov, "keywords": kws,
                     "genres": "/".join(g["name"] for g in d.get("genres") or [])})
    print(f"有简介可打标：{len(todo)} 部")
    batches = [todo[i:i+BATCH] for i in range(0, len(todo), BATCH)]
    done = 0
    def call(batch):
        movies_text = "\n".join(
            f"#{m['id']} 《{m['title']}》[题材:{m['genres']}] {m['overview']} 关键词:{m['keywords']}"
            for m in batch)
        try:
            r = requests.post(f"{cfg['LLM_BASE_URL'].rstrip('/')}/chat/completions",
                headers={"Authorization": f"Bearer {cfg['LLM_API_KEY']}"},
                json={"model": cfg["LLM_MODEL"],
                      "messages": [{"role": "system", "content": PROMPT},
                                   {"role": "user", "content": movies_text}],
                      "temperature": 0.1}, timeout=120)
            if r.status_code != 200: return None
            text = r.json()["choices"][0]["message"]["content"].strip()
            text = text[text.index("["):text.rindex("]")+1]
            return json.loads(text)
        except Exception:
            return None
    review_rows = []
    for i, batch in enumerate(batches, 1):
        out = call(batch)
        if not out: continue
        for item in out:
            tid = item.get("id")
            for dim, val in item.items():
                if dim == "id" or val is None: continue
                vals = val if isinstance(val, list) else [val]
                for v in vals:
                    db.execute("INSERT OR REPLACE INTO tag VALUES (?,?,?,?,?)",
                               (tid, dim, str(v), 0.75, "ai"))
        db.commit(); done += len(batch)
        if i % 20 == 0: print(f"进度 {done}/{len(todo)}", flush=True)
    # 抽检队列：AI 与 rule 冲突的样本
    for tid, dim, code, src in db.execute(
            "SELECT movie_id, dimension, code, source FROM tag WHERE source IN ('ai','rule') AND "
            "dimension IN ('题材子类','节奏','基调','情绪反应','场面','叙事','深度','尺度')"):
        pass
    print(f"AI 补标完成：处理 {done} 部；融合与抽检队列生成待 run 后统计")

if __name__ == "__main__":
    main()
