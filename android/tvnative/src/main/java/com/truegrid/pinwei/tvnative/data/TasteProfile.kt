package com.truegrid.pinwei.tvnative.data

import android.content.Context
import org.json.JSONObject
import kotlin.math.max

/**
 * 个性化推荐三级算法（定稿 v2 第二章）唯一真源。
 *
 * 数据资产：
 * - 偏好：/v1/taste/profile（spoken_likes、preferred_directions、excluded_ids）
 *         + /v1/user/profile（preferred_langs、preferred_regions）
 *         + /v1/user/marks/full（已看过/已收藏全局闸门 + 喜欢作品派生偏好）
 * - 影人 ID 与平替：assets/tv_taste_graph.json（由演员导演合集 v1.0 的 tmdb_person_id /
 *         substitutes_top5 生成，2410/2410 已对齐 v0.3，零编造）
 * - 作品池：/v1/filter/query + /v1/recommend 真实后端返回
 *
 * 规则：全局前置闸门剔除「已看过/已收藏」→ S/1/2/3 逐级计算 → 去重归位（只按最高等级出现一次）
 * → 同级按匹配度/热度排序 → 逐级降级补足，不空显。
 */
object TasteGraph {
    @Volatile private var personIds: Map<String, String> = emptyMap()
    @Volatile private var substitutes: Map<String, List<String>> = emptyMap()

    fun load(context: Context) {
        if (personIds.isNotEmpty()) return
        runCatching {
            val text = context.assets.open("tv_taste_graph.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            val ids = mutableMapOf<String, String>()
            root.optJSONObject("names")?.let { o ->
                o.keys().forEach { k -> o.optString(k).takeIf { it.isNotBlank() }?.let { ids[k] = it } }
            }
            val subs = mutableMapOf<String, List<String>>()
            root.optJSONObject("subs")?.let { o ->
                o.keys().forEach { k ->
                    val arr = o.optJSONArray(k) ?: return@forEach
                    val list = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                    if (list.isNotEmpty()) subs[k] = list
                }
            }
            personIds = ids
            substitutes = subs
        }
    }

    fun personId(name: String): String? = personIds[name]
    fun substitutesOf(name: String): List<String> = substitutes[name].orEmpty()
    val hasData: Boolean get() = personIds.isNotEmpty()

    /** 喜欢演员 → 平替演员（按 v0.3 substitutes_top5，去重、限量，优先有 tmdb id 的） */
    fun substituteActors(likedActors: Set<String>, limit: Int = 6): List<String> {
        val out = mutableListOf<String>()
        likedActors.forEach { actor ->
            substitutesOf(actor).forEach { sub ->
                if (sub !in likedActors && sub !in out && personIds.containsKey(sub)) out.add(sub)
            }
        }
        return out.take(limit)
    }
}

/** 从后端画像与标记派生出的用户口味（不伪造显式档案：派生来源在 [derived] 标注） */
data class UserTaste(
    val likedGenres: Set<String> = emptySet(),
    val likedLangs: Set<String> = emptySet(),
    val likedCountries: Set<String> = emptySet(),
    val likedActors: Set<String> = emptySet(),
    val likedDirectors: Set<String> = emptySet(),
    val excludedKeys: Set<String> = emptySet(),
    val likedWorkIds: Set<String> = emptySet(),
    val derived: Boolean = false,
    /** 2.54-5：用户显式偏好下推推荐硬约束（region / langTags 参数串；空偏好回退 all） */
    val recoRegions: List<String> = emptyList(),
    val recoLangTags: List<String> = emptyList(),
) {
    val regionParam: String get() = recoRegions.takeIf { it.isNotEmpty() }?.joinToString(",") ?: "all"
    val langTagsParam: String get() = recoLangTags.takeIf { it.isNotEmpty() }?.joinToString(",") ?: "all"

    val hasSignals: Boolean
        get() = likedGenres.isNotEmpty() || likedLangs.isNotEmpty() || likedCountries.isNotEmpty() ||
            likedActors.isNotEmpty() || likedDirectors.isNotEmpty()

    companion object {
        /** TMDB genre_id → 中文题材名（对齐后端 rec_engine.Signals.genre_cn） */
        private val GENRE_CN = mapOf(
            28 to "动作", 12 to "冒险", 16 to "动画", 35 to "喜剧", 80 to "犯罪",
            99 to "纪录片", 9648 to "悬疑", 18 to "剧情", 10751 to "家庭", 14 to "奇幻",
            36 to "历史", 27 to "恐怖", 10402 to "音乐", 10749 to "爱情", 878 to "科幻",
            10770 to "电视电影", 53 to "惊悚", 10752 to "战争", 37 to "西部",
        )

        /** 后端 preferred_directions.countries / preferred_regions → 小写 ISO 码集合 */
        private fun normCountries(raw: List<String>): Set<String> {
            val out = mutableSetOf<String>()
            raw.forEach { code ->
                when (val c = code.lowercase()) {
                    "huayu", "cn", "hk", "tw" -> out.addAll(listOf("cn", "hk", "tw"))
                    "eu" -> out.addAll(listOf("fr", "de", "es", "it", "gb", "se", "no", "dk", "fi", "pl", "ru", "nl", "be", "at", "ch", "pt", "ie", "gr", "cz", "hu"))
                    "us" -> out.addAll(listOf("us", "ca"))
                    "other" -> Unit   // 「其它」不是具体国家，不做交集约束
                    else -> if (c.length == 2) out.add(c)
                }
            }
            return out
        }

        /**
         * 由后端画像 + 用户标记构建 UserTaste。
         * 显式画像优先；缺失时仅从「喜欢」标记的作品反向派生类型/语言/国家，
         * 并在 [derived] 标注，避免把派生信号冒充用户显式选择。
         */
        fun build(
            profile: JSONObject?,
            userProfile: JSONObject?,
            marked: List<MarkedWork>,
        ): UserTaste {
            val excluded = mutableSetOf<String>()
            val likedWorks = mutableListOf<WorkItem>()
            marked.forEach { m ->
                // 全局前置闸门：已看过 / 已标记（含喜欢/不喜欢/想看）全部剔除
                if (m.watched || !m.state.isNullOrBlank()) excluded.add(m.work.itemKey)
                if (m.watched || m.state == "watched") excluded.add(m.work.itemKey)
                // 四态偏好（liu 8223879346）：favorite 与 want_watch 同属正向种子，超爱权重更高
                if (m.state == "favorite" || m.state == "want_watch") likedWorks.add(m.work)
            }

            val spoken = profile?.optJSONObject("spoken_likes")
            val directions = profile?.optJSONObject("preferred_directions")
            val actors = mutableSetOf<String>()
            val directors = mutableSetOf<String>()
            fun readPeople(arr: org.json.JSONArray?, target: MutableSet<String>) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val n = o.optString("name").ifBlank { o.optString("id") }
                    if (n.isNotBlank()) target.add(n)
                }
            }
            readPeople(spoken?.optJSONArray("actors"), actors)
            readPeople(spoken?.optJSONArray("directors"), directors)

            val explicitGenres = mutableSetOf<String>()
            val explicitCountries = mutableSetOf<String>()
            val gArr = directions?.optJSONArray("genres")
            if (gArr != null) {
                for (i in 0 until gArr.length()) {
                    val o = gArr.optJSONObject(i) ?: continue
                    if (o.optString("strength") == "dislike") continue
                    val gid = o.optInt("genre_id", 0)
                    GENRE_CN[gid]?.let { explicitGenres.add(it) }
                    o.optString("name").takeIf { it.isNotBlank() }?.let { explicitGenres.add(it) }
                }
            }
            profile?.optJSONArray("excluded_ids")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i).ifBlank { arr.optLong(i).toString() }
                    if (id.isNotBlank()) {
                        excluded.add(id)
                        excluded.add("id:$id")
                    }
                }
            }

            val explicitLangs = mutableSetOf<String>()
            val rawLangs = mutableListOf<String>()
            userProfile?.optJSONArray("preferred_langs")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { rawLangs.add(it) }
            }
            rawLangs.forEach { l ->
                val code = l.lowercase()
                explicitLangs.add(code)
                FilterSpec.LANG_EXPAND[code]?.let { explicitLangs.addAll(it) }
            }

            val countriesRaw = mutableListOf<String>()
            directions?.optJSONArray("countries")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { countriesRaw.add(it) }
            }
            userProfile?.optJSONArray("preferred_regions")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { countriesRaw.add(it) }
            }
            val explicitCountryCodes = normCountries(countriesRaw)

            // 派生信号：仅当显式画像缺项时，从「喜欢」作品统计补齐（不覆盖显式值）
            val derivedGenres = mutableSetOf<String>()
            val derivedLangs = mutableSetOf<String>()
            val derivedCountries = mutableSetOf<String>()
            likedWorks.forEach { w ->
                w.genres?.forEach { derivedGenres.add(it) }
                w.langTags?.forEach { g ->
                    derivedLangs.add(g)
                    FilterSpec.LANG_EXPAND[g]?.let { derivedLangs.addAll(it) }
                }
                w.countryCodes?.forEach { derivedCountries.add(it.lowercase()) }
                w.region?.let { reg -> normCountries(listOf(reg)).forEach { c -> derivedCountries.add(c) } }
            }
            val g = if (explicitGenres.isNotEmpty()) explicitGenres else derivedGenres
            val l = if (explicitLangs.isNotEmpty()) explicitLangs else derivedLangs
            val c = if (explicitCountryCodes.isNotEmpty()) explicitCountryCodes else derivedCountries
            val derived = (explicitGenres.isEmpty() && g.isNotEmpty()) ||
                (explicitLangs.isEmpty() && l.isNotEmpty()) ||
                (explicitCountryCodes.isEmpty() && c.isNotEmpty())
            // 2.54-5：显式偏好 → 推荐硬约束参数（region 桶码 / langTags 语言桶）
            val allowedRegions = setOf(
                "cn", "hk", "tw", "huayu", "us", "eu", "jp", "kr", "gb", "th", "es", "in", "it",
                "latam", "sea", "other",
            )
            val recoRegions = mutableListOf<String>()
            countriesRaw.forEach { raw ->
                val c = raw.lowercase()
                val mapped = when (c) {
                    "ca" -> "us"
                    "br", "mx", "ar", "cl", "co", "pe" -> "latam"
                    "sg", "my", "vn", "ph", "id" -> "sea"
                    else -> c
                }
                if (mapped in allowedRegions && mapped !in recoRegions) recoRegions.add(mapped)
            }
            val allowedLangBuckets = setOf(
                "hans", "hant", "yue", "ja", "ko", "en", "hi", "fr", "de", "ru", "es", "th", "it", "other",
            )
            val recoLangTags = mutableListOf<String>()
            rawLangs.forEach { raw ->
                val c = raw.lowercase()
                val expanded = FilterSpec.LANG_EXPAND[c] ?: listOf(c)
                expanded.forEach { b -> if (b in allowedLangBuckets && b !in recoLangTags) recoLangTags.add(b) }
            }
            return UserTaste(
                likedGenres = g,
                likedLangs = l,
                likedCountries = c,
                likedActors = actors,
                likedDirectors = directors,
                excludedKeys = excluded,
                likedWorkIds = likedWorks.map { it.itemKey }.toSet(),
                derived = derived,
                recoRegions = recoRegions,
                recoLangTags = recoLangTags,
            )
        }
    }
}

/** 带等级与命中信息的推荐条目（仅内部排序用，UI 仍消费 WorkItem） */
data class RankedWork(
    val work: WorkItem,
    val level: Int,      // 0=S，1=1级，2=2级，3=3级，4=兜底热门
    val match: Int,
    val reason: String,
)

object PersonalizedRanker {
    /**
     * S/1/2/3 + 全局闸门 + 去重归位 + 逐级降级补足。
     * @param pool 候选池（真实后端作品）
     * @param taste 用户口味
     * @param personLevel 影人作品映射：workKey → 1（喜欢演员/导演）或 3（喜欢演员的平替）
     */
    fun rank(
        pool: List<WorkItem>,
        taste: UserTaste,
        personLevel: Map<String, Int>,
        limit: Int = 24,
    ): List<RankedWork> {
        val seen = mutableSetOf<String>()
        val ranked = mutableListOf<RankedWork>()
        pool.forEach { w ->
            val key = w.itemKey
            if (key in taste.excludedKeys || key in seen) return@forEach
            seen.add(key)

            val genres = w.genres.orEmpty()
            val hits = genres.filter { it in taste.likedGenres }
            val allGenres = taste.likedGenres.isNotEmpty() && hits.size == taste.likedGenres.size
            val langHit = taste.likedLangs.isEmpty() ||
                w.langTags.orEmpty().any { it in taste.likedLangs }
            val countryHit = taste.likedCountries.isEmpty() ||
                w.countryCodes.orEmpty().any { it.lowercase() in taste.likedCountries } ||
                (!w.region.isNullOrBlank() && normRegionHit(w.region, taste.likedCountries))
            val pLevel = personLevel[key] ?: personLevel[w.title] ?: 9

            // S 级（超等级，绝对置顶）：喜欢类型全交集（≥2 项）∩ 语言 ∩ 国家
            val isS = taste.likedGenres.size >= 2 && allGenres && langHit && countryHit
            // 1 级：① 全交集 ② 喜欢演员的作品 ③ 喜欢导演的作品
            val isL1 = isS || (allGenres && langHit && countryHit) || pLevel == 1
            // 2 级：喜欢类型部分交集 ∩ 语言 ∩ 国家
            val isL2 = hits.isNotEmpty() && langHit && countryHit
            // 3 级：喜欢演员的平替的作品
            val isL3 = pLevel == 3

            val (level, reason) = when {
                isS -> 0 to "S · 全交集"
                isL1 -> 1 to (if (pLevel == 1) "喜欢影人" else "全交集")
                isL2 -> 2 to "部分交集"
                isL3 -> 3 to "平替影人"
                else -> 4 to "热门补全"
            }
            val score = (w.douban ?: w.voteAvg ?: 0.0)
            val match = hits.size * 10 + (if (langHit) 5 else 0) + (if (countryHit) 5 else 0) +
                (if (pLevel == 1) 30 else if (pLevel == 3) 10 else 0) +
                max(0, score.toInt())
            ranked.add(RankedWork(w, level, match, reason))
        }
        // 去重归位：同一部片只按最高等级出现一次（上面的 seen 已保证池内唯一）
        return ranked
            .sortedWith(compareBy<RankedWork> { it.level }
                .thenByDescending { it.match }
                .thenByDescending { it.work.douban ?: it.work.voteAvg ?: 0.0 })
            .take(limit)
    }

    private fun normRegionHit(region: String, countries: Set<String>): Boolean {
        val r = region.lowercase()
        return r in countries || (r == "huayu" && countries.any { it in setOf("cn", "hk", "tw") }) ||
            (r == "us" && "us" in countries) || (r == "jp" && "jp" in countries) ||
            (r == "kr" && "kr" in countries)
    }
}
