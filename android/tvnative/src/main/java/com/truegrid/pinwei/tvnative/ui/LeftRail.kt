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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.UserProfile

/** 左边栏导航项（设计书 §11 v1.4：主页/趋势/发现/搜索/库/账户与帮助 六项） */
enum class RailTab(val label: String, val icon: String) {
    Home("主页", "⌂"),
    Trend("趋势", "◈"),
    Discover("发现", "◇"),
    Search("搜索", "⌕"),
    Library("库", "▤"),
    AccountHelp("账户与帮助", "◎"),
}

/**
 * TV 竖排左边栏（设计书 §11 v1.4）：
 * - 顶部品牌标识 + 六个一级栏目（主页/趋势/发现/搜索/库/账户与帮助）
 * - 底部账户区：游客态显示「扫码登录 / 账号登录」入口；已登录显示用户名+会员号
 * - 独立 focusGroup + focusRestorer，D-pad 上下切项不丢焦点
 */
@Composable
fun LeftRail(
    currentTab: RailTab,
    auth: AuthState,
    onTab: (RailTab) -> Unit,
    onScanLogin: () -> Unit,
    onRemoteInput: () -> Unit,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
    railListRequester: FocusRequester,
    accountRequester: FocusRequester,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(232.dp)
            .background(TvSpec.Panel)
            .border(
                width = 1.dp,
                color = Color(0xFF2A3140),
                shape = RoundedCornerShape(0.dp),
            )
            .padding(horizontal = 16.dp, vertical = TvSpec.SafeVertical)
            .focusGroup()
            .focusRestorer { railListRequester },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 品牌标识
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
            Box(Modifier.size(16.dp).background(TvSpec.Accent, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text("品味", color = TvSpec.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }

        // 导航项
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RailTab.entries.forEachIndexed { index, tab ->
                RailNavItem(
                    tab = tab,
                    selected = currentTab == tab,
                    onClick = { onTab(tab) },
                    focusRequester = if (index == 0) railListRequester else null,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        // 底部账户区
        AccountRailSection(
            auth = auth,
            onScanLogin = onScanLogin,
            onRemoteInput = onRemoteInput,
            onPasswordLogin = onPasswordLogin,
            onAccount = onAccount,
            accountRequester = accountRequester,
        )
    }
}

@Composable
private fun RailNavItem(
    tab: RailTab,
    selected: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var mod = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(if (selected) TvSpec.Accent else if (focused) Color(0xFF26303F) else Color.Transparent)
        .then(
            if (selected || focused) Modifier else Modifier.border(1.dp, Color(0xFF2A3140), RoundedCornerShape(10.dp))
        )
        .scale(if (focused) 1.04f else 1f)
        .padding(horizontal = 16.dp, vertical = 12.dp)
        .focusable(true)
        .onFocusChanged { focused = it.isFocused }
        .clickable(onClick = onClick)
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Row(modifier = mod, verticalAlignment = Alignment.CenterVertically) {
        Text(tab.icon, color = if (selected) TvSpec.Bg else TvSpec.Accent, fontSize = 22.sp, modifier = Modifier.width(28.dp))
        Text(
            tab.label,
            color = if (selected) TvSpec.Bg else if (focused) TvSpec.Text else TvSpec.Dim,
            fontSize = 20.sp,
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun AccountRailSection(
    auth: AuthState,
    onScanLogin: () -> Unit,
    onRemoteInput: () -> Unit,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
    accountRequester: FocusRequester,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0D0F12))
            .border(1.dp, Color(0xFF2A3140), RoundedCornerShape(12.dp))
            .padding(12.dp)
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (auth.isLoggedIn && auth.user != null) {
            // 已登录：显示用户名，点击进入账户菜单
            RailAccountButton(
                primary = true,
                icon = "◎",
                label = auth.user!!.username,
                sub = auth.user!!.autoId.ifBlank { "已登录" },
                onClick = onAccount,
                focusRequester = accountRequester,
            )
            // v2.16.0：远程录入——手机扫码后遥控搜片，电视实时跟随
            RailAccountButton(
                primary = false,
                icon = "⌕",
                label = "手机遥控搜片",
                sub = "扫码后用手机输入，电视跟着搜",
                onClick = onRemoteInput,
            )
        } else {
            // 游客态：扫码登录（主）+ 账号密码（保底）
            Text("登录以同步标记", color = TvSpec.Dim, fontSize = 16.sp, modifier = Modifier.padding(start = 4.dp))
            RailAccountButton(
                primary = true,
                icon = "▦",
                label = "扫码登录",
                sub = "手机版品味 App 扫一扫",   // CR-001：文案明确化
                onClick = onScanLogin,
                focusRequester = accountRequester,
            )
            RailAccountButton(
                primary = false,
                icon = "⌨",
                label = "账号登录",              // BUG-004：原误写「账号密码」
                sub = "键盘/鼠标输入账密",
                onClick = onPasswordLogin,
            )
        }
    }
}

@Composable
private fun RailAccountButton(
    primary: Boolean,
    icon: String,
    label: String,
    sub: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var mod = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(if (primary) TvSpec.Accent else Color(0xFF1A1E25))
        .scale(if (focused) 1.04f else 1f)
        .border(width = if (focused) 2.dp else 0.dp, color = TvSpec.AccentLight, shape = RoundedCornerShape(10.dp))
        .padding(horizontal = 12.dp, vertical = 10.dp)
        .focusable(true)
        .onFocusChanged { focused = it.isFocused }
        .clickable(onClick = onClick)
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Row(mod, verticalAlignment = Alignment.CenterVertically) {
        Text(icon, color = if (primary) TvSpec.Bg else TvSpec.Accent, fontSize = 20.sp, modifier = Modifier.width(28.dp))
        Column {
            Text(
                label,
                color = if (primary) TvSpec.Bg else TvSpec.Text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(sub, color = if (primary) Color(0xFF4A3A18) else TvSpec.Dim, fontSize = 14.sp, maxLines = 1)
        }
    }
}
