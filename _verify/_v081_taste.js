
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

const SPEAK_GROUPS=[
  {key:'movies',kind:'movie',label:'喜欢的电影',short:'电影',unit:'部',ph:'输入一部电影名，例如：无间道 / Inception'},
  {key:'actors',kind:'actor',label:'喜欢的演员',short:'演员',unit:'位',ph:'输入一位演员，例如：梁朝伟 / Tom Hanks'},
  {key:'directors',kind:'director',label:'喜欢的导演',short:'导演',unit:'位',ph:'输入一位导演，例如：诺兰 / Christopher Nolan'}
];
const S={step:1,token:token(),opts:null,demo:{age_band:'',gender:'undisclosed'},
  spoken:{movies:[],series:[],actors:[],directors:[]},spokenStage:0,genreSel:[],genres:{},countries:[],
  candidates:[],candIndex:0,feedback:[],undo:[]};
let searchSeq={},searchTimer={};

function saveDraft(){try{localStorage.setItem(DRAFT_KEY,JSON.stringify({demo:S.demo,spoken:S.spoken,spokenStage:S.spokenStage,genreSel:S.genreSel,genres:S.genres,countries:S.countries,candidates:S.candidates,candIndex:S.candIndex,feedback:S.feedback,step:S.step}))}catch(e){}}
function loadDraft(){try{const d=JSON.parse(localStorage.getItem(DRAFT_KEY)||'null');if(!d)return;const sp=d.spoken||S.spoken;if(!sp.series)sp.series=[];Object.assign(S,{demo:d.demo||S.demo,spoken:sp,spokenStage:Math.min(Math.max(Number(d.spokenStage)||0,0),SPEAK_GROUPS.length),genreSel:d.genreSel||[],genres:d.genres||{},countries:d.countries||[],candidates:d.candidates||[],candIndex:d.candIndex||0,feedback:d.feedback||[],step:Math.min(Math.max(d.step||1,1),6)});}catch(e){}}
function clearDraft(){try{localStorage.removeItem(DRAFT_KEY)}catch(e){}}

function profileJSON(){
  // 题材：点选即代表喜欢，不再让用户选强度；统一记为 love。
  const genres=S.genreSel.map(id=>({genre_id:Number(id),strength:'love'}));
  return {profile_version:'taste_v1_2',
    demographics:{age_band:S.demo.age_band,gender:S.demo.gender||'undisclosed'},
    spoken_likes:{movies:S.spoken.movies.map(x=>Number(x.id)),
      series:S.spoken.series.map(x=>Number(x.id)),
      actors:S.spoken.actors.map(x=>({id:String(x.id||x.name),name:x.name,coverage:x.coverage||null})),
      directors:S.spoken.directors.map(x=>({id:String(x.id||x.name),name:x.name,coverage:x.coverage||null}))},
    preferred_directions:{genres,countries:S.countries},
    guess_feedback:S.feedback.map(x=>({movie_id:Number(x.id),slot_type:x.slot_type,in_list:!!x.in_list,outside_trigger:x.outside_trigger||'',signal:x.signal,title:x.title||''})),
    excluded_ids:[...new Set([...S.spoken.movies.map(x=>Number(x.id)),...S.feedback.map(x=>Number(x.id))])],
    session_meta:{target_count:10,feedback_count:S.feedback.length,
      series_count:S.spoken.series.length,
      unknown_count:S.feedback.filter(x=>x.signal==='unknown').length,
      coverage_missing_count:[...S.spoken.actors,...S.spoken.directors].filter(x=>!x.coverage).length,
      outside_list_count:S.feedback.filter(x=>!x.in_list).length}};
}

function renderDots(){
  $('#dots').innerHTML=[1,2,3,4,5,6].map(i=>`<i class="${i===S.step?'on':(i<S.step?'done':'')}"></i>`).join('');
  $('#prev').disabled=S.step===1;
  $('#next').textContent=S.step===5?'生成小档案':(S.step===6?'完成':'下一步');
  $('#next').disabled=(S.step===1&&!S.demo.age_band)||(S.step===5&&S.feedback.length<3);
  $('#foot-note').textContent=S.step===5?`已判断 ${S.feedback.length} / ${S.candidates.length}`:'';
}
function go(n){
  const to=Math.min(Math.max(n,1),6);
  // 从别的步骤回到第 2 步时重新从电影开始，避免停在「已完成」的空态。
  if(to===2&&S.step!==2&&S.spokenStage>=SPEAK_GROUPS.length)S.spokenStage=0;
  S.step=to;saveDraft();render();
}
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
  const g=SPEAK_GROUPS[Math.min(S.spokenStage,SPEAK_GROUPS.length-1)];
  const picked=S.spoken[g.key];
  const isPerson=g.key==='actors'||g.key==='directors';
  const last=S.spokenStage>=SPEAK_GROUPS.length-1;
  const progress=`<div class="speak-progress">${SPEAK_GROUPS.map((x,i)=>`<span class="${i===S.spokenStage?'on':(i<S.spokenStage?'done':'')}">${esc(x.short)}</span>`).join('<i>›</i>')}</div>`;
  const chips=picked.map((x,i)=>`<span class="chip">${esc(x.name||x.id)}<button data-rm="${g.key}|${i}" aria-label="移除">×</button></span>`).join('');
  // 影人确认后立刻显示熟悉程度选择（用户反馈"没看到"：改为常显，且未选时高亮提示）
  const covs=isPerson&&picked.length?`<div class="coverage-block"><div class="hint" style="color:var(--accent2);font-weight:800;margin-bottom:6px">↓ 请告诉我们你对这些人的熟悉程度（帮助我们判断该推荐多少他们的作品）</div>${picked.map((x,i)=>`<div class="coverage"><span class="hint">${esc(x.name)}：</span>${conf.map(c=>`<button class="${x.coverage===c.value?'on':''}" data-cov="${g.key}|${i}|${c.value}">${esc(c.name)}</button>`).join('')}${x.coverage?'':'<span class="hint" style="color:var(--accent2)">← 待选</span>'}</div>`).join('')}</div>`:'';
  el.innerHTML=`<div class="step-head"><div class="kicker">② 你喜欢的影视作品和人</div><h1>先把你已经喜欢的东西说出来</h1><p>这里填的是你喜欢的<strong>电影</strong>和<strong>影人</strong>。输入一个关键词即可，从 TMDB 全库结果里点选作品、再看海报点确认，之后自动再出现一个空框；填完一类点「下一项」。全部选填，数量不限。</p></div>
  ${progress}
  <div class="card speak-card">
    <div class="speak-head"><h2>${esc(g.label)}</h2><span class="hint">已确认 ${picked.length} ${esc(g.unit)} · ${last?'填完进入下一步':'填完进入下一项'}</span></div>
    ${S.spokenStage>0?'<button class="link speak-back" id="speak-back">‹ 返回上一种</button>':''}
    ${chips?`<div class="chips">${chips}</div>`:''}
    ${covs}
    <div class="speak-entry"><input class="search" data-input="${g.kind}" data-key="${g.key}" placeholder="${esc(g.ph)}" autocomplete="off"><button class="btn skip" id="speak-skip">${last?'填好了':'下一项'}</button></div>
    <div class="results" id="res-${g.key}"><div class="hint">输入关键词即自动从 TMDB 全库搜索（中英文、不完整片名都可以，例如「罗汉」「Tom Hanks」）。</div></div>
  </div>`;
  const box=el.querySelector('#res-'+g.key), inp=el.querySelector('[data-input]');
  inp.oninput=()=>{
    const q=inp.value.trim();
    clearTimeout(searchTimer[g.key]);
    if(q.length<1){box.innerHTML='<div class="hint">输入关键词即自动从 TMDB 全库搜索（中英文、不完整片名都可以，例如「罗汉」「Tom Hanks」）。</div>';return;}
    box.innerHTML='<div class="hint">正在搜索…</div>';
    const seq=(searchSeq[g.key]||0)+1; searchSeq[g.key]=seq;
    searchTimer[g.key]=setTimeout(async()=>{
      try{
        const d=await post('/v1/taste/search',{q,kind:g.kind,lang:S.opts.lang||'zh'});
        if(seq!==searchSeq[g.key])return;
        const groups=d.groups||[];
        if(!groups.length||!groups.some(x=>(x.items||[]).length)){box.innerHTML='<div class="hint">没找到匹配，试试更短或不同的关键词。</div>';return;}
        box.innerHTML=groups.map(gr=>`<div><div class="hint" style="margin:4px 0">${esc(gr.label)}</div>${(gr.items||[]).map(x=>{
          const payload=encodeURIComponent(JSON.stringify(x));
          const img=x.poster||x.image||'';
          return `<div class="res">${img?`<img src="${esc(img)}" alt="">`:'<img alt="">'}<div class="who"><b>${esc(x.name||'')}</b><span>${esc(x.known_for||'')}${x.year?' · '+esc(x.year):''}${x.score?' · TMDB '+esc(x.score):''}</span></div><button data-pick="${g.key}" data-payload="${payload}">+ 喜欢这部</button></div>`;
        }).join('')}</div>`).join('');
        box.querySelectorAll('[data-pick]').forEach(b=>b.onclick=()=>{
          const x=JSON.parse(decodeURIComponent(b.dataset.payload));
          const pid=g.kind==='movie'||g.kind==='tv'?x.tmdb_id:(x.local_id||x.id);
          if(S.spoken[g.key].some(y=>String(y.id)===String(pid))){box.innerHTML='<div class="hint">这条已经记下了，换一个试试。</div>';return;}
          if(g.key==='movies')S.spoken.movies.push({id:x.tmdb_id,name:x.name,year:x.year,poster:x.poster});
          else if(g.key==='series')S.spoken.series.push({id:x.tmdb_id,name:x.name,year:x.year,poster:x.poster});
          else S.spoken[g.key].push({id:pid,name:x.name,known_for:x.known_for,coverage:null});
          saveDraft();renderStep2(el);renderDots();
          el.querySelector('[data-input]')?.focus({preventScroll:true});
        });
      }catch(e){if(seq===searchSeq[g.key])box.innerHTML='<div class="err">搜索服务暂时不可用，可换个关键词再试。</div>';}
    },300);
  };
  // 键盘/遥控器：唯一命中时回车即确认，减少来回点选
  inp.onkeydown=e=>{
    if(e.key!=='Enter')return;
    const one=box.querySelectorAll('[data-pick]');
    if(one.length===1){e.preventDefault();one[0].click();}
  };
  el.querySelector('#speak-skip').onclick=()=>{
    if(S.spokenStage>=SPEAK_GROUPS.length-1){S.spokenStage=SPEAK_GROUPS.length;go(S.step+1);}
    else{S.spokenStage++;saveDraft();renderStep2(el);renderDots();el.querySelector('[data-input]')?.focus({preventScroll:true});}
  };
  const back=el.querySelector('#speak-back');
  if(back)back.onclick=()=>{S.spokenStage=Math.max(0,S.spokenStage-1);saveDraft();renderStep2(el);};
  el.querySelectorAll('[data-rm]').forEach(b=>b.onclick=()=>{
    const [k,i]=b.dataset.rm.split('|');S.spoken[k].splice(Number(i),1);saveDraft();renderStep2(el);renderDots();
  });
  el.querySelectorAll('[data-cov]').forEach(b=>b.onclick=()=>{
    const [k,i,v]=b.dataset.cov.split('|');S.spoken[k][Number(i)].coverage=v;saveDraft();renderStep2(el);
  });
}

function renderStep3(el){
  el.innerHTML=`<div class="step-head"><div class="kicker">③ 你偏爱的题材</div><h1>哪些故事更对你胃口？</h1><p>点选即代表「我喜欢这类故事」，不需要再选喜欢程度。题材指剧情、科幻、悬疑这类<strong>故事类型</strong>（不是电影/电视这种载体）；没点的题材我们当作「还没想好」，不会被当成不喜欢。</p></div>
  <div class="card"><div class="genre-grid">${S.opts.genres.map(g=>{
    const on=S.genreSel.includes(String(g.id));
    return `<div class="genre ${on?'on':''}"><button class="opt" style="width:100%;border:0;background:none;color:inherit;padding:0" data-genre="${g.id}">${on?'✓ ':''}${esc(g.name)}</button></div>`;
  }).join('')}</div><div class="hint" style="margin-top:12px">已选 ${S.genreSel.length} 个题材；可多选，再次点击取消。</div></div>`;
  el.querySelectorAll('[data-genre]').forEach(b=>b.onclick=()=>{
    const id=String(b.dataset.genre),i=S.genreSel.indexOf(id);
    if(i>=0){S.genreSel.splice(i,1);delete S.genres[id];}else S.genreSel.push(id);
    saveDraft();renderStep3(el);
  });
}

function renderStep4(el){
  el.innerHTML=`<div class="step-head"><div class="kicker">④ 产地偏好</div><h1>你喜欢看哪里的故事？</h1><p class="sub-note">国家 / 地区可以跳过。让我们据此推荐你喜欢产地的电影；不选时按题材从各来源均匀取样。欧洲保持整体选项，生成候选时会展开到具体国家。</p></div>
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
  const gs=p.preferred_directions.genres.map(x=>genreNames[x.genre_id]).join('、')||'还没想好';
  const people=[...p.spoken_likes.actors,...p.spoken_likes.directors];
  const peopleLine=people.length?people.map(x=>x.coverage?`${x.name}（${covName[x.coverage]}）`:`${x.name}（熟悉程度还没选，我们会按「看过一部分」处理，不降权）`).join('、'):'没有点名影人，验证位为 0，不会替你推断';
  const movies=p.spoken_likes.movies.length;
  const series=p.spoken_likes.series.length;
  const unknown=p.session_meta.unknown_count;
  const judged=p.session_meta.feedback_count;
  el.innerHTML=`<div class="step-head"><div class="kicker">⑥ 你的观影口味小档案</div><h1>这是你刚才告诉我们的</h1><p>测试结果会进入你的用户数据：说出口的喜欢与判断写入显式标记，猜片反馈单独保存，不会被后续判断回溯削弱。</p></div>
  <div class="card summary">
    <div class="line">你喜欢的题材：<b>${esc(gs)}</b> <button class="link" data-edit="3">修改</button></div>
    <div class="line">你提到的电影：已确认 <b>${movies}</b> 部；这些片子不会再出现在猜片里。 <button class="link" data-edit="2">修改</button></div>
    <div class="line">剧集口味：根据你的电影偏好推断（例如喜欢《偷天陷阱》这类犯罪 / 悬疑片，会推荐《绝命毒师》《绝命律师》；喜欢喜剧则推荐《老友记》）。 <button class="link" data-edit="2">修改电影偏好</button></div>
    <div class="line">你提到的人：${esc(peopleLine)} <button class="link" data-edit="2">修改</button></div>
    <div class="line">想看的国家 / 地区：<b>${esc(S.opts.countries.filter(c=>S.countries.includes(c.value)).map(c=>c.name).join('、')||'未选择，可跳过')}</b> <button class="link" data-edit="4">修改</button></div>
    <div class="line">猜片判断：${judged} 部，其中 <b>${unknown}</b> 部「还没看过」，这部分不会当成「一般」。 <button class="link" data-edit="5">修改</button></div>
  </div>
  <div class="card"><div class="err hidden" id="save-err"></div><button class="btn primary" id="save-taste">保存我的观影口味小档案</button><button class="btn" id="retest" style="margin-left:8px">重新测试</button><button class="btn hidden" id="go-home">返回品味首页</button></div>`;
  el.querySelectorAll('[data-edit]').forEach(b=>b.onclick=()=>go(Number(b.dataset.edit)));
  $('#save-taste').onclick=async()=>{
    const btn=$('#save-taste'),err=$('#save-err');btn.disabled=true;btn.textContent='正在保存…';err.classList.add('hidden');
    try{
      await post('/v1/taste/profile',{...p,token:S.token});
      clearDraft();$('#go-home').classList.remove('hidden');btn.textContent='已保存';
    }catch(e){err.textContent=e.message;err.classList.remove('hidden');btn.disabled=false;btn.textContent='保存我的观影口味小档案';}
  };
  $('#retest').onclick=()=>{clearDraft();location.href='taste-test.html?edit=new'+(S.token?'&t=1':'');};
  $('#go-home').onclick=()=>{location.href='index.html';};
}

$('#next').onclick=()=>{
  if(S.step===1&&!S.demo.age_band)return;
  if(S.step===5&&S.feedback.length<3)return;
  if(S.step===6)return;
  // 第 2 步三类全部选填：跳过剩余种类直接进入下一步。
  if(S.step===2)S.spokenStage=SPEAK_GROUPS.length;
  go(S.step+1);
};
$('#prev').onclick=()=>go(S.step-1);
$('#leave').onclick=()=>{saveDraft();location.href='index.html';};

async function init(){
  loadDraft();
  if(!S.token){$('#stage').innerHTML='<div class="card"><h2>请先登录</h2><p class="hint">偏好测试属于你的账号数据，登录后才能保存。</p><button class="btn primary" id="need-login">去登录</button></div>';$('#need-login').onclick=()=>{location.href='index.html';};return;}
  try{
    S.opts=await api('/v1/taste/options');
    // v0.8.1：题材是故事类型，不是电影/电视这种载体。
    // 18=Drama 显示为「剧情片」并标注英文；10770=TV Movie 属载体，从题材列表移除。
    if(S.opts&&Array.isArray(S.opts.genres)){
      S.opts.genres=S.opts.genres.filter(g=>Number(g.id)!==10770).map(g=>
        Number(g.id)===18?{...g,name:'剧情片 · Drama'}:g);
    }
  }catch(e){$('#stage').innerHTML='<div class="card err">选项加载失败：'+esc(e.message)+'</div>';return;}
  try{
    const d=await api('/v1/taste/profile?token='+encodeURIComponent(S.token));
    if(d.profile&&Q.get('edit')!=='new'){
      const p=d.profile;
      S.demo=p.demographics||S.demo;S.spoken=p.spoken_likes||S.spoken;if(!S.spoken.series)S.spoken.series=[];
      S.genreSel=(p.preferred_directions?.genres||[]).map(x=>String(x.genre_id));
      S.genres=Object.fromEntries((p.preferred_directions?.genres||[]).map(x=>[String(x.genre_id),x.strength]));
      S.countries=p.preferred_directions?.countries||[];
      // v0.8.1：已有档案（含年龄/性别）即以旧值为缺省，直接从第 6 步小档案展示；
      // 想重新测请带 ?edit=new 或点小档案里的「重新测试」。
      if(d.profile)S.step=6;
    }
  }catch(e){}
  render();
}
init();
})();
