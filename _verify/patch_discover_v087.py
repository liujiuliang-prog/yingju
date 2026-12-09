#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.7：发现页筛选顺序（类型/国家地区/语言/题材/年代/排序）+ 年份两端刻度。"""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FILES = [os.path.join(ROOT, "yingju-demo", "static", "index.html"),
         os.path.join(ROOT, "yingju-demo", "static", "webapp.html")]

OLD_GROUPS = """    {key:'sort',title:t('排序'),multi:false,opts:[['hot',t('热度')],['rating',t('评分')],['year',t('新旧')]]},
    {key:'type',title:t('类型'),multi:false,opts:[['all',t('全部')],['movie',t('电影')],['series',t('电视剧')],['variety',t('综艺')]]},
    {key:'regions',title:t('国家/地区'),multi:true,opts:REGION_MATRIX.map(([label,code])=>[code,t(label)])},
    {key:'langTags',title:t('语言/字幕'),multi:true,matrix:true,opts:LANG_MATRIX.flatMap(g=>g.items.map(([label,code])=>[code,t(label)]))},
    {key:'genres',title:t('题材'),multi:true,opts:genreOpts}"""
NEW_GROUPS = """    {key:'type',title:t('类型'),multi:false,opts:[['all',t('全部')],['movie',t('电影')],['series',t('电视剧')],['variety',t('综艺')]]},
    {key:'regions',title:t('国家/地区'),multi:true,opts:REGION_MATRIX.map(([label,code])=>[code,t(label)])},
    {key:'langTags',title:t('语言'),multi:true,matrix:true,opts:LANG_MATRIX.flatMap(g=>g.items.map(([label,code])=>[code,t(label)]))},
    {key:'genres',title:t('题材'),multi:true,opts:genreOpts},
    {key:'sort',title:t('排序'),multi:false,opts:[['hot',t('热度')],['rating',t('评分')],['year',t('新旧')]]}"""

OLD_TICKS = """<div class="yr-ticks">${YEAR_STOPS.map((s,i)=>`<span class="${YEAR_KEY_TICKS.includes(i)?'key':''}" style="left:calc(10px + (100% - 20px) * ${i}/${YMAX_STOP})">${esc(yearStopLabel(i,true))}</span>`).join('')}</div>"""
NEW_TICKS = """<div class="yr-ticks"><span class="key" id="tick-lo"></span><span class="key" id="tick-hi"></span></div>"""

OLD_PAINT = """      const lab=$('#year-range-label'); if(lab)lab.textContent=yearRangeText([a,b]);
      return [a,b];"""
NEW_PAINT = """      const lab=$('#year-range-label'); if(lab)lab.textContent=yearRangeText([a,b]);
      // v0.8.7：年份刻度只显示当前区间两端，随滑块实时移动；区间重合时只留一个。
      const tl=$('#tick-lo'), th=$('#tick-hi');
      if(tl){tl.style.left=`calc(10px + (100% - 20px) * ${a/YMAX_STOP})`;tl.textContent=yearStopLabel(a,true);}
      if(th){th.style.display=a===b?'none':'';th.style.left=`calc(10px + (100% - 20px) * ${b/YMAX_STOP})`;th.textContent=yearStopLabel(b,true);}
      return [a,b];"""


def patch(path):
    s = open(path, encoding="utf-8").read()
    assert OLD_GROUPS in s, "groups: " + path
    s = s.replace(OLD_GROUPS, NEW_GROUPS, 1)
    assert OLD_TICKS in s, "ticks: " + path
    s = s.replace(OLD_TICKS, NEW_TICKS, 1)
    assert OLD_PAINT in s, "paint: " + path
    s = s.replace(OLD_PAINT, NEW_PAINT, 1)

    # 重排面板 Accordion 顺序：类型 → 国家地区 → 语言 → 题材 → 年代 → 排序
    start = s.index('    `<div class="fd-body">')
    end = s.index('    </div>`+', start)
    block = s[start:end]
    lines = block.split("\n")
    acc_lines = {}
    for ln in lines:
        for key in ("type", "regions", "langTags", "genres", "year", "sort"):
            if "${acc('" + key + "'" in ln:
                acc_lines[key] = ln
                break
    assert len(acc_lines) == 6, "acc lines: " + str(list(acc_lines))
    head = lines[0]
    new_lines = [head] + [acc_lines[k] for k in ("type", "regions", "langTags", "genres", "year", "sort")]
    s = s[:start] + "\n".join(new_lines) + "\n" + s[end:]
    open(path, "w", encoding="utf-8", newline="").write(s)
    print("patched", path, len(s))


if __name__ == "__main__":
    for f in FILES:
        patch(f)
