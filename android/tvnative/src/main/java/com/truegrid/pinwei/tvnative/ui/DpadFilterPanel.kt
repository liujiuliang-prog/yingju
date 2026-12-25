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
 * R67/R63/R64：紧凑遥控器筛选栏（趋势页 / 筛选页共用，取代 R58 常驻双栏）。
 *
 * - 默认只占**一行紧凑胶囊**（「类型：电影 / 排序：热度 / 地区：全部 / 更多筛选」），
 *   海报区拿回绝大部分屏幕，不再占大半屏；
 * - 焦点移入某个汇总胶囊 → **就地展开该维度的紧凑选项行**，焦点自动落在该维度已选项
 *   （首落点不误触发变更），之后方向键移动焦点即生效（单选切值、多选增删、全部清空）；
 * - 实时生效 + 120ms 防抖，无「确定」按钮（R63）；
 * - 展开态按返回键 / 鼠标右键 → **先收起筛选选项并还焦点给汇总胶囊**（R64 分层返回），
 *   不直接弹「是否退出应用」；再按一次才走页面级返回；
 * - ← 回汇总胶囊，↓ 直接进海报区首卡，↑ 回左栏，形成完整焦点闭环（R61/R71）。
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
    var enterOptionGuard by remember { mutableStateOf(false) }
    var pendingFocusOption by remember { mutableStateOf(false) }

    fun collapse(toSummary: Boolean = true) {
        expandedKey = null
        justCollapsed = true
        if (toSummary) runCatching { summaryRequesters[activeIdx].requestFocus() }
    }

    // R64：筛选展开态拦截返回键（鼠标右键同为 KEYCODE_BACK），先关菜单不退出应用
    BackHandler(enabled = active != null) { collapse() }

    LaunchedEffect(expandedKey, pendingFocusOption) {
        if (pendingFocusOption && active != null && optionRequesters.isNotEmpty()) {
            pendingFocusOption = false
            enterOptionGuard = true
            runCatching {
                optionRequesters[initialOption.coerceIn(0, optionRequesters.lastIndex)].requestFocus()
            }
        }
    }

    Column(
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
        // 紧凑一行汇总：焦点移入即就地展开，不占屏
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            dimensions.forEachIndexed { idx, dim ->
                val isExpanded = dim.key == expandedKey
                var hasFocus by remember(dim.key) { mutableStateOf(false) }
                val shape = RoundedCornerShape(999.dp)
                Row(
                    Modifier
                        .widthIn(max = 260.dp)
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
                                left = railRequester ?: FocusRequester.Cancel
                                up = railRequester ?: FocusRequester.Cancel
                            }
                            down = if (isExpanded && optionRequesters.isNotEmpty()) {
                                optionRequesters[initialOption.coerceIn(0, optionRequesters.lastIndex)]
                            } else if (posterReady && posterRequester != null) {
                                posterRequester
                            } else {
                                FocusRequester.Cancel
                            }
                        }
                        .onFocusChanged {
                            val was = hasFocus
                            hasFocus = it.isFocused
                            if (it.isFocused && !was) {
                                if (justCollapsed) {
                                    justCollapsed = false
                                } else if (expandedKey != dim.key) {
                                    expandedKey = onActiveKey(dim.key)
                                    pendingFocusOption = true
                                }
                            }
                        }
                        .semantics { selected = isExpanded }
                        .clickable {
                            if (expandedKey == dim.key) collapse(toSummary = false)
                            else {
                                expandedKey = onActiveKey(dim.key)
                                pendingFocusOption = true
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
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

        // 就地展开的紧凑选项行（仅当前维度，最多两行，高度受控）
        if (active != null) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                active.options.forEachIndexed { optIdx, opt ->
                    val isSel = opt.value in active.selectedValues
                    var hasFocus by remember(active.key, opt.value) { mutableStateOf(false) }
                    val shape = RoundedCornerShape(999.dp)
                    Box(
                        Modifier
                            .widthIn(min = 96.dp, max = 240.dp)
                            .clip(shape)
                            .background(if (hasFocus) TvSpec.FocusBg else TvSpec.Card)
                            .border(
                                width = if (hasFocus) 2.dp else 1.dp,
                                color = if (hasFocus) TvSpec.FocusOutline else if (isSel) TvSpec.Accent else TvSpec.Border,
                                shape = shape,
                            )
                            .graphicsLayer { val s = if (hasFocus) 1.04f else 1f; scaleX = s; scaleY = s }
                            .testTag("filter_${active.key}_opt_${opt.value}")
                            .focusRequester(optionRequesters[optIdx])
                            .focusProperties {
                                left = summaryRequesters[activeIdx]
                                up = summaryRequesters[activeIdx]
                                down = if (posterReady && posterRequester != null) posterRequester else FocusRequester.Cancel
                                if (optIdx == active.options.lastIndex) right = FocusRequester.Cancel
                            }
                            .onFocusChanged {
                                val was = hasFocus
                                hasFocus = it.isFocused
                                if (it.isFocused && !was) {
                                    if (enterOptionGuard) enterOptionGuard = false
                                    else active.onPick(opt.value)
                                }
                            }
                            .semantics { selected = isSel }
                            .clickable { active.onPick(opt.value) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            opt.label,
                            color = if (hasFocus) TvSpec.FocusText else if (isSel) TvSpec.AccentLight else TvSpec.Text,
                            fontSize = fs(18f),
                            fontWeight = if (hasFocus || isSel) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
