package com.truegrid.pinwei.tvnative.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 10-foot UI 设计规范（品味 TV）：
 * - 远距离观看：正文 ≥ 18sp，标题 ≥ 28sp，卡片标题 ≥ 16sp
 * - 焦点态必须显著且克制（R57）：细白/深墨描边 + 高亮加粗文字 + 轻微抬升，不用整圈粗黄框
 * - 安全区：左右 48dp、上下 27dp（1920×1080 的 5% overscan 内）
 * - 深色（默认）/ 浅色（柔和）主题 + 香槟金强调色
 *
 * 字段命名沿用原 object TvSpec（Bg/Panel/Text/...），现改为随 LocalPalette 动态解析，
 * 使各页面既有 TvSpec.Bg 等引用自动适配深浅色，无需逐处改动。
 */
data class TvPalette(
    val Bg: Color,
    val Panel: Color,
    val Card: Color,
    val Text: Color,
    val Dim: Color,
    val Accent: Color,
    val AccentLight: Color,
    val OnAccent: Color,
    val Border: Color,
    val FocusBg: Color,
    val isDark: Boolean,
) {
    /** 唯一错误语义色（深色亮红 / 浅色深红），全端错误提示统一引用，不再各页硬编码 */
    val Danger: Color get() = if (isDark) Color(0xFFE88B8B) else Color(0xFFB3261E)
    /**
     * R57 焦点视觉语法（参考 Stremio 的高亮 + 加粗 + 细白外框，不使用其品牌资产）：
     * - 焦点描边：深色主题用亮白细边，浅色主题用深墨细边，保证 10-foot 对比度；
     * - 焦点文字：深色主题纯白加粗、浅色主题深墨加粗；
     * - 选中态仍用轻量金色标识（细边 / 小圆点 / 竖条），绝不与焦点抢戏。
     */
    val FocusOutline: Color get() = if (isDark) Color(0xFFF5F8FF) else Color(0xFF1B2430)
    val FocusText: Color get() = if (isDark) Color(0xFFFFFFFF) else Color(0xFF0E1726)

    // 10-foot 尺寸常量（与主题无关）
    val SafeHorizontal = 48.dp
    val SafeVertical = 27.dp
    val CardWidth = 180.dp
    val CardHeight = 260.dp
    val RowSpacing = 28.dp
    val CardSpacing = 20.dp

    companion object {
        val Dark = TvPalette(
            Bg = Color(0xFF0D0F12), Panel = Color(0xFF181C22), Card = Color(0xFF1A1E25),
            Text = Color(0xFFEDEFF2), Dim = Color(0xFF9DA6B2),
            Accent = Color(0xFFC6A15C), AccentLight = Color(0xFFE6CD97),
            OnAccent = Color(0xFF0D0F12), Border = Color(0xFF2A3140),
            FocusBg = Color(0xFF26303F), isDark = true,
        )
        // 柔和浅色：暖米白底 + 深墨字 + 深金强调，暗光客厅不刺眼、焦点对比度足够
        val Light = TvPalette(
            Bg = Color(0xFFF3F0EA), Panel = Color(0xFFE7E2D9), Card = Color(0xFFFFFCF7),
            Text = Color(0xFF1E2229), Dim = Color(0xFF666E7A),
            Accent = Color(0xFF8C6A2E), AccentLight = Color(0xFF6B5020),
            OnAccent = Color(0xFFFFFCF7), Border = Color(0xFFD0C9BC),
            FocusBg = Color(0xFFDED7C8), isDark = false,
        )
        fun of(mode: ThemeMode) = if (mode == ThemeMode.DARK) Dark else Light
    }
}

val LocalPalette = staticCompositionLocalOf { TvPalette.Dark }
val LocalUiLang = staticCompositionLocalOf { UiLang.ZH }
val LocalFontScale = staticCompositionLocalOf { 1.00f }
/** 当前输入模式：Dpad 焦点优先 / Pointer 鼠标优先（首次左键移焦选中、再次左键确认） */
val LocalTvInputMode = compositionLocalOf { TvInputMode.Dpad }

/** 主题色板：替代原 object TvSpec，各页面 TvSpec.Bg 等引用自动随深浅色切换 */
val TvSpec: TvPalette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

/** 当前语言文案 */
@Composable
@ReadOnlyComposable
fun t(key: String): String = I18n.t(LocalUiLang.current, key)

/** 按全局字号档位缩放 sp（FB-056/058） */
@Composable
@ReadOnlyComposable
fun fs(baseSp: Float): TextUnit = (baseSp * LocalFontScale.current).sp

private val TvColorsDark = darkColorScheme(
    primary = TvPalette.Dark.Accent,
    onPrimary = TvPalette.Dark.OnAccent,
    background = TvPalette.Dark.Bg,
    onBackground = TvPalette.Dark.Text,
    surface = TvPalette.Dark.Panel,
    onSurface = TvPalette.Dark.Text,
    secondary = TvPalette.Dark.Dim,
)

private val TvColorsLight = lightColorScheme(
    primary = TvPalette.Light.Accent,
    onPrimary = TvPalette.Light.OnAccent,
    background = TvPalette.Light.Bg,
    onBackground = TvPalette.Light.Text,
    surface = TvPalette.Light.Panel,
    onSurface = TvPalette.Light.Text,
    secondary = TvPalette.Light.Dim,
)

@Composable
fun PinweiTvTheme(
    lang: UiLang = UiLang.ZH,
    fontSize: FontSize = FontSize.STANDARD,
    themeMode: ThemeMode = ThemeMode.DARK,
    inputMode: TvInputMode = TvInputMode.Dpad,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalPalette provides TvPalette.of(themeMode),
        LocalUiLang provides lang,
        LocalFontScale provides fontSize.scale,
        LocalTvInputMode provides inputMode,
    ) {
        // 字号档位同时作用于 MaterialTheme 默认排版：未显式指定 fontSize 的 Text 也随档位缩放
        val base = Typography()
        val sc = fontSize.scale
        val scaled = base.copy(
            displayLarge = base.displayLarge.copy(fontSize = base.displayLarge.fontSize * sc),
            displayMedium = base.displayMedium.copy(fontSize = base.displayMedium.fontSize * sc),
            displaySmall = base.displaySmall.copy(fontSize = base.displaySmall.fontSize * sc),
            headlineLarge = base.headlineLarge.copy(fontSize = base.headlineLarge.fontSize * sc),
            headlineMedium = base.headlineMedium.copy(fontSize = base.headlineMedium.fontSize * sc),
            headlineSmall = base.headlineSmall.copy(fontSize = base.headlineSmall.fontSize * sc),
            titleLarge = base.titleLarge.copy(fontSize = base.titleLarge.fontSize * sc),
            titleMedium = base.titleMedium.copy(fontSize = base.titleMedium.fontSize * sc),
            titleSmall = base.titleSmall.copy(fontSize = base.titleSmall.fontSize * sc),
            bodyLarge = base.bodyLarge.copy(fontSize = base.bodyLarge.fontSize * sc),
            bodyMedium = base.bodyMedium.copy(fontSize = base.bodyMedium.fontSize * sc),
            bodySmall = base.bodySmall.copy(fontSize = base.bodySmall.fontSize * sc),
            labelLarge = base.labelLarge.copy(fontSize = base.labelLarge.fontSize * sc),
            labelMedium = base.labelMedium.copy(fontSize = base.labelMedium.fontSize * sc),
            labelSmall = base.labelSmall.copy(fontSize = base.labelSmall.fontSize * sc),
        )
        MaterialTheme(
            colorScheme = if (themeMode == ThemeMode.DARK) TvColorsDark else TvColorsLight,
            typography = scaled,
            content = content,
        )
    }
}
