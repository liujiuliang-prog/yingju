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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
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
import org.json.JSONArray

/** 通用小标题 */
@Composable
private fun SectionTitle(text: String) {
    Text(text, color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
}

/** 可聚焦的胶囊选项按钮 */
@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            // FB-060：选项胶囊字号放大（10-foot 远距离可读），长文案允许两行换行
            .widthIn(max = 300.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) TvSpec.Accent else if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.AccentLight else TvSpec.Border, RoundedCornerShape(999.dp))
            .scale(if (focused) 1.08f else 1f)
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) TvSpec.OnAccent else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 2,
            softWrap = true,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * T8/T10 海报结果区：按可用宽度自适应每行 4~6 部、分行显示，不塞成一行。
 * 左栏隐藏后内容区变宽，列数自动增加；每行独立 focusRestorer 记忆列位置，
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
            .draggableRow(listState)
            .focusRestorer { firstRequester },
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

/** 加载 / 空态 / 提示 */
@Composable
private fun BrowseStatus(loading: Boolean, message: String?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (loading) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = TvSpec.Accent, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text(t("loading_dots"), color = TvSpec.Dim, fontSize = fs(18f))
            }
        } else if (message != null) {
            Text(message, color = TvSpec.Dim, fontSize = fs(20f))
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
    val browse by vm.browse.collectAsState()
    val genreOptions by vm.genreOptions.collectAsState()
    var type by remember { mutableStateOf("movie") }
    var sort by remember { mutableStateOf("hot") }
    var showMore by remember { mutableStateOf(false) }
    var selectedYears by remember { mutableStateOf(setOf<Int>()) }   // T7：年代多选
    var scoreMin by remember { mutableStateOf(0.0) }               // T7：分数离散档位
    var selectedRegions by remember { mutableStateOf(setOf<String>()) }
    var selectedLangs by remember { mutableStateOf(setOf<String>()) }
    var selectedGenres by remember { mutableStateOf(setOf<Any>()) }

    LaunchedEffect(type) { vm.ensureGenreOptions(type) }

    fun submit() {
        val genres: List<Any> = if (type == "movie") {
            FilterSpec.movieGenreTags(selectedGenres.mapNotNull { it as? String })
        } else selectedGenres.toList()
        val bands = selectedYears.toList().sorted().mapNotNull { idx ->
            FilterSpec.YEAR_STOPS.getOrNull(idx)?.let { it.lo to it.hi }
        }
        vm.doFilter(FilterSpec.buildDiscoverBody(
            type = type, sort = sort, genres = genres,
            yearBands = bands, regions = selectedRegions.toList(),
            langTags = selectedLangs.toList(), scoreMin = scoreMin,
        ))
    }
    LaunchedEffect(type, sort, selectedYears, scoreMin, selectedRegions, selectedLangs, selectedGenres) { submit() }

    val regionOpts = FilterSpec.regionMatrixFor(type)
    val genreOpts: List<Pair<String, Any>> = if (type == "movie") {
        FilterSpec.TMDB_MOVIE_GENRES.map { it.name to it.name }
    } else {
        (genreOptions[type] ?: emptyList()).map { it.name to it.id }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(start = TvSpec.SafeHorizontal, end = 64.dp, top = TvSpec.SafeVertical, bottom = TvSpec.SafeVertical)
            .verticalScroll(rememberScrollState()),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterSpec.TYPES.forEachIndexed { idx, (labelKey, value) ->
                Chip(opt(labelKey), selected = type == value, onClick = {
                    type = value
                    selectedRegions = emptySet()
                    selectedGenres = emptySet()
                    selectedYears = emptySet()
                }, modifier = if (idx == 0) Modifier
                    .focusProperties { left = railRequester ?: FocusRequester.Cancel }
                    .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
                else Modifier)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("sort_by"), color = TvSpec.Dim, fontSize = fs(18f))
            FilterSpec.SORTS.forEach { (labelKey, value) ->
                Chip(opt(labelKey), selected = sort == value, onClick = { sort = value })
            }
            Spacer(Modifier.width(12.dp))
            Chip(if (showMore) t("less_filter") else t("more_filter"), selected = showMore, onClick = { showMore = !showMore })
        }
        val isAnime = type == "anime"
        if (showMore) {
            Spacer(Modifier.height(10.dp))
            Text(t("region"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(opt("all"), selected = selectedRegions.isEmpty(), onClick = { selectedRegions = emptySet() })
                regionOpts.forEach { (labelKey, key) ->
                    Chip(opt(labelKey), selected = key in selectedRegions,
                        onClick = { selectedRegions = if (key in selectedRegions) selectedRegions - key else selectedRegions + key })
                }
            }
            // 动画颗粒度粗：仅地区筛选 + 热度/评分/新旧排序，不提供题材/语言/年代/分数等无效维度
            if (!isAnime) {
            Spacer(Modifier.height(10.dp))
            Text(t("language_filter"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterSpec.LANG_OPTS.forEach { (labelKey, key) ->
                    Chip(opt(labelKey), selected = key in selectedLangs,
                        onClick = { selectedLangs = if (key in selectedLangs) selectedLangs - key else selectedLangs + key })
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(opt("genre_intersect"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                genreOpts.forEach { (label, key) ->
                    Chip(label, selected = key in selectedGenres,
                        onClick = { selectedGenres = if (key in selectedGenres) selectedGenres - key else selectedGenres + key })
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(t("decade"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(opt("any"), selected = selectedYears.isEmpty(), onClick = { selectedYears = emptySet() })
                FilterSpec.YEAR_STOPS.forEachIndexed { idx, stop ->
                    Chip(opt(stop.label), selected = idx in selectedYears,
                        onClick = { selectedYears = if (idx in selectedYears) selectedYears - idx else selectedYears + idx })
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(t("score_range"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterSpec.SCORE_STOPS.forEach { (labelKey, min) ->
                    Chip(opt(labelKey), selected = scoreMin == min, onClick = { scoreMin = min })
                }
            }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (browse.loading || browse.message != null) {
            BrowseStatus(browse.loading, browse.message)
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
    contentRequester: FocusRequester? = null,
) {
    val browse by vm.browse.collectAsState()
    val history by vm.searchHistory.collectAsState()
    val hotGroups by vm.hotSearchGroups.collectAsState()
    var query by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf("all") }
    val firstLeft = Modifier.focusProperties { left = railRequester ?: FocusRequester.Cancel }
    val contentFocus = if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier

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
            modifier = Modifier.fillMaxWidth().then(firstLeft).then(contentFocus),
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
                Chip(if (labelKey == "scope_person") t(labelKey) else opt(labelKey), selected = scope == value,
                    onClick = {
                        scope = value
                        if (query.isNotBlank()) vm.doSearch(query, value)
                    })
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
            BrowseStatus(browse.loading, browse.message)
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
            .scale(if (focused) 1.08f else 1f)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .focusable(true)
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
    contentRequester: FocusRequester? = null,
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
            .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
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
                    modifier = if (idx == 0) firstLeft else Modifier) }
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
    contentRequester: FocusRequester? = null,
) {
    val firstLeft = Modifier
        .focusProperties { left = railRequester ?: FocusRequester.Cancel }
        .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)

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

    LaunchedEffect(tabKey, region, effSort, effChart) {
        vm.loadTrend(tabKey, region = region, sort = effSort, chartKey = effChart)
    }

    val firstLeft = Modifier
        .focusProperties { left = railRequester ?: FocusRequester.Cancel }
        .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(start = TvSpec.SafeHorizontal, end = 64.dp, top = TvSpec.SafeVertical, bottom = TvSpec.SafeVertical)
            .verticalScroll(rememberScrollState()),
    ) {
        // 热播 / 榜单分开呈现（TV 左栏空间大，两行独立）
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(opt("tab_hot"), color = TvSpec.Dim, fontSize = fs(18f))
            TREND_TYPES.forEach { tk ->
                Chip(opt(tk), selected = !isChart && typeKey == tk, onClick = {
                    mode = "hot"; typeKey = tk; chartKey = ""; region = "all"
                }, modifier = if (tk == TREND_TYPES.first()) firstLeft else Modifier)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(opt("tab_chart"), color = TvSpec.Dim, fontSize = fs(18f))
            TREND_CHART_TYPES.forEach { tk ->
                Chip(opt(tk), selected = isChart && typeKey == tk, onClick = {
                    mode = "chart"; typeKey = tk; chartKey = ""; region = "all"
                })
            }
        }
        // 榜单具体项：每个大类型均有缺省值，默认选中首项（综艺按 IP 国动态）
        if (isChart && picks.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                picks.forEach { (key, label) ->
                    Chip(label, selected = key == effChart, onClick = { chartKey = key })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("region"), color = TvSpec.Dim, fontSize = fs(18f))
            regionOpts.forEach { (key, labelKey) ->
                Chip(opt(labelKey), selected = region == key, onClick = { region = key })
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("sort_by"), color = TvSpec.Dim, fontSize = fs(18f))
            val sorts = if (isChart) FilterSpec.CHART_SORTS else FilterSpec.BOARD_SORTS
            sorts.forEach { (labelKey, value) ->
                Chip(opt(labelKey), selected = effSort == value, onClick = {
                    if (isChart) sortChart = value else sortHot = value
                })
            }
        }
        Spacer(Modifier.height(14.dp))
        if (trend.loading) {
            BrowseStatus(true, null)
        } else if (trend.message != null && trend.works.isEmpty()) {
            BrowseStatus(false, trend.message)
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
