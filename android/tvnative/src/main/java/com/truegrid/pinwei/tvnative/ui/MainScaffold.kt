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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch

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
    /** 2.62-3：嵌入 Home 的「我的」9 项内仍需可达的覆盖层入口 */
    onChangePassword: () -> Unit = {},
    /** R81/R82：覆盖层 pop 还焦窗口内暂停「左栏移焦即切栏」，防止 Compose 兜底焦点误切回「趋势」 */
    railSwitchEnabled: Boolean = true,
    /** R81：全局覆盖层/弹窗活跃时，禁用「我的」L2→L1 的 BACK 拦截（让上层先 pop/弹窗先关） */
    backGuardActive: Boolean = false,
) {
    val auth by vm.auth.collectAsState()
    val scope = rememberCoroutineScope()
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
                // 2.59-1：焦点移入任意栏目（含「我的」）一律只切右侧内容，绝不 push 覆盖层；
                // R82：还焦窗口内忽略兜底焦点触发的切栏，避免从覆盖层返回时被带到「趋势」
                onTab = { tab -> if (railSwitchEnabled) onTab(tab) },
                onConfirm = { tab ->
                    // 2.62-3：左栏「我的」OK 直接聚焦右侧 9 项首项（仍不 push 覆盖层）；
                    // 其余栏目 OK 保持仅确认栏目。
                    if (tab == RailTab.AccountHelp) {
                        anchorStore.rememberAnchor(contentRequester)
                        scope.launch {
                            // R78：只在真正拿到焦点前重试，拿到即停，避免吞掉用户紧随其后的方向键
                            anchorFocus(
                                contentRequester,
                                isFocused = { anchorStore.focusedRequester === contentRequester },
                                attempts = 12,
                                intervalMs = 32L,
                            )
                        }
                    }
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
                // 2.62-3：「我的」移焦即切右侧直接呈现 MeScreen 本体（固定 9 项 + 偏好测试入口），
                // 删除 MeHomeContent 两按钮摘要页；左栏 OK 仅确认栏目，不再 push 覆盖层。
                RailTab.AccountHelp -> MeScreen(
                    vm = vm,
                    auth = auth,
                    onBack = {},
                    onChangePassword = onChangePassword,
                    onOpenInfo = onOpenInfo,
                    onScanLogin = onScanLogin,
                    onPasswordLogin = onPasswordLogin,
                    onOpenTasteQuiz = onOpenTasteQuiz,
                    embeddedInHome = true,
                    railRequester = railRequester,
                    contentRequester = contentRequester,
                    backGuardActive = backGuardActive,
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

