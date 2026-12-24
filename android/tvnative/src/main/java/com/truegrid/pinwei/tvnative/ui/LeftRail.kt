@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.truegrid.pinwei.tvnative.data.AuthState

/**
 * 左边栏导航项（R19：极窄图标+文字栏，栏目沿用现有六项）。
 * AccountHelp 收敛为「我的」，与双端「我的」固定模板一致。
 */
enum class RailTab(val labelKey: String, val glyph: String) {
    Home("tab_home", "home"),
    Trend("tab_trend", "trend"),
    Discover("tab_discover", "filter"),
    Search("tab_search", "search"),
    Library("tab_library", "library"),
    AccountHelp("tab_me", "me"),

    ;

    @Composable
    fun label(): String = t(labelKey)
}

/**
 * R19：TV 左栏参考 Stremio 极窄竖栏重构（10-foot 转译）：
 * - 宽 112dp（1920×1080 基准含 5% overscan；规范 96–120dp）
 * - 顶部品牌菱形 logo + 小字；每项图标 36dp 在上 + 文字 17sp 在下，垂直居中
 * - 项间距均匀（28dp），选中/焦点态图标高亮（品牌蓝）+ 文字高亮 + 清晰焦点环
 * - 背景与内容区融合、无粗竖线；不隐藏、不设语言入口（语言归「我的→设置」）
 */
@Composable
fun LeftRail(
    currentTab: RailTab,
    auth: AuthState,
    onTab: (RailTab) -> Unit,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    onAccount: () -> Unit,
    onRailFocus: () -> Unit,
    railListRequester: FocusRequester,
    accountRequester: FocusRequester,
    contentRequester: FocusRequester? = null,
) {
    // DrawScope 内不可调用 @Composable 的 TvSpec 属性，先在外层解析
    val accent = TvSpec.Accent
    val accentLight = TvSpec.AccentLight
    val bg = TvSpec.Bg
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(112.dp)
            .background(bg)
            .padding(vertical = TvSpec.SafeVertical, horizontal = 8.dp)
            .focusGroup()
            .focusRestorer { railListRequester }
            .onFocusChanged { if (it.hasFocus) onRailFocus() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        // 顶部品牌标识：菱形 logo + 小字（与 Stremio 样式呼应，不使用其品牌资产）
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(36.dp)) {
                val p = Path().apply {
                    moveTo(size.width / 2, 2f)
                    lineTo(size.width - 2f, size.height / 2)
                    lineTo(size.width / 2, size.height - 2f)
                    lineTo(2f, size.height / 2)
                    close()
                }
                drawPath(p, accent)
                drawPath(p, bg, style = Stroke(width = 3.dp.toPx()))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                t("app_name"),
                color = accentLight,
                fontSize = fs(16f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }

        // 导航项：图标在上 + 文字在下
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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

        // 底部账户区：极窄图标+文字，不展示长账号名
        RailAccountButton(
            icon = if (auth.isLoggedIn) "me" else "login",
            label = if (auth.isLoggedIn) t("tab_me") else t("scan_login_short"),
            selected = false,
            onClick = if (auth.isLoggedIn) onAccount else onScanLogin,
            focusRequester = accountRequester,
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
    val active = selected || focused
    var mod = Modifier
        .width(96.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(if (focused) TvSpec.FocusBg else Color.Transparent)
        .border(
            width = if (focused) 2.dp else 0.dp,
            color = TvSpec.AccentLight,
            shape = RoundedCornerShape(14.dp),
        )
        .scale(if (focused) 1.06f else 1f)
        // 显式跨栏：左边栏按 → 直接把焦点交给内容区首元素，形成稳定双向焦点闭环
        .focusProperties { right = contentRequester ?: FocusRequester.Default }
        .padding(vertical = 10.dp, horizontal = 4.dp)
        .focusable(true)
        .onFocusChanged { focused = it.isFocused }
        .clickable(onClick = onClick)
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Column(
        modifier = mod,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RailGlyph(tab.glyph, if (active) TvSpec.Accent else TvSpec.Dim)
        Text(
            tab.label(),
            color = if (active) TvSpec.AccentLight else TvSpec.Dim,
            fontSize = fs(17f),
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RailAccountButton(
    icon: String,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val active = selected || focused
    var mod = Modifier
        .width(96.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(if (focused) TvSpec.FocusBg else Color.Transparent)
        .border(if (focused) 2.dp else 0.dp, TvSpec.AccentLight, RoundedCornerShape(14.dp))
        .scale(if (focused) 1.06f else 1f)
        .focusProperties { right = contentRequester ?: FocusRequester.Default }
        .padding(vertical = 10.dp, horizontal = 4.dp)
        .focusable(true)
        .onFocusChanged { focused = it.isFocused }
        .clickable(onClick = onClick)
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Column(
        modifier = mod,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RailGlyph(icon, if (active) TvSpec.Accent else TvSpec.Dim)
        Text(
            label,
            color = if (active) TvSpec.AccentLight else TvSpec.Dim,
            fontSize = fs(16f),
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** 极简线性图标（36dp，描边 3dp），避免引入 icons-extended 依赖，风格统一、无版权素材 */
@Composable
private fun RailGlyph(kind: String, color: Color) {
    Canvas(Modifier.size(36.dp)) {
        val stroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
        val w = size.width
        val h = size.height
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, Offset(x1, y1), Offset(x2, y2), stroke.width, StrokeCap.Round)
        when (kind) {
            "home" -> {
                val p = Path().apply {
                    moveTo(w * 0.16f, h * 0.48f)
                    lineTo(w * 0.5f, h * 0.16f)
                    lineTo(w * 0.84f, h * 0.48f)
                    lineTo(w * 0.84f, h * 0.84f)
                    lineTo(w * 0.16f, h * 0.84f)
                    close()
                }
                drawPath(p, color, style = stroke)
                line(w * 0.40f, h * 0.84f, w * 0.40f, h * 0.60f)
                line(w * 0.60f, h * 0.84f, w * 0.60f, h * 0.60f)
            }
            "trend" -> {
                line(w * 0.14f, h * 0.84f, w * 0.86f, h * 0.84f)
                line(w * 0.18f, h * 0.64f, w * 0.42f, h * 0.44f)
                line(w * 0.42f, h * 0.44f, w * 0.60f, h * 0.56f)
                line(w * 0.60f, h * 0.56f, w * 0.84f, h * 0.22f)
                line(w * 0.68f, h * 0.22f, w * 0.84f, h * 0.22f)
                line(w * 0.84f, h * 0.22f, w * 0.84f, h * 0.38f)
            }
            "filter" -> {
                val p = Path().apply {
                    moveTo(w * 0.14f, h * 0.22f)
                    lineTo(w * 0.86f, h * 0.22f)
                    lineTo(w * 0.60f, h * 0.54f)
                    lineTo(w * 0.60f, h * 0.84f)
                    lineTo(w * 0.40f, h * 0.72f)
                    lineTo(w * 0.40f, h * 0.54f)
                    close()
                }
                drawPath(p, color, style = stroke)
            }
            "search" -> {
                drawCircle(color, radius = w * 0.26f, center = Offset(w * 0.44f, h * 0.44f), style = stroke)
                line(w * 0.63f, h * 0.63f, w * 0.86f, h * 0.86f)
            }
            "library" -> {
                drawRect(color, topLeft = Offset(w * 0.16f, h * 0.22f), size = Size(w * 0.20f, h * 0.60f), style = stroke)
                drawRect(color, topLeft = Offset(w * 0.42f, h * 0.22f), size = Size(w * 0.20f, h * 0.60f), style = stroke)
                line(w * 0.72f, h * 0.30f, w * 0.86f, h * 0.30f)
                line(w * 0.72f, h * 0.48f, w * 0.86f, h * 0.48f)
                line(w * 0.72f, h * 0.66f, w * 0.86f, h * 0.66f)
            }
            "me", "login" -> {
                drawCircle(color, radius = w * 0.15f, center = Offset(w * 0.50f, h * 0.32f), style = stroke)
                val p = Path().apply {
                    moveTo(w * 0.20f, h * 0.84f)
                    quadraticBezierTo(w * 0.50f, h * 0.54f, w * 0.80f, h * 0.84f)
                }
                drawPath(p, color, style = stroke)
            }
        }
    }
}
