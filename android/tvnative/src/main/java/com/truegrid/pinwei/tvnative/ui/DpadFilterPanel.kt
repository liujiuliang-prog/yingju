@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/** R95：规范 v1.1 唯一选中色——金色轻量标记与选中文字（焦点仍为白色竖条，二者不撞脸） */
private val SelectGold = Color(0xFFE5B769)

/** 单个筛选项（label 已本地化） */
internal data class FilterOption(val label: String, val value: String)

/** 已选值映射回本地化文案，空集回退 fallback（如「全部/不限」） */
internal fun filterSummary(options: List<FilterOption>, selected: Set<String>, fallback: String): String =
    options.filter { it.value in selected }.map { it.label }.distinct().joinToString("、").ifBlank { fallback }

/** H3：多选摘要超过 2 项折叠为「前两项 +N」，避免胶囊被长串撑爆 */
internal fun compactFilterSummary(summary: String): String {
    val parts = summary.split("、")
    return if (parts.size > 2) "${parts.take(2).joinToString("、")} +${parts.size - 2}" else summary
}

/** 一个筛选维度：一行「维度：已选汇总」+ 就地展开选项 */
internal data class FilterDimension(
    val key: String,
    val label: String,
    val summary: String,
    val options: List<FilterOption>,
    val selectedValues: Set<String>,
    val singleSelect: Boolean,
    val onPick: (String) -> Unit,
    val hint: String? = null,
    /** H2/H4 + 2.62-7：两端点区间维度需要连选两次，OK 后保持下拉展开，按 BACK / 右键收起 */
    val keepDropdownAfterPick: Boolean = false,
)

/**
 * R67/R63/R64/R21：紧凑遥控器筛选栏（趋势页 / 筛选页共用）。
 *
 * - 默认只占一行紧凑胶囊（「类型 / 排序 / 地区 / 更多筛选」），海报区拿回绝大部分屏幕；
 * - 展开态按返回键 / 鼠标右键 → **先收起筛选选项并还焦点给汇总胶囊**（R64 分层返回）；
 * - ← 回汇总胶囊，↓ 直接进海报区首卡，↑ 回左栏，形成完整焦点闭环（R61/R71）。
 * - M10：趋势页与筛选页**统一浮层下拉**（默认 `dropdownMode = true`）：选项以浮层覆盖下方海报区
 *   （不重排海报网格），焦点锁入下拉（Focus Trap，屏蔽跨维度移动与底层 D-pad）；
 * - F1/F3（焦点确认原则）：下拉内方向键可在全部选项间自由移动，仅移动焦点**不选中**，
 *   按 OK / 点击确认才执行 `onPick` 并收起、精准还焦触发胶囊；Back / 鼠标右键先收起下拉。
 * - H3：汇总胶囊按内容自适应宽度（`FlowRow`，单行优先、超宽自动换行），
 *   默认态显示维度名、已选态只显示值（不再显示「类型：」前缀），多选超过 2 项折叠为「前两项 +N」；
 *   换行后按视觉行列重算 `focusProperties(left/right/up/down)`，保证 D-pad 跨行不断链。
 * - 2.62-6：下拉/就地选项按 FlowRow 实测坐标递推视觉行，↑↓ 支持跨行移焦（同行按列对齐，缺列取最近列），
 *   首行 ↑、末行 ↓ 仍受 Focus Trap 约束；
 * - 2.62-7：取消独立「完成」键，多选与区间维度选完保持展开，按 BACK / 鼠标右键 / 点触发胶囊收起即完成，
 *   面板底部仅显示一行不可聚焦提示「按返回键完成选择」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactFilterBar(
    dimensions: List<FilterDimension>,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
    posterRequester: FocusRequester? = null,
    /** 海报区已实际渲染时才允许 down 指向 posterRequester，避免未 attach 的 requester 崩溃 */
    posterReady: Boolean = false,
    /** 返回实际要展开的维度 key；「更多筛选」返回展开后的首个维度 key（如 lang） */
    onActiveKey: (String) -> String = { it },
    /** M10：两页统一浮层下拉（浮层覆盖海报区 + Focus Trap + OK 确认） */
    dropdownMode: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (dimensions.isEmpty()) return
    var expandedKey by remember { mutableStateOf<String?>(null) }
    val dimKeySig = remember(dimensions) { dimensions.joinToString("|") { it.key } }
    val summaryRequesters = remember(dimKeySig) { List(dimensions.size) { FocusRequester() } }
    val active = dimensions.firstOrNull { it.key == expandedKey }
    val activeIdx = dimensions.indexOfFirst { it.key == expandedKey }.coerceAtLeast(0)

    val optionRequesters = remember(active?.key, active?.options?.size) {
        List(active?.options?.size ?: 0) { FocusRequester() }
    }
    val initialOption = remember(active?.key, active?.selectedValues, active?.options) {
        active?.options?.indexOfFirst { it.value in active.selectedValues }?.coerceAtLeast(0) ?: 0
    }
    // 展开后延迟一帧把焦点落到当前已选项，仅作初始落点，不代表确认
    var pendingFocusOption by remember { mutableStateOf(false) }
    var summaryHeightPx by remember { mutableStateOf(0) }
    // R21：下拉确认收起后，等重排完成再把焦点还到触发胶囊（维度可能因 onPick 增删）
    var pendingReturnKey by remember { mutableStateOf<String?>(null) }

    // H3：按 FlowRow 实际布局位置递推视觉行，供跨行 D-pad 焦点链使用
    var positions by remember(dimKeySig) { mutableStateOf<Map<Int, Pair<Float, Float>>>(emptyMap()) }
    var layoutRows by remember(dimKeySig) { mutableStateOf<List<List<Int>>>(listOf(dimensions.indices.toList())) }

    fun collapse(toSummary: Boolean = true) {
        val triggerKey = active?.key
        val idx = activeIdx
        expandedKey = null
        pendingReturnKey = null
        if (toSummary) {
            // 同步还焦触发胶囊，避免依赖浮层消失后的自动焦点回退引发「收起即重开」竞态
            val newIdx = dimensions.indexOfFirst { it.key == triggerKey }
            val targetIdx = if (newIdx >= 0) newIdx else idx
            if (targetIdx in summaryRequesters.indices) {
                runCatching { summaryRequesters[targetIdx].requestFocus() }
            }
            if (newIdx < 0) pendingReturnKey = triggerKey
        }
    }

    // R64：筛选展开态拦截返回键（鼠标右键同为 KEYCODE_BACK），先关菜单不退出应用
    BackHandler(enabled = active != null) { collapse() }

    LaunchedEffect(expandedKey, pendingFocusOption) {
        if (pendingFocusOption && active != null && optionRequesters.isNotEmpty()) {
            pendingFocusOption = false
            runCatching {
                optionRequesters[initialOption.coerceIn(0, optionRequesters.lastIndex)].requestFocus()
            }
        }
    }

    // R21：下拉收起后精准还焦触发胶囊（dimensions 重排后按 key 重新定位 requester）
    LaunchedEffect(dimKeySig, pendingReturnKey, expandedKey) {
        val k = pendingReturnKey
        if (k != null && expandedKey == null) {
            pendingReturnKey = null
            val idx = dimensions.indexOfFirst { it.key == k }
            if (idx >= 0) runCatching { summaryRequesters[idx].requestFocus() }
        }
    }

    /** 查询 idx 所在视觉行与行内序号；尚未完成布局回调时回退单行 */
    fun rowOf(idx: Int): Pair<Int, Int> {
        val rows = layoutRows
        for (r in rows.indices) {
            val p = rows[r].indexOf(idx)
            if (p >= 0) return r to p
        }
        return 0 to idx
    }

    fun neighborInRow(currentRow: Int, delta: Int): FocusRequester? {
        val row = layoutRows.getOrNull(currentRow) ?: return null
        val target = row.getOrNull(delta) ?: return null
        return summaryRequesters.getOrNull(target)
    }

    fun verticalNeighbor(currentRow: Int, targetRow: Int, fromIdx: Int): FocusRequester? {
        val cur = layoutRows.getOrNull(currentRow) ?: return null
        val next = layoutRows.getOrNull(targetRow) ?: return null
        if (next.isEmpty()) return null
        val pos = cur.indexOf(fromIdx)
        // 优先落到上一/下一行同列，其次就近行首/行末
        val col = if (pos in cur.indices) pos else 0
        val target = next.getOrNull(col.coerceAtMost(next.lastIndex)) ?: next.first()
        return summaryRequesters.getOrNull(target)
    }

    // H3：根据 FlowRow 实测坐标更新视觉行分组（仅位置变化超过 1px 才写状态，避免重组循环）
    fun recordPosition(idx: Int, x: Float, y: Float) {
        val prev = positions[idx]
        if (prev != null && kotlin.math.abs(prev.first - x) <= 1f && kotlin.math.abs(prev.second - y) <= 1f) return
        val nextMap = positions + (idx to (x to y))
        positions = nextMap
        val sorted = nextMap.entries.sortedWith(
            compareBy<Map.Entry<Int, Pair<Float, Float>>> { it.value.second }.thenBy { it.value.first },
        )
        val grouped = mutableListOf<MutableList<Int>>()
        var rowTopY = Float.NaN
        for (entry in sorted) {
            if (grouped.isEmpty() || entry.value.second - rowTopY > 12f) {
                grouped.add(mutableListOf(entry.key))
                rowTopY = entry.value.second
            } else {
                grouped.last().add(entry.key)
            }
        }
        val newRows = grouped.map { g -> g.sortedBy { nextMap[it]?.first ?: 0f } }
        if (newRows.size != layoutRows.size || newRows != layoutRows) layoutRows = newRows
    }

    // 2.62-6：选项 FlowRow 视觉行列（下拉与非下拉共用），按实测 x/y 递推，支持 ↑↓ 换行移焦
    val optionSig = active?.key to active?.options?.size
    var optionPositions by remember(optionSig) { mutableStateOf<Map<Int, Pair<Float, Float>>>(emptyMap()) }
    var optionRows by remember(optionSig) {
        mutableStateOf<List<List<Int>>>(listOf((0 until (active?.options?.size ?: 0)).toList()))
    }

    fun recordOptionPosition(idx: Int, x: Float, y: Float) {
        val prev = optionPositions[idx]
        if (prev != null && kotlin.math.abs(prev.first - x) <= 1f && kotlin.math.abs(prev.second - y) <= 1f) return
        val nextMap = optionPositions + (idx to (x to y))
        optionPositions = nextMap
        val sorted = nextMap.entries.sortedWith(
            compareBy<Map.Entry<Int, Pair<Float, Float>>> { it.value.second }.thenBy { it.value.first },
        )
        val grouped = mutableListOf<MutableList<Int>>()
        var rowTopY = Float.NaN
        for (entry in sorted) {
            if (grouped.isEmpty() || entry.value.second - rowTopY > 12f) {
                grouped.add(mutableListOf(entry.key))
                rowTopY = entry.value.second
            } else {
                grouped.last().add(entry.key)
            }
        }
        val newRows = grouped.map { g -> g.sortedBy { nextMap[it]?.first ?: 0f } }
        if (newRows.size != optionRows.size || newRows != optionRows) optionRows = newRows
    }

    fun optionHorizontal(currentIdx: Int, delta: Int): FocusRequester? {
        val row = optionRows.firstOrNull { currentIdx in it } ?: return null
        val target = row.getOrNull(row.indexOf(currentIdx) + delta) ?: return null
        return optionRequesters.getOrNull(target)
    }

    fun optionVertical(currentIdx: Int, deltaRow: Int): FocusRequester? {
        val rows = optionRows
        val curRow = rows.indexOfFirst { currentIdx in it }
        if (curRow < 0) return null
        val next = rows.getOrNull(curRow + deltaRow)?.takeIf { it.isNotEmpty() } ?: return null
        // 同行按列偏移对齐：目标列无项时取 x 坐标最近列
        val curX = optionPositions[currentIdx]?.first ?: 0f
        val target = next.minByOrNull { idx -> kotlin.math.abs((optionPositions[idx]?.first ?: 0f) - curX) }
            ?: next.first()
        return optionRequesters.getOrNull(target)
    }

    Box(
        modifier
            .fillMaxWidth()
            // R64：同时拦截 Compose 层返回键（遥控器/鼠标右键），先收起筛选菜单再交给 Activity 的 BackHandler
            .onPreviewKeyEvent { ev ->
                if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BACK && active != null) {
                    collapse()
                    true
                } else false
            },
    ) {
        Column(Modifier.fillMaxWidth()) {
            // H3：自适应宽度 + 单行优先、超宽自动换行；默认态显示维度名，已选态只显示值
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { summaryHeightPx = it.height },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                dimensions.forEachIndexed { idx, dim ->
                    val isExpanded = dim.key == expandedKey
                    var hasFocus by remember(dim.key) { mutableStateOf(false) }
                    val shape = RoundedCornerShape(8.dp)  // R96：去胶囊化，列表/选项统一细白竖条焦点
                    val isDefault = dim.summary == opt("all") || dim.summary == opt("any")
                    val shownText = if (isDefault) dim.label else compactFilterSummary(dim.summary)
                    val (row, col) = rowOf(idx)
                    // H3：←/→ 沿视觉行连续遍历（行末接下一行首、行首接上一行末），
                    // ↓ 始终一键直达海报区（保留 R61/R71 最少按键路径），↑ 首行回左栏
                    val leftReq = when {
                        col > 0 -> neighborInRow(row, col - 1)
                        row > 0 -> layoutRows.getOrNull(row - 1)?.lastOrNull()?.let { summaryRequesters.getOrNull(it) }
                        idx == 0 -> railRequester
                        else -> null
                    }
                    val rightReq = neighborInRow(row, col + 1)
                        ?: if (row < layoutRows.lastIndex) layoutRows.getOrNull(row + 1)?.firstOrNull()?.let { summaryRequesters.getOrNull(it) }
                        else null
                    val upReq = if (row > 0) verticalNeighbor(row, row - 1, idx) else if (idx == 0) railRequester else null
                    val downReq = if (isExpanded && optionRequesters.isNotEmpty() && !dropdownMode) {
                        optionRequesters[initialOption.coerceIn(0, optionRequesters.lastIndex)]
                    } else if (posterReady) posterRequester else null

                    Row(
                        Modifier
                            .widthIn(min = 92.dp, max = 300.dp)
                            .clip(shape)
                            // R96：焦点 = 左侧 4dp 白竖条 + 微亮底色 + 文字加粗提亮，不画闭合胶囊、不缩放；
                            // 选中 = 金色实心勾 + 文字转金加粗（R95），槽位固定占位不抖动
                            .background(if (hasFocus) TvSpec.FocusBg else TvSpec.Card)
                            .focusRequester(summaryRequesters[idx])
                            .then(if (idx == 0 && contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
                            .focusProperties {
                                left = leftReq?.orCancel() ?: FocusRequester.Cancel
                                right = rightReq?.orCancel() ?: FocusRequester.Cancel
                                up = upReq?.orCancel() ?: FocusRequester.Cancel
                                down = downReq?.orCancel() ?: FocusRequester.Cancel
                            }
                            .onGloballyPositioned { coords ->
                                val p = coords.positionInParent()
                                recordPosition(idx, p.x, p.y)
                            }
                            .onFocusChanged { hasFocus = it.isFocused }
                            .testTag("filter_summary_${dim.key}")
                            .semantics { selected = isExpanded }
                            .clickableTvRequester {
                                // 全端统一两段式（liu 8255248125）：鼠标首次左键只移焦，再次左键才展开/收起；
                                // 遥控器方向键只移焦（↓ 直达海报区），OK 展开或收起二级菜单；
                                // 下拉内的选项同样两段式确认，保证多选必须明确确认。
                                if (expandedKey == dim.key) {
                                    collapse(toSummary = true)
                                } else {
                                    expandedKey = onActiveKey(dim.key)
                                    pendingFocusOption = true
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val chosen = isExpanded || !isDefault
                        // R96：左侧固定 4dp 竖条槽位（聚焦白、未聚焦透明），内容 x 不随焦点跳动
                        Box(
                            Modifier
                                .size(width = 4.dp, height = 22.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (hasFocus) TvSpec.FocusOutline else Color.Transparent),
                        )
                        Spacer(Modifier.width(6.dp))
                        // R95：固定 20dp 勾选槽位，未选不画任何符号
                        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                            if (chosen) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = SelectGold, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.width(2.dp))
                        Text(
                            shownText,
                            color = if (chosen) SelectGold else if (hasFocus) TvSpec.FocusText else TvSpec.Text,
                            fontSize = fs(17f),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            if (isExpanded) "▴" else "▾",
                            color = if (chosen) SelectGold else if (hasFocus) TvSpec.FocusText else TvSpec.Text,
                            fontSize = fs(14f),
                        )
                    }
                }
            }

            // 就地展开的紧凑选项行（仅非下拉模式：筛选页行为一行不改）
            if (!dropdownMode && active != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    active.options.forEachIndexed { optIdx, opt ->
                        val isSel = opt.value in active.selectedValues
                        FilterOptionChip(
                            label = opt.label,
                            isSel = isSel,
                            testTag = "filter_${active.key}_opt_${opt.value}",
                            modifier = Modifier
                                .focusRequester(optionRequesters[optIdx])
                                .onGloballyPositioned { coords ->
                                    val p = coords.positionInParent()
                                    recordOptionPosition(optIdx, p.x, p.y)
                                }
                                .focusProperties {
                                    left = optionHorizontal(optIdx, -1)?.orCancel() ?: FocusRequester.Cancel
                                    right = optionHorizontal(optIdx, 1)?.orCancel() ?: FocusRequester.Cancel
                                    up = optionVertical(optIdx, -1)?.orCancel()
                                        ?: summaryRequesters[activeIdx].orCancel()
                                    down = optionVertical(optIdx, 1)?.orCancel()
                                        ?: (if (posterReady) posterRequester.orCancel() else FocusRequester.Cancel)
                                },
                            onClick = { active.onPick(opt.value) },
                        )
                    }
                }
            }
        }

        // R21：下拉模式——浮层覆盖下方海报区（不顶开、不重排），焦点锁入下拉内
        if (dropdownMode && active != null) {
            val density = LocalDensity.current
            val topPad = with(density) { summaryHeightPx.toDp() } + 6.dp
            // 2.62-7：多选维度（题材/地区/语言/年代/评分等）逐个点选保持展开，
            // 按 BACK / 鼠标右键 / 点触发胶囊收起即完成；单选维度（类型/排序/榜单等）确认一次即收起。
            val keepOpen = (active.keepDropdownAfterPick || !active.singleSelect) && active.options.isNotEmpty()
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = topPad)
                    .zIndex(3f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(TvSpec.Card)
                    .border(1.dp, TvSpec.Border, RoundedCornerShape(14.dp))
                    .padding(12.dp)
                    // BACK 在浮层内就地拦截，避免页面外层滚动容器吞掉分层返回
                    .onPreviewKeyEvent { ev ->
                        if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                            collapse()
                            true
                        } else false
                    }
                    .testTag("filter_dropdown_${active.key}"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // R97：多选维度二级菜单固定结构 = 标题 / 说明行 / 选项区 / 底部操作提示
                    Text(
                        text = active.label,
                        color = TvSpec.Text,
                        fontSize = fs(20f),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("filter_dropdown_title_${active.key}"),
                    )
                    active.hint?.takeIf { it.isNotBlank() }?.let { hintText ->
                        Text(
                            text = hintText,
                            color = TvSpec.Dim,
                            fontSize = fs(18f),
                            modifier = Modifier.testTag("filter_hint_${active.key}"),
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        active.options.forEachIndexed { optIdx, opt ->
                            val isSel = opt.value in active.selectedValues
                            FilterOptionChip(
                                label = opt.label,
                                isSel = isSel,
                                testTag = "filter_${active.key}_opt_${opt.value}",
                                modifier = Modifier
                                    .focusRequester(optionRequesters[optIdx])
                                    .onGloballyPositioned { coords ->
                                        val p = coords.positionInParent()
                                        recordOptionPosition(optIdx, p.x, p.y)
                                    }
                                    .focusProperties {
                                        // 2.62-6/7：Focus Trap 内按视觉行列换行移焦；
                                        // 首行 ↑、末行 ↓、行首 ←、行末 → 一律 Cancel，无独立「完成」键
                                        left = optionHorizontal(optIdx, -1)?.orCancel() ?: FocusRequester.Cancel
                                        right = optionHorizontal(optIdx, 1)?.orCancel() ?: FocusRequester.Cancel
                                        up = optionVertical(optIdx, -1)?.orCancel() ?: FocusRequester.Cancel
                                        down = optionVertical(optIdx, 1)?.orCancel() ?: FocusRequester.Cancel
                                    },
                                // F1/F3：方向键只移动焦点，不触发选中；按 OK / 点击才确认
                                onClick = {
                                    active.onPick(opt.value)
                                    // 2.62-7：多选/区间维度保持展开；清空项（全部/不限）仍单点生效并收起
                                    if (!keepOpen || opt.value.isBlank()) collapse(toSummary = true)
                                },
                            )
                        }
                    }
                    // 2.62-7：仅提示、不进焦点链、不设可聚焦控件
                    Text(
                        text = opt("filter_back_hint"),
                        color = TvSpec.Dim,
                        fontSize = fs(16f),
                        modifier = Modifier.testTag("filter_back_hint"),
                    )
                }
            }
        }
    }
}

/** 筛选项胶囊（非下拉就地展开 / R21 下拉浮层共用：同底色、唯一白环焦点、选中仅加粗 + 中性圆点） */
@Composable
private fun FilterOptionChip(
    label: String,
    isSel: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var hasFocus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .widthIn(min = 96.dp, max = 240.dp)
            .clip(shape)
            // R96：微亮底色 + 左侧 4dp 白竖条，无闭合边框、无缩放
            .background(if (hasFocus) TvSpec.FocusBg else TvSpec.Card)
            .testTag(testTag)
            .onFocusChanged { hasFocus = it.isFocused }
            .semantics { selected = isSel }
            .clickableTvRequester(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 4.dp, height = 24.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (hasFocus) TvSpec.FocusOutline else Color.Transparent),
            )
            Spacer(Modifier.width(6.dp))
            // R95：固定 20dp 勾选槽位，选中 = 金色实心勾 + 文字转金加粗，未选不画符号
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                if (isSel) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = SelectGold, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(4.dp))
            Text(
                label,
                color = if (isSel) SelectGold else if (hasFocus) TvSpec.FocusText else TvSpec.Text,
                fontSize = fs(18f),
                fontWeight = if (hasFocus || isSel) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
