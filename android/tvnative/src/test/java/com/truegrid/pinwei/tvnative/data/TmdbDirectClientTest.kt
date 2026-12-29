package com.truegrid.pinwei.tvnative.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.BufferedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * R53 / liu #10 (8177177934) 回归：端上 TMDB 直连（搜索打样）+ 双通道降级 + CN 合规门禁。
 *
 * 验收点：
 * 1. 直连成功按 exact/title/related/people 分组，字段口径对齐后端（score_src=tmdb、poster 拼 w342、genres 中文）；
 * 2. 超时 / 429 / 断网 / 空结果 / 无 key 一律返回 fallback，绝不向上抛异常阻断搜索主流程；
 * 3. API Key 仅运行期注入（query api_key 或 v4 Bearer JWT），代码里无硬编码 key；
 * 4. CN 门禁：allowDirect=false（CN / geo 未确认非大陆）时不发起任何直连请求；
 * 5. MainViewModel.doSearch：geo 非大陆 → 直连优先；CN → 强制 /v1/search；直连失败 → 自动降级。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TmdbDirectClientTest {
    private val dispatcher = StandardTestDispatcher()
    private var oldBase = ""
    private var oldConfig = ""
    private var oldTimeout = 0L
    private var oldApiBase = ""

    private val testKey = "test-key-r53"

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        oldBase = TmdbDirectClient.baseUrl
        oldConfig = TmdbDirectClient.configUrl
        oldTimeout = TmdbDirectClient.timeoutMs
        oldApiBase = ApiClient.baseUrl
        TmdbDirectClient.setApiKey(null)
    }

    @After
    fun tearDown() {
        TmdbDirectClient.baseUrl = oldBase
        TmdbDirectClient.configUrl = oldConfig
        TmdbDirectClient.timeoutMs = oldTimeout
        TmdbDirectClient.setApiKey(null)
        ApiClient.baseUrl = oldApiBase
        Dispatchers.resetMain()
    }

    /** 极简本地 HTTP 桩（非 chunked，Content-Length 响应），记录请求行原文用于断言路径与 query */
    private class MiniHttpServer(
        private val handler: (target: String, headers: Map<String, String>) -> Pair<Int, String>,
    ) {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        @Volatile private var running = true
        val port: Int get() = server.localPort
        val targets = CopyOnWriteArrayList<String>()
        val headerLog = CopyOnWriteArrayList<Map<String, String>>()

        fun start() {
            pool.execute {
                while (running) {
                    val sock = try { server.accept() } catch (e: Exception) { break }
                    pool.execute { handle(sock) }
                }
            }
        }

        fun stop() {
            running = false
            runCatching { server.close() }
            pool.shutdownNow()
        }

        private fun readLine(input: java.io.BufferedInputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) return if (sb.isEmpty()) null else sb.toString()
                if (b == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(b.toChar())
            }
        }

        private fun handle(sock: Socket) {
            sock.use { s ->
                runCatching {
                    s.soTimeout = 5000
                    val input = java.io.BufferedInputStream(s.getInputStream())
                    val out = BufferedOutputStream(s.getOutputStream())
                    val reqLine = readLine(input) ?: return
                    val target = reqLine.split(" ").getOrElse(1) { "/" }
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                    targets.add(target)
                    headerLog.add(headers)
                    val (code, body) = handler(target, headers)
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val head = "HTTP/1.1 $code ${if (code in 200..299) "OK" else "Error"}\r\n" +
                        "Content-Type: application/json; charset=utf-8\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    out.write(head.toByteArray(Charsets.US_ASCII))
                    out.write(bytes)
                    out.flush()
                }
            }
        }
    }

    private fun multiBody(): String {
        val results = JSONArray()
            .put(JSONObject().put("media_type", "movie").put("id", 2223).put("title", "流浪地球")
                .put("original_title", "The Wandering Earth").put("release_date", "2019-02-05")
                .put("poster_path", "/w342path.jpg").put("vote_average", 6.87)
                .put("genre_ids", JSONArray().put(878).put(18)))
            .put(JSONObject().put("media_type", "tv").put("id", 99001).put("name", "流浪地球2")
                .put("original_name", "The Wandering Earth II").put("first_air_date", "2023-01-22")
                .put("poster_path", "/tv.jpg").put("vote_average", 7.5))
            .put(JSONObject().put("media_type", "movie").put("id", 555).put("title", "其他影片")
                .put("release_date", "2020-01-01"))
            .put(JSONObject().put("media_type", "person").put("id", 88).put("name", "吴京")
                .put("profile_path", "/wj.jpg")
                .put("known_for", JSONArray().put(JSONObject().put("title", "战狼2"))))
        return JSONObject().put("page", 1).put("total_pages", 2).put("results", results).toString()
    }

    // ---------- 解析 ----------

    @Test
    fun parseSearchGroupsIntoExactTitleRelatedAndPeople() {
        val r = TmdbDirectClient.parseSearch(JSONObject(multiBody()), "流浪地球", "all")
        assertEquals(1, r.exact.size)
        assertEquals("流浪地球", r.exact[0].title)
        assertEquals("The Wandering Earth", r.exact[0].titleOrig)
        assertEquals(2019, r.exact[0].year)
        assertEquals("https://image.tmdb.org/t/p/w342/w342path.jpg", r.exact[0].poster)
        assertEquals("movie", r.exact[0].workType)
        assertEquals("tmdb", r.exact[0].scoreSrc)
        assertEquals(6.9, r.exact[0].voteAvg!!, 0.001)
        assertEquals(listOf("科幻", "剧情"), r.exact[0].genres)

        assertEquals(1, r.title.size)
        assertEquals("流浪地球2", r.title[0].title)
        assertEquals("series", r.title[0].workType)
        assertEquals(2023, r.title[0].year)

        assertEquals(1, r.related.size)
        assertEquals("其他影片", r.related[0].title)
        assertEquals(1, r.people.size)
        assertEquals("88", r.people[0].id)
        assertEquals("吴京", r.people[0].name)
        assertEquals("https://image.tmdb.org/t/p/w342/wj.jpg", r.people[0].image)
        assertEquals("战狼2", r.people[0].knownFor)
        assertTrue("total_pages > page 应标记 hasMore", r.hasMore)
    }

    @Test
    fun parseSearchFiltersByScope() {
        val m = TmdbDirectClient.parseSearch(JSONObject(multiBody()), "流浪地球", "movie")
        assertEquals(1, m.exact.size)
        assertTrue("scope=movie 不应混入剧集", m.title.none { it.workType == "series" })
        assertTrue("scope=movie 不应带出人物", m.people.isEmpty())

        val s = TmdbDirectClient.parseSearch(JSONObject(multiBody()), "流浪地球", "series")
        assertEquals(1, s.title.size)
        assertEquals("流浪地球2", s.title[0].title)
        assertTrue(s.exact.isEmpty())
    }

    @Test
    fun parsePersonSearchMapsPersonHits() {
        val arr = JSONArray()
            .put(JSONObject().put("id", 88).put("name", "吴京").put("profile_path", "/a.jpg"))
            .put(JSONObject().put("id", 0).put("name", "无 id 脏数据"))
        val r = TmdbDirectClient.parsePersonSearch(JSONObject().put("results", arr), "吴京")
        assertEquals(1, r.people.size)
        assertEquals("吴京", r.people[0].name)
        assertEquals("https://image.tmdb.org/t/p/w342/a.jpg", r.people[0].image)
    }

    // ---------- 门禁 / 无 key ----------

    @Test
    fun searchOutcomeCnGateNeverTouchesNetwork() = runBlocking {
        var hits = 0
        val server = MiniHttpServer { _, _ -> hits++; 200 to multiBody() }
        server.start()
        try {
            TmdbDirectClient.baseUrl = "http://127.0.0.1:${server.port}"
            TmdbDirectClient.setApiKey(testKey)
            val o = TmdbDirectClient.searchOutcome("流浪地球", "all", "zh", allowDirect = false)
            assertEquals("fallback", o.channel)
            assertEquals("cn_gate", o.reason)
            assertNull(o.result)
            assertEquals("CN 门禁下不得发起任何直连请求", 0, hits)
            assertEquals(0, server.targets.size)
        } finally {
            server.stop()
        }
    }

    @Test
    fun searchOutcomeWithoutKeyFallsBackNoKey() = runBlocking {
        TmdbDirectClient.setApiKey(null)
        val o = TmdbDirectClient.searchOutcome("流浪地球", "all", "zh", allowDirect = true)
        assertEquals("fallback", o.channel)
        assertEquals("no_key", o.reason)
    }

    // ---------- 直连成功 / 鉴权方式 ----------

    @Test
    fun directSuccessUsesInjectedKeyAsQueryParam() = runBlocking {
        val server = MiniHttpServer { target, _ ->
            if (target.startsWith("/search/multi")) 200 to multiBody() else 404 to "{}"
        }
        server.start()
        try {
            TmdbDirectClient.baseUrl = "http://127.0.0.1:${server.port}"
            TmdbDirectClient.setApiKey(testKey)
            val o = TmdbDirectClient.searchOutcome("流浪地球", "all", "zh", allowDirect = true)
            assertEquals("direct", o.channel)
            assertNull(o.reason)
            assertNotNull(o.result)
            assertEquals(1, o.result!!.exact.size)
            val t = server.targets.first()
            assertTrue("v3 key 走 api_key query：$t", t.startsWith("/search/multi?") && t.contains("api_key=$testKey"))
            assertTrue("应带 language=zh-CN：$t", t.contains("language=zh-CN"))
            assertEquals(listOf("流浪地球2", "其他影片"), o.result!!.works.drop(1).map { it.title })
        } finally {
            server.stop()
        }
    }

    @Test
    fun v4JwtKeyUsesBearerHeaderInsteadOfQuery() = runBlocking {
        val server = MiniHttpServer { _, _ -> 200 to multiBody() }
        server.start()
        try {
            TmdbDirectClient.baseUrl = "http://127.0.0.1:${server.port}"
            val jwt = "eyJhbGciOiJIUzI1NiJ9.mockpayload.mocksig"
            TmdbDirectClient.setApiKey(jwt)
            val o = TmdbDirectClient.searchOutcome("流浪地球", "all", "zh", allowDirect = true)
            assertEquals("direct", o.channel)
            val t = server.targets.first()
            assertFalse("JWT 不应再拼 api_key query：$t", t.contains("api_key="))
            assertEquals("Bearer $jwt", server.headerLog.first()["authorization"])
        } finally {
            server.stop()
        }
    }

    @Test
    fun remoteConfigProvidesApiKey() = runBlocking {
        val server = MiniHttpServer { target, _ ->
            if (target == "/tmdb-config.json") 200 to JSONObject().put("api_key", "remote-key-9").toString()
            else 404 to "{}"
        }
        server.start()
        try {
            TmdbDirectClient.configUrl = "http://127.0.0.1:${server.port}/tmdb-config.json"
            val k = TmdbDirectClient.fetchRemoteApiKey()
            assertEquals("remote-key-9", k)
        } finally {
            server.stop()
        }
    }

    // ---------- 降级：429 / 超时 / 空 ----------

    @Test
    fun http429FallsBack() = runBlocking {
        val server = MiniHttpServer { _, _ -> 429 to JSONObject().put("status_message", "rate limited").toString() }
        server.start()
        try {
            TmdbDirectClient.baseUrl = "http://127.0.0.1:${server.port}"
            TmdbDirectClient.setApiKey(testKey)
            val o = TmdbDirectClient.searchOutcome("流浪地球", "all", "zh", allowDirect = true)
            assertEquals("fallback", o.channel)
            assertEquals("http_429", o.reason)
            assertNull(o.result)
        } finally {
            server.stop()
        }
    }

    @Test
    fun timeoutFallsBackFast() = runBlocking {
        val server = MiniHttpServer { _, _ ->
            Thread.sleep(1500)
            200 to multiBody()
        }
        server.start()
        try {
            TmdbDirectClient.baseUrl = "http://127.0.0.1:${server.port}"
            TmdbDirectClient.timeoutMs = 300
            TmdbDirectClient.setApiKey(testKey)
            val o = TmdbDirectClient.searchOutcome("流浪地球", "all", "zh", allowDirect = true)
            assertEquals("fallback", o.channel)
            assertEquals("timeout", o.reason)
            assertTrue("超时预算应快速生效：${o.elapsedMs}ms", o.elapsedMs < 1200)
        } finally {
            server.stop()
        }
    }

    @Test
    fun emptyResultFallsBackToV1ForAliasFallback() = runBlocking {
        val server = MiniHttpServer { _, _ -> 200 to JSONObject().put("results", JSONArray()).toString() }
        server.start()
        try {
            TmdbDirectClient.baseUrl = "http://127.0.0.1:${server.port}"
            TmdbDirectClient.setApiKey(testKey)
            val o = TmdbDirectClient.searchOutcome("不存在的片子xyz", "all", "zh", allowDirect = true)
            assertEquals("fallback", o.channel)
            assertEquals("empty", o.reason)
        } finally {
            server.stop()
        }
    }

    // ---------- MainViewModel 双通道编排 ----------

    private fun freshVm(): MainViewModel {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val vm = MainViewModel()
        vm.updateFetchForTest = { AppUpdateInfo(fromServer = false) }
        vm.init(ctx)
        vm.setUiLang("zh")
        return vm
    }

    /** 等待 browse 状态离开 loading（ApiClient 走真实 IO 线程 + 测试调度器虚拟时间，需轮询推进） */
    private fun awaitBrowseIdle(vm: MainViewModel, timeoutMs: Long = 6000): BrowseState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            dispatcher.scheduler.runCurrent()
            val st = vm.browse.value
            if (!st.loading) return st
            Thread.sleep(20)
        }
        dispatcher.scheduler.runCurrent()
        return vm.browse.value
    }

    private fun stubApi(body: String = "{}") = MiniHttpServer { target, _ ->
        when {
            target.startsWith("/v1/search") -> 200 to body
            else -> 200 to "{}"
        }
    }

    private fun v1SearchBody(): String = JSONObject()
        .put("query", "流浪地球")
        .put("exact", JSONArray().put(JSONObject().put("id", 100).put("title", "流浪地球").put("work_type", "movie")))
        .put("title", JSONArray())
        .put("related", JSONArray())
        .put("people", JSONArray())
        .toString()

    @Test
    fun doSearchPrefersDirectWhenGeoOverseas() = runTest(dispatcher.scheduler) {
        val api = stubApi()
        api.start()
        try {
            ApiClient.baseUrl = "http://127.0.0.1:${api.port}"
            TmdbDirectClient.setApiKey(testKey)
            val vm = freshVm()
            TmdbDirectClient.setApiKey(testKey)
            runCurrent()
            vm.seedGeoForTest(GeoInfo(country = "US", region = "CA"))
            var capturedAllow: Boolean? = null
            vm.directSearchForTest = { _, _, _, allow ->
                capturedAllow = allow
                TmdbDirectClient.Outcome(
                    result = SearchResult(
                        query = "流浪地球",
                        exact = listOf(
                            WorkItem(
                                id = 2223, title = "流浪地球", poster = null, workType = "movie", year = 2019,
                                douban = null, voteAvg = 6.9, scoreSrc = "tmdb", genres = listOf("科幻"),
                                reason = null, runtime = null, region = null, slot = null, slotKey = null,
                            ),
                        ),
                    ),
                    channel = "direct",
                )
            }
            vm.doSearch("流浪地球")
            val st = awaitBrowseIdle(vm)
            assertEquals("geo 非大陆应放行直连", true, capturedAllow)
            assertEquals("direct", vm.lastSearchChannel)
            assertEquals(listOf("流浪地球"), st.works.map { it.title })
            assertNull(st.message)
            assertFalse(st.failed)
            assertTrue("直连成功不应打 /v1/search", api.targets.none { it.startsWith("/v1/search") })
        } finally {
            api.stop()
        }
    }

    @Test
    fun doSearchForcesV1WhenGeoMainland() = runTest(dispatcher.scheduler) {
        val api = stubApi(v1SearchBody())
        api.start()
        try {
            ApiClient.baseUrl = "http://127.0.0.1:${api.port}"
            TmdbDirectClient.setApiKey(testKey)
            val vm = freshVm()
            TmdbDirectClient.setApiKey(testKey)
            runCurrent()
            vm.seedGeoForTest(GeoInfo(country = "CN", region = "BJ"))
            var capturedAllow: Boolean? = null
            vm.directSearchForTest = { _, _, _, allow ->
                capturedAllow = allow
                TmdbDirectClient.Outcome(null, "fallback", "cn_gate")
            }
            vm.doSearch("流浪地球")
            val st = awaitBrowseIdle(vm)
            assertEquals("CN 渠道必须关掉直连", false, capturedAllow)
            assertFalse("CN 门禁：tmdbDirectAllowed 应为 false", vm.tmdbDirectAllowed())
            assertEquals("fallback", vm.lastSearchChannel)
            assertEquals(listOf("流浪地球"), st.works.map { it.title })
            assertTrue("CN 渠道应走 /v1/search", api.targets.any { it.startsWith("/v1/search") })
        } finally {
            api.stop()
        }
    }

    @Test
    fun doSearchAutoFallsBackOnDirect429() = runTest(dispatcher.scheduler) {
        val api = stubApi(v1SearchBody())
        api.start()
        try {
            ApiClient.baseUrl = "http://127.0.0.1:${api.port}"
            TmdbDirectClient.setApiKey(testKey)
            val vm = freshVm()
            TmdbDirectClient.setApiKey(testKey)
            runCurrent()
            vm.seedGeoForTest(GeoInfo(country = "US", region = "CA"))
            vm.directSearchForTest = { _, _, _, _ ->
                TmdbDirectClient.Outcome(null, "fallback", "http_429")
            }
            vm.doSearch("流浪地球")
            val st = awaitBrowseIdle(vm)
            assertEquals("fallback", vm.lastSearchChannel)
            assertEquals(listOf("流浪地球"), st.works.map { it.title })
            assertNull("降级成功后不应报错", st.message)
            assertTrue(api.targets.any { it.startsWith("/v1/search") })
        } finally {
            api.stop()
        }
    }

    @Test
    fun doSearchDirectExceptionNeverBlocksSearch() = runTest(dispatcher.scheduler) {
        val api = stubApi(v1SearchBody())
        api.start()
        try {
            ApiClient.baseUrl = "http://127.0.0.1:${api.port}"
            TmdbDirectClient.setApiKey(testKey)
            val vm = freshVm()
            TmdbDirectClient.setApiKey(testKey)
            runCurrent()
            vm.seedGeoForTest(GeoInfo(country = "JP", region = "13"))
            vm.directSearchForTest = { _, _, _, _ -> throw IllegalStateException("boom") }
            vm.doSearch("流浪地球")
            val st = awaitBrowseIdle(vm)
            assertEquals("直连抛异常也应回退 /v1/search", "fallback", vm.lastSearchChannel)
            assertEquals(listOf("流浪地球"), st.works.map { it.title })
        } finally {
            api.stop()
        }
    }
}
