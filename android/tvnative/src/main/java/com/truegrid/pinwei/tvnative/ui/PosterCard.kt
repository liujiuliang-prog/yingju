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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.semantics
import android.provider.Settings
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.truegrid.pinwei.tvnative.PinweiTvApp
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 海报卡片：TV 焦点态 + 双模交互（设计书 v2.2 / 方案 §二）
 * - 视觉高亮归属由页面级 inputMode 裁决：Dpad→isFocused，Pointer→isHovered，杜绝双高亮
 * - 200ms 防抖升清：激活后才从 T1(w500) 升 T2(w780)，快速滑动降 T0(本地色块)
 * - 缩放走 graphicsLayer，热区与视觉对齐，不被邻卡裁切
 * - §10 点击锚定：点击进详情前同步一次系统焦点到本卡，返回时焦点准确落回，且与系统焦点唯一不产生双焦点
 */
@Composable
fun PosterCard(
    item: WorkItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    /** R87：进入来源语义 id（如「库:喜欢的电视剧:作品键」），覆盖层返回精准还焦到原卡片 */
    focusId: String? = null,
    inputMode: TvInputMode = TvInputMode.Dpad,
    degradeLevel: ScrollDegradeLevel = ScrollDegradeLevel.NORMAL,
    onFocusChanged: (Boolean) -> Unit = {},
    /** R68：等宽铺满网格时由父容器计算的实际卡宽；默认沿用 10-foot 标准宽度 */
    cardWidth: Dp = TvSpec.CardWidth,
) {
    var focused by remember { mutableStateOf(false) }
    var hovered by remember { mutableStateOf(false) }
    val uiLang = LocalUiLang.current

    // R62 + 规范 3.1：鼠标移动只移光标、不抢焦点；仅 MOUSE_MODE 才允许轻量 Hover 反馈，
    // 切入 DPAD_MODE 立即清空 Hover 态，界面仅保留唯一的系统 Focus 强高亮。
    val hoverWatcher = Modifier.pointerInput(inputMode) {
        if (inputMode == TvInputMode.Pointer) {
            awaitPointerEventScope {
                while (true) {
                    when (awaitPointerEvent().type) {
                        PointerEventType.Enter -> hovered = true
                        PointerEventType.Exit -> hovered = false
                    }
                }
            }
        } else {
            hovered = false
        }
    }
    val isVisuallyActive = focused
    val isLightHover = hovered && inputMode == TvInputMode.Pointer && !focused
    val tier = rememberDebouncedCardActivation(isVisuallyActive, degradeLevel)

    // 设计书 A9：系统开启「减弱动效」时缩放动画时长归零
    val context = LocalContext.current
    val reducedMotion = remember {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
    val scale by animateFloatAsState(
        targetValue = if (isVisuallyActive) 1.08f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 180),
        label = "cardScale",
    )
    val shape = RoundedCornerShape(10.dp)
    // R84：已成功加载的海报锁定同一 URL，焦点移动 / 缩放降级绝不换档重取，彻底消除闪黑
    var loadedUrl by remember(item.poster) { mutableStateOf<String?>(null) }
    val imageUrl = loadedUrl ?: posterUrlForTier(item.poster, tier, PinweiTvApp.isLowMemoryDevice(context))

    val posterHeight = cardWidth * 1.45f
    Column(
        modifier = modifier
            .width(cardWidth)
            // R33：单一 focus target（由末尾 clickableTvRequester 提供），不再叠加 .focusable(true)，
            // 保证 focusRequester/焦点态/clickable 指向同一个节点。
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            // 设计书 A9：TalkBack 读片名 + 焦点态写入 semantics
            .semantics { contentDescription = item.title; focused = focused }
            // graphicsLayer 统一缩放：热区与视觉边界对齐，不被相邻行/卡片裁切
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                // 焦点态白边 + 阴影（仅激活卡片，远距离一眼可辨）
                shadowElevation = if (isVisuallyActive) 12.dp.toPx() else if (isLightHover) 4.dp.toPx() else 0f
                ambientShadowColor = Color(0x80000000)
                spotShadowColor = Color(0x80000000)
            }
            .clip(shape)
            .background(TvSpec.Panel)
            // R57：高亮白色细外框（浅色主题为深墨细框），替代粗黄框；标题同步高亮加粗
            .then(
                if (isVisuallyActive) Modifier.border(BorderStroke(2.dp, TvSpec.FocusOutline), shape)
                else Modifier
            )
            // §10 + 铁律二：点击前先同步系统焦点到本卡，再执行 onClick；Hover 不抢焦
            .clickableTvRequester(enabled = true, focusId = focusId, onClick = onClick)
            .then(hoverWatcher),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .width(cardWidth)
                .height(posterHeight)
                .background(TvSpec.FocusBg),
            contentAlignment = Alignment.Center,
        ) {
            // T0 不发网络请求，本地色块占位；T1/T2 才加载对应档位图
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    onSuccess = { loadedUrl = imageUrl },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xCC000000)),
                            startY = 0.6f * posterHeight.value,
                        )
                    ),
                contentAlignment = Alignment.BottomStart,
            ) {
                Column(Modifier.padding(12.dp)) {
                    // R92：海报左下角角标只显示分值，来源缩写过重不占卡片空间
                    val score = item.douban?.takeIf { it > 0 } ?: item.voteAvg?.takeIf { it > 0 }
                    if (score != null) {
                        Text(
                            String.format(java.util.Locale.ROOT, "%.1f", score),
                            color = TvSpec.Text,
                            fontSize = fs(14f),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    // R102：每张卡片显示推荐理由，可解释「为什么推它」
                    item.reason?.takeIf { it.isNotBlank() }?.let { reason ->
                        Text(
                            reason,
                            color = TvSpec.Text,
                            fontSize = fs(12f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // 035：无海报占位色块中央显示「大字首字 + 剧名」（对齐手机端 .card.no-poster .fallback），
            // 让 4769 部无海报剧集在 TV 上也能一眼认出是哪部剧。仅在真正无海报时出现，
            // 避免 T0 快速滑动降级（poster 非空但 imageUrl=null）时闪烁。
            if (item.poster.isNullOrBlank()) {
                val initial = item.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) {
                    Text(
                        text = initial,
                        color = TvSpec.Text.copy(alpha = 0.28f),
                        fontSize = fs(56f),
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 56.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = item.title,
                        color = TvSpec.Text,
                        fontSize = fs(18f),
                        fontWeight = FontWeight.Bold,
                        lineHeight = 24.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        Text(
            text = item.title,
            color = if (isVisuallyActive) TvSpec.FocusText else TvSpec.Text,
            // 母规范卡片标题 20–24sp；原 16sp 偏小（自查项 S1），统一到 20sp
            fontSize = fs(20f),
            fontWeight = if (isVisuallyActive) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        )
        Text(
            text = item.metaLineFor(uiLang),
            color = TvSpec.Dim,
            fontSize = fs(16f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // 2.52-4：卡片补一句简介（最多 1 行），榜单/热播/推荐统一可辨认同名作品
        if (!item.overview.isNullOrBlank()) {
            Text(
                text = item.overview,
                color = TvSpec.Dim.copy(alpha = 0.9f),
                fontSize = fs(13f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}
