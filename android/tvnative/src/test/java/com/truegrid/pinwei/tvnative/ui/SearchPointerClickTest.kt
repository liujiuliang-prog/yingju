package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 指针模式下点击搜索栏（移焦 → 进入编辑态）必须留在搜索页，不得掉焦把页面切回趋势。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp")
class SearchPointerClickTest {
    @get:Rule
    val rule = createComposeRule()

    private fun vm(): MainViewModel = MainViewModel().apply {
        skipNetworkForTest = true
        setUiLang("zh")
        seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
        addSearchHistory("历史片A")
    }

    @Test
    fun pointerClickSearchBarKeepsSearchTab() {
        val vm = vm()
        var tab by mutableStateOf(RailTab.Search)
        rule.setContent {
            PinweiTvTheme(
                lang = UiLang.ZH, fontSize = FontSize.STANDARD,
                themeMode = ThemeMode.DARK, inputMode = TvInputMode.Pointer,
            ) {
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
        assertEquals(RailTab.Search, tab)

        // 首次左键：移焦到搜索栏，留在搜索页
        rule.onNodeWithTag("search_field").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("首次点击不得切回趋势", RailTab.Search, tab)
        rule.onNodeWithTag("search_field").assertIsFocused()

        // 再次左键：进入编辑态，仍留在搜索页
        rule.onNodeWithTag("search_field").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("search_edit").assertExists()
        rule.onNodeWithTag("search_edit").assertIsFocused()
        assertEquals("进入编辑态不得切回趋势", RailTab.Search, tab)
    }

    @Test
    fun pointerEnterSearchFromRailThenClickFieldStaysOnSearch() {
        val vm = vm()
        var tab by mutableStateOf(RailTab.Trend)
        rule.setContent {
            PinweiTvTheme(
                lang = UiLang.ZH, fontSize = FontSize.STANDARD,
                themeMode = ThemeMode.DARK, inputMode = TvInputMode.Pointer,
            ) {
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
        // 鼠标点左栏「搜索」，切入搜索页
        rule.onNodeWithTag("rail_Search").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(RailTab.Search, tab)
        // 点搜索栏：移焦 → 再点进入编辑态，都不许切回趋势
        rule.onNodeWithTag("search_field").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("搜索栏移焦后不得切回趋势", RailTab.Search, tab)
        rule.onNodeWithTag("search_field").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("search_edit").assertExists()
        assertEquals("搜索栏进入编辑态后不得切回趋势", RailTab.Search, tab)
    }

    @Test
    fun imeSearchExitsEditingKeepsFocusInSearchAndTab() {
        val vm = vm()
        var tab by mutableStateOf(RailTab.Search)
        rule.setContent {
            PinweiTvTheme(
                lang = UiLang.ZH, fontSize = FontSize.STANDARD,
                themeMode = ThemeMode.DARK, inputMode = TvInputMode.Pointer,
            ) {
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
        rule.onNodeWithTag("search_field").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("search_field").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("search_edit").performTextInput("沙丘")
        rule.waitForIdle()
        rule.onNodeWithTag("search_edit").performImeAction()
        rule.waitForIdle()
        assertEquals("编辑框卸载交出搜索后不得切回趋势", RailTab.Search, tab)
        rule.onNodeWithTag("search_field").assertIsFocused()
    }
}
