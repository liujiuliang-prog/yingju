package com.truegrid.pinwei.tvnative.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

    /** 网页同源地址：后端 /v1/filter/query 等接口对无 Origin/Referer 的请求返回 403（R47） */
    private const val WEB_ORIGIN = "https://truegrid.cc.cd"

    /**
     * 显式浏览器型 UA（#10 8065290922 / liu 建议）：
     * Cloudflare bot fight mode 对 Python-urllib 等已知爬虫 UA 返回 403，
     * 统一显式设置浏览器型 UA，防止规则收紧后误伤 okhttp / 自定义 UA。
     */
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    /** 运行期基址（单测可指向本地回环服务，正式运行恒为 BASE） */
    @Volatile
    internal var baseUrl: String = BASE

    /** 当前界面语言（FB-054/058）：由 ViewModel 按用户选择/系统语言设置，驱动后端 lang 参数 */
    @Volatile var uiLang: String = "zh"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", UA).build())
        }
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    /** R77：后端 Cloudflare Worker CPU 限额下会间歇返回 503；5xx 自动重试一次，仍失败则如实抛错 */
    /**
     * H9：瞬时故障自动重试一次。5xx 全量重试；IOException（含 Connection closed by peer、socket 断连）
     * 仅对只读查询重试，避免写接口重复提交。
     */
    private suspend fun <T> retryOnceOnTransient(retryOnIo: Boolean = true, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: RetryableServerException) {
                delay(250)
                block()
            } catch (e: java.io.IOException) {
                if (!retryOnIo) throw e
                delay(250)
                block()
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                delay(250)
                block()
            }
        }

    /** 2.62-9：5xx 瞬时故障异常类型开放给同模块单测 */
    internal class RetryableServerException(val code: Int, msg: String) : RuntimeException(msg)

    /** 通用 GET，返回 JSONObject，失败抛异常由上层捕获 */
    private suspend fun getJson(path: String, retryTransient: Boolean = true): JSONObject {
        val fetch: suspend () -> JSONObject = {
            withContext(Dispatchers.IO) {
                val req = Request.Builder()
                    .url(baseUrl + path)
                    .header("Origin", WEB_ORIGIN)
                    .header("Referer", "$WEB_ORIGIN/")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        if (resp.code in 500..599) throw RetryableServerException(resp.code, "HTTP ${resp.code} for $path")
                        throw RuntimeException("HTTP ${resp.code} for $path")
                    }
                    val body = resp.body?.string().orEmpty()
                    JSONObject(body)
                }
            }
        }
        // 2.62-19：搜索由 doSearch 统一做 2 次指数退避重试，此处关闭内置重试避免 3×2 放大请求
        return if (retryTransient) retryOnceOnTransient(block = fetch) else fetch()
    }

    /** 通用 GET（完整 URL），用于下载页同源 version.json（与 APK 发布同源） */
    private suspend fun getJsonAbsolute(url: String): JSONObject = retryOnceOnTransient {
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(url)
                .header("Origin", WEB_ORIGIN)
                .header("Referer", "$WEB_ORIGIN/")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code in 500..599) throw RetryableServerException(resp.code, "HTTP ${resp.code} for $url")
                    throw RuntimeException("HTTP ${resp.code} for $url")
                }
                JSONObject(resp.body?.string().orEmpty())
            }
        }
    }

    /** 通用 POST（JSON body），返回 JSONObject；HTTP 非 2xx 时抛 ApiException 带后端 error 文案 */
    private suspend fun postJson(path: String, body: JSONObject, retryOnIo: Boolean = false): JSONObject =
        retryOnceOnTransient(retryOnIo = retryOnIo) {
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(baseUrl + path)
                .header("Origin", WEB_ORIGIN)
                .header("Referer", "$WEB_ORIGIN/")
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val d = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
                if (!resp.isSuccessful) {
                    if (resp.code in 500..599) throw RetryableServerException(resp.code, "HTTP ${resp.code} for $path")
                    throw ApiException(d.optString("error").ifBlank { "HTTP ${resp.code}" }, resp.code)
                }
                d
            }
        }
    }

    class ApiException(val serverMessage: String, val code: Int) : RuntimeException(serverMessage)

    /**
     * 2.62-9：通用（非登录）错误 → 大白话中文。5xx / 超时不再误显示「登录遇到问题」，
     * 猜片等非登录场景一律中性可重试文案；绝不裸露英文堆栈。
     */
    fun friendlyError(e: Throwable): String = when (e) {
        is ApiException -> e.serverMessage          // 后端明确返回的中文 error，原样透传
        is RetryableServerException -> "服务器忙，请按重试"
        is java.net.SocketTimeoutException -> "加载超时，请按重试"
        is kotlinx.coroutines.TimeoutCancellationException -> "加载超时，请按重试"
        is java.net.UnknownHostException -> "连不上服务器，请检查家里的网络或 DNS 后再试"
        is java.io.IOException -> "网络连接中断，请按重试"
        else -> "出了点问题，请稍后再试"
    }

    /** 030 / 2.62-9：登录页专属文案，仅登录/配对流程使用，避免污染猜片等列表页 */
    fun friendlyLoginError(e: Throwable): String = when (e) {
        is ApiException -> e.serverMessage
        is RetryableServerException -> "服务器忙，请稍后再试（可再按一次登录）"
        is java.net.SocketTimeoutException -> "连不上服务器，网络超时了，请检查网络后再按登录重试"
        is kotlinx.coroutines.TimeoutCancellationException -> "连不上服务器，网络超时了，请检查网络后再按登录重试"
        is java.net.UnknownHostException -> "连不上服务器，请检查家里的网络或 DNS 后再试"
        is java.io.IOException -> "网络连接中断，请检查网络后再按登录重试"
        else -> "登录遇到问题，请稍后再试（可再按一次登录）"
    }

    /** H9 / 2.62-19：浏览/筛选/搜索的底层错误 → 中文大白话，绝不把英文堆栈或 URL/参数裸露到 TV */
    fun friendlyBrowseError(e: Throwable): String = when (e) {
        is ApiException -> e.serverMessage
        is RetryableServerException -> "服务器忙，请按重试"
        is java.net.SocketTimeoutException -> "连接超时，请检查网络后重试"
        is java.net.UnknownHostException -> "连不上服务器，请检查家里的网络或 DNS 后再试"
        is java.io.IOException -> "网络连接中断，请稍后按重试"
        is kotlinx.coroutines.TimeoutCancellationException -> "加载超时，请稍后按重试"
        else -> "加载失败，请稍后按重试"
    }

    // ---------- 账户：注册 / 登录 / 会话 / 登出 ----------

    suspend fun login(username: String, password: String, anonId: String? = null): AuthResult =
        withContext(Dispatchers.IO) {
            try {
                val body = JSONObject().put("username", username).put("password", password)
                anonId?.let { body.put("anon_id", it) }
                val d = postJson("/v1/auth/login", body)
                AuthResult(token = d.optString("token").takeIf { it.isNotBlank() }, user = parseUser(d))
            } catch (e: ApiException) {
                AuthResult(error = friendlyLoginError(e))
            } catch (e: Exception) {
                AuthResult(error = friendlyLoginError(e))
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
                AuthResult(error = friendlyLoginError(e))
            } catch (e: Exception) {
                AuthResult(error = friendlyLoginError(e))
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

    /** BUG-006：影人「喜欢就点心」——写 user_taste_profile 的 actors/directors */
    /** T11：反馈和投诉提交（与手机端同源 POST /v1/feedback/submit，自动附带 user_id） */
    suspend fun submitFeedback(
        content: String,
        userId: String,
        contact: String = "",
        page: String = "tv",
    ): String? =
        withContext(Dispatchers.IO) {
            try {
                // 后端 user_feedback 表暂无独立 contact 列，联系方式并入正文末尾随内容落库（不改表结构）
                val fullContent = if (contact.isNotBlank()) "$content\n联系方式：$contact" else content
                val body = JSONObject()
                    .put("content", fullContent)
                    .put("user_id", userId)
                    .put("anon_id", "")
                    .put("page", page)
                postJson("/v1/feedback/submit", body)
                null
            } catch (e: Exception) {
                e.message ?: "提交失败，请稍后重试"
            }
        }

    suspend fun likePerson(token: String, name: String, role: String, like: Boolean): String? =
        withContext(Dispatchers.IO) {
            try {
                postJson(
                    "/v1/taste/like-person",
                    JSONObject()
                        .put("token", token)
                        .put("name", name)
                        .put("role", role)
                        .put("action", if (like) "like" else "unlike")
                )
                null
            } catch (e: ApiException) {
                e.serverMessage
            } catch (e: Exception) {
                e.message ?: "操作失败"
            }
        }

    // 密保找回（security-question → security-verify → reset-login 三步，依赖邮箱+dev_code）
    // 属阶段 B 后续项，TV 端暂不暴露入口，避免半成品流程；参数核对见 worker_entry.py。

    // ---------- 扫码登录：pair/create + pair/poll ----------

    /** 电视出码：type=login 扫码登录码；type=input 远程录入码（带 owner_id=TV 当前账号 user_id）。 */
    suspend fun pairCreate(type: String = "login", ownerId: String = ""): PairCodeInfo = withContext(Dispatchers.IO) {
        val body = JSONObject().put("type", type)
        if (ownerId.isNotBlank()) body.put("owner_id", ownerId)
        val d = postJson("/v1/pair/create", body)
        PairCodeInfo(
            code = d.optString("code"),
            expiresIn = d.optInt("expires_in", 600),
        )
    }

    /** 电视轮询配对队列：手机授权后返回 login 消息（一次性消费） */
    suspend fun pairPoll(code: String): List<PairMessage> = withContext(Dispatchers.IO) {
        try {
            parsePairMsgs(getJson("/v1/pair/poll?code=$code"))
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * 解析 /v1/pair/poll 返回体（R34 单独抽出便于确定性单测）：
     * 线上实测结构 {"text":"","msgs":[{"t":"login","token":"...","user":{...}}],"expired":false,...}。
     * 兼容旧字段 text（无 msgs 时按 search 处理）。
     */
    internal fun parsePairMsgs(d: JSONObject): List<PairMessage> {
        val out = ArrayList<PairMessage>()
        val arr = d.optJSONArray("msgs")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                try {
                    val o = arr.getJSONObject(i)
                    when (o.optString("t")) {
                        "login" -> out.add(
                            PairMessage(
                                type = "login",
                                token = o.optString("token").takeIf { it.isNotBlank() },
                                user = o.optJSONObject("user")?.let { parseUser(it) },
                            )
                        )
                        "search" -> out.add(PairMessage(type = "search", text = o.optString("text")))
                    }
                } catch (_: Exception) {
                    // 单条坏数据隔离，不影响整批
                }
            }
        }
        if (out.isEmpty()) {
            val legacy = d.optString("text")
            if (legacy.isNotBlank()) out.add(PairMessage(type = "search", text = legacy))
        }
        return out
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
    suspend fun curated(lang: String = uiLang): List<WorkItem> = withContext(Dispatchers.IO) {
        val path = "/v1/recommend/curated?user_id=guest&lang=$lang" +
            "&batch_seed=0&region=all&langTags=all"
        val d = getJson(path)
        parseItems(d.optJSONArray("items"))
    }

    data class CuratedResult(
        val items: List<WorkItem> = emptyList(),
        val bucketCounts: Map<String, Int> = emptyMap(),
    )

    /**
     * R24/R22 双端同源推荐：与手机版 index.html 的 curatedQuery/fetchCurated 完全同口径。
     * - movie / tv：GET /v1/recommend/curated 或 /v1/recommend/tv/curated，
     *   user_id / lang / batch_seed / region / langTags / exclude 参数一一对应；
     * - variety / anime：后端无 curated 榜，双端统一 POST /v1/filter/query
     *   {channel, sort:"hot", offset:batch*24, limit:60} + 同口径 exclude 过滤取前 24。
     * 不写生产 KV，仅只读现有接口。
     */
    suspend fun curatedRecommend(
        kind: String,
        batch: Int = 0,
        userId: String = "guest",
        lang: String = uiLang,
        exclude: List<Int> = emptyList(),
        /** 2.54-5：按 preferred_directions 下推的硬约束（空/游客传 all） */
        region: String = "all",
        langTags: String = "all",
    ): CuratedResult = withContext(Dispatchers.IO) {
        // R47：不再吞异常——网络 / 403 / 5xx 必须上抛给 loadHome 走「加载失败 + 重试」错误态，
        // 只有后端明确返回空 items 才算「暂无推荐内容」，杜绝把请求失败伪装成空态。
        val u = if (userId.isBlank()) "guest" else userId
        val ex = exclude.map { kotlin.math.abs(it) }.distinct().joinToString(",")
        if (kind == "movie" || kind == "tv") {
            val regParam = region.takeIf { it.isNotBlank() } ?: "all"
            val langParam = langTags.takeIf { it.isNotBlank() } ?: "all"
            val path = (if (kind == "tv") "/v1/recommend/tv/curated" else "/v1/recommend/curated") +
                "?user_id=${enc(u)}&lang=${enc(lang)}&batch_seed=$batch&region=${enc(regParam)}&langTags=${enc(langParam)}" +
                (if (ex.isNotBlank()) "&exclude=${enc(ex)}" else "")
            val d = getJson(path)
            val counts = mutableMapOf<String, Int>()
            d.optJSONObject("meta")?.optJSONObject("bucket_counts")?.let { c ->
                c.keys().forEach { counts[it] = c.optInt(it) }
            }
            CuratedResult(parseItems(d.optJSONArray("items")), counts)
        } else {
            val channel = if (kind == "anime") "anime" else "variety"
            // 2.62-16：variety/anime 与 movie/tv 同口径下推硬约束（后端 filter/query 认 regions/langTags 数组）
            val regs = region.split(",").map { it.trim() }.filter { it.isNotBlank() && it != "all" }
            val langs = langTags.split(",").map { it.trim() }.filter { it.isNotBlank() && it != "all" }
            val body = JSONObject().apply {
                put("lang", lang)
                put("channel", channel)
                put("sort", "hot")
                put("offset", batch * 24)
                put("limit", 60)
                if (regs.isNotEmpty()) put("regions", JSONArray(regs))
                if (langs.isNotEmpty()) put("langTags", JSONArray(langs))
            }
            val d = postJson("/v1/filter/query", body, retryOnIo = true)
            val exSet = exclude.map { kotlin.math.abs(it.toLong()) }.toSet()
            val items = parseItems(d.optJSONArray("items"))
                .filter { w ->
                    val n = w.itemKey.toLongOrNull()
                    n == null || kotlin.math.abs(n) !in exSet
                }
                .take(24)
            CuratedResult(items)
        }
    }

    /**
     * 首页个性化推荐流（设计书 §11.1）：/v1/recommend，游标换批。
     * cursor 为空取第一批；换批传上批 next_cursor。登录用户传 user_id，游客 guest。
     */
    suspend fun recommend(
        cursor: String = "",
        userId: String = "guest",
        lang: String = uiLang,
        limit: Int = 24,
    ): RecommendResult = withContext(Dispatchers.IO) {
        try {
            val u = if (userId.isBlank()) "guest" else userId
            val path = "/v1/recommend?lang=$lang&limit=$limit&user_id=${enc(u)}" +
                (if (cursor.isNotBlank()) "&cursor=${enc(cursor)}" else "")
            val d = getJson(path)
            RecommendResult(
                items = parseItems(d.optJSONArray("items")),
                nextCursor = d.optString("next_cursor", ""),
                hasMore = d.optBoolean("has_more", false),
            )
        } catch (e: Exception) {
            RecommendResult()
        }
    }

    /** 首页多行数据（按 slot 分区） */
    suspend fun homeGrid(lang: String = uiLang): List<WorkItem> = withContext(Dispatchers.IO) {
        val d = getJson("/v1/home/grid?lang=$lang")
        parseItems(d.optJSONArray("items"))
    }

    // ---------- 阶段 C：搜索 / 发现 / 榜单 / 库（设计书 §2.1 五项）----------

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    /** UiLang.code → 后端 lang 参数（zh / zh-Hant / en / ja / ko） */
    private fun apiLang(lang: String): String = when (lang) {
        "hant", "zh-Hant" -> "zh-Hant"
        "en", "ja", "ko" -> lang
        else -> "zh"
    }

    /**
     * 全站搜索（/v1/search?scope=all）：后端按 exact/title/people/related 分组。
     * scope=movie|series|variety|anime 时走单类型搜索，映射进 exact/title/related。
     */
    suspend fun search(
        q: String,
        scope: String = "all",
        lang: String = uiLang,
        retryTransient: Boolean = true,
    ): SearchResult =
        withContext(Dispatchers.IO) {
            // R52：异常上抛，不吞成空结果，由状态层区分「请求失败」与「真的没有结果」
            val d = getJson("/v1/search?q=${enc(q)}&scope=$scope&limit=40&lang=$lang", retryTransient = retryTransient)
            val counts = mutableMapOf<String, Int>()
            d.optJSONObject("counts")?.let { c ->
                c.keys().forEach { counts[it] = c.optInt(it) }
            }
            // 2.62-38：/v1/search 的 people 分组可能混有作品卡，必须严格按人物特征解析，
            // 未命中人物特征的条目改为「相关作品」，绝不把作品卡冒充 PersonHit 进「相关人物」。
            val peopleArr = d.optJSONArray("people") ?: d.optJSONArray("persons")
            val persons = parsePersons(peopleArr, strictPerson = true)
            val workCardsInPeople = JSONArray()
            peopleArr?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (isPersonCard(o)) continue
                    workCardsInPeople.put(o)
                }
            }
            SearchResult(
                query = d.optString("query", q),
                exact = parseItems(d.optJSONArray("exact")),
                title = parseItems(d.optJSONArray("title")),
                related = parseItems(d.optJSONArray("related")) + parseItems(workCardsInPeople),
                people = persons,
                counts = counts,
                hasMore = d.optBoolean("has_more", false),
            )
        }

    /** 人物搜索（/v1/person/search）；2.62-38 补 persons 键 */
    suspend fun searchPeople(q: String, lang: String = uiLang): List<PersonHit> =
        withContext(Dispatchers.IO) {
            val d = getJson("/v1/person/search?q=${enc(q)}&limit=20&lang=$lang")
            val arr = d.optJSONArray("results") ?: d.optJSONArray("items")
                ?: d.optJSONArray("persons") ?: d.optJSONArray("people")
            parsePersons(arr)
        }

    /**
     * 2.62-8：为「喜欢的明星/导演」按真实姓名精确匹配解析头像与 person id。
     * 仅消费 /v1/person/search 真实结果；模糊命中、失败、超时一律不写入，绝不编造头像。
     * 单人失败隔离，不阻塞列表渲染。
     */
    suspend fun resolveLikedPersonMetas(
        names: List<String>,
        lang: String = uiLang,
    ): Map<String, MainViewModel.LikedPersonMeta> = withContext(Dispatchers.IO) {
        if (names.isEmpty()) return@withContext emptyMap()
        val out = mutableMapOf<String, MainViewModel.LikedPersonMeta>()
        names.take(20).forEach { name ->
            val key = name.trim()
            if (key.isBlank()) return@forEach
            try {
                val d = getJson("/v1/person/search?q=${enc(key)}&limit=8&lang=$lang")
                val arr = d.optJSONArray("results") ?: d.optJSONArray("items") ?: d.optJSONArray("people")
                val hit = parsePersons(arr).firstOrNull { it.name.trim().equals(key, ignoreCase = true) }
                if (hit != null && (!hit.image.isNullOrBlank() || hit.id.isNotBlank())) {
                    out[key] = MainViewModel.LikedPersonMeta(
                        photo = hit.image?.takeIf { it.isNotBlank() },
                        pid = hit.id.takeIf { it.isNotBlank() },
                    )
                }
            } catch (_: Exception) {
                // 单人解析失败静默降级为名字/首字占位
            }
        }
        out
    }

    /** 2.62-38：严格区分人物本体与作品卡，防止 /v1/search people 分组把作品卡冒充 PersonHit */
    internal fun isPersonCard(o: JSONObject): Boolean {
        val name = o.optString("name")
        if (name.isBlank()) return false
        val hasPersonId = o.has("tmdb_id") || o.has("person_id") ||
            o.optString("type").equals("person", ignoreCase = true)
        val hasPersonProfile = o.has("profile") || o.has("profile_path") ||
            o.has("known_for") || o.has("image")
        return hasPersonId || hasPersonProfile
    }

    /** R52：兼收线上 /v1/person/search 结构（tmdb_id / profile / known_for[]） */
    internal fun parsePersons(arr: JSONArray?, strictPerson: Boolean = false): List<PersonHit> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            try {
                val o = arr.getJSONObject(i)
                if (strictPerson && !isPersonCard(o)) return@mapNotNull null
                val rawId = o.opt("id") ?: o.opt("tmdb_id") ?: o.opt("person_id")
                val id = (rawId as? Number)?.toString()
                    ?: o.optString("id").ifBlank { o.optString("tmdb_id") }.ifBlank { o.optString("person_id") }
                val name = if (strictPerson) o.optString("name")
                           else o.optString("name").ifBlank { o.optString("title") }
                if (id.isBlank() || name.isBlank()) return@mapNotNull null
                val rawKnownFor = o.opt("known_for")
                val knownFor = when (rawKnownFor) {
                    is JSONArray -> (0 until rawKnownFor.length()).mapNotNull { j ->
                        when (val v = rawKnownFor.opt(j)) {
                            is String -> v.takeIf { it.isNotBlank() }
                            is JSONObject -> v.optString("title").ifBlank { v.optString("name") }.takeIf { it.isNotBlank() }
                            else -> null
                        }
                    }.joinToString("、")
                    else -> o.optString("known_for").ifBlank { o.optString("department") }
                }
                PersonHit(
                    id = id,
                    name = name,
                    image = o.optString("image").ifBlank { o.optString("profile") }
                        .ifBlank { o.optString("profile_path") }.takeIf { it.isNotBlank() },
                    knownFor = knownFor.takeIf { it.isNotBlank() },
                )
            } catch (e: Exception) { null }
        }
    }

    /** 发现筛选（/v1/filter/query POST）：body 为筛选条件 JSON，返回 items+total */
    suspend fun filterQuery(filters: JSONObject, lang: String = uiLang): FilterResult =
        withContext(Dispatchers.IO) {
            // R47：403 / 网络失败必须上抛（上层 doFilter / loadTrend 已各自捕获并显示错误态），
            // 不能静默返回空列表让「筛选失败」显示成「没有找到符合条件的作品」。
            val body = JSONObject().apply {
                put("lang", lang)
                put("limit", 60)
                put("offset", 0)
                // 合并调用方传入的筛选维度
                filters.keys().forEach { put(it, filters.opt(it)) }
            }
            val d = postJson("/v1/filter/query", body, retryOnIo = true)
            FilterResult(
                items = parseItems(d.optJSONArray("items")),
                total = d.optInt("total", 0),
            )
        }

    /** 榜单元数据（/v1/charts）：{charts: {key: {title,count}}} */
    suspend fun charts(): Map<String, ChartEntry> = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/charts")
            val out = mutableMapOf<String, ChartEntry>()
            d.optJSONObject("charts")?.let { c ->
                c.keys().forEach { k ->
                    val v = c.optJSONObject(k) ?: return@forEach
                    out[k] = ChartEntry(k, v.optString("title", k), v.optInt("count", 0))
                }
            }
            out
        } catch (e: Exception) { emptyMap() }
    }

    /**
     * 热播分组（/v1/hot）。
     * 2026-12-22 实测：后端 groups 现返回"分组计数"（{series_hot:54…}），不再是作品数组，
     * 故此处无法直接渲染热播行。保留本方法兼容旧格式（数组）与计数格式；
     * 计数格式时返回空，由 ViewModel 用「内置榜单 + channel 筛选」兜底组成热播行。
     */
    suspend fun hotGroups(): List<HotGroup> = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/hot")
            // R23：热播分组名按当前界面语言渲染
            val lang = com.truegrid.pinwei.tvnative.ui.UiLang.fromApi(uiLang)
            fun tr(k: String) = com.truegrid.pinwei.tvnative.ui.I18n.t(lang, k)
            val titles = mapOf(
                "movie_hot" to tr("tr_hot_movie"), "series_hot" to tr("tr_hot_tv"), "variety_hot" to tr("tr_hot_variety"),
                "movie_rank" to tr("ch_movie_rank"), "series_rank" to tr("ch_series_rank"), "variety_rank" to tr("ch_variety_rank"),
                "anime_hot" to tr("tr_hot_anime"), "filmarks_hot" to tr("ch_filmarks_hot"),
            )
            val out = mutableListOf<HotGroup>()
            d.optJSONObject("groups")?.let { g ->
                g.keys().forEach { k ->
                    // 旧格式：值是作品数组 → 直接渲染
                    val arr = g.optJSONArray(k)
                    if (arr != null) {
                        val items = parseItems(arr)
                        if (items.isNotEmpty()) out.add(HotGroup(k, titles[k] ?: k, items))
                    }
                    // 新格式：值是计数(int) → 忽略，交给内置榜单兜底（见 MainViewModel）
                }
            }
            out
        } catch (e: Exception) { emptyList() }
    }

    /**
     * 按内置榜单下拉作品。
     * R93：「实时热门电影 / 实时热门剧集 / 实时热门综艺」改走 /v1/hot?group=*_hot
     * （trending/week + 近三年年份闸，与趋势页热播同源同序），不再走静态 popularity 榜与 sort=hot；
     * 「高分 *_ 榜」保持 filter/query 的 score 口径不变。
     */
    suspend fun chartWorks(chart: BuiltinChart): FilterResult = when (chart.key) {
        "hot_movie" -> hotBoard("movie_hot")
        "hot_series" -> hotBoard("series_hot")
        "hot_variety" -> hotBoard("variety_hot")
        else -> filterQuery(chart.query)
    }

    /**
     * 趋势·热播真实接口（/v1/hot?group=&region=&langTags=&minScore=&yearFrom=&sort=）。
     * 与网页版 loadBoard 的 hot 分支完全同口径：group=movie_hot/series_hot/variety_hot，
     * region 为展开后的桶码串（all 或 cn,hk,tw…），sort=hot/rating/year。
     */
    suspend fun hotBoard(
        group: String,
        region: String = "all",
        langTags: String = "all",
        yearFrom: String = "0",
        minScore: String = "0",
        sort: String = "hot",
    ): FilterResult = withContext(Dispatchers.IO) {
        // G1：不吞异常——瞬时 503 / 超时必须上抛给 loadTrend 走「加载失败 + 重试」，
        // 否则空 FilterResult 会被误判成「暂无内容」，反复切换后卡死在空态。
        val q = "group=$group&region=$region&langTags=$langTags&minScore=$minScore&yearFrom=$yearFrom&sort=$sort"
        val d = getJson("/v1/hot?$q")
        FilterResult(items = parseItems(d.optJSONArray("items")), total = d.optInt("total", 0))
    }

    // ---------- B4 热搜（GET /v1/hot/search，契约见 #10 8055315263） ----------

    /** 用户语言 → 热搜 lang（zh / zh-Hant / zh-HK / ja / ko / en，未知回落 zh） */
    internal fun normalizeHotSearchLang(raw: String?): String = when (raw?.lowercase()) {
        "zh-hant", "hant" -> "zh-Hant"
        "zh-hk", "hk" -> "zh-HK"
        "ja" -> "ja"
        "ko" -> "ko"
        "en" -> "en"
        else -> "zh"
    }

    /** 用户所在区域 → 11 区域桶（或前端 key）；非法值回落 cn */
    internal fun normalizeHotSearchRegion(raw: String?): String {
        val allowed = setOf("cn", "hk", "tw", "jp", "kr", "us", "eu", "latam", "sea", "in", "other", "huayu")
        return raw?.lowercase()?.takeIf { it in allowed } ?: "cn"
    }

    /** 以系统地区推导用户所在区域桶，供热搜 region 参数使用（TV 端暂无独立区域设置） */
    internal fun hotSearchRegionFromLocale(): String = when (java.util.Locale.getDefault().country.uppercase()) {
        "CN" -> "cn"
        "HK" -> "hk"
        "TW" -> "tw"
        "JP" -> "jp"
        "KR" -> "kr"
        "US", "CA" -> "us"
        "IN" -> "in"
        "BR", "MX", "AR", "CL", "CO", "PE" -> "latam"
        "SG", "MY", "TH", "VN", "PH", "ID" -> "sea"
        "GB", "FR", "DE", "IT", "ES", "NL", "SE", "NO", "DK", "FI", "PL", "CH", "AT", "BE", "IE", "PT", "RU" -> "eu"
        else -> "other"
    }

    /** 解析 /v1/hot/search 响应；ready:false / groups 缺失时返回 ready=false 空组，绝不抛异常 */
    internal fun parseHotSearch(d: JSONObject): HotSearchData {
        val groups = mutableMapOf<String, List<HotSearchItem>>()
        d.optJSONObject("groups")?.let { g ->
            g.keys().forEach { key ->
                val arr = g.optJSONObject(key)?.optJSONArray("items") ?: return@forEach
                val items = (0 until arr.length()).mapNotNull { i ->
                    try {
                        val o = arr.getJSONObject(i)
                        val title = o.optString("title").ifBlank { o.optString("keyword") }
                        val keyword = o.optString("keyword").ifBlank { title }
                        if (title.isBlank() && keyword.isBlank()) return@mapNotNull null
                        val wt = o.optString("work_type").ifBlank { null }
                        HotSearchItem(
                            keyword = keyword,
                            title = title,
                            titleOrig = o.optString("title_orig").ifBlank { o.optString("original_title") }.ifBlank { null },
                            workType = wt,
                            tmdbId = o.optLong("tmdb_id", 0),
                            id = o.optLong("id", 0),
                            rank = o.optInt("rank", 0),
                            score = o.optDouble("score", Double.NaN).takeIf { !it.isNaN() && it > 0 },
                            source = o.optString("source").ifBlank { null },
                            poster = o.optString("poster").takeIf { it.isNotBlank() },
                            isAnime = key == "anime" || wt == "anime",
                        )
                    } catch (e: Exception) { null }
                }
                if (items.isNotEmpty()) groups[key] = items
            }
        }
        return HotSearchData(
            ready = d.optBoolean("ready", false),
            enabled = d.optBoolean("enabled", false),
            date = d.optString("date"),
            lang = d.optString("lang", "zh"),
            region = d.optString("region"),
            regionLabel = d.optString("region_label"),
            staleDays = d.optInt("stale_days", 0),
            groups = groups,
        )
    }

    /**
     * 后台四组 → 前台四组（PM 12:02 最终拍板 / #10 8055384320 / 8056475733）：
     * movie / series / variety / anime 各自独立成组，各最多前十，按 rank 排序并按 (work_type, tmdb_id) / keyword 去重；
     * 某组无数据 → 该组不返回、前台整组不渲染；ready=false 时返回空。
     */
    internal fun hotSearchSections(data: HotSearchData): List<HotSearchSection> {
        if (!data.ready) return emptyList()
        val seen = mutableSetOf<String>()
        fun dedup(items: List<HotSearchItem>) = items.filter { item ->
            val key = if (item.tmdbId > 0) "t:${item.tmdbId}:${item.workType}" else "k:${item.keyword}"
            seen.add(key)
        }
        val out = mutableListOf<HotSearchSection>()
        val defs = listOf(
            "movie" to "hot_search_movie",
            "series" to "hot_search_series",
            "variety" to "hot_search_variety",
            "anime" to "hot_search_anime",
        )
        for ((group, labelKey) in defs) {
            val items = dedup(data.groups[group].orEmpty().sortedBy { it.rank }.take(10))
            if (items.isNotEmpty()) out.add(HotSearchSection(labelKey, items))
        }
        return out
    }

    /** B4 新接口：GET /v1/hot/search?lang=&region=&limit=10；limit 上限 10；503 由 getJson 自动重试一次 */
    suspend fun hotSearch(
        lang: String = uiLang,
        region: String = hotSearchRegionFromLocale(),
        limit: Int = 10,
    ): HotSearchData = withContext(Dispatchers.IO) {
        val l = normalizeHotSearchLang(lang)
        val r = normalizeHotSearchRegion(region)
        val lim = limit.coerceIn(1, 10)
        parseHotSearch(getJson("/v1/hot/search?lang=${enc(l)}&region=${enc(r)}&limit=$lim"))
    }

    /** 剧集/综艺题材选项（/v1/works/options?channel=，返回 genre id + 名称） */
    suspend fun worksOptions(channel: String): List<FilterSpec.GenreOption> = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/works/options?channel=$channel")
            val ja = d.optJSONArray("genres") ?: return@withContext emptyList()
            (0 until ja.length()).mapNotNull { i ->
                val o = ja.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name")
                val id = o.opt("id") ?: return@mapNotNull null
                if (name.isBlank()) null else FilterSpec.GenreOption(if (id is Number) id.toInt() else id.toString(), name)
            }
        } catch (e: Exception) { emptyList() }
    }

    /**
     * 趋势·榜单真实接口（/v1/charts?key=&sort=）。
     * 返回 {key,title,count,note,sort,items}；sort=default/rating/hot/year。
     */
    suspend fun chartDetail(key: String, sort: String = "default"): FilterResult = withContext(Dispatchers.IO) {
        // R93：「实时热门 movie/tv/variety」统改走 /v1/hot（trending/week + 近三年年份闸），
        // 与趋势页「热播电影/电视剧/综艺」同源同序；其余口碑/高分榜保持 /v1/charts 不变。
        val hotGroup = when (key) {
            "hot_movie" -> "movie_hot"
            "hot_tv" -> "series_hot"
            "hot_variety" -> "variety_hot"
            else -> null
        }
        if (hotGroup != null) {
            val hotSort = when (sort) {
                "rating", "year" -> sort
                else -> "hot"
            }
            return@withContext hotBoard(hotGroup, sort = hotSort)
        }
        // G1：同 hotBoard，不把请求失败伪装成「暂无内容」
        val d = getJson("/v1/charts?key=$key&sort=$sort")
        FilterResult(items = parseItems(d.optJSONArray("items")), total = d.optInt("count", 0))
    }

    /** 用户标记（/v1/marks?user_id=...）：库页全部/已看/喜欢/不喜欢 */
    /**
     * 账号标记全集（/v1/user/marks/full）：一次拿到作品 card + 三态标记 + 已观看。
     * 后端返回 {items:[{movie_id,state,watched,scene,card}]}，card 即作品 brief。
     * 用 token 鉴权（比 user_id 更可靠）；失败降级为空，UI 显示空态不崩。
     */
    suspend fun marksFull(token: String, userId: String): List<MarkedWork> = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/user/marks/full?user_id=${enc(userId)}&token=${enc(token)}")
            parseMarksFull(d)
        } catch (e: Exception) { emptyList() }
    }

    /**
     * R27：写作品标记（POST /v1/user/marks/full，后端 set_mark_full 零改动）。
     * 两维度独立提交——rating 与 watched 只传需要改的那一个，避免误清另一个维度：
     * - rating（liu 8223879346 四态）：`favorite`→favorite / `like`→want_watch /
     *   `so-so`→neutral / `dislike`→not_watch；clearRating=true 时传空串取消评价；
     * - watched：true/false 独立写 user_watched；
     * - 二者都为 null 时不提交（直接返回 null）。
     * 成功返回后端回传的完整标记列表（供 UI 即时回显与跨端刷新），失败返回 null。
     */
    suspend fun setMarkFull(
        token: String,
        userId: String?,
        movieId: Long,
        rating: String? = null,
        clearRating: Boolean = false,
        watched: Boolean? = null,
    ): List<MarkedWork>? = withContext(Dispatchers.IO) {
        if (rating == null && !clearRating && watched == null) return@withContext null
        try {
            val body = JSONObject().apply {
                put("token", token)
                if (!userId.isNullOrBlank()) put("user_id", userId)
                put("movie_id", movieId)
                put("scene", "detail")
                if (clearRating) put("rating", "") else if (rating != null) put("rating", rating)
                if (watched != null) put("watched", watched)
            }
            val d = postJson("/v1/user/marks/full", body)
            parseMarksFull(d)
        } catch (e: Exception) { null }
    }

    /** 解析 /v1/user/marks/full 返回 {items:[{movie_id,state,watched,scene,card}]} */
    private fun parseMarksFull(d: JSONObject): List<MarkedWork> {
        val arr = d.optJSONArray("items") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            try {
                val o = arr.getJSONObject(i)
                val card = o.optJSONObject("card")
                val work = if (card != null) {
                    // card 是 brief，id 用 movie_id 兜底（剧集 card 可能缺 id）
                    parseOne(card).copy(id = card.optLong("id", o.optLong("movie_id", 0)))
                } else {
                    // R86：禁止「作品 #-<id>」编号占位；优先真实标题，取不到显示「未知作品」，
                    // work_type 严格按后端字段分流（不把未知条目硬塞进电视剧组），缺项由 loadLibrary 回查补齐。
                    val mid = o.optLong("movie_id", 0)
                    val realTitle = o.optString("title").takeIf { it.isNotBlank() }
                        ?: o.optString("name").takeIf { it.isNotBlank() }
                        ?: o.optString("title_cn").takeIf { it.isNotBlank() }
                        ?: o.optString("title_orig").takeIf { it.isNotBlank() }
                        ?: "未知作品"
                    val wt = o.optString("work_type").takeIf { it.isNotBlank() }
                        ?: o.optString("type").takeIf { it.isNotBlank() }
                        ?: o.optString("channel").takeIf { it.isNotBlank() }
                    parseOne(o).copy(
                        id = mid,
                        title = realTitle,
                        workType = wt,
                    )
                }
                MarkedWork(
                    work = work,
                    state = o.optString("state").takeIf { it.isNotBlank() },
                    watched = o.optBoolean("watched"),
                )
            } catch (e: Exception) { null }
        }
    }

    /** 兼容旧调用：仅取作品列表（不含标记态）。新代码应优先用 marksFull。 */
    suspend fun marks(userId: String): List<WorkItem> = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/user/marks?user_id=${enc(userId)}")
            // 兼容 {items:[...]} 与 {marks:[...]}
            parseItems(d.optJSONArray("items") ?: d.optJSONArray("marks"))
        } catch (e: Exception) { emptyList() }
    }

    /** 人物详情（/v1/person/detail）：个人信息 + 简介 + 代表作 credits。 */
    suspend fun personDetail(id: String, lang: String = uiLang): PersonDetail = withContext(Dispatchers.IO) {
        // R91：空 id 直接返回空详情（UI 走「影人信息暂不可用」错误态），不发畸形请求
        if (id.isBlank()) return@withContext PersonDetail()
        try {
            val d = getJson("/v1/person/detail?id=${enc(id)}&lang=${enc(lang)}")
            if (d.has("error")) return@withContext PersonDetail()
            val credits = d.optJSONArray("credits")
            val movies = mutableListOf<WorkItem>()
            val series = mutableListOf<WorkItem>()
            val variety = mutableListOf<WorkItem>()
            if (credits != null) {
                for (i in 0 until credits.length()) {
                    val c = credits.optJSONObject(i) ?: continue
                    val item = parseOne(c)
                    when (c.optString("work_type")) {
                        "movie" -> movies.add(item)
                        "series" -> series.add(item)
                        "variety", "anime" -> variety.add(item)
                        else -> movies.add(item)
                    }
                }
            }
            PersonDetail(
                id = d.optString("id", id),
                name = d.optString("name"),
                image = d.optString("profile").takeIf { it.isNotBlank() },
                biography = d.optString("biography").takeIf { it.isNotBlank() },
                birthday = d.optString("birthday").takeIf { it.isNotBlank() },
                placeOfBirth = d.optString("nationality").takeIf { it.isNotBlank() }
                    ?: d.optString("place_of_birth").takeIf { it.isNotBlank() },
                knownFor = d.optString("known_for_department").takeIf { it.isNotBlank() },
                movies = movies, series = series, variety = variety,
            )
        } catch (e: Exception) { PersonDetail() }
    }

    /** 作品详情补充（curated item 已带大部分字段，此接口补简介等） */
    suspend fun detail(id: Long): JSONObject? = withContext(Dispatchers.IO) {
        try { getJson("/v1/movies/$id") } catch (e: Exception) { null }
    }

    /**
     * 详情页补充字段（004）：解析 overview / directors / cast / tags / backdrop / poster_hd。
     * 返回 null 表示接口失败或作品不存在，调用方据此降级（不显示详情补充区、不崩）。
     */
    suspend fun detailParsed(id: Long, lang: String = uiLang): WorkDetail? = withContext(Dispatchers.IO) {
        val d = try { getJson("/v1/movies/$id?lang=${enc(apiLang(lang))}") } catch (e: Exception) { null }
            ?: return@withContext null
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
        // FB-028/031：演职员兼容两种格式——
        // ① 后端现为纯字符串数组 ["名字"] → CrewMember(name)，头像/id 缺失由 UI 降级（首字占位/不可点开）
        // ② 散人数据就绪后为对象数组 {name,photo,id} → 头像/可点开简介自动点亮，UI 无需再改
        fun parseCrew(ja: org.json.JSONArray?): List<com.truegrid.pinwei.tvnative.data.CrewMember> {
            if (ja == null) return emptyList()
            return (0 until ja.length()).mapNotNull { i ->
                try {
                    val v = ja.opt(i)
                    when (v) {
                        is org.json.JSONObject -> {
                            val name = v.optString("name").ifBlank { v.optString("title") }
                            if (name.isBlank()) null else com.truegrid.pinwei.tvnative.data.CrewMember(
                                name = name,
                                photo = v.optString("photo").ifBlank { v.optString("image") }
                                    .ifBlank { v.optString("profile_path") }.takeIf { it.isNotBlank() },
                                id = v.optString("id").ifBlank { v.optString("person_id") }.takeIf { it.isNotBlank() },
                            )
                        }
                        else -> {
                            val name = ja.optString(i)
                            if (name.isBlank()) null else com.truegrid.pinwei.tvnative.data.CrewMember(name = name)
                        }
                    }
                } catch (e: Exception) { null }
            }
        }
        // FB-036：解析 content_model.seasons[] —— 真正的分季分集数据在 content_model 内，
        // 顶层 seasons/episodes 只是计数且不可靠（电影=1、部分剧集=0）。每集 title 常为空，UI 用 SxxExx 占位。
        fun parseSeasons(): List<com.truegrid.pinwei.tvnative.data.Season> {
            val cm = d.optJSONObject("content_model") ?: return emptyList()
            val seasonsArr = cm.optJSONArray("seasons") ?: return emptyList()
            // 电影/单季单集不解析为选集（UI 靠 hasEpisodes 再判断，这里全量解析即可）
            return (0 until seasonsArr.length()).mapNotNull { si ->
                try {
                    val so = seasonsArr.optJSONObject(si) ?: return@mapNotNull null
                    val sNum = so.optInt("season", si + 1)
                    val epsArr = so.optJSONArray("episodes") ?: return@mapNotNull null
                    val eps = (0 until epsArr.length()).mapNotNull { ei ->
                        try {
                            val eo = epsArr.optJSONObject(ei) ?: return@mapNotNull null
                            val eNum = eo.optInt("episode", ei + 1)
                            val eTitle = eo.optString("title").ifBlank { "" }
                            com.truegrid.pinwei.tvnative.data.Episode(eNum, eTitle)
                        } catch (e: Exception) { null }
                    }
                    com.truegrid.pinwei.tvnative.data.Season(sNum, eps)
                } catch (e: Exception) { null }
            }
        }
        // 2.54-18：结构化 crew.{director,writer,actor} 为主源（带 TMDB person id / photo），
        // 保留原纯字符串数组兜底；重名去重，保证三栏影人均可进 Screen.Person。
        val crewObj = d.optJSONObject("crew")
        fun parseCrewMerged(ja: org.json.JSONArray?, structured: org.json.JSONArray?): List<com.truegrid.pinwei.tvnative.data.CrewMember> {
            val seen = HashSet<String>()
            return (parseCrew(structured) + parseCrew(ja)).filter { seen.add(it.name) }
        }
        val directors = parseCrewMerged(d.optJSONArray("directors"), crewObj?.optJSONArray("director"))
        val writers = parseCrewMerged(d.optJSONArray("writers"), crewObj?.optJSONArray("writer"))
        val cast = parseCrewMerged(d.optJSONArray("cast"), crewObj?.optJSONArray("actor"))
        // 2.54-16：简介头题材（优先 tr_label.genres，兼容顶层 genres / tags.genres）
        fun parseGenres(ja: org.json.JSONArray?): List<String> {
            if (ja == null) return emptyList()
            return (0 until ja.length()).mapNotNull { i ->
                when (val v = ja.opt(i)) {
                    is org.json.JSONObject -> v.optString("name").ifBlank { v.optString("label") }
                    else -> ja.optString(i)
                }.takeIf { it.isNotBlank() }
            }
        }
        val detailGenres = parseGenres(d.optJSONObject("tr_label")?.optJSONArray("genres"))
            .ifEmpty { parseGenres(d.optJSONArray("genres")) }
            .ifEmpty { parseGenres(d.optJSONObject("tags")?.optJSONArray("genres")) }
            .distinct()
        // 2.54-7：产地——优先 domain_name（后端按 lang 本地化），空则按 countries[0] 映射本地化国名
        val origin = d.optString("domain_name").takeIf { it.isNotBlank() }
            ?: d.optJSONArray("countries")?.let { arr ->
                (0 until arr.length()).asSequence()
                    .map { arr.optString(it).trim() }
                    .firstOrNull { it.isNotBlank() }
            }?.let { code ->
                com.truegrid.pinwei.tvnative.data.FilterSpec
                    .ipCountryLabel(com.truegrid.pinwei.tvnative.ui.UiLang.fromApi(lang), code)
            }
        WorkDetail(
            overview = d.optString("overview").takeIf { it.isNotBlank() },
            directors = directors,
            writers = writers,
            cast = cast,
            tags = tags.distinct(),
            backdrop = d.optString("backdrop").takeIf { it.isNotBlank() },
            posterHd = d.optString("poster_hd").takeIf { it.isNotBlank() },
            seasons = parseSeasons(),
            originLabel = origin,
            genres = detailGenres,
        )
    }

    /**
     * 2.54-9：extId 条目（榜单字符串 id / 非数字 id）反查数字 movie_id——
     * 用 title_orig（缺失回退 title）调 /v1/search，优先精确同名且带数字 id 的命中。
     * 任何失败返回 0（不抛异常），由详情页走 brief + 占位降级。
     */
    suspend fun reverseLookupId(extId: String?, title: String, titleOrig: String?, lang: String = uiLang): Long {
        if (title.isBlank() && titleOrig.isNullOrBlank()) return 0L
        val q = titleOrig?.takeIf { it.isNotBlank() } ?: title
        return try {
            val r = search(q, "all", lang)
            // 2.58：搜索命中的剧集/综艺/动漫 id 为负，同样是合法详情 id（后端按 abs 处理），不再只留正数
            val candidates = r.works.filter { it.id != 0L }
            val exact = candidates.firstOrNull { w ->
                val sameExt = !extId.isNullOrBlank() && w.extId == extId
                val sameTitle = w.titleOrig?.equals(titleOrig, ignoreCase = true) == true ||
                    w.title.equals(title, ignoreCase = true)
                sameExt || sameTitle
            }
            (exact ?: candidates.firstOrNull())?.id ?: 0L
        } catch (e: Exception) {
            0L
        }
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
        val path = "/v1/videos/embed?movie_id=$id&lang=$uiLang"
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
                                // 2.69.0：服务端规则表支持 youtube / bilibili 两族，片花/影评分组才能拿到入口
                                "youtube" -> com.truegrid.pinwei.tvnative.platform.TargetCategory.YOUTUBE
                                "bilibili" -> com.truegrid.pinwei.tvnative.platform.TargetCategory.BILIBILI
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
     * 查询最新版本：以下载页 version.json（与 APK 同源）为权威，后端 GET /v1/app/version 为补充，
     * 两源取 latestCode 较大者；仅当两源均不可达时才回退内置兜底并给出明确错误原因。
     * currentCode 由调用方传 BuildConfig.VERSION_CODE。
     */
    suspend fun appVersion(currentCode: Int, platform: String = "tv"): AppUpdateInfo =
        withContext(Dispatchers.IO) {
            val candidates = mutableListOf<AppUpdateInfo>()
            val versionJsonUrl = if (baseUrl == BASE) "$WEB_ORIGIN/version.json" else baseUrl.trimEnd('/') + "/version.json"
            var lastError: Exception? = null
            // 1) 下载页同源静态清单：更新下载页即生效，无需改生产 KV
            try {
                val j = getJsonAbsolute("$versionJsonUrl?t=${System.currentTimeMillis()}")
                val app = j.optJSONObject("apps")?.optJSONObject(platform) ?: JSONObject()
                val latest = app.optInt("latest_code")
                if (latest > 0) {
                    val minCode = app.optInt("min_code")
                    candidates += AppUpdateInfo(
                        platform = platform,
                        currentCode = currentCode,
                        latestCode = latest,
                        latestVersion = app.optString("latest_version").ifBlank { j.optString("latest_version") },
                        needUpdate = currentCode < latest,
                        force = app.optBoolean("force") || (minCode > 0 && currentCode < minCode),
                        minCode = minCode,
                        apkUrl = absWebUrl(app.optString("apk_url").ifBlank { j.optString("${platform}Apk") }),
                        downloadUrl = absWebUrl(app.optString("download_url").ifBlank { WEB_ORIGIN + "/" }),
                        qrUrl = app.optString("qr_url"),
                        notes = app.optString("notes").ifBlank { j.optString("notes") },
                        updated = j.optString("updated"),
                        fromServer = true,
                    )
                }
            } catch (e: Exception) {
                lastError = e
            }
            // 2) 后端运营热更新接口（KV 可临时下发更高版本）
            try {
                val d = getJson("/v1/app/version?platform=$platform&v=$currentCode")
                val latest = d.optInt("latest_code")
                if (latest > 0) {
                    candidates += AppUpdateInfo(
                        platform = d.optString("platform").ifBlank { platform },
                        currentCode = d.optInt("current_code", currentCode),
                        latestCode = latest,
                        latestVersion = d.optString("latest_version"),
                        needUpdate = d.optBoolean("need_update"),
                        force = d.optBoolean("force"),
                        minCode = d.optInt("min_code"),
                        apkUrl = absWebUrl(d.optString("apk_url")),
                        downloadUrl = absWebUrl(d.optString("download_url")),
                        qrUrl = d.optString("qr_url"),
                        notes = d.optString("notes"),
                        updated = d.optString("updated"),
                        fromServer = true,
                    )
                }
            } catch (e: Exception) {
                lastError = lastError ?: e
            }
            val best = candidates.maxByOrNull { it.latestCode }
            if (best != null) return@withContext best

            // 两源均不可达 → 内置兜底，R42 手动检查给明确失败原因
            val fb = FALLBACK_UPDATE[platform] ?: FALLBACK_UPDATE["tv"]!!
            val e = lastError
            val reason = when (e) {
                is java.net.SocketTimeoutException -> "连不上更新服务器，网络超时了，请检查网络后重试"
                is java.net.UnknownHostException -> "连不上更新服务器，请检查家里的网络或 DNS"
                is java.io.IOException -> "网络连接中断，请检查网络后重试"
                is ApiException -> "更新服务暂不可用（${e.serverMessage}）"
                else -> "更新服务暂不可用，请稍后重试"
            }
            AppUpdateInfo(
                platform = platform,
                currentCode = currentCode,
                latestCode = fb.first,
                latestVersion = fb.second,
                needUpdate = currentCode < fb.first,
                force = false,
                minCode = 8,
                apkUrl = "https://truegrid.cc.cd/apk/pinwei-tvnative-v${fb.second}.apk",
                downloadUrl = "https://truegrid.cc.cd/",
                notes = "新增检查更新、强制升级、自动更新开关；扫码登录与账户分级菜单。",
                fromServer = false,
                error = reason,
            )
        }

    private fun absWebUrl(u: String): String = when {
        u.isBlank() -> ""
        u.startsWith("http://") || u.startsWith("https://") -> u
        else -> WEB_ORIGIN + "/" + u.trimStart('/')
    }

    /** 两源均不可达时的兜底版本表：platform -> (latestCode, latestVersion) */
    private val FALLBACK_UPDATE = mapOf(
        "tv" to (55 to "2.47.0"),
        "phone" to (53 to "1.0.50"),
        "tvx5" to (13 to "1.0.11"),
    )

    // ---------- 解析helper ----------
    private fun parseItems(arr: JSONArray?, lang: String = uiLang): List<WorkItem> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            try { parseOne(arr.getJSONObject(i), lang) } catch (e: Exception) { null }
        }
    }

    /**
     * 单个作品 brief → WorkItem。字段映射严格对齐网页版 normCard：
     * - poster 兼收 poster / poster_url / poster_path（/v1/charts 用 poster_url）
     * - workType 兼收 work_type / type；R86 修复：anime 不再折叠成 movie（四组独立分桶）
     * - 评分兼收 douban / vote_avg / rating + rating_source（/v1/charts 用 rating+rating_source）
     * - 2.62-34：按 UiLang 复核片名，中文界面优先中文译名（title_cn），无中文名才回退原名；
     *   后端 brief() 同源修复由散人落表，两端对齐后自动生效。
     */
    private fun parseOne(o: JSONObject, lang: String = uiLang): WorkItem {
        val poster = o.optString("poster").takeIf { it.isNotBlank() }
            ?: o.optString("poster_url").takeIf { it.isNotBlank() }
            ?: o.optString("poster_path").takeIf { it.isNotBlank() }
        val rawType = o.optString("work_type").takeIf { it.isNotBlank() }
            ?: o.optString("type").takeIf { it.isNotBlank() }
        val workType = rawType
        val src = o.optString("score_src").takeIf { it.isNotBlank() }
            ?: o.optString("score_source").takeIf { it.isNotBlank() }
            ?: o.optString("rating_source").takeIf { it.isNotBlank() }
        val rating = o.optDouble("rating", Double.NaN).takeIf { !it.isNaN() && it > 0 }
        // 2.62-34：按界面语言复核片名；不伪造译名，无中文名时保持原名回退
        val isCnUi = lang.equals("zh", ignoreCase = true) || lang.equals("zh-hant", ignoreCase = true) ||
            lang.equals("hant", ignoreCase = true)
        val titleCn = o.optString("title_cn").takeIf { it.isNotBlank() }
        val titleOrig = o.optString("title_orig").takeIf { it.isNotBlank() }
            ?: o.optString("original_title").takeIf { it.isNotBlank() }
        val rawTitle = o.optString("title").takeIf { it.isNotBlank() }
        val displayTitle = when {
            // 中文界面优先中文译名；非中文界面保留后端按 lang 已本地化的 title，不强行退回原名
            isCnUi && titleCn != null -> titleCn
            rawTitle != null -> rawTitle
            else -> titleCn ?: titleOrig ?: o.optString("name", "未命名")
        }
        // 榜单 id 多为字符串（db1292052 / m1600421 / imdbtt…），保留 extId 避免全部塌成 0
        val rawId = o.opt("id")
        val numId = o.optLong("id", o.optLong("movie_id", 0))
        val extId = if (rawId is String && rawId.toLongOrNull() == null) rawId else null
        return WorkItem(
            id = if (extId != null) 0L else numId,
            extId = extId,
            title = displayTitle,
            titleOrig = titleOrig,
            poster = poster,
            workType = workType,
            year = o.optInt("year", 0).takeIf { it > 0 }
                ?: o.optString("release_date").takeIf { it.length >= 4 }?.substring(0, 4)?.toIntOrNull(),
            douban = o.optDouble("douban", Double.NaN).takeIf { !it.isNaN() && it > 0 }
                ?: o.optDouble("douban_score", Double.NaN).takeIf { !it.isNaN() && it > 0 }
                ?: rating.takeIf { src == "douban" },
            voteAvg = o.optDouble("vote_avg", Double.NaN).takeIf { !it.isNaN() && it > 0 }
                ?: o.optDouble("vote_average", Double.NaN).takeIf { !it.isNaN() && it > 0 }
                ?: rating.takeIf { src != "douban" },
            scoreSrc = src,
            genres = o.optJSONArray("genres")?.let { ja ->
                (0 until ja.length()).map { ja.optString(it) }
            },
            overview = o.optString("overview").takeIf { it.isNotBlank() }
                ?: o.optString("synopsis").takeIf { it.isNotBlank() },
            reason = o.optString("reason").takeIf { it.isNotBlank() },
            runtime = o.optInt("runtime", 0).takeIf { it > 0 },
            region = o.optString("region").takeIf { it.isNotBlank() },
            slot = o.optString("slot").takeIf { it.isNotBlank() },
            slotKey = o.optString("slot_key").takeIf { it.isNotBlank() },
            langTags = parseStrList(o.optJSONArray("lang_tags") ?: o.optJSONArray("langs")),
            countryCodes = parseStrList(o.optJSONArray("countries")),
            voteCount = o.optInt("vote_count", 0).takeIf { it > 0 }
                ?: o.optInt("voteCount", 0).takeIf { it > 0 },
        )
    }

    private fun parseStrList(arr: JSONArray?): List<String>? {
        if (arr == null) return null
        val out = (0 until arr.length()).mapNotNull { i ->
            arr.optString(i).takeIf { it.isNotBlank() }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /**
     * 用户口味档案（/v1/taste/profile）：spoken_likes + preferred_directions + excluded_ids。
     * 与手机端同源；失败返回 null，端上降级为「派生偏好」，不编造显式档案。
     */
    suspend fun tasteProfile(token: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/taste/profile?token=${enc(token)}")
            if (d.has("error")) null else d.optJSONObject("profile")
        } catch (e: Exception) { null }
    }

    /** 口味测试选项（年龄段等白名单），与手机端同源 /v1/taste/options */
    suspend fun tasteOptions(): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/taste/options")
            if (d.has("error")) null else d
        } catch (e: Exception) { null }
    }

    /** 口味测试搜索：kind = movie / tv / person / all；必须点选确认，原始文本不直接入画像 */
    suspend fun tasteSearch(q: String, kind: String, lang: String = uiLang): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().apply {
                put("q", q)
                put("kind", kind)
                put("lang", apiLang(lang))
            }
            val d = postJson("/v1/taste/search", body)
            if (d.has("error")) null else d
        } catch (e: Exception) { null }
    }

    /** 口味测试候选（验证位 + 发现位约 10 部）；body 直接透传当前清洗前画像 */
    suspend fun tasteCandidates(body: JSONObject): JSONObject? = tasteCandidatesResult(body).first

    /**
     * 2.59-4：与 [tasteCandidates] 同源，额外返回大白话错误，供端上区分「加载失败可重试」与「真的没候选」，
     * 避免失败被静默吞成空候选、直接落到「提交（0）」的完成页假象。
     */
    suspend fun tasteCandidatesResult(body: JSONObject): Pair<JSONObject?, String?> = withContext(Dispatchers.IO) {
        // 2.62-9：5xx / 超时在底层已有一次重试，这里再做最多 2 次指数退避（250ms / 500ms），
        // 仍失败才落错误态；登录类异常绝不透传登录文案。
        var attempt = 0
        while (true) {
            try {
                val d = postJson("/v1/taste/candidates", body)
                if (d.has("error")) {
                    return@withContext null to d.optString("error").ifBlank { "候选暂时没能加载" }
                }
                return@withContext d to null
            } catch (e: RetryableServerException) {
                if (attempt >= 2) return@withContext null to friendlyError(e)
                delay(250L * (1L shl attempt))
                attempt++
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                if (attempt >= 2) return@withContext null to friendlyError(e)
                delay(250L * (1L shl attempt))
                attempt++
            } catch (e: java.net.SocketTimeoutException) {
                if (attempt >= 2) return@withContext null to friendlyError(e)
                delay(250L * (1L shl attempt))
                attempt++
            } catch (e: Exception) {
                return@withContext null to friendlyError(e)
            }
        }
        @Suppress("UNREACHABLE_CODE") null to friendlyError(IllegalStateException())
    }

    /** 提交口味测试画像；返回 ok / calibrated=1，后端同步写 L1 标记并使推荐库失效 */
    suspend fun submitTasteProfile(body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        postJson("/v1/taste/profile", body)
    }

    /** 用户资料补充（/v1/user/profile）：preferred_langs / preferred_regions */
    suspend fun userProfile(token: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            val d = getJson("/v1/user/profile?token=${enc(token)}")
            if (d.has("error") || d.has("detail")) null else d
        } catch (e: Exception) { null }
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
