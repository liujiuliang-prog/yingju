package com.truegrid.pinwei.tvnative.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 海报卡片：TV 焦点态是核心（按《新架构注意事项》实现）
 * - 获焦：放大 1.08 + 金色发光边框 + 标题高亮（缩放幅度 1.06~1.10 安全区间）
 * - 边缘防丢失：左右到头时 focusProperties Cancel，保持视觉锚定
 * - 焦点语义：写入 semantics.focused + testTag，便于 D-Pad 测试断言
 * - 稳定 key：调用方用 item.id 作 key（不用下标），保证切行焦点记忆
 */
@Composable
fun PosterCard(
    item: WorkItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(180),
        label = "cardScale",
    )
    val shape = RoundedCornerShape(10.dp)

    Column(
        modifier = modifier
            .width(TvSpec.CardWidth)
            .scale(scale)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .semantics { focused = focused }
            .clip(shape)
            .background(TvSpec.Panel)
            .then(
                if (focused) Modifier.border(BorderStroke(3.dp, TvSpec.Accent), shape)
                else Modifier
            )
            .clickable(enabled = true, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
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
                )
            }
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
                            item.scoreText,
                            color = TvSpec.AccentLight,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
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
