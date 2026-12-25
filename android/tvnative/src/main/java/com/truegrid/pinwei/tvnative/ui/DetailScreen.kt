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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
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
    onOpenPerson: (String, String) -> Unit = { _, _ -> },  // FB-031：点名字打开人物详情(id,name)
    initialSeason: Int? = null,  // FB-036：搜索/筛选命中某季时默认展开该季（null=第1季）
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

    // 榜单字符串 id（db1292052 / m1600421 等）无数字 movie_id，不请求详情/embed，直接用 brief 展示
    LaunchedEffect(item.itemKey) {
        embed = if (item.id > 0) ApiClient.embed(item.id) else null
        overviewExpanded = false
    }
    LaunchedEffect(item.itemKey) {
        detail = if (item.id > 0) ApiClient.detailParsed(item.id) else null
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
                            .background(TvSpec.FocusBg),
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
                        Text(item.title, color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        if (item.scoreText.isNotBlank()) {
                            Text(item.scoreText, color = TvSpec.AccentLight, fontSize = fs(20f), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(item.metaLine, color = TvSpec.Dim, fontSize = fs(16f))
                        Spacer(Modifier.height(12.dp))
                        // 004：软标签（FB-031：全部显示、/ 分隔、纯文本无边框）
                        val chips = detail?.tags?.takeIf { it.isNotEmpty() } ?: item.genres.orEmpty()
                        SoftTags(chips, TvSpec.Dim)
                        Spacer(Modifier.height(10.dp))
                        // FB-028/031：演职员分两栏（导演/演员），头像+名字+心形三态
                        if (detail?.directors?.isNotEmpty() == true || detail?.cast?.isNotEmpty() == true) {
                            CreditRows(
                                directors = detail!!.directors,
                                cast = detail!!.cast,
                                likedCrew = likedCrew,
                                onToggleCrewLike = onToggleCrewLike,
                                onOpenPerson = onOpenPerson,
                                context = context,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        item.reason?.let {
                            Text(it, color = TvSpec.Accent, fontSize = fs(16f))
                            Spacer(Modifier.height(10.dp))
                        }
                        // 004：简介（FB-030：按需折叠）
                        detail?.overview?.let { ov ->
                            OverviewBlock(
                                text = ov,
                                expanded = overviewExpanded,
                                onToggle = { overviewExpanded = !overviewExpanded },
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        // FB-036：剧集选集区（仅多季/多集显示，电影不显示）
                        detail?.takeIf { it.hasEpisodes }?.let { d ->
                            SeasonEpisodeBlock(
                                seasons = d.seasons,
                                titleCn = titleQuery,
                                stremioQuery = stremioQuery,
                                isMainland = isMainland,
                                installedTargets = installedTargets,
                                initialSeason = initialSeason,
                                context = context,
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = onBack,
                                colors = ButtonDefaults.buttonColors(containerColor = TvSpec.Panel),
                            ) { Text("返回", color = TvSpec.Text) }
                            // FB-052：仅把显示文案改为「选择平台播放」，功能不变（仍弹平台选择器，非 APP 内播放）
                            if (installedTargets.isNotEmpty()) {
                                Button(
                                    onClick = { showPicker = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = TvSpec.Accent),
                                ) {
                                    Text(t("play_platform"), color = TvSpec.OnAccent, fontWeight = FontWeight.Bold)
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
                val sourceHint = if (isMainland) t("clips_bili") else t("clips_yt")
                Text(sourceHint, color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(t("search_by_title"), color = TvSpec.Dim, fontSize = fs(14f))
            }
            item {
                // FB-053：平台按归属（B站/YouTube），关键词按界面语言（中文界面传中文片名+片花/影评）
                val uiLang = LocalUiLang.current
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ClipSearchCard(
                        label = t("clip"),
                        platform = if (isMainland) "哔哩哔哩" else "YouTube",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openClipSearch(context, titleQuery, stremioQuery, "片花", isMainland, installedTargets, uiLang)
                        },
                    )
                    ClipSearchCard(
                        label = t("review"),
                        platform = if (isMainland) "哔哩哔哩" else "YouTube",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openClipSearch(context, titleQuery, stremioQuery, "影评", isMainland, installedTargets, uiLang)
                        },
                    )
                    // R74 双入口：网页优先带 duration=2（B站 10–30 分钟）+ order=totalrank，
                    // 保证「长视频 + 最相关」真正生效；上面两张卡仍走 029-A 客户端优先。
                    ClipSearchCard(
                        label = "长影评",
                        platform = if (isMainland) "B站网页" else "YouTube 网页",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openLongReviewWeb(context, titleQuery, stremioQuery, isMainland, uiLang)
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
    val kw = if (!isMainland && kind == "影评") "$title review -shorts" else "$title $kind"
    val enc = java.net.URLEncoder.encode(kw, "UTF-8")
    return if (isMainland) {
        "https://search.bilibili.com/video?keyword=$enc&order=totalrank&duration=2"
    } else {
        "https://www.youtube.com/results?search_query=$enc"
    }
}

/** R74：长影评网页入口——不走客户端深链，直接浏览器打开带长视频过滤的搜索页 */
private fun openLongReviewWeb(
    context: android.content.Context,
    titleCn: String,
    titleOrig: String,
    isMainland: Boolean,
    uiLang: UiLang,
) {
    val isCn = uiLang == UiLang.ZH || uiLang == UiLang.HANT
    val title = if (isCn) titleCn else titleOrig
    val kindWord = when (uiLang) {
        UiLang.ZH -> "影评"
        UiLang.HANT -> "影評"
        UiLang.EN -> "review"
        UiLang.JA -> "レビュー"
        UiLang.KO -> "리뷰"
    }
    val url = buildClipSearchUrl(title, kindWord, isMainland)
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        Toast.makeText(context, "本机没有浏览器，无法打开搜索页", Toast.LENGTH_SHORT).show()
    }
}

private fun openClipSearch(
    context: android.content.Context,
    titleCn: String,          // 中文片名
    titleOrig: String,        // 英文原名
    kind: String,             // "片花" / "影评"
    isMainland: Boolean,      // 平台归属：大陆 B站 / 海外 YouTube（与关键词语言解耦）
    installedTargets: List<InstalledAppAction>,
    uiLang: UiLang,           // FB-053：关键词语言跟随用户界面语言
) {
    // FB-053：平台按 IP 归属，关键词按界面语言——中文界面传「末代皇帝 片花」，不传英文原名+trailer
    val isCn = uiLang == UiLang.ZH || uiLang == UiLang.HANT
    val title = if (isCn) titleCn else titleOrig
    val kindWord = when (uiLang) {
        UiLang.ZH -> kind
        UiLang.HANT -> if (kind == "片花") "預告" else "影評"
        UiLang.EN -> if (kind == "片花") "trailer" else "review"
        UiLang.JA -> if (kind == "片花") "予告" else "レビュー"
        UiLang.KO -> if (kind == "片花") "예고편" else "리뷰"
    }
    val targetId = if (isMainland) "bilibili" else "youtube"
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
            .graphicsLayer { val s = if (focused) 1.03f else 1f; scaleX = s; scaleY = s }
            .onFocusChanged { focused = it.isFocused }
            .clickableTV(onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("⌕  $label", color = if (focused) TvSpec.AccentLight else TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
        Text("在 $platform 搜索", color = TvSpec.Dim, fontSize = fs(14f))
        Text("按片名搜索，自己挑 ▶", color = TvSpec.Dim, fontSize = fs(13f))
    }
}

/** FB-031：软标签全部显示、"/" 分隔、纯文本无边框（非按钮不加边框）。 */
@Composable
private fun SoftTags(items: List<String>, color: Color) {
    if (items.isEmpty()) return
    Text(
        text = items.joinToString(" / "),
        color = color,
        fontSize = fs(14f),
        lineHeight = 22.sp,
    )
}

/**
 * FB-036：剧集选集区——季横滑 chip（默认第1季，或搜索命中的 initialSeason）+ 当前季剧集网格。
 * 点某集带季集参数关键词搜片（openEpisodeSearch），不内嵌播放。
 */
@Composable
private fun SeasonEpisodeBlock(
    seasons: List<com.truegrid.pinwei.tvnative.data.Season>,
    titleCn: String,
    stremioQuery: String,
    isMainland: Boolean,
    installedTargets: List<InstalledAppAction>,
    initialSeason: Int?,
    context: android.content.Context,
) {
    if (seasons.isEmpty()) return
    val startSeason = initialSeason?.let { s -> seasons.firstOrNull { it.number == s } ?: seasons.first() }
        ?: seasons.first()
    var selectedSeason by remember(seasons) { mutableStateOf(startSeason.number) }
    val current = seasons.firstOrNull { it.number == selectedSeason } ?: seasons.first()

    Column {
        Text("选集", color = TvSpec.AccentLight, fontSize = fs(17f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        // 季切换 chip（横滑、遥控器可聚焦）
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(seasons, key = { "s_${it.number}" }) { s ->
                SeasonChip(
                    text = "第${s.number}季",
                    selected = s.number == selectedSeason,
                    onClick = { selectedSeason = s.number },
                    // R44：焦点移到哪一季即切到该季剧集，无需再按 OK
                    onFocused = { if (s.number != selectedSeason) selectedSeason = s.number },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        // 当前季剧集网格（每集一个可聚焦按钮）
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(current.episodes, key = { "e_${current.number}_${it.number}" }) { ep ->
                EpisodeChip(
                    text = ep.title.ifBlank { "S%02dE%02d".format(current.number, ep.number) },
                    onClick = {
                        openEpisodeSearch(
                            context, titleCn, stremioQuery, current.number, ep.number, isMainland, installedTargets,
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun SeasonChip(text: String, selected: Boolean, onClick: () -> Unit, onFocused: () -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    Text(
        text,
        color = if (focused) TvSpec.AccentLight else if (selected) TvSpec.Accent else TvSpec.Text,
        fontSize = fs(15f),
        fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            // R44：selected 降权为 1dp 细边 + 淡金文字（不再整块实心黄底），focused 才是 2dp 金边 + FocusBg
            .background(if (focused) TvSpec.FocusBg else TvSpec.Panel)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.AccentLight else if (selected) TvSpec.Accent else TvSpec.Dim.copy(alpha = 0.4f),
                shape = RoundedCornerShape(18.dp),
            )
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .onFocusChanged {
                val was = focused
                focused = it.isFocused
                if (it.isFocused && !was) onFocused()
            }
            .clickableTV(onClick),
    )
}

@Composable
private fun EpisodeChip(text: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Text(
        text,
        color = if (focused) TvSpec.AccentLight else TvSpec.Text,
        fontSize = fs(14f),
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused) TvSpec.Panel else TvSpec.Panel.copy(alpha = 0.6f))
            .border(1.dp, if (focused) TvSpec.Accent else TvSpec.Dim.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickableTV(onClick),
    )
}

/**
 * FB-028/031：演职员分两栏（导演 / 演员），每栏横滑。
 * 三态：① 可点开简介→名字按钮（有边框/可聚焦，OK 进详情）；② 可加❤️→独立心形按钮（♡ 透明白边 / ♥ 实心）；
 *      ③ 不可点/不可加→纯文本无边框不可聚焦（不浪费遥控器焦点）。
 * 头像：photo 有则真图，无则首字圆形占位（数据就绪自动点亮）。
 */
@Composable
private fun CreditRows(
    directors: List<com.truegrid.pinwei.tvnative.data.CrewMember>,
    cast: List<com.truegrid.pinwei.tvnative.data.CrewMember>,
    likedCrew: Set<String>,
    onToggleCrewLike: (String, String, (String?) -> Unit) -> Unit,
    onOpenPerson: (String, String) -> Unit,
    context: android.content.Context,
) {
    if (directors.isEmpty() && cast.isEmpty()) {
        Text("演职员：未标注", color = TvSpec.Dim, fontSize = fs(14f))
        return
    }
    if (directors.isNotEmpty()) {
        Text("导演", color = TvSpec.AccentLight, fontSize = fs(17f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(directors, key = { "d_${it.name}" }) { m ->
                CrewCard(m, "director", likedCrew, onToggleCrewLike, onOpenPerson, context)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    if (cast.isNotEmpty()) {
        Text("演员", color = TvSpec.AccentLight, fontSize = fs(17f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cast, key = { "a_${it.name}" }) { m ->
                CrewCard(m, "actor", likedCrew, onToggleCrewLike, onOpenPerson, context)
            }
        }
    }
}

/** 单个演职员卡：头像 + 名字（按钮/纯文本）+ 心形（可加心时）。 */
@Composable
private fun CrewCard(
    m: com.truegrid.pinwei.tvnative.data.CrewMember,
    role: String,
    likedCrew: Set<String>,
    onToggleCrewLike: (String, String, (String?) -> Unit) -> Unit,
    onOpenPerson: (String, String) -> Unit,
    context: android.content.Context,
) {
    val liked = likedCrew.contains("$role:${m.name}")
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Panel.copy(alpha = 0.5f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 头像：真图 or 首字圆形占位
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(50))
                .background(TvSpec.Accent),
            contentAlignment = Alignment.Center,
        ) {
            if (!m.photo.isNullOrBlank()) {
                AsyncImage(m.photo, contentDescription = m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(m.name.take(1), color = TvSpec.OnAccent, fontSize = fs(18f), fontWeight = FontWeight.Bold)
            }
        }
        // 名字：可点开=按钮（边框+聚焦+OK进详情）；不可点=纯文本无边框
        if (m.canOpen) {
            var focused by remember { mutableStateOf(false) }
            Text(
                m.name,
                color = if (focused) TvSpec.AccentLight else TvSpec.Text,
                fontSize = fs(15f),
                maxLines = 1,
                modifier = Modifier
                    .border(1.dp, if (focused) TvSpec.Accent else TvSpec.Dim.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .onFocusChanged { focused = it.isFocused }
                    .clickableTV { onOpenPerson(m.id ?: "", m.name) },
            )
        } else {
            Text(m.name, color = TvSpec.Dim, fontSize = fs(15f), maxLines = 1)
        }
        // 心形：仅可加心时显示——♡ 透明白边 / ♥ 实心
        if (m.canLike) {
            var hf by remember { mutableStateOf(false) }
            Text(
                text = if (liked) "♥" else "♡",
                color = when {
                    liked -> TvSpec.Accent
                    hf -> TvSpec.Text
                    else -> Color.White.copy(alpha = 0.85f)
                },
                fontSize = fs(20f),
                modifier = Modifier
                    .border(1.dp, if (hf || liked) TvSpec.Accent else Color.White.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 6.dp)
                    .onFocusChanged { hf = it.isFocused }
                    .clickableTV {
                        onToggleCrewLike(m.name, role) { msg ->
                            if (!msg.isNullOrBlank()) Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
            )
        }
    }
}

/** FB-030：简介按需折叠——仅当文字真被截断（超过 3 行）才显示"展开"，短简介不出现多余按钮。 */
@Composable
private fun OverviewBlock(text: String, expanded: Boolean, onToggle: () -> Unit) {
    var truncated by remember(text) { mutableStateOf(false) }
    Column {
        Text(
            text = text,
            color = TvSpec.Text,
            fontSize = fs(16f),
            lineHeight = 24.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { res -> truncated = res.hasVisualOverflow },
        )
        // 只有被截断或已展开时才显示按钮，短简介页面保持干净（FB-030 方案一）
        if (truncated || expanded) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (expanded) "收起 ▲" else "展开简介 ▼",
                color = TvSpec.Accent,
                fontSize = fs(15f),
                modifier = Modifier
                    .clickableTvRequester { onToggle() }
                    .padding(vertical = 4.dp),
            )
        }
    }
}

/**
 * FB-036：点某一集 → 带季集参数关键词搜索，不内嵌播放（延续"不替用户选择"）。
 * 关键词：界面语言片名 + SxxExx + 中文"第x季第x集"（大陆）/"SxxExx"（海外），
 * 后端单集无播放数据/ID，只能靠带词搜片（Stremio/TVBox/B站/YouTube 由用户选）。
 */
private fun openEpisodeSearch(
    context: android.content.Context,
    titleCn: String,
    titleOrig: String,
    season: Int,
    episode: Int,
    isMainland: Boolean,
    installedTargets: List<InstalledAppAction>,
) {
    val epTag = "S%02dE%02d".format(season, episode)
    // 大陆中文关键词更利于本机聚合应用/B站召回；海外用英文片名+标准季集标签
    val kw = if (isMainland) {
        "$titleCn 第${season}季第${episode}集 $epTag"
    } else {
        "$titleOrig $epTag"
    }
    // 复用通用播放器/本机搜片目标（PLAYER 类，含 Stremio/TVBox）——带词调起其搜索
    val target = installedTargets.firstOrNull { it.category == TargetCategory.PLAYER }
        ?: installedTargets.firstOrNull { it.id == "bilibili" || it.id == "youtube" }
    if (target != null) {
        val result = AppLaunchRouter.launchTarget(context, target, titleQuery = kw)
        val msg = when (result) {
            is LaunchResult.DirectOpened -> "正在打开${target.appLabel}搜《$kw》…"
            is LaunchResult.OpenedWithClipboard -> "已复制关键词，打开应用后粘贴即可搜"
            is LaunchResult.Failed -> "没能打开该应用，改用浏览器搜索"
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        if (result !is LaunchResult.Failed) return
    }
    // 降级：浏览器搜索页（B站／YouTube）
    val enc = java.net.URLEncoder.encode(kw, "UTF-8")
    val url = if (isMainland) {
        "https://search.bilibili.com/video?keyword=$enc&order=totalrank"
    } else {
        "https://www.youtube.com/results?search_query=$enc"
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        Toast.makeText(context, "本机没有浏览器，无法打开搜索页", Toast.LENGTH_SHORT).show()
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
            Text("用哪个应用看这部片？", color = TvSpec.AccentLight, fontSize = fs(26f), fontWeight = FontWeight.Bold)
            Text("《${titleQuery}》· 选一个已装应用，按用途分三类", color = TvSpec.Dim, fontSize = fs(16f))

            if (legalTargets.isNotEmpty()) {
                Text("正版平台 · 在线搜片", color = TvSpec.Text, fontSize = fs(18f), fontWeight = FontWeight.Bold)
                PickerCardGrid(legalTargets, titleQuery, stremioQuery, imdbId, ctx, onLaunched)
            }
            // 本地 / NAS 片库：NAS 用户核心入口。明确告知用途，避免误以为能在线搜片。
            if (localTargets.isNotEmpty()) {
                Text("本地 · NAS 片库", color = TvSpec.Text, fontSize = fs(18f), fontWeight = FontWeight.Bold)
                Text("打开后到你自己的本地目录 / 局域网片库里找片（片名已复制，可粘贴搜索）",
                    color = TvSpec.Dim, fontSize = fs(13f))
                PickerCardGrid(localTargets, titleQuery, stremioQuery, imdbId, ctx, onLaunched)
            }
            if (playerTargets.isNotEmpty()) {
                Text("本机应用 · 搜片", color = TvSpec.Text, fontSize = fs(18f), fontWeight = FontWeight.Bold)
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
            .graphicsLayer { val s = if (focused) 1.08f else 1f; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) TvSpec.Panel else TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.Accent else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            )
            .padding(12.dp)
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
                    color = TvSpec.OnAccent,
                    fontSize = fs(20f),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            target.appLabel,
            color = TvSpec.Text,
            fontSize = fs(16f),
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
        Text(sub, color = if (sub.endsWith("100")) TvSpec.Accent else TvSpec.Dim, fontSize = fs(12f))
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
            .clickableTV(onPlay),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(120.dp)
                .height(70.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(TvSpec.FocusBg),
        ) {
            if (!video.thumb.isNullOrBlank()) {
                AsyncImage(video.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Column(Modifier.weight(1f)) {
            Text(video.title, color = TvSpec.Text, fontSize = fs(16f), maxLines = 2)
            val source = if (video.isBilibili) "哔哩哔哩" else "YouTube"
            val sub = listOfNotNull(video.type ?: video.category, source).joinToString(" · ")
            Text(sub, color = TvSpec.Dim, fontSize = fs(13f))
        }
        Text("▶ 播放", color = TvSpec.Accent, fontSize = fs(15f), fontWeight = FontWeight.Bold)
    }
}

/** 铁律二：点击同一次完成焦点锚定 + 业务响应，Hover 不抢焦 */
@Composable
private fun Modifier.clickableTV(onClick: () -> Unit): Modifier =
    this.clickableTvRequester(enabled = true, onClick = onClick)
