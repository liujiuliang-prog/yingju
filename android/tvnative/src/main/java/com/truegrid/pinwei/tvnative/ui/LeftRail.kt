@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.truegrid.pinwei.tvnative.data.AuthState

/** 左边栏导航项（设计书 §11 v1.4：主页/趋势/发现/搜索/库/账户与帮助 六项） */
enum class RailTab(val labelKey: String, val icon: String) {
    Home("tab_home", "⌂"),
    Trend("tab_trend", "◈"),
    Discover("tab_discover", "◇"),
    Search("tab_search", "⌕"),
    Library("tab_library", "▤"),
    AccountHelp("tab_help", "◎"),  // FB-057：账户相关收进账户名弹出菜单，此栏聚焦「帮助」

    ;

    @Composable
    fun label(): String = t(labelKey)
}

/**
 * TV 竖排左边栏（设计书 §11 v1.4）：
 * - 顶部品牌标识 + 六个一级栏目
 * - 底部账户区：游客态「扫码登录 / 账号登录」；已登录显示头像+账号名，点击进入「我的」弹出菜单
 * - FB-056：字号按 10-foot 放大（导航 24sp / 账户 22sp / 品牌 30sp，栏宽 264dp）
 * - 独立 focusGroup + focusRestorer，D-pad 上下切项不丢焦点
 */
@Composable
fun LeftRail(
    currentTab: RailTab,
    auth: AuthState,
    onTab: (RailTab) -> Unit,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
    onLanguage: () -> Unit,
    onRailFocus: () -> Unit,
    railListRequester: FocusRequester,
    accountRequester: FocusRequester,
    contentRequester: FocusRequester? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(208.dp)
            .background(TvSpec.Panel)
            .border(width = 1.dp, color = TvSpec.Border, shape = RoundedCornerShape(0.dp))
            .padding(horizontal = 18.dp, vertical = TvSpec.SafeVertical)
            .focusGroup()
            .focusRestorer { railListRequester }
            .onFocusChanged { if (it.hasFocus) onRailFocus() },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 品牌标识
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
            Box(Modifier.size(18.dp).background(TvSpec.Accent, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(t("app_name"), color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
        }

        // 导航项
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RailTab.entries.forEachIndexed { index, tab ->
                RailNavItem(
                    tab = tab,
                    selected = currentTab == tab,
                    onClick = { onTab(tab) },
                    focusRequester = if (index == 0) railListRequester else null,
                    contentRequester = contentRequester,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        // T4：左栏语言切换入口，与「我的」设置中心语言项一致
        RailAccountButton(
            primary = false,
            icon = "文",
            label = t("setting_language"),
            sub = "",
            onClick = onLanguage,
            contentRequester = contentRequester,
        )

        // 底部账户区
        AccountRailSection(
            auth = auth,
            onScanLogin = onScanLogin,
            onPasswordLogin = onPasswordLogin,
            onAccount = onAccount,
            accountRequester = accountRequester,
            contentRequester = contentRequester,
        )
    }
}

@Composable
private fun RailNavItem(
    tab: RailTab,
    selected: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var mod = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(if (selected) TvSpec.Accent else if (focused) TvSpec.FocusBg else Color.Transparent)
        .border(
            width = if (focused) 2.dp else if (selected) 0.dp else 1.dp,
            color = if (focused) TvSpec.AccentLight else TvSpec.Border,
            shape = RoundedCornerShape(10.dp),
        )
        .scale(if (focused) 1.06f else 1f)
        // 显式跨栏：左边栏按 → 直接把焦点交给内容区首元素，形成稳定双向焦点闭环
        .focusProperties { right = contentRequester ?: FocusRequester.Default }
        .padding(horizontal = 16.dp, vertical = 12.dp)
        .focusable(true)
        .onFocusChanged { focused = it.isFocused }
        .clickable(onClick = onClick)
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Row(modifier = mod, verticalAlignment = Alignment.CenterVertically) {
        Text(tab.icon, color = if (selected) TvSpec.OnAccent else TvSpec.Accent, fontSize = fs(24f), modifier = Modifier.width(32.dp))
        Text(
            tab.label(),
            color = if (selected) TvSpec.OnAccent else if (focused) TvSpec.Text else TvSpec.Dim,
            fontSize = fs(24f),
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun AccountRailSection(
    auth: AuthState,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
    accountRequester: FocusRequester,
    contentRequester: FocusRequester? = null,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (TvSpec.isDark) Color(0xFF0D0F12) else TvSpec.Card)
            .border(1.dp, TvSpec.Border, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (auth.isLoggedIn && auth.user != null) {
            // D5/FB-047：默认头像占位符代替「◎」，只显示账号名，不显示内部 id
            // FB-057：点击账户名弹「我的」账户/设置菜单
            RailAccountButton(
                primary = true,
                avatar = true,
                label = auth.user!!.username,
                sub = "",
                onClick = onAccount,
                focusRequester = accountRequester,
                contentRequester = contentRequester,
            )
        } else {
            Text(t("login_to_sync"), color = TvSpec.Dim, fontSize = fs(16f), modifier = Modifier.padding(start = 4.dp))
            RailAccountButton(
                primary = true,
                icon = "▦",
                label = t("scan_login"),
                sub = t("scan_login_hint"),
                onClick = onScanLogin,
                focusRequester = accountRequester,
                contentRequester = contentRequester,
            )
            RailAccountButton(
                primary = false,
                icon = "⌨",
                label = t("password_login"),
                sub = "",
                onClick = onPasswordLogin,
                contentRequester = contentRequester,
            )
        }
        // FB-054/058：游客态也需要语言/字号/背景设置入口，统一放进「我的」设置菜单
        if (!auth.isLoggedIn) {
            RailAccountButton(
                primary = false,
                icon = "⚙",
                label = t("settings"),
                sub = "",
                onClick = onAccount,
                contentRequester = contentRequester,
            )
        }
    }
}

@Composable
private fun RailAccountButton(
    primary: Boolean,
    icon: String = "",
    label: String,
    sub: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    avatar: Boolean = false,
    contentRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var mod = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(if (primary) TvSpec.Accent else TvSpec.Card)
        .scale(if (focused) 1.06f else 1f)
        .border(width = if (focused) 2.dp else 0.dp, color = TvSpec.AccentLight, shape = RoundedCornerShape(10.dp))
        .focusProperties { right = contentRequester ?: FocusRequester.Default }
        .padding(horizontal = 12.dp, vertical = 10.dp)
        .focusable(true)
        .onFocusChanged { focused = it.isFocused }
        .clickable(onClick = onClick)
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Row(mod, verticalAlignment = Alignment.CenterVertically) {
        if (avatar) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(TvSpec.Border),
                contentAlignment = Alignment.Center,
            ) {
                Text("☺", color = TvSpec.OnAccent, fontSize = fs(22f))
            }
        } else {
            Text(icon, color = if (primary) TvSpec.OnAccent else TvSpec.Accent, fontSize = fs(22f), modifier = Modifier.width(32.dp))
        }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                label,
                color = if (primary) TvSpec.OnAccent else TvSpec.Text,
                fontSize = fs(22f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            if (sub.isNotBlank()) {
                Text(sub, color = if (primary) TvSpec.OnAccent.copy(alpha = 0.72f) else TvSpec.Dim, fontSize = fs(14f), maxLines = 1)
            }
        }
    }
}
