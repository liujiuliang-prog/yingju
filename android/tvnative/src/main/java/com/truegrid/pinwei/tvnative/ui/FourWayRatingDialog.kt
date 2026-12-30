package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
 * 方向映射（沿用 8223879346 明文定稿，8223950217 引用中的 ↑↓ 冲突已回执请 PM 确认）：
 *   ↑ 一般（neutral） / → 喜欢（want_watch） / ↓ 超爱（favorite） / ← 不喜欢（not_watch）
 *
 * 交互（两步确认）：
 *   OK 进入 → 方向键移动选中并高亮（不立即提交）→ OK 确认提交并自动返回 → BACK 取消不写库。
 *   onPreviewKeyEvent 仅挂载在浮层打开时的内容 Box 上，浮层外方向键全部交还 Compose 焦点系统。
 *   不引入长按；四向常驻图标 + 箭头 + 文字标签；唯一 2dp 强高亮焦点环。
 *   详情页与偏好测试猜片环节共用同一组件，不另写评分逻辑。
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
    val centerReq = remember { FocusRequester() }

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
                .focusRequester(centerReq)
                .focusable()
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER) {
                        onConfirm(selected.rating); true
                    } else when (ev.key) {
                        Key.DirectionUp -> { selected = FourWayRating.NEUTRAL; true }
                        Key.DirectionDown -> { selected = FourWayRating.FAVORITE; true }
                        Key.DirectionLeft -> { selected = FourWayRating.DISLIKE; true }
                        Key.DirectionRight -> { selected = FourWayRating.LIKE; true }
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
            // 十字排布：↑ 一般 / ← 不喜欢 · OK 确认 · → 喜欢 / ↓ 超爱
            FourWayCell(selected, FourWayRating.NEUTRAL) { selected = it }
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                FourWayCell(selected, FourWayRating.DISLIKE) { selected = it }
                Box(
                    Modifier
                        .widthIn(min = 148.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(TvSpec.Card)
                        .border(1.dp, TvSpec.Border, RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("OK", color = TvSpec.AccentLight, fontSize = fs(22f), fontWeight = FontWeight.Bold)
                }
                FourWayCell(selected, FourWayRating.LIKE) { selected = it }
            }
            FourWayCell(selected, FourWayRating.FAVORITE) { selected = it }
            if (showSkip) {
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(TvSpec.Card)
                        .border(1.dp, TvSpec.Border, RoundedCornerShape(999.dp))
                        .clickable { onSkip() }
                        .padding(horizontal = 24.dp, vertical = 10.dp)
                        .testTag("fourway_skip"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(t("taste_skip"), color = TvSpec.Dim, fontSize = fs(18f))
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        repeat(5) {
            runCatching { centerReq.requestFocus() }
            kotlinx.coroutines.delay(40)
        }
    }
}

@Composable
private fun FourWayCell(
    selected: FourWayRating,
    cell: FourWayRating,
    onSelect: (FourWayRating) -> Unit,
) {
    val isSel = selected == cell
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier
            .widthIn(min = 196.dp)
            .clip(shape)
            .background(if (isSel) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (isSel) 2.dp else 1.dp,
                color = if (isSel) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (isSel) 1.08f else 1f; scaleX = s; scaleY = s }
            .clickable { onSelect(cell) }
            .semantics { this.selected = isSel }
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .testTag("fourway_opt_${cell.rating}"),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(cell.arrow, color = if (isSel) TvSpec.FocusText else cell.tint, fontSize = fs(22f), fontWeight = FontWeight.Bold)
            Text(cell.icon, color = if (isSel) cell.tint else TvSpec.Dim, fontSize = fs(20f))
            Text(
                t(cell.labelKey),
                color = if (isSel) TvSpec.FocusText else TvSpec.Text,
                fontSize = fs(22f),
                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}
