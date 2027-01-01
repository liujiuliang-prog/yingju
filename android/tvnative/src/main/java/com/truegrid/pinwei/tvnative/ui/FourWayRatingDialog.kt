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
import androidx.compose.ui.focus.focusProperties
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
 * 四态偏好枚举（liu 8255200203 2.54-2 + 8255248125 定案）。
 * 2.54-10 起四态与「看过吗」两态合并进同一个 [MarkPanel]，本枚举继续承担状态映射与文案键。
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

/**
 * 2.54-10（liu 8258057167 / 8276344935）：单一「标记」面板。
 *
 * - 「喜欢吗？」四态平铺 +「看过吗？」两态平铺同屏放于**同一个** Dialog，不再两个胶囊各弹一层；
 * - 点「喜欢吗」落焦首项「超爱」，点「看过吗」落焦首项「看过」；
 * - 每格独立可聚焦、同底色 Card、唯一 2dp 白环，点选即提交**对应维度**（只传 rating 或只传 watched）；
 * - 提交后面板不关闭，可连续设完两项或随时改任一项；同项再点取消评价，不影响 watched；
 * - 底部单个「完成」按钮（或 BACK / 鼠标右键）关闭并精准还焦到触发胶囊；
 * - 遥控器 D-Pad 移焦 + OK 直接触发；鼠标两段式（首键落焦、次键执行）；Hover 绝不抢焦；
 * - 测试页 showSkip=true 时提供既有「跳过（不认识 / 不评价）」= unknown，不写 mark。
 */
@Composable
internal fun MarkPanel(
    rating: String?,
    watched: Boolean?,
    initialDimension: String,
    showSkip: Boolean = false,
    backMeansSkip: Boolean = false,
    onRating: (String) -> Unit,
    onClearRating: () -> Unit,
    onWatched: (Boolean) -> Unit,
    onSkip: () -> Unit,
    onClose: () -> Unit,
) {
    val currentRating = remember(rating) { FourWayRating.fromState(rating) }
    val currentWatched = watched
    val ratingReqs = remember { FourWayRating.entries.associateWith { FocusRequester() } }
    val watchedReqs = remember { listOf(FocusRequester(), FocusRequester()) }
    val skipReq = remember { FocusRequester() }
    val doneReq = remember { FocusRequester() }
    val initialTarget = if (initialDimension == "watched") "watched:true" else "rating:favorite"
    var focusedTarget by remember { mutableStateOf(initialTarget) }
    var landedTarget by remember { mutableStateOf<String?>(null) }

    fun submitRating(cell: FourWayRating) {
        if (cell == currentRating) onClearRating() else onRating(cell.rating)
    }

    // 2.62-12：面板唯一键盘/遥控器 OK 入口——按当前托管焦点分发一次；
    // 子格仅处理指针点击与语义点击，不再与预览层重复触发
    fun dispatchCenter() {
        when (focusedTarget) {
            "skip" -> onSkip()
            "done" -> onClose()
            else -> {
                val parts = focusedTarget.split(":")
                when (parts[0]) {
                    "rating" -> FourWayRating.entries.firstOrNull { it.rating == parts[1] }?.let { submitRating(it) }
                    "watched" -> if (parts.size > 1) onWatched(parts[1] == "true")
                }
            }
        }
    }

    fun dismiss() {
        if (showSkip && backMeansSkip) onSkip() else onClose()
    }

    Dialog(
        onDismissRequest = { dismiss() },
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 760.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(TvSpec.Panel)
                .padding(horizontal = 32.dp, vertical = 24.dp)
                // 2.62-12：唯一 OK/Enter 入口（面板预览层），子格只处理指针/语义点击；
                // 避免一次 OK 触发两次 submitRating 导致「写入后立刻取消」闪回未设置
                .onPreviewKeyEvent { ev ->
                    val isOkKey = ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                        ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
                        ev.key == Key.Enter
                    if (isOkKey) {
                        // 2.62-12：唯一 OK 入口——KeyDown 由预览层分发一次；
                        // KeyUp 直接吞掉，避免聚焦格 clickable 在 KeyUp 再触发一次（真机双写回退「未设置」）
                        return@onPreviewKeyEvent when (ev.type) {
                            KeyEventType.KeyDown -> { dispatchCenter(); true }
                            KeyEventType.KeyUp -> true
                            else -> false
                        }
                    }
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Back) {
                        dismiss(); true
                    } else false
                }
                // 兼容既有遥控器 / 指针回归用例的定位 tag（同一个面板，不再有两个 Dialog）
                .testTag("fourway_rating_dialog"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(t("like_q"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
            Text(t("fourway_hint"), color = TvSpec.Dim, fontSize = fs(16f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FourWayRating.entries.forEachIndexed { idx, cell ->
                    val prev = FourWayRating.entries.getOrNull(idx - 1)
                    val next = FourWayRating.entries.getOrNull(idx + 1)
                    val downWatched = if (idx < 2) watchedReqs[0] else watchedReqs[1]
                    FlatRatingCell(
                        cell = cell,
                        isCurrent = currentRating == cell,
                        modifier = Modifier
                            .weight(1f)
                            .focusProperties {
                                if (prev != null) left = ratingReqs.getValue(prev)
                                if (next != null) right = ratingReqs.getValue(next)
                                down = downWatched
                                up = doneReq
                            },
                        requester = ratingReqs.getValue(cell),
                        onFocused = {
                            focusedTarget = "rating:${cell.rating}"
                            landedTarget = focusedTarget
                        },
                        onClick = { submitRating(cell) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mark_watched_dialog"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(t("watched_q"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                Text(t("watched_hint"), color = TvSpec.Dim, fontSize = fs(16f))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    listOf(true, false).forEachIndexed { idx, value ->
                        val other = 1 - idx
                        val upRating = if (idx == 0) FourWayRating.FAVORITE else FourWayRating.NEUTRAL
                        MarkWatchedCell(
                            label = if (value) t("watched_yes") else t("watched_no"),
                            value = value,
                            selected = currentWatched == value,
                            modifier = Modifier
                                .weight(1f)
                                .focusProperties {
                                    left = watchedReqs[other]
                                    right = watchedReqs[other]
                                    up = ratingReqs.getValue(upRating)
                                    down = if (showSkip) skipReq else doneReq
                                },
                            requester = watchedReqs[idx],
                            onFocused = {
                                focusedTarget = "watched:$value"
                                landedTarget = focusedTarget
                            },
                            onClick = { onWatched(value) },
                        )
                    }
                }
                if (showSkip) {
                    MarkPanelButton(
                        text = t("taste_skip"),
                        tag = if (initialDimension == "watched") "watched_skip" else "fourway_skip",
                        requester = skipReq,
                        modifier = Modifier.focusProperties {
                            up = watchedReqs[1]
                            down = doneReq
                            left = doneReq
                            right = doneReq
                        },
                        onFocused = {
                            focusedTarget = "skip"
                            landedTarget = "skip"
                        },
                        onClick = onSkip,
                    )
                }
                MarkPanelButton(
                    text = t("done"),
                    tag = "mark_done",
                    requester = doneReq,
                    primary = true,
                    modifier = Modifier.focusProperties {
                        up = if (showSkip) skipReq else watchedReqs[1]
                        left = if (showSkip) skipReq else watchedReqs[0]
                        right = if (showSkip) skipReq else watchedReqs[1]
                    },
                    onFocused = {
                        focusedTarget = "done"
                        landedTarget = "done"
                    },
                    onClick = onClose,
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        focusedTarget = initialTarget
        val targetReq = if (initialDimension == "watched") watchedReqs[0]
        else ratingReqs.getValue(FourWayRating.FAVORITE)
        for (i in 0 until 12) {
            if (landedTarget == initialTarget) break
            runCatching { targetReq.requestFocus() }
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

@Composable
private fun MarkWatchedCell(
    label: String,
    value: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    requester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .widthIn(min = 160.dp)
            .clip(shape)
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .testTag("mark_watched_opt_$value")
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickableTvRequester(onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            (if (selected) "✓ " else "") + label,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun MarkPanelButton(
    text: String,
    tag: String,
    requester: FocusRequester,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier
            .clip(shape)
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .testTag(tag)
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickableTvRequester(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(18f),
            fontWeight = if (focused || primary) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
