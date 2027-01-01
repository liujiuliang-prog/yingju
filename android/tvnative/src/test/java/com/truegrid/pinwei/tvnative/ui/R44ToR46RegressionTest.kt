package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * R44 / R45 / R46 回归：
 * - R44：左栏焦点移动即切栏目且全屏唯一焦点；选中的 selected 语义只一项（设置项 R79 起改为 OK 确认）；
 * - R67：趋势/筛选页改为紧凑一行汇总 + 焦点移入就地展开（取代 R58 常驻双栏），
 *   移动即生效，无需 OK 展开/收起/完成；
 * - R46：地区选项展示中文/本地化标签（华语区/美加…），不再是 huayu / region_huayu 原始码。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class R44ToR46RegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private fun dpad(code: Int) {
        val ev = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)
        rule.onRoot().performKeyPress(androidx.compose.ui.input.key.KeyEvent(ev))
        rule.onRoot().performKeyPress(
            androidx.compose.ui.input.key.KeyEvent(
                android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)
            )
        )
        rule.waitForIdle()
    }

    @Test
    fun leftRailFocusMoveSwitchesTabWithoutOk() {
        var current by mutableStateOf(RailTab.Trend)
        val railReq = FocusRequester()
        val contentReq = FocusRequester()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                LeftRail(
                    currentTab = current,
                    onTab = { current = it },
                    railRequester = railReq,
                    contentRequester = contentReq,
                )
            }
        }
        rule.runOnIdle { runCatching { railReq.requestFocus() } }
        rule.waitForIdle()
        assertEquals(RailTab.Trend, current)

        rule.onNodeWithTag("rail_Discover").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals("焦点移动到左栏「筛选」即切换栏目，无需按 OK", RailTab.Discover, current)
        rule.onNodeWithTag("rail_Discover")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithTag("rail_Trend")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
        assertEquals(
            "任何时刻全屏只应有一个焦点节点",
            1,
            rule.onAllNodes(isFocused()).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun trendFilterCompactBarUsesLocalizedLabelsAndFocusSelects() {
        val vm = MainViewModel().apply {
            skipNetworkForTest = true
            setUiLang("zh")
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                TrendScreen(vm = vm, onOpenDetail = {})
            }
        }
        rule.waitForIdle()
        // M9：默认一行四个胶囊「类型 / 地区 / 热播·榜单切换 / 排序」，不列出任何选项
        rule.onNodeWithTag("filter_summary_type").assertExists()
        rule.onNodeWithTag("filter_summary_region").assertExists()
        rule.onNodeWithTag("filter_summary_board_kind").assertExists()
        rule.onNodeWithTag("filter_summary_sort").assertExists()
        rule.onAllNodesWithText("华语区").assertCountEquals(0)

        // 焦点移入「地区：」→ 浮层下拉展开，焦点自动落当前值「全部」（首落点不误触发）
        rule.onNodeWithTag("filter_summary_region").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_region").assertExists()
        rule.onNodeWithTag("filter_region_opt_all").assertIsFocused()
        rule.onNodeWithText("华语区").assertExists()
        rule.onNodeWithText("美加").assertExists()
        rule.onNodeWithText("欧洲").assertExists()
        rule.onAllNodesWithText("region_huayu").assertCountEquals(0)
        // F1：遥控器 → 只移动焦点到「华语区」，不选中、不收起，可继续移动到更远选项
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithText("华语区").assertExists()
        rule.onNodeWithTag("filter_dropdown_region").assertExists()
        // 按 OK 确认才提交并收起浮层、还焦触发胶囊
        rule.onNodeWithTag("filter_region_opt_huayu").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_region").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_region").assertIsFocused()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h720dp")
    fun discoverFilterSevenCapsulesUseDropdown() {
        val vm = MainViewModel().apply {
            skipNetworkForTest = true
            setUiLang("zh")
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                DiscoverScreen(vm = vm, onOpenDetail = {})
            }
        }
        rule.waitForIdle()
        // M10：七胶囊一行平铺（类型/题材/地区/语言/年代/评分/排序），排序最后，无「更多筛选」
        listOf("type", "genre", "region", "lang", "year", "score", "sort").forEach {
            rule.onNodeWithTag("filter_summary_$it").assertExists()
        }
        rule.onAllNodesWithText("更多筛选").assertCountEquals(0)
        rule.onAllNodesWithText("华语区").assertCountEquals(0)

        // 焦点移入「地区：」→ 统一浮层下拉，方向键只移动焦点不提交，OK 确认才选中并收起
        rule.onNodeWithTag("filter_summary_region").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_region").assertExists()
        rule.onNodeWithTag("filter_region_opt_").assertIsFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithTag("filter_region_opt_huayu").assertIsFocused()
        rule.onNodeWithTag("filter_dropdown_region").assertExists()
        rule.onNodeWithTag("filter_region_opt_huayu").performClick()
        rule.waitForIdle()
        // 2.62-7：地区为多选维度，点击后保持展开，无独立「完成」键，点触发胶囊收起并还焦
        rule.onNodeWithTag("filter_dropdown_region").assertExists()
        rule.onAllNodesWithTag("filter_done_region").assertCountEquals(0)
        rule.onNodeWithTag("filter_back_hint").assertExists()
        rule.onNodeWithTag("filter_summary_region").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_region").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_region").assertIsFocused()
        rule.onNodeWithText("华语区", substring = true).assertExists()
    }

    @Test
    fun meSettingsFontSizeAppliesOnlyOnConfirm() {
        val vm = MainViewModel().apply {
            skipNetworkForTest = true
            setUiLang("zh")
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MeScreen(
                    vm = vm,
                    auth = AuthState(),
                    onBack = {},
                    onChangePassword = {},
                    onOpenInfo = {},
                    onScanLogin = {},
                    onPasswordLogin = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("设置").performClick()
        rule.waitForIdle()
        // R79（v2.64）：字号改为设置类可选项 —— 焦点移入只改焦点态，按 OK（点击确认）才生效
        rule.onNodeWithText("大").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals("R79 焦点移入不得改字号", "standard", vm.fontSizeKey.value)
        rule.onNodeWithText("大").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("R79 OK 确认后才改字号", "large", vm.fontSizeKey.value)
    }
}
