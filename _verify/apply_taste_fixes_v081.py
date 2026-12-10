# -*- coding: utf-8 -*-
"""v0.8.1 偏好测试页修复：候选海报化、题材术语、产地文案层级、统一选项色、剧集推断。"""
import io

P = r'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/static/taste-test.html'
s = io.open(P, encoding='utf-8').read()


def rep(old, new, label, count=1):
    global s
    n = s.count(old)
    assert n == count, (label, 'expected', count, 'got', n)
    s = s.replace(old, new, count)
    print('OK', label)


# 1) 候选结果从 38px 小图改为大海报卡 + 下方确认按钮
rep('''.results{margin-top:8px;display:flex;flex-direction:column;gap:6px;max-height:230px;overflow-y:auto}
.res{display:flex;align-items:center;gap:10px;border:1px solid var(--line);background:#0D141C;border-radius:10px;padding:8px}
.res img{width:38px;height:38px;object-fit:cover;border-radius:7px;background:#1B2633}
.res .who{flex:1;min-width:0}
.res .who b{display:block;font-size:13px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.res .who span{font-size:11px;color:var(--dim)}
.res button{border:1px solid var(--accent);background:rgba(232,176,75,.15);color:var(--accent2);border-radius:8px;padding:6px 10px;font-size:12px;font-weight:800;cursor:pointer}''',
    '''.results{margin-top:10px;display:grid;grid-template-columns:repeat(auto-fill,minmax(132px,1fr));gap:12px;max-height:420px;overflow-y:auto;padding:2px}
.res{display:flex;flex-direction:column;gap:7px;border:1px solid var(--line);background:#0D141C;border-radius:12px;padding:8px;min-width:0}
.res img{width:100%;aspect-ratio:2/3;object-fit:cover;border-radius:8px;background:#1B2633}
.res .who{min-width:0}
.res .who b{display:block;font-size:12px;line-height:1.4;height:34px;overflow:hidden;text-overflow:ellipsis;white-space:normal}
.res .who span{font-size:10px;color:var(--dim);display:block;height:28px;overflow:hidden}
.res button{width:100%;border:1px solid var(--accent);background:rgba(232,176,75,.15);color:var(--accent2);border-radius:8px;padding:8px;font-size:12px;font-weight:800;cursor:pointer}''',
    '候选海报卡片样式')

# 2) 去掉「不喜欢」红色，四个选项统一颜色（避免误认为不喜欢是缺省）
rep('''.verdicts button.confirm{background:rgba(33,230,193,.18);border-color:var(--ok);color:var(--ok)}
.verdicts [data-v="dislike"]{color:#FF9AA6}
.verdicts [data-v="unknown"]{color:var(--dim)}''',
    '''.verdicts button.confirm{background:rgba(33,230,193,.18);border-color:var(--ok);color:var(--ok)}
.verdicts button{color:var(--text)}''',
    '统一判断项颜色')

# 3) 题材术语：18 剧情 → 剧情片(Drama)；去掉「电视电影」(10770，是载体不是故事类型)
rep('''  try{S.opts=await api('/v1/taste/options');}catch(e){$('#stage').innerHTML='<div class="card err">选项加载失败：'+esc(e.message)+'</div>';return;}''',
    '''  try{
    S.opts=await api('/v1/taste/options');
    // v0.8.1：题材是故事类型，不是电影/电视这种载体。
    // 18=Drama 显示为「剧情片」并标注英文；10770=TV Movie 属载体，从题材列表移除。
    if(S.opts&&Array.isArray(S.opts.genres)){
      S.opts.genres=S.opts.genres.filter(g=>Number(g.id)!==10770).map(g=>
        Number(g.id)===18?{...g,name:'剧情片 · Drama'}:g);
    }
  }catch(e){$('#stage').innerHTML='<div class="card err">选项加载失败：'+esc(e.message)+'</div>';return;}''',
    '题材术语与去载体项')

# 4) 产地页文案层级：大标题提问，小字解释「国家/地区可以跳过」
rep('''  el.innerHTML=`<div class="step-head"><div class="kicker">④ 你想看哪里的故事</div><h1>国家 / 地区可以跳过</h1><p>国别是比类型更稳的信号。欧洲保持整体选项，生成候选时会展开到具体国家。</p></div>''',
    '''  el.innerHTML=`<div class="step-head"><div class="kicker">④ 产地偏好</div><h1>你喜欢看哪里的故事？</h1><p class="sub-note">国家 / 地区可以跳过。让我们据此推荐你喜欢产地的电影；不选时按题材从各来源均匀取样。欧洲保持整体选项，生成候选时会展开到具体国家。</p></div>''',
    '产地页文案层级')

rep('''.step-head p{font-size:13px;color:var(--dim);line-height:1.7;margin:0}''',
    '''.step-head p{font-size:13px;color:var(--dim);line-height:1.7;margin:0}
.step-head p.sub-note{font-size:12px;color:var(--dim);opacity:.85}''',
    '产地说明小字样式')

# 5) 第二步流程去掉「喜欢的电视剧」组：用户要求按电影口味推断剧集，不必单独问
rep("""  {key:'series',kind:'tv',label:'喜欢的电视剧',short:'剧集',unit:'部',ph:'输入一部剧名，例如：权力的游戏 / Breaking Bad'},\n""",
    '', '移除电视剧输入组')

rep('''<p>这里填的是你喜欢的<strong>影视作品</strong>（电影、电视剧都可以，分开填）。输入一个关键词即可，从 TMDB 全库结果里点选确认，之后自动再出现一个空框；填完一类点「下一项」。全部选填，数量不限。</p>''',
    '''<p>这里填的是你喜欢的<strong>电影</strong>和<strong>影人</strong>。输入一个关键词即可，从 TMDB 全库结果里点选作品、再看海报点确认，之后自动再出现一个空框；填完一类点「下一项」。全部选填，数量不限。</p>''',
    '第二步说明改电影影人')

# 6) 候选列表 HTML：海报已由 CSS 放大，补确认按钮文案更明确
rep('''<button data-pick="${g.key}" data-payload="${payload}">确认</button>''',
    '''<button data-pick="${g.key}" data-payload="${payload}">+ 喜欢这部</button>''',
    '候选确认按钮文案')

# 7) 小档案：去掉「你提到的电视剧」行，改为按电影口味推断剧集的说明
rep('''    <div class="line">你提到的电视剧：已确认 <b>${series}</b> 部。 <button class="link" data-edit="2">修改</button></div>''',
    '''    <div class="line">剧集口味：根据你的电影偏好推断（例如喜欢《偷天陷阱》这类犯罪 / 悬疑片，会推荐《绝命毒师》《绝命律师》；喜欢喜剧则推荐《老友记》）。 <button class="link" data-edit="2">修改电影偏好</button></div>''',
    '小档案剧集推断说明')

# 8) 已测过用户：档案回填后默认展示小档案（已有值即缺省，可点修改），不再重复走第一步
rep('''      if(Q.get('from')==='account')S.step=6;''',
    '''      // v0.8.1：已有档案（含年龄/性别）即以旧值为缺省，直接从第 6 步小档案展示；
      // 想重新测请带 ?edit=new 或点小档案里的「重新测试」。
      if(d.profile)S.step=6;''',
    '已测用户直接进小档案')

# 9) 小档案加「重新测试」按钮（清草稿 + edit=new 从头开始）
rep('''  <div class="card"><div class="err hidden" id="save-err"></div><button class="btn primary" id="save-taste">保存我的观影口味小档案</button><button class="btn hidden" id="go-home">返回品味首页</button></div>`;''',
    '''  <div class="card"><div class="err hidden" id="save-err"></div><button class="btn primary" id="save-taste">保存我的观影口味小档案</button><button class="btn" id="retest" style="margin-left:8px">重新测试</button><button class="btn hidden" id="go-home">返回品味首页</button></div>`;''',
    '小档案加重测按钮')

rep('''  $('#go-home').onclick=()=>{location.href='index.html';};''',
    '''  $('#retest').onclick=()=>{clearDraft();location.href='taste-test.html?edit=new'+(S.token?'&t=1':'');};
  $('#go-home').onclick=()=>{location.href='index.html';};''',
    '重测按钮绑定')

io.open(P, 'w', encoding='utf-8', newline='\n').write(s)
print('DONE taste-test.html', len(s))
