# -*- coding: utf-8 -*-
"""v0.9.0：详情演职员结构化（真实头像/有资料才链接）、补地区、简介回退。"""
import io
p='yingju-demo/static/index.html'
s=io.open(p,encoding='utf-8').read(); orig=s

# ---- 1) CSS：无头像时不显示占位圈；有/无资料视觉区分 ----
old_css = '''.crew-av{width:26px;height:26px;border-radius:50%;object-fit:cover;background:var(--panel2);flex:none;color:var(--dim2);display:grid;place-items:center;font-size:12px;font-weight:900;overflow:hidden}
.crew-av span{line-height:1}'''
new_css = '''.crew-av{width:26px;height:26px;border-radius:50%;object-fit:cover;background:var(--panel2);flex:none;color:var(--dim2);display:grid;place-items:center;font-size:12px;font-weight:900;overflow:hidden}
.crew-av img{width:100%;height:100%;object-fit:cover}
.crew-av span{line-height:1}
.crew-name.plain{color:var(--dim);pointer-events:none;text-decoration:none} /* v0.9.0：无人物资料＝不加链接、低调显示 */
.crew-name.plain:hover{color:var(--dim);text-decoration:none}'''
assert old_css in s, 'css anchor'
s=s.replace(old_css,new_css,1)

# ---- 2) detailHTML: meta 加地区 ----
old_meta='''  const meta=[];
  if(c.runtime)meta.push(`<span>${esc(c.runtime)}min</span>`);
  if(c.year)meta.push(`<span>${c.year}</span>`);'''
new_meta='''  const meta=[];
  if(c.runtime)meta.push(`<span>${esc(c.runtime)}min</span>`);
  if(c.year)meta.push(`<span>${c.year}</span>`);
  // v0.9.0：影片地区（domain_name 来自详情/列表快照；regions 兜底）
  const area=c.domain_name||((c.regions||[])[0])||'';
  if(area)meta.push(`<span>${esc(area)}</span>`);'''
assert old_meta in s, 'meta anchor'
s=s.replace(old_meta,new_meta,1)

# ---- 3) detailHTML crewRows：结构化 crew + 头像 + 链接判断 ----
old_rows='''  const crewRows=(arr,role,max)=>{
    const a=(arr||[]).slice(0,max);
    if(!a.length)return `<span class="pill muted">${t('未标注')}</span>`;
    return a.map(x=>{
      const nm=String(x||'').trim(); if(!nm)return '';
      const inSeed=!!(state.seedTalents&&state.seedTalents[nm]);
      const liked=!!state.personLikes[canonName(nm)];
      return `<div class="crew-row" data-crew-name="${esc(nm)}" data-crew-role="${role}">
        <span class="crew-av"><span>${esc(nm.slice(0,1))}</span></span>
        <button class="crew-name focusable" data-crew-open="${esc(nm)}" title="${esc(nm)}">${esc(nm)}</button>
        ${inSeed?`<button class="crew-heart focusable ${liked?'on':''}" data-crew-like="${esc(nm)}" data-role="${role}" aria-pressed="${liked}" title="${t('喜欢就点心')}">${liked?'♥':'♡'}</button>`:''}
      </div>`;
    }).join('');
  };'''
new_rows='''  const crewRows=(arr,role,max)=>{
    const a=(arr||[]).slice(0,max);
    if(!a.length)return `<span class="pill muted">${t('未标注')}</span>`;
    // v0.9.0：结构化 crew（TMDB id/头像），无资料时回退为字符串名字
    const structured=(c.crew&&Array.isArray(c.crew[role])&&c.crew[role].length)
      ? c.crew[role].slice(0,max) : null;
    return a.map((x,i)=>{
      const obj=structured&&structured[i];
      const nm=String((obj&&obj.name)||x||'').trim(); if(!nm)return '';
      const photo=(obj&&obj.photo)||'';
      const canOpen=!!(obj&&obj.id)||!!(state.personIndex&&state.personIndex[nm]);
      const inSeed=!!(state.seedTalents&&state.seedTalents[nm]);
      const liked=!!state.personLikes[canonName(nm)];
      const avatar=photo?`<span class="crew-av"><img src="${esc(photo)}" alt="" loading="lazy"></span>`:'';
      const nameBtn=canOpen
        ? `<button class="crew-name focusable" data-crew-open="${esc(nm)}" title="${esc(nm)}">${esc(nm)}</button>`
        : `<span class="crew-name plain" title="${esc(nm)}">${esc(nm)}</span>`;
      return `<div class="crew-row" data-crew-name="${esc(nm)}" data-crew-role="${role}">
        ${avatar}${nameBtn}
        ${inSeed?`<button class="crew-heart focusable ${liked?'on':''}" data-crew-like="${esc(nm)}" data-role="${role}" aria-pressed="${liked}" title="${t('喜欢就点心')}">${liked?'♥':'♡'}</button>`:''}
      </div>`;
    }).join('');
  };'''
assert old_rows in s, 'crewRows anchor'
s=s.replace(old_rows,new_rows,1)

# ---- 4) fillCrew setCrewRows：同样结构化渲染 ----
old_fill='''  const setCrewRows=(id,arr,role,max)=>{
    const el=$('#detail-box '+id); if(!el)return;
    const a=(arr||[]).slice(0,max);
    el.innerHTML=a.length?a.map(x=>{
      const nm=String(x||'').trim(); if(!nm)return '';
      const inSeed=!!(state.seedTalents&&state.seedTalents[nm]);
      const liked=!!state.personLikes[canonName(nm)];
      return `<div class="crew-row" data-crew-name="${esc(nm)}" data-crew-role="${role}">
        <span class="crew-av"><span>${esc(nm.slice(0,1))}</span></span>
        <button class="crew-name focusable" data-crew-open="${esc(nm)}" title="${esc(nm)}">${esc(nm)}</button>
        ${inSeed?`<button class="crew-heart focusable ${liked?'on':''}" data-crew-like="${esc(nm)}" data-role="${role}" aria-pressed="${liked}" title="${t('喜欢就点心')}">${liked?'♥':'♡'}</button>`:''}
      </div>`;
    }).join(''):`<span class="pill muted">${t('未标注')}</span>`;
  };'''
new_fill='''  const setCrewRows=(id,arr,role,max)=>{
    const el=$('#detail-box '+id); if(!el)return;
    const a=(arr||[]).slice(0,max);
    const structured=(c.crew&&Array.isArray(c.crew[role])&&c.crew[role].length)?c.crew[role].slice(0,max):null;
    el.innerHTML=a.length?a.map((x,i)=>{
      const obj=structured&&structured[i];
      const nm=String((obj&&obj.name)||x||'').trim(); if(!nm)return '';
      const photo=(obj&&obj.photo)||'';
      const canOpen=!!(obj&&obj.id)||!!(state.personIndex&&state.personIndex[nm]);
      const inSeed=!!(state.seedTalents&&state.seedTalents[nm]);
      const liked=!!state.personLikes[canonName(nm)];
      const avatar=photo?`<span class="crew-av"><img src="${esc(photo)}" alt="" loading="lazy"></span>`:'';
      const nameBtn=canOpen
        ? `<button class="crew-name focusable" data-crew-open="${esc(nm)}" title="${esc(nm)}">${esc(nm)}</button>`
        : `<span class="crew-name plain" title="${esc(nm)}">${esc(nm)}</span>`;
      return `<div class="crew-row" data-crew-name="${esc(nm)}" data-crew-role="${role}">
        ${avatar}${nameBtn}
        ${inSeed?`<button class="crew-heart focusable ${liked?'on':''}" data-crew-like="${esc(nm)}" data-role="${role}" aria-pressed="${liked}" title="${t('喜欢就点心')}">${liked?'♥':'♡'}</button>`:''}
      </div>`;
    }).join(''):`<span class="pill muted">${t('未标注')}</span>`;
  };'''
assert old_fill in s, 'fillCrew anchor'
s=s.replace(old_fill,new_fill,1)

# ---- 5) enrichDetail: 把 crew/domain_name 从 d 补到 dcard ----
old_enrich='''    dcard.directors=d.directors||c.directors||[];
    dcard.cast=d.cast||c.cast||[];
    dcard.release_date=d.first_air_date||d.release_date||c.release_date||'';
    dcard.runtime=d.runtime||c.runtime||null;'''
new_enrich='''    dcard.directors=d.directors||c.directors||[];
    dcard.cast=d.cast||c.cast||[];
    dcard.release_date=d.first_air_date||d.release_date||c.release_date||'';
    dcard.runtime=d.runtime||c.runtime||null;
    // v0.9.0：详情补充结构化演职员、地区、简介（简介字段 overview 也认）
    if(d.crew)dcard.crew=d.crew;
    if(d.domain_name)dcard.domain_name=d.domain_name;
    if(d.overview&&!dcard.synopsis)dcard.synopsis=d.overview;
    // 首屏 meta 补地区（原 card 可能无 domain_name）
    if(d.domain_name){
      const dn=document.querySelector('#detail-box .detail-meta');
      if(dn&&!dn.textContent.includes(d.domain_name)){
        dn.insertAdjacentHTML('beforeend','<span class="sep">·</span><span>'+esc(d.domain_name)+'</span>');
      }
    }'''
assert old_enrich in s, 'enrich anchor'
s=s.replace(old_enrich,new_enrich,1)

assert s!=orig
io.open(p,'w',encoding='utf-8').write(s)
print('detail v0.9.0 patch applied')
