package com.truegrid.pinwei.tvnative.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 输入链保护项回归（liu 8287455864 / 8287238210）：
 * 2.65.5 自造的 dispatchTouchEvent / isRemoteKeySource / handleTvClick(pendingFocus) 一律不许再引入，
 * 鼠标行为逐行恢复并锁定为 2.62.0(70) 已验收版本：两段式点击、8px/100ms Deadzone、
 * 根仲裁、PointerIcon 仲裁、右键返回；本包只处理遥控器侧根因，不重写鼠标语义。
 */
class MouseGlobalRecoveryRegressionTest {

    @Test
    fun customInputArbitrationIsNeverReintroduced() {
        val input = java.io.File("src/main/java/com/truegrid/pinwei/tvnative/ui/TvInput.kt").readText()
        val activity = java.io.File("src/main/java/com/truegrid/pinwei/tvnative/MainActivity.kt").readText()
        assertFalse("禁止自造 dispatchTouchEvent 抢事件", activity.contains("override fun dispatchTouchEvent"))
        assertFalse("禁止自造 source 过滤", input.contains("fun isRemoteKeySource"))
        assertFalse("禁止自造 handleTvClick", input.contains("fun handleTvClick"))
        assertFalse("禁止 pendingFocus 补丁", input.contains("pendingFocus"))
        assertTrue("保留 2.62.0 已验收默认两段式点击（菜单类按语义开启 singleClick）",
            input.contains("if (pointerMode && !focused && !singleClick)") &&
                input.contains("singleClick: Boolean = false"))
        assertTrue("保留 8px/100ms 飞鼠 Deadzone", input.contains("class PointerDeadzone"))
        assertTrue("保留根仲裁器", input.contains("fun Modifier.tvInputModeArbitrator"))
        assertTrue("保留 PointerIcon 仲裁", activity.contains("PointerIcon.TYPE_NULL"))
        assertTrue("保留 Hover 不抢焦的 View 上报", activity.contains("MotionEvent.ACTION_HOVER_MOVE"))
    }
}
