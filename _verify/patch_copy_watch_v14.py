#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v1.4 功能1：详情复制搜索关键词按钮；功能2：按地区展示正版平台（默认平台兜底）。"""
import os
P = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                 "yingju-demo", "static", "index.html")
s = open(P, encoding="utf-8").read(); orig = s
def rep(old, new, tag):
    global s
    n=s.count(old)
    if n<1: print("MISS",tag); return False
    s=s.replace(old,new,1); print("OK  ",tag,"(x%d)"%n); return True

# --- 文案：五语加「复制搜索词」「已复制关键词」——
i18n = {
"'播放（规划中）': '播放（功能开发中）',": "'播放（规划中）': '播放（功能开发中）',\n    '复制搜索词': '复制搜索词',\n    '已复制搜索词': '已复制，去播放器搜索即可',",
"'播放（规划中）': '播放（功能開發中）',": "'播放（规划中）': '播放（功能開發中）',\n    '复制搜索词': '複製搜尋詞',\n    '已复制搜索词': '已複製，去播放器搜尋即可',",
"'播放（规划中）': 'Play (In Development)',": "'播放（规划中）': 'Play (In Development)',\n    '复制搜索词': 'Copy search term',\n    '已复制搜索词': 'Copied — paste it in your player',",
"'播放（规划中）': '再生（機能開発中）',": "'播放（规划中）': '再生（機能開発中）',\n    '复制搜索词': '検索語をコピー',\n    '已复制搜索词': 'コピーしました。プレイヤーで検索してください',",
"'播放（规划中）': '재생 (기능 개발 중)',": "'播放（规划中）': '재생 (기능 개발 중)',\n    '复制搜索词': '검색어 복사',\n    '已复制搜索词': '복사했어요. 플레이어에서 검색하세요',",
}
# 注意繁体/日文键的引号细节：直接用行内 '播放（规划中）' 作为锚点更稳妥
for anchor, add in i18n.items():
    if anchor in s:
        s = s.replace(anchor, add, 1); print("OK i18n", anchor[:20])
    else:
        print("MISS i18n", anchor[:30])

# 详情按钮区：在 watch-options 后加复制按钮
rep_old='''          <div class="watch-options" id="watch-options"><button class="action-btn play" disabled>${t('暂无正版观看渠道')}</button></div>
        </div>'''
rep_new='''          <div class="watch-options" id="watch-options"><button class="action-btn play" disabled>${t('暂无正版观看渠道')}</button></div>
          <button class="action-btn copy-search focusable" data-act="copy-search" title="${esc(t('复制搜索词'))}">⧉ ${t('复制搜索词')}</button>
        </div>'''
if rep_old in s:
    s=s.replace(rep_old,rep_new,1);print("OK copy button HTML")
else:print("MISS copy button HTML")

# bindDetailActions 里加复制绑定（在 data-act 绑定之后）——插在函数开头
anchor="""function bindDetailActions(c){
  $('#detail-close').onclick=closeDetail;"""
add="""function bindDetailActions(c){
  $('#detail-close').onclick=closeDetail;
  // v1.4：复制可搜索关键词（片名 + 原文名 + 年份 + 字幕语言），供用户在播放器/浏览器搜索播放
  const copyBtn=$('#detail-box [data-act="copy-search"]');
  if(copyBtn)copyBtn.onclick=()=>copySearchKeyword(c);"""
if anchor in s:
    s=s.replace(anchor,add,1);print("OK copy bind")
else:print("MISS copy bind")

# 新增 copySearchKeyword 函数（放在 bindDetailActions 前）
fn="""function buildSearchKeyword(c){
  const parts=[];
  const title=String(c.title||'').trim();
  const orig=String(c.title_orig||'').trim();
  if(title)parts.push(title);
  if(orig && orig!==title && !title.includes(orig))parts.push(orig);
  if(c.year)parts.push(String(c.year));
  // 字幕语言按界面语言（用户要搜到的通常是带自己语言字幕的版本）
  const subMap={zh:'中文字幕',hant:'中文字幕',en:'English subtitles',ja:'日本語字幕',ko:'한국어 자막'};
  const sub=subMap[state.lang.code]||subMap.zh;
  if(sub)parts.push(sub);
  return parts.join(' ');
}
async function copySearchKeyword(c){
  const kw=buildSearchKeyword(c);
  let ok=false;
  try{
    if(navigator.clipboard&&window.isSecureContext){await navigator.clipboard.writeText(kw);ok=true;}
    else{
      const ta=document.createElement('textarea');ta.value=kw;ta.style.position='fixed';ta.style.opacity='0';
      document.body.appendChild(ta);ta.select();ok=document.execCommand('copy');document.body.removeChild(ta);
    }
  }catch(e){ok=false;}
  toast(ok?t('已复制搜索词'):kw);
  track('copy_search',backendWorkId(c)||0,'detail',{keyword:kw});
}
"""
anchor2="function bindDetailActions(c){"
if anchor2 in s:
    s=s.replace(anchor2,fn+anchor2,1);print("OK copy fn inserted")
else:print("MISS copy fn")

open(P,'w',encoding='utf-8').write(s)
print('WROTE changed',len(s))
