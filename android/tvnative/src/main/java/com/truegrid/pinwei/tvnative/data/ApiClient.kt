package com.truegrid.pinwei.tvnative.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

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

    /** 通用 POST（JSON body），返回 JSONObject；HTTP 非 2xx 时抛 ApiException 带后端 error 文案 */
    private suspend fun postJson(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(BASE + path)
            .header("User-Agent", "PinweiAndroid-TV/2.0")
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val d = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (!resp.isSuccessful) {
                throw ApiException(d.optString("error").ifBlank { "HTTP ${resp.code}" }, resp.code)
            }
            d
        }
    }

    class ApiException(val serverMessage: String, val code: Int) : RuntimeException(serverMessage)

    // ---------- 账户：注册 / 登录 / 会话 / 登出 ----------

    suspend fun login(username: String, password: String, anonId: String? = null): AuthResult =
        withContext(Dispatchers.IO) {
            try {
                val body = JSONObject().put("username", username).put("password", password)
                anonId?.let { body.put("anon_id", it) }
                val d = postJson("/v1/auth/login", body)
                AuthResult(token = d.optString("token").takeIf { it.isNotBlank() }, user = parseUser(d))
            } catch (e: ApiException) {
                AuthResult(error = e.serverMessage)
            } catch (e: Exception) {
                AuthResult(error = e.message ?: "登录失败")
            }
        }

    suspend fun register(
        username: String,
        password: String,
        password2: String,
        email: String = "",
        securityKey: String = "",
        securityAnswer: String = "",
        anonId: String? = null,
    ): AuthResult = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject()
                .put("username", username)
                .put("password", password)
                .put("password2", password2)
            if (email.isNotBlank()) body.put("email", email)
            if (securityKey.isNotBlank() && securityAnswer.isNotBlank()) {
                body.put("security_q", securityKey).put("security_answer", securityAnswer)
            }
            anonId?.let { body.put("anon_id", it) }
            val d = postJson("/v1/auth/register", body)
            AuthResult(token = d.optString("token").takeIf { it.isNotBlank() }, user = parseUser(d))
        } catch (e: ApiException) {
            AuthResult(error = e.serverMessage)
        } catch (e: Exception) {
            AuthResult(error = e.message ?: "注册失败")
        }
    }

    /** 启动验票：token 走 query（后端 g("token")）。失效返回 null。 */
    suspend fun session(token: String): UserProfile? = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/auth/session?token=$token")
            parseUser(d)
        } catch (e: Exception) {
            null
        }
    }

    suspend fun logout(token: String) = withContext(Dispatchers.IO) {
        try {
            postJson("/v1/auth/logout", JSONObject().put("token", token))
        } catch (_: Exception) {
        }
    }

    // ---------- 账户：改密 / 密保找回 ----------

    suspend fun changePassword(token: String, oldPw: String, newPw: String): String? =
        withContext(Dispatchers.IO) {
            try {
                postJson(
                    "/v1/auth/change-password",
                    JSONObject().put("token", token).put("old_password", oldPw).put("new_password", newPw)
                )
                null
            } catch (e: ApiException) {
                e.serverMessage
            } catch (e: Exception) {
                e.message ?: "修改失败"
            }
        }

    // 密保找回（security-question → security-verify → reset-login 三步，依赖邮箱+dev_code）
    // 属阶段 B 后续项，TV 端暂不暴露入口，避免半成品流程；参数核对见 worker_entry.py。

    // ---------- 扫码登录：pair/create + pair/poll ----------

    /** 电视出码：type=login 表示手机扫码后授权登录 */
    suspend fun pairCreate(type: String = "login"): PairCodeInfo = withContext(Dispatchers.IO) {
        val d = postJson("/v1/pair/create", JSONObject().put("type", type))
        PairCodeInfo(
            code = d.optString("code"),
            expiresIn = d.optInt("expires_in", 600),
        )
    }

    /** 电视轮询配对队列：手机授权后返回 login 消息（一次性消费） */
    suspend fun pairPoll(code: String): List<PairMessage> = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/pair/poll?code=$code")
            val arr = d.optJSONArray("msgs") ?: return@withContext emptyList()
            (0 until arr.length()).mapNotNull { i ->
                try {
                    val o = arr.getJSONObject(i)
                    when (o.optString("t")) {
                        "login" -> PairMessage(
                            type = "login",
                            token = o.optString("token").takeIf { it.isNotBlank() },
                            user = o.optJSONObject("user")?.let { parseUser(it) },
                        )
                        "search" -> PairMessage(type = "search", text = o.optString("text"))
                        else -> null
                    }
                } catch (_: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parseUser(d: JSONObject): UserProfile? {
        val uid = d.optString("user_id").takeIf { it.isNotBlank() }
            ?: d.optString("id").takeIf { it.isNotBlank() }
            ?: return null
        return UserProfile(
            userId = uid,
            autoId = d.optString("auto_id").takeIf { it.isNotBlank() }.orEmpty(),
            username = d.optString("username").takeIf { it.isNotBlank() } ?: "观影者",
            email = d.optString("email").takeIf { it.isNotBlank() }.orEmpty(),
            phone = d.optString("phone").takeIf { it.isNotBlank() }.orEmpty(),
            calibrated = d.optInt("calibrated", 0) == 1,
        )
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
     * 详情页补充字段（004）：解析 overview / directors / cast / tags / backdrop / poster_hd。
     * 返回 null 表示接口失败或作品不存在，调用方据此降级（不显示详情补充区、不崩）。
     */
    suspend fun detailParsed(id: Long): WorkDetail? = withContext(Dispatchers.IO) {
        val d = try { getJson("/v1/movies/$id") } catch (e: Exception) { null } ?: return@withContext null
        if (d.has("detail")) return@withContext null // 后端 404 占位
        val tags = mutableListOf<String>()
        d.optJSONObject("tags")?.let { dims ->
            val keys = dims.keys()
            while (keys.hasNext()) {
                val vals = dims.optJSONArray(keys.next()) ?: continue
                for (i in 0 until vals.length()) {
                    vals.optString(i).takeIf { it.isNotBlank() }?.let { tags.add(it) }
                }
            }
        }
        WorkDetail(
            overview = d.optString("overview").takeIf { it.isNotBlank() },
            directors = d.optJSONArray("directors")?.let { ja ->
                (0 until ja.length()).mapNotNull { ja.optString(it).takeIf { s -> s.isNotBlank() } }
            }.orEmpty(),
            cast = d.optJSONArray("cast")?.let { ja ->
                (0 until ja.length()).mapNotNull { ja.optString(it).takeIf { s -> s.isNotBlank() } }
            }.orEmpty(),
            tags = tags.distinct(),
            backdrop = d.optString("backdrop").takeIf { it.isNotBlank() },
            posterHd = d.optString("poster_hd").takeIf { it.isNotBlank() },
        )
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
                            category = when (o.optString("category").lowercase()) {
                                "player" -> com.truegrid.pinwei.tvnative.platform.TargetCategory.PLAYER
                                "local" -> com.truegrid.pinwei.tvnative.platform.TargetCategory.LOCAL
                                else -> com.truegrid.pinwei.tvnative.platform.TargetCategory.LEGAL
                            },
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

    // ---------- APP 版本验证 ----------

    /**
     * 查询最新版本（GET /v1/app/version）。后端未部署/失败时降级到内置兜底表，
     * 保证"检查更新"不空转。currentCode 由调用方传 BuildConfig.VERSION_CODE。
     */
    suspend fun appVersion(currentCode: Int, platform: String = "tv"): AppUpdateInfo =
        withContext(Dispatchers.IO) {
            try {
                val d = getJson("/v1/app/version?platform=$platform&v=$currentCode")
                AppUpdateInfo(
                    platform = d.optString("platform").ifBlank { platform },
                    currentCode = d.optInt("current_code", currentCode),
                    latestCode = d.optInt("latest_code"),
                    latestVersion = d.optString("latest_version"),
                    needUpdate = d.optBoolean("need_update"),
                    force = d.optBoolean("force"),
                    minCode = d.optInt("min_code"),
                    apkUrl = d.optString("apk_url"),
                    downloadUrl = d.optString("download_url"),
                    qrUrl = d.optString("qr_url"),
                    notes = d.optString("notes"),
                    updated = d.optString("updated"),
                    fromServer = true,
                )
            } catch (e: Exception) {
                // 内置兜底：与 version.json 的 tv 条目一致。后端 Worker 尚未部署 /v1/app/version 时启用。
                val fb = FALLBACK_UPDATE[platform] ?: FALLBACK_UPDATE["tv"]!!
                val need = currentCode < fb.first
                AppUpdateInfo(
                    platform = platform,
                    currentCode = currentCode,
                    latestCode = fb.first,
                    latestVersion = fb.second,
                    needUpdate = need,
                    force = false,
                    minCode = 8,
                    apkUrl = "https://truegrid.cc.cd/apk/pinwei-tvnative-v2.6.0.apk",
                    downloadUrl = "https://truegrid.cc.cd/",
                    notes = "新增检查更新、强制升级、自动更新开关；扫码登录与账户分级菜单。",
                    fromServer = false,
                )
            }
        }

    /** 后端未部署时的兜底版本表：platform -> (latestCode, latestVersion) */
    private val FALLBACK_UPDATE = mapOf(
        "tv" to (11 to "2.6.0"),
        "phone" to (13 to "1.0.11"),
        "tvx5" to (13 to "1.0.11"),
    )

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
