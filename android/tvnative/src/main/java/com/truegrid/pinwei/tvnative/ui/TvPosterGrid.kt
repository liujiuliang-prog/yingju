@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * R68/R69/R65：TV 自适应等宽海报网格。
 *
 * - 按可用宽度与设计最小卡宽算列数，再用 `weight(1f)` 让每张卡等分铺满整行，
 *   **每行整数张完整海报、右侧不露半张与黑边**（取消 v2.0「8 张 + 边缘露出下一张」）；
 * - 单类型结果也自动换行成多行网格（R69），D-pad 上下键跨行、左右键行内移动；
 * - 显式二维焦点链：行首 ← 回左栏、行末 → 拦截、首行 ↑ 可回上方筛选栏、末行 ↓ 拦截；
 * - 库页全量列表同样走此网格，焦点可随滚动逐行向下触达全部作品（R65）。
 *
 * @param contentRequester 由主框架传入，attach 到首张海报，保证左栏按 → 直达海报区（R61）
 * @param firstRowUp 首行按 ↑ 的落点（通常为上方紧凑筛选栏的最后焦点项）
 */
/** R68/R20：固定每行 6 列（1920×1080 与 1280×720 均整行 6 张），仍 weight(1f) 等分铺满 */
internal fun posterGridColumns(
    usable: androidx.compose.ui.unit.Dp,
    minCardWidth: androidx.compose.ui.unit.Dp = 96.dp,
    cardSpacing: androidx.compose.ui.unit.Dp = 12.dp,
): Int {
    if (usable <= 0.dp) return 2
    return FIXED_GRID_COLUMNS
}

/** R20：海报网格固定列数 */
internal const val FIXED_GRID_COLUMNS = 6

@Composable
internal fun TvPosterGrid(
    items: List<WorkItem>,
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
    firstRowUp: FocusRequester? = null,
    lastRowDown: FocusRequester? = null,
    onFirstFocus: () -> Unit = {},
    inputMode: TvInputMode = TvInputMode.Dpad,
    minCardWidth: androidx.compose.ui.unit.Dp = 96.dp,
    cardSpacing: androidx.compose.ui.unit.Dp = 12.dp,
    rowSpacing: androidx.compose.ui.unit.Dp = 16.dp,
    /** 供回归测试定位海报的 testTag 前缀，最终拼接 "${prefix}_${item.id}" */
    testTagPrefix: String? = null,
    /** R87：来源语义 focusId 前缀，最终拼接 "${prefix}:${item.itemKey}" 供覆盖层返回精准还焦 */
    focusIdPrefix: String? = null,
    /** 2.52-7：库页等独立内容区自持滚动容器；筛选/榜单页外层已有 verticalScroll 时保持 false */
    ownScroll: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val usable = maxWidth
        val columns = posterGridColumns(usable, minCardWidth, cardSpacing)
        val lines = remember(items, columns) { items.chunked(columns) }
        val rawCardWidth = (usable - cardSpacing * (columns - 1)) / columns
        val cardWidth = if (rawCardWidth > 4.dp) rawCardWidth else 4.dp
        val gridRequesters = remember(lines) {
            lines.map { row -> List(row.size) { FocusRequester() } }
        }

        // 2.52-7：滚动容器 + D-pad 焦点触边自动跟随 + 鼠标滚轮可滚；只滚容器，不改焦点
        val scrollState = rememberScrollState()
        val density = LocalDensity.current
        val boundedHeight = maxHeight != Dp.Infinity && maxHeight != Dp.Unspecified
        val viewportPx = if (ownScroll && boundedHeight) with(density) { maxHeight.toPx() } else 0f
        var focusedRow by remember(items) { mutableIntStateOf(-1) }
        var rowBounds by remember(items) { mutableStateOf(emptyMap<Int, Pair<Float, Float>>()) }
        LaunchedEffect(focusedRow, ownScroll, viewportPx) {
            if (!ownScroll || focusedRow < 0 || viewportPx <= 0f) return@LaunchedEffect
            val b = rowBounds[focusedRow] ?: return@LaunchedEffect
            val pad = with(density) { rowSpacing.toPx() }
            val top = b.first
            val bottom = b.first + b.second
            val target = when {
                top < scrollState.value -> (top - pad).coerceAtLeast(0f)
                bottom > scrollState.value + viewportPx -> (bottom - viewportPx + pad).coerceAtLeast(0f)
                else -> null
            }
            if (target != null) scrollState.animateScrollTo(target.toInt())
        }

        Column(
            if (ownScroll) Modifier.fillMaxHeight().verticalScroll(scrollState) else Modifier,
            verticalArrangement = Arrangement.spacedBy(rowSpacing),
        ) {
            lines.forEachIndexed { r, line ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            val top = coords.positionInParent().y
                            val h = coords.size.height.toFloat()
                            if (rowBounds[r]?.first != top || rowBounds[r]?.second != h) {
                                rowBounds = rowBounds + (r to (top to h))
                            }
                        },
                    horizontalArrangement = Arrangement.spacedBy(cardSpacing),
                ) {
                    line.forEachIndexed { c, item ->
                        val isFirst = r == 0 && c == 0
                        val prevRow = gridRequesters.getOrNull(r - 1)
                        val nextRow = gridRequesters.getOrNull(r + 1)
                        val req = gridRequesters[r][c]
                        PosterCard(
                            item = item,
                            onClick = { onOpenDetail(item) },
                            inputMode = inputMode,
                            cardWidth = cardWidth,
                            testTag = testTagPrefix?.let { "${it}_${item.id}" },
                            focusId = focusIdPrefix?.let { "$it:${item.itemKey}" },
                            modifier = Modifier
                                .width(cardWidth)
                                .focusRequester(req)
                                .then(if (isFirst && contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
                                .focusProperties {
                                    left = if (c == 0) {
                                        railRequester.orCancel()
                                    } else {
                                        gridRequesters[r][c - 1].orCancel()
                                    }
                                    right = if (c == line.lastIndex) {
                                        FocusRequester.Cancel
                                    } else {
                                        gridRequesters[r][c + 1].orCancel()
                                    }
                                    up = if (r == 0) {
                                        firstRowUp.orCancel()
                                    } else {
                                        prevRow?.get(c.coerceAtMost(prevRow.lastIndex)).orCancel()
                                    }
                                    down = if (r == lines.lastIndex) {
                                        lastRowDown.orCancel()
                                    } else {
                                        nextRow?.get(c.coerceAtMost(nextRow.lastIndex)).orCancel()
                                    }
                                },
                            onFocusChanged = {
                                if (it) {
                                    focusedRow = r
                                    if (isFirst) onFirstFocus()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
