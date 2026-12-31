package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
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
        // 2.49-9：除趋势外其余栏目必须可进入，且焦点留在左栏对应项，不得被 state 容器弹回趋势
        val downOrder = listOf(RailTab.Discover, RailTab.Recommend, RailTab.Search, RailTab.Library)
        downOrder.forEach { expected ->
            dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            assertEquals(expected, h.tab)
            rule.onNodeWithTag("rail_${expected.name}").assertIsFocused()
        }
        // 从库继续向下到「我的」不切换 tab（覆盖层入口只移焦）
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(RailTab.Library, h.tab)
        rule.onNodeWithTag("rail_AccountHelp").assertIsFocused()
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
    fun guessingChipsCommitOnFocusWhenArmedAndIgnoreInitialFocus() {
        var rating: String? = null
        var watched: Boolean? = null
        var skips = 0
        var armed by mutableStateOf(false)
        var consumed = 0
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
                        armed = armed,
                        onArmedConsume = { armed = false; consumed += 1 },
                    )
                }
            }
        }
        rule.waitForIdle()
        // 初始落焦（armed=false）不自动提交
        rule.onNodeWithTag("guess_rating_favorite").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals(null, rating)
        // 方向键已移动（页面根节点置 armed=true）后，焦点移入即提交
        rule.runOnIdle { armed = true }
        rule.onNodeWithTag("guess_rating_like").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals("like", rating)
        assertEquals(1, consumed)
        // 「看过吗」同理
        rule.runOnIdle { armed = true }
        rule.onNodeWithTag("guess_watched_false").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals(false, watched)
        // 跳过
        rule.runOnIdle { armed = true }
        rule.onNodeWithTag("guess_skip").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals(1, skips)
    }
}
