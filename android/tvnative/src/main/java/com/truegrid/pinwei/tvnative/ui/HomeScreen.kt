@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.truegrid.pinwei.tvnative.data.ContentRow
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 首页：多行横向海报墙 + TV 焦点系统（按《新架构注意事项》）
 * - 首次进入锚定首张海报，避免"无焦点导致遥控器按键失效"
 * - 每行 focusRestorer() 记忆上下切行前的位置，切回不回第 1 张
 * - 边缘防丢失：首行 Up→顶栏，末行 Down→Cancel，左右到头→Cancel
 * - 顶栏独立 focusGroup，与海报墙用 FocusRequester 显式衔接
 */
@Composable
fun HomeScreen(
    vm: MainViewModel = viewModel(),
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
) {
    val state by vm.home.collectAsState()
    val inputMode by vm.inputMode.collectAsState()
    val wallRequester = remember { FocusRequester() }
    val firstPosterRequester = remember { FocusRequester() }
    val topBarRequester = contentRequester ?: remember { FocusRequester() }

    // 首次进入首页触发数据加载。HomeState 默认 loading=true，
    // 若不显式调用 loadHome()，状态永远停在 loading，表现为「正在加载精选…」无限转圈。
    // Unit 作为 key：HomeScreen 每次重新进入组合（如从详情页返回）才触发一次，加载/重组不重复。
    LaunchedEffect(Unit) {
        vm.loadHome()
    }

    // 从详情页返回时，若焦点节点被销毁，延迟一帧重新锚定，避免"焦点隐身"
    LaunchedEffect(state.rows.isNotEmpty()) {
        if (state.rows.isNotEmpty()) {
            runCatching { firstPosterRequester.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            // 根节点仲裁：方向键切 Dpad / 鼠标移动滚轮切 Pointer（单一激活源）
            .tvInputModeArbitrator(
                onDpad = { vm.setInputMode(TvInputMode.Dpad) },
                onPointer = { vm.setInputMode(TvInputMode.Pointer) },
            ),
    ) {
        when {
            state.loading -> LoadingState()
            state.error != null -> ErrorState(state.error!!) { vm.loadHome() }
            state.rows.isEmpty() -> EmptyState(onRetry = { vm.loadHome() })
            else -> HomeContent(
                rows = state.rows,
                inputMode = inputMode,
                switchingKey = state.switchingKey,
                wallRequester = wallRequester,
                firstPosterRequester = firstPosterRequester,
                topBarRequester = topBarRequester,
                railRequester = railRequester,
                onOpenDetail = onOpenDetail,
                onSwitchRow = { key -> vm.switchRow(key) },
            )
        }
    }
}

@Composable
private fun HomeContent(
    rows: List<ContentRow>,
    inputMode: TvInputMode,
    switchingKey: String,
    wallRequester: FocusRequester,
    firstPosterRequester: FocusRequester,
    topBarRequester: FocusRequester,
    railRequester: FocusRequester?,
    onOpenDetail: (WorkItem) -> Unit,
    onSwitchRow: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(wallRequester)
            .focusGroup(),
        contentPadding = PaddingValues(
            horizontal = TvSpec.SafeHorizontal,
            vertical = TvSpec.SafeVertical,
        ),
        verticalArrangement = Arrangement.spacedBy(TvSpec.RowSpacing),
    ) {
        item { TopBar(topBarRequester, railRequester) }
        items(rows, key = { row -> row.key.ifBlank { row.title } }) { row ->
            val index = rows.indexOf(row)
            PosterRow(
                row = row,
                isFirstRow = index == 0,
                isLastRow = index == rows.lastIndex,
                inputMode = inputMode,
                switching = switchingKey == row.key,
                topBarRequester = topBarRequester,
                firstItemRequester = if (index == 0) firstPosterRequester else remember { FocusRequester() },
                railRequester = railRequester,
                onOpenDetail = onOpenDetail,
                onSwitchRow = { onSwitchRow(row.key) },
            )
        }
        item { SpacerH(40.dp) }
    }
}

@Composable
private fun TopBar(requester: FocusRequester, railRequester: FocusRequester?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .focusRequester(requester)
            .focusable(true)
            // D6：顶栏按 ← 进入左侧栏
            .focusProperties { left = railRequester ?: FocusRequester.Cancel },
    ) {
        // FB-055：全部精简，顶部不再重复显示栏目语义（「品味」品牌已在左边栏，此处仅保留焦点锚点）
        Box(Modifier.size(12.dp).background(TvSpec.Accent, CircleShape))
    }
}

@Composable
private fun PosterRow(
    row: ContentRow,
    isFirstRow: Boolean,
    isLastRow: Boolean,
    inputMode: TvInputMode,
    switching: Boolean,
    topBarRequester: FocusRequester,
    firstItemRequester: FocusRequester,
    railRequester: FocusRequester?,
    onOpenDetail: (WorkItem) -> Unit,
    onSwitchRow: () -> Unit,
) {
    // 行级滚动降级检测：高速滑动时该行卡片降 T0、暂停大图解码
    val listState = rememberLazyListState()
    val degradeLevel = rememberScrollDegrade(listState)

    // 行级焦点记忆 + 上下边缘防丢失
    val rowModifier = Modifier
        .fillMaxWidth()
        .focusRestorer { firstItemRequester }
        .focusProperties {
            exit = { direction ->
                when (direction) {
                    FocusDirection.Up -> if (isFirstRow) topBarRequester else FocusRequester.Default
                    FocusDirection.Down -> if (isLastRow) FocusRequester.Cancel else FocusRequester.Default
                    else -> FocusRequester.Default
                }
            }
        }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    color = TvSpec.Text,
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
            // FB-039/D1：换一批放在各栏目右侧，仅换该行
            RowSwitchButton(switching = switching, onClick = onSwitchRow)
        }
        LazyRow(
            modifier = rowModifier.draggableRow(listState),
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
                    modifier = Modifier
                        .then(
                            if (item == row.items.first()) Modifier.focusRequester(firstItemRequester)
                            else Modifier
                        )
                        .focusProperties {
                            // D6：最左海报按 ← 进入左侧栏；其余左右到头 Cancel
                            if (item == row.items.first()) left = railRequester ?: FocusRequester.Cancel
                            if (item == row.items.last()) right = FocusRequester.Cancel
                        },
                    testTag = "poster_${row.title}_${item.id}",
                )
            }
        }
    }
}

@Composable
private fun RowSwitchButton(switching: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
            .background(if (focused) TvSpec.Accent else TvSpec.Card)
            .border(1.dp, TvSpec.Accent, androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
            .scale(if (focused) 1.05f else 1f)
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = !switching, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (switching) t("changing") else t("change_batch"),
            color = if (focused) TvSpec.OnAccent else TvSpec.Accent,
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
            Text(t("loading"), color = TvSpec.Dim, fontSize = fs(20f))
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
private fun EmptyState(onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t("empty_recommend"), color = TvSpec.Dim, fontSize = fs(24f))
            SpacerH(16.dp)
            Button(onClick = onRetry) { Text(t("retry")) }
        }
    }
}

@Composable
private fun SpacerH(h: Dp) {
    Spacer(Modifier.height(h))
}
