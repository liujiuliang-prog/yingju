package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
 * 四态偏好选择浮层（liu 8255200203 2.54-2 + 8255248125 定案）。
 *
 * 口径（2.54-2 平铺四态，点选即提交）：
 * - 四态 `↓超爱 / →喜欢 / ↑一般 / ←不喜欢` 为四个**独立可聚焦按钮平铺**，不再使用十字评分 + OK 二次确认；
 * - 遥控器：方向键只移焦，OK 直接提交当前聚焦项；
 * - 鼠标/空鼠：全端统一两段式（首次左键落焦、再次左键提交），无额外 OK 确认步；
 * - 同项再点（再次确认已成立的当前态）= 取消评价（onClear）；BACK 取消/跳过；
 * - 详情页与偏好测试猜片环节共用同一组件，不另写评分逻辑。
 */
enum class FourWayRating(
    val rating: String,
    val labelKey: String,
    val arrow: String,
    val icon: String,
    val tint: Color,
) {
    // 2.54-12：箭头/图标统一中性灰（文字只允许 Text/FocusText/Dim/Danger 口径），状态差异靠箭头/图标/✓ 表达
    FAVORITE("favorite", "favorite", "↓", "♥", Color(0xFF94A3B8)),
    LIKE("like", "like", "→", "✓", Color(0xFF94A3B8)),
    NEUTRAL("so-so", "normal", "↑", "○", Color(0xFF94A3B8)),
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
    /** 2.54-2：同项再点取消评价（详情页清空 mark，猜片页按 unknown 跳过不写 mark） */
    onClear: () -> Unit = {},
    onCancel: () -> Unit,
    onSkip: () -> Unit = {},
) {
    val current = remember(initialState) { FourWayRating.fromState(initialState) }
    var focusedCell by remember { mutableStateOf(current ?: FourWayRating.LIKE) }
    val cellReqs = remember {
        FourWayRating.entries.associateWith { FocusRequester() }
    }
    val skipReq = remember { FocusRequester() }
    var skipFocused by remember { mutableStateOf(false) }
    // 记录「真正落到焦点的选项」：Dialog 打开时系统会先把焦点给首个可聚焦项（超爱），
    // 不能拿任意聚焦当初始落焦完成，否则当前态的默认落焦会被抢走。
    var landedCell by remember { mutableStateOf<FourWayRating?>(null) }

    fun submit(cell: FourWayRating) {
        if (cell == current) onClear() else onConfirm(cell.rating)
    }

    Dialog(
        onDismissRequest = { if (backMeansSkip) onSkip() else onCancel() },
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 760.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(TvSpec.Panel)
                .padding(horizontal = 32.dp, vertical = 24.dp)
                // 锁定焦点：OK/Enter 直接提交当前聚焦项；BACK 取消/跳过；方向键交给焦点树自然移焦
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER) {
                        if (skipFocused && showSkip) onSkip() else submit(focusedCell); true
                    } else when (ev.key) {
                        Key.Enter -> { if (skipFocused && showSkip) onSkip() else submit(focusedCell); true }
                        Key.Back -> { if (backMeansSkip) onSkip() else onCancel(); true }
                        else -> false
                    }
                }
                .testTag("fourway_rating_dialog"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = TvSpec.Text, fontSize = fs(26f), fontWeight = FontWeight.Bold)
            Text(t("fourway_hint"), color = TvSpec.Dim, fontSize = fs(16f))
            Spacer(Modifier.height(4.dp))
            // 2.54-2：四态平铺（不再十字评分、不再 OK 二次确认）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FourWayRating.entries.forEach { cell ->
                    FlatRatingCell(
                        cell = cell,
                        isCurrent = current == cell,
                        modifier = Modifier.weight(1f),
                        requester = cellReqs.getValue(cell),
                        onFocused = { focusedCell = cell; landedCell = cell },
                        onClick = { submit(cell) },
                    )
                }
            }
            if (showSkip) {
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(TvSpec.Card)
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
                        color = if (skipFocused) TvSpec.FocusText else TvSpec.Text,
                        fontSize = fs(18f),
                    )
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val initial = current ?: FourWayRating.LIKE
        focusedCell = initial
        for (i in 0 until 10) {
            if (landedCell == initial) break
            runCatching { cellReqs.getValue(initial).requestFocus() }
            kotlinx.coroutines.delay(40)
        }
    }
}

@Composable
private fun FlatRatingCell(
    cell: FourWayRating,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
    requester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .widthIn(min = 150.dp)
            .clip(shape)
            // 全局唯一焦点环：静态控件同底色 Card；选中态只改文字 + ✓，不换底色不换描边
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .testTag("fourway_opt_${cell.rating}")
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickableTvRequester(onClick = onClick)
            .semantics { this.selected = isCurrent }
            .padding(horizontal = 14.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(cell.arrow, color = if (focused) TvSpec.FocusText else cell.tint, fontSize = fs(22f), fontWeight = FontWeight.Bold)
                Text(cell.icon, color = if (focused) cell.tint else TvSpec.Dim, fontSize = fs(20f))
            }
            Text(
                (if (isCurrent) "✓ " else "") + t(cell.labelKey),
                color = if (focused) TvSpec.FocusText else TvSpec.Text,
                fontSize = fs(20f),
                fontWeight = if (focused || isCurrent) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}
