@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import com.truegrid.pinwei.tvnative.data.ContentRow
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 推荐页（R21 栏目向手机对齐「推荐」；R24 内容与手机同源；R23 焦点链路重做）：
 * - 数据由 MainViewModel 调与手机完全相同的 /v1/recommend/<kind>/curated 与 filter/query 推出；
 * - 四类切换（电影/电视剧/综艺/动画）与「换一批」与手机端同口径；
 * - 行级 focusRestorer（§10），首卡显式 ← 回左栏，首行 Up 路由左栏、末行 Down 拦截；
 * - 首张海报按 ← 显式回左栏，内容区顶栏由 MainScaffold 常驻管理。
 */
@Composable
fun RecommendScreen(
    vm: MainViewModel = viewModel(),
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester? = null,
) {
    val state by vm.home.collectAsState()
    val inputMode by vm.inputMode.collectAsState()
    val firstPosterRequester = remember { FocusRequester() }
    var anchored by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.loadHome() }

    // R33：首次拿到推荐数据时锚定一张真正可见的海报。
    // 首帧焦点节点可能尚未 attach / 窗口尚未获焦，单次 requestFocus 会静默失败 → 无焦点；
    // 改为按帧重试直到首卡真正拿到焦点（anchored 由首卡 onFocusChanged 回写），最多约 1.2s。
    LaunchedEffect(state.rows.isNotEmpty()) {
        if (state.rows.isEmpty() || anchored) return@LaunchedEffect
        repeat(20) {
            withFrameNanos { }
            runCatching { firstPosterRequester.requestFocus() }
            if (anchored) return@LaunchedEffect
            delay(60)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .tvInputModeArbitrator(
                onDpad = { vm.setInputMode(TvInputMode.Dpad) },
                onPointer = { vm.setInputMode(TvInputMode.Pointer) },
            ),
    ) {
        when {
            state.loading -> LoadingState()
            state.error != null -> ErrorState(state.error!!) { vm.loadHome() }
            state.rows.isEmpty() -> EmptyState(
                onRetry = { vm.loadHome() },
                onNextBatch = { vm.nextRecoBatch() },
            )
            else -> RecommendContent(
                state = state,
                inputMode = inputMode,
                firstPosterRequester = firstPosterRequester,
                railRequester = railRequester,
                onOpenDetail = onOpenDetail,
                onSelectKind = { vm.selectRecoKind(it) },
                onNextBatch = { vm.nextRecoBatch() },
                onFirstFocus = { anchored = true },
            )
        }
    }
}

@Composable
private fun RecommendContent(
    state: com.truegrid.pinwei.tvnative.data.HomeState,
    inputMode: TvInputMode,
    firstPosterRequester: FocusRequester,
    railRequester: FocusRequester?,
    onOpenDetail: (WorkItem) -> Unit,
    onSelectKind: (String) -> Unit,
    onNextBatch: () -> Unit,
    onFirstFocus: () -> Unit = {},
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(TvSpec.RowSpacing),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(t("reco_kind"), color = TvSpec.Dim, fontSize = fs(18f))
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MainViewModel.RECO_KINDS.forEachIndexed { idx, (key, label) ->
                        RecoChip(
                            label = label,
                            selected = state.recoKind == key,
                            onClick = { onSelectKind(key) },
                            onFocused = { if (state.recoKind != key) onSelectKind(key) },
                            // §10 首行 Up 显式路由到左栏，首元素 ← 回左栏
                            modifier = if (idx == 0) Modifier.focusProperties {
                                left = railRequester ?: FocusRequester.Cancel
                                up = railRequester ?: FocusRequester.Cancel
                            } else Modifier,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                SwitchBatchButton(onClick = onNextBatch)
            }
        }
        itemsIndexed(state.rows, key = { _, row -> row.key.ifBlank { row.title } }) { idx, row ->
            PosterRow(
                row = row,
                inputMode = inputMode,
                firstItemRequester = firstPosterRequester,
                railRequester = railRequester,
                isLastRow = idx == state.rows.lastIndex,
                onOpenDetail = onOpenDetail,
                onFirstFocus = onFirstFocus,
            )
        }
        item { SpacerH(40.dp) }
    }
}

/**
 * R44：选项按钮统一视觉语法——
 * - focused：全屏唯一焦点环（2dp 金边 + FocusBg + 轻微放大）；
 * - selected：降权为轻量标识（1dp 细边 + 小圆点 + 淡金文字），绝不做实心高亮，避免与焦点抢戏；
 * - 焦点移入即确立选中（onFocused），无需再按 OK。
 */
@Composable
private fun RecoChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier
            .clip(shape)
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) TvSpec.FocusOutline else if (selected) TvSpec.Accent else TvSpec.Border,
                shape,
            )
            .graphicsLayer { val s = if (focused) 1.06f else 1f; scaleX = s; scaleY = s }
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .semantics { this.selected = selected }
            .onFocusChanged {
                val was = focused
                focused = it.isFocused
                if (it.isFocused && !was) onFocused?.invoke()
            }
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(Modifier.size(7.dp).clip(RoundedCornerShape(999.dp)).background(TvSpec.Accent))
            Spacer(Modifier.width(7.dp))
        }
        Text(
            label,
            color = if (focused) TvSpec.FocusText else if (selected) TvSpec.AccentLight else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun PosterRow(
    row: ContentRow,
    inputMode: TvInputMode,
    firstItemRequester: FocusRequester,
    railRequester: FocusRequester?,
    isLastRow: Boolean,
    onOpenDetail: (WorkItem) -> Unit,
    onFirstFocus: () -> Unit = {},
) {
    val listState = rememberLazyListState()
    val degradeLevel = rememberScrollDegrade(listState)
    // R57：焦点所在行的栏目标题同步高亮加粗（参考 Stremio 三层联动）
    var rowFocused by remember { mutableStateOf(false) }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    color = if (rowFocused) TvSpec.FocusText else TvSpec.Text,
                    fontSize = fs(24f),
                    fontWeight = FontWeight.Bold,
                )
                if (row.subtitle.isNotBlank()) {
                    Spacer(Modifier.size(14.dp))
                    Text(
                        text = row.subtitle,
                        color = TvSpec.AccentLight,
                        fontSize = fs(16f),
                        maxLines = 1,
                    )
                }
            }
        }
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .focusRestorer { firstItemRequester }
                .draggableRow(listState),
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(TvSpec.CardSpacing),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            items(row.items, key = { it.itemKey }) { item ->
                PosterCard(
                    item = item,
                    onClick = { onOpenDetail(item) },
                    inputMode = inputMode,
                    degradeLevel = degradeLevel,
                    onFocusChanged = { rowFocused = it },
                    modifier = Modifier
                        .then(
                            if (item == row.items.first()) Modifier
                                .focusRequester(firstItemRequester)
                                .onFocusChanged { if (it.isFocused) onFirstFocus() }
                            else Modifier
                        )
                        .focusProperties {
                            if (item == row.items.first()) left = railRequester ?: FocusRequester.Cancel
                            if (item == row.items.last()) right = FocusRequester.Cancel
                            // §10 末行 Down 拦截防掉焦
                            if (isLastRow) down = FocusRequester.Cancel
                        },
                    testTag = "poster_${row.title}_${item.id}",
                )
            }
        }
    }
}

@Composable
private fun SwitchBatchButton(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Accent, RoundedCornerShape(999.dp))
            .graphicsLayer { val s = if (focused) 1.05f else 1f; scaleX = s; scaleY = s }
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            t("change_batch"),
            color = if (focused) TvSpec.FocusText else TvSpec.AccentLight,
            fontSize = fs(16f),
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun LoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = TvSpec.Accent, modifier = Modifier.size(48.dp))
            SpacerH(16.dp)
            Text(t("loading_curated"), color = TvSpec.Dim, fontSize = fs(20f))
        }
    }
}

@Composable
private fun ErrorState(msg: String, retry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("加载失败", color = TvSpec.Text, fontSize = fs(28f), fontWeight = FontWeight.Bold)
            SpacerH(8.dp)
            Text(msg, color = TvSpec.Dim, fontSize = fs(16f))
            SpacerH(16.dp)
            Button(onClick = retry) { Text(t("retry")) }
        }
    }
}

/** 设计书 A7 空态：「暂无推荐内容」+ 重试入口，不空屏 */
@Composable
private fun EmptyState(onRetry: () -> Unit, onNextBatch: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t("empty_recommend"), color = TvSpec.Dim, fontSize = fs(24f))
            SpacerH(16.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = onNextBatch) { Text(t("change_batch")) }
                Button(onClick = onRetry) { Text(t("retry")) }
            }
        }
    }
}

@Composable
private fun SpacerH(h: Dp) {
    Spacer(Modifier.height(h))
}
