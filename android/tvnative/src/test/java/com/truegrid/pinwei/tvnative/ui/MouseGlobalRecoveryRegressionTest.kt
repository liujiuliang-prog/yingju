package com.truegrid.pinwei.tvnative.ui

import android.view.InputDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全局鼠标/飞鼠失灵回归：
 * - 来自鼠标/触摸板/手写笔的 KeyEvent 不得把输入模式拉回 Dpad（否则光标 TYPE_NULL 被隐藏）；
 * - Pointer 模式下若首次左键焦点迁移抛异常（弹窗/覆盖层锁焦），必须降级直接执行 onClick，不能「点死」。
 */
class MouseGlobalRecoveryRegressionTest {

    @Test
    fun pointerSourcedKeysNeverForceDpadMode() {
        assertTrue(isRemoteKeySource(0))
        assertTrue(isRemoteKeySource(InputDevice.SOURCE_DPAD))
        assertTrue(isRemoteKeySource(InputDevice.SOURCE_KEYBOARD))
        assertFalse(isRemoteKeySource(InputDevice.SOURCE_MOUSE))
        assertFalse(isRemoteKeySource(InputDevice.SOURCE_MOUSE_RELATIVE))
        assertFalse(isRemoteKeySource(InputDevice.SOURCE_TOUCHPAD))
        assertFalse(isRemoteKeySource(InputDevice.SOURCE_STYLUS))
        assertFalse(isRemoteKeySource(InputDevice.SOURCE_MOUSE or InputDevice.SOURCE_KEYBOARD))
    }

    @Test
    fun pointerClickFallsBackWhenFocusRequestThrows() {
        var clicks = 0
        val moved = handleTvClick(
            pointerMode = true,
            focused = false,
            pendingFocus = false,
            requestFocus = { throw IllegalStateException("focus locked by dialog") },
            onClick = { clicks++ },
        )
        assertFalse(moved)
        assertEquals("焦点迁移失败时鼠标点击必须降级生效，不能全局点死", 1, clicks)
    }

    @Test
    fun pointerTwoStageAndDpadSingleClickAreUnchanged() {
        var clicks = 0
        assertTrue(handleTvClick(true, false, false, { true }, { clicks++ }))
        assertEquals(0, clicks)
        assertFalse(handleTvClick(true, true, false, { true }, { clicks++ }))
        assertEquals(1, clicks)
        // 重组尚未完成时的连点：pendingFocus 为 true，第二次点击直接确认
        assertFalse(handleTvClick(true, false, true, { true }, { clicks++ }))
        assertEquals(2, clicks)
        // Dpad 模式：单击即确认
        assertFalse(handleTvClick(false, false, false, { true }, { clicks++ }))
        assertEquals(3, clicks)
    }
}
