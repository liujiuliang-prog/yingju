package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
 * - R44：左栏焦点移动即切栏目且全屏唯一焦点；选中的 selected 语义只一项；设置项焦点移入即生效；
 * - R45：趋势/筛选页默认收起为一行汇总，点开下拉才展开选项，选完可收起、可清空；
 * - R46：趋势页地区下拉展示中文/本地化标签（华语区/美加…），不再是 huayu / region_huayu 原始码。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class R44ToR46RegressionTest {
    @get:Rule
    val rule = createComposeRule()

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
    fun trendRegionDropdownUsesLocalizedLabelsInsteadOfRawCodes() {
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
        // R45：收起态只留一行汇总，选项不铺开
        rule.onAllNodesWithText("华语区").assertCountEquals(0)
        rule.onAllNodesWithText("huayu").assertCountEquals(0)
        rule.onNodeWithText("地区：", substring = true).assertExists()

        rule.onNodeWithText("地区：", substring = true).performClick()
        rule.waitForIdle()
        // R46：展开后是本地化中文标签，无原始枚举码
        rule.onNodeWithText("华语区").assertExists()
        rule.onNodeWithText("美加").assertExists()
        rule.onNodeWithText("欧洲").assertExists()
        rule.onAllNodesWithText("huayu").assertCountEquals(0)
        rule.onAllNodesWithText("region_huayu").assertCountEquals(0)
        // 单选焦点移入即选中（R44），无需 OK
        rule.onNodeWithText("华语区").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        // 单选焦点移入即选中：选项节点自身变为 selected 且持有唯一焦点（汇总行文本同步为「华语区」）
        rule.onNode(hasText("华语区") and isFocused())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @Test
    fun discoverFilterCollapsesToOneLineAndDropdownSelectsThenCollapses() {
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
        // R45：默认收起，不铺满多行选项
        rule.onAllNodesWithText("华语区").assertCountEquals(0)
        rule.onAllNodesWithText("日本").assertCountEquals(0)
        rule.onNodeWithText("地区：", substring = true).assertExists()

        rule.onNodeWithText("地区：", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("华语区").assertExists()
        rule.onNodeWithText("日本").assertExists()

        // 多选：点选华语区 → 选中语义；按「完成」收起，汇总保留已选并提供清空
        rule.onNodeWithText("华语区").performClick()
        rule.waitForIdle()
        rule.onNode(hasText("华语区") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            .assertExists()
        rule.onNodeWithText("完成").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("日本").assertCountEquals(0)
        rule.onAllNodesWithText("华语区").assertCountEquals(1)
        rule.onNodeWithText("清空").assertExists()

        rule.onNodeWithText("清空").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("华语区").assertCountEquals(0)
        rule.onNodeWithText("地区：", substring = true).assertExists()
    }

    @Test
    fun meSettingsFontSizeAppliesOnFocusWithoutOk() {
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
        rule.onNodeWithText("大").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals("字号档位焦点移入即生效，无需 OK", "large", vm.fontSizeKey.value)
    }
}
