#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""影视荐 M1 · 步骤7：数据包统计报告"""
import os, json, sqlite3, collections

DATA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data")

def main():
    m = sqlite3.connect(os.path.join(DATA_DIR, "mirror.db"))
    d = sqlite3.connect(os.path.join(DATA_DIR, "douban.db"))
    out = []
    total = m.execute("SELECT COUNT(*) FROM movie").fetchone()[0]
    out.append(f"## 影视荐库 · M1 数据包统计\n")
    out.append(f"**影片总量：{total} 部**（TMDB 口径 {m.execute('SELECT COUNT(*) FROM movie WHERE douban_score IS NULL').fetchone()[0]} + 豆瓣口径华语 {m.execute('SELECT COUNT(*) FROM movie WHERE douban_score IS NOT NULL').fetchone()[0]}）\n")
    out.append("### 六域分布")
    names = {1:"中国大陆", 2:"中国香港·台湾", 3:"日本", 4:"韩国", 5:"北美", 6:"欧洲"}
    for dom, n in m.execute("SELECT domain, COUNT(*) FROM movie GROUP BY domain ORDER BY COUNT(*) DESC"):
        out.append(f"- {names.get(dom, dom)}：{n} 部")
    qt = dict(m.execute("SELECT quality_tier, COUNT(*) FROM movie GROUP BY quality_tier"))
    out.append(f"\n### 质量档位\n- 精品档（≥7.0）：{qt.get(1,0)} 部\n- 入库线档：{qt.get(0,0)} 部\n")
    out.append("### 年代分布")
    for y, n in m.execute("SELECT (year/10)*10 AS d, COUNT(*) FROM movie WHERE year GROUP BY d ORDER BY d"):
        out.append(f"- {y}s：{n}")
    out.append("\n### 标签覆盖（规则层）")
    ntag = m.execute("SELECT COUNT(*) FROM tag").fetchone()[0]
    nmov = m.execute("SELECT COUNT(DISTINCT movie_id) FROM tag").fetchone()[0]
    for dim, n in m.execute("SELECT dimension, COUNT(*) FROM tag GROUP BY dimension ORDER BY COUNT(*) DESC"):
        cov = m.execute("SELECT COUNT(DISTINCT movie_id) FROM tag WHERE dimension=?", (dim,)).fetchone()[0]
        out.append(f"- {dim}：{n} 条 / 覆盖 {cov} 部（{cov*100//max(total,1)}%）")
    sub_cov = m.execute("SELECT COUNT(DISTINCT movie_id) FROM tag WHERE dimension='题材子类'").fetchone()[0]
    exp_cov = m.execute("SELECT COUNT(DISTINCT movie_id) FROM tag WHERE dimension IN ('节奏','基调','情绪反应','场面','叙事','深度','尺度')").fetchone()[0]
    out.append(f"\n**AI 层补标缺口**：子类缺 {total-sub_cov} 部、体验层缺 {total-exp_cov} 部\n")
    out.append("### 豆瓣对齐")
    tiers = dict(d.execute("SELECT tier, COUNT(*) FROM douban_align GROUP BY tier"))
    out.append(f"- 三元强匹配（high）：{tiers.get('high',0)} 部")
    out.append(f"- 自动入库·低置信（medium）：{tiers.get('medium',0)} 部")
    out.append(f"- 人工抽检队列（low）：{tiers.get('low',0)} 部")
    out.append(f"- 无匹配（none）：{tiers.get('none',0)} 部")
    psize = 0
    for root, _, files in os.walk(DATA_DIR):
        psize += sum(os.path.getsize(os.path.join(root, f)) for f in files)
    for root, _, files in os.walk(os.path.join(DATA_DIR, "posters")):
        pass
    poster_dir = os.path.join(DATA_DIR, "posters")
    if os.path.isdir(poster_dir):
        sz = 0
        for root, _, files in os.walk(poster_dir):
            sz += sum(os.path.getsize(os.path.join(root, f)) for f in files)
        out.append(f"\n### 体积\n- 海报：{sz/1024/1024:.0f} MB\n- 数据目录合计：{psize/1024/1024:.0f} MB")
    report = "\n".join(out)
    with open(os.path.join(DATA_DIR, "M1-统计报告.md"), "w", encoding="utf-8") as f:
        f.write(report)
    print(report)

if __name__ == "__main__":
    main()
