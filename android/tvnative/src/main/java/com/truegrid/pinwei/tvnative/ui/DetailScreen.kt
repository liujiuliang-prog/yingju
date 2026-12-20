package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.EmbedResponse
import com.truegrid.pinwei.tvnative.data.VideoItem
import com.truegrid.pinwei.tvnative.data.WorkItem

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
    onBack: () -> Unit,
    onPlay: (VideoItem) -> Unit,
) {
    var embed by remember { mutableStateOf<EmbedResponse?>(null) }

    LaunchedEffect(item.id) {
        embed = ApiClient.embed(item.id)
    }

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
