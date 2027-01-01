@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 主框架（R70 栏目顺序 + R61/R67/R72 焦点与布局重排）：
 * - 左栏 6 项：趋势 / 筛选 / 推荐 / 搜索 / 库 / 我的；
 * - **取消常驻顶栏**（R67 减少空白、R72 二维码仅搜索页内），把整屏留给内容；
 * - 左栏每项按 → 显式交给 [contentRequester]，由当前内容页 attach 到「首个焦点元素」，
 *   再从该元素按 ↓ 或 → 直达海报区，修复 R61「左栏/顶栏进不了海报区」；
 * - 内容区首元素按 ← / ↑ 回到左栏当前选中项，双向闭环稳定无悬空 requester。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScaffold(
    vm: MainViewModel,
    currentTab: RailTab,
    onTab: (RailTab) -> Unit,
    /** 2.59-1：左栏 OK/点击确认；「我的」移焦只切内容页，OK 才进账号详情 */
    onConfirm: (RailTab) -> Unit = onTab,
    onOpenDetail: (WorkItem) -> Unit,
    onOpenPerson: (String, String) -> Unit,
    onOpenInfo: (InfoKind) -> Unit,
    onOpenRemoteInput: () -> Unit,
    /** R24：搜索页游客态二维码入口 → 扫码登录 */
    onScanLogin: () -> Unit = {},
    /** M8：推荐页游客空态 → 注册/登录 */
    onLogin: () -> Unit = {},
    /** liu 8223950217：推荐页空态 / 轻量引导 → 口味测试 */
    onOpenTasteQuiz: () -> Unit = {},
    /** F4：库页游客态「登录 / 注册」→ 账号密码表单（与扫码登录并列） */
    onPasswordLogin: () -> Unit = {},
) {
    val auth by vm.auth.collectAsState()
    val railRequester = remember { FocusRequester() }
    val contentRequester = remember { FocusRequester() }
    val railFocused = remember { mutableStateOf(false) }
    var railHasFocus by remember { mutableStateOf(false) }
    // 2.54-17 根因 B：Home 冷启动首帧把全局唯一焦点锚到左栏当前项（默认「趋势」），
    // 保证首屏必有可见白环、方向键可直接连续移动；带 isFocused 校验，不抢用户已移走的焦点。
    LaunchedEffect(Unit) {
        anchorFocus(railRequester, isFocused = { railHasFocus }, attempts = 16, intervalMs = 40L)
    }
    // 2.49-9：只对内容区按栏目保存状态，左栏不得随切栏被反激活，否则焦点被弹回「趋势」导致其他栏目进不去
    val tabContentStates = rememberSaveableStateHolder()
    val anchorStore = LocalTvFocusAnchor.current

    Row(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        // R30：左栏宽 112→104dp（仍在 3.0 规范 96–120dp 内）
        Box(Modifier.width(104.dp).fillMaxHeight()) {
            LeftRail(
                currentTab = currentTab,
                // 2.59-1：焦点移入任意栏目（含「我的」）一律只切右侧内容，绝不 push 覆盖层
                onTab = onTab,
                onConfirm = { tab ->
                    // 2.49-8 / 2.59-1：从「我的」按 OK 进入账号详情前，把返回锚点定在「我的」内容区首元素
                    // （不是左栏栏位），返回后焦点落回内容区，不触发再次 push，杜绝闪回。
                    if (tab == RailTab.AccountHelp) anchorStore.rememberAnchor(contentRequester)
                    onConfirm(tab)
                },
                railRequester = railRequester,
                contentRequester = contentRequester,
                onRailFocusChanged = {
                    railFocused.value = it
                    railHasFocus = it
                },
            )
        }

        Box(Modifier.weight(1f).fillMaxHeight()) {
            tabContentStates.SaveableStateProvider("home_tab:${currentTab.name}") {
            when (currentTab) {
                RailTab.Recommend -> RecommendScreen(
                    vm = vm, onOpenDetail = onOpenDetail, onLogin = onLogin,
                    onOpenTasteQuiz = onOpenTasteQuiz,
                    railRequester = railRequester,
                    contentRequester = contentRequester,
                    railFocused = railFocused,
                )
                RailTab.Trend -> TrendScreen(
                    vm = vm, onOpenDetail = onOpenDetail,
                    railRequester = railRequester,
                    contentRequester = contentRequester,
                )
                RailTab.Discover -> DiscoverScreen(
                    vm = vm, onOpenDetail = onOpenDetail,
                    railRequester = railRequester,
                    contentRequester = contentRequester,
                )
                RailTab.Library -> LibraryScreen(
                    vm = vm, auth = auth, onOpenDetail = onOpenDetail,
                    onScanLogin = onScanLogin, onPasswordLogin = onPasswordLogin,
                    onOpenPerson = onOpenPerson,
                    railRequester = railRequester,
                    contentRequester = contentRequester,
                )
                RailTab.AccountHelp -> MeHomeContent(
                    auth = auth,
                    railRequester = railRequester,
                    contentRequester = contentRequester,
                    onOpenAccount = { onConfirm(RailTab.AccountHelp) },
                    onOpenTasteQuiz = onOpenTasteQuiz,
                )
                RailTab.Search -> SearchScreen(
                    vm = vm,
                    onOpenDetail = onOpenDetail,
                    onOpenPerson = onOpenPerson,
                    onRemoteInput = onOpenRemoteInput,
                    auth = auth,
                    railRequester = railRequester,
                    contentRequester = contentRequester,
                    onScanLogin = onScanLogin,
                )
            }
            }
        }
    }
}

/**
 * 2.59-1：「我的」普通内容页（不再由左栏焦点移入直接 push 覆盖层）。
 * - 焦点移入左栏「我的」即显示本页；按 → 落到首个按钮（contentRequester），按 ← / ↑ 回到左栏当前项，
 *   左右焦点链双向闭环，切换瞬间不残留另一个焦点环；
 * - 按 OK 在左栏「我的」或在内容页「账号信息」按钮进入账号详情覆盖层；
 * - 覆盖层返回锚点已定在本页首元素，还焦不落在左栏栏位，杜绝闪回。
 */
@Composable
private fun MeHomeContent(
    auth: com.truegrid.pinwei.tvnative.data.AuthState,
    railRequester: FocusRequester,
    contentRequester: FocusRequester,
    onOpenAccount: () -> Unit,
    onOpenTasteQuiz: () -> Unit,
) {
    val firstReq = remember { FocusRequester() }
    val secondReq = remember { FocusRequester() }
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(t("me_title"), color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
        val who = auth.user?.username
        Text(
            if (who.isNullOrBlank()) t("reco_guest_hint") else who,
            color = TvSpec.Dim,
            fontSize = fs(18f),
            maxLines = 2,
        )
        Spacer(Modifier.height(4.dp))
        MeHomeButton(
            text = t("me_account_info"),
            focusRequester = firstReq,
            attachContentRequester = contentRequester,
            modifier = Modifier.focusProperties {
                left = railRequester.orCancel()
                up = railRequester.orCancel()
                down = secondReq.orCancel()
            },
            onClick = onOpenAccount,
        )
        MeHomeButton(
            text = t("taste_quiz_title"),
            focusRequester = secondReq,
            modifier = Modifier.focusProperties {
                left = railRequester.orCancel()
                up = firstReq.orCancel()
            },
            onClick = onOpenTasteQuiz,
        )
    }
}

@Composable
private fun MeHomeButton(
    text: String,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    attachContentRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var mod = modifier
        .background(TvSpec.Card, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
        .border(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
        )
        .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
        .padding(horizontal = 24.dp, vertical = 14.dp)
    if (attachContentRequester != null) mod = mod.focusRequester(attachContentRequester)
    mod = mod.focusRequester(focusRequester)
        .onFocusChanged { focused = it.isFocused }
        .clickableTvRequester(onClick = onClick)
    Box(mod, contentAlignment = Alignment.Center) {
        Text(text, color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
    }
}
