# v0.8.9：前端点心用标准名归一（seed 接口别名键带 c=标准名）
import io
p = 'yingju-demo/static/index.html'
s = io.open(p, encoding='utf-8').read()
orig = s

# 1) 加 canonName helper（放在 loadCrewPreferences 之前）
anchor = "// v0.8.4 演职员交互：种子库名单、已喜欢影人、人名链接、心形点心、退出批量上报。\n"
helper = """// v0.8.9：详情页译名 -> 种子库标准名（seed 接口对别名键回传 c=标准名）
function canonName(n){ const r=state.seedTalents&&state.seedTalents[String(n||'')]; return (r&&r.c)||String(n||''); }
"""
assert s.count(anchor) == 1
s = s.replace(anchor, helper + anchor)

# 2) 加载已喜欢影人时用标准名做 key
old = "const nm=x&&(x.name||x.id); if(nm)state.personLikes[String(nm)]=true;"
new = "const nm=x&&(x.name||x.id); if(nm)state.personLikes[canonName(String(nm))]=true;"
assert s.count(old) == 1, s.count(old)
s = s.replace(old, new)

# 3) 两处渲染的 liked 判断用标准名
old_liked = "const liked=!!state.personLikes[nm];"
new_liked = "const liked=!!state.personLikes[canonName(nm)];"
assert s.count(old_liked) == 2, s.count(old_liked)
s = s.replace(old_liked, new_liked)

# 4) toggleCrewLike：入参 raw 用于就地更新 DOM，标准名用于存储与上报
old_toggle = """function toggleCrewLike(btn){
  if(!isAuthed()){ toast(t('登录后可评价影人')); return; }
  const name=btn.dataset.crewLike, role=btn.dataset.role||'actor';
  const liked=!state.personLikes[name];
  if(liked)state.personLikes[name]=true; else delete state.personLikes[name];
  // 就地更新所有同名行，不重建整棵详情
  $$('#detail-box [data-crew-like="'+CSS.escape(name)+'"]').forEach(x=>{
    x.classList.toggle('on',liked);x.setAttribute('aria-pressed',liked?'true':'false');x.textContent=liked?'♥':'♡';
  });
  // 记草稿（同名覆盖：只保留最后一次表态），退出详情时批量上报
  state.detailLikeDraft=state.detailLikeDraft.filter(x=>x.name!==name);
  state.detailLikeDraft.push({name,role,action:liked?'like':'unlike'});
}"""
new_toggle = """function toggleCrewLike(btn){
  if(!isAuthed()){ toast(t('登录后可评价影人')); return; }
  const raw=btn.dataset.crewLike, role=btn.dataset.role||'actor';
  const name=canonName(raw); // v0.8.9：别名点心统一落到标准名
  const liked=!state.personLikes[name];
  if(liked)state.personLikes[name]=true; else delete state.personLikes[name];
  // 就地更新所有同名行（按详情页原始译名匹配），不重建整棵详情
  $$('#detail-box [data-crew-like="'+CSS.escape(raw)+'"]').forEach(x=>{
    x.classList.toggle('on',liked);x.setAttribute('aria-pressed',liked?'true':'false');x.textContent=liked?'♥':'♡';
  });
  // 记草稿（标准名覆盖：只保留最后一次表态），退出详情时批量上报
  state.detailLikeDraft=state.detailLikeDraft.filter(x=>x.name!==name);
  state.detailLikeDraft.push({name,role,action:liked?'like':'unlike'});
}"""
assert old_toggle in s
s = s.replace(old_toggle, new_toggle)

assert s != orig
io.open(p, 'w', encoding='utf-8', newline='').write(s)
print('v0.8.9 seed alias frontend patch applied')
