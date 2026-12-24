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
 * - R44：左栏焦点移动即切栏目且全屏唯一焦点；选中的 selected 语义只一项；设置项焦点移入即生效；
 * - R58：趋势/筛选页改为遥控器专用双栏菜单区（左栏维度移动即切换右栏，右栏选项移动即选中），
 *   默认精简，无需 OK 展开/收起/完成；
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
    fun trendFilterTwoPaneUsesLocalizedLabelsAndFocusSelects() {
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
        // R58：左栏维度精简为「类型 / 地区 / 排序」，默认右栏显示当前维度（类型）选项
        rule.onNodeWithText("类型：", substring = true).assertExists()
        rule.onNodeWithText("地区：", substring = true).assertExists()
        rule.onNodeWithText("排序：", substring = true).assertExists()
        rule.onAllNodesWithText("huayu").assertCountEquals(0)

        // 焦点移到「地区：」即在右栏直接显示本地化地区选项（R44/R58，无需 OK 展开）
        rule.onNodeWithText("地区：", substring = true).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithText("华语区").assertExists()
        rule.onNodeWithText("美加").assertExists()
        rule.onNodeWithText("欧洲").assertExists()
        rule.onAllNodesWithText("huayu").assertCountEquals(0)
        rule.onAllNodesWithText("region_huayu").assertCountEquals(0)
        // R58 真实遥控器路径：→ 进入右栏首落点（已选项不误改），↓ 移到「华语区」即选中，无需 OK
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        rule.onNode(hasText("华语区") and isFocused())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @Test
    fun discoverFilterTwoPaneIsCompactAndMoreExpandsOnFocus() {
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
        // R58：默认仅 3 个维度 + 「更多筛选」，不铺开全部选项
        rule.onNodeWithText("类型：", substring = true).assertExists()
        rule.onNodeWithText("排序：", substring = true).assertExists()
        rule.onNodeWithText("地区：", substring = true).assertExists()
        rule.onNodeWithText("更多筛选：", substring = true).assertExists()
        rule.onAllNodesWithText("华语区").assertCountEquals(0)
        rule.onAllNodesWithText("题材（交集）").assertCountEquals(0)

        // 焦点扫到「更多筛选」即就地展开语言/题材/年代/评分，无需 OK
        rule.onNodeWithText("更多筛选：", substring = true).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithText("语言：", substring = true).assertExists()
        rule.onNodeWithText("题材（交集）：", substring = true).assertExists()
        rule.onNodeWithText("年代：", substring = true).assertExists()
        rule.onNodeWithText("评分：", substring = true).assertExists()

        // 焦点移到「地区：」→ 右栏多选移动即生效；「全部」清空
        rule.onNodeWithText("地区：", substring = true).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithText("华语区").assertExists()
        rule.onNodeWithText("日本").assertExists()
        // D-pad → 进入右栏、↓ 移到「华语区」即多选生效，无需 OK / 完成
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        rule.onNode(hasText("华语区") and isFocused())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        // ↑ 回到「全部」即清空该维度，汇总行与选项均不再选中「华语区」
        dpad(android.view.KeyEvent.KEYCODE_DPAD_UP)
        rule.onNodeWithText("地区：", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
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
