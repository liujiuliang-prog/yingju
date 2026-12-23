package com.truegrid.pinwei.tvnative.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 筛选与榜单逻辑唯一真源（与网页版 build/index.src.html 严格同源）。
 * 所有「显示内容/排序/筛选/榜单」口径以此为准，TV 各页不得再自定义分叉。
 * 对应网页版：REGION_MATRIX / TV_REGION_MATRIX / LANG_MATRIX / LANG_EXPAND /
 *             TMDB_MOVIE_GENRES / movieGenreTag / YEAR_STOPS / buildFilterBody / CHART_PICKS。
 */
object FilterSpec {

    // ---------- 类型（网页版 defaultFilters / filterGroups：电影/电视剧/综艺，无「全部」、无动画） ----------
    val TYPES = listOf("type_movie" to "movie", "type_series" to "series", "type_variety" to "variety")

    // ---------- 排序（网页版 filterGroups：热度/评分/新旧；buildFilterBody：rating→score, year→year） ----------
    val SORTS = listOf("sort_hot" to "hot", "sort_rating" to "rating", "sort_year" to "year")
    fun sortParam(key: String): String = when (key) {
        "rating" -> "score"
        "year" -> "year"
        else -> "hot"
    }

    // ---------- 地区矩阵（电影 6 组 / 剧集综艺 11 项） ----------
    val REGION_MATRIX_MOVIE = listOf(
        "region_huayu" to "huayu", "region_us" to "us", "region_eu" to "eu",
        "region_jp" to "jp", "region_kr" to "kr", "region_other" to "other",
    )
    val REGION_EXPAND_MOVIE: Map<String, List<String>> = mapOf(
        "huayu" to listOf("cn", "hk", "tw"),
        "us" to listOf("us"), "eu" to listOf("eu"), "jp" to listOf("jp"), "kr" to listOf("kr"),
        "other" to listOf("latam", "sea", "in", "other"),
    )
    val REGION_MATRIX_TV = listOf(
        "region_huayu" to "huayu", "region_us" to "us", "region_jp" to "jp", "region_kr" to "kr",
        "region_gb" to "gb", "region_th" to "th", "region_es" to "es", "region_in" to "in", "region_it" to "it",
        "region_eu" to "eu", "region_other" to "other",
    )
    val REGION_EXPAND_TV: Map<String, List<String>> = mapOf(
        "huayu" to listOf("cn", "hk", "tw"),
        "us" to listOf("us"), "jp" to listOf("jp"), "kr" to listOf("kr"),
        "gb" to listOf("gb"), "th" to listOf("th"), "es" to listOf("es"),
        "in" to listOf("in"), "it" to listOf("it"),
        "eu" to listOf("eu"),
        "other" to listOf("latam", "sea", "other"),
    )

    fun regionMatrixFor(type: String) =
        if (type == "series" || type == "variety") REGION_MATRIX_TV else REGION_MATRIX_MOVIE

    fun regionExpandFor(type: String): Map<String, List<String>> =
        if (type == "series" || type == "variety") REGION_EXPAND_TV else REGION_EXPAND_MOVIE

    /** 前端 key → 后端桶码串（all 保持不变） */
    fun recoRegionParam(key: String, type: String = "movie"): String =
        if (key.isBlank() || key == "all") "all"
        else expandRegionKeys(listOf(key), type).joinToString(",")

    fun expandRegionKeys(keys: List<String>, type: String): List<String> {
        val ex = regionExpandFor(type)
        val out = mutableListOf<String>()
        for (k in keys) {
            val codes = ex[k] ?: listOf(k)
            for (c in codes) if (!out.contains(c)) out.add(c)
        }
        return out
    }

    // ---------- 语言（10 项 → 14 桶码） ----------
    val LANG_OPTS = listOf(
        "lang_zh" to "zh", "lang_ja" to "ja", "lang_ko" to "ko", "lang_en" to "en", "lang_fr" to "fr",
        "lang_de" to "de", "lang_es" to "es", "lang_ru" to "ru", "lang_hi" to "hi", "lang_other" to "other",
    )
    val LANG_EXPAND = mapOf(
        "zh" to listOf("hans", "hant", "yue"),
        "en" to listOf("en"), "ja" to listOf("ja"), "ko" to listOf("ko"), "hi" to listOf("hi"),
        "fr" to listOf("fr"), "de" to listOf("de"), "ru" to listOf("ru"), "es" to listOf("es"),
        "other" to listOf("th", "it", "other"),
    )
    fun recoLangParam(key: String): String =
        if (key.isBlank() || key == "all") "all" else expandLangKeys(listOf(key)).joinToString(",")

    fun expandLangKeys(keys: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (k in keys) {
            val codes = LANG_EXPAND[k] ?: listOf(k)
            for (c in codes) if (!out.contains(c)) out.add(c)
        }
        return out
    }

    // ---------- 题材（TMDB 电影 19 项标准名 → 数据侧标签；实测「悬疑」0 条、「悬疑惊悚」4278 条） ----------
    data class Genre(val id: Int, val name: String, val tag: String)
    val TMDB_MOVIE_GENRES = listOf(
        Genre(28, "动作", "动作"), Genre(12, "冒险", "冒险"), Genre(16, "动画", "动画"),
        Genre(35, "喜剧", "喜剧"), Genre(80, "犯罪", "犯罪"), Genre(99, "纪录片", "纪录片"),
        Genre(18, "剧情", "剧情"), Genre(10751, "家庭", "家庭"), Genre(14, "奇幻", "奇幻"),
        Genre(36, "历史", "历史"), Genre(27, "恐怖", "恐怖"), Genre(10402, "音乐", "音乐歌舞"),
        Genre(9648, "悬疑", "悬疑惊悚"), Genre(10749, "爱情", "爱情"), Genre(878, "科幻", "科幻"),
        Genre(10770, "电视电影", "电视电影"), Genre(53, "惊悚", "惊悚"),
        Genre(10752, "战争", "战争"), Genre(37, "西部", "西部"),
    )
    fun movieGenreTag(name: String): String =
        TMDB_MOVIE_GENRES.firstOrNull { it.name == name || it.id.toString() == name }?.tag ?: name

    /** 电影题材标准名 → 数据侧标签列表（对齐网页版 buildFilterBody 的 genres 映射） */
    fun movieGenreTags(names: List<String>): List<String> = names.map { movieGenreTag(it) }

    /** 剧集/综艺题材选项（/v1/works/options?channel= 返回，id 为数字） */
    data class GenreOption(val id: Any, val name: String)

    // ---------- 年代离散档位（网页版 YEAR_STOPS：14 档） ----------
    data class YearStop(val lo: Int, val hi: Int, val label: String)
    val YEAR_STOPS = listOf(
        YearStop(1900, 1959, "dec_earlier"), YearStop(1960, 1969, "dec_60"), YearStop(1970, 1979, "dec_70"),
        YearStop(1980, 1989, "dec_80"), YearStop(1990, 1999, "dec_90"), YearStop(2000, 2009, "dec_2000"),
        YearStop(2010, 2019, "dec_2010"), YearStop(2020, 2020, "2020"), YearStop(2021, 2021, "2021"),
        YearStop(2022, 2022, "2022"), YearStop(2023, 2023, "2023"), YearStop(2024, 2024, "2024"),
        YearStop(2025, 2025, "2025"), YearStop(2026, 2026, "2026"),
    )

    /** 分数离散档位（T7 定稿：不用滑块，遥控器 D-pad 精确可控），label 为 opt key */
    val SCORE_STOPS = listOf(
        "any" to 0.0, "score_6" to 6.0, "score_7" to 7.0, "score_8" to 8.0, "score_9" to 9.0,
    )

    /**
     * 发现页请求体：严格对齐网页版 buildFilterBody。
     * genre_mode=and（题材交集）、country_mode=or、score_min=6.0、score_max=10。
     */
    fun buildDiscoverBody(
        type: String = "movie",
        sort: String = "hot",
        genres: List<Any> = emptyList(),
        yearBands: List<Pair<Int, Int>> = emptyList(),
        regions: List<String> = emptyList(),
        langTags: List<String> = emptyList(),
        offset: Int = 0,
        limit: Int = 60,
        scoreMin: Double = 6.0,
    ): JSONObject = JSONObject().apply {
        put("limit", limit)
        put("offset", offset)
        put("sort", sortParam(sort))
        put("score_min", scoreMin)
        put("score_max", 10)
        put("genre_mode", "and")
        put("country_mode", "or")
        if (type == "series" || type == "variety") put("channel", type)
        if (genres.isNotEmpty()) {
            put("genres", JSONArray().apply { genres.forEach { put(it) } })
        }
        if (yearBands.isNotEmpty()) {
            put("yearBands", JSONArray().apply {
                yearBands.forEach { (lo, hi) -> put(JSONArray().apply { put(lo); put(hi) }) }
            })
        }
        if (regions.isNotEmpty()) {
            put("regions", JSONArray().apply {
                expandRegionKeys(regions, type).forEach { put(it) }
            })
        }
        if (langTags.isNotEmpty()) {
            put("langTags", JSONArray().apply {
                expandLangKeys(langTags).forEach { put(it) }
            })
        }
    }

    // ---------- 趋势标签与榜单（网页版 BOARD_TABS / CHART_PICKS） ----------
    data class TrendTab(
        val key: String, val label: String, val kind: String,
        val group: String = "", val picks: List<Pair<String, String>> = emptyList(),
        val typeKey: String = "",
    )
    val BOARD_SORTS = listOf("sort_hot" to "hot", "sort_rating" to "rating", "sort_year" to "year")
    val CHART_SORTS = listOf("sort_default" to "default", "sort_rating" to "rating", "sort_hot" to "hot", "sort_year" to "year")
    val BOARD_SCORES = listOf("any" to "0", "score_7plus" to "7", "score_8plus" to "8", "score_9plus" to "9")
    val BOARD_YEARS: List<Pair<String, String>>
        get() {
            val y = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            return listOf("any" to "0", "year_3y" to (y - 2).toString(), "year_2y" to (y - 1).toString(), "year_this" to y.toString())
        }

    val TREND_TABS = listOf(
        TrendTab("hot_movie", "热播电影", "hot", "movie_hot", typeKey = "type_movie"),
        TrendTab("hot_tv", "热播电视剧", "hot", "series_hot", typeKey = "type_series"),
        TrendTab("hot_variety", "热播综艺", "hot", "variety_hot", typeKey = "type_variety"),
        TrendTab("hot_anime", "热播动画", "hot", "anime_hot", typeKey = "type_anime"),
        TrendTab("chart_movie", "电影榜单", "chart", typeKey = "type_movie", picks = listOf(
            "hot_movie" to "实时热门电影", "week_movie" to "一周口碑电影榜",
            "douban_top250" to "豆瓣电影Top250", "imdb_top200" to "IMDb Top200",
            "filmarks_trend_movie" to "Filmarks热门电影榜",
            "box_jp_movie" to "日本电影票房榜", "box_kr_movie" to "韩国电影票房榜",
        )),
        TrendTab("chart_tv", "电视剧榜单", "chart", typeKey = "type_series", picks = listOf(
            "hot_tv" to "实时热门电视", "rank_tv_cn" to "中文口碑剧集榜 · 豆瓣",
            "rank_tv_filmarks" to "Filmarks推荐电视剧榜",
            "classic_jp_tv" to "日本经典剧集榜", "classic_kr_tv" to "韩国经典剧集榜",
            "rank_tv_kr" to "韩国口碑剧集榜", "rank_tv_us" to "美国口碑剧集榜",
            "rank_tv_global" to "全球口碑剧集榜",
        )),
        TrendTab("chart_variety", "综艺榜单", "chart", typeKey = "type_variety", picks = listOf(
            "rank_variety_cn" to "国内口碑综艺榜", "rank_variety_world" to "国外口碑综艺榜",
        )),
        // 后端 /v1/charts 无动画专属 key；动画榜单基于真实 /v1/hot?group=anime_hot 按三种排序呈现，
        // 默认「热门动画榜」保证不空显，不编造榜单名。
        TrendTab("chart_anime", "动画榜单", "chart", typeKey = "type_anime", picks = listOf(
            "anime_hot" to "热门动画榜", "anime_rating" to "动画评分榜", "anime_year" to "动画新片榜",
        )),
    )
    val CHART_MOVIE_KEYS = TREND_TABS.first { it.key == "chart_movie" }.picks.map { it.first }.toSet()
    val ANIME_CHART_KEYS = TREND_TABS.first { it.key == "chart_anime" }.picks.map { it.first }.toSet()
}
