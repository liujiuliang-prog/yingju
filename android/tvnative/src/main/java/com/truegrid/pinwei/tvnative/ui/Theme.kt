package com.truegrid.pinwei.tvnative.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 10-foot UI 设计规范（品味 TV）：
 * - 远距离观看：正文 ≥ 18sp，标题 ≥ 28sp，卡片标题 ≥ 16sp
 * - 焦点态必须显著：缩放 1.08 + 金色发光边框 + 抬升
 * - 安全区：左右 48dp、上下 27dp（1920×1080 的 5% overscan 内）
 * - 深色背景 + 香槟金强调色（延续品味品牌调性）
 */
object TvSpec {
    val Bg = Color(0xFF0D0F12)
    val Panel = Color(0xFF181C22)
    val Text = Color(0xFFEDEFF2)
    val Dim = Color(0xFF9DA6B2)
    val Accent = Color(0xFFC6A15C)
    val AccentLight = Color(0xFFE6CD97)

    val SafeHorizontal = 48.dp
    val SafeVertical = 27.dp

    val CardWidth = 180.dp
    val CardHeight = 260.dp
    val RowSpacing = 28.dp
    val CardSpacing = 20.dp
}

private val TvColors = darkColorScheme(
    primary = TvSpec.Accent,
    onPrimary = TvSpec.Bg,
    background = TvSpec.Bg,
    onBackground = TvSpec.Text,
    surface = TvSpec.Panel,
    onSurface = TvSpec.Text,
    secondary = TvSpec.Dim,
)

@Composable
fun PinweiTvTheme(content: @Composable () -> Unit) {
    // 字号统一在各组件内按 10-foot 规范显式指定（正文≥18sp、标题≥28sp），
    // 不依赖全局 Typography 缩放，避免不同 Compose 版本默认主题差异。
    MaterialTheme(
        colorScheme = TvColors,
        content = content,
    )
}
