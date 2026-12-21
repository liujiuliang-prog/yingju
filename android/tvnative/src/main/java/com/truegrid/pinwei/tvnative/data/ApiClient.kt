package com.truegrid.pinwei.tvnative.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 品味后端 API 客户端（OkHttp + org.json 手写解析，零反射、R8 友好）。
 * 基址与网页版一致：window.YJ_API_BASE = https://api.truegrid.cc.cd
 */
object ApiClient {
    private const val BASE = "https://api.truegrid.cc.cd"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    /** 通用 GET，返回 JSONObject，失败抛异常由上层捕获 */
    private suspend fun getJson(path: String): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(BASE + path)
            .header("User-Agent", "PinweiAndroid-TV/2.0")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code} for $path")
            val body = resp.body?.string().orEmpty()
            JSONObject(body)
        }
    }

    /** 首页精选 24 部（游客，无需登录） */
    suspend fun curated(lang: String = "zh"): List<WorkItem> = withContext(Dispatchers.IO) {
        val path = "/v1/recommend/curated?user_id=guest&lang=$lang" +
            "&batch_seed=0&region=all&langTags=all"
        val d = getJson(path)
        parseItems(d.optJSONArray("items"))
    }

    /** 首页多行数据（按 slot 分区） */
    suspend fun homeGrid(lang: String = "zh"): List<WorkItem> = withContext(Dispatchers.IO) {
        val d = getJson("/v1/home/grid?lang=$lang")
        parseItems(d.optJSONArray("items"))
    }

    /** 作品详情补充（curated item 已带大部分字段，此接口补简介等） */
    suspend fun detail(id: Long): JSONObject? = withContext(Dispatchers.IO) {
        try { getJson("/v1/movies/$id") } catch (e: Exception) { null }
    }

    /**
     * 用户 IP 归属（服务端按请求源 IP 判定）。
     * 后端 /v1/geo 实测返回 {"country":"CN","region":"CN"}。
     * 失败兜底：探测 YouTube 缩略图域名可达性——不可达判为大陆墙内（用 B站源）。
     */
    suspend fun geo(): GeoInfo = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/geo")
            GeoInfo(
                country = d.optString("country").takeIf { it.isNotBlank() },
                region = d.optString("region").takeIf { it.isNotBlank() },
                source = "geo",
            )
        } catch (e: Exception) {
            val mainland = !isYoutubeReachable()
            GeoInfo(source = if (mainland) "probe-mainland" else "probe-overseas", mainlandOverride = mainland)
        }
    }

    /** 短超时探测 YouTube 缩略图域名（墙内不可达 → true 判为大陆） */
    private fun isYoutubeReachable(): Boolean {
        val probe = client.newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder().url("https://i.ytimg.com").head().build()
        return try {
            probe.newCall(req).execute().use { true } // 有响应即视为可达（含 502 等，说明链路通）
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 预告片/影评视频列表。
     * 参数名必须是 movie_id（散人 2026-12-21 实测：用 id 会被读成 0，返回 4 条降级的全 youtube 数据；
     * 用 movie_id 才返回正确的 6 条，其中含 bilibili 源）。
     */
    suspend fun embed(id: Long): EmbedResponse = withContext(Dispatchers.IO) {
        val path = "/v1/videos/embed?movie_id=$id&lang=zh"
        val d = try { getJson(path) } catch (e: Exception) { return@withContext EmbedResponse(emptyList()) }
        EmbedResponse(
            videos = parseVideos(d.optJSONArray("videos")),
            trailers = parseVideos(d.optJSONArray("trailers")),
            reviews = parseVideos(d.optJSONArray("reviews")),
            video = d.optJSONObject("video")?.let { parseVideo(it) },
            url = d.optString("url").takeIf { it.isNotBlank() },
        )
    }

    /**
     * 跨应用唤起规则表（可选服务端覆盖，设计书 A10 v2.9）。
     * 后端未部署 /v1/app_routing_rules 时返回 null，调用方回落内置默认表——不阻塞。
     * 约定格式：{"version":1,"targets":[{"id","display_name","packages":[],"strategy",
     *   "category","uri_templates":[],"supports_imdb":false,"priority":0}]}
     */
    suspend fun appRoutingRules(): com.truegrid.pinwei.tvnative.platform.AppRoutingRules? =
        withContext(Dispatchers.IO) {
            try {
                val d = getJson("/v1/app_routing_rules")
                val arr = d.optJSONArray("targets") ?: return@withContext null
                val targets = (0 until arr.length()).mapNotNull { i ->
                    try {
                        val o = arr.getJSONObject(i)
                        val pkgs = o.optJSONArray("packages")?.let { ja ->
                            (0 until ja.length()).map { ja.optString(it) }
                        }.orEmpty()
                        val uris = o.optJSONArray("uri_templates")?.let { ja ->
                            (0 until ja.length()).map { ja.optString(it) }
                        }.orEmpty()
                        com.truegrid.pinwei.tvnative.platform.AppTargetConfig(
                            id = o.optString("id"),
                            displayName = o.optString("display_name").ifBlank { o.optString("id") },
                            packageCandidates = pkgs,
                            strategy = runCatching {
                                com.truegrid.pinwei.tvnative.platform.LaunchStrategy.valueOf(
                                    o.optString("strategy").uppercase()
                                )
                            }.getOrDefault(com.truegrid.pinwei.tvnative.platform.LaunchStrategy.DEEP_LINK_URI),
                            category = if (o.optString("category").equals("player", true))
                                com.truegrid.pinwei.tvnative.platform.TargetCategory.PLAYER
                            else com.truegrid.pinwei.tvnative.platform.TargetCategory.LEGAL,
                            uriTemplates = uris,
                            supportsImdb = o.optBoolean("supports_imdb"),
                            priority = o.optInt("priority", 0),
                        )
                    } catch (e: Exception) { null }
                }
                if (targets.isEmpty()) null
                else com.truegrid.pinwei.tvnative.platform.AppRoutingRules(
                    version = d.optInt("version", 1),
                    targets = targets,
                )
            } catch (e: Exception) {
                null
            }
        }

    // ---------- 解析helper ----------
    private fun parseItems(arr: JSONArray?): List<WorkItem> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            try {
                val o = arr.getJSONObject(i)
                WorkItem(
                    id = o.optLong("id"),
                    title = o.optString("title", "未命名"),
                    poster = o.optString("poster").takeIf { it.isNotBlank() },
                    workType = o.optString("work_type").takeIf { it.isNotBlank() },
                    year = o.optInt("year", 0).takeIf { it > 0 },
                    douban = o.optDouble("douban", Double.NaN).takeIf { !it.isNaN() && it > 0 },
                    voteAvg = o.optDouble("vote_avg", Double.NaN).takeIf { !it.isNaN() && it > 0 },
                    scoreSrc = o.optString("score_src").takeIf { it.isNotBlank() },
                    genres = o.optJSONArray("genres")?.let { ja ->
                        (0 until ja.length()).map { ja.optString(it) }
                    },
                    reason = o.optString("reason").takeIf { it.isNotBlank() },
                    runtime = o.optInt("runtime", 0).takeIf { it > 0 },
                    region = o.optString("region").takeIf { it.isNotBlank() },
                    slot = o.optString("slot").takeIf { it.isNotBlank() },
                    slotKey = o.optString("slot_key").takeIf { it.isNotBlank() },
                )
            } catch (e: Exception) { null }
        }
    }

    private fun parseVideos(arr: JSONArray?): List<VideoItem> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            try { parseVideo(arr.getJSONObject(i)) } catch (e: Exception) { null }
        }
    }

    private fun parseVideo(o: JSONObject) = VideoItem(
        videoid = o.optString("videoid").takeIf { it.isNotBlank() }
            ?: o.optString("bvid"),
        kind = o.optString("kind", "youtube"),
        title = o.optString("title", "视频"),
        thumb = o.optString("thumb").takeIf { it.isNotBlank() },
        url = o.optString("url").takeIf { it.isNotBlank() },
        embed = o.optString("embed").takeIf { it.isNotBlank() },
        category = o.optString("category").takeIf { it.isNotBlank() },
        type = o.optString("type").takeIf { it.isNotBlank() },
        bvid = o.optString("bvid").takeIf { it.isNotBlank() },
    )
}
