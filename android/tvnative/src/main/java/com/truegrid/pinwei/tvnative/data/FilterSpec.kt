package com.truegrid.pinwei.tvnative.data

import com.truegrid.pinwei.tvnative.ui.I18n
import com.truegrid.pinwei.tvnative.ui.UiLang
import org.json.JSONArray
import org.json.JSONObject

/**
 * 筛选与榜单逻辑唯一真源（与网页版 build/index.src.html 严格同源）。
 * 所有「显示内容/排序/筛选/榜单」口径以此为准，TV 各页不得再自定义分叉。
 * 对应网页版：REGION_MATRIX / TV_REGION_MATRIX / LANG_MATRIX / LANG_EXPAND /
 *             TMDB_MOVIE_GENRES / movieGenreTag / YEAR_STOPS / buildFilterBody / CHART_PICKS。
 */
object FilterSpec {

    // ---------- 类型（T1 定稿：各大类型入口一致含动画） ----------
    val TYPES = listOf("type_movie" to "movie", "type_series" to "series", "type_variety" to "variety", "type_anime" to "anime")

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

    /** 动画颗粒度粗：仅地区筛选（热度/评分/新旧排序），不提供题材/语言/年代/分数 */
    val ANIME_REGIONS = listOf(
        "region_huayu" to "huayu", "region_jp" to "jp", "region_us" to "us",
        "region_kr" to "kr", "region_other" to "other",
    )
    val ANIME_REGION_EXPAND = mapOf(
        "huayu" to listOf("cn", "hk", "tw"), "jp" to listOf("jp"), "us" to listOf("us"),
        "kr" to listOf("kr"), "other" to listOf("other"),
    )

    fun regionMatrixFor(type: String) = when (type) {
        "anime" -> ANIME_REGIONS
        "series", "variety" -> REGION_MATRIX_TV
        else -> REGION_MATRIX_MOVIE
    }

    fun regionExpandFor(type: String): Map<String, List<String>> = when (type) {
        "anime" -> ANIME_REGION_EXPAND
        "series", "variety" -> REGION_EXPAND_TV
        else -> REGION_EXPAND_MOVIE
    }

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

    // ---------- 题材（TMDB 电影 18 项标准名 → 数据侧标签；实测「悬疑」0 条、「悬疑惊悚」4278 条） ----------
    // H10：动画已独立分类，电影/电视剧题材均移除「动画」选项
    data class Genre(val id: Int, val name: String, val tag: String)
    val TMDB_MOVIE_GENRES = listOf(
        Genre(28, "动作", "动作"), Genre(12, "冒险", "冒险"),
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

    // ---------- 年代离散档位（网页版 YEAR_STOPS：14 档；2.62-31 末档动态含今年） ----------
    // minSdk 21 无 java.time API desugaring，沿用 Calendar 取当前年份（与 BOARD_YEARS 同源）
    private val currentYear: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    data class YearStop(val lo: Int, val hi: Int, val label: String)
    val YEAR_STOPS = listOf(
        YearStop(1900, 1959, "dec_earlier"), YearStop(1960, 1969, "dec_60"), YearStop(1970, 1979, "dec_70"),
        YearStop(1980, 1989, "dec_80"), YearStop(1990, 1999, "dec_90"), YearStop(2000, 2009, "dec_2000"),
        YearStop(2010, 2019, "dec_2010"), YearStop(2020, 2020, "2020"), YearStop(2021, 2021, "2021"),
        YearStop(2022, 2022, "2022"), YearStop(2023, 2023, "2023"), YearStop(2024, 2024, "2024"),
        YearStop(2025, 2025, "2025"), YearStop(currentYear, currentYear, "$currentYear"),
    )

    /** 2.62-31：按年份值（档位 lo）反查档位，供跨年锚点校验，避免索引漂移 */
    fun yearStopOfLo(lo: Int): YearStop? = YEAR_STOPS.firstOrNull { it.lo == lo }

    /** 2.62-31：按持久化的年份值锚点生成连续区间；跨年后缺失锚点自动忽略，不做索引漂移映射 */
    fun yearBandOfYearValues(yearValues: List<Int>): List<Pair<Int, Int>> {
        val stops = yearValues.mapNotNull { yearStopOfLo(it) }
        if (stops.isEmpty()) return emptyList()
        val sorted = stops.sortedBy { it.lo }
        return listOf(sorted.first().lo to sorted.last().hi)
    }

    /** M11/H4：分数离散档位，对应 [6,7) / [7,8) / [8,9) / [9,10]，label 为 opt key（UI 显示 6-7 等明确区间） */
    val SCORE_STOPS = listOf(
        "score_6" to 6.0, "score_7" to 7.0, "score_8" to 8.0, "score_9" to 9.0,
    )

    /**
     * H2/H4：年代与评分共用的「两端点滚动替换」选择模型。
     * 最多保留最近两次选择作区间端点；选第三个时丢弃最早端点；再次按已选端点则移除它。
     */
    fun <T> pickRangeEndpoint(current: List<T>, picked: T): List<T> = when {
        picked in current -> current.filter { it != picked }
        current.size >= 2 -> listOf(current.last(), picked)
        else -> current + picked
    }

    /** H2：年代端点索引 → 单个连续区间 [min(lo), max(hi)] */
    fun yearBandOfEndpoints(endpoints: List<Int>): List<Pair<Int, Int>> {
        if (endpoints.isEmpty()) return emptyList()
        val sorted = endpoints.sorted()
        return listOf(YEAR_STOPS[sorted.first()].lo to YEAR_STOPS[sorted.last()].hi)
    }

    /** H4：评分端点（档位下界）→ 半开区间 [min, max+1)，9+ 上界封顶 10.0 */
    fun scoreRangeOfEndpoints(endpoints: List<Double>): Pair<Double, Double> {
        if (endpoints.isEmpty()) return 5.8 to 10.0
        val sorted = endpoints.sorted()
        return sorted.first().coerceAtLeast(5.8) to (sorted.last() + 1.0).coerceAtMost(10.0)
    }

    /**
     * 发现页请求体：严格对齐网页版 buildFilterBody。
     * genre_mode=and（题材交集）、country_mode=or；
     * M11：评分按 [score_min, score_max] 区间筛选，电影不限时沿用 5.8 门槛；
     * F8：后端 /v1/filter/query 的 channel 分支（series/variety）要求 score_min >= 6.0，
     * 否则 400「评分范围必须在 6.0–10.0 之间」，故非电影类型统一 clamp 到 6.0。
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
        scoreMin: Double = 5.8,
        scoreMax: Double = 10.0,
    ): JSONObject = JSONObject().apply {
        // 动画：实测 genres/score_min 等参数无效，仅 channel=anime + regions + sort(hot/rating/year) 生效
        if (type == "anime") {
            put("channel", "anime")
            put("limit", limit)
            put("offset", offset)
            // R94①：filter/query 的评分词是 score，不认 rating（会静默降级成 mix）
            put("sort", when (sort) {
                "rating" -> "score"
                "year" -> "year"
                else -> "hot"
            })
            if (regions.isNotEmpty()) {
                put("regions", JSONArray().apply { expandRegionKeys(regions, type).forEach { put(it) } })
            }
            return@apply
        }
        put("limit", limit)
        put("offset", offset)
        put("sort", sortParam(sort))
        // F8：channel 分支（电视剧/综艺）后端校验 score_min >= 6.0，电影保留 5.8 票房救援门槛
        val effScoreMin = if (type == "movie") scoreMin else scoreMin.coerceAtLeast(6.0)
        put("score_min", effScoreMin)
        put("score_max", scoreMax)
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

    // ---------- T2：综艺「国内 = IP 所在国」（不考虑 VPN/代理） ----------
    val IP_COUNTRY_NAMES = mapOf(
        "CN" to "中国", "HK" to "中国香港", "MO" to "中国澳门", "TW" to "中国台湾",
        "US" to "美国", "JP" to "日本", "KR" to "韩国", "GB" to "英国", "FR" to "法国",
        "DE" to "德国", "ES" to "西班牙", "IT" to "意大利", "IN" to "印度", "TH" to "泰国",
        "CA" to "加拿大", "AU" to "澳大利亚", "BR" to "巴西", "MX" to "墨西哥", "SG" to "新加坡",
        "MY" to "马来西亚", "ID" to "印度尼西亚", "PH" to "菲律宾", "VN" to "越南", "RU" to "俄罗斯",
    )

    fun ipCountryName(code: String): String = IP_COUNTRY_NAMES[code.uppercase()] ?: "当地"

    /** R23：IP 国家名按界面语言渲染（未知国家回落「当地」译文） */
    fun ipCountryLabel(lang: UiLang, code: String): String {
        val k = "ipc_${code.uppercase().take(2)}"
        return if (I18n.hasKey(k)) I18n.t(lang, k) else I18n.t(lang, "ipc_LOCAL")
    }

    /** R23：趋势 tab 标题（热播电影 / 电影榜单 …）按界面语言渲染 */
    fun trendTabLabel(lang: UiLang, key: String, fallback: String): String {
        val k = "tr_$key"
        return if (I18n.hasKey(k)) I18n.t(lang, k) else fallback
    }

    /** R23：榜单名（含综艺按 IP 国动态生成的本地聚合榜）按界面语言渲染；未知榜单回落中文原名 */
    fun chartLabel(lang: UiLang, chartKey: String, fallback: String): String {
        if (isIpFallbackChart(chartKey)) {
            val cc = ipFallbackCountry(chartKey).uppercase().take(2)
            return I18n.t(lang, "ch_ip_fallback").replace("%s", ipCountryLabel(lang, cc))
        }
        val k = "ch_$chartKey"
        return if (I18n.hasKey(k)) I18n.t(lang, k) else fallback
    }

    /**
     * T2 定稿：综艺榜单「国内」改为 IP 所在国（相对词按 IP 动态解释），不考虑 VPN。
     * - 有对应现成榜单的国家（中/美/日/韩）显示「XX国口碑综艺/剧集」，美国沿用现清晰口径；
     * - 无对应榜单的国家，用 origin_country=IP国 从 TMDB 聚合本地作品、按热度/评分排「XX国热播综艺（本地内容聚合）」兜底不空显。
     */
    fun varietyChartPicks(ipCountry: String): List<Pair<String, String>> {
        val cc = ipCountry.uppercase().take(2)
        val name = ipCountryName(cc)
        val domestic = when (cc) {
            "CN" -> "rank_variety_cn" to "中国口碑综艺榜"
            "US" -> "rank_tv_us" to "美国口碑剧集榜"
            "JP" -> "classic_jp_tv" to "日本经典剧集榜"
            "KR" -> "rank_tv_kr" to "韩国口碑剧集榜"
            else -> "ip_variety_$cc" to "${name}热播综艺（本地内容聚合）"
        }
        return listOf(
            domestic,
            "rank_variety_world" to "国外口碑综艺榜",
            "rank_variety" to "综艺口碑榜",
            "hot_variety" to "实时热门综艺",
        )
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
        TrendTab("chart_variety", "综艺榜单", "chart", typeKey = "type_variety", picks = varietyChartPicks("CN")),
        // 动画（anime）数据颗粒度粗：后端 /v1/charts 无动画榜单、/v1/filter/query 对 genres/score_min 无效；
        // 按产品口径仅在「热播动画」提供「热度/评分/新旧」排序 + 地区筛选，不设伪榜单、不提供题材等无效筛选。
    )
    val CHART_MOVIE_KEYS = TREND_TABS.first { it.key == "chart_movie" }.picks.map { it.first }.toSet()

    fun isIpFallbackChart(key: String): Boolean = key.startsWith("ip_variety_")
    fun ipFallbackCountry(key: String): String = key.removePrefix("ip_variety_")
}
