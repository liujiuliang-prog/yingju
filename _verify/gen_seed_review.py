#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 seed_talents_review.html：v1.1 一线影人种子库核对清单。
数据源唯一：cloud/snapshot/seed_talents.json。按 region 分组，展示 role/level/regions/标签。
"""
import json, os, html

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JSN = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot", "seed_talents.json")
OUT = os.path.join(ROOT, "_verify", "seed_talents_review.html")

CN = {
    "Era_HKClassic": "港片黄金期", "Era_CNMainland": "内地", "Era_AsiaNew": "亚洲新生代",
    "Era_HollywoodOld": "好莱坞黄金期", "Era_HollywoodNew": "好莱坞新生代", "Era_EuroIndie": "欧洲文艺",
    "Status_Award": "奖项派", "Status_BoxOffice": "票房派", "Status_Character": "性格演员",
    "Eco_Idol": "偶像生态", "Eco_MultiHyphenate": "多栖", "Vibe_National": "国民级", "Vibe_FanBase": "粉丝向",
    "Elegant": "优雅", "Vibe_Charming": "魅力", "Gloomy": "阴郁", "Tough": "硬汉", "Cool": "酷",
    "Graceful": "温婉", "Sunny": "阳光", "Comic": "喜剧", "Rebel": "叛逆", "Vibe_Mature": "成熟",
    "Visual_VisualKei": "视觉系", "Visual_Classic": "古典美",
    "Drama": "剧情", "Action": "动作", "Crime": "犯罪", "Thriller": "惊悚", "RomCom": "爱情喜剧",
    "History": "历史", "SciFi": "科幻", "Fantasy": "奇幻", "Adventure": "冒险", "Horror": "恐怖",
    "Mystery": "悬疑", "Actor": "演员", "Director": "导演",
    "CN": "中国大陆", "HK": "中国香港", "TW": "中国台湾", "JP": "日本", "KR": "韩国",
    "US_CA": "美加", "Europe": "欧洲", "Other": "其它大区", "Director": "导演",
    "S": "S 核心", "A": "A 中坚", "B": "B 长尾",
}
def cn(x): return CN.get(x, x)

REGION_ORDER = ["CN", "HK", "TW", "JP", "KR", "US_CA", "Europe", "Other", "Director"]
data = json.load(open(JSN, encoding="utf-8"))
talents = data["talents"]
meta = data["meta"]

groups = {r: [] for r in REGION_ORDER}
for n, t in talents.items():
    groups.setdefault(t.get("region", "Other"), []).append((n, t))

groups_html = []
for region in REGION_ORDER:
    rows = groups.get(region, [])
    if not rows:
        continue
    items = []
    for n, t in rows:
        tags = t.get("tags", {})
        lv = t.get("level", "A")
        regions = t.get("regions", [])
        badges = []
        for tagset in (tags.get("era", []), tags.get("status", []), tags.get("persona", [])):
            for v in tagset:
                badges.append(f'<span class="tag">{html.escape(cn(v))}</span>')
        g = "/".join(cn(x) for x in (tags.get("genre") or [])[:2])
        multi = (" ".join(f'<span class="rg">{html.escape(cn(r))}</span>' for r in regions if r != region))
        items.append(
            f'<label class="person lv-{lv}" data-name="{html.escape(n)}" data-search="{html.escape((n+" "+" ".join(badges)+" "+g).lower())}">'
            f'<input type="checkbox" class="miss">'
            f'<span class="lv">{cn(lv)}</span>'
            f'<span class="nm">{html.escape(n)}</span>'
            f'<span class="rg-wrap">{multi}</span>'
            f'<span class="meta">{"".join(badges)}</span>'
            f'<span class="genre">{g}</span>'
            f'</label>'
        )
    s = sum(1 for _, t in rows if t.get("level") == "S")
    a = sum(1 for _, t in rows if t.get("level") == "A")
    b = sum(1 for _, t in rows if t.get("level") == "B")
    groups_html.append(
        f'<section class="grp"><h2>{cn(region)} · {len(rows)} 人<span class="sub">S {s} / A {a} / B {b}</span></h2>'
        f'<div class="grid">{"".join(items)}</div></section>'
    )

levels = meta.get("levels", {})
page = f"""<!DOCTYPE html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>一线影人种子库 v1.1 · 核对清单</title>
<style>
:root{{--gold:#c9a227;--ink:#191c22;--sub:#6b7280;--line:#e6e3da;--bg:#faf9f6;--card:#fff}}
*{{box-sizing:border-box}}body{{margin:0;background:var(--bg);color:var(--ink);font:14px/1.5 -apple-system,"Microsoft YaHei",sans-serif}}
header{{padding:22px 28px 16px;border-bottom:1px solid var(--line);background:#fff;position:sticky;top:0;z-index:5}}
h1{{margin:0;font-size:22px;font-weight:800}}h1 b{{color:var(--gold)}}
.head-row{{display:flex;gap:16px;align-items:center;flex-wrap:wrap;margin-top:10px}}
.stat{{font-size:13px;color:var(--sub)}}.stat em{{font-style:normal;color:var(--ink);font-weight:700}}
input[type=search]{{flex:1;min-width:220px;padding:9px 12px;border:1px solid var(--line);border-radius:10px;font-size:14px;outline:none}}
button{{padding:9px 14px;border:1px solid var(--gold);background:#fff;color:#8a6d10;border-radius:10px;font-size:13px;font-weight:700;cursor:pointer}}
button:hover{{background:#fdf7e3}}
main{{padding:18px 28px 60px;max-width:1500px;margin:0 auto}}
.grp{{margin-bottom:26px}}.grp h2{{font-size:16px;margin:0 0 10px;padding-bottom:8px;border-bottom:2px solid var(--line)}}
.sub{{font-size:12px;color:var(--sub);font-weight:400;margin-left:10px}}
.grid{{display:grid;grid-template-columns:repeat(auto-fill,minmax(300px,1fr));gap:8px}}
.person{{display:flex;align-items:center;gap:7px;padding:8px 10px;background:var(--card);border:1px solid var(--line);border-radius:10px;cursor:pointer;transition:.15s}}
.person:hover{{border-color:var(--gold);box-shadow:0 2px 10px rgba(201,162,39,.12)}}
.person.marked{{background:#fdf2f2;border-color:#d9534f}}
.person .lv{{font-size:10px;padding:1px 5px;border-radius:5px;background:#eef2f7;color:#557;white-space:nowrap;font-weight:800}}
.person.lv-S .lv{{background:#fdf3d8;color:#8a6d10}}
.person.lv-B .lv{{background:#f0f0f0;color:#999}}
.person .nm{{font-weight:700;white-space:nowrap}}
.person .rg-wrap{{display:flex;gap:2px;flex:none}}
.person .rg{{font-size:9px;color:#587;background:#eef4f7;border-radius:4px;padding:1px 3px;white-space:nowrap}}
.person .meta{{display:flex;flex-wrap:wrap;gap:3px;flex:1;min-width:0}}
.person .tag{{font-size:10px;color:#777;background:#f5f4f0;border-radius:4px;padding:1px 4px;white-space:nowrap}}
.person .genre{{font-size:10px;color:#9a8b5a;white-space:nowrap}}
.person input{{accent-color:#d9534f;width:15px;height:15px;flex:none}}
footer{{position:fixed;bottom:0;left:0;right:0;background:#fff;border-top:1px solid var(--line);padding:10px 28px;display:flex;gap:12px;align-items:center;z-index:5;font-size:13px}}
#out{{flex:1;min-width:0;color:var(--sub)}}#out b{{color:#d9534f}}
.help{{font-size:12px;color:var(--sub);margin-top:6px}}
</style></head><body>
<header>
  <h1>一线影人种子库 <b>v1.1 · 核对清单</b></h1>
  <div class="head-row">
    <span class="stat">共 <em>{meta['total']}</em> 人（演员 <em>{meta['actors']}</em> / 导演 <em>{meta['directors']}</em>）· S <em>{levels.get('S',0)}</em> / A <em>{levels.get('A',0)}</em> / B <em>{levels.get('B',0)}</em> · {meta['date']} · {meta['version']}</span>
    <input type="search" id="q" placeholder="搜索姓名 / 标签，如：布鲁斯南、堺雅人、偶像生态">
    <button id="reset">清除勾选</button>
    <button id="copy">复制移除名单</button>
  </div>
  <div class="help">勾选你认为「不该算一线 / 需移除」的人；漏掉的库外人请在对话里直接告诉我。点姓名行即可勾选。</div>
</header>
<main id="list">{''.join(groups_html)}</main>
<footer><span id="out">已勾选 <b>0</b> 人</span><span class="stat">核对完把名单发我，我来改库。</span></footer>
<script>
const q=document.getElementById('q'), out=document.getElementById('out');
function refresh(){{
  let n=0;
  document.querySelectorAll('.person').forEach(el=>{{
    const hit=!q.value.trim()||el.dataset.search.includes(q.value.trim().toLowerCase());
    el.style.display=hit?'':'none';
    const m=el.querySelector('.miss').checked; if(m&&hit)n++;
    el.classList.toggle('marked',m);
  }});
  out.innerHTML=`已勾选 <b>${{n}}</b> 人`;
}}
document.querySelectorAll('.person').forEach(el=>{{
  const cb=el.querySelector('.miss');
  cb.addEventListener('change',refresh);
  el.addEventListener('click',e=>{{ if(e.target!==cb){{cb.checked=!cb.checked;refresh();}} }});
}});
q.addEventListener('input',refresh);
document.getElementById('reset').onclick=()=>{{document.querySelectorAll('.miss').forEach(c=>c.checked=false);refresh();}};
document.getElementById('copy').onclick=()=>{{
  const names=[...document.querySelectorAll('.person')].filter(el=>el.querySelector('.miss').checked).map(el=>el.dataset.name);
  const t= names.length ? '需移除/复核：'+names.join('、') : '（未勾选）';
  navigator.clipboard.writeText(t).then(()=>alert('已复制：'+t));
}};
refresh();
</script></body></html>"""
open(OUT, "w", encoding="utf-8").write(page)
print("生成", OUT, len(page), "字符")
