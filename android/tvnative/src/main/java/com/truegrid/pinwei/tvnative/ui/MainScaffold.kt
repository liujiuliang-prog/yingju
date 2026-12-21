@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 主框架（设计书 §2.1）：竖排左边栏 + 右侧内容区。
 * - 左边栏五个一级栏目（主页/发现/搜索/库/账户与帮助）；内容区按 RailTab 切换。
 * - 主页/发现/搜索/库/榜单均为完整页；账户与帮助复用账户菜单+帮助入口。
 */
@Composable
fun MainScaffold(
    vm: MainViewModel,
    currentTab: RailTab,
    onTab: (RailTab) -> Unit,
    onOpenDetail: (WorkItem) -> Unit,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
) {
    val auth by vm.auth.collectAsState()
    val railListRequester = remember { FocusRequester() }
    val accountRequester = remember { FocusRequester() }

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
        )

        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (currentTab) {
                RailTab.Home -> HomeScreen(vm = vm, onOpenDetail = onOpenDetail)
                RailTab.Discover -> DiscoverScreen(vm = vm, onOpenDetail = onOpenDetail)
                RailTab.Search -> SearchScreen(vm = vm, onOpenDetail = onOpenDetail)
                RailTab.Library -> LibraryScreen(vm = vm, auth = auth, onOpenDetail = onOpenDetail, onScanLogin = onScanLogin, onPasswordLogin = onPasswordLogin)
                RailTab.AccountHelp -> AccountHelpScreen(
                    vm = vm, auth = auth,
                    onScanLogin = onScanLogin, onPasswordLogin = onPasswordLogin, onAccount = onAccount,
                )
            }
        }
    }
}
