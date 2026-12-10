#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.4 前端：详情演职员改为 TMDB 风格每人一行 + 人名链接 + 种子库心形 + 退出写入偏好。"""
import io
P = "yingju-demo/static/index.html"
s = io.open(P, encoding="utf-8").read()

# ---------- 1. CSS：演职员行 ----------
anchor = ".detail-crew .v.pills{display:flex;flex-wrap:wrap;gap:7px;padding-top:2px}"
assert anchor in s
css = anchor + '''
/* v0.8.4 演职员：每人一行（头像+姓名链接+心形），横竖同一 DOM */
.crew-rows{display:flex;flex-direction:column;gap:2px}
.crew-row{display:flex;align-items:center;gap:9px;min-height:38px;padding:5px 8px;border-radius:9px}
.crew-row:hover{background:var(--navon)}
.crew-av{width:26px;height:26px;border-radius:50%;object-fit:cover;background:var(--panel2);flex:none;color:var(--dim2);display:grid;place-items:center;font-size:12px;font-weight:900;overflow:hidden}
.crew-av span{line-height:1}
.crew-name{border:0;background:transparent;color:#EDF1F6;font-size:13px;font-weight:700;text-align:left;padding:0;cursor:pointer;flex:1;min-width:0;outline:none;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.crew-name:hover,.crew-name:focus{color:var(--accent2);text-decoration:underline}
.crew-heart{border:0;background:transparent;color:#5a6272;font-size:18px;line-height:1;padding:2px 4px;cursor:pointer;flex:none;outline:none}
.crew-heart.on{color:#e8506a}
.crew-heart:hover{transform:scale(1.15)}
.crew-role-tag{font-size:10px;color:var(--dim2);border:1px solid var(--line);border-radius:999px;padding:1px 6px;flex:none}'''
s = s.replace(anchor, css, 1)

# ---------- 2. state 字段 ----------
anchor = "  boardFilter:{region:'all', minScore:'0', yearFrom:'0', sort:'hot'}, chartPick:{}, chartSort:{}, chartIndex:null, chartMeta:{},"
assert anchor in s
s = s.replace(anchor, anchor + "\n  seedTalents:null, personLikes:{}, // v0.8.4 种子库名单 + 已点心影人（name->true）\n  detailLikeDraft:[], // 本次详情内点心/取消的草稿，退出时批量上报", 1)

# ---------- 3. detailHTML crew 区改为行容器 ----------
old = '''          <div class="line"><span class="k">${t('导演')}</span><span class="v pills" id="crew-directors">${pillList(c.directors,6)}</span></div>
          <div class="line"><span class="k">${t('主演')}</span><span class="v pills" id="crew-cast">${pillList(c.cast,8)}</span></div>'''
assert old in s
new = '''          <div class="line"><span class="k">${t('导演')}</span><span class="v"><div class="crew-rows" id="crew-directors">${crewRows(c.directors,'director',6)}</div></span></div>
          <div class="line"><span class="k">${t('主演')}</span><span class="v"><div class="crew-rows" id="crew-cast">${crewRows(c.cast,'actor',8)}</div></span></div>'''
s = s.replace(old, new, 1)

# 在 pillList 定义后插入 crewRows
anchor = '''  const pillList=(arr,max)=>{
    const a=(arr||[]).slice(0,max);
    return a.length?a.map(x=>`<span class="pill">${esc(x)}</span>`).join(''):`<span class="pill muted">${t('未标注')}</span>`;
  };'''
assert anchor in s
s = s.replace(anchor, anchor + '''
  const crewRows=(arr,role,max)=>{
    const a=(arr||[]).slice(0,max);
    if(!a.length)return `<span class="pill muted">${t('未标注')}</span>`;
    return a.map(x=>{
      const nm=String(x||'').trim(); if(!nm)return '';
      const inSeed=!!(state.seedTalents&&state.seedTalents[nm]);
      const liked=!!state.personLikes[nm];
      return `<div class="crew-row" data-crew-name="${esc(nm)}" data-crew-role="${role}">
        <span class="crew-av"><span>${esc(nm.slice(0,1))}</span></span>
        <button class="crew-name focusable" data-crew-open="${esc(nm)}" title="${esc(nm)}">${esc(nm)}</button>
        ${inSeed?`<button class="crew-heart focusable ${liked?'on':''}" data-crew-like="${esc(nm)}" data-role="${role}" aria-pressed="${liked}" title="${t('喜欢这位影人')}">${liked?'♥':'♡'}</button>`:''}
      </div>`;
    }).join('');
  };''', 1)

# ---------- 4. setPills -> 行渲染 ----------
old = '''  const setPills=(id,arr,max)=>{
    const el=$('#detail-box '+id); if(!el)return;
    const a=(arr||[]).slice(0,max);
    el.innerHTML=a.length?a.map(x=>`<span class="pill">${esc(x)}</span>`).join(''):`<span class="pill muted">${t('未标注')}</span>`;
  };
  setTxt('#crew-release',c.release_date||(c.year?String(c.year):''));
  setPills('#crew-directors',c.directors,6);
  setPills('#crew-cast',c.cast,8);'''
assert old in s
new = '''  const setCrewRows=(id,arr,role,max)=>{
    const el=$('#detail-box '+id); if(!el)return;
    const a=(arr||[]).slice(0,max);
    el.innerHTML=a.length?a.map(x=>{
      const nm=String(x||'').trim(); if(!nm)return '';
      const inSeed=!!(state.seedTalents&&state.seedTalents[nm]);
      const liked=!!state.personLikes[nm];
      return `<div class="crew-row" data-crew-name="${esc(nm)}" data-crew-role="${role}">
        <span class="crew-av"><span>${esc(nm.slice(0,1))}</span></span>
        <button class="crew-name focusable" data-crew-open="${esc(nm)}" title="${esc(nm)}">${esc(nm)}</button>
        ${inSeed?`<button class="crew-heart focusable ${liked?'on':''}" data-crew-like="${esc(nm)}" data-role="${role}" aria-pressed="${liked}" title="${t('喜欢这位影人')}">${liked?'♥':'♡'}</button>`:''}
      </div>`;
    }).join(''):`<span class="pill muted">${t('未标注')}</span>`;
  };
  setTxt('#crew-release',c.release_date||(c.year?String(c.year):''));
  setCrewRows('#crew-directors',c.directors,'director',6);
  setCrewRows('#crew-cast',c.cast,'actor',8);
  bindCrewRows();'''
s = s.replace(old, new, 1)

io.open(P, "w", encoding="utf-8").write(s)
print("PATCH1 ok: css + state + detailHTML crew rows + setCrewRows")
