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
import androidx.compose.foundation.layout.widthIn
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.EmbedResponse
import com.truegrid.pinwei.tvnative.data.MarkedWork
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
    // R27：双胶囊评价区（喜欢吗？/ 看过吗？）——两维度独立，读 marksFull 回显、写 POST /v1/user/marks/full
    mark: MarkedWork? = null,
    isLoggedIn: Boolean = false,
    onSubmitMark: (rating: String?, clearRating: Boolean, watched: Boolean?, onDone: (String?) -> Unit) -> Unit =
        { _, _, _, cb -> cb(null) },
) {
    val context = LocalContext.current
    val uiLang = LocalUiLang.current
    var embed by remember { mutableStateOf<EmbedResponse?>(null) }
    // 本机已装目标（仅展示已装；未装隐藏、绝不引导安装）——单机闭环核心
    var installedTargets by remember { mutableStateOf<List<InstalledAppAction>>(emptyList()) }
    // 「去哪看」应用选择器：默认收起为按钮，点击才弹层（对齐"片花点播放才动作"的交互）
    var showPicker by remember { mutableStateOf(false) }
    val pickerTriggerRequester = remember { FocusRequester() }
    // 规范 3.3：选择器关闭后精准还焦到触发按钮，不回页面左上角
    var pickerWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(showPicker) {
        if (showPicker) pickerWasOpen = true
        else if (pickerWasOpen) {
            pickerWasOpen = false
            anchorFocus(pickerTriggerRequester, attempts = 10, intervalMs = 40L)
        }
    }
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
                    // 信息（weight(1f) 限定宽度，长片名不撑破海报行）
                    Column(Modifier.weight(1f)) {
                        // 译名/英文兜底主标题：限 2 行，超长无空格串插入零宽空格允许折行
                        Text(
                            text = softWrapLongRuns(item.title),
                            color = TvSpec.Text,
                            fontSize = fs(32f),
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = true,
                        )
                        // 双语显示：原名仅当非空且 != 主标题时显示，相同时只显示一行
                        // 副标题取现有 fs(16f) 档（与 metaLine/推荐理由同档，不自造字号）
                        if (titleOrig != null && titleOrig != item.title) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = softWrapLongRuns(titleOrig),
                                color = TvSpec.Dim,
                                fontSize = fs(16f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = true,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        if (item.scoreTextFor(LocalUiLang.current).isNotBlank()) {
                            Text(item.scoreTextFor(LocalUiLang.current), color = TvSpec.AccentLight, fontSize = fs(20f), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(item.metaLineFor(LocalUiLang.current), color = TvSpec.Dim, fontSize = fs(16f))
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
                            TvButton(t("back"), onClick = onBack)
                            // FB-052：仅把显示文案改为「选择平台播放」，功能不变（仍弹平台选择器，非 APP 内播放）
                            if (installedTargets.isNotEmpty()) {
                                TvButton(
                                    t("play_platform"), primary = true,
                                    modifier = Modifier.focusRequester(pickerTriggerRequester),
                                    onClick = { showPicker = true },
                                )
                            }
                        }
                    }
                }
            }

            // ===== R27：双胶囊评价区（喜欢吗？/ 看过吗？）——两维度独立、互不清除 =====
            item(key = "mark_section") {
                MarkSection(
                    item = item,
                    mark = mark,
                    isLoggedIn = isLoggedIn,
                    onSubmitMark = onSubmitMark,
                )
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
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // R28：三张卡统一走通用 ACTION_VIEW 网页 URL（不 setPackage），由系统 chooser 选客户端
                    val platformName = if (isMainland) t("platform_bili") else "YouTube"
                    ClipSearchCard(
                        label = t("clip"),
                        platform = platformName,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openClipSearch(context, titleQuery, stremioQuery, "片花", isMainland, uiLang)
                        },
                    )
                    ClipSearchCard(
                        label = t("review"),
                        platform = platformName,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            openClipSearch(context, titleQuery, stremioQuery, "影评", isMainland, uiLang)
                        },
                    )
                    // R74 双入口：网页优先带 duration=2（B站 10–30 分钟）+ order=totalrank；
                    // R28：与片花/影评一样弹系统 chooser，不强制单一客户端。
                    ClipSearchCard(
                        label = t("long_review"),
                        platform = if (isMainland) t("platform_bili_web") else t("platform_yt_web"),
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
                        is LaunchResult.DirectOpened -> I18n.t(uiLang, "toast_picker_opening").replace("%s", titleQuery)
                        is LaunchResult.OpenedWithClipboard -> I18n.t(uiLang, "toast_picker_clipboard").replace("%s", titleQuery)
                        is LaunchResult.Failed -> I18n.t(uiLang, "toast_picker_failed")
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
        Toast.makeText(context, I18n.t(uiLang, "toast_no_browser"), Toast.LENGTH_SHORT).show()
    }
}

/**
 * R28：片花 / 影评 = 关键词搜索入口，跳转方式与长影评完全一致——
 * **通用 ACTION_VIEW 网页 URL（不 setPackage、不指定客户端、不弹自绘选择器）**，
 * 由系统 chooser 让用户自选本机已装客户端（SmartTube / YouTube / Freshtube / TizenTube / Via…）。
 * 保留 FB-053：平台归属（大陆 B站 / 海外 YouTube URL）+ 关键词语言按界面语言构造。
 */
private fun openClipSearch(
    context: android.content.Context,
    titleCn: String,          // 中文片名
    titleOrig: String,        // 英文原名
    kind: String,             // "片花" / "影评"
    isMainland: Boolean,      // 平台归属：大陆 B站 / 海外 YouTube（与关键词语言解耦）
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
    val url = buildClipSearchUrl(title, kindWord, isMainland)
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        Toast.makeText(
            context,
            I18n.t(uiLang, "toast_open_failed_browser"),
            Toast.LENGTH_SHORT,
        ).show()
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
        Text(t("clips_search_on").replace("%s", platform), color = TvSpec.Dim, fontSize = fs(14f))
        Text(t("clips_pick_hint"), color = TvSpec.Dim, fontSize = fs(13f))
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
    val seasonLang = LocalUiLang.current

    Column {
        Text(t("seasons"), color = TvSpec.AccentLight, fontSize = fs(17f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        // 季切换 chip（横滑、遥控器可聚焦）
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(seasons, key = { "s_${it.number}" }) { s ->
                SeasonChip(
                    text = t("season_n").replace("%d", s.number.toString()),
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
                            seasonLang,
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
        Text(t("detail_crew_unknown"), color = TvSpec.Dim, fontSize = fs(14f))
        return
    }
    if (directors.isNotEmpty()) {
        Text(t("director"), color = TvSpec.AccentLight, fontSize = fs(17f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(directors, key = { "d_${it.name}" }) { m ->
                CrewCard(m, "director", likedCrew, onToggleCrewLike, onOpenPerson, context)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    if (cast.isNotEmpty()) {
        Text(t("actor"), color = TvSpec.AccentLight, fontSize = fs(17f), fontWeight = FontWeight.Bold)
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
    val crewLang = LocalUiLang.current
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
                            if (!msg.isNullOrBlank()) Toast.makeText(context, I18n.localizeMessage(crewLang, msg), Toast.LENGTH_SHORT).show()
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
                text = if (expanded) t("collapse_overview") else t("expand_overview"),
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
    uiLang: UiLang,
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
            is LaunchResult.DirectOpened -> I18n.t(uiLang, "toast_episode_opening").replace("%s", target.appLabel).replace("%s", kw)
            is LaunchResult.OpenedWithClipboard -> I18n.t(uiLang, "toast_episode_clipboard")
            is LaunchResult.Failed -> I18n.t(uiLang, "toast_episode_fallback")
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
        Toast.makeText(context, I18n.t(uiLang, "toast_no_browser"), Toast.LENGTH_SHORT).show()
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
    val anchorStore = LocalTvFocusAnchor.current
    val firstButtonRequester = remember { FocusRequester() }
    // 规范 3.3：锁入弹窗默认焦点 + 屏蔽底层，退出时释放 Focus Trap
    LaunchedEffect(Unit) {
        anchorStore.openDialog()
        anchorFocus(firstButtonRequester, attempts = 10, intervalMs = 40L)
    }
    DisposableEffect(Unit) { onDispose { anchorStore.closeDialog() } }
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
            Text(t("picker_title"), color = TvSpec.AccentLight, fontSize = fs(26f), fontWeight = FontWeight.Bold)
            Text(t("picker_sub").replace("%s", titleQuery), color = TvSpec.Dim, fontSize = fs(16f))

            if (legalTargets.isNotEmpty()) {
                Text(t("picker_legal"), color = TvSpec.Text, fontSize = fs(18f), fontWeight = FontWeight.Bold)
                PickerCardGrid(legalTargets, titleQuery, stremioQuery, imdbId, ctx, onLaunched)
            }
            // 本地 / NAS 片库：NAS 用户核心入口。明确告知用途，避免误以为能在线搜片。
            if (localTargets.isNotEmpty()) {
                Text(t("picker_local"), color = TvSpec.Text, fontSize = fs(18f), fontWeight = FontWeight.Bold)
                Text(t("picker_local_hint"),
                    color = TvSpec.Dim, fontSize = fs(13f))
                PickerCardGrid(localTargets, titleQuery, stremioQuery, imdbId, ctx, onLaunched)
            }
            if (playerTargets.isNotEmpty()) {
                Text(t("picker_player"), color = TvSpec.Text, fontSize = fs(18f), fontWeight = FontWeight.Bold)
                PickerCardGrid(playerTargets, titleQuery, stremioQuery, imdbId, ctx, onLaunched)
            }

            TvButton(t("picker_close"), focusRequester = firstButtonRequester, onClick = onDismiss)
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
            target.category == TargetCategory.LOCAL -> t("picker_sub_local_nas")
            target.supportsImdb && !imdbId.isNullOrBlank() -> t("picker_sub_direct_detail")
            target.hasKeywordDeeplink || target.searchIntent != null ||
                target.strategy == com.truegrid.pinwei.tvnative.platform.LaunchStrategy.MEDIA_PLAY_SEARCH -> t("picker_sub_direct_search")
            else -> t("picker_sub_open_app")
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
            val source = if (video.isBilibili) t("platform_bili") else "YouTube"
            val sub = listOfNotNull(video.type ?: video.category, source).joinToString(" · ")
            Text(sub, color = TvSpec.Dim, fontSize = fs(13f))
        }
        Text(t("play"), color = TvSpec.Accent, fontSize = fs(15f), fontWeight = FontWeight.Bold)
    }
}

/** 铁律二：点击同一次完成焦点锚定 + 业务响应，Hover 不抢焦 */
@Composable
private fun Modifier.clickableTV(onClick: () -> Unit): Modifier =
    this.clickableTvRequester(enabled = true, onClick = onClick)

/**
 * R27：双胶囊评价区——「喜欢吗？」「看过吗？」。
 * - 喜欢吗？：喜欢 / 不喜欢 / 一般般（三选一互斥，可再选一次取消 → 后端 rating 空串清除评价）；
 * - 看过吗？：看过了 / 没看过（独立布尔，与评价互不干扰）；
 * - 两维度分别提交 `POST /v1/user/marks/full`（rating 与 watched 只传各自变更项），读 marksFull 回显；
 * - 弹层为系统 Dialog：焦点锁入选项、移动即确认并自动收起、精准还焦触发胶囊、Back 先收起不退出；
 * - 不设「想看」措辞（内部 want_watch 仅表示「喜欢」）。
 */
@Composable
private fun MarkSection(
    item: WorkItem,
    mark: MarkedWork?,
    isLoggedIn: Boolean,
    onSubmitMark: (rating: String?, clearRating: Boolean, watched: Boolean?, onDone: (String?) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val markLang = LocalUiLang.current
    // 内部存储（want_watch/not_watch/neutral）→ 界面语义（喜欢/不喜欢/一般般）
    val rating: String? = when (mark?.state) {
        "want_watch" -> "like"
        "not_watch" -> "dislike"
        "neutral" -> "so-so"
        else -> null
    }
    val watched: Boolean? = mark?.watched
    val ratingLabel = when (rating) {
        "like" -> t("like")
        "dislike" -> t("dislike")
        "so-so" -> t("normal")
        else -> t("not_set")
    }
    val watchedLabel = when (watched) {
        true -> t("watched_yes")
        false -> t("watched_no")
        else -> t("not_set")
    }
    val loginHint = t("mark_login_hint")
    var openKind by remember(item.itemKey) { mutableStateOf<String?>(null) }
    var pendingRestore by remember(item.itemKey) { mutableStateOf<String?>(null) }
    val likeReq = remember(item.itemKey) { FocusRequester() }
    val watchedReq = remember(item.itemKey) { FocusRequester() }
    val optReqs = remember(openKind) { List(3) { FocusRequester() } }

    val anchorStore = LocalTvFocusAnchor.current
    LaunchedEffect(openKind) {
        if (openKind != null) anchorStore.openDialog() else anchorStore.closeDialog()
    }

    fun closeDialog(kind: String) {
        openKind = null
        pendingRestore = kind
    }

    // 关闭后精准还焦触发胶囊
    LaunchedEffect(openKind, pendingRestore) {
        if (openKind == null && pendingRestore != null) {
            val kind = pendingRestore
            pendingRestore = null
            val target = if (kind == "rating") likeReq else watchedReq
            repeat(4) {
                kotlinx.coroutines.delay(60)
                runCatching { target.requestFocus() }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mark_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            MarkCapsule(
                text = "${t("like_q")} $ratingLabel",
                selected = rating != null,
                requester = likeReq,
                testTag = "mark_like_q",
                onClick = {
                    if (!isLoggedIn) {
                        Toast.makeText(context, loginHint, Toast.LENGTH_SHORT).show()
                    } else openKind = "rating"
                },
            )
            MarkCapsule(
                text = "${t("watched_q")} $watchedLabel",
                selected = watched != null,
                requester = watchedReq,
                testTag = "mark_watched_q",
                onClick = {
                    if (!isLoggedIn) {
                        Toast.makeText(context, loginHint, Toast.LENGTH_SHORT).show()
                    } else openKind = "watched"
                },
            )
        }
    }

    if (openKind != null) {
        val kind = openKind!!
        val isRating = kind == "rating"
        // 选项：评价三选一（like / so-so / dislike）；观看两选一（true / false）
        val values: List<String> = if (isRating) listOf("like", "so-so", "dislike") else listOf("true", "false")
        val labels: List<String> = if (isRating) {
            listOf(t("like"), t("normal"), t("dislike"))
        } else listOf(t("watched_yes"), t("watched_no"))
        val currentIdx = if (isRating) {
            values.indexOf(rating).coerceAtLeast(0)
        } else values.indexOf((watched ?: true).toString()).coerceAtLeast(0)

        Dialog(
            onDismissRequest = { closeDialog(kind) },
            properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
        ) {
            var guard by remember(kind) { mutableStateOf(true) }
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvSpec.Panel)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    if (isRating) t("like_q") else t("watched_q"),
                    color = TvSpec.AccentLight,
                    fontSize = fs(24f),
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    labels.forEachIndexed { idx, label ->
                        val value = values[idx]
                        val isSel = if (isRating) value == rating else value.toBoolean() == watched
                        var focused by remember(kind, value) { mutableStateOf(false) }
                        val shape = RoundedCornerShape(999.dp)
                        Box(
                            Modifier
                                .widthIn(min = 120.dp)
                                .clip(shape)
                                .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
                                .border(
                                    width = if (focused) 2.dp else 1.dp,
                                    color = if (focused) TvSpec.FocusOutline else if (isSel) TvSpec.Accent else TvSpec.Border,
                                    shape = shape,
                                )
                                .graphicsLayer { val s = if (focused) 1.06f else 1f; scaleX = s; scaleY = s }
                                .testTag("mark_${kind}_opt_$value")
                                .focusRequester(optReqs[idx])
                                .focusProperties {
                                    // Focus Trap：仅在选项行内移动，屏蔽底层页面与跨维度
                                    left = if (idx == 0) FocusRequester.Cancel else optReqs[idx - 1].orCancel()
                                    right = if (idx == labels.lastIndex) FocusRequester.Cancel else optReqs[idx + 1].orCancel()
                                    up = FocusRequester.Cancel
                                    down = FocusRequester.Cancel
                                }
                                .onFocusChanged {
                                    val was = focused
                                    focused = it.isFocused
                                    if (it.isFocused && !was) {
                                        if (guard) guard = false
                                        else {
                                            // 移动即确认：选定后立即收起并还焦触发胶囊
                                            selectMark(
                                                isRating = isRating,
                                                value = value,
                                                rating = rating,
                                                onSubmitMark = onSubmitMark,
                                                onDone = { closeDialog(kind) },
                                                onError = { msg -> Toast.makeText(context, I18n.localizeMessage(markLang, msg), Toast.LENGTH_SHORT).show() },
                                            )
                                        }
                                    }
                                }
                                .clickableTV {
                                    selectMark(
                                        isRating = isRating,
                                        value = value,
                                        rating = rating,
                                        onSubmitMark = onSubmitMark,
                                        onDone = { closeDialog(kind) },
                                        onError = { msg -> Toast.makeText(context, I18n.localizeMessage(markLang, msg), Toast.LENGTH_SHORT).show() },
                                    )
                                }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                color = if (focused) TvSpec.FocusText else if (isSel) TvSpec.AccentLight else TvSpec.Text,
                                fontSize = fs(20f),
                                fontWeight = if (focused || isSel) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            // 初始焦点落在当前已选项（首落点不误触发变更）
            LaunchedEffect(kind) {
                repeat(6) {
                    runCatching { optReqs[currentIdx.coerceIn(0, labels.lastIndex)].requestFocus() }
                    kotlinx.coroutines.delay(40)
                }
            }
        }
    }
}

/** 评价/观看选择提交：评价同项再选=取消；观看两选一直接提交布尔 */
private fun selectMark(
    isRating: Boolean,
    value: String,
    rating: String?,
    onSubmitMark: (rating: String?, clearRating: Boolean, watched: Boolean?, onDone: (String?) -> Unit) -> Unit,
    onDone: () -> Unit,
    onError: (String) -> Unit,
) {
    if (isRating) {
        val cancel = value == rating
        onSubmitMark(if (cancel) null else value, cancel, null) { msg ->
            if (msg.isNullOrBlank()) onDone() else onError(msg)
        }
    } else {
        onSubmitMark(null, false, value.toBoolean()) { msg ->
            if (msg.isNullOrBlank()) onDone() else onError(msg)
        }
    }
}

/** R27：评价区胶囊（焦点移入仅高亮，OK 弹选项；唯一 2dp 焦点环） */
@Composable
private fun MarkCapsule(
    text: String,
    selected: Boolean,
    requester: FocusRequester,
    testTag: String,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else if (selected) TvSpec.Accent else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.05f else 1f; scaleX = s; scaleY = s }
            .testTag(testTag)
            .focusRequester(requester)
            .onFocusChanged { focused = it.isFocused }
            .semantics { this.selected = selected }
            .clickableTV(onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = if (focused) TvSpec.FocusText else if (selected) TvSpec.AccentLight else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
        )
        Spacer(Modifier.width(6.dp))
        Text("▾", color = if (focused) TvSpec.FocusText else TvSpec.Accent, fontSize = fs(16f))
    }
}

/**
 * 长片名折行保护（B4 翻译口径对应）：Compose Text 默认 softWrap 不会在超长无空格串内部断行，
 * 连续拉丁/数字/韩文串会撑破信息区。对连续不可自然断行的字符每 maxRun 个插入零宽空格 U+200B，
 * 提供额外折行点；空白与中日文汉字/假名/全角标点本身可自然断行，计数清零。
 * 仅用于显示，不改变数据层的 title / titleOrig 与搜索词。
 */
internal fun isTitleNaturallyBreakable(cp: Int): Boolean =
    Character.isWhitespace(cp) ||
        cp in 0x4E00..0x9FFF || // CJK 统一汉字
        cp in 0x3400..0x4DBF || // CJK 扩展 A
        cp in 0x3000..0x303F || // CJK 标点/空格
        cp in 0x3040..0x30FF || // 日文平假名/片假名
        cp in 0xFF00..0xFFEF    // 全角字符

internal fun softWrapLongRuns(text: String, maxRun: Int = 24): String {
    val sb = StringBuilder(text.length + 8)
    var run = 0
    var changed = false
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val chars = Character.charCount(cp)
        sb.append(text, i, i + chars)
        if (isTitleNaturallyBreakable(cp)) {
            run = 0
        } else {
            run++
            if (run >= maxRun) {
                sb.append('\u200B')
                run = 0
                changed = true
            }
        }
        i += chars
    }
    return if (changed) sb.toString() else text
}
