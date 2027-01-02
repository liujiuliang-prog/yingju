package com.truegrid.pinwei.tvnative.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * L1 纵栏 / L2 横栏 / L3 浮层：确定性网格、最小路径换行、零斜跳与三级统一契约回归。
 */
class MenuGridAndHierarchyRegressionTest {

    private fun src(rel: String): String =
        File("src/main/java/com/truegrid/pinwei/tvnative/$rel").readText()

    @Test
    fun bestColumnsMinimizesStepsAndAvoidsOrphanLastRow() {
        // 20 项题材 → 5 列 × 4 行满行，最大 7 步
        assertEquals(5, MenuGrid.bestColumns(20, 7))
        assertEquals(4, MenuGrid.rowCount(20, 5))
        // 15 项年代 → 5 列 × 3 行满行，最大 6 步
        assertEquals(5, MenuGrid.bestColumns(15, 7))
        assertEquals(3, MenuGrid.rowCount(15, 5))
        // 9 项 → 3×3 满行（最短路径 4 步），而非 8+1 末行孤项
        assertEquals(3, MenuGrid.bestColumns(9, 8))
        assertEquals(3, MenuGrid.rowCount(9, 3))
        assertEquals(8, MenuGrid.indexAt(2, 2, 3, 9)!!)
        // 4 项按最小步数排 2×2（2 步）优于 1×4（3 步）
        assertEquals(2, MenuGrid.bestColumns(4, 8))
        assertEquals(2, MenuGrid.rowCount(4, 2))
    }

    @Test
    fun neighborIsStrictlyOrthogonalNoDiagonalJump() {
        val count = 20
        val cols = 5
        for (i in 0 until count) {
            val r = MenuGrid.rowOf(i, cols)
            val c = MenuGrid.columnOf(i, cols)
            assertEquals(i, MenuGrid.indexAt(r, c, cols, count))
            // 同行左/右：列 ±1，行不变；边界不折返
            assertEquals(if (c > 0) i - 1 else null, MenuGrid.neighbor(i, cols, count, 0, -1))
            assertEquals(if (c < cols - 1) i + 1 else null, MenuGrid.neighbor(i, cols, count, 0, 1))
            // 同列上/下：行 ±1，列不变；边界不折返
            assertEquals(if (r > 0) i - cols else null, MenuGrid.neighbor(i, cols, count, -1, 0))
            assertEquals(if (r < MenuGrid.rowCount(count, cols) - 1) i + cols else null,
                MenuGrid.neighbor(i, cols, count, 1, 0))
        }
        // 末行不足时，最后一个有效项向下无跳、向右无折返
        assertEquals(null, MenuGrid.neighbor(19, cols, count, 1, 0))
        assertEquals(null, MenuGrid.neighbor(19, cols, count, 0, 1))
        assertNull(MenuGrid.neighbor(-1, cols, count, 0, 1))
    }

    @Test
    fun crossLevelEntryColumnIsMonotonicAndPhysicallyAligned() {
        // L2 4 列 → L3 5 列，触发列 0..3 映射到 0..3，严格单调且最左仍落最左
        val mapped = (0 until 4).map { MenuGrid.entryColumn(it, 4, 5) }
        assertEquals(listOf(0, 1, 2, 3), mapped)
        assertEquals(0, MenuGrid.entryColumn(0, 1, 5))
        assertTrue(mapped == mapped.sorted())
        assertTrue(mapped.all { it in 0 until 5 })
        // 同列数时一一对应
        assertEquals((0 until 5).toList(), (0 until 5).map { MenuGrid.entryColumn(it, 5, 5) })
    }

    @Test
    fun maxColumnsUsesTenFootReadableWidth() {
        // 852dp 可用宽 / 112dp 最小项宽 / 10dp 间距 → 7 列上界
        assertEquals(7, MenuGrid.maxColumns(852f, 112f, 10f))
        assertEquals(1, MenuGrid.maxColumns(0f, 112f, 10f))
    }

    @Test
    fun l3DropdownUsesDeterministicGridScrollAndPhysicalUp() {
        val panel = src("ui/DpadFilterPanel.kt")
        assertTrue(panel.contains("MenuGrid.bestColumns("))
        assertTrue(panel.contains("MenuGrid.neighbor("))
        // 2.62-26 覆盖旧「物理正下方同列」初焦：初焦落当前选中值，L3 内部仍严格同列同行零斜跳
        assertTrue(panel.contains("indexOfFirst { it.value in selected }"))
        assertTrue(panel.contains("Modifier.verticalScroll(scrollState)"))
        assertTrue(panel.contains("scrollState.animateScrollTo"))
        // 首行 ↑ 回 L2 触发胶囊，其余 ↑ 严格同列上移
        assertTrue(panel.contains("首行 ↑ 回 L2 触发胶囊"))
        assertTrue(panel.contains("summaryRequesters.getOrNull(activeIdx)"))
        // 坐标反推与斜跳算法已彻底移除
        assertFalse(panel.contains("recordPosition"))
        assertFalse(panel.contains("recordOptionPosition"))
        assertFalse(panel.contains("verticalNeighbor"))
        assertFalse(panel.contains("optionVertical"))
        assertFalse(panel.contains("FlowRow"))
    }

    @Test
    fun threeLevelVisualAndOperationContractIsUniform() {
        val rail = src("ui/LeftRail.kt")
        val panel = src("ui/DpadFilterPanel.kt")
        val home = src("ui/HomeScreen.kt")
        val theme = src("ui/Theme.kt")
        val input = src("ui/TvInput.kt")

        // 焦点 2dp 白环 + 1.04 缩放；非焦点 1dp Border；选中 6dp 中性圆点（三级共用）
        assertTrue(rail.contains("width = if (focused) 2.dp else 1.dp"))
        assertTrue(rail.contains("TvSpec.FocusOutline else TvSpec.Border"))
        assertTrue(rail.contains(".size(6.dp)"))
        assertTrue(panel.contains("width = if (hasFocus) 2.dp else 1.dp"))
        assertTrue(panel.contains(".size(6.dp)"))
        assertTrue(home.contains(".size(6.dp)"))
        assertTrue(home.contains("fs(17f)"))
        assertFalse(panel.contains("SelectGold"))
        assertFalse(panel.contains("Icons.Filled.Check"))
        assertFalse(theme.contains("轻量金色标识"))
        assertFalse(home.contains("淡金文字"))

        // L2 任意胶囊 ↑ 回 L1；L3 首行 ↑ 回 L2；菜单一次左键落焦+执行
        assertTrue(panel.contains("up = railRequester?.orCancel()"))
        assertTrue(home.contains("up = railRequester?.orCancel()"))
        assertTrue(panel.contains("singleClick = true"))
        assertTrue(rail.contains("singleClick = true"))
        assertTrue(home.contains("singleClick = true"))
        // 基类默认仍为两段式，保护项不破
        assertTrue(input.contains("singleClick: Boolean = false"))
        assertTrue(input.contains("if (pointerMode && !focused && !singleClick)"))
        // L2 横栏左右连通（推荐页类型胶囊 ↔ 排序胶囊）
        assertTrue(home.contains("leadingRequester = chipRequesters.getOrNull(lastChipIdx)"))
        assertTrue(home.contains("firstSummaryRequester = sortBarFirstReq"))
    }
}
