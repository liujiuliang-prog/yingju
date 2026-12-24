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
        DpadFilterPanel(
            dimensions = dimensions,
            railRequester = railRequester,
            onActiveKey = { if (it == "more") moreExpanded = true },
        )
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
 * 搜索页（R49/R50/R51/R52/R54/R48 定稿）：
 * - 入口在左栏第 6 项「搜索」，点击/焦点移入即进入本页；
 * - 搜索栏右侧内嵌 🔎 提交按钮（不在下方另设 scope 行与 ▶ 按钮）；
 * - 空查询：左右两栏，左「搜索历史」最多 10 条、右「热搜」最多 10 条 + 扫码写字板入口；
 * - 手机远程输入（R48）：只回填到搜索栏，不自动替用户提交，按 🔎 才真正检索；
 * - 有查询：统一 scope=all 请求，结果按类型自动分类呈现，检索失败明确报错可重试。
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
) {
    val browse by vm.browse.collectAsState()
    val history by vm.searchHistory.collectAsState()
    val hotGroups by vm.hotSearchGroups.collectAsState()
    var query by remember { mutableStateOf("") }
    val firstLeft = Modifier.focusProperties { left = railRequester ?: FocusRequester.Cancel }

    LaunchedEffect(Unit) { vm.loadHotSearches() }

    fun runSearch(q: String) {
        if (q.isBlank()) return
        query = q
        vm.addSearchHistory(q)
        vm.doSearch(q, "all")
    }

    val remoteQuery by vm.remoteQuery.collectAsState()
    LaunchedEffect(remoteQuery) {
        remoteQuery?.let { q ->
            if (q.isNotBlank()) {
                // R48：手机写字板文字回填 TV 搜索栏，由用户按 🔎 提交
                query = q
                vm.consumeRemoteQuery()
            }
        }
    }

    val hotItems = remember(hotGroups) { hotGroups.flatMap { it.items }.distinctBy { it.itemKey }.take(10) }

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
            TextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(t("search_placeholder")) },
                singleLine = true,
                modifier = Modifier.weight(1f).then(firstLeft),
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
            TvButton(
                "🔎",
                primary = true,
                onClick = { runSearch(query) },
                modifier = Modifier.testTag("search_submit"),
            )
        }
        Spacer(Modifier.height(18.dp))
        if (query.isBlank()) {
            // R50：左右两栏，左历史 / 右热搜，各最多 10 条
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(t("search_history"))
                        Spacer(Modifier.width(12.dp))
                        if (history.isNotEmpty()) {
                            Chip(t("clear"), selected = false, onClick = { vm.clearSearchHistory() })
                        }
                    }
                    Spacer(Modifier.height(10.dp))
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
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(t("hot_search"))
                        Spacer(Modifier.width(12.dp))
                        if (auth.isLoggedIn) QrIconButton(onClick = onRemoteInput)
                    }
                    Spacer(Modifier.height(10.dp))
                    if (hotItems.isEmpty()) {
                        Text(opt("no_source_data"), color = TvSpec.Dim, fontSize = fs(18f))
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            hotItems.take(10).forEach { w ->
                                Chip(w.title, selected = false, onClick = { onOpenDetail(w) })
                            }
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
                        ResultRow(sec.works, onOpenDetail, railRequester)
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
            .clickable(onClick = onClick)
            .semantics { contentDescription = qrLabel },
        contentAlignment = Alignment.Center,
    ) {
        Text("▦", color = if (focused) TvSpec.FocusText else TvSpec.Accent, fontSize = fs(30f))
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
    val pickOptionsList = picks.map { (key, label) -> FilterOption(label, key) }

    val dimensions = buildList {
        add(
            FilterDimension(
                key = "board", label = t("filter_type"),
                summary = filterSummary(boardOptions, setOf(curBoard), opt("all")),
                options = boardOptions, selectedValues = setOf(curBoard), singleSelect = true,
                onPick = { v ->
                    mode = v.substringBefore("_")
                    typeKey = "type_" + v.substringAfter("_")
                    chartKey = ""
                    region = "all"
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
        add(
            FilterDimension(
                key = "region", label = t("region"),
                summary = filterSummary(regionOptionsList, setOf(region), opt("all")),
                options = regionOptionsList, selectedValues = setOf(region), singleSelect = true,
                onPick = { region = it },
            )
        )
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
        DpadFilterPanel(dimensions = dimensions, railRequester = railRequester)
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
