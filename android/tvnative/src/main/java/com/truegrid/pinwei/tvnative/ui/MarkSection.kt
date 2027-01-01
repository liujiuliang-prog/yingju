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
 * - 「喜欢吗？」四态平铺（↓超爱 / →喜欢 / ↑一般 / ←不喜欢）：四个独立可聚焦按钮，点选即提交，同项再点取消；
 *   遥控器方向键移焦、OK 直接提交；鼠标全端统一两段式（首次左键落焦、再次左键提交）；不再有 OK 二次确认；
 * - 「看过吗？」独立胶囊（与偏好完全分离）：两态平铺、点选即提交；Dpad 移焦 + OK 提交，鼠标两段式；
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
    onClearRating: () -> Unit = {},
    showSkip: Boolean = false,
    backMeansSkip: Boolean = false,
    onSkip: () -> Unit = {},
    onDialogOpenChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    sectionKey: Any = Unit,
    /** 2.54-17 根因 A：详情页作为覆盖层首屏可见首焦锚定到「喜欢吗」胶囊 */
    initialFocus: Boolean = false,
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
    val likeFocused = remember(sectionKey) { mutableStateOf(false) }
    val watchedFocused = remember(sectionKey) { mutableStateOf(false) }

    // 2.54-17 根因 A：详情页覆盖层不再用 1dp 不可见锚点 + 盲移 moveFocus(Down)，
    // 直接锚定首屏可见的「喜欢吗」胶囊；带 isFocused 校验，用户移焦后立即停止。
    if (initialFocus) {
        LaunchedEffect(sectionKey) {
            anchorFocus(likeReq, isFocused = { likeFocused.value }, attempts = 16, intervalMs = 40L)
        }
    }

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
            val focused = if (kind == "rating") likeFocused else watchedFocused
            anchorFocus(target, isFocused = { focused.value }, attempts = 10, intervalMs = 40L)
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
                onFocusChanged = { likeFocused.value = it },
                onClick = {
                    if (!isLoggedIn) onLoginRequired() else openKind = "rating"
                },
            )
            MarkCapsule(
                text = "${t("watched_q")} $watchedLabel",
                selected = watched != null,
                requester = watchedReq,
                testTag = "mark_watched_q",
                onFocusChanged = { watchedFocused.value = it },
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
            onClear = {
                onClearRating()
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

/** 观看两选一（偏好与看过分开）：两态平铺，点选即提交（Dpad 移焦 + OK；鼠标统一两段式）；BACK / 跳过 = 不评价 */
@Composable
private fun WatchedDialog(
    current: Boolean?,
    onConfirm: (Boolean) -> Unit,
    onCancel: () -> Unit,
    showSkip: Boolean = false,
    onSkip: () -> Unit = {},
) {
    var focusedValue by remember(current) { mutableStateOf(current ?: true) }
    val yesReq = remember { FocusRequester() }
    val noReq = remember { FocusRequester() }
    val skipReq = remember { FocusRequester() }
    var skipFocused by remember { mutableStateOf(false) }
    var landedValue by remember { mutableStateOf<Boolean?>(null) }

    Dialog(
        onDismissRequest = { if (showSkip) onSkip() else onCancel() },
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 480.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(TvSpec.Panel)
                .padding(24.dp)
                // 锁焦：OK/Enter 直接提交当前聚焦项；方向键交给焦点树自然移焦（不再拦截方向键改选中）
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER) {
                        if (skipFocused && showSkip) onSkip() else onConfirm(focusedValue); true
                    } else when (ev.key) {
                        Key.Enter -> { if (skipFocused && showSkip) onSkip() else onConfirm(focusedValue); true }
                        Key.Back -> { if (showSkip) onSkip() else onCancel(); true }
                        else -> false
                    }
                }
                .testTag("mark_watched_dialog"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(t("watched_q"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
            Text(t("watched_hint"), color = TvSpec.Dim, fontSize = fs(16f))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                WatchedCell(
                    label = t("watched_yes"),
                    value = true,
                    selected = current == true,
                    requester = yesReq,
                    testTag = "mark_watched_opt_true",
                    onFocused = { focusedValue = true; landedValue = true },
                    onClick = { onConfirm(true) },
                )
                WatchedCell(
                    label = t("watched_no"),
                    value = false,
                    selected = current == false,
                    requester = noReq,
                    testTag = "mark_watched_opt_false",
                    onFocused = { focusedValue = false; landedValue = false },
                    onClick = { onConfirm(false) },
                )
            }
            if (showSkip) {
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
                        .padding(horizontal = 22.dp, vertical = 9.dp)
                        .testTag("watched_skip"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        t("taste_skip"),
                        color = if (skipFocused) TvSpec.FocusText else TvSpec.Dim,
                        fontSize = fs(16f),
                    )
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        val initial = current ?: true
        focusedValue = initial
        val target = if (initial) yesReq else noReq
        anchorFocus(target, isFocused = { landedValue == initial }, attempts = 10, intervalMs = 40L)
    }
}

@Composable
private fun WatchedCell(
    label: String,
    value: Boolean,
    selected: Boolean,
    requester: FocusRequester,
    testTag: String,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    val isSel = selected == value
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier
            .widthIn(min = 160.dp)
            .clip(shape)
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .testTag(testTag)
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickableTvRequester(onClick = onClick)
            .semantics { this.selected = isSel }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            (if (isSel) "✓ " else "") + label,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (focused || isSel) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** 评价胶囊：同底色 + 唯一白环焦点 + 中性已选标识（详情页与口味测试页共用） */
@Composable
internal fun MarkCapsule(
    text: String,
    selected: Boolean,
    requester: FocusRequester,
    testTag: String,
    onClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    var wasFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(999.dp)
    Row(
        Modifier
            .clip(shape)
            .background(TvSpec.Card)
            // 焦点环统一 2dp 白色描边；选中态只用文字色 + 圆点，不再用第二底色/描边
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = shape,
            )
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .testTag(testTag)
            .focusRequester(requester)
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .semantics { this.selected = selected }
            .clickableTvRequester(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Text("●", color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(11f))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(20f),
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
        )
        Spacer(Modifier.width(6.dp))
        Text("▾", color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(16f))
    }
}


/**
 * 猜片页评价入口（liu 8250345598 2.50-3 + 用户 2026-12-31 拍板）：
 * - 两个胶囊入口「喜欢吗？」「看过吗？」，OK / 鼠标左键点开弹层，不再平铺四+三胶囊；
 * - 喜欢吗：← 不喜欢 · → 喜欢 · ↑ 一般般 · ↓ 超爱，OK 确认；BACK / 跳过弹层内按钮 = 跳过（unknown，不写 mark）；
 * - 看过吗：← 看过了 · → 没看过，OK 确认；跳过同上；
 * - 与详情页 MarkSection 共用同一 FourWayRating / signal / 落库口径（偏好写 mark.state，看过写 user_watched）。
 */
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
    /** 2.54-11：猜片进入 / 切换候选时锚定当前候选「喜欢吗」胶囊 */
    initialFocus: Boolean = false,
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
    val likeFocused = remember(sectionKey) { mutableStateOf(false) }
    val watchedFocused = remember(sectionKey) { mutableStateOf(false) }
    // 2.54-11：进入 / 切换候选（sectionKey 变化 → remember 重置 + 本 Effect 重跑）锚定「喜欢吗」
    if (initialFocus) {
        LaunchedEffect(sectionKey) {
            anchorFocus(likeReq, isFocused = { likeFocused.value }, attempts = 16, intervalMs = 40L)
        }
    }
    val anchorStore = LocalTvFocusAnchor.current
    LaunchedEffect(openKind) {
        if (openKind != null) anchorStore.openDialog() else anchorStore.closeDialog()
    }
    fun close(kind: String) {
        openKind = null
        pendingRestore = kind
    }
    LaunchedEffect(openKind, pendingRestore) {
        if (openKind == null && pendingRestore != null) {
            val kind = pendingRestore
            pendingRestore = null
            val target = if (kind == "rating") likeReq else watchedReq
            val focused = if (kind == "rating") likeFocused else watchedFocused
            anchorFocus(target, isFocused = { focused.value }, attempts = 10, intervalMs = 40L)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("guess_mark_chips"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            MarkCapsule(
                text = "${t("like_q")} $ratingLabel",
                selected = validRating != null,
                requester = likeReq,
                testTag = "guess_like_q",
                onFocusChanged = { likeFocused.value = it },
                onClick = {
                    if (!isLoggedIn) onLoginRequired() else openKind = "rating"
                },
            )
            MarkCapsule(
                text = "${t("watched_q")} $watchedLabel",
                selected = watched != null,
                requester = watchedReq,
                testTag = "guess_watched_q",
                onFocusChanged = { watchedFocused.value = it },
                onClick = { if (!isLoggedIn) onLoginRequired() else openKind = "watched" },
            )
        }
    }

    if (openKind == "rating") {
        FourWayRatingDialog(
            title = t("like_q"),
            initialState = validRating,
            showSkip = true,
            backMeansSkip = true,
            onConfirm = { r ->
                onRating(r)
                close("rating")
            },
            onClear = {
                onSkip()
                close("rating")
            },
            onCancel = { close("rating") },
            onSkip = {
                onSkip()
                close("rating")
            },
        )
    } else if (openKind == "watched") {
        WatchedDialog(
            current = watched,
            showSkip = true,
            onConfirm = { w ->
                onWatched(w)
                close("watched")
            },
            onCancel = { close("watched") },
            onSkip = {
                onSkip()
                close("watched")
            },
        )
    }
}
