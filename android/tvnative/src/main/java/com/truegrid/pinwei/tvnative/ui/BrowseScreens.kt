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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.FilterSpec
import com.truegrid.pinwei.tvnative.data.MainViewModel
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

/** 海报结果行（复用 PosterCard，D-pad 焦点 + 鼠标拖拽 + 首卡按 ← 回左栏） */
@Composable
private fun ResultRow(
    items: List<WorkItem>,
    onOpenDetail: (WorkItem) -> Unit,
    railRequester: FocusRequester? = null,
) {
    val listState = rememberLazyListState()
    LazyRow(
        modifier = Modifier.draggableRow(listState),
        state = listState,
        horizontalArrangement = Arrangement.spacedBy(TvSpec.CardSpacing),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        items(items, key = { it.itemKey }) { item ->
            PosterCard(
                item = item,
                onClick = { onOpenDetail(item) },
                inputMode = TvInputMode.Dpad,
                modifier = if (item == items.first() && railRequester != null) {
                    Modifier.focusProperties { left = railRequester }
                } else Modifier,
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

// ==================== 发现页 ====================

/**
 * 发现页（筛选逻辑唯一真源 FilterSpec，严格对齐网页版 filterGroups / buildFilterBody）：
 * 类型（电影/电视剧/综艺）· 排序（热度/评分/新旧）+ 更多筛选（地区/语言/题材/年代）。
 * 题材多选为交集（genre_mode=and，网页版同口径），电影走 TMDB 标准名→数据侧标签映射，
 * 剧集/综艺走 /v1/works/options 的数字 genre id。每个筛选项都有实际结果刷新，空结果不编造。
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
    var yearIdx by remember { mutableStateOf(-1) }          // -1 = 不限
    var selectedRegions by remember { mutableStateOf(setOf<String>()) }
    var selectedLangs by remember { mutableStateOf(setOf<String>()) }
    var selectedGenres by remember { mutableStateOf(setOf<Any>()) }

    LaunchedEffect(type) { vm.ensureGenreOptions(type) }

    fun submit() {
        val genres: List<Any> = if (type == "movie") {
            FilterSpec.movieGenreTags(selectedGenres.mapNotNull { it as? String })
        } else selectedGenres.toList()
        val band = if (yearIdx in FilterSpec.YEAR_STOPS.indices) {
            val s = FilterSpec.YEAR_STOPS[yearIdx]
            listOf(s.lo to s.hi)
        } else emptyList()
        vm.doFilter(FilterSpec.buildDiscoverBody(
            type = type, sort = sort, genres = genres,
            yearBands = band, regions = selectedRegions.toList(), langTags = selectedLangs.toList(),
        ))
    }
    LaunchedEffect(type, sort, yearIdx, selectedRegions, selectedLangs, selectedGenres) { submit() }

    val regionOpts = FilterSpec.regionMatrixFor(type)
    // 电影用 TMDB 19 项标准名，剧集/综艺用 /v1/works/options 动态返回的 {id,name}
    val genreOpts: List<Pair<String, Any>> = if (type == "movie") {
        FilterSpec.TMDB_MOVIE_GENRES.map { it.name to it.name }
    } else {
        (genreOptions[type] ?: emptyList()).map { it.name to it.id }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            // FB-060：右侧额外留安全边距，避免最后一个选项胶囊顶到屏幕右缘被裁
            .padding(start = TvSpec.SafeHorizontal, end = 64.dp, top = TvSpec.SafeVertical, bottom = TvSpec.SafeVertical)
            // FB-060：选项放大后筛选行会换行增高，整页可纵向滚动，结果行不会被顶出屏幕
            .verticalScroll(rememberScrollState()),
    ) {
        // FB-055：顶部不再重复显示左边栏选中项「发现」，直接进筛选栏
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterSpec.TYPES.forEachIndexed { idx, (label, value) ->
                Chip(label, selected = type == value, onClick = {
                    type = value
                    selectedRegions = emptySet()
                    selectedGenres = emptySet()
                    yearIdx = -1
                }, modifier = if (idx == 0) Modifier
                    .focusProperties { left = railRequester ?: FocusRequester.Cancel }
                    .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
                else Modifier)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("sort_by"), color = TvSpec.Dim, fontSize = fs(18f))
            FilterSpec.SORTS.forEach { (label, value) ->
                Chip(label, selected = sort == value, onClick = { sort = value })
            }
            Spacer(Modifier.width(12.dp))
            Chip(if (showMore) t("less_filter") else t("more_filter"), selected = showMore, onClick = { showMore = !showMore })
        }
        if (showMore) {
            Spacer(Modifier.height(10.dp))
            Text(t("region"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("全部", selected = selectedRegions.isEmpty(), onClick = { selectedRegions = emptySet() })
                regionOpts.forEach { (label, key) ->
                    Chip(label, selected = key in selectedRegions,
                        onClick = { selectedRegions = if (key in selectedRegions) selectedRegions - key else selectedRegions + key })
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(t("language_filter"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterSpec.LANG_OPTS.forEach { (label, key) ->
                    Chip(label, selected = key in selectedLangs,
                        onClick = { selectedLangs = if (key in selectedLangs) selectedLangs - key else selectedLangs + key })
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(t("genre") + "（交集）", color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                genreOpts.forEach { (label, key) ->
                    Chip(label, selected = key in selectedGenres,
                        onClick = { selectedGenres = if (key in selectedGenres) selectedGenres - key else selectedGenres + key })
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(t("decade"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("不限", selected = yearIdx < 0, onClick = { yearIdx = -1 })
                FilterSpec.YEAR_STOPS.forEachIndexed { idx, stop ->
                    Chip(stop.label, selected = yearIdx == idx, onClick = { yearIdx = idx })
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

private val SEARCH_SCOPES = listOf("全部" to "all", "电影" to "movie", "剧集" to "series", "综艺" to "variety", "人名" to "person")

/**
 * 搜索页（设计书 §2.1 + D3/FB-044/046）：
 * 空查询时显示三部分——① 搜索历史 ② 扫码利用手机输入（登录态）③ 热搜；
 * 有查询时显示范围切换 + 结果。远程录入入口统一收敛到本页，不再放左边栏。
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
    var query by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf("all") }
    val firstLeft = Modifier.focusProperties { left = railRequester ?: FocusRequester.Cancel }
    // contentRequester 只绑定唯一首元素（TextField），避免重复绑定崩溃
    val contentFocus = if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier

    fun runSearch(q: String, sc: String = scope) {
        if (q.isBlank()) return
        query = q
        scope = sc
        vm.addSearchHistory(q)
        vm.doSearch(q, sc)
    }

    // 远程录入：手机推来的搜词到达时自动填入并搜索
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
        // FB-055：顶部不再重复显示左边栏选中项「搜索」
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
            SEARCH_SCOPES.forEach { (label, value) ->
                Chip(label, selected = scope == value, onClick = {
                    scope = value
                    if (query.isNotBlank()) vm.doSearch(query, value)
                })
            }
            Spacer(Modifier.width(8.dp))
            Chip(t("search_go"), selected = false, onClick = { runSearch(query) })
        }
        Spacer(Modifier.height(16.dp))
        if (query.isBlank()) {
            // 空查询：三部分，不显示任何作品行（消除「下方显示不相关动画片」）
            LazyColumn(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                // ② 扫码利用手机输入（仅登录态）
                if (auth.isLoggedIn) {
                    item {
                        Column {
                            SectionTitle(t("scan_input"))
                            Spacer(Modifier.height(8.dp))
                            TvButton(t("scan_input_hint"), onClick = onRemoteInput, modifier = firstLeft)
                        }
                    }
                }
                // ① 搜索历史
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
                // ③ 热搜
                item {
                    Column {
                        SectionTitle(t("hot_search"))
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            vm.hotSearches.forEach { h ->
                                Chip(h, selected = false, onClick = { runSearch(h) })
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

// ==================== 库页 ====================

private val LIBRARY_TABS = listOf("全部", "已观看", "喜欢", "不喜欢")

/**
 * 库页（设计书 §2.1 / A5）：全部/已观看/喜欢/不喜欢。游客态显示登录引导。
 * 后端 /v1/user/marks/full 一次返回作品 card + 三态标记 + 已观看，前端按 tab 精确过滤。
 */
@Composable
fun LibraryScreen(
    vm: MainViewModel,
    auth: AuthState,
    onOpenDetail: (WorkItem) -> Unit,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
) {
    val browse by vm.browse.collectAsState()
    var tab by remember { mutableStateOf("全部") }
    LaunchedEffect(auth.isLoggedIn) { vm.loadLibrary() }

    // 按 tab 精确过滤：全部=有任意标记；已观看=watched；喜欢=want_watch；不喜欢=not_watch
    val filtered = remember(tab, browse.markedWorks) {
        when (tab) {
            "已观看" -> browse.markedWorks.filter { it.watched || it.state == "watched" }
            "喜欢" -> browse.markedWorks.filter { it.state == "want_watch" }
            "不喜欢" -> browse.markedWorks.filter { it.state == "not_watch" }
            else -> browse.markedWorks
        }.map { it.work }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        // FB-055：顶部不再重复显示左边栏选中项「库」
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
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LIBRARY_TABS.forEachIndexed { idx, label -> Chip(label, selected = tab == label, onClick = { tab = label },
                    modifier = if (idx == 0) firstLeft else Modifier) }
            }
            Spacer(Modifier.height(16.dp))
            if (browse.loading) {
                BrowseStatus(true, null)
            } else if (filtered.isEmpty()) {
                val hint = when (tab) {
                    "已观看" -> t("lib_empty_watched")
                    "喜欢" -> t("lib_empty_like")
                    "不喜欢" -> t("lib_empty_dislike")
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
 * 账户与帮助栏目（D4/FB-045/048）：左对齐手风琴菜单，分组颗粒度照左边栏。
 * - 不再重复显示账号信息（账号名/会员号已在左边栏）、不再重复登录/扫码/账号管理入口；
 * - 每组左对齐、可展开/收起，退出登录置底并二次确认（CR-005）。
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
    var expanded by remember { mutableStateOf<String?>("app") }
    val firstLeft = Modifier
        .focusProperties { left = railRequester ?: FocusRequester.Cancel }
        .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        // FB-055：顶部不再重复显示左边栏选中项；FB-057：账户相关已收进账户名弹出菜单，本页聚焦帮助
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                HelpAccordion(t("prefs"), "prefs", expanded, { expanded = it }, firstLeft) {
                    TvButton(t("taste_test"), onClick = { onOpenInfo(InfoKind.TasteTest) })
                    Spacer(Modifier.height(8.dp))
                    TvButton(t("setting_language"), onClick = onAccount)
                }
            }
            item {
                HelpAccordion(t("app_service"), "app", expanded, { expanded = it }) {
                    TvButton(t("app_update"), onClick = { vm.checkUpdate(auto = false) })
                    Spacer(Modifier.height(8.dp))
                    TvButton(t("app_download"), onClick = { onOpenInfo(InfoKind.AppDownload) })
                    Spacer(Modifier.height(8.dp))
                    TvButton(t("help_feedback"), onClick = { onOpenInfo(InfoKind.HelpFeedback) })
                    Spacer(Modifier.height(8.dp))
                    TvButton(t("my_feedback"), onClick = { onOpenInfo(InfoKind.Feedback) })
                    Spacer(Modifier.height(8.dp))
                    TvButton(t("about"), onClick = { onOpenInfo(InfoKind.About) })
                    Spacer(Modifier.height(8.dp))
                    TvButton(t("sponsor"), onClick = { onOpenInfo(InfoKind.Sponsor) })
                }
            }
            item {
                Text(
                    "${t("current_version")}：v${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_NAME} (${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE})",
                    color = TvSpec.Dim, fontSize = fs(16f),
                )
            }
        }
    }
}

@Composable
private fun HelpAccordion(
    title: String,
    key: String,
    expanded: String?,
    onToggle: (String) -> Unit,
    firstModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val isOpen = expanded == key
    Column(
        firstModifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.Accent else TvSpec.Border,
                shape = RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clickable { onToggle(if (isOpen) "" else key) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = if (focused) TvSpec.AccentLight else TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(if (isOpen) t("collapse_u") else t("expand_v"), color = TvSpec.Dim, fontSize = fs(18f))
        }
        if (isOpen) {
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

// ==================== 趋势（D2：二级菜单栏选栏目 + 热播行 + 默认榜单作品行） ====================

/**
 * 趋势页（D2/FB-041/042）：
 * - 二级菜单栏选电影/电视剧/综艺/动画（默认「电影」，直接进入不空等）；
 * - 每栏目显示「热播行 + 默认榜单作品行」，榜单设初始值、进入即出作品，消除「榜单数据准备中」；
 * - 不把四类作品行与四个不同榜单做一一硬绑定。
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
    var tabKey by remember { mutableStateOf(tabs.first().key) }
    var region by remember { mutableStateOf("all") }
    var langTags by remember { mutableStateOf("all") }
    var minScore by remember { mutableStateOf("0") }
    var yearFrom by remember { mutableStateOf("0") }
    var sort by remember { mutableStateOf("") }
    var chartKey by remember { mutableStateOf("") }
    var showMore by remember { mutableStateOf(false) }
    val tab = tabs.firstOrNull { it.key == tabKey } ?: tabs.first()
    val isChart = tab.kind == "chart"
    val sortOptions = if (isChart) vm.trendSortsChart else vm.trendSortsHot
    val effSort = sort.ifBlank { if (isChart) "default" else "hot" }
    val effChart = if (isChart) chartKey.ifBlank { tab.picks.first().first } else ""

    fun submit() {
        vm.loadTrend(tabKey, region = region, langTags = langTags, minScore = minScore,
            yearFrom = yearFrom, sort = effSort, chartKey = effChart)
    }
    LaunchedEffect(tabKey, region, langTags, minScore, yearFrom, sort, chartKey) { submit() }

    val firstLeft = Modifier
        .focusProperties { left = railRequester ?: FocusRequester.Cancel }
        .then(if (contentRequester != null) Modifier.focusRequester(contentRequester) else Modifier)
    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            // FB-060：右侧额外留安全边距，避免最后一个选项胶囊顶到屏幕右缘被裁
            .padding(start = TvSpec.SafeHorizontal, end = 64.dp, top = TvSpec.SafeVertical, bottom = TvSpec.SafeVertical)
            // FB-060：筛选行可换行增高，整页纵向滚动，结果行不被顶出屏幕
            .verticalScroll(rememberScrollState()),
    ) {
        // FB-055：顶部不再重复显示左边栏选中项「趋势」，直接进筛选栏
        // 一级标签：热播电影/剧集/综艺 + 电影/电视剧/综艺榜单
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tabs.forEachIndexed { idx, tb ->
                Chip(tb.label, selected = tb.key == tabKey,
                    onClick = {
                        tabKey = tb.key; sort = ""; chartKey = ""; region = "all"
                        langTags = "all"; minScore = "0"; yearFrom = "0"; showMore = false
                    },
                    modifier = if (idx == 0) firstLeft else Modifier)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (isChart) {
            // 具体榜单选择（与网页版 CHART_PICKS 同源）
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                tab.picks.forEach { (key, label) ->
                    Chip(label, selected = key == effChart, onClick = { chartKey = key; sort = "default" })
                }
            }
        } else {
            // 热播筛选（对齐网页版 boardFilterGroups）：时间 + 地区 + 语言 + 评分
            Text(t("decade"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.trendYears.forEach { (key, label) ->
                    Chip(label, selected = key == yearFrom, onClick = { yearFrom = key })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(t("region"), color = TvSpec.Dim, fontSize = fs(18f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.trendRegions.forEach { (key, label) ->
                    Chip(label, selected = key == region, onClick = { region = key })
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip(if (showMore) t("less_filter") else t("more_filter"), selected = showMore, onClick = { showMore = !showMore })
                Text(t("sort_by"), color = TvSpec.Dim, fontSize = fs(18f))
                sortOptions.forEach { (key, label) ->
                    Chip(label, selected = key == effSort, onClick = { sort = key })
                }
            }
            if (showMore) {
                Spacer(Modifier.height(8.dp))
                Text(t("language_filter"), color = TvSpec.Dim, fontSize = fs(18f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.trendLangs.forEach { (key, label) ->
                        Chip(label, selected = key == langTags, onClick = { langTags = key })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(t("score"), color = TvSpec.Dim, fontSize = fs(18f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.trendScores.reversed().forEach { (label, key) ->
                        Chip(label, selected = key == minScore, onClick = { minScore = key })
                    }
                }
            }
        }
        if (isChart) {
            Spacer(Modifier.height(8.dp))
            // 排序（榜单：默认/评分/热度/新旧；默认＝后端 curated 顺序，不擅自重排名次）
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t("sort_by"), color = TvSpec.Dim, fontSize = fs(18f))
                sortOptions.forEach { (key, label) ->
                    Chip(label, selected = key == effSort, onClick = { sort = key })
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (trend.loading) {
            BrowseStatus(true, null)
        } else if (trend.message != null && trend.works.isEmpty()) {
            BrowseStatus(false, trend.message)
        } else {
            Column {
                Text(
                    if (trend.title.isNotBlank()) "${trend.title} · 共 ${trend.total}" else "",
                    color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                ResultRow(trend.works, onOpenDetail, railRequester)
            }
        }
    }
}
