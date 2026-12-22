package com.truegrid.pinwei.tvnative.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.EmbedResponse
import com.truegrid.pinwei.tvnative.data.VideoItem
import com.truegrid.pinwei.tvnative.data.WorkDetail
import com.truegrid.pinwei.tvnative.data.WorkItem
import com.truegrid.pinwei.tvnative.platform.AppLaunchRouter
import com.truegrid.pinwei.tvnative.platform.AppRoutingRules
import com.truegrid.pinwei.tvnative.platform.InstalledAppAction
import com.truegrid.pinwei.tvnative.platform.LaunchResult
import com.truegrid.pinwei.tvnative.platform.TargetCategory

/**
 * 详情页：作品信息 + 片花/影评列表
 * - 顶部：海报 + 标题 + 评分 + 类型/年份 + 推荐理由
 * - 下方：视频列表（预告片/影评），遥控器 OK 播放
 * - 返回键由外层处理
 */
@Composable
fun DetailScreen(
    item: WorkItem,
    isMainland: Boolean,
    routingRules: AppRoutingRules,
    onBack: () -> Unit,
    onPlay: (VideoItem) -> Unit,
    likedCrew: Set<String> = emptySet(),
    onToggleCrewLike: (String, String, (String?) -> Unit) -> Unit = { _, _, cb -> cb("请先登录后再评价影人") },
) {
    val context = LocalContext.current
    var embed by remember { mutableStateOf<EmbedResponse?>(null) }
    // 本机已装目标（仅展示已装；未装隐藏、绝不引导安装）——单机闭环核心
    var installedTargets by remember { mutableStateOf<List<InstalledAppAction>>(emptyList()) }
    // 「去哪看」应用选择器：默认收起为按钮，点击才弹层（对齐"片花点播放才动作"的交互）
    var showPicker by remember { mutableStateOf(false) }
    // 004：详情补充（简介/演职员/题材），列表 brief() 不含，单独加载
    var detail by remember { mutableStateOf<WorkDetail?>(null) }
    var overviewExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(item.id) {
        embed = ApiClient.embed(item.id)
        overviewExpanded = false
    }
    LaunchedEffect(item.id) {
        detail = ApiClient.detailParsed(item.id)
    }
    LaunchedEffect(routingRules) {
        // 028-C：Stremio 置顶（用户"播放按钮对应最好是 Stremio"）——仅重排展示顺序，
        // 仍在本机已装范围内、不引导安装、不新增未装项（设计书 A10 单机闭环铁律）。
        val detected = AppLaunchRouter.getInstalledTargets(context, routingRules.targets)
        installedTargets = detected.sortedByDescending { it.id == "stremio" }
    }
    // 片名：按归属取"用户看得懂"的词——大陆用中文片名，海外用英文原名。
    // 028/029：大陆界面=中文，片花/影评与播放都用中文片名；海外界面=英文，用英文原名。
    val titleQuery = item.title
    val titleOrig = item.titleOrig?.takeIf { it.isNotBlank() }
    // Stremio 等按英文原名索引的播放器：中文片名搜不到，固定用英文原名（无则回退 title）
    val stremioQuery = titleOrig ?: item.title
    // IMDb ID：数据结构暂无独立字段（后端数据无 imdb_id），走 query 搜索兜底；
    // 028-C：待后端补 imdb_id + CI 部署后，Stremio 可升级为 IMDb 直达。
    val imdbId: String? = null

    // 按 IP 归属排序：大陆墙内 B站源排前（可达），海外 YouTube 源排前
    val videos = remember(embed, isMainland) {
        val all = embed?.videos.orEmpty()
        if (isMainland) {
            all.sortedWith(compareByDescending<VideoItem> { it.isBilibili }.thenBy { it.videoid })
        } else {
            all.sortedWith(compareByDescending<VideoItem> { !it.isBilibili }.thenBy { it.videoid })
        }
    }

    Box(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        LazyColumn(
            contentPadding = PaddingValues(
                horizontal = TvSpec.SafeHorizontal,
                vertical = TvSpec.SafeVertical,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    // 海报（详情优先用高清竖版 poster_hd，缺失回退列表 poster）
                    Box(
                        Modifier
                            .width(200.dp)
                            .height(290.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF26303F)),
                    ) {
                        val posterUrl = detail?.posterHd ?: item.poster
                        if (!posterUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = posterUrl,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    // 信息
                    Column {
                        Text(item.title, color = TvSpec.Text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        if (item.scoreText.isNotBlank()) {
                            Text(item.scoreText, color = TvSpec.AccentLight, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(item.metaLine, color = TvSpec.Dim, fontSize = 16.sp)
                        Spacer(Modifier.height(12.dp))
                        // 004：题材 chips（详情 tags 优先，回退列表 genres）
                        val chips = detail?.tags?.takeIf { it.isNotEmpty() } ?: item.genres.orEmpty()
                        DetailChips(chips, TvSpec.Dim)
                        Spacer(Modifier.height(10.dp))
                        // 004：演职员 pill（导演/主演，来自详情接口）
                        // BUG-006：pill 可聚焦、OK 点心（喜欢/取消），复用后端 like-person
                        if (detail?.directors?.isNotEmpty() == true || detail?.cast?.isNotEmpty() == true) {
                            CreditPills(detail!!.directors, detail!!.cast, likedCrew, onToggleCrewLike, context)
                            Spacer(Modifier.height(10.dp))
                        }
                        item.reason?.let {
                            Text(it, color = TvSpec.Accent, fontSize = 16.sp)
                            Spacer(Modifier.height(10.dp))
                        }
                        // 004：简介（3行折叠，可展开/收起；遥控器可聚焦）
                        detail?.overview?.let { ov ->
                            OverviewBlock(
                                text = ov,
                                expanded = overviewExpanded,
                                onToggle = { overviewExpanded = !overviewExpanded },
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = onBack,
                                colors = ButtonDefaults.buttonColors(containerColor = TvSpec.Panel),
                                modifier = Modifier.focusable(true),
                            ) { Text("返回", color = TvSpec.Text) }
                            // 023 双端一致：▶ 播放——弹本机已装播放器让用户选，搜界面语言片名（非内置播放）。
                            if (installedTargets.isNotEmpty()) {
                                Button(
                                    onClick = { showPicker = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = TvSpec.Accent),
                                    modifier = Modifier.focusable(true),
                                ) {
                                    Text("▶ 播放", color = TvSpec.Bg, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // ===== 去哪看：收起为上方按钮，点击才弹选择器（详情主体回归干净）=====
            // 应用列表不再常驻平铺，避免抢占海报/片花的视觉焦点。

            // 024：片花/影评 = 关键词搜索入口（不推荐某一条具体视频，跳 B站/YouTube 搜索结果）
            item {
                val sourceHint = if (isMainland) "片花 · 影评（B站搜索）" else "片花 · 影评（YouTube 搜索）"
                Text(sourceHint, color = TvSpec.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("按片名搜索，由你挑选想看的内容", color = TvSpec.Dim, fontSize = 14.sp)
            }
            item {
                // 029-A：两个搜索入口卡：片花 / 影评。点击调本机已装 B站/YouTube 客户端，
                // 带「用户语言片名 + 片花/影评」关键词直达搜索；不写死过滤参数（用户自由选择）。
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ClipSearchCard(
                        label = "片花",
                        platform = if (isMainland) "哔哩哔哩" else "YouTube",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openClipSearch(context, titleQuery, stremioQuery, "片花", isMainland, installedTargets)
                        },
                    )
                    ClipSearchCard(
                        label = "影评",
                        platform = if (isMainland) "哔哩哔哩" else "YouTube",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openClipSearch(context, titleQuery, stremioQuery, "影评", isMainland, installedTargets)
                        },
                    )
                }
            }
        }

        // 「去哪看」应用选择器：模态弹层，点卡片调起后自动关闭；返回键由 Dialog 拦截。
        if (showPicker) {
            LaunchPickerDialog(
                targets = installedTargets,
                titleQuery = titleQuery,
                stremioQuery = stremioQuery,
                imdbId = imdbId,
                onDismiss = { showPicker = false },
                onLaunched = { result ->
                    showPicker = false
                    val msg = when (result) {
                        is LaunchResult.DirectOpened -> "正在打开应用搜《${titleQuery}》…"
                        is LaunchResult.OpenedWithClipboard -> "已复制《${titleQuery}》，打开应用后粘贴即可搜"
                        is LaunchResult.Failed -> "没能打开该应用"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

/**
 * 029-A：片花/影评 = 关键词搜索入口（不推荐某一条具体视频，只简化搜索）。
 * 用户自由选择：我们只把「用户语言片名 + 片花/影评」关键词调进本机已装 B站/YouTube 客户端，
 * 具体看哪条片花/影评由用户在客户端里挑——不写死 order/duration/sp 过滤参数。
 *
 * 语言"看得懂听得懂"（关键）：
 * - 大陆（中文界面）：中文片名 + "片花"/"影评" → 哔哩哔哩客户端
 * - 海外（英文界面）：英文原名 + "trailer"/"review" → YouTube 客户端
 *
 * 唤起路径：优先本机已装客户端的带词深链（bilibili://search?keyword= / vnd.youtube://results?search_query=），
 * 复用 AppLaunchRouter（显式 setPackage、失败无感降级）。本机没装对应客户端时，降级浏览器网页搜索页——
 * 网页兜底仍带 order=totalrank&duration=2（B站）/ 靠关键词（YouTube），保证功能不落空。
 */
private fun buildClipSearchUrl(title: String, kind: String, isMainland: Boolean): String {
    val kw = "$title $kind"
    val enc = java.net.URLEncoder.encode(kw, "UTF-8")
    return if (isMainland) {
        "https://search.bilibili.com/video?keyword=$enc&order=totalrank&duration=2"
    } else {
        "https://www.youtube.com/results?search_query=$enc"
    }
}

private fun openClipSearch(
    context: android.content.Context,
    titleCn: String,          // 中文片名（大陆用户看得懂）
    titleOrig: String,        // 英文原名（海外用户看得懂）
    kind: String,             // "片花" / "影评"
    isMainland: Boolean,
    installedTargets: List<InstalledAppAction>,
) {
    // 关键词按归属取"用户语言"：大陆中文 + 片花/影评，海外英文原名 + trailer/review
    val (title, kindWord, targetId) = if (isMainland) {
        Triple(titleCn, kind, "bilibili")
    } else {
        val en = if (kind == "片花") "trailer" else "review"
        Triple(titleOrig, en, "youtube")
    }
    val kw = "$title $kindWord"

    // 029-A：优先调本机已装客户端（含第三方 bbll/云电视等，规则表已列候选）
    val target = installedTargets.firstOrNull { it.id == targetId }
    if (target != null) {
        val result = AppLaunchRouter.launchTarget(context, target, titleQuery = kw)
        val msg = when (result) {
            is LaunchResult.DirectOpened -> "正在打开${target.appLabel}搜《$title $kindWord》…"
            is LaunchResult.OpenedWithClipboard -> "已复制关键词，打开应用后粘贴即可搜"
            is LaunchResult.Failed -> "没能打开该应用，改用浏览器搜索"
        }
        // 显式调起"成功"即返回；降级场景（Failed / 复制兜底）继续开网页更直观，
        // 但复制兜底也已把词放进剪贴板，这里只提示、不重复开网页。
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        if (result !is LaunchResult.Failed) return
    }

    // 降级：本机没装对应客户端 / 调起失败 → 浏览器网页搜索页（保留 024 的过滤参数）
    val url = buildClipSearchUrl(title, kindWord, isMainland)
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        Toast.makeText(context, "本机没有浏览器，无法打开搜索页", Toast.LENGTH_SHORT).show()
    }
}

/** 024：片花/影评搜索入口卡（遥控器 OK 打开搜索页，焦点放大+金边）。 */
@Composable
private fun ClipSearchCard(
    label: String,
    platform: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) TvSpec.Panel else TvSpec.Panel.copy(alpha = 0.6f))
            .border(2.dp, if (focused) TvSpec.Accent else TvSpec.Dim.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .scale(if (focused) 1.03f else 1f)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clickableTV(onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("⌕  $label", color = if (focused) TvSpec.AccentLight else TvSpec.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("在 $platform 搜索", color = TvSpec.Dim, fontSize = 14.sp)
        Text("按片名搜索，自己挑 ▶", color = TvSpec.Dim, fontSize = 13.sp)
    }
}

/** 题材 chips（004）：详情 tags 优先，回退 genres；pill 胶囊，克制展示。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailChips(items: List<String>, color: Color) {
    if (items.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.take(10).forEach { tag ->
            Text(
                text = tag,
                color = color,
                fontSize = 14.sp,
                modifier = Modifier
                    .border(1.dp, TvSpec.Panel, RoundedCornerShape(20.dp))
                    .background(TvSpec.Panel, RoundedCornerShape(20.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

/** 演职员 pill（004 + BUG-006）：导演/主演胶囊，可聚焦、OK 点心喜欢/取消；缺失显示"未标注"。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreditPills(
    directors: List<String>,
    cast: List<String>,
    likedCrew: Set<String>,
    onToggleCrewLike: (String, String, (String?) -> Unit) -> Unit,
    context: android.content.Context,
) {
    @Composable
    fun CrewChip(name: String, role: String, prefix: String) {
        var focused by remember { mutableStateOf(false) }
        val liked = likedCrew.contains("$role:$name")
        Text(
            text = (if (liked) "♥ " else "") + prefix + name,
            color = when {
                liked -> TvSpec.Accent
                focused -> TvSpec.Text
                else -> TvSpec.Dim
            },
            fontSize = 14.sp,
            modifier = Modifier
                .background(if (liked) Color(0xFF3A2E12) else TvSpec.Panel, RoundedCornerShape(20.dp))
                .border(1.dp, if (focused || liked) TvSpec.Accent else Color.Transparent, RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 5.dp)
                .focusable(true)
                .onFocusChanged { focused = it.isFocused }
                .clickable {
                    onToggleCrewLike(name, role) { msg ->
                        if (!msg.isNullOrBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        directors.forEach { name -> CrewChip(name, "director", "导演 · ") }
        cast.take(8).forEach { name -> CrewChip(name, "actor", "") }
        if (directors.isEmpty() && cast.isEmpty()) {
            Text("演职员：未标注", color = TvSpec.Dim, fontSize = 14.sp)
        }
    }
}

/** 简介（004）：默认 3 行折叠，展开/收起按钮可聚焦（遥控器 OK 触发）。 */
@Composable
private fun OverviewBlock(text: String, expanded: Boolean, onToggle: () -> Unit) {
    Column {
        Text(
            text = text,
            color = TvSpec.Text,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (expanded) "收起 ▲" else "展开简介 ▼",
            color = TvSpec.Accent,
            fontSize = 15.sp,
            modifier = Modifier
                .clickable { onToggle() }
                .focusable(true)
                .padding(vertical = 4.dp),
        )
    }
}

/**
 * 「去哪看」应用选择器（模态弹层）：列出本机已装目标，遥控器选一个带词调起。
 * 用 Compose Dialog——返回键天然只关弹层，不与详情页/全局返回键冲突；
 * 焦点隔离在弹层内，不误触底层海报/片花。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LaunchPickerDialog(
    targets: List<InstalledAppAction>,
    titleQuery: String,
    stremioQuery: String,
    imdbId: String?,
    onDismiss: () -> Unit,
    onLaunched: (LaunchResult) -> Unit,
) {
    val ctx = LocalContext.current
    val legalTargets = targets.filter { it.category == TargetCategory.LEGAL }
    val localTargets = targets.filter { it.category == TargetCategory.LOCAL }
    val playerTargets = targets.filter { it.category == TargetCategory.PLAYER }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(TvSpec.Panel)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text("用哪个应用看这部片？", color = TvSpec.AccentLight, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("《${titleQuery}》· 选一个已装应用，按用途分三类", color = TvSpec.Dim, fontSize = 16.sp)

            if (legalTargets.isNotEmpty()) {
                Text("正版平台 · 在线搜片", color = TvSpec.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                PickerCardGrid(legalTargets, titleQuery, stremioQuery, imdbId, ctx, onLaunched)
            }
            // 本地 / NAS 片库：NAS 用户核心入口。明确告知用途，避免误以为能在线搜片。
            if (localTargets.isNotEmpty()) {
                Text("本地 · NAS 片库", color = TvSpec.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("打开后到你自己的本地目录 / 局域网片库里找片（片名已复制，可粘贴搜索）",
                    color = TvSpec.Dim, fontSize = 13.sp)
                PickerCardGrid(localTargets, titleQuery, stremioQuery, imdbId, ctx, onLaunched)
            }
            if (playerTargets.isNotEmpty()) {
                Text("本机应用 · 搜片", color = TvSpec.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                PickerCardGrid(playerTargets, titleQuery, stremioQuery, imdbId, ctx, onLaunched)
            }

            TvButton("关闭", onClick = onDismiss)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickerCardGrid(
    targets: List<InstalledAppAction>,
    titleQuery: String,
    stremioQuery: String,
    imdbId: String?,
    ctx: android.content.Context,
    onLaunched: (LaunchResult) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        targets.forEach { target ->
            PlatformCard(
                target = target,
                imdbId = imdbId,
                onClick = {
                    // 028：Stremio 用英文原名搜（中文片名 Cinemeta 搜不到），其余应用用界面语言片名
                    val query = if (target.id == "stremio") stremioQuery else titleQuery
                    onLaunched(
                        AppLaunchRouter.launchTarget(
                            context = ctx,
                            target = target,
                            titleQuery = query,
                            imdbId = imdbId,
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun PlatformCard(target: InstalledAppAction, imdbId: String?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .size(width = 150.dp, height = 96.dp)
            .scale(if (focused) 1.08f else 1f)
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) TvSpec.Panel else Color(0xFF141920))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.Accent else Color(0xFF2A3140),
                shape = RoundedCornerShape(10.dp),
            )
            .padding(12.dp)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clickableTV(onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 真实应用图标（取自系统 PackageManager，与电视桌面一致）；
        // 读取失败时回落首字占位（不复制任何品牌 Logo/素材，附件合规要求）。
        if (target.appIcon != null) {
            AsyncImage(
                model = target.appIcon,
                contentDescription = target.appLabel,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
        } else {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(TvSpec.Accent),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    target.appLabel.take(1),
                    color = TvSpec.Bg,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            target.appLabel,
            color = TvSpec.Text,
            fontSize = 16.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
        // 副标：三级能力标签（对应设计书的 100/80/60 分）
        //  100「直达详情」= 带 IMDb ID 深链且本片有 imdb_id（当前数据源未接通，预留）
        //  80 「直达搜索」= 带词深链 或 本机探测到搜索意图（免粘贴）
        //  60 「打开应用」= 只能开首页/本地播放器（复制兜底）
        val sub = when {
            // 本地/NAS 片库：不是在线搜片，标明用途——打开后到自己的片库找片
            target.category == TargetCategory.LOCAL -> "本地片库 · NAS"
            target.supportsImdb && !imdbId.isNullOrBlank() -> "直达详情 · 100"
            target.hasKeywordDeeplink || target.searchIntent != null ||
                target.strategy == com.truegrid.pinwei.tvnative.platform.LaunchStrategy.MEDIA_PLAY_SEARCH -> "直达搜索 · 80"
            else -> "打开应用 · 60"
        }
        Text(sub, color = if (sub.endsWith("100")) TvSpec.Accent else TvSpec.Dim, fontSize = 12.sp)
    }
}

@Composable
private fun VideoRow(video: VideoItem, onPlay: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(TvSpec.Panel)
            .padding(12.dp)
            .focusable(true)
            .clickableTV(onPlay),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(120.dp)
                .height(70.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF26303F)),
        ) {
            if (!video.thumb.isNullOrBlank()) {
                AsyncImage(video.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Column(Modifier.weight(1f)) {
            Text(video.title, color = TvSpec.Text, fontSize = 16.sp, maxLines = 2)
            val source = if (video.isBilibili) "哔哩哔哩" else "YouTube"
            val sub = listOfNotNull(video.type ?: video.category, source).joinToString(" · ")
            Text(sub, color = TvSpec.Dim, fontSize = 13.sp)
        }
        Text("▶ 播放", color = TvSpec.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

private fun Modifier.clickableTV(onClick: () -> Unit): Modifier =
    this.clickable(enabled = true, onClick = onClick)
