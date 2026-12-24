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
import androidx.compose.foundation.layout.size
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
import androidx.compose.foundation.Canvas
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 主框架（R21 栏目对齐 + R49 搜索进左栏 + R20/R23 焦点链路重做）：
 * - 左栏 6 项（趋势/筛选/推荐/库/我的/搜索），前 5 项与手机底栏同序同名；
 * - 搜索入口为左栏第 6 项，点击/焦点移入即打开搜索页；
 * - 内容区顶栏仅保留二维码图标（始终 attach contentRequester、可 D-pad 聚焦）；
 * - 左栏 → 顶栏二维码、顶栏 ← 左栏当前选中项，双向焦点闭环稳定无悬空 requester；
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
    onOpenRemoteInput: () -> Unit,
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
                onOpenRemoteInput = onOpenRemoteInput,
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
                    RailTab.Search -> SearchScreen(
                        vm = vm,
                        onOpenDetail = onOpenDetail,
                        onOpenPerson = onOpenPerson,
                        onRemoteInput = onOpenRemoteInput,
                        auth = auth,
                        railRequester = railRequester,
                    )
                }
            }
        }
    }
}

/** 内容区顶栏：仅保留二维码图标（R49 搜索已进左栏），始终 attach contentRequester 保证焦点闭环 */
@Composable
private fun RailTopBar(
    contentRequester: FocusRequester,
    railRequester: FocusRequester,
    onOpenRemoteInput: () -> Unit,
) {
    var qrFocused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // §2 / R49：二维码图标常驻顶栏，点击展开手机写字板二维码（D-pad 可聚焦）
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(if (qrFocused) TvSpec.FocusBg else TvSpec.Card)
                .border(
                    width = if (qrFocused) 2.dp else 1.dp,
                    color = if (qrFocused) TvSpec.FocusOutline else TvSpec.Border,
                    shape = RoundedCornerShape(12.dp),
                )
                .graphicsLayer { val s = if (qrFocused) 1.06f else 1f; scaleX = s; scaleY = s }
                .focusProperties { left = railRequester; right = FocusRequester.Cancel }
                .padding(10.dp)
                .testTag("topbar_qr")
                .focusRequester(contentRequester)
                .onFocusChanged { qrFocused = it.isFocused }
                .clickable(onClick = onOpenRemoteInput),
            contentAlignment = Alignment.Center,
        ) {
            val qrColor = if (qrFocused) TvSpec.FocusText else TvSpec.Accent
            Canvas(Modifier.size(28.dp)) {
                val c = qrColor
                val st = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                val w = size.width; val h = size.height
                // 三个定位角 + 中心点，线性二维码图标（无外部素材）
                fun corner(x: Float, y: Float) {
                    drawRect(c, topLeft = Offset(x, y), size = androidx.compose.ui.geometry.Size(w * 0.28f, h * 0.28f), style = st)
                    drawRect(c, topLeft = Offset(x + w * 0.08f, y + h * 0.08f), size = androidx.compose.ui.geometry.Size(w * 0.12f, h * 0.12f))
                }
                corner(0f, 0f); corner(w * 0.72f, 0f); corner(0f, h * 0.72f)
                drawCircle(c, radius = 2.dp.toPx(), center = Offset(w * 0.62f, h * 0.62f))
                drawCircle(c, radius = 2.dp.toPx(), center = Offset(w * 0.80f, h * 0.80f))
            }
        }
    }
}
