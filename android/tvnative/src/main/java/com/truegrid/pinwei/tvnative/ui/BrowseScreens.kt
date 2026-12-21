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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
    var region by remember { mutableStateOf("") }
    var decade by remember { mutableStateOf("") }

    fun submit() {
        val f = org.json.JSONObject().apply {
            put("scope", if (type.isBlank()) "all" else type)
            put("sort", sort)
            if (region.isNotBlank()) put("region", region)
            if (decade.isNotBlank()) put("decade", decade)
        }
        vm.doFilter(f)
    }
    LaunchedEffect(Unit) { submit() }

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
                listOf("全部" to "", "华语" to "huayu", "美加" to "us", "欧洲" to "eu", "日本" to "jp", "韩国" to "kr").forEach { (label, value) ->
                    Chip(label, selected = region == value, onClick = { region = value; submit() })
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("年代", color = TvSpec.Dim, fontSize = 16.sp)
                listOf("全部" to "", "2020s" to "2020s", "2010s" to "2010s", "2000s" to "2000s", "更早" to "old").forEach { (label, value) ->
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
fun SearchScreen(vm: MainViewModel, onOpenDetail: (WorkItem) -> Unit) {
    val browse by vm.browse.collectAsState()
    var query by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf("all") }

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
                    Chip("${p.name}${p.knownFor?.let { " · $it" } ?: ""}", selected = false, onClick = {})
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
 * 后端 /v1/marks 返回标记作品，前端按 state 过滤（全部=有任意标记）。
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
            if (browse.loading || browse.message != null) {
                BrowseStatus(browse.loading, browse.message)
            } else {
                // 标记状态字段暂未在 WorkItem 暴露，先用全量（后续接 mark state 精确过滤）
                ResultRow(browse.works, onOpenDetail)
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
            TvButton("偏好测试", onClick = onAccount)
            TvButton("修改密码", onClick = onAccount)
            TvButton("应用升级", onClick = { vm.checkUpdate(auto = false) })
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("应用下载", onClick = onAccount)
            TvButton("帮助与反馈", onClick = onAccount)
            TvButton("关于我们", onClick = onAccount)
        }
        Spacer(Modifier.height(14.dp))
        Text("当前版本：v2.11.0", color = TvSpec.Dim, fontSize = 16.sp)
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
