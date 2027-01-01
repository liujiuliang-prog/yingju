package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * LIU 2.54-17 P0 焦点根因 A/B/C 回归：
 * - 根因 A：禁止 1dp 不可见焦点锚点 + 一次性盲移 moveFocus(Down)，
 *   覆盖层自身锚定首个可见可聚焦控件（Detail → MarkSection「喜欢吗」、Person → 返回）。
 * - 根因 B：Home 冷启动首帧锚定左栏当前项（默认「趋势」）。
 * - 根因 C：dialogOpen / overlayOpen 状态化 + Home 按键屏蔽动态读取，杜绝粘滞吞键。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Two54P0FocusRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun homeShouldBlockKeysOnlyForOverlayDialogOrInlineDialog() {
        assertFalse(homeShouldBlockKeys(false, false, false))
        assertTrue(homeShouldBlockKeys(true, false, false))
        assertTrue(homeShouldBlockKeys(false, true, false))
        assertTrue(homeShouldBlockKeys(false, false, true))
        assertTrue(homeShouldBlockKeys(true, true, true))
    }

    @Test
    fun focusAnchorStoreExposesStateAndReturnsDialogAnchor() {
        val store = TvFocusAnchorStore()
        val anchor = FocusRequester()
        assertFalse(store.dialogOpen)
        assertFalse(store.overlayOpen)

        store.rememberAnchor(anchor)
        store.openDialog()
        assertTrue(store.dialogOpen)
        assertTrue(store.currentAnchor() === anchor)

        // 覆盖层打开期间冻结 lastAnchor 更新
        store.closeDialog()
        store.overlayOpen = true
        store.rememberAnchor(FocusRequester())
        assertTrue(store.currentAnchor() === anchor)
        store.overlayOpen = false

        store.rememberAnchor(anchor)
        store.openDialog()
        assertTrue(store.closeDialog() === anchor)
        assertFalse(store.dialogOpen)
    }

    @Test
    fun anchorFocusHasRequestedCapAndFocusedGuardNoBlindRegrab() {
        // 根因 A 配套：anchorFocus 成功请求最多补 3 次即停、且带 isFocused 提前返回——
        // 杜绝默认 isFocused={false} 时持续数百毫秒反复抢走用户已移走的焦点（Robolectric 下
        // 协程+帧时钟混用存在时序竞争，故此处以源码契约断言守护，行为级覆盖在 InputModeAndFocusAnchorTest）。
        val src = File("src/main/java/com/truegrid/pinwei/tvnative/ui/TvInput.kt").readText()
        assertTrue(src.contains("var requested = 0"))
        assertTrue(src.contains("if (requested >= 3 || isFocused()) return"))
        assertTrue(src.contains("if (isFocused()) return"))
    }

    @Test
    fun mainActivityHasNoInvisibleEntryAnchorOrBlindMoveFocus() {
        val code = File("src/main/java/com/truegrid/pinwei/tvnative/MainActivity.kt")
            .readText()
            .lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        assertFalse(code.contains("entryRequester"))
        assertFalse(code.contains("moveFocus(FocusDirection.Down)"))
        assertTrue(code.contains("homeShouldBlockKeys(overlayActive, dialogActive, focusAnchorStore.dialogOpen)"))
    }

    @Test
    fun homeAndDetailAndPersonAnchorToVisibleControls() {
        val scaffold = File("src/main/java/com/truegrid/pinwei/tvnative/ui/MainScaffold.kt").readText()
        assertTrue(scaffold.contains("anchorFocus(railRequester, isFocused = { railHasFocus }"))

        val detail = File("src/main/java/com/truegrid/pinwei/tvnative/ui/DetailScreen.kt").readText()
        assertTrue(detail.contains("initialFocus = true"))

        val mark = File("src/main/java/com/truegrid/pinwei/tvnative/ui/MarkSection.kt").readText()
        assertTrue(mark.contains("anchorFocus(likeReq, isFocused = { likeFocused.value }"))
        assertFalse(mark.contains("repeat(4)"))

        val person = File("src/main/java/com/truegrid/pinwei/tvnative/ui/PersonDetailScreen.kt").readText()
        assertTrue(person.contains("anchorFocus(backReq, isFocused = { backFocused.value }"))
    }

    @Test
    fun overlayAndDialogStatesAreComposeState() {
        val src = File("src/main/java/com/truegrid/pinwei/tvnative/ui/TvInput.kt").readText()
        assertTrue(src.contains("private var _dialogOpen by mutableStateOf(false)"))
        assertTrue(src.contains("private var _overlayOpen by mutableStateOf(false)"))
    }
}
