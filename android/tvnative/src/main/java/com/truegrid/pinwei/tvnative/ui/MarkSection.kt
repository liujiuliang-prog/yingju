package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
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
 * 全 APP 统一评价组件（详情页 / 口味测试猜片页共用）。
 *
 * 口径（liu 8223879346 定稿 + 8225300740 勘误 + 偏好与看过分开）：
 * - 「喜欢吗？」四向四态：↑ 一般 / ↓ 超爱 / → 喜欢 / ← 不喜欢，两步确认（方向键选中、OK 提交、BACK 取消）；
 * - 「看过吗？」独立布尔：与偏好完全分离，Dpad 方向键只移焦、OK 确认，鼠标两段式点击确认；
 * - 偏好写 mark.state，看过写 user_watched，两者互不覆盖；
 * - 测试页 `showSkip = true` 时四向浮层提供「跳过（不认识 / 不评价）」= unknown，不写 mark；
 *   「看过吗？」与偏好完全独立，即便跳过偏好仍可单独回答看过与否；
 * - 关闭后按触发胶囊精准还焦，杜绝焦点丢失。
 */
@Composable
internal fun MarkSection(
    state: String?,
    watched: Boolean?,
    isLoggedIn: Boolean,
    onRating: (String) -> Unit,
    onWatched: (Boolean) -> Unit,
    onLoginRequired: () -> Unit,
    showSkip: Boolean = false,
    backMeansSkip: Boolean = false,
    onSkip: () -> Unit = {},
    onDialogOpenChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    sectionKey: Any = Unit,
) {
    val validRating = state?.takeIf {
        it in setOf("favorite", "want_watch", "neutral", "not_watch")
    }
    val ratingLabel = when (validRating) {
        "favorite" -> t("favorite")
        "want_watch" -> t("like")
        "neutral" -> t("normal")
        "not_watch" -> t("dislike")
        else -> t("not_set")
    }
    val watchedLabel = when (watched) {
        true -> t("watched_yes")
        false -> t("watched_no")
        else -> t("not_set")
    }
    var openKind by remember(sectionKey) { mutableStateOf<String?>(null) }
    var pendingRestore by remember(sectionKey) { mutableStateOf<String?>(null) }
    val likeReq = remember(sectionKey) { FocusRequester() }
    val watchedReq = remember(sectionKey) { FocusRequester() }

    val anchorStore = LocalTvFocusAnchor.current
    LaunchedEffect(openKind) {
        val opened = openKind != null
        if (opened) anchorStore.openDialog() else anchorStore.closeDialog()
        onDialogOpenChanged(opened)
    }

    fun closeDialog(kind: String) {
        openKind = null
        pendingRestore = kind
    }

    LaunchedEffect(openKind, pendingRestore) {
        if (openKind == null && pendingRestore != null) {
            val kind = pendingRestore
            pendingRestore = null
            val target = if (kind == "rating") likeReq else watchedReq
            repeat(4) {
                kotlinx.coroutines.delay(60)
                runCatching { target.requestFocus() }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("mark_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            MarkCapsule(
                text = "${t("like_q")} $ratingLabel",
                selected = validRating != null,
                requester = likeReq,
                testTag = "mark_like_q",
                onClick = {
                    if (!isLoggedIn) onLoginRequired() else openKind = "rating"
                },
            )
            MarkCapsule(
                text = "${t("watched_q")} $watchedLabel",
                selected = watched != null,
                requester = watchedReq,
                testTag = "mark_watched_q",
                onClick = {
                    if (!isLoggedIn) onLoginRequired() else openKind = "watched"
                },
            )
        }
    }

    if (openKind == "rating") {
        FourWayRatingDialog(
            title = t("like_q"),
            initialState = validRating,
            showSkip = showSkip,
            backMeansSkip = backMeansSkip,
            onConfirm = { r ->
                onRating(r)
                closeDialog("rating")
            },
            onCancel = { closeDialog("rating") },
            onSkip = {
                onSkip()
                closeDialog("rating")
            },
        )
    } else if (openKind == "watched") {
        WatchedDialog(
            current = watched,
            onConfirm = { flag ->
                onWatched(flag)
                closeDialog("watched")
            },
            onCancel = { closeDialog("watched") },
        )
    }
}

/** 观看两选一：偏好与看过分开，Dpad 方向键只移焦、OK 确认，鼠标两段式点击确认 */
@Composable
private fun WatchedDialog(
    current: Boolean?,
    onConfirm: (Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val options = listOf(true, false)
    val labels = listOf(t("watched_yes"), t("watched_no"))
    val optReqs = remember { List(2) { FocusRequester() } }
    var selected by remember(current) { mutableStateOf(current ?: true) }
    val centerReq = remember { FocusRequester() }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(TvSpec.Panel)
                .padding(24.dp)
                .focusRequester(centerReq)
                .focusable()
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER) {
                        onConfirm(selected); true
                    } else when (ev.key) {
                        Key.DirectionLeft -> { selected = true; true }
                        Key.DirectionRight -> { selected = false; true }
                        Key.Enter -> { onConfirm(selected); true }
                        Key.Back -> { onCancel(); true }
                        else -> false
                    }
                }
                .testTag("mark_watched_dialog"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(t("watched_q"), color = TvSpec.AccentLight, fontSize = fs(24f), fontWeight = FontWeight.Bold)
            Text(t("watched_hint"), color = TvSpec.Dim, fontSize = fs(16f))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                labels.forEachIndexed { idx, label ->
                    val value = options[idx]
                    val isSel = selected == value
                    var focused by remember(value) { mutableStateOf(false) }
                    val shape = RoundedCornerShape(999.dp)
                    Box(
                        Modifier
                            .widthIn(min = 140.dp)
                            .clip(shape)
                            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
                            .border(
                                width = if (focused) 2.dp else 1.dp,
                                color = if (focused) TvSpec.FocusOutline else if (isSel) TvSpec.Accent else TvSpec.Border,
                                shape = shape,
                            )
                            .graphicsLayer { val s = if (focused) 1.06f else 1f; scaleX = s; scaleY = s }
                            .testTag("mark_watched_opt_$value")
                            .focusRequester(optReqs[idx])
                            .focusProperties {
                                left = if (idx == 0) FocusRequester.Cancel else optReqs[idx - 1].orCancel()
                                right = if (idx == labels.lastIndex) FocusRequester.Cancel else optReqs[idx + 1].orCancel()
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                            }
                            .onFocusChanged {
                                focused = it.isFocused
                                // 焦点移动只改高亮，不提交；OK / 点击才确认
                                if (it.isFocused) selected = value
                            }
                            .clickableTvRequester { onConfirm(value) }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            color = if (focused) TvSpec.FocusText else if (isSel) TvSpec.AccentLight else TvSpec.Text,
                            fontSize = fs(20f),
                            fontWeight = if (focused || isSel) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        repeat(6) {
            runCatching { optReqs[if (current == false) 1 else 0].requestFocus() }
            kotlinx.coroutines.delay(40)
        }
    }
}

/** 评价胶囊：唯一焦点环 + 轻金色已选标识（详情页与口味测试页共用） */
@Composable
internal fun MarkCapsule(
    text: String,
    selected: Boolean,
    requester: FocusRequester,
    testTag: String,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else if (selected) TvSpec.Accent else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.05f else 1f; scaleX = s; scaleY = s }
            .testTag(testTag)
            .focusRequester(requester)
            .onFocusChanged { focused = it.isFocused }
            .semantics { this.selected = selected }
            .clickableTvRequester(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = if (focused) TvSpec.FocusText else if (selected) TvSpec.AccentLight else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
        )
        Spacer(Modifier.width(6.dp))
        Text("▾", color = if (focused) TvSpec.FocusText else TvSpec.Accent, fontSize = fs(16f))
    }
}


/**
 * 猜片页即时评价条（liu 8246465661 / 2.48-9 口径）：
 * - 偏好与看过分开：四态偏好（↑ 一般 / ↓ 超爱 / → 喜欢 / ← 不喜欢）+ 看过（看过了 / 没看过）；
 * - 选中即确认：遥控器方向键移动到选项即提交，鼠标单击即提交，取消「先移焦再 OK」二段式；
 * - 另给「跳过」入口：signal=unknown，不写 mark、不计入偏好；
 * - 「没看过」写 watched=false，不写 mark（unknown 仍不入偏好）。
 * 与详情页 [MarkSection] 共用同一 FourWayRating 枚举、同一 signal 语义与同一落库口径。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GuessMarkChips(
    state: String?,
    watched: Boolean?,
    isLoggedIn: Boolean,
    onRating: (String) -> Unit,
    onWatched: (Boolean) -> Unit,
    onSkip: () -> Unit,
    onLoginRequired: () -> Unit,
    modifier: Modifier = Modifier,
    sectionKey: Any = Unit,
) {
    val validRating = state?.takeIf {
        it in setOf("favorite", "want_watch", "neutral", "not_watch")
    }
    // 进入卡片时不自动提交：只有发生过方向键移动（armed）后焦点落到选项才提交
    var armed by remember(sectionKey) { mutableStateOf(false) }

    fun ratingCommit(r: String) {
        if (!isLoggedIn) onLoginRequired() else onRating(r)
    }

    fun watchedCommit(w: Boolean) {
        if (!isLoggedIn) onLoginRequired() else onWatched(w)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("guess_mark_chips")
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown &&
                    (ev.key == Key.DirectionLeft || ev.key == Key.DirectionRight ||
                        ev.key == Key.DirectionUp || ev.key == Key.DirectionDown)
                ) {
                    armed = true
                }
                false // 不消费，交还 Compose 焦点系统移动焦点
            },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(t("like_q"), color = TvSpec.AccentLight, fontSize = fs(22f), fontWeight = FontWeight.Bold)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FourWayRating.entries.forEach { r ->
                InstantMarkChip(
                    text = "${r.arrow} ${t(r.labelKey)}",
                    selected = validRating == r.rating,
                    testTag = "guess_rating_${r.rating}",
                    armed = armed,
                    onArmedConsume = { armed = false },
                    onClick = { ratingCommit(r.rating) },
                )
            }
        }
        Text(t("watched_q"), color = TvSpec.AccentLight, fontSize = fs(22f), fontWeight = FontWeight.Bold)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            InstantMarkChip(
                text = t("watched_yes"),
                selected = watched == true,
                testTag = "guess_watched_true",
                armed = armed,
                onArmedConsume = { armed = false },
                onClick = { watchedCommit(true) },
            )
            InstantMarkChip(
                text = t("watched_no"),
                selected = watched == false,
                testTag = "guess_watched_false",
                armed = armed,
                onArmedConsume = { armed = false },
                onClick = { watchedCommit(false) },
            )
            InstantMarkChip(
                text = t("taste_skip"),
                selected = false,
                testTag = "guess_skip",
                armed = armed,
                onArmedConsume = { armed = false },
                onClick = { if (isLoggedIn) onSkip() else onLoginRequired() },
            )
        }
    }
}

@Composable
private fun InstantMarkChip(
    text: String,
    selected: Boolean,
    testTag: String,
    armed: Boolean,
    onArmedConsume: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) TvSpec.FocusOutline else if (selected) TvSpec.Accent else TvSpec.Border,
                shape,
            )
            .graphicsLayer { val s = if (focused) 1.05f else 1f; scaleX = s; scaleY = s }
            .testTag(testTag)
            .onFocusChanged {
                focused = it.isFocused
                // 选中即确认：方向键移动后焦点进入该选项即提交
                if (it.isFocused && armed) {
                    onArmedConsume()
                    onClick()
                }
            }
            .clickable(onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = if (focused) TvSpec.FocusText else if (selected) TvSpec.AccentLight else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
