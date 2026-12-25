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
import com.truegrid.pinwei.tvnative.data.TasteGraph
import com.truegrid.pinwei.tvnative.data.WorkItem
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
 * - selected：降权为轻量标识（1dp 细金边 + 小圆点 + 淡金文字），绝不铺实心高亮，杜绝「两个焦点」；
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
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else if (selected) TvSpec.Accent else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.06f else 1f; scaleX = s; scaleY = s }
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
                    .background(TvSpec.Accent),
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            label,
            color = if (focused) TvSpec.FocusText else if (selected) TvSpec.AccentLight else TvSpec.Text,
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
    )
}

/** 加载 / 空态 / 失败态（R47：失败给红色原因 + 重试按钮，不伪装成空数据） */
@Composable
private fun BrowseStatus(
    loading: Boolean,
    message: String?,
    failed: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = TvSpec.Accent, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text(t("loading_dots"), color = TvSpec.Dim, fontSize = fs(18f))
            }
        } else if (message != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    // R23：ViewModel/ApiClient 直出的状态文案按当前界面语言本地化
                    I18n.localizeMessage(LocalUiLang.current, message),
                    color = if (failed) Color(0xFFE88B8B) else TvSpec.Dim,
                    fontSize = fs(20f),
                )
                if (failed && onRetry != null) {
                    TvButton(t("retry"), primary = true, onClick = onRetry)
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
    var type by remember { mutableStateOf("movie") }
    var sort by remember { mutableStateOf("hot") }
    var moreExpanded by remember { mutableStateOf(false) }          // R58：焦点扫到「更多筛选」即就地展开，免 OK
    var selectedYears by remember { mutableStateOf(setOf<Int>()) }   // T7：年代多选
    var scoreMin by remember { mutableStateOf(0.0) }               // T7：分数离散档位
    var selectedRegions by remember { mutableStateOf(setOf<String>()) }
    var selectedLangs by remember { mutableStateOf(setOf<String>()) }
    var selectedGenres by remember { mutableStateOf(setOf<Any>()) }
    var lastBody by remember { mutableStateOf<org.json.JSONObject?>(null) }

    LaunchedEffect(type) { vm.ensureGenreOptions(type) }

    fun submit() {
        val genres: List<Any> = if (type == "movie") {
            FilterSpec.movieGenreTags(selectedGenres.mapNotNull { it as? String })
        } else selectedGenres.toList()
        val bands = selectedYears.toList().sorted().mapNotNull { idx ->
            FilterSpec.YEAR_STOPS.getOrNull(idx)?.let { it.lo to it.hi }
        }
        val body = FilterSpec.buildDiscoverBody(
            type = type, sort = sort, genres = genres,
            yearBands = bands, regions = selectedRegions.toList(),
            langTags = selectedLangs.toList(), scoreMin = scoreMin,
        )
        lastBody = body
        vm.doFilter(body)
    }
    // R45：焦点扫过选项时防抖 120ms，只发最终落点请求
    LaunchedEffect(type, sort, selectedYears, scoreMin, selectedRegions, selectedLangs, selectedGenres) {
        delay(120)
        submit()
    }

    val regionOpts = FilterSpec.regionMatrixFor(type)
    val genreOpts: List<Pair<String, Any>> = if (type == "movie") {
        FilterSpec.TMDB_MOVIE_GENRES.map { it.name to it.name }
    } else {
        (genreOptions[type] ?: emptyList()).map { it.name to it.id }
    }
    val isAnime = type == "anime"

    // R58：遥控器专用双栏菜单区——默认仅「类型 / 排序 / 地区」+「更多筛选」，
    // 焦点移到「更多筛选」即就地展开语言/题材/年代/评分，无需 OK 展开/收起。
    val typeOpts = FilterSpec.TYPES.map { (labelKey, value) -> FilterOption(opt(labelKey), value) }
    val sortOpts = FilterSpec.SORTS.map { (labelKey, value) -> FilterOption(opt(labelKey), value) }
    val regionOptionsList = listOf(FilterOption(opt("all"), "")) +
        regionOpts.map { (labelKey, key) -> FilterOption(opt(labelKey), key) }
    val langOptionsList = listOf(FilterOption(opt("all"), "")) +
        FilterSpec.LANG_OPTS.map { (labelKey, key) -> FilterOption(opt(labelKey), key) }
    val genreOptionsList = listOf(FilterOption(opt("all"), "")) +
        genreOpts.map { (label, key) -> FilterOption(label, key.toString()) }
    val yearOptionsList = listOf(FilterOption(opt("any"), "")) +
        FilterSpec.YEAR_STOPS.mapIndexed { idx, stop -> FilterOption(opt(stop.label), idx.toString()) }
    val scoreOptionsList = FilterSpec.SCORE_STOPS.map { (labelKey, min) -> FilterOption(opt(labelKey), min.toString()) }

    val regionSel = if (selectedRegions.isEmpty()) setOf("") else selectedRegions
    val langSel = if (selectedLangs.isEmpty()) setOf("") else selectedLangs
    val genreSel = if (selectedGenres.isEmpty()) setOf("") else selectedGenres.map { it.toString() }.toSet()
    val yearSel = if (selectedYears.isEmpty()) setOf("") else selectedYears.map { it.toString() }.toSet()

    val dimensions = buildList {
        add(
            FilterDimension(
                key = "type", label = t("filter_type"),
                summary = filterSummary(typeOpts, setOf(type), opt("all")),
                options = typeOpts, selectedValues = setOf(type), singleSelect = true,
                onPick = { v -> type = v; selectedRegions = emptySet(); selectedGenres = emptySet() },
            )
        )
        add(
            FilterDimension(
                key = "sort", label = t("sort_by"),
                summary = filterSummary(sortOpts, setOf(sort), opt("all")),
                options = sortOpts, selectedValues = setOf(sort), singleSelect = true,
                onPick = { sort = it },
            )
        )
        add(
            FilterDimension(
                key = "region", label = t("region"),
                summary = filterSummary(regionOptionsList, regionSel, opt("all")),
                options = regionOptionsList, selectedValues = regionSel, singleSelect = false,
                onPick = { v ->
                    selectedRegions = if (v.isBlank()) emptySet()
                    else if (v in selectedRegions) selectedRegions - v else selectedRegions + v
                },
            )
        )
        // 动画颗粒度粗：仅地区筛选 + 热度/评分/新旧排序，不提供题材/语言/年代/分数等无效维度
        if (!isAnime) {
            if (!moreExpanded) {
                add(
                    FilterDimension(
                        key = "more", label = t("more_filter"),
                        summary = opt("more_filter_hint"),
                        options = listOf(FilterOption(opt("more_filter_hint"), "")),
                        selectedValues = emptySet(), singleSelect = true,
                        onPick = {},
                    )
                )
            } else {
                add(
                    FilterDimension(
                        key = "lang", label = t("language_filter"),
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
                        key = "genre", label = opt("genre_intersect"),
                        summary = filterSummary(genreOptionsList, genreSel, opt("all")),
                        options = genreOptionsList, selectedValues = genreSel, singleSelect = false,
                        onPick = { v ->
                            if (v.isBlank()) {
                                selectedGenres = emptySet()
                            } else {
                                val target = genreOpts.firstOrNull { it.second.toString() == v }?.second
                                    ?: genreOpts.firstOrNull { it.first == v }?.second
                                if (target != null) {
                                    selectedGenres = if (target in selectedGenres) selectedGenres - target else selectedGenres + target
                                }
                            }
                        },
                    )
                )
                add(
                    FilterDimension(
                        key = "year", label = t("decade"),
                        summary = filterSummary(yearOptionsList, yearSel, opt("any")),
                        options = yearOptionsList, selectedValues = yearSel, singleSelect = false,
                        onPick = { v ->
                            if (v.isBlank()) {
                                selectedYears = emptySet()
                            } else {
                                val idx = v.toIntOrNull()
                                if (idx != null) {
                                    selectedYears = if (idx in selectedYears) selectedYears - idx else selectedYears + idx
                                }
                            }
                        },
                    )
                )
                add(
                    FilterDimension(
                        key = "score", label = t("score_range"),
                        summary = filterSummary(scoreOptionsList, setOf(scoreMin.toString()), opt("any")),
                        options = scoreOptionsList, selectedValues = setOf(scoreMin.toString()), singleSelect = true,
                        onPick = { v -> v.toDoubleOrNull()?.let { scoreMin = it } },
                    )
                )
            }
        }
    }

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
            onActiveKey = {
                if (it == "more") {
                    moreExpanded = true
                    "lang"
                } else it
            },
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
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    val displayRequester = remember { FocusRequester() }
    val fallbackContent = remember { FocusRequester() }
    val firstContent = contentRequester ?: fallbackContent
    val editRequester = remember { FocusRequester() }
    val qrRequester = remember { FocusRequester() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val firstLeft = Modifier.focusProperties {
        left = railRequester.orCancel()
        up = railRequester.orCancel()
    }

    // B4/R76：总开关在 ViewModel（默认 false）；后台就绪并由 liu 通知后打开，届时按 ready 字段渲染
    LaunchedEffect(vm.hotSearchEnabled) { vm.loadHotSearch() }

    fun runSearch(q: String) {
        if (q.isBlank()) return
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

    LaunchedEffect(editing) {
        if (editing) {
            runCatching { editRequester.requestFocus() }
            runCatching {
                val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.showSoftInput(null, 0)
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
            if (editing) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(t("search_placeholder")) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).focusRequester(editRequester).then(firstLeft),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch(query) }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = TvSpec.Card,
                        unfocusedContainerColor = TvSpec.Card,
                        focusedTextColor = TvSpec.Text,
                        unfocusedTextColor = TvSpec.Text,
                        focusedIndicatorColor = TvSpec.FocusOutline,
                        cursorColor = TvSpec.Accent,
                    ),
                )
            } else {
                // R73：焦点移入仅高亮；按 OK 才进入编辑态并唤出系统输入法
                var fieldFocused by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(12.dp)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(TvSpec.Card)
                        .border(
                            width = if (fieldFocused) 2.dp else 1.dp,
                            color = if (fieldFocused) TvSpec.FocusOutline else TvSpec.Border,
                            shape = shape,
                        )
                        .graphicsLayer { val s = if (fieldFocused) 1.02f else 1f; scaleX = s; scaleY = s }
                        .focusRequester(displayRequester)
                        .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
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
                        if (query.isBlank()) t("search_placeholder") else query,
                        color = if (query.isBlank()) TvSpec.Dim else TvSpec.FocusText,
                        fontSize = fs(20f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
                        // R81（2026-12-25 热搜开放前置修复）：此处原为 down = FocusRequester.Cancel，
                        // 该声明会**覆盖 Compose 默认焦点搜索**，导致二维码按钮以下的
                        // 「搜索历史 / 热搜四组」全部用遥控器走不到 —— 实测按 8 次 ↓ 焦点恒停在
                        // 二维码按钮（HotSearchFocusReachabilityTest 实证）。
                        // 现改为不声明 down，交回默认几何焦点搜索：向下即进入内容区首个可聚焦项
                        // （历史「清除」胶囊或热搜首个词条），向上仍由 up 显式回到搜索栏。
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
            // R81（2026-12-25 热搜开放前置修复）：本区由「搜索历史」扩为「搜索历史 + 热搜四组」，
            // 最多 40 个 Chip，在 1080p 下必然超出视口 —— 原实现无滚动容器，
            // 后半部分内容会被裁掉且焦点走不到（实测 hasScrollAction 缺失）。
            // 现给内容区加 weight(1f) + verticalScroll：搜索栏与二维码行保持固定不滚动，
            // 仅内容区滚动；焦点移入不可见 Chip 时 Compose 自动 bringIntoView。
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
                        Chip(t("clear"), selected = false, onClick = { vm.clearSearchHistory() })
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
                            Chip(h, selected = false, onClick = { runSearch(h) })
                        }
                    }
                }
                // B4/R76：热搜总闸移到服务端（响应 enabled 字段），端上只按服务端指令渲染；
                // 四组：热搜电影 / 热搜电视剧 / 热搜综艺 / 热搜动画片；某组空则不渲染；
                // region_label 由后端下发，端上不再维护映射。
                // enabled=false（服务端关停）→ 静默不渲染、不显示红字（不是错误）。
                if (hotState.enabled) {
                    if (hotState.failed || hotState.loading) {
                        BrowseStatus(hotState.loading, hotState.message, hotState.failed) {
                            vm.loadHotSearch(force = true)
                        }
                    } else if (hotState.ready && hotState.sections.isNotEmpty()) {
                        val regionText = hotState.regionLabel?.let { " · $it" } ?: ""
                        hotState.sections.forEach { sec ->
                            SectionTitle(opt(sec.labelKey) + regionText)
                            Spacer(Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                sec.items.forEach { w ->
                                    Chip(w.title, selected = false, onClick = {
                                        if (w.canOpenDetail) onOpenDetail(w.toWorkItem()) else runSearch(w.keyword)
                                    })
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                        }
                    }
                }
            }
        } else if (browse.loading || browse.message != null || browse.works.isEmpty() && browse.people.isEmpty()) {
            BrowseStatus(browse.loading, browse.message, browse.failed) { runSearch(query) }
        } else {
            // R51：自动按类型分类（电影/电视剧/综艺/动画 + 相关人物）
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
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(2.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.08f else 1f; scaleX = s; scaleY = s }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester(onClick = onClick)
            .semantics { contentDescription = qrLabel },
        contentAlignment = Alignment.Center,
    ) {
        Text("▦", color = if (focused) TvSpec.FocusText else TvSpec.Accent, fontSize = fs(30f))
    }
}

// ==================== 库页 ====================

// R31：库页 7 组——喜欢按 workType 拆为电影/电视剧/综艺；「不喜欢」从显示的库退场（数据仍入库供推荐降权）
private val LIBRARY_TABS = listOf(
    "all", "watched", "like_movie", "like_series", "like_variety", "liked_actors", "liked_directors",
)
@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun libTabLabel(key: String): String = when (key) {
    "liked_actors", "liked_directors", "all" -> opt(key)
    "like_movie" -> t("lib_like_movie")
    "like_series" -> t("lib_like_series")
    "like_variety" -> t("lib_like_variety")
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
    var tab by remember { mutableStateOf("all") }
    var personHint by remember { mutableStateOf<String?>(null) }
    val firstPosterRequester = remember { FocusRequester() }
    val fallbackContent = remember { FocusRequester() }
    val firstContent = contentRequester ?: fallbackContent
    val notFoundHint = t("person_not_found_hint")
    LaunchedEffect(auth.isLoggedIn) { vm.loadLibrary() }

    val filtered = remember(tab, browse.markedWorks) {
        // R31：所有分组统一排除 not_watch（不进显示的库；后端记录与推荐降权不受影响）
        val base = browse.markedWorks.filter { it.state != "not_watch" }
        when (tab) {
            "watched" -> base.filter { it.watched || it.state == "watched" }
            "like_movie" -> base.filter { it.state == "want_watch" && it.workTypeBucket() == "movie" }
            "like_series" -> base.filter { it.state == "want_watch" && it.workTypeBucket() == "series" }
            "like_variety" -> base.filter { it.state == "want_watch" && it.workTypeBucket() == "variety" }
            "liked_actors", "liked_directors" -> emptyList()
            else -> base
        }.map { it.work }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        val firstLeft = Modifier
            .focusProperties { left = railRequester.orCancel(); up = railRequester.orCancel() }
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
                        onClick = { tab = key },
                        modifier = if (idx == 0) {
                            firstLeft
                                .focusRequester(firstContent)
                                .focusProperties {
                                    down = if (filtered.isNotEmpty()) firstPosterRequester.orCancel() else FocusRequester.Cancel
                                }
                        } else Modifier,
                        // R44：焦点移到哪个库分类即切到哪个分类
                        onFocused = { if (tab != key) tab = key },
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
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(opt("liked_people_hint"), color = TvSpec.Dim, fontSize = fs(18f))
                        personHint?.let { Text(it, color = Color(0xFFE88B8B), fontSize = fs(17f)) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            people.forEach { name ->
                                PersonChip(
                                    name = name,
                                    onClick = {
                                        val pid = TasteGraph.personId(name)
                                        if (pid.isNullOrBlank()) personHint = notFoundHint.replace("%s", name)
                                        else {
                                            personHint = null
                                            onOpenPerson(pid, name)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            } else if (filtered.isEmpty()) {
                val curLang = LocalUiLang.current
                val hint = when (tab) {
                    "watched" -> t("lib_empty_watched")
                    "like_movie" -> t("lib_empty_like_movie")
                    "like_series" -> t("lib_empty_like_series")
                    "like_variety" -> t("lib_empty_like_variety")
                    else -> browse.message?.let { I18n.localizeMessage(curLang, it) } ?: t("lib_empty_default")
                }
                BrowseStatus(false, hint)
            } else {
                // R65：全量作品走等宽网格，焦点可逐行向下触达全部条目
                ResultRow(
                    filtered, onOpenDetail, railRequester,
                    contentRequester = firstPosterRequester,
                    firstRowUp = contentRequester,
                )
            }
        }
    }
}

/** R66：喜欢的明星圆形头像/首字占位，避免无头像时一片空白，且空 id 不崩溃 */
@Composable
private fun PersonChip(name: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.05f else 1f; scaleX = s; scaleY = s }
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (focused) TvSpec.Accent else TvSpec.Accent.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                color = if (focused) TvSpec.OnAccent else TvSpec.Text,
                fontSize = fs(20f),
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            name,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(19f),
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
    var mode by remember { mutableStateOf("hot") }        // hot / chart
    var typeKey by remember { mutableStateOf("type_movie") }
    var region by remember { mutableStateOf("all") }
    var sortHot by remember { mutableStateOf("hot") }
    var sortChart by remember { mutableStateOf("default") }
    var chartKey by remember { mutableStateOf("") }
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

    // R58：与筛选页共用「遥控器双栏菜单区」——左栏维度移动即切换右栏，右栏移动即选中
    val boardOptions = TREND_TYPES.map { tk ->
        FilterOption(opt("tab_hot") + " · " + opt(tk), "hot_" + tk.removePrefix("type_"))
    } + TREND_CHART_TYPES.map { tk ->
        FilterOption(opt("tab_chart") + " · " + opt(tk), "chart_" + tk.removePrefix("type_"))
    }
    val curBoard = "${mode}_${typeKey.removePrefix("type_")}"
    // R46：趋势地区选项 (labelKey, valueKey) 顺序修正——labelKey 走 opt() 出中文，value 才是请求参数
    val regionOptionsList = regionOpts.map { (labelKey, key) -> FilterOption(opt(labelKey), key) }
    val sortOptionsList = (if (isChart) FilterSpec.CHART_SORTS else FilterSpec.BOARD_SORTS)
        .map { (labelKey, value) -> FilterOption(opt(labelKey), value) }
    val uiLang = LocalUiLang.current
    // R23：榜单名按当前界面语言渲染（含综艺按 IP 国动态生成的本地聚合榜）
    val pickOptionsList = picks.map { (key, label) -> FilterOption(FilterSpec.chartLabel(uiLang, key, label), key) }

    val dimensions = buildList {
        add(
            FilterDimension(
                key = "board", label = t("filter_type"),
                summary = filterSummary(boardOptions, setOf(curBoard), opt("all")),
                options = boardOptions, selectedValues = setOf(curBoard), singleSelect = true,
                onPick = { v ->
                    val newMode = v.substringBefore("_")
                    // R22：切到榜单模式时 region 复位 all（榜单不设区域维度）；
                    // 热播模式内类型切换不重置区域，热播↔榜单切换行为可预测
                    if (newMode == "chart") region = "all"
                    mode = newMode
                    typeKey = "type_" + v.substringAfter("_")
                    chartKey = ""
                },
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
        add(
            FilterDimension(
                key = "sort", label = t("sort_by"),
                summary = filterSummary(sortOptionsList, setOf(effSort), opt("all")),
                options = sortOptionsList, selectedValues = setOf(effSort), singleSelect = true,
                onPick = { v -> if (isChart) sortChart = v else sortHot = v },
            )
        )
    }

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
            // R21：仅趋势页启用下拉模式（浮层覆盖海报区、移动即确认、Back 先收起）；筛选页保持就地展开
            dropdownMode = true,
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
