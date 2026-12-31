package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 四向四态评分浮层（liu 8223879346 定稿 / 8223950217 追加复用）。
 *
 * 方向映射（用户 2026-12-31 确认）：
 *   ← 不喜欢（not_watch） / → 喜欢（want_watch） / ↑ 一般般（neutral） / ↓ 超爱（favorite）
 *
 * 遥控器：方向键直接选中并迁移唯一焦点（白环跟随），OK 确认；鼠标/空鼠：首次左键移焦选中，再次左键确认。
 * 两种输入各自都能独立完成「展开 → 选择 → 确认」；BACK 取消（测试页 = 跳过）。
 * 详情页与偏好测试猜片环节共用同一组件，不另写评分逻辑。
 */
enum class FourWayRating(
    val rating: String,
    val labelKey: String,
    val arrow: String,
    val icon: String,
    val tint: Color,
) {
    FAVORITE("favorite", "favorite", "↓", "♥", Color(0xFFFF6B81)),
    LIKE("like", "like", "→", "✓", Color(0xFF6EE7B7)),
    NEUTRAL("so-so", "normal", "↑", "○", Color(0xFFFBBF24)),
    DISLIKE("dislike", "dislike", "←", "✕", Color(0xFF94A3B8));

    companion object {
        fun fromRating(rating: String?): FourWayRating? = entries.firstOrNull { it.rating == rating }
        fun fromState(state: String?): FourWayRating? = when (state) {
            "favorite" -> FAVORITE
            "want_watch" -> LIKE
            "neutral" -> NEUTRAL
            "not_watch" -> DISLIKE
            else -> null
        }
    }
}

@Composable
fun FourWayRatingDialog(
    title: String,
    initialState: String? = null,
    showSkip: Boolean = false,
    /** BACK 是否按「不认识/没看过」跳过（偏好测试=true，详情页=false 仅取消不写库） */
    backMeansSkip: Boolean = false,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
    onSkip: () -> Unit = {},
) {
    var selected by remember(initialState) {
        mutableStateOf(FourWayRating.fromState(initialState) ?: FourWayRating.LIKE)
    }
    val cellReqs = remember {
        FourWayRating.entries.associateWith { FocusRequester() }
    }
    val okReq = remember { FocusRequester() }
    val skipReq = remember { FocusRequester() }
    var okFocused by remember { mutableStateOf(false) }
    var skipFocused by remember { mutableStateOf(false) }
    var anyCellFocused by remember { mutableStateOf(false) }

    fun moveTo(cell: FourWayRating) {
        selected = cell
        runCatching { cellReqs.getValue(cell).requestFocus() }
    }

    Dialog(
        onDismissRequest = { if (backMeansSkip) onSkip() else onCancel() },
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 620.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(TvSpec.Panel)
                .padding(horizontal = 32.dp, vertical = 24.dp)
                // 浮层打开时由首个选项/当前选项持有唯一焦点；按键预览拦截方向键，直接移动焦点并更新选择
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER) {
                        onConfirm(selected.rating); true
                    } else when (ev.key) {
                        Key.DirectionUp -> { moveTo(FourWayRating.NEUTRAL); true }
                        Key.DirectionDown -> { moveTo(FourWayRating.FAVORITE); true }
                        Key.DirectionLeft -> { moveTo(FourWayRating.DISLIKE); true }
                        Key.DirectionRight -> { moveTo(FourWayRating.LIKE); true }
                        Key.Enter -> { onConfirm(selected.rating); true }
                        Key.Back -> { if (backMeansSkip) onSkip() else onCancel(); true }
                        else -> false
                    }
                }
                .testTag("fourway_rating_dialog"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = TvSpec.AccentLight, fontSize = fs(26f), fontWeight = FontWeight.Bold)
            Text(t("fourway_hint"), color = TvSpec.Dim, fontSize = fs(16f))
            Spacer(Modifier.height(4.dp))
            // 十字排布：↑ 一般般 / ← 不喜欢 · OK 确认 · → 喜欢 / ↓ 超爱
            FourWayCell(
                selected = selected,
                cell = FourWayRating.NEUTRAL,
                requester = cellReqs.getValue(FourWayRating.NEUTRAL),
                onFocused = { selected = FourWayRating.NEUTRAL; anyCellFocused = true },
                onClick = { onConfirm(FourWayRating.NEUTRAL.rating) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                FourWayCell(
                    selected = selected,
                    cell = FourWayRating.DISLIKE,
                    requester = cellReqs.getValue(FourWayRating.DISLIKE),
                    onFocused = { selected = FourWayRating.DISLIKE; anyCellFocused = true },
                    onClick = { onConfirm(FourWayRating.DISLIKE.rating) },
                )
                Box(
                    Modifier
                        .widthIn(min = 148.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (okFocused) TvSpec.FocusBg else TvSpec.Card)
                        .border(
                            width = if (okFocused) 2.dp else 1.dp,
                            color = if (okFocused) TvSpec.FocusOutline else TvSpec.Border,
                            shape = RoundedCornerShape(14.dp),
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("fourway_ok")
                        .focusRequester(okReq)
                        .onFocusChanged { okFocused = it.isFocused }
                        .clickableTvRequester { onConfirm(selected.rating) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "OK",
                        color = if (okFocused) TvSpec.FocusText else TvSpec.AccentLight,
                        fontSize = fs(22f),
                        fontWeight = FontWeight.Bold,
                    )
                }
                FourWayCell(
                    selected = selected,
                    cell = FourWayRating.LIKE,
                    requester = cellReqs.getValue(FourWayRating.LIKE),
                    onFocused = { selected = FourWayRating.LIKE; anyCellFocused = true },
                    onClick = { onConfirm(FourWayRating.LIKE.rating) },
                )
            }
            FourWayCell(
                selected = selected,
                cell = FourWayRating.FAVORITE,
                requester = cellReqs.getValue(FourWayRating.FAVORITE),
                onFocused = { selected = FourWayRating.FAVORITE; anyCellFocused = true },
                onClick = { onConfirm(FourWayRating.FAVORITE.rating) },
            )
            if (showSkip) {
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (skipFocused) TvSpec.FocusBg else TvSpec.Card)
                        .border(
                            width = if (skipFocused) 2.dp else 1.dp,
                            color = if (skipFocused) TvSpec.FocusOutline else TvSpec.Border,
                            shape = RoundedCornerShape(999.dp),
                        )
                        .focusRequester(skipReq)
                        .onFocusChanged { skipFocused = it.isFocused }
                        .clickableTvRequester { onSkip() }
                        .padding(horizontal = 24.dp, vertical = 10.dp)
                        .testTag("fourway_skip"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        t("taste_skip"),
                        color = if (skipFocused) TvSpec.FocusText else TvSpec.Dim,
                        fontSize = fs(18f),
                    )
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        for (i in 0 until 6) {
            if (anyCellFocused) break
            runCatching { cellReqs.getValue(selected).requestFocus() }
            kotlinx.coroutines.delay(40)
        }
    }
}

@Composable
private fun FourWayCell(
    selected: FourWayRating,
    cell: FourWayRating,
    requester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val isSel = selected == cell
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .widthIn(min = 196.dp)
            .clip(shape)
            // 焦点环唯一：当前选中的格子持有系统焦点并显示 2dp 白环；选中底色/勾选只是辅助
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.06f else 1f; scaleX = s; scaleY = s }
            .testTag("fourway_opt_${cell.rating}")
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickableTvRequester(onClick = onClick)
            .semantics { this.selected = isSel }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(cell.arrow, color = if (focused) TvSpec.FocusText else cell.tint, fontSize = fs(22f), fontWeight = FontWeight.Bold)
            Text(cell.icon, color = if (focused) cell.tint else TvSpec.Dim, fontSize = fs(20f))
            Text(
                (if (isSel) "✓ " else "") + t(cell.labelKey),
                color = if (focused) TvSpec.FocusText else TvSpec.Text,
                fontSize = fs(22f),
                fontWeight = if (focused || isSel) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}
