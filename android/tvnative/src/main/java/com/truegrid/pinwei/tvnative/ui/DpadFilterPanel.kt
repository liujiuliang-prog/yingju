@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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

/** 一个筛选维度：一行「维度：已选汇总」+ 按需浮层下拉选项 */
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

/** 2.69.0：遥控器确认键判定（中心 OK / 键盘回车 / 小键盘回车） */
private fun isConfirmKeyCode(keyCode: Int): Boolean =
    keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
        keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
        keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER

private const val SUMMARY_MIN_ITEM_DP = 96f
private const val SUMMARY_GAP_DP = 6f
private const val OPTION_MIN_ITEM_DP = 112f
private const val OPTION_GAP_DP = 10f

/**
 * 2.62-33 + 2.62-40：L2/L3 焦点迁移期间临时屏蔽外层页面 verticalScroll 的 bringIntoView 自动上卷。
 * calculateScrollDistance 返回 0f 即「本次焦点请求不产生任何滚动距离」；
 * L3 内部多行 verticalScroll 的焦点跟随滚动仍由下方 LaunchedEffect 显式驱动（§3.6 保留）。
 */
internal object NoScrollBringIntoViewSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, viewportSize: Float): Float = 0f
}

/** 页面级包装：把 CompactFilterBar 的焦点迁移抑制状态映射为外层滚动容器的 BringIntoViewSpec */
@Composable
internal fun WithOuterFocusScrollGuard(
    suppressed: Boolean,
    content: @Composable () -> Unit,
) {
    val defaultSpec = LocalBringIntoViewSpec.current
    CompositionLocalProvider(
        LocalBringIntoViewSpec provides (if (suppressed) NoScrollBringIntoViewSpec else defaultSpec),
        content = content,
    )
}

/**
 * 紧凑遥控器筛选栏（L2 顶部横栏 + L3 浮层下拉），三级焦点契约：
 * - L2 任意胶囊 ↑ 回 L1 左栏；←→ 同行、↑↓ 跨行按确定性网格 MenuGrid，零斜跳；
 * - L2 已展开时 ↓ 进 L3，未展开时 ↓ 直达海报区；OK/鼠标左键展开或收起；
 * - L3 选项按最小路径网格排列（等宽列 + 末行左对齐），↑↓ 严格同列、←→ 严格同行；
 *   首行 ↑ 回 L2 触发胶囊，其余 ↑ 同列上移；BACK / 右键收起并还焦触发胶囊；
 * - 2.62-26：展开初焦落在「当前选中值」（地区「全部」落「全部」、排序「热度」落「热度」），
 *   无选中才落首项；不再落触发胶囊物理正下方同列的无关选项；选中变化不重拉焦点（2.62-32 双端点回归）；
 * - 2.62-33 + 2.62-40：跨 L2 切换 / collapse 还焦 / L3 首行 ↑ 三类焦点迁移一律关闭外层
 *   bringIntoView 自动滚动；切换先静默收起并重置下拉滚动与行偏移，保留 L3 内部焦点跟随滚动；
 * - 单选即收起；多选 / 区间维度保持展开；清空项单点收起。
 */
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
    /** 保留参数兼容：当前所有页面统一浮层下拉 */
    dropdownMode: Boolean = true,
    /** L2 横栏左侧紧邻控件的 requester（推荐页类型胶囊末项 → 排序胶囊首项），保证横栏左右不断链 */
    leadingRequester: FocusRequester? = null,
    /** 外部注入 L2 首胶囊 requester，供左侧控件 right 直连 */
    firstSummaryRequester: FocusRequester? = null,
    /** 2.62-33 + 2.62-40：L2/L3 焦点迁移时通知外层页面临时关闭 bringIntoView 自动滚动 */
    onFocusTransfer: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (dimensions.isEmpty()) return
    var expandedKey by remember { mutableStateOf<String?>(null) }
    val dimKeySig = remember(dimensions) { dimensions.joinToString("|") { it.key } }
    val fallbackSummaryRequesters = remember(dimKeySig) { List(dimensions.size) { FocusRequester() } }
    val summaryRequesters = if (firstSummaryRequester != null) {
        fallbackSummaryRequesters.toMutableList().also { it[0] = firstSummaryRequester }
    } else fallbackSummaryRequesters
    val active = dimensions.firstOrNull { it.key == expandedKey }
    val activeIdx = dimensions.indexOfFirst { it.key == expandedKey }.coerceAtLeast(0)

    val optionCount = active?.options?.size ?: 0
    val optionRequesters = remember(active?.key, optionCount) { List(optionCount) { FocusRequester() } }
    var pendingFocusOption by remember { mutableStateOf(false) }
    var pendingReturnKey by remember { mutableStateOf<String?>(null) }

    var barWidthPx by remember { mutableIntStateOf(0) }
    var summaryHeightPx by remember { mutableIntStateOf(0) }
    var dropdownWidthPx by remember { mutableIntStateOf(0) }
    var dropdownHeightPx by remember { mutableIntStateOf(0) }
    var focusedOptionIdx by remember { mutableIntStateOf(-1) }
    var rowOffsets by remember { mutableStateOf<Map<Int, Pair<Float, Float>>>(emptyMap()) }
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val barWidthDp = if (barWidthPx > 0) with(density) { barWidthPx.toDp().value } else 0f
    val dropdownWidthDp = if (dropdownWidthPx > 0) with(density) { dropdownWidthPx.toDp().value } else 0f

    // L2 顶栏优先单行（M10 紧凑胶囊栏），仅当单排放不下时才用最小路径换行
    val summaryMaxCols = MenuGrid.maxColumns(barWidthDp, SUMMARY_MIN_ITEM_DP, SUMMARY_GAP_DP)
    val summaryCols = if (dimensions.size <= summaryMaxCols) dimensions.size.coerceAtLeast(1)
    else MenuGrid.bestColumns(dimensions.size, summaryMaxCols)
    val summaryRows = MenuGrid.rowCount(dimensions.size, summaryCols)
    val summaryCellWidth = if (summaryCols > 0 && barWidthDp > 0f) {
        ((barWidthDp - SUMMARY_GAP_DP * (summaryCols - 1)) / summaryCols).dp
    } else 140.dp

    val optionCols = MenuGrid.bestColumns(
        optionCount,
        MenuGrid.maxColumns(dropdownWidthDp, OPTION_MIN_ITEM_DP, OPTION_GAP_DP),
    )
    val optionRows = MenuGrid.rowCount(optionCount, optionCols)
    val optionCellWidth = if (optionCols > 0 && dropdownWidthDp > 0f) {
        ((dropdownWidthDp - OPTION_GAP_DP * (optionCols - 1)) / optionCols).dp
    } else 140.dp

    /**
     * 2.62-26：展开初焦落「当前选中值」（地区「全部」落「全部」、排序「热度」落「热度」），
     * 无选中才落首项；2.62-32：仅按 active?.key 重算，选中变化绝不重拉焦点，
     * 否则区间维度选第一个端点后焦点被强拉回，表现为「只支持单选」。
     */
    val entryOptionIdx = remember(active?.key) {
        val selected = active?.selectedValues.orEmpty()
        active?.options?.indexOfFirst { it.value in selected }?.takeIf { it >= 0 } ?: 0
    }

    /** 2.62-33 + 2.62-40：切换维度 / 收起下拉时静默重置内部滚动与行偏移 */
    var dropdownResetToken by remember { mutableIntStateOf(0) }
    fun silentResetDropdown() {
        focusedOptionIdx = -1
        rowOffsets = emptyMap()
        dropdownResetToken++
    }
    LaunchedEffect(dropdownResetToken) {
        if (dropdownResetToken > 0) runCatching { scrollState.scrollTo(0) }
    }

    // 2.62-33 + 2.62-40：焦点迁移前同步通知外层临时关闭 bringIntoView，焦点立即迁移（零延迟），
    // 抑制窗口覆盖 bringIntoView 的异步执行帧后再恢复外层滚动；不阻塞焦点，避免焦点落空。
    // 恢复任务走普通 Job 引用而非 Compose State，避免焦点请求后立刻触发重组干扰焦点事务。
    val focusScope = rememberCoroutineScope()
    val releaseJob = remember { arrayOfNulls<Job>(1) }
    fun focusWithoutOuterScroll(target: FocusRequester?) {
        if (target == null) return
        onFocusTransfer(true)
        runCatching { target.requestFocus() }
        releaseJob[0]?.cancel()
        releaseJob[0] = focusScope.launch {
            // 跨过 bringIntoView 异步执行的两帧后恢复外层滚动（用帧而非 delay，避免测试时钟挂起）
            withFrameNanos { }
            withFrameNanos { }
            onFocusTransfer(false)
        }
    }

    fun collapse(toSummary: Boolean = true) {
        val triggerKey = active?.key
        val idx = activeIdx
        expandedKey = null
        pendingReturnKey = null
        silentResetDropdown()
        if (toSummary) {
            val newIdx = dimensions.indexOfFirst { it.key == triggerKey }
            val targetIdx = if (newIdx >= 0) newIdx else idx
            if (targetIdx in summaryRequesters.indices) {
                focusWithoutOuterScroll(summaryRequesters[targetIdx])
            }
            if (newIdx < 0) pendingReturnKey = triggerKey
        }
    }

    BackHandler(enabled = active != null) { collapse() }

    LaunchedEffect(expandedKey, pendingFocusOption, optionCount, dropdownWidthPx, entryOptionIdx) {
        if (expandedKey != null && active != null && optionRequesters.isNotEmpty()) {
            pendingFocusOption = false
            val target = entryOptionIdx.coerceIn(0, optionRequesters.lastIndex)
            // 2.69.0：真机首帧 L3 选项可能尚未完成布局/挂载，requestFocus 会静默失败；
            // 连续多帧重试直到焦点真正落进选项（focusedOptionIdx >= 0），避免下拉出现却进不去。
            repeat(12) {
                if (focusedOptionIdx >= 0) return@LaunchedEffect
                withFrameNanos { }
                focusWithoutOuterScroll(optionRequesters[target])
            }
        }
    }

    // 焦点跟随滚动：聚焦行超出可视高度时平滑滚动，避免 720p + overscan 下焦点出屏
    LaunchedEffect(focusedOptionIdx, optionCols, optionRows, dropdownHeightPx) {
        if (focusedOptionIdx < 0 || optionRows <= 1) return@LaunchedEffect
        val row = MenuGrid.rowOf(focusedOptionIdx, optionCols)
        val pos = rowOffsets[row] ?: return@LaunchedEffect
        val viewH = dropdownHeightPx.toFloat()
        if (viewH <= 0f) return@LaunchedEffect
        val top = pos.first
        val bottom = top + pos.second
        if (bottom > viewH || top < 0f) {
            runCatching { scrollState.animateScrollTo(maxOf(0f, top - 8f).toInt()) }
        }
    }

    LaunchedEffect(dimKeySig, pendingReturnKey, expandedKey) {
        val k = pendingReturnKey
        if (k != null && expandedKey == null) {
            pendingReturnKey = null
            val idx = dimensions.indexOfFirst { it.key == k }
            if (idx >= 0) focusWithoutOuterScroll(summaryRequesters[idx])
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { barWidthPx = it.width }
            .onPreviewKeyEvent { ev ->
                if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BACK && active != null) {
                    collapse()
                    true
                } else false
            },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .onSizeChanged { summaryHeightPx = it.height },
        ) {
            // L2：确定性网格胶囊栏（最小路径换行，等宽列，末行左对齐）
            repeat(summaryRows) { r ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SUMMARY_GAP_DP.dp),
                ) {
                    repeat(summaryCols) { c ->
                        val idx = r * summaryCols + c
                        if (idx >= dimensions.size) return@repeat
                        val dim = dimensions[idx]
                        val isExpanded = dim.key == expandedKey
                        var hasFocus by remember(dim.key) { mutableStateOf(false) }
                        val isDefault = dim.summary == opt("all") || dim.summary == opt("any")
                        val shownText = if (isDefault) dim.label else compactFilterSummary(dim.summary)
                        // 2.62-26：展开胶囊 ↓ 与展开初焦一致，落当前选中值（无选中落首项）
                        val targetOption = if (isExpanded) {
                            optionRequesters.getOrNull(entryOptionIdx.coerceIn(0, optionRequesters.lastIndex))
                        } else null
                        val downReq = when {
                            targetOption != null -> targetOption
                            posterReady -> posterRequester
                            else -> null
                        }
                        FilterSummaryChip(
                            text = shownText,
                            chosen = isExpanded || !isDefault,
                            expanded = isExpanded,
                            testTag = "filter_summary_${dim.key}",
                            requester = summaryRequesters[idx],
                            contentRequester = if (idx == 0) contentRequester else null,
                            modifier = Modifier
                                .width(summaryCellWidth)
                                .focusProperties {
                                    // ←→ 按视觉行连续遍历（行末接下一行首），保证换行后全维度可达
                                    left = (if (idx > 0) summaryRequesters[idx - 1] else (leadingRequester ?: railRequester))
                                        ?.orCancel() ?: FocusRequester.Cancel
                                    right = summaryRequesters.getOrNull(idx + 1)?.orCancel() ?: FocusRequester.Cancel
                                    up = railRequester?.orCancel() ?: FocusRequester.Cancel
                                    // 已展开 ↓ 进 L3，未展开 ↓ 直达海报区（R61/R71 最少按键路径）
                                    down = downReq?.orCancel() ?: FocusRequester.Cancel
                                }
                                .onFocusChanged { hasFocus = it.isFocused }
                                .semantics { selected = isExpanded },
                            hasFocus = hasFocus,
                            onClick = {
                                // 菜单类一次左键落焦+执行；遥控器 OK 展开或收起
                                if (expandedKey == dim.key) {
                                    collapse(toSummary = true)
                                } else {
                                    // 2.62-33 + 2.62-40：跨 L2 切换先静默收起旧下拉并重置滚动/行偏移
                                    silentResetDropdown()
                                    expandedKey = onActiveKey(dim.key)
                                    pendingFocusOption = true
                                }
                            },
                        )
                    }
                }
                if (r < summaryRows - 1) Spacer(Modifier.height(8.dp))
            }
        }

        // L3：浮层下拉（不重排下方内容，焦点锁入网格内）
        if (dropdownMode && active != null && optionCount > 0) {
            val topPad = if (summaryHeightPx > 0) with(density) { summaryHeightPx.toDp() } + 6.dp else 0.dp
            val keepOpen = (active.keepDropdownAfterPick || !active.singleSelect) && active.options.isNotEmpty()
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = topPad)
                    // 浮层必须有有限最大高度，内部 Column.verticalScroll 才可滚动；同时保证 720p overscan 不出屏
                    .heightIn(max = 520.dp)
                    .zIndex(3f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(TvSpec.Card)
                    .border(1.dp, TvSpec.Border, RoundedCornerShape(14.dp))
                    .padding(12.dp)
                    .onSizeChanged {
                        dropdownWidthPx = (it.width - with(density) { 24.dp.toPx() }).toInt().coerceAtLeast(0)
                        dropdownHeightPx = (it.height - with(density) { 24.dp.toPx() }).toInt().coerceAtLeast(0)
                    }
                    .onPreviewKeyEvent { ev ->
                        if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                            collapse()
                            true
                        } else false
                    }
                    .testTag("filter_dropdown_${active.key}"),
            ) {
                Column(
                    Modifier.verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                    repeat(optionRows) { r ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coords ->
                                    val p = coords.positionInParent()
                                    rowOffsets = rowOffsets + (r to (p.y to coords.size.height.toFloat()))
                                },
                            horizontalArrangement = Arrangement.spacedBy(OPTION_GAP_DP.dp),
                        ) {
                            repeat(optionCols) { c ->
                                val idx = r * optionCols + c
                                if (idx >= optionCount) return@repeat
                                val opt = active.options[idx]
                                val isSel = opt.value in active.selectedValues
                                val leftIdx = MenuGrid.neighbor(idx, optionCols, optionCount, 0, -1)
                                val rightIdx = MenuGrid.neighbor(idx, optionCols, optionCount, 0, 1)
                                val upIdx = MenuGrid.neighbor(idx, optionCols, optionCount, -1, 0)
                                val downIdx = MenuGrid.neighbor(idx, optionCols, optionCount, 1, 0)
                                FilterOptionChip(
                                    label = opt.label,
                                    isSel = isSel,
                                    testTag = "filter_${active.key}_opt_${opt.value}",
                                    requester = optionRequesters[idx],
                                    modifier = Modifier
                                        .width(optionCellWidth)
                                        .focusProperties {
                                            left = leftIdx?.let { optionRequesters[it] }?.orCancel() ?: FocusRequester.Cancel
                                            right = rightIdx?.let { optionRequesters[it] }?.orCancel() ?: FocusRequester.Cancel
                                            // 首行 ↑ 由下拉容器 onPreviewKeyEvent 接管（需关闭外层 bringIntoView），
                                            // 其余 ↑ 严格同列上移；此处保持纯属性，禁止副作用
                                            up = upIdx?.let { optionRequesters[it] }?.orCancel()
                                                ?: FocusRequester.Cancel
                                            down = downIdx?.let { optionRequesters[it] }?.orCancel()
                                                ?: FocusRequester.Cancel
                                        }
                                        .onFocusChanged {
                                            focusedOptionIdx = when {
                                                it.isFocused -> idx
                                                focusedOptionIdx == idx -> -1
                                                else -> focusedOptionIdx
                                            }
                                        }
                                        // 2.62-33 + 2.62-40：L3 首行 ↑ 回 L2 触发胶囊时关闭外层 bringIntoView；
                                        // 按选项自身注册按键（纯属性 focusProperties 不可带副作用，否则会被遍历求值误触发）
                                        .onPreviewKeyEvent { ev ->
                                            if (upIdx == null && ev.type == KeyEventType.KeyDown &&
                                                ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP
                                            ) {
                                                val back = summaryRequesters.getOrNull(activeIdx)
                                                if (back != null) {
                                                    focusWithoutOuterScroll(back)
                                                    true
                                                } else false
                                            } else false
                                        },
                                    onClick = {
                                        active.onPick(opt.value)
                                        // 2.62-32：多选/区间维度保持展开时，鼠标点击落焦到所点选项；
                                        // 不重拉「当前选中值」，避免双端点无法连续选择
                                        if (!keepOpen || opt.value.isBlank()) collapse(toSummary = true)
                                        else focusWithoutOuterScroll(optionRequesters[idx])
                                    },
                                )
                            }
                        }
                        if (r < optionRows - 1) Spacer(Modifier.height(8.dp))
                    }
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

/** L2 汇总胶囊：与 L3 选项共用同一视觉契约（2dp 白环 + 1.04 缩放 / 1dp Border / 6dp 中性圆点） */
@Composable
private fun FilterSummaryChip(
    text: String,
    chosen: Boolean,
    expanded: Boolean,
    testTag: String,
    requester: FocusRequester,
    contentRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
    hasFocus: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier
            .clip(shape)
            .background(TvSpec.Card)
            .border(
                width = if (hasFocus) 2.dp else 1.dp,
                color = if (hasFocus) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (hasFocus) 1.04f else 1f; scaleX = s; scaleY = s }
            .testTag(testTag)
            .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
            // 2.69.0：OK 由菜单节点显式裁决（KeyDown 执行一次、KeyUp 吞掉），
            // 不依赖 clickable 的按键时序，确保遥控器按 OK 必能展开/收起下拉
            .onPreviewKeyEvent { ev ->
                if (!isConfirmKeyCode(ev.nativeKeyEvent.keyCode)) return@onPreviewKeyEvent false
                if (ev.type == KeyEventType.KeyDown) onClick()
                true
            }
            .clickableTvRequester(requester = requester, singleClick = true, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (chosen) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (hasFocus) TvSpec.FocusText else TvSpec.Text),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            color = if (hasFocus) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(17f),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(2.dp))
        Text(
            if (expanded) "▴" else "▾",
            color = if (hasFocus) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(14f),
        )
    }
}

/** L3 筛选项胶囊：同底色、唯一白环焦点、选中仅加粗 + 6dp 中性圆点 */
@Composable
private fun FilterOptionChip(
    label: String,
    isSel: Boolean,
    testTag: String,
    requester: FocusRequester,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var hasFocus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier
            .clip(shape)
            .background(TvSpec.Card)
            .border(
                width = if (hasFocus) 2.dp else 1.dp,
                color = if (hasFocus) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (hasFocus) 1.04f else 1f; scaleX = s; scaleY = s }
            .testTag(testTag)
            .onFocusChanged { hasFocus = it.isFocused }
            .semantics { selected = isSel }
            // 2.69.0：L3 选项同样显式裁决 OK，避免遥控器确认无响应
            .onPreviewKeyEvent { ev ->
                if (!isConfirmKeyCode(ev.nativeKeyEvent.keyCode)) return@onPreviewKeyEvent false
                if (ev.type == KeyEventType.KeyDown) onClick()
                true
            }
            .clickableTvRequester(requester = requester, singleClick = true, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isSel) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (hasFocus) TvSpec.FocusText else TvSpec.Text),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                label,
                color = if (hasFocus) TvSpec.FocusText else TvSpec.Text,
                fontSize = fs(18f),
                fontWeight = if (hasFocus || isSel) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
