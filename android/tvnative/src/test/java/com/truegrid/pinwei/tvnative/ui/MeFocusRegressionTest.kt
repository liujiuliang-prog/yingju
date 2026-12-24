package com.truegrid.pinwei.tvnative.ui

import android.view.KeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * R39 / R41 焦点与视觉语义回归：
 * - 进入「我的」焦点锚定在「返回」，且全屏同一时刻只有一个焦点节点（无双焦点/伪焦点）；
 * - 方向键在 9 项一级菜单移动时「焦点移动即生效」，二级内容自动切到对应栏目，无需按 OK 确认；
 * - 选中语义（selected）随所在栏目变化，仅一项为 true；
 *   R44 起二级选项按钮（语言/字号/主题等）也带 selected 语义，故此处按一级菜单范围断言。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MeFocusRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private fun labels(nodes: List<androidx.compose.ui.semantics.SemanticsNode>): List<String> =
        nodes.map { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.joinToString("/") { it.text } ?: "?"
        }

    private fun focusedLabels(): List<String> = labels(rule.onAllNodes(isFocused()).fetchSemanticsNodes())

    private fun selectedLabels(): List<String> =
        labels(rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).fetchSemanticsNodes())

    private val menuLabels = setOf(
        "返回", "账号管理", "切换账号", "设置", "更新与下载", "应用说明", "使用帮助", "反馈/投诉", "打赏我们", "登出",
    )

    /** 只取一级菜单里的 selected（R44：字号/主题/语言等选项按钮也带 selected 语义） */
    private fun selectedMenuLabels(): List<String> = selectedLabels().filter { it in menuLabels }

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    private fun setMe(): MainViewModel {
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
        return vm
    }

    @Test
    fun entryFocusAnchorsBackWithSingleFocusNode() {
        setMe()
        assertEquals(listOf("返回"), focusedLabels())
    }

    @Test
    fun dpadDownAutoSwitchesSectionWithoutOk() {
        setMe()
        // 返回 → 账号管理（默认栏目）
        dpad(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(listOf("账号管理"), focusedLabels())
        rule.onNodeWithText("扫码登录").assertExists()

        // 焦点移到「切换账号」即自动切换二级内容，无需 OK 确认
        dpad(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(listOf("切换账号"), focusedLabels())
        rule.onNodeWithText("本机留底账户名与安全凭据，点选即静默登录；密码不明文存本机").assertExists()
        assertEquals(listOf("切换账号"), selectedMenuLabels())

        // 继续下移到「设置」，二级内容同步切换
        dpad(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(listOf("设置"), focusedLabels())
        rule.onNodeWithText("字体大小").assertExists()
        assertEquals(listOf("设置"), selectedMenuLabels())
    }

    @Test
    fun dpadUpFromFirstMenuReturnsToBack() {
        setMe()
        dpad(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(listOf("账号管理"), focusedLabels())
        dpad(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals(listOf("返回"), focusedLabels())
        assertEquals(listOf("账号管理"), selectedMenuLabels())
    }

    @Test
    fun dpadRightEntersSecondaryContent() {
        setMe()
        dpad(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(listOf("账号管理"), focusedLabels())
        dpad(KeyEvent.KEYCODE_DPAD_RIGHT)
        // 游客态账号管理首焦点为「扫码登录」
        assertEquals(listOf("扫码登录"), focusedLabels())
    }

    @Test
    fun updateSectionShowsVisibleResultAfterCheck() {
        val vm = setMe()
        // 预置「检查更新失败」状态：在更新与下载页必须给出可见失败原因而非静默
        vm.seedUpdateForTest(UpdateState(checking = false, error = "网络不可用"))
        rule.onNodeWithText("更新与下载").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        // 焦点移到该栏即切换内容（R41）
        assertEquals(listOf("更新与下载"), focusedLabels())
        rule.onNodeWithText("检查更新失败：网络不可用").assertExists()
    }
}
