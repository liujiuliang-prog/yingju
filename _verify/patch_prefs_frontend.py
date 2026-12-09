#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.7：账号配置新增推荐强度与已观看显示偏好（前端）。"""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FILES = [os.path.join(ROOT, "yingju-demo", "static", "index.html"),
         os.path.join(ROOT, "yingju-demo", "static", "webapp.html")]

OLD_STATE = """  seedTalents:null, personLikes:{}, // v0.8.4 种子库名单 + 已点心影人（name->true）
  detailLikeDraft:[], // 本次详情内点心/取消的草稿，退出时批量上报"""
NEW_STATE = """  seedTalents:null, personLikes:{}, // v0.8.4 种子库名单 + 已点心影人（name->true）
  detailLikeDraft:[], // 本次详情内点心/取消的草稿，退出时批量上报
  prefs:loadPrefs(), // v0.8.7 账号偏好：strict|loose + hide_watched"""

OLD_HELPERS = """function loadMarks(key){
  try{ return JSON.parse(localStorage.getItem(key||'yj_marks_v3')||'{}') || {}; }catch(e){ return {}; }
}"""
NEW_HELPERS = """function loadPrefs(){
  try{ const p=JSON.parse(localStorage.getItem('yj_prefs')||'{}')||{};
    return {rec_mode:p.rec_mode==='strict'?'strict':'loose',hide_watched:!!p.hide_watched};
  }catch(e){ return {rec_mode:'loose',hide_watched:false}; }
}
function savePrefsLocal(p){
  try{localStorage.setItem('yj_prefs',JSON.stringify(p));}catch(e){}
}
function loadMarks(key){
  try{ return JSON.parse(localStorage.getItem(key||'yj_marks_v3')||'{}') || {}; }catch(e){ return {}; }
}"""

OLD_GRID = """function gridHTML(items, opts={}){
  if(!items.length)return `<div class="empty">${t('暂无数据')}</div>`;"""
NEW_GRID = """function gridHTML(items, opts={}){
  // v0.8.7：账号偏好「已观看影片＝不显示」时，全局列表统一隐藏已看（含榜单/发现/主页）。
  if(state.prefs&&state.prefs.hide_watched)items=(items||[]).filter(c=>!(state.marks[markKey(c)]||{}).watched);
  if(!items.length)return `<div class="empty">${t('暂无数据')}</div>`;"""

OLD_PROFILE_FETCH = """    let tp={profile:null};
    try{tp=await api('/v1/taste/profile?token='+encodeURIComponent(state.auth.token))||{};}catch(e){}
    if(!live())return;"""
NEW_PROFILE_FETCH = """    let tp={profile:null};
    try{tp=await api('/v1/taste/profile?token='+encodeURIComponent(state.auth.token))||{};}catch(e){}
    if(!live())return;
    let pref={rec_mode:'loose',hide_watched:false};
    try{pref=await api('/v1/user/prefs?token='+encodeURIComponent(state.auth.token))||pref;}catch(e){}
    if(!live())return;
    state.prefs={rec_mode:pref.rec_mode==='strict'?'strict':'loose',hide_watched:!!pref.hide_watched};
    savePrefsLocal(state.prefs);"""

OLD_PROFILE_HTML = """      <div class="ac-row"><span class="ac-key">${esc(atc('观影口味小档案'))}</span>
        <span class="ac-val">${esc(atc(tp.profile?'已完成':'未完成'))}</span>
        <button class="ac-btn focusable" id="ac-taste">${esc(atc('查看 / 修改'))}</button></div>"""
NEW_PROFILE_HTML = """      <div class="ac-row"><span class="ac-key">${esc(atc('观影口味小档案'))}</span>
        <span class="ac-val">${esc(atc(tp.profile?'已完成':'未完成'))}</span>
        <button class="ac-btn focusable" id="ac-taste">${esc(atc('查看 / 修改'))}</button></div>
      <div class="ac-row ac-pref-row"><span class="ac-key">${esc(atc('推荐强度'))}</span>
        <div class="ac-pref-opts">
          <button class="ac-btn focusable ac-rec-mode ${state.prefs.rec_mode==='loose'?'on':''}" data-rec-mode="loose" aria-pressed="${state.prefs.rec_mode==='loose'}">${esc(atc('宽松推荐'))}</button>
          <button class="ac-btn focusable ac-rec-mode ${state.prefs.rec_mode==='strict'?'on':''}" data-rec-mode="strict" aria-pressed="${state.prefs.rec_mode==='strict'}">${esc(atc('严格推荐'))}</button>
        </div>
        <span class="ac-sub" style="margin:0">${esc(atc('宽松：不喜欢的之外都可能推荐；严格：只推荐喜欢的题材或影人。'))}</span></div>
      <div class="ac-row ac-pref-row"><span class="ac-key">${esc(atc('已观看影片'))}</span>
        <div class="ac-pref-opts">
          <button class="ac-btn focusable ac-watched-show ${!state.prefs.hide_watched?'on':''}" data-hide-watched="0" aria-pressed="${!state.prefs.hide_watched}">${esc(atc('显示'))}</button>
          <button class="ac-btn focusable ac-watched-show ${state.prefs.hide_watched?'on':''}" data-hide-watched="1" aria-pressed="${!!state.prefs.hide_watched}">${esc(atc('不显示'))}</button>
        </div>
        <button class="ac-btn focusable" id="ac-pref-save">${esc(atc('保存偏好'))}</button></div>"""

OLD_BIND = """    qa('.ac-av').forEach(b=>b.onclick=()=>{"""
NEW_BIND = """    // v0.8.7：偏好按钮只改本地草稿，按「保存偏好」才写库，避免误触。
    let draftPref={...state.prefs};
    const syncPrefBtns=()=>{
      qa('.ac-rec-mode').forEach(b=>{const on=b.dataset.recMode===draftPref.rec_mode;b.classList.toggle('on',on);b.setAttribute('aria-pressed',String(on));});
      qa('.ac-watched-show').forEach(b=>{const on=(b.dataset.hideWatched==='1')===draftPref.hide_watched;b.classList.toggle('on',on);b.setAttribute('aria-pressed',String(on));});
    };
    qa('.ac-rec-mode').forEach(b=>b.onclick=()=>{draftPref.rec_mode=b.dataset.recMode;syncPrefBtns();});
    qa('.ac-watched-show').forEach(b=>b.onclick=()=>{draftPref.hide_watched=b.dataset.hideWatched==='1';syncPrefBtns();});
    const ps=q('#ac-pref-save'); if(ps)ps.onclick=async()=>{
      state.prefs={...draftPref}; savePrefsLocal(state.prefs);
      try{await post('/v1/user/prefs/update',{token:state.auth.token,rec_mode:state.prefs.rec_mode,hide_watched:state.prefs.hide_watched?1:0});
        toast(atc('偏好已保存'));}catch(e){toast(atc('保存失败，请稍后重试'));}
      renderBoard(state.boardTab);
    };
    qa('.ac-av').forEach(b=>b.onclick=()=>{"""

I18N = {
    "zh": ["偏好设置", "推荐强度", "严格推荐", "宽松推荐", "宽松：不喜欢的之外都可能推荐；严格：只推荐喜欢的题材或影人。", "已观看影片", "显示", "不显示", "保存偏好", "偏好已保存"],
    "hant": ["偏好設定", "推薦強度", "嚴格推薦", "寬鬆推薦", "寬鬆：不喜歡的之外都可能推薦；嚴格：只推薦喜歡的題材或影人。", "已觀賞影片", "顯示", "不顯示", "儲存偏好", "偏好已儲存"],
    "en": ["Preferences", "Recommendation mode", "Strict", "Relaxed", "Relaxed: anything you didn't dislike may appear; Strict: only liked genres or people.", "Watched titles", "Show", "Hide", "Save preferences", "Preferences saved"],
    "ja": ["設定", "おすすめの強度", "厳選", "ゆるめ", "ゆるめ：嫌い以外なら表示。厳選：好きな題材・人物だけを表示。", "視済み作品", "表示", "非表示", "設定を保存", "設定を保存しました"],
    "ko": ["설정", "추천 강도", "엄격 추천", "느슨한 추천", "느슨하게: 싫어하는 것 외에는 추천; 엄격하게: 좋아하는 장르나 인물만 추천.", "본 영화", "표시", "숨기기", "설정 저장", "설정이 저장되었습니다"],
}
KEYS = ["偏好设置", "推荐强度", "严格推荐", "宽松推荐", "宽松：不喜欢的之外都可能推荐；严格：只推荐喜欢的题材或影人。",
        "已观看影片", "显示", "不显示", "保存偏好", "偏好已保存"]
ANCHORS = {
    "zh": "    '账号管理': '账号管理',\n",
    "hant": "    '账号管理': '帳號管理',\n",
    "en": "    '账号管理': 'Account',\n",
    "ja": "    '账号管理': 'アカウント',\n",
    "ko": "    '账号管理': '계정',\n",
}


def patch(path):
    s = open(path, encoding="utf-8").read()
    for old, new, label in ((OLD_STATE, NEW_STATE, "state"), (OLD_HELPERS, NEW_HELPERS, "helpers"),
                            (OLD_GRID, NEW_GRID, "grid"), (OLD_PROFILE_FETCH, NEW_PROFILE_FETCH, "fetch"),
                            (OLD_PROFILE_HTML, NEW_PROFILE_HTML, "html"), (OLD_BIND, NEW_BIND, "bind")):
        assert old in s, label + " missing in " + path
        s = s.replace(old, new, 1)
    for lang in ("zh", "hant", "en", "ja", "ko"):
        a = ANCHORS[lang]
        i = s.find(a)
        assert i >= 0, "i18n anchor " + lang
        end = i + len(a)
        extra = "".join("    '%s': '%s',\n" % (k, v) for k, v in zip(KEYS, I18N[lang]))
        s = s[:end] + extra + s[end:]
    open(path, "w", encoding="utf-8", newline="").write(s)
    print("patched", path, len(s))


if __name__ == "__main__":
    for f in FILES:
        patch(f)
