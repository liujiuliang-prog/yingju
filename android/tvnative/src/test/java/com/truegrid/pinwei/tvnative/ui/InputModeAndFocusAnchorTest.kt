package com.truegrid.pinwei.tvnative.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 《TV 端应用输入交互与焦点管理规范》3.1 / 3.2 / 3.3 + 铁律二回归：
 * - 3.1 输入模式仲裁键码集合（方向键/OK/返回/标准键盘，排除音量与媒体键）
 * - 3.2 飞鼠 Deadzone 防抖（1~3px 微抖不打断遥控器；>8px 或窗口内累计越阈才切 Pointer）
 * - 铁律二 Dpad 点击未聚焦控件时同一次完成 Focus 迁移 + Click；
 *   Pointer（鼠标/空鼠）首次左键只迁移焦点，再次左键才执行；两者各自都能独立操作
 * - 3.3 弹窗焦点记忆与精准还焦、底层按键屏蔽
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class InputModeAndFocusAnchorTest {
    @get:Rule
    val rule = createComposeRule()

    private fun dpad(code: Int) {
        rule.onNodeWithTag("root").performKeyPress(KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, code)))
        rule.onNodeWithTag("root").performKeyPress(KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    @Test
    fun dpadInputKeysCoverNavigationBackAndKeyboardButNotSystemKeys() {
        assertTrue(isDpadInputKey(AndroidKeyEvent.KEYCODE_DPAD_UP))
        assertTrue(isDpadInputKey(AndroidKeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(isDpadInputKey(AndroidKeyEvent.KEYCODE_ENTER))
        assertTrue(isDpadInputKey(AndroidKeyEvent.KEYCODE_BACK))
        assertTrue(isDpadInputKey(AndroidKeyEvent.KEYCODE_ESCAPE))
        assertTrue(isDpadInputKey(AndroidKeyEvent.KEYCODE_A))
        assertTrue(isDpadInputKey(AndroidKeyEvent.KEYCODE_TAB))
        assertFalse(isDpadInputKey(AndroidKeyEvent.KEYCODE_VOLUME_UP))
        assertFalse(isDpadInputKey(AndroidKeyEvent.KEYCODE_VOLUME_DOWN))
        assertFalse(isDpadInputKey(AndroidKeyEvent.KEYCODE_MEDIA_PLAY))
        assertFalse(isDpadInputKey(AndroidKeyEvent.KEYCODE_UNKNOWN))
    }

    @Test
    fun deadzoneIgnoresAirMouseMicroJitterAndPassesRealMovement() {
        val zone = PointerDeadzone()
        // 静置飞鼠 1~3px 抖动跨多个采样点，均不得触发
        assertFalse(zone.onPointerMove(100f, 100f, 1000L))
        assertFalse(zone.onPointerMove(102f, 101f, 1010L))
        assertFalse(zone.onPointerMove(101f, 103f, 1020L))
        assertFalse(zone.onPointerMove(103f, 102f, 1030L))
        // 窗口内累计位移达到 8px → 有效位移
        assertTrue(zone.onPointerMove(107f, 105f, 1040L))
        // 切换 DPAD 后重置基准，下一次微抖仍被过滤
        zone.reset()
        assertFalse(zone.onPointerMove(200f, 200f, 2000L))
        assertFalse(zone.onPointerMove(202f, 200f, 2010L))
        // 单次连续位移 > 8px 直接生效
        assertTrue(zone.onPointerMove(215f, 200f, 2020L))
    }

    @Test
    fun deadzoneSlowDriftDoesNotAccumulateAcrossWindows() {
        val zone = PointerDeadzone()
        assertFalse(zone.onPointerMove(0f, 0f, 0L))
        assertFalse(zone.onPointerMove(4f, 0f, 60L))
        // 超过 100ms 窗口仍未越阈 → 重设锚点，慢速漂移不算有效移动
        assertFalse(zone.onPointerMove(8f, 0f, 150L))
        assertFalse(zone.onPointerMove(12f, 0f, 210L))
    }

    @Test
    fun viewModelSwitchesToPointerOnlyAfterEffectiveMovement() {
        val vm = MainViewModel()
        assertEquals(TvInputMode.Dpad, vm.inputMode.value)
        assertFalse(vm.reportPointerMove(10f, 10f, 1000L))
        assertFalse(vm.reportPointerMove(12f, 11f, 1010L))
        assertEquals(TvInputMode.Dpad, vm.inputMode.value)
        assertTrue(vm.reportPointerMove(22f, 11f, 1020L))
        assertEquals(TvInputMode.Pointer, vm.inputMode.value)
        vm.setInputMode(TvInputMode.Dpad)
        assertEquals(TvInputMode.Dpad, vm.inputMode.value)
    }

    @Test
    fun clickOnUnfocusedControlMovesFocusAndDpadContinuesFromThere() {
        var clicksA = 0
        var clicksB = 0
        rule.setContent {
            val store = rememberAnchorStoreForTest()
            CompositionLocalProvider(LocalTvFocusAnchor provides store) {
                Row(Modifier.testTag("root")) {
                    Box(
                        Modifier
                            .size(80.dp)
                            .testTag("btn_a")
                            .clickableTvRequester { clicksA++ },
                    )
                    Box(
                        Modifier
                            .size(80.dp)
                            .testTag("btn_b")
                            .clickableTvRequester { clicksB++ },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("btn_a").performClick()
        rule.waitForIdle()
        assertEquals(1, clicksA)
        rule.onNodeWithTag("btn_a").assertIsFocused()

        // 点击未聚焦的 B：同一次点击完成焦点迁移 + 业务响应，不产生双焦点
        rule.onNodeWithTag("btn_b").performClick()
        rule.waitForIdle()
        assertEquals(1, clicksB)
        rule.onNodeWithTag("btn_b").assertIsFocused()
        assertEquals(
            1,
            rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().size,
        )

        // 方向键从最后点击处继续寻址，而非回到 A
        dpad(AndroidKeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNodeWithTag("btn_a").assertIsFocused()
    }

    @Test
    fun pointerModeFirstClickFocusesSecondClickExecutes() {
        var clicksA = 0
        var clicksB = 0
        rule.setContent {
            val store = rememberAnchorStoreForTest()
            CompositionLocalProvider(
                LocalTvFocusAnchor provides store,
                LocalTvInputMode provides TvInputMode.Pointer,
            ) {
                Row(Modifier.testTag("root")) {
                    Box(
                        Modifier
                            .size(80.dp)
                            .testTag("btn_a")
                            .clickableTvRequester { clicksA++ },
                    )
                    Box(
                        Modifier
                            .size(80.dp)
                            .testTag("btn_b")
                            .clickableTvRequester { clicksB++ },
                    )
                }
            }
        }
        rule.waitForIdle()
        // 首次左键：只迁移唯一焦点，不执行
        rule.onNodeWithTag("btn_a").performClick()
        rule.waitForIdle()
        assertEquals(0, clicksA)
        rule.onNodeWithTag("btn_a").assertIsFocused()
        // 再次左键才是确认
        rule.onNodeWithTag("btn_a").performClick()
        rule.waitForIdle()
        assertEquals(1, clicksA)

        // 点未聚焦的 B：首次同样只落焦，不执行
        rule.onNodeWithTag("btn_b").performClick()
        rule.waitForIdle()
        assertEquals(0, clicksB)
        rule.onNodeWithTag("btn_b").assertIsFocused()
        rule.onNodeWithTag("btn_b").performClick()
        rule.waitForIdle()
        assertEquals(1, clicksB)
        assertEquals(
            1,
            rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun tvButtonClickAnchorsFocusAndTriggersOnce() {
        var clicksB = 0
        rule.setContent {
            val store = rememberAnchorStoreForTest()
            CompositionLocalProvider(LocalTvFocusAnchor provides store) {
                Row(Modifier.testTag("root")) {
                    TvButton("A", modifier = Modifier.testTag("tv_a"), onClick = {})
                    TvButton("B", modifier = Modifier.testTag("tv_b"), onClick = { clicksB++ })
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("tv_a").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("tv_b").performClick()
        rule.waitForIdle()
        assertEquals(1, clicksB)
        rule.onNodeWithTag("tv_b").assertIsFocused()
        assertEquals(
            1,
            rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun dialogRestoresFocusToTriggerControlAndBlocksUnderlyingKeys() {
        val store = TvFocusAnchorStore()
        val trigger = FocusRequester()
        val dialogYes = FocusRequester()
        var dialogOpen by mutableStateOf(false)
        var blockedKeys = 0

        rule.setContent {
            CompositionLocalProvider(LocalTvFocusAnchor provides store) {
                Box(
                    Modifier
                        .testTag("root")
                        .onPreviewKeyEvent {
                            if (dialogOpen && it.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
                                it.nativeKeyEvent.keyCode != AndroidKeyEvent.KEYCODE_BACK
                            ) {
                                blockedKeys++
                                return@onPreviewKeyEvent true
                            }
                            false
                        },
                ) {
                    Box(
                        Modifier
                            .size(80.dp)
                            .testTag("trigger")
                            .focusRequester(trigger)
                            .clickableTvRequester { dialogOpen = true },
                    )
                    if (dialogOpen) {
                        LaunchedEffect(Unit) { anchorFocus(dialogYes, attempts = 5, intervalMs = 10L) }
                        Box(
                            Modifier
                                .size(80.dp)
                                .testTag("dialog_yes")
                                .focusRequester(dialogYes)
                                .clickableTvRequester { dialogOpen = false },
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("trigger").performClick()
        rule.waitForIdle()
        // 打开弹窗时记录触发控件，并把焦点锁入弹窗默认按钮
        store.openDialog()
        rule.onNodeWithTag("dialog_yes").assertIsFocused()

        // 弹窗期间底层 D-Pad 键被屏蔽，焦点不穿透
        dpad(AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("弹窗期间底层方向键应被屏蔽", blockedKeys > 0)
        assertEquals(1, blockedKeys)
        rule.onNodeWithTag("dialog_yes").assertIsFocused()

        // 关闭弹窗后精准还焦给触发控件
        rule.onNodeWithTag("dialog_yes").performClick()
        rule.waitForIdle()
        val anchor = store.closeDialog()
        org.junit.Assert.assertNotNull("关闭弹窗应返回触发控件锚点", anchor)
        rule.runOnIdle { runCatching { anchor!!.requestFocus() } }
        rule.waitForIdle()
        rule.onNodeWithTag("trigger").assertIsFocused()
        assertNull(store.closeDialog())
    }

    @Test
    fun pointerTwoStageAppliesUniformlyToEveryControl() {
        // liu 8255248125：撤销 singleClick 例外，所有控件（含顶栏胶囊）一律两段式
        var normalClicks = 0
        var topBarClicks = 0
        rule.setContent {
            CompositionLocalProvider(
                LocalTvFocusAnchor provides rememberAnchorStoreForTest(),
                LocalTvInputMode provides TvInputMode.Pointer,
            ) {
                Row(Modifier.testTag("root")) {
                    Box(
                        Modifier
                            .size(80.dp)
                            .testTag("two_step")
                            .clickableTvRequester { normalClicks++ },
                    )
                    Box(
                        Modifier
                            .size(80.dp)
                            .testTag("top_bar_chip")
                            .clickableTvRequester { topBarClicks++ },
                    )
                }
            }
        }
        rule.waitForIdle()
        // 顶栏胶囊同样两段式：首次左键只移焦，再次左键才执行
        rule.onNodeWithTag("top_bar_chip").performClick()
        rule.waitForIdle()
        assertEquals(0, topBarClicks)
        rule.onNodeWithTag("top_bar_chip").assertIsFocused()
        rule.onNodeWithTag("top_bar_chip").performClick()
        rule.waitForIdle()
        assertEquals(1, topBarClicks)

        // 普通控件同样两段式：首次左键只移焦，再次左键才确认
        rule.onNodeWithTag("two_step").performClick()
        rule.waitForIdle()
        assertEquals(0, normalClicks)
        rule.onNodeWithTag("two_step").assertIsFocused()
        rule.onNodeWithTag("two_step").performClick()
        rule.waitForIdle()
        assertEquals(1, normalClicks)
    }

    @Composable
    private fun rememberAnchorStoreForTest(): TvFocusAnchorStore =
        androidx.compose.runtime.remember { TvFocusAnchorStore() }
}
