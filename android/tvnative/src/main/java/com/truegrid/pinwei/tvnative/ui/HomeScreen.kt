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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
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
    onLogin: () -> Unit = {},
    /** liu 8223950217：推荐空态直达口味测试 */
    onOpenTasteQuiz: () -> Unit = {},
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
    /** 左栏是否持有焦点：避免切回推荐页时首帧锚定抢走用户正在操作的左栏焦点 */
    railFocused: State<Boolean> = mutableStateOf(false),
) {
    val state by vm.home.collectAsState()
    val auth by vm.auth.collectAsState()
    val myMarks by vm.myMarks.collectAsState()
    val taste by vm.taste.collectAsState()
    val likedPeople by vm.likedPeople.collectAsState()
    val tasteError by vm.tasteError.collectAsState()
    val inputMode by vm.inputMode.collectAsState()
    val firstPosterRequester = remember { FocusRequester() }
    val fallbackContentReq = remember { FocusRequester() }
    val firstContentReq = contentRequester ?: fallbackContentReq
    val chipRequesters = remember { List(MainViewModel.RECO_KINDS.size) { FocusRequester() } }
    // 用户切换类型后按帧还焦到选中胶囊（双保险：rows 保留已使节点不卸载，这里兜住重组竞态）
    var pendingKindFocus by remember { mutableStateOf<String?>(null) }
    var anchored by remember { mutableStateOf(false) }
    // M8：无偏好不请求策展 24 部，推荐为空；登录态决定空态引导文案
    val hasPref = auth.isLoggedIn && (
        taste != null || myMarks.isNotEmpty() ||
            likedPeople.first.isNotEmpty() || likedPeople.second.isNotEmpty()
        )
    val isCalibrated = auth.isLoggedIn && auth.user?.calibrated == true

    LaunchedEffect(hasPref, auth.isLoggedIn, auth.user?.calibrated, tasteError) {
        when {
            hasPref -> vm.loadHome()
            // 2.62-15：已测完且 calibrated=true，或画像加载失败时，绝不清掉已存在的推荐
            isCalibrated -> Unit
            tasteError != null -> Unit
            else -> vm.clearHomeForNoPreference()
        }
    }

    // R33：首次拿到推荐数据时锚定一张真正可见的海报。
    // 首帧焦点节点可能尚未 attach / 窗口尚未获焦，单次 requestFocus 会静默失败 → 无焦点；
    // 改为按帧重试直到首卡真正拿到焦点（anchored 由首卡 onFocusChanged 回写），最多约 1.2s。
    LaunchedEffect(state.rows.isNotEmpty()) {
        if (state.rows.isEmpty() || anchored) return@LaunchedEffect
        repeat(20) {
            // 用户正在左栏选菜单时不抢焦；冷启动（左栏无焦点）仍锚定首卡
            if (railFocused.value) return@LaunchedEffect
            withFrameNanos { }
            runCatching { firstPosterRequester.requestFocus() }
            if (anchored) return@LaunchedEffect
            delay(60)
        }
    }

    LaunchedEffect(pendingKindFocus) {
        val kind = pendingKindFocus ?: return@LaunchedEffect
        try {
            val idx = MainViewModel.RECO_KINDS.indexOfFirst { it.first == kind }
            if (idx in chipRequesters.indices) {
                repeat(10) {
                    withFrameNanos { }
                    if (railFocused.value) return@LaunchedEffect
                    runCatching { chipRequesters[idx].requestFocus() }
                    delay(40)
                }
            }
        } finally {
            pendingKindFocus = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TvSpec.Bg),
    ) {
        // 2.62-15：类型胶囊提升到内容区之外——加载 / 空 / 错误态同样存在且保持焦点，
        // 切换空类别不会卸载焦点节点导致落回左栏「趋势」跳页
        RecoTopBar(
            state = state,
            railRequester = railRequester,
            firstContentReq = firstContentReq,
            firstPosterRequester = firstPosterRequester,
            chipRequesters = chipRequesters,
            onSelectKind = { kind ->
                // 切换期间禁止首卡锚定抢走类型胶囊焦点
                anchored = true
                pendingKindFocus = kind
                vm.selectRecoKind(kind)
            },
            onSelectSort = { vm.selectRecoSort(it) },
            onNextBatch = { vm.nextRecoBatch() },
        )
        if (tasteError != null && state.rows.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = TvSpec.SafeHorizontal),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    t("reco_taste_failed") + "：" + tasteError,
                    color = TvSpec.Danger, fontSize = fs(16f), modifier = Modifier.weight(1f),
                )
                TvButton(t("retry"), onClick = { vm.retryLoadTaste() })
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                state.rows.isNotEmpty() -> RecommendContent(
                    state = state,
                    inputMode = inputMode,
                    firstPosterRequester = firstPosterRequester,
                    railRequester = railRequester,
                    firstChipRequester = firstContentReq,
                    onOpenDetail = onOpenDetail,
                    onFirstFocus = { anchored = true },
                )
                state.loading -> LoadingState()
                tasteError != null -> ErrorState(t("reco_taste_failed") + "：" + tasteError) { vm.retryLoadTaste() }
                state.error != null -> ErrorState(state.error!!) { vm.loadHome() }
                // 2.62-15：空态文案区分「本类别暂无」与「确实未测」
                hasPref || isCalibrated -> CategoryEmptyState()
                else -> EmptyState(
                    isLoggedIn = auth.isLoggedIn,
                    calibrated = auth.user?.calibrated == true,
                    onLogin = onLogin,
                    onOpenTasteQuiz = onOpenTasteQuiz,
                )
            }
        }
    }
}

@Composable
private fun RecoTopBar(
    state: com.truegrid.pinwei.tvnative.data.HomeState,
    railRequester: FocusRequester?,
    firstContentReq: FocusRequester,
    firstPosterRequester: FocusRequester,
    chipRequesters: List<FocusRequester>,
    onSelectKind: (String) -> Unit,
    onSelectSort: (String) -> Unit,
    onNextBatch: () -> Unit,
) {
    val hasRows = state.rows.isNotEmpty()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(t("reco_kind"), color = TvSpec.Dim, fontSize = fs(18f))
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MainViewModel.RECO_KINDS.forEachIndexed { idx, (key, _) ->
                RecoChip(
                    // R23：类型胶囊走五语词表（复用 I18nOptions type_*）
                    label = opt(MainViewModel.recoKindLabelKey(key)),
                    selected = state.recoKind == key,
                    // F1/F3：方向键只移动焦点，按 OK / 点击才切换类型，避免移动即请求
                    onClick = { onSelectKind(key) },
                    focusRequester = chipRequesters.getOrNull(idx),
                    // R61：左栏 → 首个类型胶囊，↓ 直达海报区首卡
                    modifier = if (idx == 0) Modifier
                        .focusRequester(firstContentReq)
                        .focusProperties {
                            left = railRequester.orCancel()
                            up = railRequester.orCancel()
                            down = if (hasRows) firstPosterRequester.orCancel() else FocusRequester.Cancel
                        } else Modifier,
                )
            }
        }
        if (hasRows) {
            // 推荐页排序：复用趋势/筛选已验收的浮层下拉（Focus Trap + OK 确认 + 精准还焦）
            CompactFilterBar(
                dimensions = listOf(
                    FilterDimension(
                        key = "reco_sort",
                        label = t("reco_sort"),
                        summary = opt(MainViewModel.recoSortLabelKey(state.recoSort)),
                        options = MainViewModel.RECO_SORTS.map { (v, k) -> FilterOption(opt(k), v) },
                        selectedValues = setOf(state.recoSort),
                        singleSelect = true,
                        onPick = onSelectSort,
                    )
                ),
                railRequester = railRequester,
                posterRequester = firstPosterRequester,
                posterReady = hasRows,
                modifier = Modifier.width(190.dp),
            )
            SwitchBatchButton(
                switching = state.switchingKey.isNotBlank() || state.loading,
                onClick = onNextBatch,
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
    firstChipRequester: FocusRequester,
    onOpenDetail: (WorkItem) -> Unit,
    onFirstFocus: () -> Unit = {},
) {
    val rowRequesters = remember(state.rows) { List(state.rows.size) { FocusRequester() } }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(TvSpec.RowSpacing),
    ) {
        itemsIndexed(state.rows, key = { _, row -> row.key.ifBlank { row.title } }) { idx, row ->
            Column {
                // R23：栏目标题按当前界面语言即时渲染（行 key 固定，切语言无需重拉数据）
                val displayTitle = when (row.key) {
                    "reco_movie" -> t("guess_movie")
                    "reco_tv" -> t("guess_series")
                    "reco_variety" -> t("hot_variety_only")
                    "reco_anime" -> t("hot_anime_only")
                    else -> row.title
                }
                Text(displayTitle, color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                if (row.subtitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(row.subtitle, color = TvSpec.Text, fontSize = fs(16f), maxLines = 1)
                }
                Spacer(Modifier.height(6.dp))
                // R68/R69：单类型结果自动换行成多行等宽网格，上下键跨行、左右键行内
                TvPosterGrid(
                    items = row.items,
                    onOpenDetail = onOpenDetail,
                    railRequester = railRequester,
                    contentRequester = if (idx == 0) firstPosterRequester else rowRequesters[idx],
                    firstRowUp = if (idx == 0) firstChipRequester else null,
                    lastRowDown = rowRequesters.getOrNull(idx + 1),
                    onFirstFocus = onFirstFocus,
                    inputMode = inputMode,
                    testTagPrefix = "poster_${row.title}",
                )
            }
        }
        item { SpacerH(40.dp) }
    }
}

/**
 * R44：选项按钮统一视觉语法——
 * - focused：全屏唯一焦点环（2dp 白环 + 轻微放大，不换底色）；
 * - selected：降权为轻量标识（1dp 细边 + 小圆点 + 淡金文字），绝不做实心高亮，避免与焦点抢戏；
 * - F1/F3：方向键只移动焦点，按 OK / 点击才确立选中（onClick），避免移动即请求。
 */
@Composable
private fun RecoChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clip(shape)
            .background(TvSpec.Card)
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape,
            )
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .semantics { this.selected = selected }
            .onFocusChanged { focused = it.isFocused }
            // 全端统一两段式（liu 8255248125）：鼠标首次左键只移焦，再次左键才切换类型
            .clickableTvRequester(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(Modifier.size(7.dp).clip(RoundedCornerShape(999.dp)).background(if (focused) TvSpec.FocusText else TvSpec.Text))
            Spacer(Modifier.width(7.dp))
        }
        Text(
            label,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

/** 2.59-5：换批期间给明确「换批中…」反馈，并禁用重复点击，避免用户以为「点了没反应」 */
@Composable
private fun SwitchBatchButton(switching: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(999.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester(enabled = !switching, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (switching) t("changing") else t("change_batch"),
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(16f),
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun LoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = TvSpec.Text, modifier = Modifier.size(48.dp))
            SpacerH(16.dp)
            Text(t("loading_curated"), color = TvSpec.Dim, fontSize = fs(20f))
        }
    }
}

@Composable
private fun ErrorState(msg: String, retry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t("load_failed"), color = TvSpec.Text, fontSize = fs(28f), fontWeight = FontWeight.Bold)
            SpacerH(8.dp)
            Text(msg, color = TvSpec.Danger, fontSize = fs(16f))
            SpacerH(16.dp)
            TvButton(t("retry"), primary = true, onClick = retry)
        }
    }
}

/** M8 + liu 8223950217：推荐空态提供「登录/注册」与「口味测试」直达入口，不强制拦截冷启动 */
@Composable
private fun EmptyState(
    isLoggedIn: Boolean,
    calibrated: Boolean,
    onLogin: () -> Unit,
    onOpenTasteQuiz: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 48.dp),
        ) {
            Text(
                if (isLoggedIn) t("reco_login_hint") else t("reco_guest_hint"),
                color = TvSpec.Text, fontSize = fs(24f), maxLines = 4,
                softWrap = true, overflow = TextOverflow.Ellipsis,
            )
            SpacerH(20.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!isLoggedIn) {
                    TvButton(t("reco_login_action"), primary = true, onClick = onLogin)
                }
                TvButton(
                    if (calibrated) t("taste_retry") else t("taste_start"),
                    primary = isLoggedIn,
                    onClick = onOpenTasteQuiz,
                )
            }
        }
    }
}

/** 2.62-15：已测得偏好但当前类别确实无内容时的空态（不再误报「尚未获取偏好」） */
@Composable
private fun CategoryEmptyState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // R99：分频道无个性化信号时统一文案 + 去发现页引导，不拿通用热榜充数
            Text(
                t("reco_no_personal"),
                color = TvSpec.Text, fontSize = fs(22f),
                modifier = Modifier.padding(horizontal = 48.dp),
            )
            SpacerH(8.dp)
            Text(
                t("reco_go_discover"),
                color = TvSpec.Dim, fontSize = fs(16f),
            )
        }
    }
}

@Composable
private fun SpacerH(h: Dp) {
    Spacer(Modifier.height(h))
}
