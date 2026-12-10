
(()=>{
'use strict';
const API=window.YJ_API_BASE||'';
const Q=new URLSearchParams(location.search);
const DRAFT_KEY='yj_taste_draft_v1_1';
const $=s=>document.querySelector(s);
const esc=s=>String(s??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
async function api(path,opt){const r=await fetch(API+path,opt);const txt=await r.text();let d={};try{d=JSON.parse(txt)}catch(e){}if(!r.ok)throw new Error(d.error||('请求失败 '+r.status));return d;}
async function post(path,body){return api(path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body||{})});}
function token(){return localStorage.getItem('yj_auth_token')||'';}

const S={step:1,token:token(),opts:null,demo:{age_band:'',gender:'undisclosed'},
  spoken:{movies:[],actors:[],directors:[]},genreSel:[],genres:{},countries:[],
  candidates:[],candIndex:0,feedback:[],undo:[]};
let searchSeq={};

function saveDraft(){try{localStorage.setItem(DRAFT_KEY,JSON.stringify({demo:S.demo,spoken:S.spoken,genreSel:S.genreSel,genres:S.genres,countries:S.countries,candidates:S.candidates,candIndex:S.candIndex,feedback:S.feedback,step:S.step}))}catch(e){}}
function loadDraft(){try{const d=JSON.parse(localStorage.getItem(DRAFT_KEY)||'null');if(!d)return;Object.assign(S,{demo:d.demo||S.demo,spoken:d.spoken||S.spoken,genreSel:d.genreSel||[],genres:d.genres||{},countries:d.countries||[],candidates:d.candidates||[],candIndex:d.candIndex||0,feedback:d.feedback||[],step:Math.min(Math.max(d.step||1,1),6)});}catch(e){}}
function clearDraft(){try{localStorage.removeItem(DRAFT_KEY)}catch(e){}}

function profileJSON(){
  const genres=S.genreSel.filter(id=>S.genres[id]).map(id=>({genre_id:Number(id),strength:S.genres[id]}));
  return {profile_version:'taste_v1_1',
    demographics:{age_band:S.demo.age_band,gender:S.demo.gender||'undisclosed'},
    spoken_likes:{movies:S.spoken.movies.map(x=>Number(x.id)),
      actors:S.spoken.actors.map(x=>({id:String(x.id||x.name),name:x.name,coverage:x.coverage||null})),
      directors:S.spoken.directors.map(x=>({id:String(x.id||x.name),name:x.name,coverage:x.coverage||null}))},
    preferred_directions:{genres,countries:S.countries},
    guess_feedback:S.feedback.map(x=>({movie_id:Number(x.id),slot_type:x.slot_type,in_list:!!x.in_list,outside_trigger:x.outside_trigger||'',signal:x.signal,title:x.title||''})),
    excluded_ids:[...new Set([...S.spoken.movies.map(x=>Number(x.id)),...S.feedback.map(x=>Number(x.id))])],
    session_meta:{target_count:10,feedback_count:S.feedback.length,
      unknown_count:S.feedback.filter(x=>x.signal==='unknown').length,
      coverage_missing_count:[...S.spoken.actors,...S.spoken.directors].filter(x=>!x.coverage).length,
      outside_list_count:S.feedback.filter(x=>!x.in_list).length}};
}

function renderDots(){
  $('#dots').innerHTML=[1,2,3,4,5,6].map(i=>`<i class="${i===S.step?'on':(i<S.step?'done':'')}"></i>`).join('');
  $('#prev').disabled=S.step===1;
  $('#next').textContent=S.step===5?'生成小档案':(S.step===6?'完成':'下一步');
  $('#next').disabled=(S.step===1&&!S.demo.age_band)||(S.step===2&&!S.spoken.movies.length)||(S.step===5&&S.feedback.length<3);
  $('#foot-note').textContent=S.step===5?`已判断 ${S.feedback.length} / ${S.candidates.length}`:'';
}
function go(n){S.step=Math.min(Math.max(n,1),6);saveDraft();render();}
async function render(){
  renderDots();
  const stage=$('#stage');
  if(!S.opts){stage.innerHTML='<div class="card muted">正在加载选项…</div>';return;}
  if(S.step===1)renderStep1(stage);
  else if(S.step===2)renderStep2(stage);
  else if(S.step===3)renderStep3(stage);
  else if(S.step===4)renderStep4(stage);
  else if(S.step===5)renderStep5(stage);
  else renderStep6(stage);
}

function renderStep1(el){
  el.innerHTML=`<div class="step-head"><div class="kicker">① 先认识一下你</div><h1>先花十秒钟，让我们大概知道你是谁</h1><p>年龄必选；性别可以选「不愿透露」，不影响推荐。我们只采集分段，不采集生日。</p></div>
  <div class="card"><h2>你的年龄分段</h2><div class="opts" id="ages">${S.opts.age_bands.map(x=>`<button class="opt ${S.demo.age_band===x.value?'on':''}" data-age="${x.value}">${esc(x.name)}</button>`).join('')}</div></div>
  <div class="card"><h2>性别（选填）</h2><div class="opts" id="genders">${S.opts.genders.map(x=>`<button class="opt ${S.demo.gender===x.value?'on':''}" data-gender="${x.value}">${esc(x.name)}</button>`).join('')}</div><div class="hint" style="margin-top:10px">只作弱参考，不做「选男就推动作片」这类硬规则。</div></div>`;
  el.querySelectorAll('[data-age]').forEach(b=>b.onclick=()=>{S.demo.age_band=b.dataset.age;saveDraft();renderStep1(el);renderDots();});
  el.querySelectorAll('[data-gender]').forEach(b=>b.onclick=()=>{S.demo.gender=b.dataset.gender;saveDraft();renderStep1(el);});
}

function renderStep2(el){
  const conf=S.opts.coverages;
  const chipList=(key)=>S.spoken[key].map((x,i)=>`<span class="chip">${esc(x.name||x.id)}<button data-rm="${key}|${i}" aria-label="移除">×</button></span>`).join('');
  const covList=(key)=>S.spoken[key].map((x,i)=>x.coverage?`<div class="coverage"><span class="hint">${esc(x.name)}的熟悉程度：</span>${conf.map(c=>`<button class="${x.coverage===c.value?'on':''}" data-cov="${key}|${i}|${c.value}">${esc(c.name)}</button>`).join('')}</div>`:'').join('');
  el.innerHTML=`<div class="step-head"><div class="kicker">② 你喜欢的电影和人</div><h1>先把你已经喜欢的东西说出来</h1><p>输入后点选结果才算确认，原始文字不会直接提交。电影至少 1 部；演员、导演选填，最多各 3 位。</p></div>
  ${[['movies','喜欢的电影','movie','1–5 部，必填'],['actors','喜欢的演员','actor','0–3 位，选填'],['directors','喜欢的导演','director','0–3 位，选填']].map(([k,label,kind,note])=>`
  <div class="card"><div class="field"><label>${label} <span class="muted" style="font-weight:400">· ${note}</span></label>
    <input class="search" data-input="${kind}" data-key="${k}" placeholder="输入片名 / 演员 / 导演，至少 2 个字" autocomplete="off">
    <div class="results" id="res-${k}"><div class="hint">输入至少 2 个字符后自动搜索。</div></div>
    <div class="chips" id="chips-${k}">${chipList(k)}</div>${covList(k)}
  </div></div>`).join('')}`;
  el.querySelectorAll('[data-input]').forEach(inp=>{
    inp.oninput=()=>{
      const key=inp.dataset.key,kind=inp.dataset.input,q=inp.value.trim(),box=el.querySelector('#res-'+key);
      clearTimeout(searchSeq[key]);
      if(q.length<2){box.innerHTML='<div class="hint">输入至少 2 个字符后自动搜索。</div>';return;}
      box.innerHTML='<div class="hint">正在搜索…</div>';
      const seq=++searchSeq[key];
      searchSeq[key]=setTimeout(async()=>{
        try{
          const d=await post('/v1/taste/search',{q,kind});
          if(seq!==searchSeq[key])return;
          const groups=d.groups||[];
          if(!groups.length||!groups.some(g=>(g.items||[]).length)){box.innerHTML='<div class="hint">没找到匹配，试试更短的关键词、原名或英文名。</div>';return;}
          box.innerHTML=groups.map(g=>`<div><div class="hint" style="margin:4px 0">${esc(g.label)}</div>${(g.items||[]).map(x=>{
            const payload=encodeURIComponent(JSON.stringify(x));
            const img=x.poster||x.image||'';
            return `<div class="res">${img?`<img src="${esc(img)}" alt="">`:'<img alt="">'}<div class="who"><b>${esc(x.name||'')}</b><span>${esc(x.known_for||'')} ${x.year?'· '+esc(x.year):''} · 命中：${esc(x.matched_field==='cast'?'关联作品':'名称')}</span></div><button data-pick="${key}" data-payload="${payload}">确认</button></div>`;
          }).join('')}</div>`).join('');
          box.querySelectorAll('[data-pick]').forEach(b=>b.onclick=()=>{
            const x=JSON.parse(decodeURIComponent(b.dataset.payload));
            if(x.type==='movie'){
              if(S.spoken.movies.length>=5)return;
              S.spoken.movies.push({id:x.tmdb_id,name:x.name,year:x.year,poster:x.poster});
            }else{
              const kk=b.dataset.pick==='actors'?'actors':'directors';
              if(S.spoken[kk].length>=3)return;
              S.spoken[kk].push({id:x.local_id||x.id,name:x.name,known_for:x.known_for,coverage:null});
            }
            saveDraft();renderStep2(el);renderDots();
          });
        }catch(e){if(seq===searchSeq[key])box.innerHTML='<div class="err">搜索服务暂时不可用，可换个关键词再试。</div>';}
      },300);
    };
  });
  el.querySelectorAll('[data-rm]').forEach(b=>b.onclick=()=>{
    const [k,i]=b.dataset.rm.split('|');S.spoken[k].splice(Number(i),1);saveDraft();renderStep2(el);renderDots();
  });
  el.querySelectorAll('[data-cov]').forEach(b=>b.onclick=()=>{
    const [k,i,v]=b.dataset.cov.split('|');S.spoken[k][Number(i)].coverage=v;saveDraft();renderStep2(el);
  });
}

function renderStep3(el){
  const names=Object.fromEntries(S.opts.genres.map(x=>[x.id,x.name]));
  el.innerHTML=`<div class="step-head"><div class="kicker">③ 你偏爱的类型</div><h1>哪些故事更对你胃口？</h1><p>使用 TMDB 19 个类型，与候选片元数据同源。点选后再选强度；没有操作的类型保持「还没想好」，不会被当成「一般」。</p></div>
  <div class="card"><div class="genre-grid">${S.opts.genres.map(g=>{
    const on=S.genreSel.includes(String(g.id)), st=S.genres[g.id];
    return `<div class="genre ${on?'on':''}"><button class="opt" style="width:100%;border:0;background:none;color:inherit;padding:0" data-genre="${g.id}">${esc(g.name)}</button>${on?`<div class="strength">${S.opts.strengths.map(s=>`<button class="${st===s.value?'on':''}" data-st="${g.id}|${s.value}">${esc(s.name)}</button>`).join('')}</div>`:'<div class="hint" style="margin-top:5px">还没想好</div>'}</div>`;
  }).join('')}</div></div>`;
  el.querySelectorAll('[data-genre]').forEach(b=>b.onclick=()=>{
    const id=String(b.dataset.genre),i=S.genreSel.indexOf(id);
    if(i>=0){S.genreSel.splice(i,1);delete S.genres[id];}else S.genreSel.push(id);
    saveDraft();renderStep3(el);
  });
  el.querySelectorAll('[data-st]').forEach(b=>b.onclick=()=>{
    const [id,v]=b.dataset.st.split('|');S.genres[id]=v;saveDraft();renderStep3(el);
  });
}

function renderStep4(el){
  el.innerHTML=`<div class="step-head"><div class="kicker">④ 你想看哪里的故事</div><h1>国家 / 地区可以跳过</h1><p>国别是比类型更稳的信号。欧洲保持整体选项，生成候选时会展开到具体国家。</p></div>
  <div class="card"><div class="opts">${S.opts.countries.map(x=>`<button class="opt ${S.countries.includes(x.value)?'on':''}" data-country="${x.value}">${esc(x.name)}</button>`).join('')}</div><div class="hint" style="margin-top:12px">可多选，也可以不选；不选时按类型从各来源均匀取样。</div></div>`;
  el.querySelectorAll('[data-country]').forEach(b=>b.onclick=()=>{
    const v=b.dataset.country,i=S.countries.indexOf(v);
    if(i>=0)S.countries.splice(i,1);else S.countries.push(v);
    saveDraft();renderStep4(el);
  });
}

async function renderStep5(el){
  el.innerHTML=`<div class="step-head"><div class="kicker">⑤ 猜几部给你看看</div><h1>这会决定我们接下来推什么</h1><p>只问你还没说过的片子。判断满 3 条即可结束，目标是走完约 10 部；「还没看过，说不好」不会当成「一般般」。</p></div><div class="card muted">正在准备候选…</div>`;
  if(!S.candidates.length){
    try{
      const d=await post('/v1/taste/candidates',{...profileJSON(),token:S.token});
      S.candidates=d.items||[];S.candIndex=0;saveDraft();
    }catch(e){el.innerHTML=`<div class="step-head"><div class="kicker">⑤ 猜几部给你看看</div><h1>候选暂时没能加载</h1></div><div class="card"><div class="err">${esc(e.message)}</div><button class="btn" id="retry-cand">重试</button></div>`;$('#retry-cand').onclick=()=>renderStep5(el);return;}
  }
  drawCandidate(el);
}
function drawCandidate(el){
  if(S.candIndex>=S.candidates.length){
    el.innerHTML=`<div class="step-head"><div class="kicker">⑤ 猜几部给你看看</div><h1>已经看完候选了</h1><p>你判断了 ${S.feedback.length} 部，其中 ${S.feedback.filter(x=>x.signal==='unknown').length} 部记为「还没看过」，不会被当成「一般般」。</p></div><div class="card"><button class="btn" id="cand-back">回看上一部</button></div>`;
    $('#cand-back').onclick=()=>{S.candIndex=Math.max(0,S.candidates.length-1);saveDraft();drawCandidate(el);};
    return;
  }
  const x=S.candidates[S.candIndex];
  el.innerHTML=`<div class="step-head"><div class="kicker">⑤ 猜几部给你看看 · 第 ${S.candIndex+1} / ${S.candidates.length} 部</div><h1>这部合你的口味吗？</h1></div>
  <div class="card"><div class="candidate">
    ${x.poster?`<img src="${esc(x.poster)}" alt="">`:'<img alt="">'}
    <div style="flex:1;min-width:0"><h2>${esc(x.title)}</h2><div class="hint">${esc(x.year||'年份未标注')} · ${esc((x.genres||[]).slice(0,3).join(' / ')||'类型未标注')}</div>
      <div class="reason">${esc(x.reason||'我们想请你判断它是否合你的口味。')}</div>
      <div class="tags">${(x.source_tags||[]).map(t=>`<span class="tag">${esc(t)}</span>`).join('')}</div>
      <div class="verdicts">${[['like','喜欢'],['dislike','不喜欢'],['neutral','一般般'],['unknown','还没看过，说不好']].map(([v,l])=>`<button data-v="${v}">${l}</button>`).join('')}</div>
      <div class="progress-note">${S.feedback.length&&S.feedback.length%5===0?'已经记下 '+S.feedback.length+' 部，可以继续，也可以随时结束。':''}</div>
      ${S.undo.length?'<button class="link" id="undo">撤销上一条</button>':''}
    </div></div></div>`;
  el.querySelectorAll('[data-v]').forEach(b=>b.onclick=async()=>{
    if(b.classList.contains('confirm'))return;
    b.classList.add('confirm');await sleep(200);
    S.feedback.push({id:x.id,title:x.title,slot_type:x.slot_type,in_list:x.in_list,outside_trigger:x.outside_trigger,signal:b.dataset.v});
    S.undo.push(true);S.candIndex++;saveDraft();drawCandidate(el);renderDots();
  });
  const ub=$('#undo');if(ub)ub.onclick=()=>{
    if(!S.undo.length||S.candIndex===0)return;
    S.undo.pop();S.candIndex--;S.feedback.pop();saveDraft();drawCandidate(el);renderDots();
  };
}

function renderStep6(el){
  const p=profileJSON();
  const genreNames=Object.fromEntries(S.opts.genres.map(x=>[x.id,x.name]));
  const stName=Object.fromEntries(S.opts.strengths.map(x=>[x.value,x.name]));
  const covName=Object.fromEntries(S.opts.coverages.map(x=>[x.value,x.name]));
  const gs=p.preferred_directions.genres.map(x=>`${genreNames[x.genre_id]}（${stName[x.strength]}）`).join('、')||'还没想好';
  const people=[...p.spoken_likes.actors,...p.spoken_likes.directors];
  const peopleLine=people.length?people.map(x=>x.coverage?`${x.name}（${covName[x.coverage]}）`:`${x.name}（熟悉程度还没选，我们会按「看过一部分」处理，不降权）`).join('、'):'没有点名影人，验证位为 0，不会替你推断';
  const movies=p.spoken_likes.movies.length;
  const unknown=p.session_meta.unknown_count;
  const judged=p.session_meta.feedback_count;
  el.innerHTML=`<div class="step-head"><div class="kicker">⑥ 你的观影口味小档案</div><h1>这是你刚才告诉我们的</h1><p>测试结果会进入你的用户数据：说出口的喜欢与判断写入显式标记，猜片反馈单独保存，不会被后续判断回溯削弱。</p></div>
  <div class="card summary">
    <div class="line">你喜欢的类型：<b>${esc(gs)}</b> <button class="link" data-edit="3">修改</button></div>
    <div class="line">你提到的电影：已确认 <b>${movies}</b> 部；这些片子不会再出现在猜片里。 <button class="link" data-edit="2">修改</button></div>
    <div class="line">你提到的人：${esc(peopleLine)} <button class="link" data-edit="2">修改</button></div>
    <div class="line">想看的国家 / 地区：<b>${esc(S.opts.countries.filter(c=>S.countries.includes(c.value)).map(c=>c.name).join('、')||'未选择，可跳过')}</b> <button class="link" data-edit="4">修改</button></div>
    <div class="line">猜片判断：${judged} 部，其中 <b>${unknown}</b> 部「还没看过」，这部分不会当成「一般」。 <button class="link" data-edit="5">修改</button></div>
  </div>
  <div class="card"><div class="err hidden" id="save-err"></div><button class="btn primary" id="save-taste">保存我的观影口味小档案</button><button class="btn hidden" id="go-home">返回品味首页</button></div>`;
  el.querySelectorAll('[data-edit]').forEach(b=>b.onclick=()=>go(Number(b.dataset.edit)));
  $('#save-taste').onclick=async()=>{
    const btn=$('#save-taste'),err=$('#save-err');btn.disabled=true;btn.textContent='正在保存…';err.classList.add('hidden');
    try{
      await post('/v1/taste/profile',{...p,token:S.token});
      clearDraft();$('#go-home').classList.remove('hidden');btn.textContent='已保存';
    }catch(e){err.textContent=e.message;err.classList.remove('hidden');btn.disabled=false;btn.textContent='保存我的观影口味小档案';}
  };
  $('#go-home').onclick=()=>{location.href='index.html';};
}

$('#next').onclick=()=>{
  if(S.step===1&&!S.demo.age_band)return;
  if(S.step===2&&!S.spoken.movies.length)return;
  if(S.step===5&&S.feedback.length<3)return;
  if(S.step===6)return;
  go(S.step+1);
};
$('#prev').onclick=()=>go(S.step-1);
$('#leave').onclick=()=>{saveDraft();location.href='index.html';};

async function init(){
  loadDraft();
  if(!S.token){$('#stage').innerHTML='<div class="card"><h2>请先登录</h2><p class="hint">偏好测试属于你的账号数据，登录后才能保存。</p><button class="btn primary" id="need-login">去登录</button></div>';$('#need-login').onclick=()=>{location.href='index.html';};return;}
  try{S.opts=await api('/v1/taste/options');}catch(e){$('#stage').innerHTML='<div class="card err">选项加载失败：'+esc(e.message)+'</div>';return;}
  try{
    const d=await api('/v1/taste/profile?token='+encodeURIComponent(S.token));
    if(d.profile&&Q.get('edit')!=='new'){
      const p=d.profile;
      S.demo=p.demographics||S.demo;S.spoken=p.spoken_likes||S.spoken;
      S.genreSel=(p.preferred_directions?.genres||[]).map(x=>String(x.genre_id));
      S.genres=Object.fromEntries((p.preferred_directions?.genres||[]).map(x=>[String(x.genre_id),x.strength]));
      S.countries=p.preferred_directions?.countries||[];
      if(Q.get('from')==='account')S.step=6;
    }
  }catch(e){}
  render();
}
init();
})();
