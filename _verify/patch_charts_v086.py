#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v0.8.6：把新榜单入口与五语文案打进前端（index.html / webapp.html 同步）。"""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
STATIC = os.path.join(ROOT, "yingju-demo", "static")
FILES = [os.path.join(STATIC, "index.html"), os.path.join(STATIC, "webapp.html")]

OLD_PICKS = """const CHART_PICKS = {
  chart_movie:[['hot_movie','实时热门电影'],['week_movie','一周口碑电影榜'],['douban_top250','豆瓣电影Top250'],['imdb_top200','IMDb Top200'],
    ['filmarks_trend_movie','Filmarks热门电影榜 · トレンド'],['filmarks_rec_movie','Filmarks口碑电影榜 · おすすめ']],
  chart_tv:[['hot_tv','实时热门电视'],['rank_tv_cn','中文口碑剧集榜 · 豆瓣'],['rank_tv_filmarks','日本口碑剧集榜 · Filmarks'],
    ['rank_tv_kr','韩国口碑剧集榜'],['rank_tv_us','美国口碑剧集榜'],['rank_tv_global','全球口碑剧集榜']],
  chart_variety:[['rank_variety_cn','国内口碑综艺榜'],['rank_variety_world','国外口碑综艺榜']]
};"""
NEW_PICKS = """const CHART_PICKS = {
  // v0.8.6：Filmarks 只保留官方 trend 两榜（推荐电影/推荐电视剧，均为新片）；
  // 电影榜增日本/韩国电影票房榜（分开），剧集榜增日本/韩国经典剧集榜。
  chart_movie:[['hot_movie','实时热门电影'],['week_movie','一周口碑电影榜'],['douban_top250','豆瓣电影Top250'],['imdb_top200','IMDb Top200'],
    ['filmarks_rec_movie','Filmarks推荐电影榜'],['box_jp_movie','日本电影票房榜'],['box_kr_movie','韩国电影票房榜']],
  chart_tv:[['hot_tv','实时热门电视'],['rank_tv_cn','中文口碑剧集榜 · 豆瓣'],['rank_tv_filmarks','Filmarks推荐电视剧榜'],
    ['classic_jp_tv','日本经典剧集榜'],['classic_kr_tv','韩国经典剧集榜'],
    ['rank_tv_kr','韩国口碑剧集榜'],['rank_tv_us','美国口碑剧集榜'],['rank_tv_global','全球口碑剧集榜']],
  chart_variety:[['rank_variety_cn','国内口碑综艺榜'],['rank_variety_world','国外口碑综艺榜']]
};
const TV_CHART_KEYS = new Set(['hot_tv','rank_tv_cn','rank_tv_filmarks','classic_jp_tv','classic_kr_tv',
  'rank_tv_kr','rank_tv_us','rank_tv_global']);"""

OLD_ROUTE = """  if(key.startsWith('rank_variety')){state.boardTab='chart_variety';state.chartPick.chart_variety=key;}
  else if(key.startsWith('rank_tv')){state.boardTab='chart_tv';state.chartPick.chart_tv=key;}"""
NEW_ROUTE = """  else if(key.startsWith('rank_variety')){state.boardTab='chart_variety';state.chartPick.chart_variety=key;}
  else if(key.startsWith('rank_tv') || TV_CHART_KEYS.has(key)){state.boardTab='chart_tv';state.chartPick.chart_tv=key;}"""

I18N = {
    "zh": ["Filmarks推荐电影榜", "Filmarks推荐电视剧榜", "日本电影票房榜", "韩国电影票房榜", "日本经典剧集榜", "韩国经典剧集榜"],
    "hant": ["Filmarks推薦電影榜", "Filmarks推薦電視劇榜", "日本電影票房榜", "韓國電影票房榜", "日本經典劇集榜", "韓國經典劇集榜"],
    "en": ["Filmarks Recommended Movies", "Filmarks Recommended Series", "Japan Box Office Movies", "Korea Box Office Movies", "Classic Japanese Series", "Classic Korean Series"],
    "ja": ["Filmarksおすすめ映画", "Filmarksおすすめドラマ", "日本映画興行ランキング", "韓国映画興行ランキング", "日本ドラマ名作ランキング", "韓国ドラマ名作ランキング"],
    "ko": ["Filmarks 추천 영화", "Filmarks 추천 드라마", "일본 영화 흥행 순위", "한국 영화 흥행 순위", "일본 명작 드라마 순위", "한국 명작 드라마 순위"],
}
LANG_ORDER = ["zh", "hant", "en", "ja", "ko"]
OLD_I18N_LINE = "    'Filmarks口碑电影榜 · おすすめ': '%s',"


def patch(path):
    s = open(path, encoding="utf-8").read()
    assert OLD_PICKS in s, "CHART_PICKS not found: " + path
    s = s.replace(OLD_PICKS, NEW_PICKS, 1)
    assert OLD_ROUTE in s, "route not found: " + path
    s = s.replace(OLD_ROUTE, NEW_ROUTE, 1)
    pos = 0
    for lang in LANG_ORDER:
        needle = OLD_I18N_LINE % {
            "zh": "Filmarks口碑电影榜 · おすすめ", "hant": "Filmarks口碑電影榜 · おすすめ",
            "en": "Filmarks Top Movies", "ja": "Filmarksおすすめ映画",
            "ko": "Filmarks 추천 영화",
        }[lang]
        i = s.find(needle, pos)
        assert i >= 0, "i18n line not found: %s %s" % (lang, path)
        end = s.find("\n", i) + 1
        keys = ["Filmarks推荐电影榜", "Filmarks推荐电视剧榜", "日本电影票房榜",
                "韩国电影票房榜", "日本经典剧集榜", "韩国经典剧集榜"]
        extra = "".join("    '%s': '%s',\n" % (k, v) for k, v in zip(keys, I18N[lang]))
        s = s[:end] + extra + s[end:]
        pos = end + len(extra)
    open(path, "w", encoding="utf-8", newline="").write(s)
    print("patched", path, len(s))


if __name__ == "__main__":
    for f in FILES:
        patch(f)
