package com.truegrid.pinwei.tvnative.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import com.truegrid.pinwei.tvnative.ui.UiLang

/**
 * R84–R102 一次性批量回归守护（对应 liu #10 8280630188 / 8280701172 / 8280798891 /
 * 8280876170 / 8280969013 / 8280988779 催办自测清单）。
 * 契约 + 纯函数 + ViewModel 状态 + 本地只读 HTTP 桩，零外网依赖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class R84ToR102RegressionTest {

    private fun src(rel: String): String =
        java.io.File("src/main/java/com/truegrid/pinwei/tvnative/$rel").readText()

    private lateinit var stub: LocalStub
    private val originalBaseUrl = ApiClient.baseUrl
    private val vms = mutableListOf<MainViewModel>()
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        stub = LocalStub()
        stub.start()
        ApiClient.baseUrl = "http://127.0.0.1:${stub.port}"
    }

    @After
    fun tearDown() {
        // 取消所有 ViewModel 协程（含 checkUpdate 延迟与推荐重载），避免污染后续 Compose idle 判定
        val clear = MainViewModel::class.java.getDeclaredMethod("onCleared")
        clear.isAccessible = true
        vms.forEach { clear.invoke(it) }
        vms.clear()
        dispatcher.scheduler.advanceUntilIdle()
        stub.stop()
        ApiClient.baseUrl = originalBaseUrl
        Dispatchers.resetMain()
    }

    private fun freshVm(): MainViewModel {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val vm = MainViewModel()
        vms.add(vm)
        vm.updateFetchForTest = { AppUpdateInfo(fromServer = false) }
        vm.init(ctx)
        vm.setUiLang("zh")
        return vm
    }

    private fun marked(workType: String, state: String? = "want_watch", id: Long = 1L) = MarkedWork(
        work = WorkItem(id, "作品$id", null, null, workType, 2024, null, null, null, null, null, null, null, null, null),
        state = state,
    )

    // ---------------- ① 遥控器全路径 + 视觉验收 ----------------

    @Test
    fun r84LoadedPosterUrlIsLockedAcrossFocusMoves() {
        val poster = src("ui/PosterCard.kt")
        assertTrue(poster.contains("var loadedUrl by remember(item.poster)"))
        assertTrue(poster.contains("val imageUrl = loadedUrl ?: posterUrlForTier("))
        assertTrue(poster.contains("onSuccess = { loadedUrl = imageUrl }"))
    }

    @Test
    fun r85LibraryTopTabsAreTopBoundaryAndNeverJumpToLeftRail() {
        val lib = src("ui/BrowseScreens.kt")
        val firstLeftBlock = lib.substringAfter("fun LibraryScreen(").substringAfter("val firstLeft = Modifier").substringBefore("if (!auth.isLoggedIn)")
        assertTrue(firstLeftBlock.contains("up = FocusRequester.Cancel"))
        assertFalse("库页顶部标签栏按上不得指向左栏", firstLeftBlock.contains("up = railRequester.orCancel()"))
    }

    @Test
    fun r87LibraryTabPersistsAndCardsCarryStableFocusId() {
        val vm = freshVm()
        vm.selectLibraryTab("like_variety")
        assertEquals("like_variety", vm.libraryTab.value)
        vm.selectLibraryTab("liked_directors")
        assertEquals("liked_directors", vm.libraryTab.value)
        assertTrue(src("ui/BrowseScreens.kt").contains("focusIdPrefix = \"lib:\$tab\""))
        assertTrue(src("ui/TvPosterGrid.kt").contains("focusId = focusIdPrefix?.let { \"\$it:\${item.itemKey}\" }"))
    }

    @Test
    fun menuKeepsUnifiedWhiteRingAndR97DropdownHintsAreWired() {
        val panel = src("ui/DpadFilterPanel.kt")
        // 菜单统一规矩（2.52/2.55）：同底色 Card + 唯一 2dp 白环 + 1.04 缩放 + 中性小圆点，
        // 严禁金勾 ✓、金色文字、白竖条与微亮 FocusBg（撤销 R95/R96 视觉偏离）
        assertFalse("菜单不得出现 ✓ 图标", panel.contains("Icons.Filled.Check"))
        assertFalse("菜单不得出现金色选中色", panel.contains("SelectGold") || panel.contains("0xFFE5B769"))
        assertFalse("菜单不得出现白竖条焦点", panel.contains("size(width = 4.dp, height = 22.dp)") ||
            panel.contains("size(width = 4.dp, height = 24.dp)"))
        assertFalse("菜单不得用 FocusBg 做底色", panel.contains("TvSpec.FocusBg"))
        assertTrue(panel.contains("RoundedCornerShape(999.dp)"))
        assertTrue(panel.contains(".graphicsLayer"))
        assertTrue("汇总胶囊、选项胶囊与下拉容器共 3 处边框",
            Regex("\\.border\\(").findAll(panel).count() >= 3)
        // R97 信息结构保留：下拉标题 / 说明行
        assertTrue(panel.contains("filter_dropdown_title_${'$'}{active.key}"))
        assertTrue(panel.contains("filter_hint_${'$'}{active.key}"))
        assertTrue(panel.contains("fontSize = fs(18f)"))
        assertTrue(panel.contains("fontSize = fs(16f)"))

        val browse = src("ui/BrowseScreens.kt")
        assertTrue(browse.contains("yearStopLabel(stop)"))
        assertTrue(browse.contains("if (stop.lo == stop.hi) \"\${stop.lo}\" else \"\${stop.lo}–\${stop.hi}\""))
        for (dim in listOf("type", "genre", "region", "lang", "year", "score")) {
            assertTrue("维度 $dim 必须带说明行", browse.contains("hint = t(\"filter_hint_$dim\")"))
        }
        val i18n = src("ui/I18n.kt")
        for (key in listOf("filter_hint_type", "filter_hint_genre", "filter_hint_region",
            "filter_hint_lang", "filter_hint_year", "filter_hint_score")) {
            val line = Regex("\"$key\" to listOf\\([^\\n]+\\)").find(i18n)?.value
                ?: throw AssertionError("缺少五语文案 $key")
            assertEquals("五语文案 $key 必须齐全（key + 5 项）", 6, Regex("\"[^\"]*\"").findAll(line).count())
        }
    }

    // ---------------- ② 数量守恒（分频道门槛 / exclude / 放宽） ----------------

    @Test
    fun r99PerChannelPreferenceGateTreatsFourChannelsConsistently() = runTest(StandardTestDispatcher()) {
        val vm = freshVm()
        vm.seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
        vm.seedMarksForTest(listOf(marked("movie"), marked("series", id = -2L)))
        assertTrue(vm.hasRecommendPreference("movie"))
        assertTrue(vm.hasRecommendPreference("tv"))
        // 2.62-36 覆盖 R99：综艺/动画为「热门 · 非个性化」公开榜单，不受偏好门槛拦截
        assertTrue("2.62-36 综艺/动画热门榜须放行", vm.hasRecommendPreference("anime"))
        assertTrue(vm.hasRecommendPreference("variety"))
        // 游客态不设个性化门槛
        val guest = freshVm()
        assertTrue(guest.hasRecommendPreference("anime"))
    }

    @Test
    fun r100ExcludeIsChannelIsolatedAndCappedAtTwoBatches() {
        val vm = freshVm()
        val fn = MainViewModel::class.java.getDeclaredMethod("recoExclude", String::class.java)
        fn.isAccessible = true
        val browseField = MainViewModel::class.java.getDeclaredField("_browse")
        browseField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val browseFlow = browseField.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<BrowseState>
        browseFlow.value = BrowseState(markedWorks = (1..120).map { marked("movie", id = it.toLong()) } +
            (1..120).map { marked("series", id = -(it.toLong())) })
        val movieEx = fn.invoke(vm, "movie") as List<Int>
        val tvEx = fn.invoke(vm, "tv") as List<Int>
        assertTrue("exclude 不得超过最近 2 批 48 条", movieEx.size <= 48)
        assertTrue(tvEx.size <= 48)
        // 分频道隔离：电影 exclude 只含电影标记，剧集 exclude 只含剧集标记（不同来源 id 不混流）
        assertTrue(777 !in movieEx && 777 !in tvEx)
        browseFlow.value = BrowseState(markedWorks = listOf(marked("movie", id = 777L), marked("series", id = -888L)))
        assertEquals(listOf(777), fn.invoke(vm, "movie"))
        assertEquals(listOf(888), fn.invoke(vm, "tv"))
    }

    @Test
    fun r98R100TitlesAndExplicitCountHintAreWired() {
        val vmSrc = src("data/MainViewModel.kt")
        assertTrue(vmSrc.contains("\"variety\" -> \"hot_variety_only\""))
        assertTrue(vmSrc.contains("\"anime\" -> \"hot_anime_only\""))
        assertTrue(vmSrc.contains("i18n.t(uiLangApi, \"reco_count_hint\").replace(\"%s\", gated.size.toString())"))
        assertTrue(vmSrc.contains("i18n.t(uiLangApi, \"reco_relaxed_hint\")"))
        // 放宽不得绕过 RecoGate 复检
        assertTrue(vmSrc.contains("val rg = RecoGate.filterHardConstraints(retry.items, r, l)"))
        val home = src("ui/HomeScreen.kt")
        assertTrue(home.contains("\"reco_variety\" -> t(\"hot_variety_only\")"))
        assertTrue(home.contains("\"reco_anime\" -> t(\"hot_anime_only\")"))
        assertTrue(home.contains("t(\"reco_no_personal\")"))
    }

    // ---------------- ③ 榜单与评分 ----------------

    @Test
    fun r93RealtimeHotChartsRouteToHotBoardWhileScoreChartsUnchanged() = runBlocking {
        stub.handler = { path, _ ->
            if (path.startsWith("/v1/hot")) {
                200 to """{"items":[{"id":1,"title":"近三年新片","work_type":"movie","year":2026,"vote_avg":7.1}],"total":1}"""
            } else 200 to """{"items":[{"id":2,"title":"教父","work_type":"movie","year":1972,"vote_avg":9.3}],"count":1}"""
        }
        val hot = ApiClient.chartDetail("hot_movie")
        assertEquals("近三年新片", hot.items.first().title)
        assertTrue(stub.paths.last().startsWith("/v1/hot?group=movie_hot"))
        val tv = ApiClient.chartDetail("hot_tv")
        assertEquals("近三年新片", tv.items.first().title)
        assertTrue(stub.paths.last().startsWith("/v1/hot?group=series_hot"))
        val variety = ApiClient.chartWorks(BUILTIN_CHARTS.first { it.key == "hot_variety" })
        assertEquals("近三年新片", variety.items.first().title)
        assertTrue(stub.paths.last().startsWith("/v1/hot?group=variety_hot"))
        val score = ApiClient.chartDetail("douban_top250")
        assertEquals("教父", score.items.first().title)
        assertTrue(stub.paths.last().startsWith("/v1/charts?key=douban_top250"))
    }

    @Test
    fun r94FilterSortUsesScoreAndCompositeLabelIsHonestTmdb() {
        assertEquals("score", FilterSpec.buildDiscoverBody(type = "anime", sort = "rating").optString("sort"))
        assertEquals("score", FilterSpec.buildDiscoverBody(type = "movie", sort = "rating").optString("sort"))
        assertEquals("year", FilterSpec.buildDiscoverBody(type = "movie", sort = "year").optString("sort"))
        val composite = WorkItem(1L, "x", null, null, "movie", 2000, null, 7.0, "composite",
            null, null, null, null, null, null, null)
        assertEquals("TMDB 7.0", composite.scoreTextFor(UiLang.ZH))
        assertEquals("TMDB 7.0", composite.scoreTextFor(UiLang.EN))
        // 筛选评分排序与用户可见角标同源同序
        assertTrue(src("data/MainViewModel.kt").contains(
            "rawItems.sortedByDescending { it.douban?.takeIf { v -> v > 0 } ?: it.voteAvg ?: 0.0 }"))
    }

    // ---------------- ④ 崩溃与数据 ----------------

    @Test
    fun r86NoIdPlaceholderAndFourIndependentBuckets() {
        val api = src("data/ApiClient.kt")
        assertFalse(api.contains("\"作品 #\$mid\""))
        assertTrue(api.contains("?: \"未知作品\""))
        assertEquals("movie", MarkedWork(marked("movie").work).workTypeBucket())
        assertEquals("series", MarkedWork(marked("series").work).workTypeBucket())
        assertEquals("variety", MarkedWork(marked("variety").work).workTypeBucket())
        assertEquals("anime", MarkedWork(marked("anime").work).workTypeBucket())
        assertTrue(src("ui/BrowseScreens.kt").contains("\"like_anime\""))
    }

    @Test
    fun r89CrewLikeIsOptimisticAndIdempotent() = runTest(StandardTestDispatcher()) {
        stub.handler = { _, _ -> 200 to "{}" }
        val vm = freshVm()
        vm.seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
        val latch = java.util.concurrent.CountDownLatch(1)
        var likeRequests = 0
        stub.handler = { path, _ ->
            if (path.startsWith("/v1/taste/like-person")) { likeRequests++; latch.countDown() }
            200 to "{}"
        }
        vm.toggleCrewLike("演员甲", "actor") {}
        vm.toggleCrewLike("演员甲", "actor") {}   // 幂等：忙碌期间重复点击不得产生第二次请求
        runCurrent()
        assertTrue("喜欢影人请求应即时发出", latch.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, likeRequests)
        assertTrue(vm.likedCrew.value.contains("actor:演员甲"))
        assertTrue(src("ui/DetailScreen.kt").contains("if (busy) \"…\" else if (liked) \"♥\" else \"♡\""))
    }

    @Test
    fun r90R91R92DataLoopAndBadgeContracts() = runBlocking {
        stub.handler = { _, _ -> 200 to "{}" }
        // R91：空 person id 直接返回空详情，不发畸形请求
        val detail = ApiClient.personDetail("")
        assertEquals("", detail.name)
        assertFalse(stub.paths.any { it.startsWith("/v1/person/detail") })
        assertTrue(src("data/MainViewModel.kt").contains("resetRecoSeenAndReload()"))
        assertTrue(src("ui/PosterCard.kt").contains("String.format(java.util.Locale.ROOT, \"%.1f\", score)"))
        assertTrue(src("ui/PosterCard.kt").contains("item.reason?.takeIf { it.isNotBlank() }?.let { reason ->"))
    }

    @Test
    fun r86AnimeWorkTypeIsPreservedThroughParseAndLibraryBucket() = runBlocking {
        // 1) 搜索/筛选 parseOne：work_type=anime 不再被折叠成 movie
        stub.handler = { path, _ ->
            if (path.startsWith("/v1/filter/query")) {
                200 to """{"items":[{"id":1,"title":"某动画","work_type":"anime"}],"total":1}"""
            } else {
                200 to """{"items":[{"movie_id":-312066,"state":"favorite","card":{"id":-312066,"title":"某动画","work_type":"anime"}}]}"""
            }
        }
        val r = ApiClient.filterQuery(org.json.JSONObject())
        assertEquals(1, r.items.size)
        assertEquals("anime", r.items[0].workType)
        assertEquals("anime", MarkedWork(work = r.items[0]).workTypeBucket())
        // 2) 库页 marksFull：anime 卡片必须进「喜欢的动画」桶，不得混进「喜欢的电影」
        val marks = ApiClient.marksFull("tok", "u1")
        assertEquals(1, marks.size)
        assertEquals("anime", marks[0].work.workType)
        assertEquals("anime", marks[0].workTypeBucket())
        // 3) 对立面：series/variety 仍各归其桶
        assertTrue(src("data/ApiClient.kt").contains("val workType = rawType"))
    }

    /** 本地只读 HTTP 桩，零外网依赖 */
    private class LocalStub {
        var port: Int = 0
        var handler: (String, String) -> Pair<Int, String> = { _, _ -> 200 to "{}" }
        val paths = CopyOnWriteArrayList<String>()
        private var server: ServerSocket? = null
        private val pool = Executors.newCachedThreadPool()

        fun start() {
            server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            port = server!!.localPort
            pool.execute {
                while (!server!!.isClosed) {
                    val socket = try { server!!.accept() } catch (_: Exception) { break }
                    pool.execute { handle(socket) }
                }
            }
        }

        private fun handle(socket: Socket) {
            socket.use { s ->
                try {
                    val reader = s.getInputStream().bufferedReader()
                    val line = reader.readLine() ?: return
                    val path = line.split(" ")[1]
                    paths.add(path)
                    var body = ""
                    var len = 0
                    while (true) {
                        val h = reader.readLine() ?: break
                        if (h.isBlank()) break
                        if (h.startsWith("Content-Length:", ignoreCase = true)) len = h.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                    if (len > 0) { val buf = CharArray(len); reader.read(buf); body = String(buf) }
                    val (code, json) = handler(path, body)
                    val bytes = json.toByteArray(Charsets.UTF_8)
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 $code OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(bytes)
                    out.flush()
                } catch (_: Exception) { }
            }
        }

        fun stop() {
            server?.close()
            pool.shutdownNow()
        }
    }
}
