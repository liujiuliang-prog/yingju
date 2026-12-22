@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/** 通用小标题 */
@Composable
private fun SectionTitle(text: String) {
    Text(text, color = TvSpec.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
}

/** 可聚焦的胶囊选项按钮 */
@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) TvSpec.Accent else if (focused) Color(0xFF26303F) else Color(0xFF1A1E25))
            .border(1.dp, if (focused) TvSpec.AccentLight else Color(0xFF2A3140), RoundedCornerShape(999.dp))
            .scale(if (focused) 1.05f else 1f)
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) TvSpec.Bg else TvSpec.Text, fontSize = 16.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}

/** 海报结果行（复用 PosterCard，D-pad 焦点） */
@Composable
private fun ResultRow(items: List<WorkItem>, onOpenDetail: (WorkItem) -> Unit) {
    val listState = rememberLazyListState()
    LazyRow(
        state = listState,
        horizontalArrangement = Arrangement.spacedBy(TvSpec.CardSpacing),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        items(items, key = { it.id }) { item ->
            PosterCard(item = item, onClick = { onOpenDetail(item) }, inputMode = TvInputMode.Dpad)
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
                Text("正在加载…", color = TvSpec.Dim, fontSize = 18.sp)
            }
        } else if (message != null) {
            Text(message, color = TvSpec.Dim, fontSize = 20.sp)
        }
    }
}

// ==================== 发现页 ====================

private val DISCOVER_TYPES = listOf("全部" to "", "电影" to "movie", "剧集" to "series", "综艺" to "variety", "动画" to "anime")
private val DISCOVER_SORTS = listOf("热度" to "hot", "评分" to "score", "最新" to "new")

// 语言 10 项 → 后端 14 桶码（与网页版 LANG_EXPAND 一致，A16）
private val LANG_EXPAND = mapOf(
    "zh" to listOf("hans", "hant", "yue"), "en" to listOf("en"), "ja" to listOf("ja"),
    "ko" to listOf("ko"), "hi" to listOf("hi"), "fr" to listOf("fr"), "de" to listOf("de"),
    "ru" to listOf("ru"), "es" to listOf("es"), "other" to listOf("th", "it", "other"),
)
private val DISCOVER_LANGS = listOf(
    "中文" to "zh", "日语" to "ja", "韩语" to "ko", "英语" to "en", "法语" to "fr",
    "德语" to "de", "西班牙语" to "es", "俄语" to "ru", "印地语" to "hi", "其它" to "other",
)
// 地区 6 组 → 后端桶码（与网页版 REGION_EXPAND 一致，电影口径）
private val REGION_EXPAND = mapOf(
    "huayu" to listOf("cn", "hk", "tw"), "us" to listOf("us"), "eu" to listOf("eu"),
    "jp" to listOf("jp"), "kr" to listOf("kr"), "other" to listOf("latam", "sea", "in", "other"),
)
private val DISCOVER_REGIONS = listOf(
    "全部" to "", "华语" to "huayu", "美加" to "us", "欧洲" to "eu", "日本" to "jp", "韩国" to "kr", "其它" to "other",
)
// 题材：电影用 TMDB 标准名（后端 movie 分支按标签名索引），剧集用数字 genre id。
// 这里提供常见标准名，电影口径下推；剧集频道如需精确 id 可后续接 filter/facets 动态获取。
private val DISCOVER_GENRES = listOf(
    "剧情", "喜剧", "动作", "爱情", "科幻", "悬疑", "恐怖", "动画", "纪录片", "犯罪", "惊悚", "奇幻",
)

/**
 * 发现页（设计书 §2.1）：类型/排序筛选 + 结果海报行。
 * 地区/语言/题材/年代维度接口已具备，先用「更多筛选」二级抽屉承载核心维度，
 * 保证每个筛选项都有实际结果刷新；无结果显示空态不编造。
 */
@Composable
fun DiscoverScreen(vm: MainViewModel, onOpenDetail: (WorkItem) -> Unit) {
    val browse by vm.browse.collectAsState()
    var type by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("hot") }
    var showMore by remember { mutableStateOf(false) }
    var decade by remember { mutableStateOf("") }
    var selectedRegions by remember { mutableStateOf(setOf<String>()) }
    var selectedLangs by remember { mutableStateOf(setOf<String>()) }
    var selectedGenres by remember { mutableStateOf(setOf<String>()) }

    // 按后端 /v1/filter/query 口径组装（见 worker_entry.py::filter_query）：
    // 频道 channel、题材 genres(电影用标准名)、地区 regions(展开码)、语言 langTags(展开码)、
    // 年代 yearBands([[lo,hi]])、排序 sortBy。维度间 AND、维度内 OR。
    fun submit() {
        val f = org.json.JSONObject().apply {
            if (type.isNotBlank()) put("channel", type)
            put("sort", sort)
            put("genre_mode", "or")
            put("country_mode", "or")
            if (selectedGenres.isNotEmpty()) {
                put("genres", org.json.JSONArray().apply { selectedGenres.forEach { put(it) } })
            }
            if (selectedRegions.isNotEmpty()) {
                val codes = selectedRegions.flatMap { REGION_EXPAND[it] ?: listOf(it) }.distinct()
                put("regions", org.json.JSONArray().apply { codes.forEach { put(it) } })
            }
            if (selectedLangs.isNotEmpty()) {
                val codes = selectedLangs.flatMap { LANG_EXPAND[it] ?: listOf(it) }.distinct()
                put("langTags", org.json.JSONArray().apply { codes.forEach { put(it) } })
            }
            val band = when (decade) {
                "2020s" -> intArrayOf(2020, 2026)
                "2010s" -> intArrayOf(2010, 2019)
                "2000s" -> intArrayOf(2000, 2009)
                "更早" -> intArrayOf(1900, 1999)
                else -> null
            }
            if (band != null) {
                put("yearBands", org.json.JSONArray().apply {
                    put(org.json.JSONArray().apply { put(band[0]); put(band[1]) })
                })
            }
        }
        vm.doFilter(f)
    }
    LaunchedEffect(Unit) { submit() }

    fun toggleRegion(v: String) {
        selectedRegions = if (v.isBlank()) emptySet() else if (selectedRegions.contains(v)) selectedRegions - v else selectedRegions + v
        submit()
    }
    fun toggleLang(v: String) {
        selectedLangs = if (selectedLangs.contains(v)) selectedLangs - v else selectedLangs + v
        submit()
    }
    fun toggleGenre(v: String) {
        selectedGenres = if (selectedGenres.contains(v)) selectedGenres - v else selectedGenres + v
        submit()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        SectionTitle("发现")
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DISCOVER_TYPES.forEach { (label, value) ->
                Chip(label, selected = type == value, onClick = { type = value; submit() })
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("排序", color = TvSpec.Dim, fontSize = 16.sp)
            DISCOVER_SORTS.forEach { (label, value) ->
                Chip(label, selected = sort == value, onClick = { sort = value; submit() })
            }
            Spacer(Modifier.width(12.dp))
            Chip(if (showMore) "收起筛选" else "更多筛选", selected = showMore, onClick = { showMore = !showMore })
        }
        if (showMore) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("地区", color = TvSpec.Dim, fontSize = 16.sp)
                DISCOVER_REGIONS.forEach { (label, value) ->
                    Chip(label, selected = if (value.isBlank()) selectedRegions.isEmpty() else value in selectedRegions,
                        onClick = { toggleRegion(value) })
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("语言", color = TvSpec.Dim, fontSize = 16.sp)
                DISCOVER_LANGS.forEach { (label, value) ->
                    Chip(label, selected = value in selectedLangs, onClick = { toggleLang(value) })
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("题材", color = TvSpec.Dim, fontSize = 16.sp)
                DISCOVER_GENRES.forEach { label ->
                    Chip(label, selected = label in selectedGenres, onClick = { toggleGenre(label) })
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("年代", color = TvSpec.Dim, fontSize = 16.sp)
                listOf("全部" to "", "2020s" to "2020s", "2010s" to "2010s", "2000s" to "2000s", "更早" to "更早").forEach { (label, value) ->
                    Chip(label, selected = decade == value, onClick = { decade = value; submit() })
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (browse.loading || browse.message != null) {
            BrowseStatus(browse.loading, browse.message)
        } else {
            ResultRow(browse.works, onOpenDetail)
        }
    }
}

// ==================== 搜索页 ====================

private val SEARCH_SCOPES = listOf("全部" to "all", "电影" to "movie", "剧集" to "series", "综艺" to "variety", "人名" to "person")

/**
 * 搜索页（设计书 §2.1）：搜索框 + 范围切换（全部/电影/剧集/人名）+ 结果。
 * TV 端用系统输入法输入（TextField 聚焦后可调起），也支持遥控器选中结果。
 */
@Composable
fun SearchScreen(
    vm: MainViewModel,
    onOpenDetail: (WorkItem) -> Unit,
    onOpenPerson: (String, String) -> Unit,
) {
    val browse by vm.browse.collectAsState()
    var query by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf("all") }

    // 远程录入：手机推来的搜词到达时自动填入并搜索
    val remoteQuery by vm.remoteQuery.collectAsState()
    LaunchedEffect(remoteQuery) {
        remoteQuery?.let { q ->
            if (q.isNotBlank()) {
                query = q
                scope = "all"
                vm.doSearch(q, "all")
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
        SectionTitle("搜索")
        Spacer(Modifier.height(12.dp))
        TextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("输入片名 / 演员 / 导演") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color(0xFF1A1E25),
                unfocusedContainerColor = Color(0xFF14171C),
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
            Chip("搜索 ▶", selected = false, onClick = { vm.doSearch(query, scope) })
        }
        Spacer(Modifier.height(16.dp))
        if (browse.loading || browse.message != null || browse.works.isEmpty() && browse.people.isEmpty()) {
            BrowseStatus(browse.loading, browse.message ?: if (query.isBlank()) "输入片名开始搜索" else null)
        } else if (browse.people.isNotEmpty() && scope == "person") {
            SectionTitle("相关人物")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                browse.people.forEach { p ->
                    Chip("${p.name}${p.knownFor?.let { " · $it" } ?: ""}", selected = false,
                        onClick = { onOpenPerson(p.id, p.name) })
                }
            }
        } else {
            ResultRow(browse.works, onOpenDetail)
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
        SectionTitle("我的库")
        Spacer(Modifier.height(12.dp))
        if (!auth.isLoggedIn) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxSize()) {
                Text("登录后同步你的标记与口味档案", color = TvSpec.Dim, fontSize = 20.sp)
                Spacer(Modifier.height(18.dp))
                TvButton("扫码登录", primary = true, onClick = onScanLogin)
                Spacer(Modifier.height(12.dp))
                TvButton("账号登录 / 注册", onClick = onPasswordLogin)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LIBRARY_TABS.forEach { t -> Chip(t, selected = tab == t, onClick = { tab = t }) }
            }
            Spacer(Modifier.height(16.dp))
            if (browse.loading) {
                BrowseStatus(true, null)
            } else if (filtered.isEmpty()) {
                val hint = when (tab) {
                    "已观看" -> "还没有看过标记的作品"
                    "喜欢" -> "还没有标记喜欢的作品"
                    "不喜欢" -> "还没有标记不喜欢的作品"
                    else -> browse.message ?: "还没有标记，去发现页挑几部吧"
                }
                BrowseStatus(false, hint)
            } else {
                ResultRow(filtered, onOpenDetail)
            }
        }
    }
}

// ==================== 账户与帮助 ====================

/**
 * 账户与帮助栏目（设计书 §2.1 / A30 / CR-005）：
 * 账户状态、偏好测试、修改密码、应用升级、应用下载、帮助反馈、当前版本、切换账号、退出登录、关于我们。
 * 退出登录置底 + 二次确认由 vm.logout 承担（CR-005）。
 */
@Composable
fun AccountHelpScreen(
    vm: MainViewModel,
    auth: AuthState,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
    onOpenInfo: (InfoKind) -> Unit,
) {
    var confirmLogout by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        SectionTitle("账户与帮助")
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(if (auth.isLoggedIn) "${auth.user?.username ?: "已登录"}" else "登录 / 注册", primary = true, onClick = if (auth.isLoggedIn) onAccount else onPasswordLogin)
            TvButton("扫码登录", onClick = onScanLogin)
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("偏好测试", onClick = { onOpenInfo(InfoKind.TasteTest) })
            TvButton("修改密码", onClick = if (auth.isLoggedIn) onAccount else onPasswordLogin)
            TvButton("应用升级", onClick = { vm.checkUpdate(auto = false) })
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("应用下载", onClick = { onOpenInfo(InfoKind.AppDownload) })
            TvButton("帮助与反馈", onClick = { onOpenInfo(InfoKind.HelpFeedback) })
            TvButton("关于我们", onClick = { onOpenInfo(InfoKind.About) })
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("账号管理", onClick = if (auth.isLoggedIn) onAccount else onPasswordLogin)
            TvButton("界面语言", onClick = { onOpenInfo(InfoKind.Language) })
            TvButton("我提交的反馈", onClick = { onOpenInfo(InfoKind.Feedback) })
            TvButton("赞助品味", onClick = { onOpenInfo(InfoKind.Sponsor) })
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "当前版本：v${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_NAME} (${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE})",
            color = TvSpec.Dim, fontSize = 16.sp,
        )
        Spacer(Modifier.weight(1f))
        if (auth.isLoggedIn) {
            if (confirmLogout) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("确认退出登录？", color = TvSpec.Text, fontSize = 18.sp)
                    TvButton("确认退出", primary = true, onClick = { vm.logout(); confirmLogout = false })
                    TvButton("取消", onClick = { confirmLogout = false })
                }
            } else {
                TvButton("退出登录", onClick = { confirmLogout = true })
            }
        }
    }
}

// ==================== 趋势（设计书 §11.1：热播 + 榜单） ====================

/**
 * 趋势页（设计书 §11.1）：承接所有热播分组与榜单。
 * - 默认：热播分组横滑行（热播电影/剧集/综艺…）+ 榜单元数据入口（点选加载该榜作品）
 * - 点榜单后：显示该榜作品行 + 「← 返回榜单」，BackHandler 逐层返回
 * - 数据层复用 vm.loadCharts()（hotGroups+charts）与 vm.loadChartWorks(key)
 */
@Composable
fun TrendScreen(vm: MainViewModel, onOpenDetail: (WorkItem) -> Unit) {
    val browse by vm.browse.collectAsState()
    var selectedChart by remember { mutableStateOf<Pair<String, String>?>(null) } // key to title

    androidx.activity.compose.BackHandler(enabled = selectedChart != null) {
        selectedChart = null
    }

    LaunchedEffect(Unit) {
        if (browse.hotGroups.isEmpty() && browse.charts.isEmpty() && browse.works.isEmpty()) {
            vm.loadCharts()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("趋势", color = TvSpec.Text, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))

        when {
            selectedChart != null -> {
                // 榜单作品子视图
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("← 返回榜单", onClick = { selectedChart = null })
                    Text("${selectedChart!!.second}", color = TvSpec.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(16.dp))
                if (browse.loading || browse.message != null) {
                    BrowseStatus(browse.loading, browse.message)
                } else if (browse.works.isNotEmpty()) {
                    ResultRow(browse.works, onOpenDetail)
                } else {
                    Text("榜单数据准备中", color = TvSpec.Dim, fontSize = 20.sp)
                }
            }

            browse.loading && browse.hotGroups.isEmpty() && browse.charts.isEmpty() -> {
                BrowseStatus(true, null)
            }

            browse.hotGroups.isEmpty() && browse.charts.isEmpty() -> {
                BrowseStatus(false, browse.message ?: "榜单数据准备中")
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(TvSpec.RowSpacing),
                ) {
                    // 热播分组
                    itemsIndexed(browse.hotGroups) { idx, group ->
                        Column {
                            Text(group.title, color = TvSpec.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            ResultRow(group.items, onOpenDetail)
                        }
                    }
                    // 榜单入口：按内容类型分组（电影/剧集/综艺/动漫），每组热度+口碑两榜。
                    // 分组来自 BUILTIN_CHARTS（内置目录），不依赖后端 /v1/charts 是否就绪，永不空白。
                    val chartGroups = browse.charts.groupBy { it.group.ifBlank { "榜单" } }
                    chartGroups.forEach { (groupName, chartsInGroup) ->
                        item {
                            Column {
                                Text(groupName, color = TvSpec.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(10.dp))
                                androidx.compose.foundation.lazy.LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    items(chartsInGroup, key = { it.key }) { chart ->
                                        Chip(chart.title, selected = false, onClick = {
                                            selectedChart = chart.key to chart.title
                                            vm.loadChartWorks(chart.key)
                                        })
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(40.dp)) }
                }
            }
        }
    }
}
