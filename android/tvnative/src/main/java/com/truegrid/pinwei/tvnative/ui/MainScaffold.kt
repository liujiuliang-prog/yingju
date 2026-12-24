@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 主框架（R19 定稿）：极窄图标+文字左栏（112dp，不隐藏）+ 右侧内容区。
 * - 左栏六项（主页/趋势/筛选/搜索/库/我的），语言入口已取消（归「我的→设置」）
 * - 内容区最左元素按 ← 显式跳到 railListRequester，左栏按 → 进内容区，双向焦点闭环
 * - 左栏收窄后内容区获得更多宽度，结果行按 4~6 部分行
 */
@OptIn(ExperimentalLayoutApi::class)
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
    onOpenMe: () -> Unit,
) {
    val auth by vm.auth.collectAsState()
    val railListRequester = remember { FocusRequester() }
    val accountRequester = remember { FocusRequester() }
    val contentRequester = remember { FocusRequester() }

    Row(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        Box(Modifier.width(112.dp).fillMaxHeight()) {
            LeftRail(
                currentTab = currentTab,
                auth = auth,
                onTab = onTab,
                onScanLogin = onScanLogin,
                onPasswordLogin = onPasswordLogin,
                onAccount = onOpenMe,
                onRailFocus = {},
                railListRequester = railListRequester,
                accountRequester = accountRequester,
                contentRequester = contentRequester,
            )
        }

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
                    onOpenPerson = onOpenPerson,
                    railRequester = railListRequester, contentRequester = contentRequester,
                )
                RailTab.AccountHelp -> Column(Modifier.fillMaxSize()) {}
            }
        }
    }
}
