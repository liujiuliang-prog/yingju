package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.BrowseState
import com.truegrid.pinwei.tvnative.data.ContentRow
import com.truegrid.pinwei.tvnative.data.HomeState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.MarkedWork
import com.truegrid.pinwei.tvnative.data.TrendState
import com.truegrid.pinwei.tvnative.data.UserProfile
import com.truegrid.pinwei.tvnative.data.WorkItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 专项实证：遥控器在左栏菜单与结果栏（影片海报）之间双向切换，
 * 且从结果栏按 ← 必须回到「当前选中的菜单项」，而非第一项或旧菜单项。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RailContentRoundTripTest {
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
        seedHomeForTest(
            HomeState(
                loading = false,
                rows = listOf(ContentRow(title = "我猜你喜欢的电影", items = posters, key = "reco_movie")),
                recoKind = "movie",
            )
        )
        seedBrowseForTest(
            BrowseState(
                works = posters,
                // M12：库页默认「已观看」，注入 watched=true 保证默认页有海报可往返
                markedWorks = posters.map { MarkedWork(work = it, state = "want_watch", watched = true) },
            )
        )
        seedTrendForTest(TrendState(loading = false, title = "热播电影", works = posters))
        seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
        seedLikedPeopleForTest(actors = listOf("测试演员"))
    }

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    private fun setScaffold(vm: MainViewModel) {
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                var tab by remember { mutableStateOf(RailTab.Recommend) }
                MainScaffold(
                    vm = vm,
                    currentTab = tab,
                    onTab = { tab = it },
                    onOpenDetail = {},
                    onOpenPerson = { _, _ -> },
                    onOpenInfo = {},
                    onOpenRemoteInput = {},
                )
            }
        }
        rule.waitForIdle()
    }

    private fun assertSingleFocus() {
        assertEquals(1, rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().size)
    }

    @Test
    fun everyContentTabReturnsToItsOwnSelectedRailItemFromPoster() {
        val vm = seededVm()
        setScaffold(vm)
        // 紧凑筛选栏：左栏 → 首个汇总胶囊（焦点移入不展开），↓ 直达海报首卡；
        // OK 确认才弹出二级下拉，BACK 分层收起并还焦胶囊
        listOf(
            RailTab.Trend, RailTab.Discover, RailTab.Recommend, RailTab.Library,
        ).forEach { tab ->
            val railTag = "rail_${tab.name}"
            rule.onNodeWithTag(railTag).performSemanticsAction(SemanticsActions.RequestFocus)
            rule.waitForIdle()
            rule.onNodeWithTag(railTag).assertIsFocused()

            dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
            rule.onNodeWithTag(railTag).assertIsNotFocused()
            assertSingleFocus()

            if (tab == RailTab.Trend || tab == RailTab.Discover) {
                val dropdownTag = if (tab == RailTab.Trend) "filter_dropdown_board_kind" else "filter_dropdown_type"
                val summaryTag = if (tab == RailTab.Trend) "filter_summary_board_kind" else "filter_summary_type"
                rule.onAllNodesWithTag(dropdownTag).assertCountEquals(0)
                dpad(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
                rule.waitForIdle()
                rule.onNodeWithTag(dropdownTag).assertExists()
                dpad(android.view.KeyEvent.KEYCODE_BACK)
                rule.waitForIdle()
                rule.onAllNodesWithTag(dropdownTag).assertCountEquals(0)
                rule.onNodeWithTag(summaryTag).assertIsFocused()
            }

            dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            rule.onNodeWithContentDescription("测试片1").assertIsFocused()
            assertSingleFocus()

            // 关键：从海报区按 ← 应回到「当前栏目」，不是第一项也不是上一栏目
            dpad(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
            rule.onNodeWithTag(railTag).assertIsFocused()
            assertSingleFocus()
        }
    }

    @Test
    fun returningFromRowInnerPosterStillLandsOnCurrentRailItem() {
        val vm = seededVm()
        setScaffold(vm)
        rule.onNodeWithTag("rail_Discover").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        // 焦点移入胶囊不展开；↓ 直接进海报区（OK 才弹出下拉）
        rule.onAllNodesWithTag("filter_dropdown_type").assertCountEquals(0)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        rule.onNodeWithContentDescription("测试片1").assertIsFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithContentDescription("测试片2").assertIsFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNodeWithContentDescription("测试片1").assertIsFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNodeWithTag("rail_Discover").assertIsFocused()
        assertSingleFocus()
    }

    @Test
    fun searchPageReturnAlsoLandsOnCurrentRailItem() {
        val vm = seededVm()
        setScaffold(vm)
        rule.onNodeWithTag("rail_Search").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithTag("rail_Search").assertIsFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithTag("rail_Search").assertIsNotFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNodeWithTag("rail_Search").assertIsFocused()
        assertSingleFocus()
    }
}
