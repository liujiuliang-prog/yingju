# -*- coding: utf-8 -*-
"""生成艺人种子名单页（v1.2，1041 主条目 + 8 线上别名入口）。"""
import json, os, html

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SEED = os.path.join(ROOT, 'yingju-demo', 'cloud', 'snapshot', 'seed_talents.json')
OUT = os.path.join(ROOT, 'output', '艺人种子名单-v1.2.html')

d = json.load(open(SEED, encoding='utf-8'))
meta = d['meta']
talents = d['talents']

# 线上 seed 接口额外展开的 8 个可查询别名入口（worker 自动展开，本地快照不含）
online_aliases = {
    "哈利·贝瑞": "哈里·贝瑞",
    "埃迪·墨菲": "艾迪·墨菲",
    "塞缪尔·杰克逊": "塞缪尔·L·杰克逊",
    "汤姆·霍兰德": "汤姆·赫兰德",
    "玛戈特·罗比": "玛格特·罗比",
    "罗伯特·唐尼": "小罗伯特·唐尼",
    "西恩·潘": "肖恩·潘",
    "阿诺德·施瓦辛格": "阿诺·施瓦辛格",
}
for alias, canon in online_aliases.items():
    assert canon in talents, (alias, canon)

REGION_LABEL = {
    'CN': '中国大陆', 'HK': '中国香港', 'TW': '中国台湾', 'JP': '日本',
    'KR': '韩国', 'US_CA': '美加', 'Europe': '欧洲', 'Other': '其它',
}
ROLE_LABEL = {'Actor': '演员', 'Director': '导演'}
LEVEL_LABEL = {'S': 'S 级', 'A': 'A 级', 'B': 'B 级'}
TAG_LABEL = {
    'EastAsian': '东亚', 'White': '白人', 'SSEA': '东南亚', 'Black': '黑人', 'Latino': '拉美',
    'Drama': '剧情', 'Action': '动作', 'RomCom': '喜剧爱情', 'Crime': '犯罪', 'Thriller': '惊悚',
    'SciFi': '科幻', 'Comic': '喜剧', 'History': '历史', 'Adventure': '冒险', 'Fantasy': '奇幻',
    'Horror': '恐怖', 'Mystery': '悬疑',
    'Vibe_Mature': '成熟', 'Elegant': '优雅', 'Cool': '酷感', 'Gloomy': '阴郁', 'Tough': '硬朗',
    'Graceful': '从容', 'Vibe_Charming': '魅力', 'Sunny': '阳光', 'Rebel': '反叛',
    'Visual_VisualKei': '视觉系', 'Visual_Classic': '古典气质',
    'Status_Award': '获奖', 'Status_BoxOffice': '票房', 'Eco_Idol': '偶像',
    'Vibe_FanBase': '粉丝向', 'Eco_MultiHyphenate': '多栖', 'Vibe_National': '国民度',
    'Status_Character': '性格派',
    'Era_AsiaNew': '亚洲新生代', 'Era_HollywoodNew': '好莱坞新生代',
    'Era_HKClassic': '港片经典', 'Era_CNMainland': '内地实力派',
    'Era_EuroIndie': '欧洲文艺', 'Era_HollywoodOld': '好莱坞黄金时代',
}

people = []
for k, v in talents.items():
    t = v.get('tags') or {}
    alias_list = v.get('aliases') or []
    people.append({
        'name': k,
        'role': v.get('role', 'Actor'),
        'region': v.get('region', 'Other'),
        'level': v.get('level', 'B'),
        'race': t.get('race', ''),
        'genre': t.get('genre') or [],
        'persona': t.get('persona') or [],
        'status': t.get('status') or [],
        'era': t.get('era') or [],
        'aliases': alias_list,
        'aliasEntry': False,
    })
for alias, canon in online_aliases.items():
    people.append({
        'name': alias, 'role': 'Actor', 'region': talents[canon].get('region', 'US_CA'),
        'level': talents[canon].get('level', 'A'), 'race': '', 'genre': [], 'persona': [],
        'status': [], 'era': [], 'aliases': [], 'aliasEntry': True, 'canon': canon,
    })

data_json = json.dumps(people, ensure_ascii=False, separators=(',', ':')).replace('</', '<\\/')
meta_json = json.dumps(meta, ensure_ascii=False).replace('</', '<\\/')
labels_json = json.dumps({**REGION_LABEL, **ROLE_LABEL, **LEVEL_LABEL, **TAG_LABEL}, ensure_ascii=False).replace('</', '<\\/')

HTML = r'''<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>艺人种子名单 · 品味 v1.2</title>
<style>
:root{--bg:#0E1116;--panel:#161A21;--panel2:#1C2029;--line:#2A2F3A;--text:#ECEEF3;--dim:#8B92A5;--gold:#E7B54A;--s:#E7B54A;--a:#7FB3E8;--b:#8B92A5}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font:14px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif}
header{position:sticky;top:0;z-index:10;background:rgba(14,17,22,.96);backdrop-filter:blur(8px);border-bottom:1px solid var(--line);padding:14px 20px}
h1{margin:0;font-size:20px;font-weight:900;letter-spacing:.5px}
h1 small{font-size:12px;color:var(--dim);font-weight:500;margin-left:8px}
.bar{display:flex;flex-wrap:wrap;gap:10px;align-items:center;margin-top:12px}
input[type=search]{flex:1;min-width:220px;height:38px;border-radius:999px;border:1px solid var(--line);background:var(--panel2);color:var(--text);padding:0 16px;outline:none;font-size:14px}
input[type=search]:focus{border-color:var(--gold)}
select{height:38px;border-radius:999px;border:1px solid var(--line);background:var(--panel2);color:var(--text);padding:0 12px;outline:none}
button.exp{cursor:pointer;height:38px;border-radius:999px;border:1px solid var(--gold);background:transparent;color:var(--gold);padding:0 14px;font-size:13px}
button.exp:hover{background:rgba(231,181,74,.12)}
main{max-width:1180px;margin:0 auto;padding:20px}
.stats{display:grid;grid-template-columns:repeat(auto-fit,minmax(128px,1fr));gap:10px;margin-bottom:18px}
.stat{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:12px 14px}
.stat b{display:block;font-size:24px;line-height:1.2;font-weight:900}
.stat span{font-size:11px;color:var(--dim)}
.dist{background:var(--panel);border:1px solid var(--line);border-radius:12px;padding:12px 16px;margin-bottom:20px;display:flex;flex-wrap:wrap;gap:8px 18px;font-size:12px;color:var(--dim)}
.dist b{color:var(--text);font-size:13px}
.note{background:#1a1710;border:1px solid #4a3c1c;border-radius:12px;padding:12px 16px;margin-bottom:20px;font-size:12px;color:#d9c79a}
section{margin-bottom:28px}
h2{font-size:16px;margin:0 0 10px;padding-bottom:8px;border-bottom:1px solid var(--line)}
h2 span{font-size:11px;color:var(--dim);font-weight:500;margin-left:8px}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(230px,1fr));gap:8px}
.p{background:var(--panel);border:1px solid var(--line);border-radius:10px;padding:9px 11px;display:flex;flex-direction:column;gap:5px;min-height:74px}
.p.alias{opacity:.78;border-style:dashed}
.nm{font-size:14px;font-weight:700}
.lv{display:inline-block;min-width:18px;text-align:center;border-radius:5px;font-size:10px;font-weight:900;padding:1px 5px;margin-right:6px;vertical-align:2px}
.lv.S{background:var(--s);color:#1a1205}.lv.A{background:var(--a);color:#09131f}.lv.B{background:#333947;color:#c3c9d6}
.tags{font-size:10px;color:var(--dim);line-height:1.5}
.canon{font-size:11px;color:var(--gold)}
.alias-of{font-size:10px;color:var(--dim)}
.empty{display:none;padding:40px;text-align:center;color:var(--dim)}
@media(max-width:640px){header{padding:12px 14px}main{padding:14px}.grid{grid-template-columns:repeat(auto-fill,minmax(150px,1fr))}}
</style>
</head>
<body>
<header>
  <h1>艺人种子名单 <small id="ver"></small></h1>
  <div class="bar">
    <input type="search" id="q" placeholder="搜索姓名 / 别名，例如：帕西诺、施瓦辛格">
    <select id="f-region"><option value="">全部地区</option></select>
    <select id="f-role"><option value="">全部身份</option><option value="Actor">演员</option><option value="Director">导演</option></select>
    <select id="f-level"><option value="">全部等级</option><option value="S">S 级</option><option value="A">A 级</option><option value="B">B 级</option></select>
    <button class="exp" id="exp">导出 CSV</button>
  </div>
</header>
<main>
  <div class="stats" id="stats"></div>
  <div class="dist" id="dist"></div>
  <div class="note" id="note"></div>
  <div id="list"></div>
  <div class="empty" id="empty">没有匹配的艺人，换个关键词试试。</div>
</main>
<script>
const PEOPLE=__DATA__;
const META=__META__;
const L=__LABELS__;
const $=s=>document.querySelector(s);
const esc=s=>String(s).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
$('#ver').textContent=META.version+' · '+META.date+' · 主条目 '+META.total;
const REGIONS=['CN','HK','TW','JP','KR','US_CA','Europe','Other'];
const regionCount=r=>PEOPLE.filter(p=>!p.aliasEntry&&p.region===r).length;
const stat=(n,t)=>`<div class="stat"><b>${n}</b><span>${t}</span></div>`;
$('#stats').innerHTML=stat(PEOPLE.filter(p=>!p.aliasEntry).length,'主条目')+stat(PEOPLE.filter(p=>!p.aliasEntry&&p.role==='Actor').length,'演员')+stat(PEOPLE.filter(p=>!p.aliasEntry&&p.role==='Director').length,'导演')+stat(META.levels.S,'S 级')+stat(META.levels.A,'A 级')+stat(META.levels.B,'B 级')+stat(PEOPLE.filter(p=>p.aliasEntry).length,'别名入口');
$('#dist').innerHTML='<b>地区分布</b>'+REGIONS.map(r=>`<span>${L[r]} <b>${regionCount(r)}</b></span>`).join('');
$('#note').innerHTML='别名入口（8 项）由服务端自动展开，点击时归一到标准名，不计入 1041 主条目；导演 168 人统一归入「其它／导演」组。别名：'+Object.keys(__ALIASES__).map(esc).join('、');
for(const r of REGIONS)$('#f-region').insertAdjacentHTML('beforeend',`<option value="${r}">${L[r]}</option>`);
function tags(p){
  const pick=(arr,n)=>arr.slice(0,n).map(x=>L[x]||x).join(' · ');
  const out=[];
  if(p.race)out.push(pick([p.race],1));
  if(p.genre.length)out.push('题材 '+pick(p.genre,3));
  if(p.persona.length)out.push('气质 '+pick(p.persona,2));
  if(p.status.length)out.push('标签 '+pick(p.status,2));
  if(p.era.length)out.push('代际 '+pick(p.era,1));
  return out.join(' ｜ ');
}
function card(p){
  const alias=p.aliasEntry?`<div class="canon">→ ${esc(p.canon)}${p.aliases.length?'（另有别名：'+p.aliases.map(esc).join('、')+'）':''}</div>`:'';
  return `<div class="p${p.aliasEntry?' alias':''}"><div class="nm"><span class="lv ${p.level}">${p.level}</span>${esc(p.name)}</div>${alias}<div class="tags">${tags(p)||'别名入口 · 无独立软标签'}</div></div>`;
}
function render(){
  const q=$('#q').value.trim().toLowerCase(), r=$('#f-region').value, role=$('#f-role').value, lv=$('#f-level').value;
  const hit=PEOPLE.filter(p=>{
    if(r&&p.region!==r)return false;
    if(role&&p.role!==role)return false;
    if(lv&&p.level!==lv)return false;
    if(q&&![p.name,p.canon||'',...(p.aliases||[])].some(x=>String(x).toLowerCase().includes(q)))return false;
    return true;
  });
  const groups=new Map();
  for(const p of hit){
    const key=(p.role==='Director')?'导演':L[p.region]||p.region;
    if(!groups.has(key))groups.set(key,[]);
    groups.get(key).push(p);
  }
  const rank={S:0,A:1,B:2};
  $('#list').innerHTML=[...groups.entries()].map(([g,arr])=>{
    arr.sort((a,b)=>(a.aliasEntry-b.aliasEntry)||(rank[a.level]-rank[b.level])||a.name.localeCompare(b.name,'zh'));
    return `<section><h2>${esc(g)} <span>${arr.length} 人</span></h2><div class="grid">${arr.map(card).join('')}</div></section>`;
  }).join('');
  $('#empty').style.display=hit.length?'none':'block';
}
['q','f-region','f-role','f-level'].forEach(id=>$('#'+id).addEventListener('input',render));
$('#exp').addEventListener('click',()=>{
  const rows=[['姓名','身份','地区','等级','别称/归一','题材','气质','标签','代际']];
  for(const p of PEOPLE)rows.push([p.name,L[p.role]||p.role,L[p.region]||p.region,p.level,p.aliasEntry?'→'+p.canon:(p.aliases||[]).join('、'),(p.genre||[]).map(x=>L[x]||x).join(' '),(p.persona||[]).map(x=>L[x]||x).join(' '),(p.status||[]).map(x=>L[x]||x).join(' '),(p.era||[]).map(x=>L[x]||x).join(' ')]);
  const csv='\ufeff'+rows.map(row=>row.map(x=>'"'+String(x).replace(/"/g,'""')+'"').join(',')).join('\r\n');
  const a=document.createElement('a');a.href=URL.createObjectURL(new Blob([csv],{type:'text/csv;charset=utf-8'}));a.download='艺人种子名单-v1.2.csv';a.click();setTimeout(()=>URL.revokeObjectURL(a.href),3000);
});
render();
</script>
</body>
</html>'''
HTML = (HTML.replace('__DATA__', data_json).replace('__META__', meta_json)
        .replace('__LABELS__', labels_json)
        .replace('__ALIASES__', json.dumps(online_aliases, ensure_ascii=False).replace('</', '<\\/')))
with open(OUT, 'w', encoding='utf-8') as f:
    f.write(HTML)
print('WROTE', OUT, len(HTML), 'chars', len(people), 'rows')
