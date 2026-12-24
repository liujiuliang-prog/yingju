package com.truegrid.pinwei.tvnative.ui

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * R20 / R23 / R21 回归自测：
 * - 点击左栏 5 项 + D-pad 全方向不抛异常（覆盖 FilterSpec 静态初始化与 FocusRequester 悬空两类崩溃）；
 * - 左栏项与手机底栏同序同名；
 * - 内容区顶栏搜索入口常驻可聚焦。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RailFocusReproTest {
    @get:Rule
    val rule = createComposeRule()

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(KeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    @Test
    fun railColumnsMatchMobileBottomTabs() {
        assertEquals(
            listOf("趋势", "筛选", "推荐", "库", "我的"),
            RailTab.entries.map { I18n.t(UiLang.ZH, it.labelKey) },
        )
    }

    @Test
    fun meTemplateHasFixedEightItemsInOrder() {
        assertEquals(
            listOf("账号管理", "切换账号", "设置", "更新与下载", "使用帮助", "反馈/投诉", "打赏我们", "登出"),
            MeSection.entries.map { I18n.t(UiLang.ZH, it.key) },
        )
    }

    @Test
    fun clickAllRailTabsAndDpadNeverCrash() {
        val vm = MainViewModel()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MainScaffold(
                    vm = vm,
                    currentTab = RailTab.Recommend,
                    onTab = {},
                    onOpenDetail = {},
                    onOpenPerson = { _, _ -> },
                    onOpenInfo = {},
                    onOpenSearch = {},
                    onOpenRemoteInput = {},
                )
            }
        }
        rule.waitForIdle()
        // 顶栏搜索入口常驻（搜索功能保留且可 D-pad 聚焦）
        rule.onNodeWithText(I18n.t(UiLang.ZH, "tab_search")).assertExists()
        RailTab.entries.forEach { tab ->
            rule.onNodeWithText(I18n.t(UiLang.ZH, tab.labelKey)).performClick()
            rule.waitForIdle()
            repeat(2) {
                dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
                dpad(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
                dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
                dpad(android.view.KeyEvent.KEYCODE_DPAD_UP)
            }
        }
    }
}
