@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem

/**
 * 主框架（设计书 §11 v1.4；T1/T4/T8 2026-12-23 更新）：竖排左边栏 + 右侧内容区。
 * - 左边栏六个一级栏目（主页/趋势/筛选/搜索/库/账户与帮助），收窄为 208dp；
 * - T8 SmartTube 式联动：焦点进入右侧内容区时左栏自动隐藏，焦点回到左栏时自动展开；
 *   内容区各页最左元素按 ← 显式跳到 railListRequester，形成稳定双向焦点闭环（T1）；
 * - T4：左栏常驻语言切换入口，与「我的」设置中心语言项一致。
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
    onAccount: () -> Unit,
) {
    val auth by vm.auth.collectAsState()
    val langCode by vm.uiLangCode.collectAsState()
    val railListRequester = remember { FocusRequester() }
    val accountRequester = remember { FocusRequester() }
    val contentRequester = remember { FocusRequester() }
    var railCollapsed by remember { mutableStateOf(false) }
    var showLangDialog by remember { mutableStateOf(false) }
    val railWidth by animateDpAsState(
        targetValue = if (railCollapsed) 0.dp else 208.dp,
        animationSpec = tween(200),
        label = "railWidth",
    )

    Row(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        Box(
            Modifier
                .width(railWidth)
                .fillMaxHeight()
                .graphicsLayer { alpha = if (railCollapsed) 0f else 1f },
        ) {
            LeftRail(
                currentTab = currentTab,
                auth = auth,
                onTab = onTab,
                onScanLogin = onScanLogin,
                onPasswordLogin = onPasswordLogin,
                onAccount = onAccount,
                onLanguage = { showLangDialog = true },
                onRailFocus = { railCollapsed = false },
                railListRequester = railListRequester,
                accountRequester = accountRequester,
                contentRequester = contentRequester,
            )
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .onFocusChanged { if (it.hasFocus) railCollapsed = true },
        ) {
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
                RailTab.AccountHelp -> AccountHelpScreen(
                    vm = vm, auth = auth,
                    onPasswordLogin = onPasswordLogin, onAccount = onAccount,
                    onOpenInfo = onOpenInfo, railRequester = railListRequester,
                    contentRequester = contentRequester,
                )
            }
        }
    }

    if (showLangDialog) {
        LanguagePickerDialog(
            currentCode = langCode,
            onSelect = { code ->
                vm.setUiLang(code)
                vm.loadHome()
                showLangDialog = false
            },
            onDismiss = { showLangDialog = false },
        )
    }
}

/** T4：左栏语言切换弹窗，与「我的」设置中心语言项同源（五语 + 跟随系统） */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguagePickerDialog(
    currentCode: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf<Pair<String?, String>>(null to t("follow_system")) +
        UiLang.entries.map { it.code to it.label }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(min = 720.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(TvSpec.Panel)
                .border(1.dp, TvSpec.Border, RoundedCornerShape(16.dp))
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(t("setting_language"), color = TvSpec.AccentLight, fontSize = fs(28f), fontWeight = FontWeight.Bold)
            androidx.compose.foundation.layout.Spacer(Modifier.padding(vertical = 8.dp))
            FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                options.forEach { (code, label) ->
                    var focused by remember { mutableStateOf(false) }
                    val selected = currentCode == code
                    Text(
                        label,
                        color = if (selected) TvSpec.OnAccent else TvSpec.Text,
                        fontSize = fs(22f),
                        fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 2,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .widthIn(max = 280.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) TvSpec.Accent else if (focused) TvSpec.FocusBg else TvSpec.Card)
                            .border(1.dp, if (focused || selected) TvSpec.AccentLight else TvSpec.Border, RoundedCornerShape(999.dp))
                            .scale(if (focused) 1.06f else 1f)
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                            .focusable(true)
                            .onFocusChanged { focused = it.isFocused }
                            .clickable { onSelect(code) },
                    )
                }
            }
        }
    }
}
