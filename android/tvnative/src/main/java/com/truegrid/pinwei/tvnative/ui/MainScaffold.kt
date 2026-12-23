@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 主框架（设计书 §11 v1.4）：竖排左边栏 + 右侧内容区。
 * - 左边栏六个一级栏目（主页/趋势/发现/搜索/库/账户与帮助）；内容区按 RailTab 切换。
 * - 主页=推荐流；趋势=二级菜单栏选栏目+热播/榜单；发现/搜索/库均为完整页；
 *   账户与帮助=左对齐手风琴（D4）。
 * - D6：railListRequester 下传各内容页最左元素（← 进左侧栏），
 *   contentRequester 供左边栏按 → 回内容区，形成双向焦点闭环。
 */
@Composable
fun MainScaffold(
    vm: MainViewModel,
    currentTab: RailTab,
    onTab: (RailTab) -> Unit,
    onOpenDetail: (WorkItem) -> Unit,
    onOpenPerson: (String, String) -> Unit,
    onOpenInfo: (InfoKind) -> Unit,
    onScanLogin: () -> Unit,
    onRemoteInput: () -> Unit,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
) {
    val auth by vm.auth.collectAsState()
    val railListRequester = remember { FocusRequester() }
    val accountRequester = remember { FocusRequester() }
    val contentRequester = remember { FocusRequester() }

    Row(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        LeftRail(
            currentTab = currentTab,
            auth = auth,
            onTab = onTab,
            onScanLogin = onScanLogin,
            onPasswordLogin = onPasswordLogin,
            onAccount = onAccount,
            railListRequester = railListRequester,
            accountRequester = accountRequester,
            contentRequester = contentRequester,
        )

        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (currentTab) {
                RailTab.Home -> HomeScreen(
                    vm = vm, onOpenDetail = onOpenDetail,
                    railRequester = railListRequester, contentRequester = contentRequester,
                )
                RailTab.Trend -> TrendScreen(
                    vm = vm, onOpenDetail = onOpenDetail, railRequester = railListRequester,
                    contentRequester = contentRequester,
                )
                RailTab.Discover -> DiscoverScreen(
                    vm = vm, onOpenDetail = onOpenDetail, railRequester = railListRequester,
                    contentRequester = contentRequester,
                )
                RailTab.Search -> SearchScreen(
                    vm = vm, onOpenDetail = onOpenDetail, onOpenPerson = onOpenPerson,
                    onRemoteInput = onRemoteInput, auth = auth, railRequester = railListRequester,
                    contentRequester = contentRequester,
                )
                RailTab.Library -> LibraryScreen(
                    vm = vm, auth = auth, onOpenDetail = onOpenDetail,
                    onScanLogin = onScanLogin, onPasswordLogin = onPasswordLogin,
                    railRequester = railListRequester, contentRequester = contentRequester,
                )
                RailTab.AccountHelp -> AccountHelpScreen(
                    vm = vm, auth = auth,
                    onPasswordLogin = onPasswordLogin, onAccount = onAccount,
                    onOpenInfo = onOpenInfo, railRequester = railListRequester,
                    contentRequester = contentRequester,
                )
            }
        }
    }
}
