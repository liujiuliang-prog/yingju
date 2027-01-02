package com.truegrid.pinwei.tvnative.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.BrowseState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.MarkedWork
import com.truegrid.pinwei.tvnative.data.TrendState
import com.truegrid.pinwei.tvnative.data.UserProfile
import com.truegrid.pinwei.tvnative.data.WorkItem
import com.truegrid.pinwei.tvnative.platform.DefaultAppRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 第三轮真机反馈 R20–R31 端上回归（纯前端，零后端改动）：
 * - R20 海报网格固定 6 列；
 * - R21 趋势页下拉：焦点移入展开、Focus Trap、F1/F3 焦点移动+OK确认收起、Back 先收起并还焦；
 * - R22 榜单模式无 region 维度；R23 五语词条/评分来源/元信息本地化；
 * - R24 搜索页二维码游客态走扫码登录；
 * - R27 详情页双胶囊评价区：写 rating / watched 独立、取消同项清除、未登录拦截；
 * - R30 左栏紧凑化 104dp；R31 库页 7 组过滤（喜欢分电影/剧集/综艺、排除 not_watch）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp")
class R20ToR31Round3RegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun work(id: Long, title: String = "测试片", type: String = "movie"): WorkItem = WorkItem(
        id = id, title = title, poster = null, workType = type,
        year = 2024, douban = 8.1, voteAvg = null, scoreSrc = null, genres = null,
        reason = null, runtime = 100, region = null, slot = null, slotKey = null,
    )

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    private fun vm(): MainViewModel = MainViewModel().apply {
        skipNetworkForTest = true
        setUiLang("zh")
    }

    // ------------------------------ R20 ------------------------------
    @Test
    fun r20PosterGridUsesFixedSixColumnsAtEveryWidth() {
        assertEquals(6, FIXED_GRID_COLUMNS)
        listOf(320, 480, 640, 800, 1024, 1600).forEach { w ->
            assertEquals("width=$w", 6, posterGridColumns(w.dp))
        }
        assertEquals(2, posterGridColumns(0.dp))
    }

    // ------------------------------ R23 ------------------------------
    @Test
    fun r23FiveLanguageCopyAndScoreMetaLocalization() {
        val keys = listOf(
            "guess_movie", "guess_series", "guess_variety", "guess_anime",
            "score_src_douban", "score_src_tmdb", "score_src_default", "score_src_composite",
            "minute_unit", "meta_type_movie", "meta_type_series", "meta_type_variety", "meta_type_anime",
            "mark_login_hint", "like_q", "watched_q", "lib_like_movie", "lib_like_series", "lib_like_variety",
            "update_forced_title", "remote_input_title", "scan_login_sub", "err_username_len",
            "account_manage_title", "toast_no_browser", "sq_pet",
        )
        UiLang.entries.forEach { lang ->
            keys.forEach { k ->
                assertTrue("missing key $k", I18n.hasKey(k))
                assertTrue("blank ${lang.name}/$k", I18n.t(lang, k).isNotBlank())
            }
        }
        // 五语互异样本（防止直接回退中文）
        val samples = listOf(
            "guess_movie", "guess_series", "guess_variety", "guess_anime",
            "minute_unit", "mark_login_hint", "like_q", "watched_q",
        )
        samples.forEach { k ->
            val values = UiLang.entries.map { I18n.t(it, k) }
            assertEquals("五语应各有译文：$k", 5, values.toSet().size)
        }
        assertEquals("我猜你喜欢的电影", I18n.t(UiLang.ZH, "guess_movie"))
        assertEquals("我猜你喜歡的電影", I18n.t(UiLang.HANT, "guess_movie"))
        assertEquals("Movies picked for you", I18n.t(UiLang.EN, "guess_movie"))

        assertEquals(UiLang.HANT, UiLang.fromApi("zh-Hant"))
        assertEquals(UiLang.HANT, UiLang.fromApi("hant"))
        assertEquals(UiLang.EN, UiLang.fromApi("en"))
        assertEquals(UiLang.JA, UiLang.fromApi("ja"))
        assertEquals(UiLang.KO, UiLang.fromApi("ko"))
        assertEquals(UiLang.ZH, UiLang.fromApi(null))

        val w = work(1)
        assertEquals("豆瓣 8.1", w.scoreTextFor(UiLang.ZH))
        assertEquals("Douban 8.1", w.scoreTextFor(UiLang.EN))
        assertEquals("2024 · 电影 · 100分钟", w.metaLineFor(UiLang.ZH))
        assertEquals("2024 · Movie · 100min", w.metaLineFor(UiLang.EN))
        val tmdb = w.copy(douban = null, voteAvg = 7.5, scoreSrc = "tmdb")
        assertEquals("TMDB 7.5", tmdb.scoreTextFor(UiLang.ZH))
        assertEquals("TMDB 7.5", tmdb.scoreTextFor(UiLang.EN))
        val composite = w.copy(douban = null, voteAvg = 7.0, scoreSrc = "composite")
        // R94②：后端 composite 实为 TMDB 单源降级分，诚实标注 TMDB 而非「综合」
        assertEquals("TMDB 7.0", composite.scoreTextFor(UiLang.EN))

        assertEquals(I18n.t(UiLang.EN, "mark_login_hint"), I18n.localizeMessage(UiLang.EN, "请先登录后再评价"))
        assertEquals(I18n.t(UiLang.EN, "scan_login"), I18n.localizeMessage(UiLang.EN, "扫码登录"))
    }

    // ------------------------------ R21 ------------------------------
    @Test
    fun r21DropdownOpensOnFocusTrapsFocusConfirmsOnMoveAndBackCollapses() {
        var picked: String? = null
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    CompactFilterBar(
                        dimensions = listOf(
                            FilterDimension(
                                key = "board", label = "类型", summary = "热播 · 电影",
                                options = listOf(FilterOption("电影", "movie"), FilterOption("剧集", "series")),
                                selectedValues = setOf("movie"), singleSelect = true,
                                onPick = { picked = it },
                            ),
                        ),
                        posterReady = true,
                        dropdownMode = true,
                    )
                }
            }
        }
        rule.waitForIdle()
        // 焦点移入汇总胶囊只落焦，不展开下拉；↓ 应直达海报区（此处无海报则保持焦点）
        rule.onNodeWithTag("filter_summary_board").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_board").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_board").assertIsFocused()
        // 按 OK 确认才展开下拉，焦点自动落入选项（Focus Trap）
        dpad(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.onNodeWithTag("filter_dropdown_board").assertExists()
        rule.onNodeWithTag("filter_board_opt_movie").assertIsFocused()
        // 首落点不误触发
        assertNull(picked)
        // 单行 ↓ 无下一行，焦点不逃出下拉
        dpad(KeyEvent.KEYCODE_DPAD_DOWN)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_board_opt_movie").assertIsFocused()
        // 首行 ↑ 回 L2 触发胶囊（物理正上方），再 ↓ 回 L3 首行同列
        dpad(KeyEvent.KEYCODE_DPAD_UP)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_board").assertIsFocused()
        dpad(KeyEvent.KEYCODE_DPAD_DOWN)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_board_opt_movie").assertIsFocused()
        // F1/F3 焦点确认原则：→ 只移动焦点到「剧集」，不选中、不收起
        dpad(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_board_opt_series").assertIsFocused()
        assertNull(picked)
        rule.onNodeWithTag("filter_dropdown_board").assertExists()
        // 按 OK / 点击确认后才提交并收起下拉、还焦触发胶囊
        rule.onNodeWithTag("filter_board_opt_series").performClick()
        rule.waitForIdle()
        assertEquals("series", picked)
        rule.onAllNodesWithTag("filter_dropdown_board").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_board").assertIsFocused()
        // 再次点击展开，BACK 先收起下拉并还焦胶囊（R80 分层返回）
        rule.onNodeWithTag("filter_summary_board").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_board").assertExists()
        dpad(KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_board").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_board").assertIsFocused()
        // 同一胶囊再次按 OK 可 toggle 收起，杜绝「展开后无法回收」
        dpad(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_board").assertExists()
        dpad(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_board").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_board").assertIsFocused()
    }

    // ------------------------------ R22 ------------------------------
    @Test
    fun r22TrendChartModeHasNoRegionDimension() {
        val vm = vm().apply { seedTrendForTest(TrendState(loading = false, title = "热播电影", works = listOf(work(1)))) }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    TrendScreen(vm = vm, onOpenDetail = {})
                }
            }
        }
        rule.waitForIdle()
        // 热播模式有区域维度
        rule.onNodeWithTag("filter_summary_region").assertExists()
        // M9：热播/榜单切换独立胶囊；按 OK 确认展开后切到榜单模式，区域维度退场
        rule.onNodeWithTag("filter_summary_board_kind").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        dpad(KeyEvent.KEYCODE_DPAD_CENTER)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_board_kind_opt_chart").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_summary_region").assertCountEquals(0)
    }

    // ------------------------------ R24 ------------------------------
    @Test
    fun r24SearchQrEntryInGuestStateGoesToScanLogin() {
        val vm = vm()
        var scan = false
        var remote = false
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    SearchScreen(
                        vm = vm,
                        onOpenDetail = {},
                        onOpenPerson = { _, _ -> },
                        onRemoteInput = { remote = true },
                        auth = AuthState(),
                        onScanLogin = { scan = true },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("search_qr_entry").assertExists()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "scan_login")).assertExists()
        rule.onNodeWithTag("search_qr_entry").performClick()
        rule.waitForIdle()
        assertTrue(scan)
        assertFalse(remote)
    }

    // ------------------------------ R27 ------------------------------
    @Test
    fun r27DetailMarkCapsulesWriteRatingAndWatchedIndependently() {
        val w = work(0)
        var rating: String? = "unset"
        var clear = true
        var watched: Boolean? = null
        var last: Boolean? = null
        var ratingCalls = 0
        var loggedIn by mutableStateOf(false)
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    DetailScreen(
                        item = w,
                        isMainland = true,
                        routingRules = DefaultAppRules.rules,
                        onBack = {},
                        onPlay = {},
                        mark = MarkedWork(work = w, state = "want_watch", watched = true),
                        isLoggedIn = loggedIn,
                        onSubmitMark = { r, c, wd, cb ->
                            if (r != null || c) ratingCalls++
                            rating = r
                            clear = c
                            watched = wd
                            last = wd
                            cb(null)
                        },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("mark_section").assertExists()
        // 回显：喜欢 / 看过了
        rule.onNodeWithText(I18n.t(UiLang.ZH, "like_q") + " " + I18n.t(UiLang.ZH, "like"), substring = true).assertExists()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "watched_q") + " " + I18n.t(UiLang.ZH, "watched_yes"), substring = true).assertExists()

        // 未登录：点击胶囊不弹四向浮层
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)

        // 登录态（2.54-10 单一 MarkPanel）：四态与看过两态同屏平铺，点选即提交对应维度且面板不关
        rule.runOnIdle { loggedIn = true }
        rule.waitForIdle()
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        // 点「喜欢吗」落焦首项「超爱」；方向键 → 移到「喜欢」→「一般」→「不喜欢」，仅移焦不提交
        repeat(3) {
            rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
                ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            )
        }
        rule.waitForIdle()
        assertEquals("unset", rating)
        rule.onNodeWithTag("fourway_opt_dislike").assertIsFocused()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals("dislike", rating)
        assertFalse(clear)
        assertNull(watched)
        // 2.54-10：提交后单一面板保持打开，可在同屏继续设「看过吗」
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()

        // 同屏选「没看过」→ 只提交 watched，rating 回调不被触发
        val ratingCallsBefore = ratingCalls
        rule.onNodeWithTag("mark_watched_opt_false").performClick()
        rule.waitForIdle()
        assertEquals(ratingCallsBefore, ratingCalls)
        assertEquals(false, watched)
        assertEquals(false, last)
        rule.onNodeWithTag("mark_done").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)

        // 再次打开单一面板后 BACK 取消 → 不提交任何评分
        rating = "unset"
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        )
        rule.waitForIdle()
        assertEquals("unset", rating)
    }

    @Test
    fun r27SubmitMarkViewModelWritesIndependentlyAndGuardsGuest() = runTest(dispatcher) {
        val iface = work(1)
        val vm = vm().apply {
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "tok"))
        }
        val calls = mutableListOf<Triple<Long, String?, Pair<Boolean, Boolean?>>>()
        vm.markWriterForTest = { movieId, rating, clear, watched ->
            calls.add(Triple(movieId, rating, clear to watched))
            listOf(
                MarkedWork(
                    work = iface,
                    state = when (rating) { "like" -> "want_watch"; "dislike" -> "not_watch"; "so-so" -> "neutral"; else -> null },
                    watched = watched ?: false,
                )
            )
        }
        var err: String? = "unset"
        vm.submitMark(iface, rating = "like", clearRating = false, watched = null) { err = it }
        advanceUntilIdle()
        assertNull(err)
        assertEquals("like", calls[0].second)
        assertEquals(false to null, calls[0].third)
        assertEquals("want_watch", vm.myMarks.value[iface.itemKey]?.state)
        assertEquals("want_watch", vm.browse.value.markedWorks.firstOrNull { it.work.itemKey == iface.itemKey }?.state)

        // 单独写 watched 不改评价
        vm.submitMark(iface, rating = null, clearRating = false, watched = true) { err = it }
        advanceUntilIdle()
        assertNull(err)
        assertNull(calls[1].second)
        assertEquals(true, calls[1].third.second)

        // 清除评价（同项再选）
        vm.submitMark(iface, rating = null, clearRating = true, watched = null) { err = it }
        advanceUntilIdle()
        assertNull(err)
        assertEquals(true, calls[2].third.first)

        // 未登录：直接提示，不落库
        val guest = vm()
        var guestErr: String? = null
        guest.submitMark(iface) { guestErr = it }
        assertEquals("请先登录后再评价", guestErr)
    }

    // ------------------------------ R30 ------------------------------
    @Test
    fun r30LeftRailIsCompact104dpAndAllSixTabsReachable() {
        val railReq = androidx.compose.ui.focus.FocusRequester()
        val contentReq = androidx.compose.ui.focus.FocusRequester()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1920.dp, 1080.dp)) {
                    LeftRail(
                        currentTab = RailTab.Recommend,
                        onTab = {},
                        railRequester = railReq,
                        contentRequester = contentReq,
                    )
                }
            }
        }
        rule.waitForIdle()
        RailTab.entries.forEach { tab ->
            rule.onNodeWithTag("rail_${tab.name}").assertExists()
        }
        val density = rule.density.density
        val node = rule.onNodeWithTag("rail_Recommend").fetchSemanticsNode()
        val wDp = node.boundsInRoot.width / density
        val hDp = node.boundsInRoot.height / density
        // 左栏宽度 104dp，单项 88dp 宽；纵向压缩后单项不再臃肿（R30 适配 5% overscan 安全高）
        assertTrue("rail item width=$wDp dp", wDp in 76f..104f)
        assertTrue("rail item height=$hDp dp", hDp in 40f..72f)
    }

    // ------------------------------ R31 ------------------------------
    @Test
    fun r31LibraryHasSevenGroupsAndExcludesNotWatch() {
        val movie = work(1, "喜欢电影", "movie")
        val series = work(2, "喜欢剧集", "tv")
        val variety = work(3, "喜欢综艺", "variety")
        val disliked = work(4, "不喜欢片", "movie")
        val vm = vm().apply {
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
            seedBrowseForTest(
                BrowseState(
                    works = listOf(movie, series, variety, disliked),
                    markedWorks = listOf(
                        MarkedWork(work = movie, state = "want_watch", watched = false),
                        MarkedWork(work = series, state = "want_watch", watched = false),
                        MarkedWork(work = variety, state = "want_watch", watched = false),
                        MarkedWork(work = disliked, state = "not_watch", watched = false),
                    ),
                    loading = false,
                )
            )
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    LibraryScreen(
                        vm = vm,
                        auth = AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"),
                        onOpenDetail = {},
                        onScanLogin = {},
                        onPasswordLogin = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        // F7：5 组（已去掉「全部」和「已观看」）——喜欢的电影/电视剧/综艺/喜欢的明星/喜欢的导演
        listOf(
            I18n.t(UiLang.ZH, "lib_like_movie"),
            I18n.t(UiLang.ZH, "lib_like_series"),
            I18n.t(UiLang.ZH, "lib_like_variety"),
            "喜欢的明星", "喜欢的导演",
        ).forEach { label ->
            rule.onNodeWithText(label).assertExists()
        }
        rule.onAllNodesWithText("全部").assertCountEquals(0)
        rule.onAllNodesWithText(I18n.t(UiLang.ZH, "watched")).assertCountEquals(0)
        // 默认「喜欢的电影」排除 not_watch：不喜欢片不显示在库
        rule.onAllNodesWithContentDescriptionCompat("不喜欢片").assertCountEquals(0)
        // 「喜欢的电影」只含 movie（anime 并入）
        rule.onNodeWithText(I18n.t(UiLang.ZH, "lib_like_movie")).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("喜欢电影").assertExists()
        rule.onAllNodesWithContentDescriptionCompat("喜欢剧集").assertCountEquals(0)
        rule.onAllNodesWithContentDescriptionCompat("喜欢综艺").assertCountEquals(0)
        rule.onAllNodesWithContentDescriptionCompat("不喜欢片").assertCountEquals(0)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithContentDescriptionCompat(text: String) =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(text))

    @Test
    fun r86MarkedWorkBucketMappingSeparatesFourGroups() {
        assertEquals("movie", MarkedWork(work = work(1, "a", "movie")).workTypeBucket())
        assertEquals("anime", MarkedWork(work = work(2, "b", "anime")).workTypeBucket())
        assertEquals("series", MarkedWork(work = work(3, "c", "tv")).workTypeBucket())
        assertEquals("series", MarkedWork(work = work(4, "d", "series")).workTypeBucket())
        assertEquals("variety", MarkedWork(work = work(5, "e", "variety")).workTypeBucket())
    }

    /** liu 8242577915 (2.47-3)：四态 favorite 与电视剧负 id 必须进入「喜欢」库分桶 */
    @Test
    fun libraryLikesIncludeFourStateFavoriteAndNegativeSeriesId() {
        val favMovie = work(11, "超爱电影", "movie")
        val neutralMovie = work(12, "一般电影", "movie")
        val favSeries = work(-101, "超爱剧集", "series")
        val likeSeries = work(-102, "喜欢剧集负ID", "series")
        val vm = vm().apply {
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
            seedBrowseForTest(
                BrowseState(
                    works = listOf(favMovie, neutralMovie, favSeries, likeSeries),
                    markedWorks = listOf(
                        MarkedWork(work = favMovie, state = "favorite", watched = false),
                        MarkedWork(work = neutralMovie, state = "neutral", watched = false),
                        MarkedWork(work = favSeries, state = "favorite", watched = false),
                        MarkedWork(work = likeSeries, state = "want_watch", watched = false),
                    ),
                    loading = false,
                )
            )
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    LibraryScreen(
                        vm = vm,
                        auth = AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"),
                        onOpenDetail = {},
                        onScanLogin = {},
                        onPasswordLogin = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "lib_like_movie")).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("超爱电影").assertExists()
        rule.onAllNodesWithContentDescriptionCompat("一般电影").assertCountEquals(0)
        rule.onAllNodesWithContentDescriptionCompat("超爱剧集").assertCountEquals(0)

        rule.onNodeWithText(I18n.t(UiLang.ZH, "lib_like_series")).performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("超爱剧集").assertExists()
        rule.onNodeWithContentDescription("喜欢剧集负ID").assertExists()
        rule.onAllNodesWithContentDescriptionCompat("超爱电影").assertCountEquals(0)
    }
}
