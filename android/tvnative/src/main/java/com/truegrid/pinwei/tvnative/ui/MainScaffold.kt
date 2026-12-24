@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 主框架（R21 栏目对齐 + R20/R23 焦点链路重做）：
 * - 左栏 5 项（趋势/筛选/推荐/库/我的），与手机底栏项、文字、顺序、功能完全一致；
 * - 搜索功能收进内容区顶栏入口（始终存在、始终 attach contentRequester、可 D-pad 聚焦）；
 * - 左栏 → 顶栏搜索入口、顶栏 ← 左栏当前选中项，双向焦点闭环稳定无悬空 requester；
 * - 内容区各页最左元素 ← 回左栏，不使用 focusRestorer 抢占焦点目标。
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
    onOpenSearch: () -> Unit,
) {
    val auth by vm.auth.collectAsState()
    val railRequester = remember { FocusRequester() }
    val contentRequester = remember { FocusRequester() }

    Row(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        Box(Modifier.width(112.dp).fillMaxHeight()) {
            LeftRail(
                currentTab = currentTab,
                onTab = onTab,
                railRequester = railRequester,
                contentRequester = contentRequester,
            )
        }

        Column(Modifier.weight(1f).fillMaxHeight()) {
            // 内容区顶栏：搜索入口常驻，保证 contentRequester 永远已 attach，且 D-pad 可聚焦
            RailTopBar(
                contentRequester = contentRequester,
                railRequester = railRequester,
                onOpenSearch = onOpenSearch,
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (currentTab) {
                    RailTab.Recommend -> RecommendScreen(
                        vm = vm, onOpenDetail = onOpenDetail,
                        railRequester = railRequester,
                    )
                    RailTab.Trend -> TrendScreen(
                        vm = vm, onOpenDetail = onOpenDetail, railRequester = railRequester,
                    )
                    RailTab.Discover -> DiscoverScreen(
                        vm = vm, onOpenDetail = onOpenDetail, railRequester = railRequester,
                    )
                    RailTab.Library -> LibraryScreen(
                        vm = vm, auth = auth, onOpenDetail = onOpenDetail,
                        onScanLogin = {}, onPasswordLogin = {},
                        onOpenPerson = onOpenPerson,
                        railRequester = railRequester,
                    )
                    RailTab.AccountHelp -> Column(Modifier.fillMaxSize()) {}
                }
            }
        }
    }
}

/** 内容区顶栏：搜索入口 + 当前栏目名，与左栏形成确定性双向焦点闭环 */
@Composable
private fun RailTopBar(
    contentRequester: FocusRequester,
    railRequester: FocusRequester,
    onOpenSearch: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) TvSpec.AccentLight else TvSpec.Border,
                    shape = RoundedCornerShape(999.dp),
                )
                .scale(if (focused) 1.06f else 1f)
                .focusProperties { left = railRequester }
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .focusRequester(contentRequester)
                .focusable(true)
                .onFocusChanged { focused = it.isFocused }
                .clickable(onClick = onOpenSearch),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("⌕", color = if (focused) TvSpec.AccentLight else TvSpec.Accent, fontSize = fs(24f))
            Spacer(Modifier.width(10.dp))
            Text(
                t("tab_search"),
                color = if (focused) TvSpec.AccentLight else TvSpec.Dim,
                fontSize = fs(18f),
                fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}
