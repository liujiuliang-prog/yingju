@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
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

/**
 * 一个筛选维度：左栏一行「维度：已选汇总」，右栏直接列出该维度的可选项。
 */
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
 * R58：遥控器专用「双栏菜单显示区」（趋势页 / 筛选页共用）。
 *
 * 与旧「一行汇总 + OK 展开下拉 + OK 收起」的根本区别：
 * - **左栏 = 维度列表，右栏 = 当前维度选项**，没有弹层、没有展开/收起、没有「完成」按钮；
 * - 方向键在左栏上下移动 → 右栏**立即切换**为该维度的选项（无需 OK）；
 * - 按 → 进入右栏，方向键上下移动 → 焦点落到哪个选项就**立即生效**（单选切值、多选增删），
 *   这正是遥控器与鼠标的最大区别：移动本身就是确认；
 * - 按 ← 回到左栏当前维度，焦点记忆稳定；左栏首项按 ← 回一级左栏（railRequester）；
 * - 右栏重新进入时自动定位到「已选项」，首落点不误触发切换；
 * - 选项变化由调用方做 120ms 防抖，只发最终落点请求。
 */
@Composable
internal fun DpadFilterPanel(
    dimensions: List<FilterDimension>,
    railRequester: FocusRequester? = null,
    onActiveKey: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (dimensions.isEmpty()) return
    var activeIndex by remember { mutableIntStateOf(0) }
    val safeIndex = activeIndex.coerceIn(0, dimensions.lastIndex)
    val active = dimensions[safeIndex]
    val dimKeySig = remember(dimensions) { dimensions.joinToString("|") { it.key } }
    val dimRequesters = remember(dimKeySig) { List(dimensions.size) { FocusRequester() } }
    var enterOptionGuard by remember { mutableStateOf(false) }

    // 进入右栏时定位到已选项，避免每次都从头扫；active 变化后重新计算
    val initialOption = remember(active.key, active.selectedValues, active.options) {
        active.options.indexOfFirst { it.value in active.selectedValues }.coerceAtLeast(0)
    }
    val optionRequesters = remember(active.key, active.options.size) {
        List(active.options.size) { FocusRequester() }
    }
    val firstOptionReq = optionRequesters[initialOption.coerceAtMost(optionRequesters.lastIndex)]

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // 左栏：维度（上下移动即切换右栏选项）
        Column(
            Modifier
                .width(296.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(TvSpec.Panel)
                .border(1.dp, TvSpec.Border, RoundedCornerShape(12.dp))
                .padding(8.dp)
                .focusGroup()
                .focusRestorer { dimRequesters[safeIndex] },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            dimensions.forEachIndexed { idx, dim ->
                DimensionRow(
                    dim = dim,
                    focused = idx == safeIndex,
                    hasSelection = dim.selectedValues.any { it.isNotBlank() },
                    requester = dimRequesters[idx],
                    isFirst = idx == 0,
                    leftRequester = railRequester,
                    rightRequester = firstOptionReq,
                    upRequester = if (idx == 0) null else dimRequesters[idx - 1],
                    downRequester = if (idx == dimensions.lastIndex) FocusRequester.Cancel else dimRequesters[idx + 1],
                    onFocused = {
                        activeIndex = idx
                        onActiveKey(dim.key)
                        // 从左侧进入右侧时，首落点不触发选项变更
                        enterOptionGuard = true
                    },
                )
            }
        }

        // 右栏：当前维度选项（移动焦点即选中/增删）
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(TvSpec.Panel)
                .border(1.dp, TvSpec.Border, RoundedCornerShape(12.dp))
                .padding(12.dp)
                .focusGroup()
                .focusRestorer { firstOptionReq },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    active.label,
                    color = TvSpec.AccentLight,
                    fontSize = fs(20f),
                    fontWeight = FontWeight.Bold,
                )
                active.hint?.let { h ->
                    Spacer(Modifier.width(10.dp))
                    Text(h, color = TvSpec.Dim, fontSize = fs(15f))
                }
            }
            // 用普通 Column 而非 LazyColumn：父页面已有 verticalScroll，嵌套 LazyColumn 会在无界高度下崩溃
            active.options.forEachIndexed { optIdx, opt ->
                val isSel = opt.value in active.selectedValues
                OptionRow(
                    label = opt.label,
                    selected = isSel,
                    requester = optionRequesters[optIdx],
                    leftRequester = dimRequesters[safeIndex],
                    upRequester = if (optIdx == 0) null else optionRequesters[optIdx - 1],
                    downRequester = if (optIdx == active.options.lastIndex) FocusRequester.Cancel else optionRequesters[optIdx + 1],
                    onPick = { active.onPick(opt.value) },
                    onFocused = {
                        if (enterOptionGuard) {
                            enterOptionGuard = false
                        } else {
                            active.onPick(opt.value)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DimensionRow(
    dim: FilterDimension,
    focused: Boolean,
    hasSelection: Boolean,
    requester: FocusRequester,
    isFirst: Boolean,
    leftRequester: FocusRequester?,
    rightRequester: FocusRequester,
    upRequester: FocusRequester?,
    downRequester: FocusRequester,
    onFocused: () -> Unit,
) {
    var hasFocus by remember { mutableStateOf(false) }
    val showFocus = focused || hasFocus
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (showFocus) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (hasFocus) 2.dp else 1.dp,
                color = if (hasFocus) TvSpec.FocusOutline else if (showFocus) TvSpec.FocusOutline.copy(alpha = 0.55f) else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (hasFocus) 1.03f else 1f; scaleX = s; scaleY = s }
            .focusRequester(requester)
            .focusProperties {
                if (isFirst && leftRequester != null) left = leftRequester
                right = rightRequester
                if (upRequester != null) up = upRequester
                down = downRequester
            }
            .onFocusChanged {
                val was = hasFocus
                hasFocus = it.isFocused
                if (it.isFocused && !was) onFocused()
            }
            .semantics { selected = hasSelection }
            .clickable { onFocused() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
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
            color = if (hasFocus) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(18f),
            fontWeight = if (hasFocus || showFocus) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "▸",
            color = if (hasFocus) TvSpec.FocusText else TvSpec.Accent,
            fontSize = fs(18f),
        )
    }
}

@Composable
private fun OptionRow(
    label: String,
    selected: Boolean,
    requester: FocusRequester,
    leftRequester: FocusRequester,
    upRequester: FocusRequester?,
    downRequester: FocusRequester,
    onPick: () -> Unit,
    onFocused: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .widthIn(min = 120.dp)
            .clip(shape)
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else if (selected) TvSpec.Accent else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.03f else 1f; scaleX = s; scaleY = s }
            .focusRequester(requester)
            .focusProperties {
                left = leftRequester
                if (upRequester != null) up = upRequester
                down = downRequester
            }
            .onFocusChanged {
                val was = focused
                focused = it.isFocused
                if (it.isFocused && !was) onFocused()
            }
            .semantics { this.selected = selected }
            .clickable { onPick() }
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(
                Modifier
                    .width(4.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(TvSpec.Accent),
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            label,
            color = if (focused) TvSpec.FocusText else if (selected) TvSpec.AccentLight else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start,
        )
    }
}
