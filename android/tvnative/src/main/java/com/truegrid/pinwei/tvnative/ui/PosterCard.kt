package com.truegrid.pinwei.tvnative.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 海报卡片：TV 焦点态是核心
 * - 获焦：放大 1.08 + 金色发光边框 + 标题高亮
 * - 10-foot：卡 180×260dp，标题 16sp，评分 14sp
 * - 图片加载失败时显示片名文字占位（不白板）
 */
@Composable
fun PosterCard(
    item: WorkItem,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(180),
        label = "cardScale",
    )
    val shape = RoundedCornerShape(10.dp)

    Column(
        modifier = Modifier
            .width(TvSpec.CardWidth)
            .scale(scale)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(TvSpec.Panel)
            .then(
                if (focused) Modifier.border(
                    BorderStroke(3.dp, TvSpec.Accent),
                    shape,
                ) else Modifier
            )
            .clickableTV(onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 海报区（固定比例，避免老内核 aspect-ratio 坑）
        Box(
            modifier = Modifier
                .width(TvSpec.CardWidth)
                .height(TvSpec.CardHeight)
                .background(Color(0xFF26303F)),
            contentAlignment = Alignment.Center,
        ) {
            if (!item.poster.isNullOrBlank()) {
                AsyncImage(
                    model = item.poster,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onError = { /* 失败时下方渐变+标题仍可见，不白板 */ },
                )
            }
            // 底部渐变遮罩 + 评分，保证文字可读
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xCC000000)),
                            startY = 0.6f * TvSpec.CardHeight.value,
                        )
                    ),
                contentAlignment = Alignment.BottomStart,
            ) {
                Column(Modifier.padding(12.dp)) {
                    if (item.scoreText.isNotBlank()) {
                        Text(
                            text = item.scoreText,
                            color = TvSpec.AccentLight,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
        // 标题
        Text(
            text = item.title,
            color = if (focused) TvSpec.AccentLight else TvSpec.Text,
            fontSize = 16.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        )
        Text(
            text = item.metaLine,
            color = TvSpec.Dim,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
    }
}

/** TV 遥控器 OK 键 = 点击：Compose 的 clickable 已响应 D-pad center，这里显式封装以便统一语义 */
@Composable
private fun Modifier.clickableTV(onClick: () -> Unit): Modifier =
    androidx.compose.foundation.clickable(enabled = true, onClick = onClick)
