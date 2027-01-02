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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * R47 回归：
 * 1. 所有请求带网页同源 Origin/Referer（后端 /v1/filter/query 无 Origin 实测 403）；
 * 2. 推荐 / 筛选失败不再被静默吞成空列表，必须上抛给状态层走「错误 + 重试」；
 * 3. 推荐四类 × 游客/登录态均有数据时不为空；各类别 exclude 不串类；
 * 4. 推荐失败时 HomeState.error 非空、rows 为空（与「真的没数据」的空态区分）。
 *
 * 离线桩：用 java.net.ServerSocket 手写极简 HTTP/1.1 服务（Robolectric 单测 classpath 无 JDK HttpServer）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class R47RecommendAndFilterRegressionTest {
    private val dispatcher = StandardTestDispatcher()
    private var oldBase = ""
    private val vms = mutableListOf<MainViewModel>()

    private fun vm(): MainViewModel = MainViewModel().also { vms.add(it) }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        oldBase = ApiClient.baseUrl
    }

    @After
    fun tearDown() {
        val clear = MainViewModel::class.java.getDeclaredMethod("onCleared")
        clear.isAccessible = true
        vms.forEach { runCatching { clear.invoke(it) } }
        vms.clear()
        dispatcher.scheduler.advanceUntilIdle()
        ApiClient.baseUrl = oldBase
        Dispatchers.resetMain()
    }

    /** 极简本地 HTTP 桩：只支持非 chunked 请求体与 Content-Length 响应，够 OkHttp 单次 JSON 调用 */
    private class MiniHttpServer(
        private val handler: (method: String, path: String, headers: Map<String, String>, body: String) -> Pair<Int, String>,
    ) {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        @Volatile private var running = true
        val port: Int get() = server.localPort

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

        private fun readLine(input: BufferedInputStream): String? {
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
                    val input = BufferedInputStream(s.getInputStream())
                    val out = s.getOutputStream()
                    val reqLine = readLine(input) ?: return
                    val parts = reqLine.split(" ")
                    val method = parts.getOrElse(0) { "" }
                    val path = parts.getOrElse(1) { "/" }.substringBefore("?")
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                    val len = headers["content-length"]?.toIntOrNull() ?: 0
                    val bodyBytes = ByteArray(len)
                    var read = 0
                    while (read < len) {
                        val n = input.read(bodyBytes, read, len - read)
                        if (n <= 0) break
                        read += n
                    }
                    val (code, body) = handler(method, path, headers, String(bodyBytes))
                    if (code == -1) {
                        // H9：模拟对端直接断连（Connection closed by peer）
                        s.close()
                        return
                    }
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val reason = if (code in 200..299) "OK" else if (code == 403) "Forbidden" else "Error"
                    val head = "HTTP/1.1 $code $reason\r\n" +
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

    private fun itemsJson(count: Int, start: Int = 1): String {
        val arr = JSONArray()
        for (i in start until start + count) {
            arr.put(JSONObject().put("id", i).put("title", "作品$i").put("work_type", "movie"))
        }
        return JSONObject().put("items", arr).put("total", count).toString()
    }

    @Test
    fun requestsCarryWebOriginAndFilterQueryPropagates403() = runBlocking {
        val seen = CopyOnWriteArrayList<String>()
        val server = MiniHttpServer { method, path, headers, _ ->
            val origin = headers["origin"]
            val referer = headers["referer"]
            seen.add("$method $path Origin=$origin Referer=$referer")
            val ok = origin == "https://truegrid.cc.cd" && referer == "https://truegrid.cc.cd/"
            when {
                path == "/v1/recommend/curated" && ok -> 200 to itemsJson(2)
                path == "/v1/filter/query" && ok -> 200 to itemsJson(2)
                else -> 403 to JSONObject().put("error", "forbidden").toString()
            }
        }
        server.start()
        try {
            ApiClient.baseUrl = "http://127.0.0.1:${server.port}"
            val rec = ApiClient.curatedRecommend(kind = "movie", userId = "guest", lang = "zh")
            assertEquals(2, rec.items.size)
            val filt = ApiClient.filterQuery(JSONObject().put("channel", "movie"))
            assertEquals(2, filt.items.size)
            assertTrue(
                "请求必须携带网页同源 Origin/Referer：$seen",
                seen.any { it.contains("Origin=https://truegrid.cc.cd") && it.contains("Referer=https://truegrid.cc.cd/") },
            )
        } finally {
            server.stop()
        }

        // 模拟后端 403（无 Origin 时真实返回）：必须抛错，不能被吞成空结果
        val deny = MiniHttpServer { _, _, _, _ ->
            403 to JSONObject().put("error", "origin required").toString()
        }
        deny.start()
        try {
            ApiClient.baseUrl = "http://127.0.0.1:${deny.port}"
            var recoErr: Throwable? = null
            try {
                ApiClient.curatedRecommend(kind = "variety", userId = "guest", lang = "zh")
            } catch (e: Throwable) {
                recoErr = e
            }
            assertNotNull("variety 推荐 403 必须上抛而非返回空批次", recoErr)
            var filterErr: Throwable? = null
            try {
                ApiClient.filterQuery(JSONObject().put("channel", "anime"))
            } catch (e: Throwable) {
                filterErr = e
            }
            assertNotNull("筛选 403 必须上抛而非返回空列表", filterErr)
        } finally {
            deny.stop()
        }
    }

    @Test
    fun varietyAndAnimeRecommendUseFilterQueryAndExcludeClientSide() = runBlocking {
        val server = MiniHttpServer { _, _, _, _ -> 200 to itemsJson(60) }
        server.start()
        try {
            ApiClient.baseUrl = "http://127.0.0.1:${server.port}"
            for (kind in listOf("variety", "anime")) {
                val r = ApiClient.curatedRecommend(kind = kind, batch = 0, userId = "guest", lang = "zh", exclude = listOf(1, 2, 3))
                assertEquals("$kind 应取满一批 24 部", 24, r.items.size)
                assertEquals("$kind 应排除 exclude 中的 1/2/3，首项为 4", 4L, r.items.first().id)
            }
        } finally {
            server.stop()
        }
    }

    private fun freshVm(): MainViewModel {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val vm = vm()
        vm.updateFetchForTest = { AppUpdateInfo(fromServer = false) }
        vm.init(ctx)
        vm.setUiLang("zh")
        return vm
    }

    private fun sampleBatch(): ApiClient.CuratedResult =
        ApiClient.CuratedResult(items = (1..24).map {
            WorkItem(
                id = it.toLong(), title = "作品$it", poster = null, workType = "movie",
                year = 2024, douban = null, voteAvg = null, scoreSrc = null, genres = null,
                reason = null, runtime = null, region = null, slot = null, slotKey = null,
            )
        })

    @Test
    fun homeLoadsFourKindsForGuestAndLoginWithNonEmptyRows() = runTest(dispatcher.scheduler) {
        // 防止任何未注入的 ApiClient 调用（geo / routing / taste）打到线上；
        // marks/full 返回四频道偏好信号，避免异步 loadTaste() 覆盖 seedMarksForTest 造成竞态
        val stub = MiniHttpServer { _, path, _, _ ->
            if (path.startsWith("/v1/user/marks/full")) {
                200 to """{"items":[{"movie_id":1,"state":"want_watch","work_type":"movie"},{"movie_id":2,"state":"want_watch","work_type":"series"},{"movie_id":3,"state":"want_watch","work_type":"variety"},{"movie_id":4,"state":"want_watch","work_type":"anime"}]}"""
            } else 200 to "{}"
        }
        stub.start()
        ApiClient.baseUrl = "http://127.0.0.1:${stub.port}"
        try {
        suspend fun assertAllKinds(loggedIn: Boolean) {
            val vm = freshVm()
            if (loggedIn) {
                vm.pairCreateForTest = { _, _ -> PairCodeInfo(code = "c-r47", expiresIn = 600) }
                vm.pairPollForTest = { _ ->
                    listOf(PairMessage(type = "login", token = "tok-r47", user = UserProfile(userId = "u-r47", username = "观影者")))
                }
                vm.startPairLogin()
                runCurrent()
                assertTrue("登录态应已建立", vm.auth.value.isLoggedIn)
                // R99：分频道偏好门槛——登录态需有各频道偏好信号才放行对应推荐
                vm.seedMarksForTest(listOf("movie", "series", "variety", "anime").mapIndexed { idx, box ->
                    MarkedWork(
                        work = WorkItem((idx + 1).toLong(), "seed", null, null, box, 2024, null, null, null, null, null, null, null, null, null),
                        state = "want_watch",
                    )
                })
            }
            val calls = mutableListOf<Triple<String, String, List<Int>>>()
            vm.curatedForTest = { kind, _, userId, _, exclude ->
                calls.add(Triple(kind, userId, exclude))
                sampleBatch()
            }
            // 初始 HomeState.loading 默认 true（loadHome 完成前的占位），先落到空闲再去加载
            vm.seedHomeForTest(vm.home.value.copy(loading = false))
            for ((kind, _) in MainViewModel.RECO_KINDS) {
                if (vm.home.value.recoKind == kind) vm.loadHome() else vm.selectRecoKind(kind)
                runCurrent()
                val st = vm.home.value
                assertNull("${if (loggedIn) "登录" else "游客"}/$kind 不应报错：${st.error}", st.error)
                assertTrue("${if (loggedIn) "登录" else "游客"}/$kind 应有数据行", st.rows.isNotEmpty())
                assertTrue("${if (loggedIn) "登录" else "游客"}/$kind 首行应非空", st.rows.first().items.isNotEmpty())
            }
            // 四类都请求到，且游客 guest / 登录 uid 正确
            assertEquals(4, calls.map { it.first }.distinct().size)
            val expectedUser = if (loggedIn) "u-r47" else "guest"
            assertTrue(calls.all { it.second == expectedUser })
            // 类别切到综艺时，首批 exclude 不应混入电影的已看 id（不串类）
            val varietyFirst = calls.firstOrNull { it.first == "variety" }
            assertTrue("综艺首批 exclude 不应串入电影已看：$varietyFirst", varietyFirst != null && varietyFirst.third.isEmpty())
        }
        assertAllKinds(loggedIn = false)
        assertAllKinds(loggedIn = true)
        } finally {
            stub.stop()
        }
    }

    @Test
    fun homeLoadFailureSurfacesErrorInsteadOfEmptyState() = runTest(dispatcher.scheduler) {
        val vm = freshVm()
        vm.seedHomeForTest(vm.home.value.copy(loading = false))
        vm.curatedForTest = { _, _, _, _, _ -> throw RuntimeException("HTTP 403 for /v1/filter/query") }
        vm.selectRecoKind("variety")
        runCurrent()
        val st = vm.home.value
        assertTrue("推荐失败必须有错误态：${st.error}", st.error != null && st.error!!.contains("加载失败"))
        assertTrue("失败时不应伪装成有数据", st.rows.isEmpty())
        assertTrue(!st.loading)
    }

    @Test
    fun selectRecoKindNeverShowsOldKindRowsWhileLoading() = runTest(dispatcher.scheduler) {
        val stub = MiniHttpServer { _, _, _, _ -> 200 to "{}" }
        stub.start()
        ApiClient.baseUrl = "http://127.0.0.1:${stub.port}"
        try {
            val vm = freshVm()
            vm.seedHomeForTest(HomeState(loading = false, rows = sampleBatch().items.let {
                listOf(ContentRow(title = "电影推荐", items = it, key = "reco_movie"))
            }))
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            vm.curatedForTest = { _, _, _, _, _ ->
                gate.await()
                ApiClient.CuratedResult(items = sampleBatch().items.take(3))
            }
            vm.selectRecoKind("tv")
            runCurrent()
            // 2.69.0：请求已发出但尚未完成：旧类别 rows 必须清空，绝不能拿旧类别内容冒充新类别
            assertTrue("切类型加载中必须清掉旧类别 rows（点电影显示电视剧的根因）", vm.home.value.rows.isEmpty())
            assertTrue(vm.home.value.loading)
            assertEquals("tv", vm.home.value.recoKind)
            gate.complete(Unit)
            runCurrent()
            assertEquals(3, vm.home.value.rows.first().items.size)
            assertEquals("reco_tv", vm.home.value.rows.first().key)
        } finally {
            stub.stop()
        }
    }

    @Test
    fun recoSortOrdersByMatchHotRatingAndYear() = runTest(dispatcher.scheduler) {
        val vm = vm().apply { skipNetworkForTest = true }
        val items = listOf(
            WorkItem(id = 1, title = "甲", poster = null, workType = "movie", year = 2020, douban = 9.0, voteAvg = null, scoreSrc = null, genres = null, reason = null, runtime = null, region = null, slot = null, slotKey = null, voteCount = 100),
            WorkItem(id = 2, title = "乙", poster = null, workType = "movie", year = 2025, douban = 7.0, voteAvg = null, scoreSrc = null, genres = null, reason = null, runtime = null, region = null, slot = null, slotKey = null, voteCount = 900),
            WorkItem(id = 3, title = "丙", poster = null, workType = "movie", year = 2022, douban = 8.0, voteAvg = null, scoreSrc = null, genres = null, reason = null, runtime = null, region = null, slot = null, slotKey = null, voteCount = 500),
        )
        vm.seedHomeForTest(HomeState(loading = false, rows = listOf(ContentRow(title = "推荐", items = items, key = "reco_movie"))))
        assertEquals("match 默认沿用后端策展顺序", listOf(1L, 2L, 3L), vm.home.value.rows.first().items.map { it.id })
        vm.selectRecoSort("hot")
        assertEquals(listOf(2L, 3L, 1L), vm.home.value.rows.first().items.map { it.id })
        vm.selectRecoSort("rating")
        assertEquals(listOf(1L, 3L, 2L), vm.home.value.rows.first().items.map { it.id })
        vm.selectRecoSort("year")
        assertEquals(listOf(2L, 3L, 1L), vm.home.value.rows.first().items.map { it.id })
        vm.selectRecoSort("match")
        assertEquals("切回 match 恢复后端原序", listOf(1L, 2L, 3L), vm.home.value.rows.first().items.map { it.id })
    }

    @Test
    fun hotBoardAndChartDetailSurface5xxInsteadOfEmptyResult() = runTest(dispatcher.scheduler) {
        val stub = MiniHttpServer { _, _, _, _ -> 503 to "{}" }
        stub.start()
        ApiClient.baseUrl = "http://127.0.0.1:${stub.port}"
        try {
            var hotThrown = false
            try {
                ApiClient.hotBoard("movie_hot")
            } catch (_: Exception) {
                hotThrown = true
            }
            assertTrue("G1：hotBoard 的 503 必须上抛，不能返回空 FilterResult 伪装暂无内容", hotThrown)
            var chartThrown = false
            try {
                ApiClient.chartDetail("boxoffices")
            } catch (_: Exception) {
                chartThrown = true
            }
            assertTrue("G1：chartDetail 的 503 必须上抛", chartThrown)
        } finally {
            stub.stop()
        }
    }

    @Test
    fun yearAndScoreRangeEndpointsMergeContinuousInterval() {
        // H2：年代两端点滚动替换，合并为单个连续区间
        assertEquals(listOf(6, 8), FilterSpec.pickRangeEndpoint(listOf(6), 8))
        assertEquals(listOf(2010 to 2021), FilterSpec.yearBandOfEndpoints(listOf(6, 8)))
        assertEquals(listOf(2010 to 2023), FilterSpec.yearBandOfEndpoints(listOf(6, 10)))
        assertEquals(listOf(8, 10), FilterSpec.pickRangeEndpoint(listOf(6, 8), 10))
        assertEquals(listOf(8), FilterSpec.pickRangeEndpoint(listOf(6, 8), 6))

        // H4：6+ = [6,7)，不是 >=6；两端点取覆盖区间的上下界
        assertEquals(6.0 to 7.0, FilterSpec.scoreRangeOfEndpoints(listOf(6.0)))
        assertEquals(6.0 to 9.0, FilterSpec.scoreRangeOfEndpoints(listOf(6.0, 8.0)))
        assertEquals(6.0 to 10.0, FilterSpec.scoreRangeOfEndpoints(listOf(6.0, 9.0)))
        assertEquals(listOf(9.0), FilterSpec.pickRangeEndpoint(listOf(6.0, 9.0), 6.0))
    }

    @Test
    fun movieGenresExcludeAnimation() {
        // H10：动画独立分类，电影题材选项移除「动画」
        assertTrue("电影题材不应再包含动画", FilterSpec.TMDB_MOVIE_GENRES.none { it.name == "动画" })
        assertEquals(18, FilterSpec.TMDB_MOVIE_GENRES.size)
    }

    @Test
    fun browseConnectionDropRetriesOnceAndShowsChineseMessage() = runTest(dispatcher.scheduler) {
        var hits = 0
        val okBody = """{"items":[{"id":1,"title":"测试电影","work_type":"movie","genres":["喜剧"]}],"total":1}"""
        val stub = MiniHttpServer { _, path, _, _ ->
            if (path == "/v1/filter/query") {
                hits++
                if (hits == 1) -1 to "" else 200 to okBody
            } else 200 to "{}"
        }
        stub.start()
        ApiClient.baseUrl = "http://127.0.0.1:${stub.port}"
        try {
            val res = ApiClient.filterQuery(org.json.JSONObject())
            assertEquals("H9：对端断连应自动重试一次并成功", 1, res.items.size)
            assertEquals(2, hits)
            assertEquals(
                "网络连接中断，请稍后按重试",
                ApiClient.friendlyBrowseError(java.net.SocketException("Connection closed by peer")),
            )
            assertEquals(
                "连接超时，请检查网络后重试",
                ApiClient.friendlyBrowseError(java.net.SocketTimeoutException("timeout")),
            )
        } finally {
            stub.stop()
        }
    }

    @Test
    fun doFilterExcludesAnimeWorksFromMoviePool() {
        val vm = vm().apply { skipNetworkForTest = true }
        val animMovie = WorkItem(id = 1, title = "动画电影", poster = null, workType = "movie", year = 2020, douban = null, voteAvg = null, scoreSrc = null, genres = listOf("动画", "喜剧"), reason = null, runtime = null, region = null, slot = null, slotKey = null)
        val liveMovie = WorkItem(id = 2, title = "真人电影", poster = null, workType = "movie", year = 2020, douban = null, voteAvg = null, scoreSrc = null, genres = listOf("喜剧"), reason = null, runtime = null, region = null, slot = null, slotKey = null)
        val animeWork = WorkItem(id = 3, title = "动画频道", poster = null, workType = "anime", year = 2020, douban = null, voteAvg = null, scoreSrc = null, genres = listOf("喜剧"), reason = null, runtime = null, region = null, slot = null, slotKey = null)
        val items = listOf(animMovie, liveMovie, animeWork)
        val (movieItems, movieTotal) = vm.excludeAnimeWorks(items, 3, "movie")
        assertEquals("H10：电影池不得包含动画标签或 anime 类型作品", listOf("真人电影"), movieItems.map { it.title })
        assertEquals(1, movieTotal)
        val (_, seriesTotal) = vm.excludeAnimeWorks(items, 3, "series")
        assertEquals(1, seriesTotal)
        val (animeItems, animeTotal) = vm.excludeAnimeWorks(items, 99, "anime")
        assertEquals("anime 频道不过滤且保留后端 total", 3, animeItems.size)
        assertEquals(99, animeTotal)
    }
    @Test
    fun staleKindResponseDoesNotOverwriteCurrentKind() = runTest(dispatcher.scheduler) {
        val stub = MiniHttpServer { _, _, _, _ -> 200 to "{}" }
        stub.start()
        ApiClient.baseUrl = "http://127.0.0.1:${stub.port}"
        try {
            val vm = freshVm()
            vm.seedHomeForTest(
                HomeState(
                    loading = false,
                    rows = listOf(ContentRow(title = "电影推荐", items = sampleBatch().items.take(2), key = "reco_movie")),
                )
            )
            val tvGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val movieGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            vm.curatedForTest = { kind, _, _, _, _ ->
                if (kind == "tv") {
                    tvGate.await()
                    ApiClient.CuratedResult(items = sampleBatch().items.take(3))
                } else {
                    movieGate.await()
                    ApiClient.CuratedResult(items = sampleBatch().items.take(5))
                }
            }
            vm.selectRecoKind("tv")
            runCurrent()
            vm.selectRecoKind("movie")
            runCurrent()
            movieGate.complete(Unit)
            runCurrent()
            assertEquals("movie", vm.home.value.recoKind)
            assertEquals("reco_movie", vm.home.value.rows.first().key)
            assertEquals(5, vm.home.value.rows.first().items.size)
            // 旧类别 tv 的迟到响应只入缓存，绝不覆盖当前电影界面
            tvGate.complete(Unit)
            runCurrent()
            assertEquals("movie", vm.home.value.recoKind)
            assertEquals("reco_movie", vm.home.value.rows.first().key)
            assertEquals(5, vm.home.value.rows.first().items.size)
            // 切回 tv 命中缓存立即显示，无需等网络
            vm.selectRecoKind("tv")
            runCurrent()
            assertEquals("reco_tv", vm.home.value.rows.first().key)
            assertEquals(3, vm.home.value.rows.first().items.size)
        } finally {
            stub.stop()
        }
    }

    @Test
    fun selectRecoKindFailureClearsRowsAndSurfacesError() = runTest(dispatcher.scheduler) {
        val stub = MiniHttpServer { _, _, _, _ -> 200 to "{}" }
        stub.start()
        ApiClient.baseUrl = "http://127.0.0.1:${stub.port}"
        try {
            val vm = freshVm()
            vm.seedHomeForTest(
                HomeState(
                    loading = false,
                    rows = listOf(ContentRow(title = "电影推荐", items = sampleBatch().items.take(2), key = "reco_movie")),
                )
            )
            vm.curatedForTest = { _, _, _, _, _ -> throw RuntimeException("503") }
            vm.selectRecoKind("tv")
            runCurrent()
            assertEquals("tv", vm.home.value.recoKind)
            assertTrue("失败后 loading 必须结束", !vm.home.value.loading)
            assertTrue("失败必须写入可见错误", vm.home.value.error?.contains("推荐加载失败") == true)
            assertTrue("失败后不得残留旧类别 rows，否则错误态被内容分支吞掉", vm.home.value.rows.isEmpty())
        } finally {
            stub.stop()
        }
    }
}
