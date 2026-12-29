package com.truegrid.pinwei.tvnative.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 端上 TMDB 直连客户端（搜索打样）。
 *
 * 来源：liu #10 (8177177934) —— TVBox 直连 TMDB 搜索实测已获 PM 认可，端上直连由我方主导，
 * 后台零改动；与现有 [ApiClient] 双通道并存：**直连优先 → 超时 / 429 / 无网自动降级回 /v1 系列接口**。
 *
 * 红线（实现约束，勿破）：
 * 1. API Key 绝不硬编码进 APK：运行期由 [setApiKey] 注入（TokenStore 用户配置 / 远端配置下发
 *    `tmdb-config.json`）；无 key 时 [searchOutcome] 直接返回 fallback（reason=no_key）。
 * 2. CN 渠道保留 `/v1/search` 作合规门禁：调用方按 geo 判定传入 `allowDirect`；geo 未确认非大陆
 *    （默认值/失败/超时）一律 false，不直连，避免绕过 `CN_HIDDEN_IDS` 精准单片隐藏名单。
 *
 * 打样范围：搜索（scope=all / movie / series / person）。趋势、筛选按同模式后续再接。
 */
object TmdbDirectClient {
    private const val TMDB_BASE = "https://api.themoviedb.org/3"
    private const val IMG_BASE = "https://image.tmdb.org/t/p/w342"
    private const val UA = "PinweiTV/2.44 (Android TV; TMDB direct search)"

    /** 远端配置下发地址（静态站点，格式 {"api_key":"..."}）；仓库不存真实 key */
    private const val CONFIG_URL = "https://truegrid.cc.cd/tmdb-config.json"

    /** 直连预算：2.5s 未回即降级（TV 端搜索要"快"，不阻塞首屏） */
    internal const val DEFAULT_TIMEOUT_MS = 2500L

    /** 单测可指向本地回环桩；正式运行恒为 TMDB 官方端点 */
    @Volatile internal var baseUrl: String = TMDB_BASE
    @Volatile internal var configUrl: String = CONFIG_URL
    @Volatile internal var timeoutMs: Long = DEFAULT_TIMEOUT_MS

    /** API Key（运行时注入，绝不硬编码） */
    @Volatile private var apiKey: String? = null

    /** 共享连接池；单次调用按 timeoutMs 派生短超时 client（超时即快速降级） */
    private val baseClient: OkHttpClient by lazy { OkHttpClient.Builder().build() }

    private fun http(): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(minOf(1500L, timeoutMs), TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .build()

    fun setApiKey(key: String?) {
        apiKey = key?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun isConfigured(): Boolean = !apiKey.isNullOrBlank()

    /** 直连通道结果：channel=direct 表示成功；channel=fallback 时 result=null，由调用方走 ApiClient */
    data class Outcome(
        val result: SearchResult? = null,
        val channel: String,
        val reason: String? = null,
        val elapsedMs: Long = 0L,
    )

    private class HttpStatusException(val code: Int) : RuntimeException("HTTP $code")

    /**
     * 搜索（直连优先）：
     * - `allowDirect=false`（CN 渠道 / geo 未确认非大陆）/ 无 key → 不发起直连，直接 fallback；
     * - 直连成功但无任何作品/人物 → fallback（交给 /v1/search 的本地库 + 别名兜底）；
     * - 超时 / 429 / 5xx / 断网 / 解析失败 → fallback，绝不向上抛异常影响搜索主流程。
     */
    suspend fun searchOutcome(
        q: String,
        scope: String = "all",
        lang: String = "zh",
        allowDirect: Boolean = false,
    ): Outcome {
        val t0 = System.nanoTime()
        fun elapsed() = (System.nanoTime() - t0) / 1_000_000L
        if (q.isBlank()) return Outcome(SearchResult(query = q), "direct", null, 0L)
        if (!allowDirect) return Outcome(null, "fallback", "cn_gate", 0L)
        if (!isConfigured()) return Outcome(null, "fallback", "no_key", 0L)
        return try {
            val json = if (scope == "person") {
                getJson("/search/person", mapOf(
                    "query" to q, "language" to tmdbLang(lang), "page" to "1", "include_adult" to "false",
                ))
            } else {
                getJson("/search/multi", mapOf(
                    "query" to q, "language" to tmdbLang(lang), "page" to "1", "include_adult" to "false",
                ))
            }
            val res = if (scope == "person") parsePersonSearch(json, q) else parseSearch(json, q, scope)
            if (res.works.isEmpty() && res.people.isEmpty()) {
                Outcome(null, "fallback", "empty", elapsed())
            } else {
                Outcome(res, "direct", null, elapsed())
            }
        } catch (e: HttpStatusException) {
            Outcome(null, "fallback", if (e.code == 429) "http_429" else "http_${e.code}", elapsed())
        } catch (e: SocketTimeoutException) {
            Outcome(null, "fallback", "timeout", elapsed())
        } catch (e: InterruptedIOException) {
            Outcome(null, "fallback", "timeout", elapsed())
        } catch (e: java.io.IOException) {
            Outcome(null, "fallback", "network", elapsed())
        } catch (e: Exception) {
            Outcome(null, "fallback", "parse", elapsed())
        }
    }

    /** 远端配置下发：读取 tmdb-config.json 的 api_key；不可达/无 key 返回 null（静默，不阻塞） */
    suspend fun fetchRemoteApiKey(): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(configUrl).header("User-Agent", UA).build()
            http().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val o = JSONObject(resp.body?.string().orEmpty())
                o.optString("api_key").trim().takeIf { it.isNotEmpty() }
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---------- 请求 ----------

    private fun isBearer(k: String) = k.startsWith("eyJ") // TMDB v4 Read Access Token 为 JWT

    private fun getJson(path: String, params: Map<String, String>): JSONObject {
        val key = apiKey ?: throw IllegalStateException("no key")
        val qs = params.entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
        val url = if (isBearer(key)) "$baseUrl$path?$qs" else "$baseUrl$path?$qs&api_key=${enc(key)}"
        val b = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "application/json")
        if (isBearer(key)) b.header("Authorization", "Bearer $key")
        http().newCall(b.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw HttpStatusException(resp.code)
            return JSONObject(resp.body?.string().orEmpty())
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- 解析（与后端 brief / PersonHit 字段口径对齐） ----------

    internal fun tmdbLang(lang: String?): String = when (lang) {
        "zh" -> "zh-CN"
        "zh-Hant", "zh-TW" -> "zh-TW"
        "zh-HK" -> "zh-HK"
        "en" -> "en-US"
        "ja" -> "ja-JP"
        "ko" -> "ko-KR"
        else -> "zh-CN"
    }

    internal fun norm(s: String?): String = (s ?: "").lowercase().filter { it.isLetterOrDigit() }

    /** 解析 /search/multi：按 精确(exact) / 片名相关(title) / 其余(related) / 人物(people) 分组 */
    internal fun parseSearch(json: JSONObject, q: String, scope: String = "all"): SearchResult {
        val arr = json.optJSONArray("results") ?: JSONArray()
        val exact = mutableListOf<WorkItem>()
        val title = mutableListOf<WorkItem>()
        val related = mutableListOf<WorkItem>()
        val people = mutableListOf<PersonHit>()
        val nq = norm(q)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val mt = o.optString("media_type").ifBlank { if (o.has("title")) "movie" else "" }
            when (mt) {
                "person" -> if (scope == "all" || scope == "person") mapPerson(o)?.let { people.add(it) }
                "movie", "tv" -> {
                    if (scope == "movie" && mt != "movie") continue
                    if (scope in listOf("series", "variety", "anime") && mt != "tv") continue
                    val w = mapWork(o, mt)
                    val cand = norm(w.title) + "|" + norm(w.titleOrig)
                    when {
                        norm(w.title) == nq || (w.titleOrig != null && norm(w.titleOrig) == nq) -> exact.add(w)
                        nq.isNotEmpty() && cand.contains(nq) -> title.add(w)
                        else -> related.add(w)
                    }
                }
            }
        }
        val hasMore = json.optInt("page", 1) < json.optInt("total_pages", 1)
        return SearchResult(
            query = q,
            exact = exact,
            title = title,
            related = related,
            people = people,
            hasMore = hasMore,
        )
    }

    /** 解析 /search/person：person 专搜（scope=person）返回 PersonHit 列表 */
    internal fun parsePersonSearch(json: JSONObject, q: String): SearchResult {
        val arr = json.optJSONArray("results") ?: JSONArray()
        val people = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> mapPerson(o) } }
        return SearchResult(query = q, people = people)
    }

    private fun mapWork(o: JSONObject, mt: String): WorkItem {
        val isMovie = mt == "movie"
        val date = (if (isMovie) o.optString("release_date") else o.optString("first_air_date")).take(4).toIntOrNull()
        val rawTitle = (if (isMovie) o.optString("title") else o.optString("name")).trim()
        val orig = (if (isMovie) o.optString("original_title") else o.optString("original_name"))
            .trim().takeIf { it.isNotEmpty() }
        val poster = o.optString("poster_path").takeIf { it.isNotBlank() }?.let { IMG_BASE + it }
        val genres = o.optJSONArray("genre_ids")?.let { ja ->
            (0 until ja.length()).mapNotNull { GENRE_CN[ja.optInt(it)] }
        }?.takeIf { it.isNotEmpty() }
        val vote = o.optDouble("vote_average", 0.0).takeIf { !it.isNaN() && it > 0 }
        return WorkItem(
            id = o.optLong("id", 0L),
            title = rawTitle.ifEmpty { orig ?: "未命名" },
            titleOrig = orig,
            poster = poster,
            workType = if (isMovie) "movie" else "series",
            year = date?.takeIf { it > 0 },
            douban = null,
            voteAvg = vote?.let { kotlin.math.round(it * 10) / 10.0 },
            scoreSrc = "tmdb",
            genres = genres,
            reason = null,
            runtime = null,
            region = null,
            slot = null,
            slotKey = null,
        )
    }

    private fun mapPerson(o: JSONObject): PersonHit? {
        val id = o.optLong("id", 0L)
        val name = o.optString("name").trim()
        if (id <= 0L || name.isEmpty()) return null
        val img = o.optString("profile_path").takeIf { it.isNotBlank() }?.let { IMG_BASE + it }
        val knownFor = o.optJSONArray("known_for")?.let { ja ->
            (0 until ja.length()).mapNotNull { j ->
                val k = ja.optJSONObject(j) ?: return@mapNotNull null
                k.optString("title").ifBlank { k.optString("name") }.takeIf { it.isNotBlank() }
            }.joinToString("、").takeIf { it.isNotEmpty() }
        }
        return PersonHit(id = id.toString(), name = name, image = img, knownFor = knownFor)
    }

    /** 与后端 worker_entry.py GENRE_CN 同源（电影 19 类 + 剧集专属类） */
    private val GENRE_CN = mapOf(
        28 to "动作", 12 to "冒险", 16 to "动画", 35 to "喜剧", 80 to "犯罪", 99 to "纪录片",
        18 to "剧情", 10751 to "家庭", 14 to "奇幻", 36 to "历史", 27 to "恐怖", 10402 to "音乐",
        9648 to "悬疑", 10749 to "爱情", 878 to "科幻", 10770 to "电视电影", 53 to "惊悚",
        10752 to "战争", 37 to "西部",
        10759 to "动作冒险", 10762 to "儿童", 10763 to "新闻", 10764 to "真人秀",
        10765 to "科幻奇幻", 10766 to "肥皂剧", 10767 to "脱口秀", 10768 to "战争政治",
    )
}
