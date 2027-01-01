package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 全 APP 统一评价组件（详情页 / 口味测试猜片页共用）。
 *
 * 口径（liu 8223879346 定稿 + 8225300740 勘误 + 2.54-10 单一 MarkPanel 8258057167 / 8276344935）：
 * - 保留「喜欢吗？」「看过吗？」两个胶囊入口及各自状态回显；点任一胶囊打开**同一个** [MarkPanel]；
 * - 面板内四态 + 看过两态同屏平铺、点选即提交对应维度（只传 rating 或只传 watched）、提交后面板不关；
 * - 同项再点取消评价 / 取消看过，互不影响；底部「完成」或 BACK / 鼠标右键关闭并精准还焦到触发胶囊；
 * - 遥控器方向键移焦 + OK 直接触发；鼠标两段式（首键落焦、次键执行）；Hover 绝不抢焦；无第二底色/描边；
 * - 测试页 `showSkip = true` 时提供「跳过（不认识 / 不评价）」= unknown，不写 mark；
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
    var panelOpen by remember(sectionKey) { mutableStateOf(false) }
    var initialDimension by remember(sectionKey) { mutableStateOf("rating") }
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
    LaunchedEffect(panelOpen) {
        if (panelOpen) anchorStore.openDialog() else anchorStore.closeDialog()
        onDialogOpenChanged(panelOpen)
    }

    fun closePanel(kind: String) {
        panelOpen = false
        pendingRestore = kind
    }

    LaunchedEffect(panelOpen, pendingRestore) {
        if (!panelOpen && pendingRestore != null) {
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
                    if (!isLoggedIn) {
                        onLoginRequired()
                    } else {
                        initialDimension = "rating"
                        panelOpen = true
                    }
                },
            )
            MarkCapsule(
                text = "${t("watched_q")} $watchedLabel",
                selected = watched != null,
                requester = watchedReq,
                testTag = "mark_watched_q",
                onFocusChanged = { watchedFocused.value = it },
                onClick = {
                    if (!isLoggedIn) {
                        onLoginRequired()
                    } else {
                        initialDimension = "watched"
                        panelOpen = true
                    }
                },
            )
        }
    }

    if (panelOpen) {
        MarkPanel(
            rating = validRating,
            watched = watched,
            initialDimension = initialDimension,
            showSkip = showSkip,
            backMeansSkip = backMeansSkip,
            onRating = onRating,
            onClearRating = onClearRating,
            onWatched = onWatched,
            onSkip = {
                onSkip()
                closePanel(initialDimension)
            },
            onClose = { closePanel(initialDimension) },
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
 * 猜片页评价入口（liu 8250345598 2.50-3 + 用户 2026-12-31 拍板 + 2.54-10 单一 MarkPanel）：
 * - 两个胶囊入口「喜欢吗？」「看过吗？」，OK / 鼠标左键点开**同一个** [MarkPanel]；
 * - 面板内四态 + 看过两态同屏平铺、点选即提交对应维度、不关闭，底部「完成」或 BACK 关闭并还焦；
 * - BACK / 跳过弹层内按钮 = 跳过（unknown，不写 mark）；
 * - 与详情页 MarkSection 共用同一评价语义（偏好写 mark.state，看过写 user_watched）。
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
    var panelOpen by remember(sectionKey) { mutableStateOf(false) }
    var initialDimension by remember(sectionKey) { mutableStateOf("rating") }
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
    LaunchedEffect(panelOpen) {
        if (panelOpen) anchorStore.openDialog() else anchorStore.closeDialog()
    }
    fun close(kind: String) {
        panelOpen = false
        pendingRestore = kind
    }
    LaunchedEffect(panelOpen, pendingRestore) {
        if (!panelOpen && pendingRestore != null) {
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
                    if (!isLoggedIn) {
                        onLoginRequired()
                    } else {
                        initialDimension = "rating"
                        panelOpen = true
                    }
                },
            )
            MarkCapsule(
                text = "${t("watched_q")} $watchedLabel",
                selected = watched != null,
                requester = watchedReq,
                testTag = "guess_watched_q",
                onFocusChanged = { watchedFocused.value = it },
                onClick = {
                    if (!isLoggedIn) {
                        onLoginRequired()
                    } else {
                        initialDimension = "watched"
                        panelOpen = true
                    }
                },
            )
        }
    }

    if (panelOpen) {
        MarkPanel(
            rating = validRating,
            watched = watched,
            initialDimension = initialDimension,
            showSkip = true,
            backMeansSkip = true,
            onRating = onRating,
            onClearRating = onSkip,
            onWatched = onWatched,
            onSkip = {
                onSkip()
                close(initialDimension)
            },
            onClose = { close(initialDimension) },
        )
    }
}
