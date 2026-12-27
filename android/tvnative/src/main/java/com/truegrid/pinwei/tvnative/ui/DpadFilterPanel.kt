@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 单个筛选项（label 已本地化） */
internal data class FilterOption(val label: String, val value: String)

/** 已选值映射回本地化文案，空集回退 fallback（如「全部/不限」） */
internal fun filterSummary(options: List<FilterOption>, selected: Set<String>, fallback: String): String =
    options.filter { it.value in selected }.map { it.label }.distinct().joinToString("、").ifBlank { fallback }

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
)

/**
 * R67/R63/R64/R21：紧凑遥控器筛选栏（趋势页 / 筛选页共用，取代 R58 常驻双栏）。
 *
 * - 默认只占**一行紧凑胶囊**（「类型：电影 / 排序：热度 / 地区：全部 / 更多筛选」），
 *   海报区拿回绝大部分屏幕，不再占大半屏；
 * - 焦点移入某个汇总胶囊 → 展开该维度的紧凑选项行，焦点自动落在该维度已选项
 *   （首落点不误触发变更），之后方向键移动焦点即生效（单选切值、多选增删、全部清空）；
 * - 实时生效 + 120ms 防抖，无「确定」按钮（R63）；
 * - 展开态按返回键 / 鼠标右键 → **先收起筛选选项并还焦点给汇总胶囊**（R64 分层返回），
 *   不直接弹「是否退出应用」；再按一次才走页面级返回；
 * - ← 回汇总胶囊，↓ 直接进海报区首卡，↑ 回左栏，形成完整焦点闭环（R61/R71）。
 * - M10：趋势页与筛选页**统一浮层下拉**（默认 `dropdownMode = true`）：选项以浮层覆盖下方海报区
 *   （不重排海报网格），焦点锁入下拉（Focus Trap，屏蔽跨维度移动与底层 D-pad），移动即确认并自动收起、
 *   精准还焦触发胶囊；Back / 鼠标右键先收起下拉。消除就地展开时焦点跳到下方选项行带来的位置误解。
 * - M10：汇总胶囊按等宽 `Row` 强制单行平铺（筛选页 7 个：类型/题材/地区/语言/年代/评分/排序），
 *   不再用「更多筛选」收拢后四项。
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
    /** M10：两页统一浮层下拉（浮层覆盖海报区 + Focus Trap + 移动即确认收起） */
    dropdownMode: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (dimensions.isEmpty()) return
    var expandedKey by remember { mutableStateOf<String?>(null) }
    var justCollapsed by remember { mutableStateOf(false) }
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
    // 初始落点保护：记录「当前值」，仅跳过对该值的首次落点确认；
    // 比布尔守卫更稳（首次焦点变化未触发时也不会误吞后续移动）
    var pendingInitialValue by remember { mutableStateOf<String?>(null) }
    var pendingFocusOption by remember { mutableStateOf(false) }
    var summaryHeightPx by remember { mutableStateOf(0) }
    // R21：下拉确认收起后，等重排完成再把焦点还到触发胶囊（维度可能因 onPick 增删）
    var pendingReturnKey by remember { mutableStateOf<String?>(null) }

    fun collapse(toSummary: Boolean = true) {
        val triggerKey = active?.key
        val idx = activeIdx
        expandedKey = null
        justCollapsed = true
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

    // justCollapsed 仅作短时防重开保护，由计时统一清除，不让 onFocusChanged 消费（避免时序竞态）
    LaunchedEffect(justCollapsed) {
        if (justCollapsed) {
            kotlinx.coroutines.delay(80)
            justCollapsed = false
        }
    }

    // R64：筛选展开态拦截返回键（鼠标右键同为 KEYCODE_BACK），先关菜单不退出应用
    BackHandler(enabled = active != null) { collapse() }

    LaunchedEffect(expandedKey, pendingFocusOption) {
        if (pendingFocusOption && active != null && optionRequesters.isNotEmpty()) {
            pendingFocusOption = false
            pendingInitialValue = active.options.getOrNull(initialOption)?.value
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
            // M10：严格单行等宽胶囊，焦点位置明确、不折行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { summaryHeightPx = it.height },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                dimensions.forEachIndexed { idx, dim ->
                    val isExpanded = dim.key == expandedKey
                    var hasFocus by remember(dim.key) { mutableStateOf(false) }
                    val shape = RoundedCornerShape(999.dp)
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(shape)
                            .background(if (hasFocus) TvSpec.FocusBg else TvSpec.Card)
                            .border(
                                width = if (hasFocus) 2.dp else 1.dp,
                                color = if (hasFocus) TvSpec.FocusOutline else if (isExpanded) TvSpec.Accent else TvSpec.Border,
                                shape = shape,
                            )
                            .graphicsLayer { val s = if (hasFocus) 1.04f else 1f; scaleX = s; scaleY = s }
                            .focusRequester(summaryRequesters[idx])
                            .then(if (idx == 0 && contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
                            .focusProperties {
                                if (idx == 0) {
                                    left = railRequester.orCancel()
                                    up = railRequester.orCancel()
                                }
                                down = if (isExpanded && optionRequesters.isNotEmpty() && !dropdownMode) {
                                    optionRequesters[initialOption.coerceIn(0, optionRequesters.lastIndex)].orCancel()
                                } else if (posterReady) {
                                    posterRequester.orCancel()
                                } else {
                                    FocusRequester.Cancel
                                }
                            }
                            .onFocusChanged {
                                val was = hasFocus
                                hasFocus = it.isFocused
                                if (it.isFocused && !was) {
                                    if (!justCollapsed && expandedKey != dim.key) {
                                        expandedKey = onActiveKey(dim.key)
                                        pendingFocusOption = true
                                    }
                                }
                            }
                            .testTag("filter_summary_${dim.key}")
                            .semantics { selected = isExpanded }
                            .clickableTvRequester {
                                // M10：点击锚定焦点会先触发 onFocusChanged 自动展开，
                                // 若此处再 toggle 收起会造成「点开又立刻关」竞态；点击统一为展开，
                                // 收起由 BACK 或「移动即确认」完成。
                                if (expandedKey != dim.key) {
                                    expandedKey = onActiveKey(dim.key)
                                    pendingFocusOption = true
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${dim.label}：",
                            color = if (hasFocus) TvSpec.FocusText else TvSpec.Dim,
                            fontSize = fs(17f),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Text(
                            dim.summary,
                            color = if (hasFocus) TvSpec.FocusText else if (isExpanded) TvSpec.AccentLight else TvSpec.Text,
                            fontSize = fs(18f),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (isExpanded) "▴" else "▾",
                            color = if (hasFocus) TvSpec.FocusText else TvSpec.Accent,
                            fontSize = fs(15f),
                        )
                    }
                }
            }

            // 就地展开的紧凑选项行（仅非下拉模式：筛选页行为一行不改）
            if (!dropdownMode && active != null) {
                Spacer(Modifier.height(10.dp))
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
                                .focusProperties {
                                    left = summaryRequesters[activeIdx].orCancel()
                                    up = summaryRequesters[activeIdx].orCancel()
                                    down = if (posterReady) posterRequester.orCancel() else FocusRequester.Cancel
                                    if (optIdx == active.options.lastIndex) right = FocusRequester.Cancel
                                },
                            onFocused = {
                                if (pendingInitialValue == opt.value) pendingInitialValue = null
                                else active.onPick(opt.value)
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
                                .focusProperties {
                                    // Focus Trap：屏蔽跨维度与底层 D-pad，仅在选项集合内线性移动
                                    left = if (optIdx == 0) FocusRequester.Cancel else optionRequesters[optIdx - 1].orCancel()
                                    right = if (optIdx == active.options.lastIndex) FocusRequester.Cancel else optionRequesters[optIdx + 1].orCancel()
                                    up = FocusRequester.Cancel
                                    down = FocusRequester.Cancel
                                },
                            onFocused = {
                                if (pendingInitialValue == opt.value) {
                                    pendingInitialValue = null
                                } else {
                                    // 移动即确认：选定后立即收起下拉并还焦触发胶囊
                                    active.onPick(opt.value)
                                    collapse(toSummary = true)
                                }
                            },
                            onClick = {
                                active.onPick(opt.value)
                                collapse(toSummary = true)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 筛选项胶囊（非下拉就地展开 / R21 下拉浮层共用，唯一焦点环 + 轻金色选中标识） */
@Composable
private fun FilterOptionChip(
    label: String,
    isSel: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var hasFocus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier
            .widthIn(min = 96.dp, max = 240.dp)
            .clip(shape)
            .background(if (hasFocus) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (hasFocus) 2.dp else 1.dp,
                color = if (hasFocus) TvSpec.FocusOutline else if (isSel) TvSpec.Accent else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (hasFocus) 1.04f else 1f; scaleX = s; scaleY = s }
            .testTag(testTag)
            .onFocusChanged {
                val was = hasFocus
                hasFocus = it.isFocused
                if (it.isFocused && !was) onFocused()
            }
            .semantics { selected = isSel }
            .clickableTvRequester(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (hasFocus) TvSpec.FocusText else if (isSel) TvSpec.AccentLight else TvSpec.Text,
            fontSize = fs(18f),
            fontWeight = if (hasFocus || isSel) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
