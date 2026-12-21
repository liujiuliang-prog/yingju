package com.truegrid.pinwei.tvnative.ui

import android.widget.Toast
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.EmbedResponse
import com.truegrid.pinwei.tvnative.data.VideoItem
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
) {
    val context = LocalContext.current
    var embed by remember { mutableStateOf<EmbedResponse?>(null) }
    // 本机已装目标（仅展示已装；未装隐藏、绝不引导安装）——单机闭环核心
    var installedTargets by remember { mutableStateOf<List<InstalledAppAction>>(emptyList()) }

    LaunchedEffect(item.id) {
        embed = ApiClient.embed(item.id)
    }
    LaunchedEffect(routingRules) {
        installedTargets = AppLaunchRouter.getInstalledTargets(context, routingRules.targets)
    }
    // 片名：优先英文原名（附件"优先传英文/目标语言片名"），当前数据结构取 title
    val titleQuery = item.title
    // IMDb ID：数据结构暂无独立字段，预留（有则 Stremio 直达，无则 query 搜索兜底）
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
                    // 海报
                    Box(
                        Modifier
                            .width(200.dp)
                            .height(290.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF26303F)),
                    ) {
                        if (!item.poster.isNullOrBlank()) {
                            AsyncImage(
                                model = item.poster,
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
                        item.genres?.let {
                            Text(it.joinToString(" / "), color = TvSpec.Dim, fontSize = 15.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        item.reason?.let {
                            Text(it, color = TvSpec.Accent, fontSize = 16.sp)
                        }
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = onBack,
                            colors = ButtonDefaults.buttonColors(containerColor = TvSpec.Panel),
                            modifier = Modifier.focusable(true),
                        ) { Text("返回", color = TvSpec.Text) }
                    }
                }
            }

            // ===== 去哪看：双分区（仅展示本机已装，未装整块隐藏）=====
            val legalTargets = installedTargets.filter { it.category == TargetCategory.LEGAL }
            val playerTargets = installedTargets.filter { it.category == TargetCategory.PLAYER }
            if (legalTargets.isNotEmpty()) {
                item {
                    LaunchSection(
                        title = "立即观看（本机可用平台）",
                        targets = legalTargets,
                        titleQuery = titleQuery,
                        imdbId = imdbId,
                        onLaunched = { result ->
                            val msg = when (result) {
                                is LaunchResult.DirectOpened -> "正在打开···"
                                is LaunchResult.OpenedWithClipboard -> "已复制片名，打开应用后粘贴即可搜"
                                is LaunchResult.Failed -> "没能打开该应用"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
            if (playerTargets.isNotEmpty()) {
                item {
                    LaunchSection(
                        title = "在本机已装应用里搜这部片",
                        targets = playerTargets,
                        titleQuery = titleQuery,
                        imdbId = imdbId,
                        onLaunched = { result ->
                            val msg = when (result) {
                                is LaunchResult.DirectOpened -> "正在打开应用搜索《${titleQuery}》…"
                                is LaunchResult.OpenedWithClipboard -> "已复制《${titleQuery}》，打开应用后直接粘贴就能搜"
                                is LaunchResult.Failed -> "没能打开该应用"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
            // 两区均无已装应用：仅一行温和提示，不留空框、不推下载
            if (installedTargets.isEmpty()) {
                item {
                    Text("本机暂未检测到可用的视频应用", color = TvSpec.Dim, fontSize = 16.sp)
                }
            }

            // 视频区
            item {
                val sourceHint = if (isMainland) "片花 · 影评（B站源优先）" else "片花 · 影评"
                Text(sourceHint, color = TvSpec.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            if (videos.isEmpty()) {
                item {
                    Text("暂无片花", color = TvSpec.Dim, fontSize = 16.sp)
                }
            } else {
                items(videos, key = { it.videoid }) { video ->
                    VideoRow(video = video, onPlay = { onPlay(video) })
                }
            }
        }
    }
}

/**
 * 去哪看分区（附件 v2.0 双分区）：分区内平台卡横向排列，遥控器左右选、OK 调起。
 * 仅渲染传入的本机已装目标；焦点放大 + 金边 + 抬升（沿用 A5 卡片状态机）。
 */
@Composable
private fun LaunchSection(
    title: String,
    targets: List<InstalledAppAction>,
    titleQuery: String,
    imdbId: String?,
    onLaunched: (LaunchResult) -> Unit,
) {
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = TvSpec.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            targets.forEach { target ->
                PlatformCard(
                    target = target,
                    onClick = {
                        val result = AppLaunchRouter.launchTarget(
                            context = ctx,
                            target = target,
                            titleQuery = titleQuery,
                            imdbId = imdbId,
                        )
                        onLaunched(result)
                    },
                )
            }
        }
    }
}

@Composable
private fun PlatformCard(target: InstalledAppAction, onClick: () -> Unit) {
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
        // 平台首字作为图标占位（不复制任何品牌 Logo/素材，附件合规要求）
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(TvSpec.Accent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                target.displayName.take(1),
                color = TvSpec.Bg,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            target.displayName,
            color = TvSpec.Text,
            fontSize = 16.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
        // 副标：直达能力大白话
        val sub = when {
            target.supportsImdb -> "直达选源"
            target.strategy == com.truegrid.pinwei.tvnative.platform.LaunchStrategy.MEDIA_PLAY_SEARCH ||
                target.strategy == com.truegrid.pinwei.tvnative.platform.LaunchStrategy.CLIPBOARD_AND_LAUNCH -> "搜片名"
            else -> "打开应用"
        }
        Text(sub, color = TvSpec.Dim, fontSize = 12.sp)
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
