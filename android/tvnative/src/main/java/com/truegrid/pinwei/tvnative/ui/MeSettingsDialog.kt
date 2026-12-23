package com.truegrid.pinwei.tvnative.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel

/**
 * 「我的」弹出菜单（FB-057 弹出菜单 + FB-058 设置中心）：
 * - 点击左边栏账户名称弹出，账户相关与设置聚合一页，不跳转独立页面。
 * - 界面语言（五语 + 跟随系统，缺省系统语言）、字体大小（三档）、背景颜色（深色/浅色，缺省深色）。
 * - 语言切换后即时重载首页数据，使后端 lang 生效。
 * - 已登录含账号信息、修改密码、自动检查更新、退出登录。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeSettingsDialog(
    vm: MainViewModel,
    auth: AuthState,
    autoCheck: Boolean,
    onDismiss: () -> Unit,
    onChangePassword: () -> Unit,
) {
    val langCode by vm.uiLangCode.collectAsState()
    val fontSizeKey by vm.fontSizeKey.collectAsState()
    val themeKey by vm.themeModeKey.collectAsState()
    val lang = UiLang.fromCode(langCode) ?: UiLang.detectSystemLang()
    val fontSize = FontSize.fromKey(fontSizeKey)
    val themeMode = ThemeMode.fromKey(themeKey)
    var confirmLogout by remember { mutableStateOf(false) }

    BackHandler(onBack = onDismiss)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(min = 1080.dp)
                .heightIn(max = 860.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(TvSpec.Panel)
                .border(1.dp, TvSpec.Border, RoundedCornerShape(16.dp))
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 标题 + 账号信息
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (auth.isLoggedIn && auth.user != null) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(44.dp).clip(CircleShape).background(TvSpec.Border),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("☺", color = TvSpec.OnAccent, fontSize = fs(26f))
                    }
                    Spacer(Modifier.padding(horizontal = 8.dp))
                }
                Column {
                    Text(t("me_title"), color = TvSpec.AccentLight, fontSize = fs(30f), fontWeight = FontWeight.Bold)
                    if (auth.isLoggedIn && auth.user != null) {
                        Text(auth.user!!.username, color = TvSpec.Text, fontSize = fs(20f))
                    }
                }
            }

            // 界面语言（五语 + 跟随系统）
            Text(t("setting_language"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
            val langOptions = listOf<Pair<String?, String>>(null to t("follow_system")) +
                UiLang.entries.map { it.code to it.label }
            OptionRow(
                options = langOptions.map { (code, label) -> label to (langCode == code) },
                onSelect = { idx ->
                    val code = langOptions[idx].first
                    vm.setUiLang(code)
                    vm.loadHome()   // 切换语言后重载内容，使后端 lang 生效
                },
            )

            // 字体大小：选项自身按各自档位字号渲染，选「大/特大」立即看到对应字号效果
            Text(t("setting_font_size"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
            OptionRow(
                options = FontSize.entries.map { it.key to I18n.fontSizeLabel(lang, it) }
                    .map { (key, label) -> label to (fontSize.key == key) },
                onSelect = { idx -> vm.setFontSize(FontSize.entries[idx].key) },
                labelScale = { idx -> FontSize.entries[idx].scale },
            )

            // 背景颜色
            Text(t("setting_theme"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
            OptionRow(
                options = ThemeMode.entries.map { it.key to I18n.themeLabel(lang, it) }
                    .map { (key, label) -> label to (themeMode.key == key) },
                onSelect = { idx -> vm.setThemeMode(ThemeMode.entries[idx].key) },
            )

            // 账户相关（已登录）
            if (auth.isLoggedIn) {
                Spacer(Modifier.height(4.dp))
                Text(t("account_security"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MenuChip(t("change_password"), onClick = onChangePassword)
                    MenuChip(
                        if (confirmLogout) t("confirm_logout") else t("logout"),
                        primary = confirmLogout,
                        onClick = {
                            if (confirmLogout) { vm.logout(); confirmLogout = false }
                            else confirmLogout = true
                        },
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            MenuChip(t("back"), primary = true, onClick = onDismiss)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptionRow(
    options: List<Pair<String, Boolean>>,
    onSelect: (Int) -> Unit,
    labelScale: ((Int) -> Float)? = null,
) {
    // FlowRow 自动换行，避免语言选项横排挤压导致日语竖排、韩文被挤出屏幕
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEachIndexed { idx, (label, selected) ->
            // FB-060：选项字号放大到 22sp（10-foot 正文下限），字号档位预览按各档倍数等比放大
            val sp = if (labelScale != null) (22f * labelScale.invoke(idx)).sp else fs(22f)
            MenuChip(label, selected = selected, fontSp = sp, onClick = { onSelect(idx) })
        }
    }
}

@Composable
private fun MenuChip(
    label: String,
    selected: Boolean = false,
    primary: Boolean = false,
    fontSp: androidx.compose.ui.unit.TextUnit = fs(22f),
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg = when {
        selected || primary -> TvSpec.Accent
        focused -> TvSpec.FocusBg
        else -> TvSpec.Card
    }
    val fg = if (selected || primary) TvSpec.OnAccent else TvSpec.Text
    Text(
        label,
        color = fg,
        fontSize = fontSp,
        // FB-060：长文案（如语言名）允许换行显示，最多两行，超出省略，避免被裁切
        maxLines = 2,
        softWrap = true,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        fontWeight = if (selected || primary || focused) FontWeight.Bold else FontWeight.Medium,
        modifier = Modifier
            .widthIn(max = 300.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, if (focused || selected) TvSpec.AccentLight else TvSpec.Border, RoundedCornerShape(999.dp))
            .scale(if (focused) 1.05f else 1f)
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
    )
}
