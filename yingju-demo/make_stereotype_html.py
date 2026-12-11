# -*- coding: utf-8 -*-
"""把刻板印象分组 CSV 渲染成一个可交互的单页演示（数据内嵌，离线可看）。"""
import csv, json, os

WS = "/workspace"
OUT = "/workspace/刻板印象分组演示.html"

def read(p):
    with open(p, encoding="utf-8-sig") as f:
        return list(csv.DictReader(f))

groups = []
for r in read(os.path.join(WS, "刻板印象平替_组总览.csv")):
    groups.append({
        "name": r["刻板印象组"],
        "count": int(r["人数"]),
        "why": r["判定依据(人话)"],
        "members": [m.strip() for m in r["成员名单"].split("/") if m.strip()],
    })

people = []
for r in read(os.path.join(WS, "刻板印象平替_艺人明细.csv")):
    people.append({
        "name": r["艺人"], "race": r["种族"], "gender": r["性别"],
        "camp": r["派别"], "circle": r["作品圈(语言代理)"],
        "groupLabels": [g.strip() for g in r["所属刻板印象组"].split("；")],
    })

payload = {"groups": groups, "people": people}
data_json = json.dumps(payload, ensure_ascii=False).replace("</", "<\\/")

TPL = r"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>刻板印象标签分组 · 平替演示</title>
<style>
  :root{--bg:#0f1115;--card:#1a1d24;--line:#2b3038;--txt:#e8eaed;--sub:#9aa0a8;--acc:#ff6b6b;--acc2:#4ec9b0}
  *{box-sizing:border-box}
  body{margin:0;background:var(--bg);color:var(--txt);font-family:-apple-system,"PingFang SC","Microsoft YaHei",sans-serif;line-height:1.6}
  .hd{padding:26px 24px 18px;border-bottom:1px solid var(--line)}
  h1{margin:0 0 8px;font-size:22px}
  .hd p{margin:4px 0;color:var(--sub);font-size:13px;max-width:900px}
  .warn{margin-top:12px;padding:10px 12px;border:1px solid #6b4a1f;background:#2b2113;color:#e8b866;border-radius:8px;font-size:12px;max-width:900px}
  .wrap{max-width:1120px;margin:0 auto;padding:18px 16px 60px}
  .toolbar{display:flex;gap:10px;flex-wrap:wrap;margin-bottom:14px}
  .toolbar input,.toolbar select{background:var(--card);border:1px solid var(--line);color:var(--txt);padding:9px 12px;border-radius:8px;font-size:14px}
  .toolbar input{flex:1;min-width:180px}
  .stat{color:var(--acc2);font-size:13px;margin-bottom:14px}
  .grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(320px,1fr));gap:14px}
  .card{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:14px}
  .gname{font-size:15px;font-weight:600;color:#fff}
  .cnt{color:var(--sub);font-size:12px;font-weight:400;margin-left:8px}
  .why{color:var(--sub);font-size:12px;margin:8px 0 10px;line-height:1.5}
  .chips{display:flex;flex-wrap:wrap;gap:5px}
  .chip{background:#262b33;border:1px solid #333a44;color:var(--txt);font-size:12px;padding:3px 8px;border-radius:20px}
  .more{color:var(--acc2);font-size:12px;cursor:pointer;user-select:none}
  .hide{display:none}
  .empty{color:var(--sub);padding:30px;text-align:center}
  mark{background:var(--acc);color:#000;border-radius:2px;padding:0 1px}
</style>
</head>
<body>
<div class="hd">
  <h1>刻板印象标签分组 · 平替演示</h1>
  <p>思路：不比对人脸，改用「有共同人话标签就放一组，同组互为平替」。每组判定只用 v2 数据已有的客观字段（种族 / 性别 / 派别 / 外观 / 气质 / 身份 / 年代圈 / 幽默）。一人可进多组。</p>
  <p>试试：搜「克鲁尼」看老绅士组、搜「赵丽颖」看小花旦组、按「粤语/繁中圈(港片)」筛出港片群。</p>
  <div class="warn">数据局限（不瞎猜、如实标注）：① 口音、具体语言无字段，用「作品圈」代理，无法真正按简中/繁中/粤语精确切分；② 搭档数据里艾迪·墨菲、杰米·福克斯等黑人被误标为 White；③ 库里混入 14 位导演（诺兰、斯皮尔伯格等）。这些源数据问题未擅自改动。</div>
</div>
<div class="wrap">
  <div class="toolbar">
    <input id="q" placeholder="输入艺人姓名，如 克鲁尼 / 周星驰 / 藤木直人">
    <select id="circle"><option value="">全部作品圈</option></select>
  </div>
  <div class="stat" id="stat"></div>
  <div class="grid" id="grid"></div>
</div>
<script>
const DATA = __DATA__;
const circleSel=document.getElementById('circle'), q=document.getElementById('q');
const pmap={}; DATA.people.forEach(p=>pmap[p.name]=p);
[...new Set(DATA.people.map(p=>p.circle))].sort().forEach(c=>{
  const o=document.createElement('option');o.textContent=c;o.value=c;circleSel.appendChild(o);
});
function render(){
  const kw=q.value.trim(), cc=circleSel.value;
  let shown=0, names=new Set();
  const html=DATA.groups.map((g,gi)=>{
    let mem=g.members.filter(n=>{
      const p=pmap[n];
      if(cc && (!p||p.circle!==cc)) return false;
      if(kw && !n.includes(kw)) return false;
      return true;
    });
    if(!mem.length) return '';
    shown++; mem.forEach(n=>names.add(n));
    const li=mem.slice(0,16).map(n=>'<span class="chip">'+(kw?n.replace(kw,'<mark>'+kw+'</mark>'):n)+'</span>').join('');
    const rest=mem.slice(16).map(n=>'<span class="chip hide x'+gi+'">'+n+'</span>').join('');
    const more=mem.length>16?'<span class="more" onclick="expand('+gi+',this)">展开其余 '+(mem.length-16)+' 人 ▾</span>':'';
    return '<div class="card"><div class="gname">'+g.name+'<span class="cnt">'+mem.length+' 人</span></div>'+
      '<div class="why">'+g.why+'</div><div class="chips">'+li+rest+more+'</div></div>';
  }).join('');
  document.getElementById('grid').innerHTML=html||'<div class="empty">没有匹配的分组 / 艺人</div>';
  document.getElementById('stat').textContent='显示 '+shown+' 个分组 · '+names.size+' 位艺人（可跨组重叠）';
}
function expand(gi,el){
  document.querySelectorAll('.x'+gi).forEach(e=>e.classList.remove('hide'));
  el.style.display='none';
}
q.addEventListener('input',render);
circleSel.addEventListener('change',render);
render();
</script>
</body>
</html>"""

open(OUT, "w", encoding="utf-8").write(TPL.replace("__DATA__", data_json))
print("written", OUT, "| groups", len(groups), "| people", len(people))
