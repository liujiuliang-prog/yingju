#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.4 前端补丁2：绑定函数 + 种子库/喜欢加载 + 退出批量上报 + init 挂钩。"""
import io
P = "yingju-demo/static/index.html"
s = io.open(P, encoding="utf-8").read()

# ---------- 1. 在 bindDetailActions 之后插入新函数 ----------
anchor = '''function detailIsCurrent(c){const o=$('#detail-overlay');return o.classList.contains('on')&&!o.classList.contains('hidden')&&state.detailKey===c._key;}'''
assert anchor in s
funcs = '''// v0.8.4 演职员交互：种子库名单、已喜欢影人、人名链接、心形点心、退出批量上报。
async function loadCrewPreferences(){
  try{
    const d=await api('/v1/talents/seed');
    if(d&&d.talents)state.seedTalents=d.talents;
  }catch(e){}
  if(isAuthed()&&state.auth?.token){
    try{
      const p=await api('/v1/taste/profile?token='+encodeURIComponent(state.auth.token));
      const sp=p?.profile?.spoken_likes||{};
      state.personLikes={};
      [...(sp.actors||[]),...(sp.directors||[])].forEach(x=>{
        const nm=x&&(x.name||x.id); if(nm)state.personLikes[String(nm)]=true;
      });
    }catch(e){}
  }
  // 若详情已打开，补渲染一次让心形/喜欢态出现
  const c=state.cardCache[state.detailKey];
  if(c&&detailIsCurrent(c))fillCrew(c);
}
function bindCrewRows(){
  const box=$('#detail-box'); if(!box)return;
  $$('[data-crew-open]',box).forEach(b=>b.onclick=()=>personByName(b.dataset.crewOpen));
  $$('[data-crew-like]',box).forEach(b=>b.onclick=()=>toggleCrewLike(b));
}
async function personByName(name){
  name=String(name||'').trim(); if(!name)return;
  let pid=0;
  try{
    const d=await api('/v1/person/search?q='+encodeURIComponent(name)+'&limit=5&lang='+encodeURIComponent(state.lang.api||state.lang.code));
    const list=(d&&d.persons)||[];
    const hit=list.find(p=>p.name===name)||list[0];
    if(hit)pid=hit.tmdb_id;
  }catch(e){}
  if(pid)openPerson(pid,name);
  else toast(t('暂未找到这位影人的资料'));
}
function toggleCrewLike(btn){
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
}
async function flushCrewLikes(){
  const draft=state.detailLikeDraft||[]; state.detailLikeDraft=[];
  if(!draft.length||!isAuthed()||!state.auth?.token)return;
  for(const it of draft){
    try{ await api('/v1/taste/like-person',{method:'POST',headers:{'Content-Type':'application/json'},
      body:JSON.stringify({token:state.auth.token,name:it.name,role:it.role,action:it.action})}); }catch(e){}
  }
}

function detailIsCurrent(c){const o=$('#detail-overlay');return o.classList.contains('on')&&!o.classList.contains('hidden')&&state.detailKey===c._key;}'''
s = s.replace(anchor, funcs, 1)

# ---------- 2. forceCloseDetail 里上报 ----------
anchor = "function forceCloseDetail(){\n  const opened=state.detailOpenedAt||0;"
assert anchor in s
s = s.replace(anchor, "function forceCloseDetail(){\n  flushCrewLikes(); // v0.8.4：退出详情时把心形表态写入偏好档案\n  const opened=state.detailOpenedAt||0;", 1)

# ---------- 3. init 挂钩 ----------
anchor = "  await restoreSession();\n  refreshAfterMark();"
assert anchor in s
s = s.replace(anchor, "  await restoreSession();\n  await loadCrewPreferences(); // v0.8.4：种子库名单 + 已喜欢影人（非阻塞失败降级）\n  refreshAfterMark();", 1)

io.open(P, "w", encoding="utf-8").write(s)
print("PATCH2 ok: bindCrewRows/personByName/toggleCrewLike/flushCrewLikes + forceCloseDetail + init")
