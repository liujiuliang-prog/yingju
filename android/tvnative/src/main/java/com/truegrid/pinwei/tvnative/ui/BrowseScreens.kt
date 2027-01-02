@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.FilterSpec
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.MarkedWork
import com.truegrid.pinwei.tvnative.data.TasteGraph
import com.truegrid.pinwei.tvnative.data.WorkItem
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import org.json.JSONArray

/** 通用小标题 */
@Composable
private fun SectionTitle(text: String) {
    Text(text, color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
}

/**
 * 可聚焦的胶囊选项按钮（R44/R57 全局统一视觉语法）：
 * - focused：全屏唯一焦点环（2dp 细白/深墨描边 + FocusBg + 高亮加粗文字 + 轻微放大）；
 * - selected：降权为轻量标识（6dp 中性圆点 + 文字加粗），绝不铺实心高亮或金黄，杜绝「两个焦点」；
 * - onFocused：焦点移入即生效（导航/单选类选项无需再按 OK）。
 */
@Composable
private fun Chip(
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
            // FB-060：选项胶囊字号放大（10-foot 远距离可读），长文案允许两行换行
            .widthIn(max = 300.dp)
            .clip(shape)
            // 全 APP 胶囊同底色；焦点只用白环，选中仅文字色 + 圆点
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .semantics { this.selected = selected }
            .onFocusChanged {
                val was = focused
                focused = it.isFocused
                if (it.isFocused && !was) onFocused?.invoke()
            }
            .clickableTvRequester(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (focused) TvSpec.FocusText else TvSpec.Text),
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            label,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 2,
            softWrap = true,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * R68/R69/R65：海报结果区统一走自适应等宽网格——每行整数张铺满、不露半张/黑边，
 * 上下键跨行、左右键行内移动，焦点可触达全部作品。
 */
@Composable
private fun ResultRow(
    items: List<WorkItem>,
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
    firstRowUp: FocusRequester? = null,
    lastRowDown: FocusRequester? = null,
    onFirstFocus: () -> Unit = {},
    testTagPrefix: String? = null,
    focusIdPrefix: String? = null,
    ownScroll: Boolean = false,
    modifier: Modifier = Modifier,
) {
    TvPosterGrid(
        items = items,
        onOpenDetail = onOpenDetail,
        railRequester = railRequester,
        contentRequester = contentRequester,
        firstRowUp = firstRowUp,
        lastRowDown = lastRowDown,
        onFirstFocus = onFirstFocus,
        testTagPrefix = testTagPrefix,
        focusIdPrefix = focusIdPrefix,
        ownScroll = ownScroll,
        modifier = modifier,
    )
}

/** 加载 / 空态 / 失败态（R47：失败给红色原因 + 重试按钮，不伪装成空数据；2.62-19：重试按钮可显式锚焦） */
@Composable
private fun BrowseStatus(
    loading: Boolean,
    message: String?,
    failed: Boolean = false,
    retryFocusRequester: FocusRequester? = null,
    retryModifier: Modifier = Modifier,
    retryFocusProps: (androidx.compose.ui.focus.FocusProperties.() -> Unit)? = null,
    onRetryFocusChanged: (Boolean) -> Unit = {},
    errorTestTag: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = TvSpec.Text, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text(t("loading_dots"), color = TvSpec.Dim, fontSize = fs(18f))
            }
        } else if (message != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    // R23 / 2.62-19：ViewModel/ApiClient 直出的状态文案按当前界面语言本地化，绝不露 URL/英文堆栈
                    I18n.localizeMessage(LocalUiLang.current, message),
                    color = if (failed) TvSpec.Danger else TvSpec.Dim,
                    fontSize = fs(20f),
                    modifier = if (errorTestTag != null) Modifier.testTag(errorTestTag) else Modifier,
                )
                if (failed && onRetry != null) {
                    TvButton(
                        t("retry"), primary = true, onClick = onRetry,
                        focusRequester = retryFocusRequester,
                        focusProps = retryFocusProps,
                        onFocusChanged = onRetryFocusChanged,
                        modifier = retryModifier,
                    )
                }
            }
        }
    }
}

// ==================== 筛选页（T7：「发现」改名「筛选」） ====================

/**
 * 筛选页（逻辑唯一真源 FilterSpec，严格对齐网页版 filterGroups / buildFilterBody）：
 * 类型（电影/电视剧/综艺）· 排序（热度/评分/新旧）+ 更多筛选（地区/语言/题材/年代/分数区间）。
 * T7 定稿：分数用离散档位（不用滑块）、年代改为多选胶囊；全量 i18n（T3）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoverScreen(
    vm: MainViewModel,
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
) {
    val firstPosterRequester = remember { FocusRequester() }
    val browse by vm.browse.collectAsState()
    val genreOptions by vm.genreOptions.collectAsState()
    // 从详情页/其他 tab 返回时保留筛选条件，避免「电视剧选完返回又变回电影」
    var type by rememberSaveable { mutableStateOf("movie") }
    var sort by rememberSaveable { mutableStateOf("hot") }
    // H2：年代最多 2 个端点；2.62-31 同时持久化年份值锚点并做跨年校验，避免末档动态化后索引漂移
    var yearEndsSaved by rememberSaveable { mutableStateOf(listOf<Int>()) }
    var yearEndValues by rememberSaveable { mutableStateOf(listOf<Int>()) }
    val selectedYearEnds = remember(yearEndsSaved, yearEndValues) {
        val mapped = yearEndValues.mapNotNull { lo ->
            FilterSpec.YEAR_STOPS.indexOfFirst { it.lo == lo }.takeIf { it >= 0 }
        }
        mapped.ifEmpty { yearEndsSaved.filter { it in FilterSpec.YEAR_STOPS.indices } }
    }
    fun setYearEnds(indices: List<Int>) {
        yearEndsSaved = indices
        yearEndValues = indices.mapNotNull { FilterSpec.YEAR_STOPS.getOrNull(it)?.lo }
    }
    var selectedScoreEnds by rememberSaveable { mutableStateOf(listOf<Double>()) } // H4：评分最多 2 个端点（档位下界）
    var selectedRegions by rememberSaveable { mutableStateOf(setOf<String>()) }
    var selectedLangs by rememberSaveable { mutableStateOf(setOf<String>()) }
    // 题材值统一以字符串保存（电影为中文名、剧集为数字 id）：
    // Set<String> 可被 rememberSaveable 原生持久化，从详情页返回时题材筛选不丢失
    var selectedGenres by rememberSaveable { mutableStateOf(setOf<String>()) }
    var lastBody by remember { mutableStateOf<org.json.JSONObject?>(null) }

    LaunchedEffect(type) { vm.ensureGenreOptions(type) }

    fun submit() {
        val genres: List<Any> = if (type == "movie") {
            FilterSpec.movieGenreTags(selectedGenres.toList())
        } else selectedGenres.map { it.toIntOrNull() ?: it }
        // H2 + 2.62-31：按年份值锚点校验后合并为单个连续区间，替代原先离散并集
        val bands = FilterSpec.yearBandOfYearValues(
            selectedYearEnds.mapNotNull { FilterSpec.YEAR_STOPS.getOrNull(it)?.lo }
        )
        // H4：6+/7+/8+/9+ = [6,7)/[7,8)/[8,9)/[9,10]，两端点取 min 下界与 max 上界
        val (scoreMin, scoreMax) = FilterSpec.scoreRangeOfEndpoints(selectedScoreEnds)
        val body = FilterSpec.buildDiscoverBody(
            type = type, sort = sort, genres = genres,
            yearBands = bands, regions = selectedRegions.toList(),
            langTags = selectedLangs.toList(), scoreMin = scoreMin, scoreMax = scoreMax,
        )
        lastBody = body
        vm.doFilter(body)
    }
    // R45：焦点扫过选项时防抖 120ms，只发最终落点请求
    LaunchedEffect(type, sort, selectedYearEnds, selectedScoreEnds, selectedRegions, selectedLangs, selectedGenres) {
        delay(120)
        submit()
    }

    val regionOpts = FilterSpec.regionMatrixFor(type)
    // M2：题材显示名走五语映射，请求值保持中文原名不改后端契约
    val uiLang = LocalUiLang.current
    val genreOpts: List<Pair<String, Any>> = if (type == "movie") {
        FilterSpec.TMDB_MOVIE_GENRES.map { I18n.genreLabel(uiLang, it.name) to it.name }
    } else {
        // H10：动画独立分类，剧集/综艺题材选项也移除「动画」
        (genreOptions[type] ?: emptyList())
            .filterNot { it.name.contains("动画", ignoreCase = true) }
            .map { I18n.genreLabel(uiLang, it.name) to it.id }
    }
    val isAnime = type == "anime"

    // R58：遥控器专用紧凑胶囊栏——方向键只移焦（↓ 直达海报区），
    // OK/点击确认才弹出二级下拉（同胶囊再次确认或 BACK 收起），杜绝焦点触发二级菜单无法回收。
    val typeOpts = FilterSpec.TYPES.map { (labelKey, value) -> FilterOption(opt(labelKey), value) }
    val sortOpts = FilterSpec.SORTS.map { (labelKey, value) -> FilterOption(opt(labelKey), value) }
    val regionOptionsList = listOf(FilterOption(opt("all"), "")) +
        regionOpts.map { (labelKey, key) -> FilterOption(opt(labelKey), key) }
    val langOptionsList = listOf(FilterOption(opt("all"), "")) +
        FilterSpec.LANG_OPTS.map { (labelKey, key) -> FilterOption(opt(labelKey), key) }
    val genreOptionsList = listOf(FilterOption(opt("all"), "")) +
        genreOpts.map { (label, key) -> FilterOption(label, key.toString()) }
    // R97：年代直接写成区间（1990–1999 / 2000–2009），避免「1990」被误读为单年
    fun yearStopLabel(stop: FilterSpec.YearStop): String =
        if (stop.lo == stop.hi) "${stop.lo}" else "${stop.lo}–${stop.hi}"
    val yearOptionsList = listOf(FilterOption(opt("any"), "")) +
        FilterSpec.YEAR_STOPS.mapIndexed { idx, stop -> FilterOption(yearStopLabel(stop), idx.toString()) }
    // H4：不限清空端点，选项标签改为明确的区间写法 6-7/7-8/8-9/9-10
    val scoreOptionsList = listOf(FilterOption(opt("any"), "")) +
        FilterSpec.SCORE_STOPS.map { (labelKey, min) -> FilterOption(opt(labelKey), min.toString()) }

    val regionSel = if (selectedRegions.isEmpty()) setOf("") else selectedRegions
    val langSel = if (selectedLangs.isEmpty()) setOf("") else selectedLangs
    val genreSel = if (selectedGenres.isEmpty()) setOf("") else selectedGenres
    val yearSel = if (selectedYearEnds.isEmpty()) setOf("") else selectedYearEnds.map { it.toString() }.toSet()
    val scoreSel = if (selectedScoreEnds.isEmpty()) setOf("") else selectedScoreEnds.map { it.toString() }.toSet()
    // H2/H4：区间摘要（含两端点覆盖的全部年份/分数）
    val yearSummary = if (selectedYearEnds.isEmpty()) opt("any") else {
        val s = selectedYearEnds.sorted()
        val a = yearStopLabel(FilterSpec.YEAR_STOPS[s.first()])
        val b = yearStopLabel(FilterSpec.YEAR_STOPS[s.last()])
        if (a == b) a else "$a – $b"
    }
    val scoreSummary = if (selectedScoreEnds.isEmpty()) opt("any") else {
        val s = selectedScoreEnds.sorted()
        "${s.first().toInt()}-${(s.last() + 1.0).toInt()}"
    }

    val dimensions = buildList {
        add(
            FilterDimension(
                key = "type", label = t("filter_type"), hint = t("filter_hint_type"),
                summary = filterSummary(typeOpts, setOf(type), opt("all")),
                options = typeOpts, selectedValues = setOf(type), singleSelect = true,
                onPick = { v -> type = v; selectedRegions = emptySet(); selectedGenres = emptySet() },
            )
        )
        // M10：题材紧跟类型，重要的筛选维度放前面；动画颗粒度粗，不提供题材/语言/年代/评分
        if (!isAnime) {
            add(
                FilterDimension(
                    key = "genre", label = t("genre"), hint = t("filter_hint_genre"),
                    summary = filterSummary(genreOptionsList, genreSel, opt("all")),
                    options = genreOptionsList, selectedValues = genreSel, singleSelect = false,
                    onPick = { v ->
                        if (v.isBlank()) {
                            selectedGenres = emptySet()
                        } else {
                            val target = genreOpts.firstOrNull { it.second.toString() == v }?.second?.toString()
                                ?: genreOpts.firstOrNull { it.first == v }?.second?.toString()
                            if (target != null) {
                                selectedGenres = if (target in selectedGenres) selectedGenres - target else selectedGenres + target
                            }
                        }
                    },
                )
            )
        }
        add(
            FilterDimension(
                key = "region", label = t("region"), hint = t("filter_hint_region"),
                summary = filterSummary(regionOptionsList, regionSel, opt("all")),
                options = regionOptionsList, selectedValues = regionSel, singleSelect = false,
                onPick = { v ->
                    selectedRegions = if (v.isBlank()) emptySet()
                    else if (v in selectedRegions) selectedRegions - v else selectedRegions + v
                },
            )
        )
        if (!isAnime) {
            add(
                FilterDimension(
                    key = "lang", label = t("language_filter"), hint = t("filter_hint_lang"),
                    summary = filterSummary(langOptionsList, langSel, opt("all")),
                    options = langOptionsList, selectedValues = langSel, singleSelect = false,
                    onPick = { v ->
                        selectedLangs = if (v.isBlank()) emptySet()
                        else if (v in selectedLangs) selectedLangs - v else selectedLangs + v
                    },
                )
            )
            add(
                FilterDimension(
                    key = "year", label = t("decade"), hint = t("filter_hint_year"),
                    summary = yearSummary,
                    options = yearOptionsList, selectedValues = yearSel, singleSelect = false,
                    keepDropdownAfterPick = true,
                    onPick = { v ->
                        if (v.isBlank()) {
                            setYearEnds(emptyList())
                        } else {
                            v.toIntOrNull()?.let { idx ->
                                setYearEnds(FilterSpec.pickRangeEndpoint(selectedYearEnds, idx))
                            }
                        }
                    },
                )
            )
            add(
                FilterDimension(
                    key = "score", label = t("score_range"), hint = t("filter_hint_score"),
                    summary = scoreSummary,
                    options = scoreOptionsList, selectedValues = scoreSel, singleSelect = false,
                    keepDropdownAfterPick = true,
                    onPick = { v ->
                        if (v.isBlank()) {
                            selectedScoreEnds = emptyList()
                        } else {
                            v.toDoubleOrNull()?.let { min ->
                                selectedScoreEnds = FilterSpec.pickRangeEndpoint(selectedScoreEnds, min)
                            }
                        }
                    },
                )
            )
        }
        // M10：排序放最后，先筛选再排序
        add(
            FilterDimension(
                key = "sort", label = t("sort_by"),
                summary = filterSummary(sortOpts, setOf(sort), opt("all")),
                options = sortOpts, selectedValues = setOf(sort), singleSelect = true,
                onPick = { sort = it },
            )
        )
    }

    // 2.62-33 + 2.62-40：L2/L3 焦点迁移期间临时关闭外层页面 bringIntoView，禁止整页上卷
    var suppressOuterScroll by remember { mutableStateOf(false) }
    WithOuterFocusScrollGuard(suppressed = suppressOuterScroll) {
        Column(
            Modifier
                .fillMaxSize()
                .background(TvSpec.Bg)
                .padding(start = TvSpec.SafeHorizontal, end = 64.dp, top = TvSpec.SafeVertical, bottom = TvSpec.SafeVertical)
                .verticalScroll(rememberScrollState()),
        ) {
            CompactFilterBar(
                dimensions = dimensions,
                railRequester = railRequester,
                contentRequester = contentRequester,
                posterRequester = firstPosterRequester,
                posterReady = !browse.loading && browse.message == null && browse.works.isNotEmpty(),
                onFocusTransfer = { suppressOuterScroll = it },
            )
        Spacer(Modifier.height(14.dp))
        if (browse.loading || browse.message != null) {
            BrowseStatus(browse.loading, browse.message, browse.failed) {
                lastBody?.let { vm.doFilter(it) } ?: submit()
            }
        } else {
            ResultRow(
                browse.works, onOpenDetail, railRequester,
                contentRequester = firstPosterRequester,
                firstRowUp = contentRequester,
            )
        }
        }
    }
}

// ==================== 搜索页 ====================

internal data class SearchResultSection(val labelKey: String, val works: List<WorkItem>)

/** R51：搜索结果按作品类型自动分类，不再提供手动 scope 行 */
internal fun classifySearchWorks(works: List<WorkItem>): List<SearchResultSection> {
    val order = listOf(
        "movie" to "type_movie", "series" to "type_series",
        "tv" to "type_series", "variety" to "type_variety", "anime" to "type_anime",
    )
    return order.mapNotNull { (type, labelKey) ->
        val list = works.filter { it.workType.equals(type, ignoreCase = true) }
        if (list.isEmpty()) null else SearchResultSection(labelKey, list)
    }
}

/**
 * 搜索页（R70/R72/R73/R75/R76/R48/R51/R52/R54 定稿）：
 * - 入口在左栏第 4 项「搜索」，点击/焦点移入即进入本页；
 * - R73：焦点移到搜索框**仅高亮、不弹系统输入法**，按 OK 才进入输入态唤出输入法；
 * - 搜索栏右侧内嵌 🔎 提交按钮，支持输入法搜索键；
 * - R72：已登录态二维码只显示在搜索页搜索栏下方，不占顶端一行；
 * - R76/B4：热搜总开关 hotSearchEnabled 默认关闭，后台交付并通过验收后再打开；
 *   打开后按 GET /v1/hot/search 的 ready 字段决定是否渲染三组热搜，ready:false 仅显示搜索历史；
 * - R48：手机写字板文字回填搜索栏，由用户按 🔎 提交；
 * - R51/R52：统一 scope=all 请求，结果按类型自动分类，检索失败明确报错可重试。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    vm: MainViewModel,
    onOpenDetail: (WorkItem) -> Unit,
    onOpenPerson: (String, String) -> Unit,
    onRemoteInput: () -> Unit,
    auth: AuthState,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
    /** R24：游客态点击二维码入口 → 扫码登录（登录后自动升级为手机输入码） */
    onScanLogin: () -> Unit = {},
) {
    val browse by vm.browse.collectAsState()
    val history by vm.searchHistory.collectAsState()
    val hotState by vm.hotSearchState.collectAsState()
    // 2.62-19：query 跨重组/配置变化保持，失败态不卸载搜索栏与已输入的词
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    val displayRequester = remember { FocusRequester() }
    val fallbackContent = remember { FocusRequester() }
    val firstContent = contentRequester ?: fallbackContent
    val editRequester = remember { FocusRequester() }
    val qrRequester = remember { FocusRequester() }
    // 2.62-19：失败态显式锚焦「重试」按钮并把内容区入口 requester 绑定到它，
    // 避免焦点回落到左栏「趋势」触发 LeftRail.onFocused → onTab(Trend)
    val retryRequester = remember { FocusRequester() }
    var retryFocused by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    var wasFailed by remember { mutableStateOf(false) }
    LaunchedEffect(browse.failed) {
        if (browse.failed) {
            anchorFocus(retryRequester, isFocused = { retryFocused }, attempts = 12, intervalMs = 40L)
        } else if (wasFailed) {
            // 重试成功后失败态卸载：把焦点显式带回搜索栏，不让 Compose 兜底焦点落到左栏「趋势」
            anchorFocus(displayRequester, isFocused = { fieldFocused }, attempts = 10, intervalMs = 40L)
        }
        wasFailed = browse.failed
    }
    // M13：搜索页左右双栏的显式入口焦点，避免默认几何搜索在双栏下失效
    val historyFirstRequester = remember { FocusRequester() }
    val hotFirstRequester = remember { FocusRequester() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = LocalView.current
    var editFocused by remember { mutableStateOf(false) }
    val firstLeft = Modifier.focusProperties {
        left = railRequester.orCancel()
        up = railRequester.orCancel()
    }

    // B4/R76：总开关在 ViewModel（默认 false）；后台就绪并由 liu 通知后打开，届时按 ready 字段渲染
    LaunchedEffect(vm.hotSearchEnabled) { vm.loadHotSearch() }

    fun runSearch(q: String) {
        if (q.isBlank()) return
        // 2.57：先把焦点交回常驻的显示态搜索栏，再卸载编辑框，避免焦点落空回退左栏把页面切回趋势
        if (editing) runCatching { displayRequester.requestFocus() }
        editing = false
        query = q
        vm.addSearchHistory(q)
        vm.doSearch(q, "all")
    }

    val remoteQuery by vm.remoteQuery.collectAsState()
    LaunchedEffect(remoteQuery) {
        remoteQuery?.let { q ->
            if (q.isNotBlank()) {
                query = q
                vm.consumeRemoteQuery()
            }
        }
    }

    // 2.69.0：进入编辑态必须真正拉起系统输入法——原实现向空 View 请求输入法恒为空操作，
    // 遥控器按 OK 进编辑态后没有任何键盘可输入。改为对真实 View restartInput + showSoftInput，并多帧重试落焦。
    LaunchedEffect(editing) {
        if (editing) {
            anchorFocus(editRequester, isFocused = { editFocused }, attempts = 12, intervalMs = 40L)
            view.post {
                runCatching {
                    val imm = view.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                        as? android.view.inputmethod.InputMethodManager
                    imm?.restartInput(view)
                    imm?.showSoftInput(view, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
        } else {
            runCatching {
                val imm = view.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                    as? android.view.inputmethod.InputMethodManager
                imm?.hideSoftInputFromWindow(view.windowToken, 0)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 2.57：搜索栏显示态节点常驻（编辑态仅透明），编辑态进出先移焦再切节点，
            // 避免 TextField 与显示态互相替换时焦点落空、被左栏趋势项接管而把页面切回趋势
            Box(Modifier.weight(1f)) {
                // R73：焦点移入仅高亮；按 OK 才进入编辑态并唤出系统输入法
                val shape = RoundedCornerShape(12.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = if (editing) 0f else 1f
                            val s = if (fieldFocused) 1.04f else 1f
                            scaleX = s
                            scaleY = s
                        }
                        .clip(shape)
                        .background(TvSpec.Card)
                        .border(
                            width = if (fieldFocused) 2.dp else 1.dp,
                            color = if (fieldFocused) TvSpec.FocusOutline else TvSpec.Border,
                            shape = shape,
                        )
                        .focusRequester(displayRequester)
                        // 2.62-19：内容区入口 requester 失败态转交「重试」按钮，其余状态仍绑搜索栏
                        .then(if (!browse.failed) Modifier.focusRequester(firstContent) else Modifier)
                        .testTag("search_field")
                        .focusProperties {
                            left = railRequester.orCancel()
                            up = railRequester.orCancel()
                            // R24：二维码入口游客态也露出，焦点链游客态同样向下指向二维码
                            down = qrRequester.orCancel()
                        }
                        .onFocusChanged { fieldFocused = it.isFocused }
                        .clickableTvRequester { editing = true }
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        // 编辑态显示节点仅透明保留以稳住焦点，清空文案避免与编辑框 label 重复
                        if (editing) "" else if (query.isBlank()) t("search_placeholder") else query,
                        color = if (query.isBlank()) TvSpec.Dim else TvSpec.FocusText,
                        fontSize = fs(20f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (editing) {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(t("search_placeholder")) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(editRequester)
                            .testTag("search_edit")
                            .onFocusChanged { editFocused = it.isFocused }
                            .then(firstLeft)
                            // 2.50-5：编辑态同样使用全端唯一 2dp FocusOutline 焦点环
                            .border(2.dp, TvSpec.FocusOutline, RoundedCornerShape(12.dp)),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch(query) }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = TvSpec.Card,
                            unfocusedContainerColor = TvSpec.Card,
                            focusedTextColor = TvSpec.Text,
                            unfocusedTextColor = TvSpec.Text,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = TvSpec.Text,
                        ),
                    )
                }
            }
            TvButton(
                "🔎",
                primary = true,
                onClick = { runSearch(query) },
                modifier = Modifier.testTag("search_submit"),
            )
        }
        // R72/R24：二维码仅搜索页内、放搜索栏下方；登录态与游客态均露出
        // 登录态 → 手机输入码（onRemoteInput）；游客态 → 扫码登录（onScanLogin）
        Spacer(Modifier.height(12.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QrIconButton(
                onClick = { if (auth.isLoggedIn) onRemoteInput() else onScanLogin() },
                modifier = Modifier
                    .testTag("search_qr_entry")
                    .focusRequester(qrRequester)
                    .focusProperties {
                        left = railRequester.orCancel()
                        up = if (editing) FocusRequester.Cancel else displayRequester.orCancel()
                        // R81 / M13：显式指向内容区首个可聚焦项（有历史→左栏，无历史→右栏热搜），
                        // 避免双栏下依赖默认几何搜索导致焦点走不到；向上仍由 up 显式回到搜索栏。
                        down = if (history.isNotEmpty()) historyFirstRequester.orCancel() else hotFirstRequester.orCancel()
                    },
            )
            Text(
                if (auth.isLoggedIn) opt("qr_scan") else t("scan_login"),
                color = TvSpec.Dim,
                fontSize = fs(17f),
            )
        }
        Spacer(Modifier.height(18.dp))
        if (query.isBlank()) {
            // M13：搜索栏下左右分栏——左半屏搜索历史、右半屏热搜；两栏各自 verticalScroll，
            // 搜索栏与二维码行固定不滚动。R81 保持：二维码按钮不声明 down，交回默认几何焦点搜索。
            // 焦点链：两栏首项 up → qrRequester；左栏首项 left → railRequester；左右栏之间
            // 不声明 left/right，交回默认几何搜索实现横向互切；全部控件走 clickableTvRequester，
            // 保证鼠标点击一步完成 Focus 迁移 + Click（规范铁律二）。
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(t("search_history"))
                        Spacer(Modifier.width(12.dp))
                        if (history.isNotEmpty()) {
                            Chip(
                                t("clear"), selected = false,
                                onClick = { vm.clearSearchHistory() },
                                modifier = Modifier
                                    .focusRequester(historyFirstRequester)
                                    .focusProperties {
                                        up = qrRequester.orCancel()
                                        left = railRequester.orCancel()
                                        right = hotFirstRequester.orCancel()
                                    },
                            )
                        }
                    }
                    if (history.isEmpty()) {
                        Text(opt("no_source_data"), color = TvSpec.Dim, fontSize = fs(18f))
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            history.take(10).forEach { h ->
                                Chip(
                                    h, selected = false,
                                    onClick = { runSearch(h) },
                                    modifier = Modifier.focusProperties {
                                        up = qrRequester.orCancel()
                                        left = railRequester.orCancel()
                                    },
                                )
                            }
                        }
                    }
                }
                // B4/R76：热搜总闸移到服务端（响应 enabled 字段），端上只按服务端指令渲染；
                // 四组：热搜电影 / 热搜电视剧 / 热搜综艺 / 热搜动画片；某组空则不渲染；
                // enabled=false（服务端关停）→ 右栏不渲染，左栏自动占满，不显示红字。
                if (hotState.enabled) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (hotState.failed || hotState.loading) {
                            BrowseStatus(hotState.loading, hotState.message, hotState.failed) {
                                vm.loadHotSearch(force = true)
                            }
                        } else if (hotState.ready && hotState.sections.isNotEmpty()) {
                            val regionText = hotState.regionLabel?.let { " · $it" } ?: ""
                            hotState.sections.forEachIndexed { sIdx, sec ->
                                SectionTitle(opt(sec.labelKey) + regionText)
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    sec.items.forEachIndexed { i, w ->
                                        Chip(
                                            w.title, selected = false,
                                            onClick = {
                                                if (w.canOpenDetail) onOpenDetail(w.toWorkItem()) else runSearch(w.keyword)
                                            },
                                            modifier = if (sIdx == 0 && i == 0) Modifier
                                                .focusRequester(hotFirstRequester)
                                                .focusProperties {
                                                    up = qrRequester.orCancel()
                                                    left = if (history.isNotEmpty()) historyFirstRequester.orCancel() else railRequester.orCancel()
                                                } else Modifier,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                            }
                        }
                    }
                }
            }
        } else if (browse.loading || browse.message != null || browse.works.isEmpty() && browse.people.isEmpty() && browse.relatedWorks.isEmpty()) {
            BrowseStatus(
                browse.loading, browse.message, browse.failed,
                onRetry = { runSearch(query) },
                retryFocusRequester = retryRequester,
                retryModifier = Modifier
                    .testTag("search_retry")
                    .then(if (browse.failed) Modifier.focusRequester(firstContent) else Modifier),
                retryFocusProps = {
                    left = railRequester.orCancel()
                    up = displayRequester.orCancel()
                },
                onRetryFocusChanged = { retryFocused = it },
                errorTestTag = "search_error",
            )
        } else {
            // R51 / 2.62-19：主结果只含 exact + title（按类型分类）+ 相关人物；
            // related 相似片绝不混入主海报墙，如需保留则独立「相关推荐」分组并带明确标题与分隔线
            LazyColumn(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                classifySearchWorks(browse.works).forEach { sec ->
                    item {
                        SectionTitle(opt(sec.labelKey))
                        Spacer(Modifier.height(8.dp))
                        ResultRow(sec.works, onOpenDetail, railRequester, firstRowUp = firstContent)
                    }
                }
                if (browse.people.isNotEmpty()) {
                    item {
                        SectionTitle(t("related_people"))
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            browse.people.forEach { p ->
                                Chip("${p.name}${p.knownFor?.let { " · $it" } ?: ""}", selected = false,
                                    onClick = { onOpenPerson(p.id, p.name) })
                            }
                        }
                    }
                }
                if (browse.relatedWorks.isNotEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(TvSpec.Border))
                        Spacer(Modifier.height(8.dp))
                        SectionTitle(t("related_recommendations"))
                        Spacer(Modifier.height(8.dp))
                        ResultRow(browse.relatedWorks, onOpenDetail, railRequester, firstRowUp = firstContent)
                    }
                }
            }
        }
    }
}

/** T9：二维码图标按钮（不是二维码本身），点击后进入远程输入面板展开二维码 */
@Composable
private fun QrIconButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val qrLabel = opt("qr_scan")
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            // 2.52-3：全 APP 胶囊/按钮同底色，焦点只留唯一 2dp 白环
            .background(TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester(onClick = onClick)
            .semantics { contentDescription = qrLabel },
        contentAlignment = Alignment.Center,
    ) {
        Text("▦", color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(30f))
    }
}

// ==================== 库页 ====================

// R31/M12/F7：库页 5 组——去掉「全部」（不同类别不混排）、去掉「已观看」（不必显示）；
// 喜欢按 workType 拆为电影/电视剧/综艺；「不喜欢」从显示的库退场（数据仍入库供推荐降权）
private val LIBRARY_TABS = listOf(
    "like_movie", "like_series", "like_variety", "like_anime", "liked_actors", "liked_directors",
)
@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun libTabLabel(key: String): String = when (key) {
    "liked_actors", "liked_directors" -> opt(key)
    "like_movie" -> t("lib_like_movie")
    "like_series" -> t("lib_like_series")
    "like_variety" -> t("lib_like_variety")
    "like_anime" -> t("lib_like_anime")
    else -> t(key)
}

/**
 * 库页（设计书 §2.1 / A5；T10 增加喜欢的明星/喜欢的导演 + 分行）：
 * 后端 /v1/user/marks/full 返回作品 card + 三态标记 + 已观看；
 * 喜欢的明星/导演来自 /v1/taste/profile 的 spoken_likes.actors / directors（真实数据，不编造）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    vm: MainViewModel,
    auth: AuthState,
    onOpenDetail: (WorkItem) -> Unit,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    onOpenPerson: (String, String) -> Unit = { _, _ -> },
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
) {
    val browse by vm.browse.collectAsState()
    val likedPeople by vm.likedPeople.collectAsState()
    val likedPeopleMeta by vm.likedPeopleMeta.collectAsState()
    // R87：来源分组由 ViewModel 持久化，进详情返回必须回到原来的分组与卡片
    val tab by vm.libraryTab.collectAsState()
    var personHint by remember { mutableStateOf<String?>(null) }
    val firstPosterRequester = remember { FocusRequester() }
    val fallbackContent = remember { FocusRequester() }
    val firstContent = contentRequester ?: fallbackContent
    val notFoundHint = t("person_not_found_hint")
    LaunchedEffect(auth.isLoggedIn) { vm.loadLibrary() }

    val filtered = remember(tab, browse.markedWorks) {
        // R31：所有分组统一排除 not_watch（不进显示的库；后端记录与推荐降权不受影响）
        // liu 8223879346 四态 + 8242577915（2.47-3）：「喜欢」= want_watch（喜欢）+ favorite（超爱），
        // 两者均为正向偏好，详情页/测试页的四向评价与库页分桶口径必须一致。
        val base = browse.markedWorks.filter { it.state != "not_watch" }
        val liked = { it: MarkedWork -> it.state == "want_watch" || it.state == "favorite" }
        when (tab) {
            "like_movie" -> base.filter { liked(it) && it.workTypeBucket() == "movie" }
            "like_series" -> base.filter { liked(it) && it.workTypeBucket() == "series" }
            "like_variety" -> base.filter { liked(it) && it.workTypeBucket() == "variety" }
            "like_anime" -> base.filter { liked(it) && it.workTypeBucket() == "anime" }
            "liked_actors", "liked_directors" -> emptyList()
            else -> emptyList()   // M12：无「全部」分组，任何未知 key 不混排
        }.map { it.work }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        // R85：顶部标签栏是内容区顶界，按上必须停在顶部，不得越界跳左侧竖栏
        val firstLeft = Modifier
            .focusProperties { left = railRequester.orCancel(); up = FocusRequester.Cancel }
        if (!auth.isLoggedIn) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize().then(firstLeft).focusRequester(firstContent),
            ) {
                Text(t("login_sync_hint"), color = TvSpec.Dim, fontSize = fs(20f))
                Spacer(Modifier.height(18.dp))
                TvButton(t("scan_login"), primary = true, onClick = onScanLogin)
                Spacer(Modifier.height(12.dp))
                TvButton(t("login"), onClick = onPasswordLogin)
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LIBRARY_TABS.forEachIndexed { idx, key ->
                    Chip(
                        libTabLabel(key), selected = tab == key,
                        onClick = { vm.selectLibraryTab(key) },
                        modifier = if (idx == 0) {
                            firstLeft
                                .focusRequester(firstContent)
                                .focusProperties {
                                    val peopleCount = if (tab == "liked_actors") likedPeople.first.size else likedPeople.second.size
                                    val peopleTab = (tab == "liked_actors" || tab == "liked_directors") && peopleCount > 0
                                    down = if (filtered.isNotEmpty() || peopleTab) firstPosterRequester.orCancel() else FocusRequester.Cancel
                                }
                        } else Modifier,
                        // R44：焦点移到哪个库分类即切到哪个分类
                        onFocused = { if (tab != key) vm.selectLibraryTab(key) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            if (browse.loading) {
                BrowseStatus(true, null)
            } else if (tab == "liked_actors" || tab == "liked_directors") {
                val people = if (tab == "liked_actors") likedPeople.first else likedPeople.second
                if (people.isEmpty()) {
                    BrowseStatus(false, opt("no_liked_people"))
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Text(opt("liked_people_hint"), color = TvSpec.Dim, fontSize = fs(18f))
                        personHint?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, color = TvSpec.Danger, fontSize = fs(17f))
                        }
                        Spacer(Modifier.height(12.dp))
                        // 2.62-8：明星/导演改头像卡（圆形头像 + 名字），与海报网格同级同间距；
                        // 无 photo / 加载失败回退首字圆形占位，点击仍走 real pid → Screen.Person
                        PersonAvatarGrid(
                            names = people,
                            meta = likedPeopleMeta,
                            railRequester = railRequester,
                            contentRequester = firstPosterRequester,
                            firstRowUp = firstContent,
                            modifier = Modifier.weight(1f),
                            onClick = { name ->
                                val pid = likedPeopleMeta[name]?.pid?.takeIf { it.isNotBlank() }
                                    ?: TasteGraph.personId(name)
                                if (pid.isNullOrBlank()) personHint = notFoundHint.replace("%s", name)
                                else {
                                    personHint = null
                                    onOpenPerson(pid, name)
                                }
                            },
                        )
                    }
                }
            } else if (filtered.isEmpty()) {
                val curLang = LocalUiLang.current
                val hint = when (tab) {
                    "like_movie" -> t("lib_empty_like_movie")
                    "like_series" -> t("lib_empty_like_series")
                    "like_variety" -> t("lib_empty_like_variety")
                    "like_anime" -> t("lib_empty_like_anime")
                    else -> browse.message?.let { I18n.localizeMessage(curLang, it) } ?: t("lib_empty_default")
                }
                BrowseStatus(false, hint)
            } else {
                // 2.52-7：库页内容区自持 verticalScroll，D-pad 焦点触边自动跟随、鼠标滚轮可滚，
                // 喜欢作品全量可见（此前 6 列×2 行=12 部被裁出屏外且焦点永远触达不到）
                ResultRow(
                    filtered, onOpenDetail, railRequester,
                    contentRequester = firstPosterRequester,
                    firstRowUp = contentRequester,
                    // R87：来源分组 + 源卡片 focusId，详情返回按入口精准还焦
                    focusIdPrefix = "lib:$tab",
                    ownScroll = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 2.62-8：库页明星/导演头像网格（6 列等宽、与海报网格同间距；显式二维焦点链 + 滚动触边跟随） */
@Composable
private fun PersonAvatarGrid(
    names: List<String>,
    meta: Map<String, MainViewModel.LikedPersonMeta>,
    onClick: (String) -> Unit,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
    firstRowUp: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    if (names.isEmpty()) return
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val spacing = 12.dp
        val columns = 6
        val cardWidth = ((maxWidth - spacing * (columns - 1)) / columns).coerceAtLeast(48.dp)
        val lines = remember(names, columns) { names.chunked(columns) }
        val gridRequesters = remember(lines) {
            lines.map { row -> List(row.size) { FocusRequester() } }
        }
        val scrollState = rememberScrollState()
        val density = LocalDensity.current
        val viewportPx = if (maxHeight != androidx.compose.ui.unit.Dp.Infinity &&
            maxHeight != androidx.compose.ui.unit.Dp.Unspecified
        ) with(density) { maxHeight.toPx() } else 0f
        var focusedRow by remember(names) { mutableStateOf(-1) }
        var rowBounds by remember(names) { mutableStateOf(emptyMap<Int, Pair<Float, Float>>()) }
        LaunchedEffect(focusedRow, viewportPx) {
            if (focusedRow < 0 || viewportPx <= 0f) return@LaunchedEffect
            val b = rowBounds[focusedRow] ?: return@LaunchedEffect
            val pad = with(density) { 16.dp.toPx() }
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
            Modifier.fillMaxHeight().verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(16.dp),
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
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    line.forEachIndexed { c, name ->
                        val isFirst = r == 0 && c == 0
                        val prevRow = gridRequesters.getOrNull(r - 1)
                        val nextRow = gridRequesters.getOrNull(r + 1)
                        val req = gridRequesters[r][c]
                        PersonAvatarCard(
                            name = name,
                            meta = meta[name],
                            cardWidth = cardWidth,
                            modifier = Modifier
                                .width(cardWidth)
                                .focusRequester(req)
                                .then(
                                    if (isFirst && contentRequester != null) Modifier.focusRequester(contentRequester)
                                    else Modifier
                                )
                                .focusProperties {
                                    left = if (c == 0) railRequester.orCancel() else gridRequesters[r][c - 1].orCancel()
                                    right = if (c == line.lastIndex) FocusRequester.Cancel else gridRequesters[r][c + 1].orCancel()
                                    up = if (r == 0) firstRowUp.orCancel()
                                    else prevRow?.get(c.coerceAtMost(prevRow.lastIndex)).orCancel()
                                    down = if (r == lines.lastIndex) FocusRequester.Cancel
                                    else nextRow?.get(c.coerceAtMost(nextRow.lastIndex)).orCancel()
                                },
                            onFocusChanged = { if (it) focusedRow = r },
                            onClick = { onClick(name) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonAvatarCard(
    name: String,
    meta: MainViewModel.LikedPersonMeta?,
    cardWidth: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val photo = meta?.photo?.takeIf { it.isNotBlank() }
    var imgFailed by remember(photo) { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val avatarSize = (cardWidth - 28.dp).coerceAtMost(140.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(TvSpec.Panel)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.06f else 1f; scaleX = s; scaleY = s }
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .semantics { contentDescription = name }
            .testTag("person_card_$name")
            .clickableTvRequester(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(avatarSize)
                .clip(RoundedCornerShape(999.dp))
                .background(TvSpec.Card)
                .border(1.dp, TvSpec.Border, RoundedCornerShape(999.dp)),
            contentAlignment = Alignment.Center,
        ) {
            // 无 photo / 加载失败：首字圆形占位（不编造头像）
            Text(
                name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                color = TvSpec.Text,
                fontSize = fs(30f),
                fontWeight = FontWeight.Bold,
            )
            if (photo != null && !imgFailed) {
                AsyncImage(
                    model = photo,
                    contentDescription = name,
                    contentScale = ContentScale.Crop,
                    onError = { imgFailed = true },
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(999.dp)),
                )
            }
        }
        Text(
            name,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(18f),
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

// ==================== 账户与帮助 ====================

/**
 * 账户与帮助栏目（D4/FB-045/048；T11 去重复）：
 * - 去除与帮助菜单重复的「偏好设置」「应用与服务」手风琴；
 * - 「我提交的反馈」改为「反馈和投诉」，点击进入带输入栏的反馈页（自动带用户名）；
 * - 账户相关与设置已收进「我的」弹出菜单，本页聚焦帮助与服务。
 */
@Composable
fun AccountHelpScreen(
    vm: MainViewModel,
    auth: AuthState,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
    onOpenInfo: (InfoKind) -> Unit,
    railRequester: FocusRequester? = null,
) {
    val firstLeft = Modifier
        .focusProperties { left = railRequester.orCancel() }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                TvButton(t("my_feedback"), primary = true, onClick = { onOpenInfo(InfoKind.Feedback) }, modifier = firstLeft)
            }
            item { TvButton(t("help_feedback"), onClick = { onOpenInfo(InfoKind.HelpFeedback) }) }
            item { TvButton(t("app_update"), onClick = { vm.checkUpdate(auto = false) }) }
            item { TvButton(t("app_download"), onClick = { onOpenInfo(InfoKind.AppDownload) }) }
            item { TvButton(t("about"), onClick = { onOpenInfo(InfoKind.About) }) }
            item { TvButton(t("sponsor"), onClick = { onOpenInfo(InfoKind.Sponsor) }) }
            item {
                Text(
                    "${t("current_version")}：v${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_NAME} (${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE})",
                    color = TvSpec.Dim, fontSize = fs(16f),
                )
            }
        }
    }
}

// ==================== 趋势（定稿 v2 第三章：热播 + 榜单，绝非筛选） ====================

private val TREND_TYPES = listOf("type_movie", "type_series", "type_variety", "type_anime")
// 动画无独立榜单数据（/v1/charts 无 anime key），不造伪榜单；榜单行只列电影/电视剧/综艺。
private val TREND_CHART_TYPES = listOf("type_movie", "type_series", "type_variety")
private fun trendTabKey(mode: String, typeKey: String): String {
    val t = when (typeKey) {
        "type_series" -> "tv"
        "type_variety" -> "variety"
        "type_anime" -> "anime"
        else -> "movie"
    }
    return "${mode}_$t"
}

/**
 * 趋势页（定稿 v2 第三章，替换 v1 T3/T5/T6）：
 * - 热播与榜单分开呈现，与「筛选」彻底分离；
 * - 大类型电影/电视剧/综艺/动画 + 国别（中文，不含语言维度）+ 排序 + 榜单；
 * - 电影/电视剧/综艺各设缺省默认榜单，进入即出作品；动画按产品口径仅「热度/评分/新旧」
 *   排序 + 地区筛选（颗粒度粗， genres/score_min 无效，无独立榜单，不造伪榜单）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrendScreen(
    vm: MainViewModel,
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
) {
    val firstPosterRequester = remember { FocusRequester() }
    val trend by vm.trend.collectAsState()
    val tabs = vm.trendTabs
    // 从电视剧简介返回时保留趋势类型/模式等状态，避免复位回「电影」打断连续操作
    var mode by rememberSaveable { mutableStateOf("hot") }        // hot / chart
    var typeKey by rememberSaveable { mutableStateOf("type_movie") }
    var region by rememberSaveable { mutableStateOf("all") }
    var sortHot by rememberSaveable { mutableStateOf("hot") }
    var sortChart by rememberSaveable { mutableStateOf("default") }
    var chartKey by rememberSaveable { mutableStateOf("") }
    val tabKey = trendTabKey(mode, typeKey)
    val tab = tabs.firstOrNull { it.key == tabKey } ?: tabs.first()
    val isChart = mode == "chart"
    val picks = vm.trendPicksFor(tabKey)
    val effChart = if (isChart) chartKey.ifBlank { picks.firstOrNull()?.first.orEmpty() } else ""
    val effSort = if (isChart) sortChart else sortHot
    val regionOpts = vm.trendRegionsFor(typeKey)

    // R45：焦点扫过下拉选项时防抖 120ms，只请求最终落点
    LaunchedEffect(tabKey, region, effSort, effChart) {
        delay(120)
        vm.loadTrend(tabKey, region = region, sort = effSort, chartKey = effChart)
    }

    // M9/H1：类型与「热播/榜单切换」拆为两个胶囊；H1 将「热播/榜单」移到第一位
    // 顺序：热播·榜单切换 / 类型 / [地区｜榜单名] / 排序（方向键仅移焦，OK 才切换）
    val typeOptions = (if (isChart) TREND_CHART_TYPES else TREND_TYPES)
        .map { tk -> FilterOption(opt(tk), tk) }
    val kindOptions = listOf(
        FilterOption(opt("tab_hot"), "hot"),
        FilterOption(opt("tab_chart"), "chart"),
    )
    // R46：趋势地区选项 (labelKey, valueKey) 顺序修正——labelKey 走 opt() 出中文，value 才是请求参数
    val regionOptionsList = regionOpts.map { (labelKey, key) -> FilterOption(opt(labelKey), key) }
    val sortOptionsList = (if (isChart) FilterSpec.CHART_SORTS else FilterSpec.BOARD_SORTS)
        .map { (labelKey, value) -> FilterOption(opt(labelKey), value) }
    val uiLang = LocalUiLang.current
    // R23：榜单名按当前界面语言渲染（含综艺按 IP 国动态生成的本地聚合榜）
    val pickOptionsList = picks.map { (key, label) -> FilterOption(FilterSpec.chartLabel(uiLang, key, label), key) }

    val dimensions = buildList {
        // H1：热播/榜单切换置顶，左栏进入趋势页首焦点即此胶囊（方向键只移焦、OK 才切换）
        add(
            FilterDimension(
                key = "board_kind", label = t("board_mode"),
                summary = filterSummary(kindOptions, setOf(mode), opt("all")),
                options = kindOptions, selectedValues = setOf(mode), singleSelect = true,
                onPick = { v ->
                    // R22：切到榜单模式时 region 复位 all；动画无榜单，切榜单时类型复位电影
                    if (v == "chart") {
                        region = "all"
                        if (typeKey == "type_anime") typeKey = "type_movie"
                    }
                    mode = v
                    chartKey = ""
                },
            )
        )
        add(
            FilterDimension(
                key = "type", label = t("filter_type"),
                summary = filterSummary(typeOptions, setOf(typeKey), opt("all")),
                options = typeOptions, selectedValues = setOf(typeKey), singleSelect = true,
                onPick = { v -> typeKey = v; chartKey = "" },
            )
        )
        // 榜单具体项：每个大类型均有缺省值，默认选中首项（综艺按 IP 国动态）
        if (isChart && pickOptionsList.isNotEmpty()) {
            add(
                FilterDimension(
                    key = "pick", label = opt("tab_chart"),
                    summary = filterSummary(pickOptionsList, setOf(effChart), opt("all")),
                    options = pickOptionsList, selectedValues = setOf(effChart), singleSelect = true,
                    onPick = { chartKey = it },
                )
            )
        }
        // R22：榜单为按国别/范围预设的成品榜，不设「区域」维度；仅热播模式保留区域筛选
        if (!isChart) {
            add(
                FilterDimension(
                    key = "region", label = t("region"),
                    summary = filterSummary(regionOptionsList, setOf(region), opt("all")),
                    options = regionOptionsList, selectedValues = setOf(region), singleSelect = true,
                    onPick = { region = it },
                )
            )
        }
        // M10：排序放最后，先筛选再排序
        add(
            FilterDimension(
                key = "sort", label = t("sort_by"),
                summary = filterSummary(sortOptionsList, setOf(effSort), opt("all")),
                options = sortOptionsList, selectedValues = setOf(effSort), singleSelect = true,
                onPick = { v -> if (isChart) sortChart = v else sortHot = v },
            )
        )
    }

    // 2.62-33 + 2.62-40：L2/L3 焦点迁移期间临时关闭外层页面 bringIntoView，禁止整页上卷
    var suppressOuterScroll by remember { mutableStateOf(false) }
    WithOuterFocusScrollGuard(suppressed = suppressOuterScroll) {
        Column(
            Modifier
                .fillMaxSize()
                .background(TvSpec.Bg)
                .padding(start = TvSpec.SafeHorizontal, end = 64.dp, top = TvSpec.SafeVertical, bottom = TvSpec.SafeVertical)
                .verticalScroll(rememberScrollState()),
        ) {
            CompactFilterBar(
                dimensions = dimensions,
                railRequester = railRequester,
                contentRequester = contentRequester,
                posterRequester = firstPosterRequester,
                posterReady = !trend.loading && trend.message == null && trend.works.isNotEmpty(),
                // M10：两页统一确定性网格浮层下拉（零斜跳、方向键仅移焦、OK 确认、Back 先收起）
                dropdownMode = true,
                onFocusTransfer = { suppressOuterScroll = it },
            )
        Spacer(Modifier.height(12.dp))
        if (trend.loading) {
            BrowseStatus(true, null)
        } else if (trend.message != null && trend.works.isEmpty()) {
            BrowseStatus(false, trend.message, trend.failed) {
                vm.loadTrend(tabKey, region = region, sort = effSort, chartKey = effChart)
            }
        } else {
            Column {
                val heading = if (isChart) {
                    val fallback = picks.firstOrNull { it.first == effChart }?.second ?: opt(tab.typeKey)
                    opt("tab_chart") + " · " + FilterSpec.chartLabel(uiLang, effChart, fallback)
                } else {
                    opt("tab_hot") + " " + opt(tab.typeKey)
                }
                Text("$heading · ${trend.total}", color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                ResultRow(
                    trend.works, onOpenDetail, railRequester,
                    contentRequester = firstPosterRequester,
                    firstRowUp = contentRequester,
                )
            }
        }
        }
    }
}
