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
    /** R89：影人喜欢请求进行中（乐观反馈 + 幂等防连按） */
    busyCrew: Set<String> = emptySet(),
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
    val loginHint = t("mark_login_hint")
    fun showMarkError(msg: String?) {
        if (!msg.isNullOrBlank()) {
            Toast.makeText(context, I18n.localizeMessage(uiLang, msg), Toast.LENGTH_SHORT).show()
        }
    }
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
    var detailLoading by remember { mutableStateOf(true) }
    var overviewExpanded by remember { mutableStateOf(false) }
    // 2.54-3/6：影评入口弹层（B站 / YouTube 客户端自选），锁焦并记忆还焦
    var showReviewPicker by remember { mutableStateOf(false) }
    val reviewTriggerRequester = remember { FocusRequester() }
    var reviewPickerWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(showReviewPicker) {
        if (showReviewPicker) reviewPickerWasOpen = true
        else if (reviewPickerWasOpen) {
            reviewPickerWasOpen = false
            anchorFocus(reviewTriggerRequester, attempts = 10, intervalMs = 40L)
        }
    }

    // 2.57：数字 id 直接取详情；extId 字符串 id 用 title_orig 调 /v1/search 反查数字 ID 后再取详情
    // 2.58：负数 id 是剧集/综艺/动漫的合法 TMDB 命名空间（后端 /v1/movies/{id} 与 videos/embed 均按 abs 处理），
    // 此前用 id > 0 把负 id 当成无效 id 去搜索反查，导致趋势/筛选/推荐里的剧集、综艺、动漫详情缺简介与演职员。
    LaunchedEffect(item.itemKey) {
        overviewExpanded = false
        detailLoading = true
        detail = null
        embed = null
        val mid = if (item.id != 0L) item.id
        else ApiClient.reverseLookupId(item.extId, item.title, item.titleOrig)
        embed = if (mid != 0L) ApiClient.embed(mid) else null
        detail = if (mid != 0L) ApiClient.detailParsed(mid) else null
        detailLoading = false
    }
    // 2.54-3 返工：APP 不预设任何平台，列出本机已装全部可用应用由用户自选（与「去哪看」同源）
    val reviewClients = installedTargets
    fun openReviewEntry() {
        if (reviewClients.isNotEmpty()) {
            showReviewPicker = true
        } else {
            // 无客户端才回落浏览器，并给出明确中文提示
            openReviewInBrowser(context, item.title, item.titleOrig ?: item.title, isMainland, uiLang)
            Toast.makeText(context, I18n.t(uiLang, "toast_no_review_client"), Toast.LENGTH_SHORT).show()
        }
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
                            Text(item.scoreTextFor(LocalUiLang.current), color = TvSpec.Text, fontSize = fs(20f), fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        // 2.54-16：简介头部唯一元信息行「国别 · 年代 · 题材」，缺项跳过、不显示空点；
                        // 三要素来自卡片 brief 即可显示，详情加载后若有更精确的本地化值平滑替换。
                        val metaLang = LocalUiLang.current
                        val country = detail?.originLabel?.takeIf { it.isNotBlank() }
                            ?: item.countryCodes?.firstOrNull()?.takeIf { it.isNotBlank() }
                                ?.let { com.truegrid.pinwei.tvnative.data.FilterSpec.ipCountryLabel(metaLang, it) }
                            ?: item.region?.takeIf { it.isNotBlank() }?.let { raw ->
                                if (raw.length <= 2 && raw.all { c -> c.isLetter() })
                                    com.truegrid.pinwei.tvnative.data.FilterSpec.ipCountryLabel(metaLang, raw)
                                else raw
                            }
                        val genreLine = (detail?.genres?.takeIf { it.isNotEmpty() } ?: item.genres.orEmpty())
                            .take(3)
                            .joinToString(" / ")
                        val headlineMeta = buildList {
                            country?.let { add(it) }
                            item.year?.let { add(it.toString()) }
                            genreLine.takeIf { it.isNotBlank() }?.let { add(it) }
                        }.joinToString(" · ")
                        if (headlineMeta.isNotBlank()) {
                            Text(headlineMeta, color = TvSpec.Dim, fontSize = fs(16f))
                        }
                        Spacer(Modifier.height(12.dp))
                        // 2.52-5：评价区上移到首屏头部内，保证遥控器/鼠标都能直接到达「喜欢吗 / 看过吗」；
                        // 不再放到懒加载列表下方（详情内容展开后会被推到屏外，D-pad 无法寻址）
                        MarkSection(
                            state = mark?.state,
                            watched = mark?.watched,
                            isLoggedIn = isLoggedIn,
                            onRating = { r -> onSubmitMark(r, false, null) { showMarkError(it) } },
                            onWatched = { w -> onSubmitMark(null, false, w) { showMarkError(it) } },
                            onClearRating = { onSubmitMark(null, true, null) { showMarkError(it) } },
                            onLoginRequired = { Toast.makeText(context, loginHint, Toast.LENGTH_SHORT).show() },
                            sectionKey = item.itemKey,
                            initialFocus = true,
                        )
                        Spacer(Modifier.height(12.dp))
                        // 004：软标签（FB-031：全部显示、/ 分隔、纯文本无边框）
                        val chips = detail?.tags?.takeIf { it.isNotEmpty() } ?: item.genres.orEmpty()
                        SoftTags(chips, TvSpec.Dim)
                        Spacer(Modifier.height(10.dp))
                        // FB-028/031 + 2.54-8：演职员分三栏（导演/编剧/演员），头像+名字+心形三态
                        val crewDirectors = detail?.directors.orEmpty()
                        val crewWriters = detail?.writers.orEmpty()
                        val crewCast = detail?.cast.orEmpty()
                        if (crewDirectors.isNotEmpty() || crewWriters.isNotEmpty() || crewCast.isNotEmpty()) {
                            CreditRows(
                                directors = crewDirectors,
                                writers = crewWriters,
                                cast = crewCast,
                                likedCrew = likedCrew,
                                busyCrew = busyCrew,
                                onToggleCrewLike = onToggleCrewLike,
                                onOpenPerson = onOpenPerson,
                                context = context,
                            )
                            Spacer(Modifier.height(10.dp))
                        } else if (!detailLoading) {
                            // 2.54-9：详情缺失/未入库时不得静默空白，给出明确占位
                            Text(t("detail_crew_missing"), color = TvSpec.Dim, fontSize = fs(14f))
                            Spacer(Modifier.height(10.dp))
                        }
                        item.reason?.let {
                            Text(it, color = TvSpec.Text, fontSize = fs(16f))
                            Spacer(Modifier.height(10.dp))
                        }
                        // 004：简介（FB-030：按需折叠）；2.54-9：detail 为空时优先 brief.overview，仍空则明确占位
                        val overviewText = detail?.overview?.takeIf { it.isNotBlank() }
                            ?: item.overview?.takeIf { it.isNotBlank() }
                        if (overviewText != null) {
                            OverviewBlock(
                                text = overviewText,
                                expanded = overviewExpanded,
                                onToggle = { overviewExpanded = !overviewExpanded },
                            )
                            Spacer(Modifier.height(12.dp))
                        } else if (!detailLoading) {
                            Text(t("detail_overview_missing"), color = TvSpec.Dim, fontSize = fs(14f))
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
                        Spacer(Modifier.height(12.dp))
                        // 2.62-2：影评入口移入首屏信息列，从评价胶囊 / 演职员 / 简介 / 剧集选集逐段 ↓ 可连续到达；
                        // 片花按 2.54-3 口径仍取消，只保留单一「影评」入口，不用不可见锚点。
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(t("review"), color = TvSpec.Text, fontSize = fs(20f), fontWeight = FontWeight.Bold)
                            ReviewEntryCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(reviewTriggerRequester),
                                onClick = { openReviewEntry() },
                            )
                        }
                    }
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

        // 2.54-3 返工：影评应用自选弹层（列出本机已装全部应用，不预设平台）
        if (showReviewPicker && reviewClients.isNotEmpty()) {
            ReviewPickerDialog(
                targets = reviewClients,
                titleQuery = titleQuery,
                onDismiss = { showReviewPicker = false },
                onPick = { target ->
                    showReviewPicker = false
                    val kw = reviewKeyword(item.title, item.titleOrig ?: item.title, isMainland, uiLang)
                    val result = AppLaunchRouter.launchTarget(
                        context = context,
                        target = target,
                        titleQuery = kw,
                    )
                    val msg = when (result) {
                        is LaunchResult.DirectOpened -> I18n.t(uiLang, "toast_picker_opening").replace("%s", kw)
                        is LaunchResult.OpenedWithClipboard -> I18n.t(uiLang, "toast_picker_clipboard").replace("%s", kw)
                        is LaunchResult.Failed -> I18n.t(uiLang, "toast_picker_failed")
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

/**
 * 029-A + 2.54-3 返工：影评 = 按片名搜索入口（单一入口，APP 不预设平台）。
 * - 语言：中文界面用中文片名，其余界面用英文原名；
 * - 关键词：界面语言对应「影评」词；
 * - 唤起：弹层列出本机已装全部应用由用户自选（AppLaunchRouter 显式 setPackage 带词深链），
 *   无已装应用才回落浏览器搜索页并给出中性提示。
 */
private fun reviewKindWord(uiLang: UiLang): String = when (uiLang) {
    UiLang.ZH -> "影评"
    UiLang.HANT -> "影評"
    UiLang.EN -> "review"
    UiLang.JA -> "レビュー"
    UiLang.KO -> "리뷰"
}

private fun reviewDisplayTitle(titleCn: String, titleOrig: String, uiLang: UiLang): String {
    val isCn = uiLang == UiLang.ZH || uiLang == UiLang.HANT
    return if (isCn) titleCn else titleOrig
}

private fun reviewKeyword(titleCn: String, titleOrig: String, isMainland: Boolean, uiLang: UiLang): String {
    val title = reviewDisplayTitle(titleCn, titleOrig, uiLang)
    return "$title ${reviewKindWord(uiLang)}"
}

private fun buildClipSearchUrl(title: String, kind: String, isMainland: Boolean): String {
    val kw = if (!isMainland && kind == "review") "$title review -shorts" else "$title $kind"
    val enc = java.net.URLEncoder.encode(kw, "UTF-8")
    return if (isMainland) {
        "https://search.bilibili.com/video?keyword=$enc&order=totalrank&duration=2"
    } else {
        "https://www.youtube.com/results?search_query=$enc"
    }
}

/** 无已装客户端时的浏览器兜底（仍带片名 + 影评关键词） */
private fun openReviewInBrowser(
    context: android.content.Context,
    titleCn: String,
    titleOrig: String,
    isMainland: Boolean,
    uiLang: UiLang,
) {
    val title = reviewDisplayTitle(titleCn, titleOrig, uiLang)
    val url = buildClipSearchUrl(title, reviewKindWord(uiLang), isMainland)
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {
        Toast.makeText(context, I18n.t(uiLang, "toast_open_failed_browser"), Toast.LENGTH_SHORT).show()
    }
}

/** 2.54-3/6：合并后的影评入口卡（卡片同底色 Card + 唯一白环焦点；点击弹客户端自选） */
@Composable
private fun ReviewEntryCard(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .onFocusChanged { focused = it.isFocused }
            .clickableTV(onClick)
            .testTag("detail_review_entry")
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(t("search_by_title"), color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(20f), fontWeight = FontWeight.Bold)
        Text(t("clips_pick_hint"), color = TvSpec.Dim, fontSize = fs(14f))
    }
}

/**
 * 2.54-3/6：影评客户端自选弹层。
 * 弹层锁焦（anchorStore.openDialog + Focus Trap）、默认落首个可选项、关闭后由调用方还焦到触发卡。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewPickerDialog(
    targets: List<InstalledAppAction>,
    titleQuery: String,
    onDismiss: () -> Unit,
    onPick: (InstalledAppAction) -> Unit,
) {
    val anchorStore = LocalTvFocusAnchor.current
    val firstRequester = remember { FocusRequester() }
    val firstFocused = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        anchorStore.openDialog()
        anchorFocus(firstRequester, isFocused = { firstFocused.value }, attempts = 12, intervalMs = 40L)
    }
    DisposableEffect(Unit) { onDispose { anchorStore.closeDialog() } }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 560.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(TvSpec.Panel)
                .padding(24.dp)
                .testTag("review_picker_dialog"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(t("review_picker_title"), color = TvSpec.Text, fontSize = fs(26f), fontWeight = FontWeight.Bold)
            Text(
                t("review_picker_sub").replace("%s", titleQuery),
                color = TvSpec.Dim,
                fontSize = fs(16f),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                targets.forEachIndexed { idx, target ->
                    var focused by remember { mutableStateOf(false) }
                    Column(
                        modifier = Modifier
                            .then(if (idx == 0) Modifier.focusRequester(firstRequester) else Modifier)
                            .size(width = 170.dp, height = 108.dp)
                            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
                            .clip(RoundedCornerShape(10.dp))
                            .background(TvSpec.Card)
                            .border(
                                width = if (focused) 2.dp else 1.dp,
                                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .padding(12.dp)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (idx == 0) firstFocused.value = it.isFocused
                            }
                            .testTag("review_client_${target.id}")
                            .clickableTV { onPick(target) },
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (target.appIcon != null) {
                            AsyncImage(
                                model = target.appIcon,
                                contentDescription = target.appLabel,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Box(
                                Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(TvSpec.Border),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(target.appLabel.take(1), color = TvSpec.Text, fontSize = fs(20f), fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            target.appLabel,
                            color = if (focused) TvSpec.FocusText else TvSpec.Text,
                            fontSize = fs(16f),
                            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
            TvButton(t("picker_close"), onClick = onDismiss)
        }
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
        Text(t("seasons"), color = TvSpec.Text, fontSize = fs(17f), fontWeight = FontWeight.Bold)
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
        color = if (focused) TvSpec.FocusText else TvSpec.Text,
        fontSize = fs(15f),
        fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            // 2.52-3：底色统一 TvSpec.Card；selected 仅文字色，focused 独享 2dp 白色焦点环
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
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
        color = if (focused) TvSpec.FocusText else TvSpec.Text,
        fontSize = fs(14f),
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(8.dp))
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
    writers: List<com.truegrid.pinwei.tvnative.data.CrewMember> = emptyList(),
    cast: List<com.truegrid.pinwei.tvnative.data.CrewMember>,
    likedCrew: Set<String>,
    busyCrew: Set<String> = emptySet(),
    onToggleCrewLike: (String, String, (String?) -> Unit) -> Unit,
    onOpenPerson: (String, String) -> Unit,
    context: android.content.Context,
) {
    if (directors.isEmpty() && writers.isEmpty() && cast.isEmpty()) {
        Text(t("detail_crew_unknown"), color = TvSpec.Dim, fontSize = fs(14f))
        return
    }
    if (directors.isNotEmpty()) {
        Text(t("director"), color = TvSpec.Text, fontSize = fs(17f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(directors, key = { "d_${it.name}" }) { m ->
                CrewCard(m, "director", likedCrew, busyCrew, onToggleCrewLike, onOpenPerson, context)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    // 2.54-8：编剧栏（无编剧数据时隐藏，不占位不浪费焦点）
    if (writers.isNotEmpty()) {
        Text(t("writer"), color = TvSpec.Text, fontSize = fs(17f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(writers, key = { "w_${it.name}" }) { m ->
                CrewCard(m, "writer", likedCrew, busyCrew, onToggleCrewLike, onOpenPerson, context)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    if (cast.isNotEmpty()) {
        Text(t("actor"), color = TvSpec.Text, fontSize = fs(17f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cast, key = { "a_${it.name}" }) { m ->
                CrewCard(m, "actor", likedCrew, busyCrew, onToggleCrewLike, onOpenPerson, context)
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
    busyCrew: Set<String> = emptySet(),
    onToggleCrewLike: (String, String, (String?) -> Unit) -> Unit,
    onOpenPerson: (String, String) -> Unit,
    context: android.content.Context,
) {
    val liked = likedCrew.contains("$role:${m.name}")
    val busy = busyCrew.contains("$role:${m.name}")
    val personUnavailable = t("person_unavailable")
    val crewLang = LocalUiLang.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Panel)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 头像：真图 or 首字圆形占位
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(50))
                .background(TvSpec.Border),
            contentAlignment = Alignment.Center,
        ) {
            if (!m.photo.isNullOrBlank()) {
                AsyncImage(m.photo, contentDescription = m.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(m.name.take(1), color = TvSpec.Text, fontSize = fs(18f), fontWeight = FontWeight.Bold)
            }
        }
        // 2.54-18：有 person id 的名字为超链接（下划线 + 聚焦唯一 2dp 白环，OK/鼠标两段式进影人简介）；
        // 常态无第二种描边，与全端「唯一白框焦点」一致。
        if (m.canOpen) {
            var focused by remember { mutableStateOf(false) }
            Text(
                m.name,
                color = if (focused) TvSpec.FocusText else TvSpec.Text,
                fontSize = fs(15f),
                maxLines = 1,
                textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                modifier = Modifier
                    .border(if (focused) 2.dp else 0.dp, if (focused) TvSpec.FocusOutline else Color.Transparent, RoundedCornerShape(16.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .onFocusChanged { focused = it.isFocused }
                    .clickableTV {
                        val pid = m.id
                        if (pid.isNullOrBlank()) {
                            Toast.makeText(context, personUnavailable, Toast.LENGTH_SHORT).show()
                        } else {
                            onOpenPerson(pid, m.name)
                        }
                    },
            )
        } else {
            Text(m.name, color = TvSpec.Dim, fontSize = fs(15f), maxLines = 1)
        }
        // 心形：仅可加心时显示——♡ / ♥，常态无描边，仅聚焦时唯一 2dp 白环
        if (m.canLike) {
            var hf by remember { mutableStateOf(false) }
            Text(
                text = if (busy) "…" else if (liked) "♥" else "♡",
                color = when {
                    liked -> if (hf) TvSpec.FocusText else TvSpec.Text
                    hf -> TvSpec.FocusText
                    else -> TvSpec.Dim
                },
                fontSize = fs(20f),
                modifier = Modifier
                    .border(if (hf) 2.dp else 0.dp, if (hf) TvSpec.FocusOutline else Color.Transparent, RoundedCornerShape(50))
                    .padding(horizontal = 6.dp)
                    .onFocusChanged { hf = it.isFocused }
                    .clickableTV {
                        if (busy) return@clickableTV
                        onToggleCrewLike(m.name, role) { msg ->
                            if (!msg.isNullOrBlank()) Toast.makeText(context, I18n.localizeMessage(crewLang, msg), Toast.LENGTH_SHORT).show()
                        }
                    },
            )
        }
    }
}

/** 2.62-5：简介默认展示 ≥6 行（展开可看全文），展开/收起为可见可聚焦、带 2dp 白环的按钮并纳入 D-Pad 焦点链。 */
@Composable
private fun OverviewBlock(text: String, expanded: Boolean, onToggle: () -> Unit) {
    var truncated by remember(text, expanded) { mutableStateOf(false) }
    Column {
        Text(
            text = text,
            color = TvSpec.Text,
            fontSize = fs(16f),
            lineHeight = 24.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 6,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { res -> truncated = res.hasVisualOverflow },
        )
        // 仅被截断或已展开时才显示按钮，短简介页面保持干净
        if (truncated || expanded) {
            Spacer(Modifier.height(6.dp))
            TvButton(
                text = if (expanded) t("collapse_overview") else t("expand_overview"),
                onClick = onToggle,
                modifier = Modifier.testTag("detail_overview_toggle"),
                labelSize = fs(16f),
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
            Text(t("picker_title"), color = TvSpec.Text, fontSize = fs(26f), fontWeight = FontWeight.Bold)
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
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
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
                    .background(TvSpec.Border),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    target.appLabel.take(1),
                    color = TvSpec.Text,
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
        Text(sub, color = TvSpec.Dim, fontSize = fs(12f))
    }
}

@Composable
private fun VideoRow(video: VideoItem, onPlay: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(8.dp))
            .onFocusChanged { focused = it.isFocused }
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
        Text(t("play"), color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(15f), fontWeight = FontWeight.Bold)
    }
}

/** 铁律二：点击同一次完成焦点锚定 + 业务响应，Hover 不抢焦 */
@Composable
private fun Modifier.clickableTV(onClick: () -> Unit): Modifier =
    this.clickableTvRequester(enabled = true, onClick = onClick)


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
