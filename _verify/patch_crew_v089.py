# v0.8.9：演职员心形紧跟姓名 + 点击提示（五语）
import io
p = 'yingju-demo/static/index.html'
s = io.open(p, encoding='utf-8').read()
orig = s

# 1) CSS：名字不再 flex:1 撑满整行，心形紧跟其后；新增提示样式
s = s.replace(
  '.crew-name{border:0;background:transparent;color:#EDF1F6;font-size:13px;font-weight:700;text-align:left;padding:0;cursor:pointer;flex:1;min-width:0;outline:none;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}\n'
  '.crew-name:hover,.crew-name:focus{color:var(--accent2);text-decoration:underline}\n'
  '.crew-heart{border:0;background:transparent;color:#5a6272;font-size:18px;line-height:1;padding:2px 4px;cursor:pointer;flex:none;outline:none}',
  '.crew-name{border:0;background:transparent;color:#EDF1F6;font-size:13px;font-weight:700;text-align:left;padding:0;cursor:pointer;flex:0 1 auto;min-width:0;max-width:calc(100% - 40px);outline:none;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}\n'
  '.crew-name:hover,.crew-name:focus{color:var(--accent2);text-decoration:underline}\n'
  '.crew-heart{border:0;background:transparent;color:#5a6272;font-size:18px;line-height:1;padding:2px 2px 2px 5px;margin-left:1px;cursor:pointer;flex:none;outline:none}\n'
  '.crew-tip{font-size:11px;color:var(--dim2);line-height:1.5;padding:0 8px 7px}\n'
  '.crew-tip b{color:var(--accent2);font-weight:800}')

# 2) 两处渲染（detailHTML / fillCrew）心形按钮的 title 用真实五语键（原来键缺失，只显示简体）
old_btn = 'title="${t(\'喜欢这位影人\')}"'
new_btn = 'title="${t(\'喜欢就点心\')}"'
assert s.count(old_btn) == 2, s.count(old_btn)
s = s.replace(old_btn, new_btn)

# 3) 演职员区顶部加提示行（仅种子库加载后显示）
old_crew = '<div class="detail-crew" id="detail-crew">\n          <div class="line"><span class="k">${t(\'发行时间\')}</span>'
new_crew = '<div class="detail-crew" id="detail-crew">\n          ${state.seedTalents?`<div class="crew-tip">${t(\'喜欢就点心\')}</div>`:\'\'}\n          <div class="line"><span class="k">${t(\'发行时间\')}</span>'
assert old_crew in s
s = s.replace(old_crew, new_crew)

# 4) 五语字典：'喜欢就点心' 提示 + '喜欢这位影人' title 键。按各语言「导演」行定位插入
i18n = {
  "'导演': '导演',": ("'喜欢就点心': '喜欢的影人，点名字后面的 ♡ 就能加入偏好，让推荐更懂你',\n    '喜欢这位影人': '喜欢这位影人',\n    '导演': '导演',"),
  "'导演': '導演',": ("'喜歡就點心': '喜歡的影人，點名字後面的 ♡ 就能加入偏好，讓推薦更懂你',\n    '喜欢这位影人': '喜歡這位影人',\n    '导演': '導演',"),
  "'导演': 'Director',": ("'喜欢就点心': 'Like a person? Tap the ♡ after their name to add them to your preferences.',\n    '喜欢这位影人': 'Like this person',\n    '导演': 'Director',"),
  "'导演': '監督',": ("'喜欢就点心': '気になる人物は名前の横の ♡ をタップすると好みに追加され、おすすめがより合うようになります',\n    '喜欢这位影人': 'この人物が好き',\n    '导演': '監督',"),
  "'导演': '감독',": ("'喜欢就点心': '좋아하는 인물이 있다면 이름 옆의 ♡를 눌러 선호에 추가하세요. 추천이 더 정확해집니다.',\n    '喜欢这位影人': '이 인물 좋아하기',\n    '导演': '감독',"),
}
for key, val in i18n.items():
    assert s.count(key) == 1, (key, s.count(key))
    s = s.replace(key, val, 1)

assert s != orig
io.open(p, 'w', encoding='utf-8', newline='').write(s)
print('v0.8.9 crew patch applied')
