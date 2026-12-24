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
 * 可聚焦的胶囊选项按钮（R44 全局统一视觉语法）：
 * - focused：全屏唯一焦点环（2dp 金边 + FocusBg + 轻微放大）；
 * - selected：降权为轻量标识（1dp 细边 + 小圆点 + 淡金文字），绝不铺实心高亮，杜绝「两个焦点」；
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
                color = if (focused) TvSpec.AccentLight else if (selected) TvSpec.Accent else TvSpec.Border,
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
            .clickable(onClick = onClick),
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
            color = if (focused) TvSpec.AccentLight else if (selected) TvSpec.Accent else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 2,
            softWrap = true,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** R45：下拉筛选项（label 已本地化） */
private data class FilterOption(val label: String, val value: String)

/** R45：已选值映射回本地化文案，空集回退 fallback（如「全部/不限」） */
private fun filterSummary(options: List<FilterOption>, selected: Set<String>, fallback: String): String =
    options.filter { it.value in selected }.map { it.label }.distinct().joinToString("、").ifBlank { fallback }

/**
 * R45：一行维度汇总 + 点开下拉选其它项（趋势页/筛选页共用）。
 * - 汇总行始终只占一行，显示「维度：已选值 ▾」；
 * - 点开（OK/触摸）在下方展开选项面板；单选时焦点扫过即生效（R44），按 OK 收起；
 * - 多选时 OK 逐个勾选，点「完成」收起；
 * - 收起后焦点自动回到汇总行；已选非空时提供「清空」一键清除。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterDropdown(
    label: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    options: List<FilterOption>,
    selectedValues: Set<String>,
    singleSelect: Boolean,
    onPick: (String) -> Unit,
    onDone: () -> Unit,
    onClear: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    leftRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val fallbackReq = remember { FocusRequester() }
    val req = leftRequester ?: fallbackReq
    var restoreFocus by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) {
        if (expanded) {
            restoreFocus = true
        } else if (restoreFocus) {
            restoreFocus = false
            runCatching { req.requestFocus() }
        }
    }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .clip(shape)
                    .background(if (focused) TvSpec.FocusBg else if (expanded) TvSpec.Panel else TvSpec.Card)
                    .border(
                        width = if (focused) 2.dp else 1.dp,
                        color = if (focused || expanded) TvSpec.AccentLight else TvSpec.Border,
                        shape = shape,
                    )
                    .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
                    .focusProperties { if (leftRequester != null) left = leftRequester }
                    .focusRequester(req)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$label：", color = TvSpec.Dim, fontSize = fs(17f))
                Text(
                    summary,
                    color = if (expanded) TvSpec.AccentLight else TvSpec.Text,
                    fontSize = fs(18f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(if (expanded) "▴" else "▾", color = TvSpec.AccentLight, fontSize = fs(16f))
            }
            if (onClear != null && selectedValues.any { it.isNotBlank() }) {
                Chip(t("clear"), selected = false, onClick = onClear)
            }
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(TvSpec.Panel)
                    .border(1.dp, TvSpec.Border, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    options.forEach { opt ->
                        val isSel = opt.value in selectedValues
                        if (singleSelect) {
                            Chip(
                                label = opt.label,
                                selected = isSel,
                                onClick = {
                                    onPick(opt.value)
                                    onDone()
                                },
                                onFocused = { if (!isSel) onPick(opt.value) },
                            )
                        } else {
                            Chip(
                                label = opt.label,
                                selected = isSel,
                                onClick = { onPick(opt.value) },
                            )
                        }
                    }
                }
                if (!singleSelect) {
                    Row {
                        Chip(t("done"), selected = false, onClick = onDone)
                    }
                }
            }
        }
    }
}

/**
 * T8/T10 海报结果区：按可用宽度自适应每行 4~6 部、分行显示，不塞成一行。
 * 左栏收窄后内容区变宽，列数自动增加；每行最左卡按 ← 回左栏，
 * 最左列按 ← 回到左栏（T1 双向焦点）。
 */
@Composable
private fun ResultRow(
    items: List<WorkItem>,
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester? = null,
) {
    BoxWithConstraints {
        val usable = maxWidth - TvSpec.SafeHorizontal * 2 - 64.dp
        val columns = ((usable + TvSpec.CardSpacing) / (TvSpec.CardWidth + TvSpec.CardSpacing))
            .toInt().coerceIn(4, 6)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items.chunked(columns).forEach { line ->
                ResultLine(line, onOpenDetail, railRequester)
            }
        }
    }
}

@Composable
private fun ResultLine(
    items: List<WorkItem>,
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester?,
) {
    val listState = rememberLazyListState()
    val firstRequester = remember { FocusRequester() }
    LazyRow(
        modifier = Modifier
            .focusRestorer { firstRequester }
            .draggableRow(listState),
        state = listState,
        horizontalArrangement = Arrangement.spacedBy(TvSpec.CardSpacing),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        items(items, key = { it.itemKey }) { item ->
            PosterCard(
                item = item,
                onClick = { onOpenDetail(item) },
                inputMode = TvInputMode.Dpad,
                modifier = Modifier
                    .then(if (item == items.first()) Modifier.focusRequester(firstRequester) else Modifier)
                    .then(if (item == items.first() && railRequester != null) {
                        Modifier.focusProperties { left = railRequester }
                    } else Modifier),
            )
        }
    }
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
                    message,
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
) {
    val browse by vm.browse.collectAsState()
    val genreOptions by vm.genreOptions.collectAsState()
    var type by remember { mutableStateOf("movie") }
    var sort by remember { mutableStateOf("hot") }
    var openGroup by remember { mutableStateOf<String?>(null) }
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

    // R45：各维度 = 一行已选汇总 + 下拉选项（不再平铺多行占掉半屏）
    val typeOpts = FilterSpec.TYPES.map { (labelKey, value) -> FilterOption(opt(labelKey), value) }
    val sortOpts = FilterSpec.SORTS.map { (labelKey, value) -> FilterOption(opt(labelKey), value) }
    val regionAll = FilterOption(opt("all"), "")
    val regionOptionsList = listOf(regionAll) + regionOpts.map { (labelKey, key) -> FilterOption(opt(labelKey), key) }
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

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(start = TvSpec.SafeHorizontal, end = 64.dp, top = TvSpec.SafeVertical, bottom = TvSpec.SafeVertical)
            .verticalScroll(rememberScrollState()),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterDropdown(
                label = t("filter_type"),
                summary = filterSummary(typeOpts, setOf(type), opt("all")),
                expanded = openGroup == "type",
                onToggle = { openGroup = if (openGroup == "type") null else "type" },
                options = typeOpts,
                selectedValues = setOf(type),
                singleSelect = true,
                onPick = { v ->
                    type = v
                    selectedRegions = emptySet()
                    selectedGenres = emptySet()
                },
                onDone = { openGroup = null },
                leftRequester = railRequester,
            )
            FilterDropdown(
                label = t("sort_by"),
                summary = filterSummary(sortOpts, setOf(sort), opt("all")),
                expanded = openGroup == "sort",
                onToggle = { openGroup = if (openGroup == "sort") null else "sort" },
                options = sortOpts,
                selectedValues = setOf(sort),
                singleSelect = true,
                onPick = { sort = it },
                onDone = { openGroup = null },
            )
            FilterDropdown(
                label = t("region"),
                summary = filterSummary(regionOptionsList, regionSel, opt("all")),
                expanded = openGroup == "region",
                onToggle = { openGroup = if (openGroup == "region") null else "region" },
                options = regionOptionsList,
                selectedValues = regionSel,
                singleSelect = false,
                onPick = { v ->
                    selectedRegions = if (v.isBlank()) emptySet()
                    else if (v in selectedRegions) selectedRegions - v else selectedRegions + v
                },
                onDone = { openGroup = null },
                onClear = { selectedRegions = emptySet() },
            )
            // 动画颗粒度粗：仅地区筛选 + 热度/评分/新旧排序，不提供题材/语言/年代/分数等无效维度
            if (!isAnime) {
                FilterDropdown(
                    label = t("language_filter"),
                    summary = filterSummary(langOptionsList, langSel, opt("all")),
                    expanded = openGroup == "lang",
                    onToggle = { openGroup = if (openGroup == "lang") null else "lang" },
                    options = langOptionsList,
                    selectedValues = langSel,
                    singleSelect = false,
                    onPick = { v ->
                        selectedLangs = if (v.isBlank()) emptySet()
                        else if (v in selectedLangs) selectedLangs - v else selectedLangs + v
                    },
                    onDone = { openGroup = null },
                    onClear = { selectedLangs = emptySet() },
                )
                FilterDropdown(
                    label = opt("genre_intersect"),
                    summary = filterSummary(genreOptionsList, genreSel, opt("all")),
                    expanded = openGroup == "genre",
                    onToggle = { openGroup = if (openGroup == "genre") null else "genre" },
                    options = genreOptionsList,
                    selectedValues = genreSel,
                    singleSelect = false,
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
                    onDone = { openGroup = null },
                    onClear = { selectedGenres = emptySet() },
                )
                FilterDropdown(
                    label = t("decade"),
                    summary = filterSummary(yearOptionsList, yearSel, opt("any")),
                    expanded = openGroup == "year",
                    onToggle = { openGroup = if (openGroup == "year") null else "year" },
                    options = yearOptionsList,
                    selectedValues = yearSel,
                    singleSelect = false,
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
                    onDone = { openGroup = null },
                    onClear = { selectedYears = emptySet() },
                )
                FilterDropdown(
                    label = t("score_range"),
                    summary = filterSummary(scoreOptionsList, setOf(scoreMin.toString()), opt("any")),
                    expanded = openGroup == "score",
                    onToggle = { openGroup = if (openGroup == "score") null else "score" },
                    options = scoreOptionsList,
                    selectedValues = setOf(scoreMin.toString()),
                    singleSelect = true,
                    onPick = { v -> v.toDoubleOrNull()?.let { scoreMin = it } },
                    onDone = { openGroup = null },
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        if (browse.loading || browse.message != null) {
            BrowseStatus(browse.loading, browse.message, browse.failed) {
                lastBody?.let { vm.doFilter(it) } ?: submit()
            }
        } else {
            ResultRow(browse.works, onOpenDetail, railRequester)
        }
    }
}

// ==================== 搜索页 ====================

private val SEARCH_SCOPES = listOf(
    "all" to "all", "movie" to "type_movie", "series" to "type_series",
    "variety" to "type_variety", "anime" to "type_anime", "person" to "scope_person",
)

/**
 * 搜索页（设计书 §2.1 + D3/FB-044/046；T9 更新）：
 * 空查询时显示三部分——① 搜索历史 ② 二维码图标（点击再展开二维码）③ 热搜（电影/剧集/综艺/动画分组）。
 */
@Composable
fun SearchScreen(
    vm: MainViewModel,
    onOpenDetail: (WorkItem) -> Unit,
    onOpenPerson: (String, String) -> Unit,
    onRemoteInput: () -> Unit,
    auth: AuthState,
    railRequester: FocusRequester? = null,
) {
    val browse by vm.browse.collectAsState()
    val history by vm.searchHistory.collectAsState()
    val hotGroups by vm.hotSearchGroups.collectAsState()
    var query by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf("all") }
    val firstLeft = Modifier.focusProperties { left = railRequester ?: FocusRequester.Cancel }

    LaunchedEffect(Unit) { vm.loadHotSearches() }

    fun runSearch(q: String, sc: String = scope) {
        if (q.isBlank()) return
        query = q
        scope = sc
        vm.addSearchHistory(q)
        vm.doSearch(q, sc)
    }

    val remoteQuery by vm.remoteQuery.collectAsState()
    LaunchedEffect(remoteQuery) {
        remoteQuery?.let { q ->
            if (q.isNotBlank()) {
                runSearch(q, "all")
                vm.consumeRemoteQuery()
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        TextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(t("search_placeholder")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().then(firstLeft),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = TvSpec.Card,
                unfocusedContainerColor = TvSpec.Card,
                focusedTextColor = TvSpec.Text,
                unfocusedTextColor = TvSpec.Text,
                focusedIndicatorColor = TvSpec.Accent,
                cursorColor = TvSpec.Accent,
            ),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SEARCH_SCOPES.forEach { (value, labelKey) ->
                val applyScope = {
                    if (scope != value) {
                        scope = value
                        if (query.isNotBlank()) vm.doSearch(query, value)
                    }
                }
                Chip(if (labelKey == "scope_person") t(labelKey) else opt(labelKey), selected = scope == value,
                    onClick = applyScope,
                    // R44：焦点移到范围即切换，无需再按 OK
                    onFocused = applyScope)
            }
            Spacer(Modifier.width(8.dp))
            Chip(t("search_go"), selected = false, onClick = { runSearch(query) })
        }
        Spacer(Modifier.height(16.dp))
        if (query.isBlank()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                // T9：扫码入口仅一个二维码图标，点击后再展开二维码（不直接摆二维码）
                if (auth.isLoggedIn) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            QrIconButton(onClick = onRemoteInput, modifier = firstLeft)
                            Text(opt("qr_scan"), color = TvSpec.Dim, fontSize = fs(18f))
                        }
                    }
                }
                if (history.isNotEmpty()) {
                    item {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle(t("search_history"))
                                Spacer(Modifier.width(16.dp))
                                Chip(t("clear"), selected = false, onClick = { vm.clearSearchHistory() })
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                history.forEach { h ->
                                    Chip(h, selected = false, onClick = { runSearch(h) })
                                }
                            }
                        }
                    }
                }
                // T9：热搜按电影/剧集/综艺/动画分组，移除题材词，缺数据留空注明
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle(t("hot_search"))
                        if (hotGroups.isEmpty()) {
                            Text(opt("no_source_data"), color = TvSpec.Dim, fontSize = fs(18f))
                        } else {
                            hotGroups.forEach { g ->
                                Column {
                                    Text(opt(g.labelKey), color = TvSpec.AccentLight, fontSize = fs(18f), fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        g.items.forEach { w ->
                                            Chip(w.title, selected = false, onClick = { onOpenDetail(w) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (browse.loading || browse.message != null || browse.works.isEmpty() && browse.people.isEmpty()) {
            BrowseStatus(browse.loading, browse.message, browse.failed)
        } else if (browse.people.isNotEmpty() && scope == "person") {
            SectionTitle(t("related_people"))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                browse.people.forEach { p ->
                    Chip("${p.name}${p.knownFor?.let { " · $it" } ?: ""}", selected = false,
                        onClick = { onOpenPerson(p.id, p.name) })
                }
            }
        } else {
            ResultRow(browse.works, onOpenDetail, railRequester)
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
            .border(2.dp, if (focused) TvSpec.AccentLight else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.08f else 1f; scaleX = s; scaleY = s }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .semantics { contentDescription = qrLabel },
        contentAlignment = Alignment.Center,
    ) {
        Text("▦", color = if (focused) TvSpec.AccentLight else TvSpec.Accent, fontSize = fs(30f))
    }
}

// ==================== 库页 ====================

private val LIBRARY_TABS = listOf("all", "watched", "like", "dislike", "liked_actors", "liked_directors")
@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun libTabLabel(key: String): String = when (key) {
    "liked_actors", "liked_directors", "all" -> opt(key)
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
) {
    val browse by vm.browse.collectAsState()
    val likedPeople by vm.likedPeople.collectAsState()
    var tab by remember { mutableStateOf("all") }
    LaunchedEffect(auth.isLoggedIn) { vm.loadLibrary() }

    val filtered = remember(tab, browse.markedWorks) {
        when (tab) {
            "watched" -> browse.markedWorks.filter { it.watched || it.state == "watched" }
            "like" -> browse.markedWorks.filter { it.state == "want_watch" }
            "dislike" -> browse.markedWorks.filter { it.state == "not_watch" }
            "liked_actors", "liked_directors" -> emptyList()
            else -> browse.markedWorks
        }.map { it.work }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        val firstLeft = Modifier
            .focusProperties { left = railRequester ?: FocusRequester.Cancel }
        if (!auth.isLoggedIn) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxSize().then(firstLeft)) {
                Text(t("login_sync_hint"), color = TvSpec.Dim, fontSize = fs(20f))
                Spacer(Modifier.height(18.dp))
                TvButton(t("scan_login"), primary = true, onClick = onScanLogin)
                Spacer(Modifier.height(12.dp))
                TvButton(t("login"), onClick = onPasswordLogin)
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LIBRARY_TABS.forEachIndexed { idx, key -> Chip(libTabLabel(key), selected = tab == key, onClick = { tab = key },
                    modifier = if (idx == 0) firstLeft else Modifier,
                    // R44：焦点移到哪个库分类即切到哪个分类
                    onFocused = { if (tab != key) tab = key }) }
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
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            people.forEach { name ->
                                Chip(name, selected = false, onClick = {
                                    val pid = TasteGraph.personId(name)
                                    if (!pid.isNullOrBlank()) onOpenPerson(pid, name)
                                })
                            }
                        }
                    }
                }
            } else if (filtered.isEmpty()) {
                val hint = when (tab) {
                    "watched" -> t("lib_empty_watched")
                    "like" -> t("lib_empty_like")
                    "dislike" -> t("lib_empty_dislike")
                    else -> browse.message ?: t("lib_empty_default")
                }
                BrowseStatus(false, hint)
            } else {
                ResultRow(filtered, onOpenDetail, railRequester)
            }
        }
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
        .focusProperties { left = railRequester ?: FocusRequester.Cancel }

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
) {
    val trend by vm.trend.collectAsState()
    val tabs = vm.trendTabs
    var mode by remember { mutableStateOf("hot") }        // hot / chart
    var typeKey by remember { mutableStateOf("type_movie") }
    var region by remember { mutableStateOf("all") }
    var sortHot by remember { mutableStateOf("hot") }
    var sortChart by remember { mutableStateOf("default") }
    var chartKey by remember { mutableStateOf("") }
    var openGroup by remember { mutableStateOf<String?>(null) }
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

    // R45：顶部只留一行维度汇总（栏目 · 类型 / 榜单 / 地区 / 排序），点开下拉选其它项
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
    val pickOptionsList = picks.map { (key, label) -> FilterOption(label, key) }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(start = TvSpec.SafeHorizontal, end = 64.dp, top = TvSpec.SafeVertical, bottom = TvSpec.SafeVertical)
            .verticalScroll(rememberScrollState()),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterDropdown(
                label = t("filter_type"),
                summary = filterSummary(boardOptions, setOf(curBoard), opt("all")),
                expanded = openGroup == "board",
                onToggle = { openGroup = if (openGroup == "board") null else "board" },
                options = boardOptions,
                selectedValues = setOf(curBoard),
                singleSelect = true,
                onPick = { v ->
                    mode = v.substringBefore("_")
                    typeKey = "type_" + v.substringAfter("_")
                    chartKey = ""
                    region = "all"
                },
                onDone = { openGroup = null },
                leftRequester = railRequester,
            )
            // 榜单具体项：每个大类型均有缺省值，默认选中首项（综艺按 IP 国动态）
            if (isChart && pickOptionsList.isNotEmpty()) {
                FilterDropdown(
                    label = opt("tab_chart"),
                    summary = filterSummary(pickOptionsList, setOf(effChart), opt("all")),
                    expanded = openGroup == "pick",
                    onToggle = { openGroup = if (openGroup == "pick") null else "pick" },
                    options = pickOptionsList,
                    selectedValues = setOf(effChart),
                    singleSelect = true,
                    onPick = { chartKey = it },
                    onDone = { openGroup = null },
                )
            }
            FilterDropdown(
                label = t("region"),
                summary = filterSummary(regionOptionsList, setOf(region), opt("all")),
                expanded = openGroup == "region",
                onToggle = { openGroup = if (openGroup == "region") null else "region" },
                options = regionOptionsList,
                selectedValues = setOf(region),
                singleSelect = true,
                onPick = { region = it },
                onDone = { openGroup = null },
            )
            FilterDropdown(
                label = t("sort_by"),
                summary = filterSummary(sortOptionsList, setOf(effSort), opt("all")),
                expanded = openGroup == "sort",
                onToggle = { openGroup = if (openGroup == "sort") null else "sort" },
                options = sortOptionsList,
                selectedValues = setOf(effSort),
                singleSelect = true,
                onPick = { v -> if (isChart) sortChart = v else sortHot = v },
                onDone = { openGroup = null },
            )
        }
        Spacer(Modifier.height(14.dp))
        if (trend.loading) {
            BrowseStatus(true, null)
        } else if (trend.message != null && trend.works.isEmpty()) {
            BrowseStatus(false, trend.message, trend.failed) {
                vm.loadTrend(tabKey, region = region, sort = effSort, chartKey = effChart)
            }
        } else {
            Column {
                val heading = if (isChart) {
                    opt("tab_chart") + " · " + (picks.firstOrNull { it.first == effChart }?.second ?: opt(tab.typeKey))
                } else {
                    opt("tab_hot") + " " + opt(tab.typeKey)
                }
                Text("$heading · ${trend.total}", color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                ResultRow(trend.works, onOpenDetail, railRequester)
            }
        }
    }
}
