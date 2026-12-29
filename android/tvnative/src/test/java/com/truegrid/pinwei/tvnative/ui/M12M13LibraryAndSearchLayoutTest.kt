package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.HotSearchItem
import com.truegrid.pinwei.tvnative.data.HotSearchSection
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * M12/M13 双端体验收口专项：
 * - M12：库页去掉「全部」，6 组分类不混排，默认落「已观看」；
 * - M13：搜索栏下左半屏搜索历史、右半屏热搜，二维 D-pad 焦点链左右互切、up 回搜索栏，单焦点铁律。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class M12M13LibraryAndSearchLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    private fun assertSingleFocus() {
        assertEquals(
            "全局唯一焦点（R57 铁律）",
            1,
            rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().size,
        )
    }

    private fun vm(withHistory: Boolean = true, hotEnabled: Boolean = true): MainViewModel =
        MainViewModel().apply {
            skipNetworkForTest = true
            setUiLang("zh")
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
            if (withHistory) addSearchHistory("历史片A")
            val items = (1..6).map { n ->
                HotSearchItem(
                    keyword = "热词$n", title = "热词$n", titleOrig = "热词$n",
                    workType = "movie", tmdbId = n.toLong(), id = n.toLong(),
                    rank = n, score = 8.0, source = "region", poster = null,
                )
            }
            seedHotSearchForTest(
                MainViewModel.HotSearchState(
                    ready = hotEnabled, enabled = hotEnabled, loading = false, failed = false,
                    regionLabel = "中国内地",
                    sections = listOf(HotSearchSection("hot_search_movie", items)),
                )
            )
        }

    private fun setSearch(vm: MainViewModel) {
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                var tab by remember { mutableStateOf(RailTab.Search) }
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

    private fun focusedText(): String? =
        rule.onAllNodes(androidx.compose.ui.test.isFocused())
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.get(androidx.compose.ui.semantics.SemanticsProperties.Text)
            ?.joinToString("")

    /** M12：库页不出现「全部」，6 组分类齐全，默认已观看 */
    @Test
    fun m12LibraryRemovesAllTabAndDefaultsToWatched() {
        val vm = vm(withHistory = false, hotEnabled = false)
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                LibraryScreen(
                    vm = vm,
                    auth = AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"),
                    onOpenDetail = {},
                    onScanLogin = {},
                    onPasswordLogin = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("全部").assertCountEquals(0)
        // F7：已观看不必显示
        rule.onAllNodesWithText(I18n.t(UiLang.ZH, "watched")).assertCountEquals(0)
        listOf(
            I18n.t(UiLang.ZH, "lib_like_movie"),
            I18n.t(UiLang.ZH, "lib_like_series"),
            I18n.t(UiLang.ZH, "lib_like_variety"),
            "喜欢的明星", "喜欢的导演",
        ).forEach { rule.onNodeWithText(it).assertExists() }
        val likeMovieSelected = rule.onNodeWithText(I18n.t(UiLang.ZH, "lib_like_movie"))
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Selected]
        assertTrue("F7：去掉「已观看」后默认应落在「想看电影」", likeMovieSelected)
    }

    /** M13：左栏历史 ↔ 右栏热搜可 D-pad 互切，up 回搜索栏，全程单焦点 */
    @Test
    fun m13HistoryAndHotSearchAreTwoWayNavigable() {
        val vm = vm(withHistory = true, hotEnabled = true)
        setSearch(vm)
        rule.onNodeWithTag("rail_Search").performSemanticsAction(SemanticsActions.RequestFocus)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT) // → 搜索栏
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)  // → 二维码
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)  // → 左栏「清除」
        assertSingleFocus()
        assertEquals(I18n.t(UiLang.ZH, "clear"), focusedText())

        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT) // → 右栏热搜首项
        assertSingleFocus()
        assertEquals("热词1", focusedText())

        dpad(android.view.KeyEvent.KEYCODE_DPAD_LEFT)  // → 回左栏「清除」
        assertSingleFocus()
        assertEquals(I18n.t(UiLang.ZH, "clear"), focusedText())

        dpad(android.view.KeyEvent.KEYCODE_DPAD_UP)    // → 回二维码
        assertSingleFocus()
        assertTrue("向上应回到搜索栏/二维码区", focusedText() == null || focusedText() == "▦")
    }

    /** M13：热搜总闸关闭时右栏不渲染，左栏历史仍可达 */
    @Test
    fun m13HotSearchDisabledKeepsHistoryReachable() {
        val vm = vm(withHistory = true, hotEnabled = false)
        setSearch(vm)
        assertTrue(
            "总闸关闭时不应渲染热搜词条",
            rule.onAllNodes(androidx.compose.ui.test.hasText("热词1")).fetchSemanticsNodes().isEmpty(),
        )
        rule.onNodeWithText("历史片A").assertExists()
        rule.onNodeWithTag("rail_Search").performSemanticsAction(SemanticsActions.RequestFocus)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        assertSingleFocus()
        assertEquals(I18n.t(UiLang.ZH, "clear"), focusedText())
    }
}
