package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.BrowseState
import com.truegrid.pinwei.tvnative.data.HomeState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.TrendState
import com.truegrid.pinwei.tvnative.data.UserProfile
import com.truegrid.pinwei.tvnative.data.WorkItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 2.49 真机反馈 9 条：左栏可切换/返回锚点、输入文案、角色与猜片即时确认。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp")
class Two49TvSpecTest {
    @get:Rule
    val rule = createComposeRule()

    private val posters = (1..6).map { i ->
        WorkItem(
            id = i.toLong(), title = "测试片$i", poster = null, workType = "movie",
            year = 2024, douban = 8.1, voteAvg = null, scoreSrc = null, genres = null,
            reason = null, runtime = 100, region = null, slot = null, slotKey = null,
        )
    }

    private fun seededVm(): MainViewModel = MainViewModel().apply {
        skipNetworkForTest = true
        setUiLang("zh")
        seedHomeForTest(HomeState(loading = false, rows = emptyList(), recoKind = "movie"))
        seedBrowseForTest(BrowseState(works = posters, markedWorks = emptyList()))
        seedTrendForTest(TrendState(loading = false, title = "热播电影", works = posters))
        seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
    }

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    private fun setScaffold(onTabExtra: (RailTab) -> Unit = {}): StateHolder {
        val vm = seededVm()
        val holder = StateHolder()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                CompositionLocalProvider(LocalTvFocusAnchor provides holder.store) {
                    var tab by remember { mutableStateOf(RailTab.Trend) }
                    holder.tab = tab
                    MainScaffold(
                        vm = vm,
                        currentTab = tab,
                        onTab = { t ->
                            onTabExtra(t)
                            tab = t
                        },
                        onOpenDetail = {},
                        onOpenPerson = { _, _ -> },
                        onOpenInfo = {},
                        onOpenRemoteInput = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        return holder
    }

    private class StateHolder {
        val store = TvFocusAnchorStore()
        var tab: RailTab = RailTab.Trend
    }

    @Test
    fun railCanSwitchEveryTabAndKeepsFocusOnRail() {
        val h = setScaffold()
        rule.onNodeWithTag("rail_Trend").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        // 2.49-9 / 2.59-1：除趋势外其余栏目（含「我的」）必须可进入，且焦点留在左栏对应项，
        // 不得被 state 容器弹回趋势，也不得对「我的」设焦点移入例外
        val downOrder = listOf(RailTab.Discover, RailTab.Recommend, RailTab.Search, RailTab.Library, RailTab.AccountHelp)
        downOrder.forEach { expected ->
            dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            assertEquals(expected, h.tab)
            rule.onNodeWithTag("rail_${expected.name}").assertIsFocused()
        }
        // 向上回到库仍可切换
        dpad(android.view.KeyEvent.KEYCODE_DPAD_UP)
        assertEquals(RailTab.Library, h.tab)
        rule.onNodeWithTag("rail_Library").assertIsFocused()
    }

    @Test
    fun accountEntryRemembersContentAnchorNotRailMe() {
        val h = setScaffold()
        // 先让内容区真实获得焦点（趋势页首卡）
        rule.onNodeWithTag("rail_Trend").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.waitForIdle()
        // 移到左栏「我的」并确认打开账户页
        rule.onNodeWithTag("rail_AccountHelp").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithTag("rail_AccountHelp").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        // 2.49-8：进入账户前的返回锚点应为内容区 requester，而不是左栏「我的」本身
        val anchor = h.store.currentAnchor()
        assertNotNull(anchor)
        anchor!!.requestFocus()
        rule.waitForIdle()
        rule.onNodeWithTag("rail_AccountHelp").assertIsNotFocused()
        assertEquals(1, rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().size)
    }

    @Test
    fun inputTabAndActionLabelsComeFromI18nNotRawKeys() {
        listOf("taste_input_movie", "taste_input_tv", "taste_input_actor", "taste_input_director")
            .forEach { key ->
                assertTrue("缺少词条 $key", I18n.hasKey(key))
                val zh = I18n.t(UiLang.ZH, key)
                assertFalse("key 外露 $key", zh == key || zh.startsWith("taste_"))
                listOf(UiLang.HANT, UiLang.EN, UiLang.JA, UiLang.KO).forEach { lang ->
                    val v = I18n.t(lang, key)
                    assertFalse("$key 在 ${lang.code} 未本地化", v.startsWith("taste_"))
                }
            }
        assertEquals("添加", I18n.t(UiLang.ZH, "taste_add"))
        assertEquals("已选中", I18n.t(UiLang.ZH, "taste_selected"))
    }

    @Test
    fun guessingCapsulesOpenAndDpadArrowsPickRatingWatched() {
        var rating: String? = null
        var watched: Boolean? = null
        var skips = 0
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) {
                    GuessMarkChips(
                        state = null,
                        watched = null,
                        isLoggedIn = true,
                        onRating = { rating = it },
                        onWatched = { watched = it },
                        onSkip = { skips += 1 },
                        onLoginRequired = {},
                        sectionKey = "guess_test",
                    )
                }
            }
        }
        rule.waitForIdle()
        // 2.54-10 单一 MarkPanel：点「喜欢吗」落焦首项「超爱」，四态与看过两态同屏，面板不关
        rule.onNodeWithTag("guess_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_opt_favorite").assertIsFocused()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals("favorite", rating)
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()

        // 右移到「喜欢」→ 再右移到「一般」，提交后面板依然不关
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        )
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals("like", rating)
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        )
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals("so-so", rating)
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        )
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals("dislike", rating)
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()

        // 下移按列落到「没看过」（右侧列），左移回「看过」+ OK；再右移「没看过」+ OK
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        )
        rule.waitForIdle()
        rule.onNodeWithTag("mark_watched_opt_false").assertIsFocused()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT))
        )
        rule.waitForIdle()
        rule.onNodeWithTag("mark_watched_opt_true").assertIsFocused()
        rule.onNodeWithTag("mark_watched_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals(true, watched)
        rule.onNodeWithTag("mark_watched_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        )
        rule.onNodeWithTag("mark_watched_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals(false, watched)

        // 跳过：同屏跳过按钮 → 计 1 次、关闭面板，不改写评价
        rule.onNodeWithTag("fourway_skip").performClick()
        rule.waitForIdle()
        assertEquals(1, skips)
        assertEquals(false, watched)
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)
    }

    @Test
    fun multiSelectFilterStaysOpenUntilDoneSingleSelectClosesOnce() {
        var active by mutableStateOf(RailTab.Trend)
        var genrePick by mutableStateOf(setOf<String>("a"))
        var singlePick by mutableStateOf("x")
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) {
                    CompactFilterBar(
                        dimensions = listOf(
                            FilterDimension(
                                key = "genre", label = "题材", summary = if (genrePick.isEmpty()) "全部" else genrePick.size.toString(),
                                options = listOf(
                                    FilterOption("动作", "a"),
                                    FilterOption("喜剧", "b"),
                                    FilterOption("科幻", "c"),
                                ),
                                selectedValues = genrePick, singleSelect = false,
                                onPick = { v -> genrePick = if (v in genrePick) genrePick - v else genrePick + v },
                            ),
                            FilterDimension(
                                key = "type", label = "类型", summary = singlePick,
                                options = listOf(FilterOption("电影", "x"), FilterOption("剧集", "y")),
                                selectedValues = setOf(singlePick), singleSelect = true,
                                onPick = { v -> singlePick = v },
                            ),
                        ),
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_genre").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_genre").assertExists()
        // 2.62-7：多选逐个点击保持展开，无「完成」键，只留返回提示
        rule.onNodeWithTag("filter_genre_opt_b").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_genre").assertExists()
        rule.onAllNodesWithTag("filter_done_genre").assertCountEquals(0)
        rule.onNodeWithTag("filter_back_hint").assertExists()
        rule.onNodeWithTag("filter_genre_opt_c").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_genre").assertExists()
        // 再点触发胶囊收起
        rule.onNodeWithTag("filter_summary_genre").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_genre").assertCountEquals(0)

        // 单选：确认一次即收起
        rule.onNodeWithTag("filter_summary_type").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_type").assertExists()
        rule.onNodeWithTag("filter_type_opt_y").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_type").assertCountEquals(0)
        assertEquals("y", singlePick)
    }

    @Test
    fun pointerOnlyMouseCompletesGuessChipsWithTwoStepClicks() {
        var rating: String? = null
        var watched: Boolean? = null
        var skips = 0
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                CompositionLocalProvider(LocalTvInputMode provides TvInputMode.Pointer) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) {
                        GuessMarkChips(
                            state = null,
                            watched = null,
                            isLoggedIn = true,
                            onRating = { rating = it },
                            onWatched = { watched = it },
                            onSkip = { skips += 1 },
                            onLoginRequired = {},
                            sectionKey = "pointer_test",
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        // 首次左键只把焦点移到胶囊，不打开面板；再次左键才打开单一 MarkPanel
        rule.onNodeWithTag("guess_like_q").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)
        rule.onNodeWithTag("guess_like_q").assertIsFocused()
        rule.onNodeWithTag("guess_like_q").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()

        // 面板内首项「超爱」已落焦；点未聚焦的「喜欢」：首次左键只移焦，再次左键才确认，面板不关
        rule.onNodeWithTag("fourway_opt_like").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(null, rating)
        rule.onNodeWithTag("fourway_opt_like").assertIsFocused()
        rule.onNodeWithTag("fourway_opt_like").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("like", rating)
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()

        // 同屏「看过吗」：首次点「没看过」只移焦 → 再次点确认，面板不关
        rule.onNodeWithTag("mark_watched_opt_false").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(null, watched)
        rule.onNodeWithTag("mark_watched_opt_false").assertIsFocused()
        rule.onNodeWithTag("mark_watched_opt_false").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(false, watched)
        assertEquals("like", rating)
        rule.onNodeWithTag("mark_done").assertExists()

        // 「完成」同样两段确认后关闭面板
        rule.onNodeWithTag("mark_done").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("mark_done").assertIsFocused()
        rule.onNodeWithTag("mark_done").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)

        // 跳过按钮同样两段确认，且不改写已有评价
        rule.onNodeWithTag("guess_like_q").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("guess_like_q").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_skip").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(0, skips)
        rule.onNodeWithTag("fourway_skip").assertIsFocused()
        rule.onNodeWithTag("fourway_skip").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(1, skips)
        assertEquals(false, watched)
    }

    @Test
    fun pointerOnlyMousePicksMultipleFilterOptionsAndClosesWithDone() {
        var genrePick by mutableStateOf(setOf<String>("a"))
        var dropdownSeen = true
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                CompositionLocalProvider(LocalTvInputMode provides TvInputMode.Pointer) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) {
                        CompactFilterBar(
                            dimensions = listOf(
                                FilterDimension(
                                    key = "genre", label = "题材",
                                    summary = if (genrePick.isEmpty()) "全部" else genrePick.size.toString(),
                                    options = listOf(
                                        FilterOption("动作", "a"),
                                        FilterOption("喜剧", "b"),
                                        FilterOption("科幻", "c"),
                                    ),
                                    selectedValues = genrePick, singleSelect = false,
                                    onPick = { v -> genrePick = if (v in genrePick) genrePick - v else genrePick + v },
                                ),
                            ),
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        // 顶栏导航胶囊也走全端统一两段式（liu 8255248125 撤销 singleClick 例外）：首次左键只移焦，再次左键才展开下拉
        rule.onNodeWithTag("filter_summary_genre").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_genre").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_genre").assertIsFocused()
        rule.onNodeWithTag("filter_summary_genre").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_genre").assertExists()

        // 选项首次左键只落焦不切换；再次左键才确认多选；下拉保持展开
        rule.onNodeWithTag("filter_genre_opt_b").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(setOf("a"), genrePick)
        rule.onNodeWithTag("filter_genre_opt_b").assertIsFocused()
        rule.onNodeWithTag("filter_genre_opt_b").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(setOf("a", "b"), genrePick)
        rule.onNodeWithTag("filter_dropdown_genre").assertExists()

        rule.onNodeWithTag("filter_genre_opt_c").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_genre_opt_c").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(setOf("a", "b", "c"), genrePick)
        rule.onNodeWithTag("filter_dropdown_genre").assertExists()

        // 2.62-7：无「完成」键；多选后点触发胶囊收起（指针两段式：首键移焦，次键收起）
        rule.onAllNodesWithTag("filter_done_genre").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_genre").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_genre").assertExists()
        rule.onNodeWithTag("filter_summary_genre").assertIsFocused()
        rule.onNodeWithTag("filter_summary_genre").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_genre").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_genre").assertIsFocused()
    }
}
