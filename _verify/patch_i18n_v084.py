#!/usr/bin/env python3
# -*- coding: utf-8 -*-
import io, re
P="yingju-demo/static/index.html"
s=io.open(P,encoding="utf-8").read()
# 各语言新词条：(喜欢这位影人, 登录后可评价影人, 暂未找到这位影人的资料)
trans=[
 ("喜欢这位影人","登录后可评价影人","暂未找到这位影人的资料"),
 ("喜歡這位影人","登入後可評價影人","暫未找到這位影人的資料"),
 ("Like this person","Sign in to rate people","No profile found for this person"),
 ("この人物を好き","ログインすると評価できます","この人物の資料が見つかりません"),
 ("이 인물 좋아요","로그인 후 평가할 수 있습니다","이 인물의 정보를 찾을 수 없습니다"),
]
# 按出现顺序定位 5 个 '导演' 行，逐个在其后插入
matches=list(re.finditer(r"'导演': '[^']*'",s))
assert len(matches)==5, len(matches)
# 从后往前插入，避免偏移
for idx in range(4,-1,-1):
    m=matches[idx]
    a,b,c=trans[idx]
    ins=(",\n    '喜欢这位影人': '%s', '登录后可评价影人': '%s', '暂未找到这位影人的资料': '%s'"%(a,b,c))
    # 原行是 '导演': 'xxx',  -> 在其后追加
    end=m.end()
    s=s[:end]+ins+s[end:]
io.open(P,"w",encoding="utf-8").write(s)
print("i18n patched: 5 langs x 3 keys")
