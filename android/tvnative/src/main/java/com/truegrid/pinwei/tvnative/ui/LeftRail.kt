@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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

/**
 * 一级栏目（R70 定稿：搜索置于「推荐」之下、「库」之上，第 4 项）。
 * 顺序：趋势 / 筛选 / 推荐 / 搜索 / 库 / 我的；手机底栏保持 5 项、搜索在顶栏（按端适配）。
 */
enum class RailTab(val labelKey: String, val glyph: String) {
    Trend("tab_trend", "trend"),
    Discover("tab_discover", "filter"),
    Recommend("tab_recommend", "home"),
    Search("tab_search", "search"),
    Library("tab_library", "library"),
    AccountHelp("tab_me", "me"),
    ;

    @Composable
    fun label(): String = t(labelKey)
}

/**
 * R19 极窄图标+文字栏（112dp）+ R20/R23 焦点链路重做：
 * - 不再使用 focusGroup + focusRestorer 包裹整个 Column（它会把容器变成 focus target，
 *   与子项焦点竞争、在鼠标点击 focus+click 并发时造成焦点节点异常与"真假双焦点"）；
 * - railRequester 只 attach 到「当前选中项」，保证恰好 attach 一次，
 *   内容区按 ← 回到左栏时焦点稳定落在当前栏目；
 * - 每项按 → 显式交给内容区顶栏 contentRequester（始终已 attach），形成稳定双向闭环；
 * - 登录入口收进「我的」页（MeScreen.SwitchSection），左栏不再放重复账户按钮。
 */
@Composable
fun LeftRail(
    currentTab: RailTab,
    onTab: (RailTab) -> Unit,
    railRequester: FocusRequester,
    contentRequester: FocusRequester,
    /** 左栏焦点归属回调：内容页首帧锚定据此避免抢走用户正在操作的左栏焦点 */
    onRailFocusChanged: (Boolean) -> Unit = {},
    /** 2.59-1：OK/点击确认（与「焦点移入即切换内容」分离；仅「我的」需要 OK 进账号详情） */
    onConfirm: (RailTab) -> Unit = onTab,
) {
    val bg = TvSpec.Bg
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(104.dp)
            .background(bg)
            .padding(vertical = TvSpec.SafeVertical, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        // R30：品牌区与导航间距 28→12dp，压缩纵向占用以适配 5% overscan 安全高
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶部品牌标识：品味新 logo（场记板 + 金色星星）+ 小字，与 APP 启动图标同源
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(com.truegrid.pinwei.tvnative.R.drawable.ic_brand_logo),
                contentDescription = t("app_name"),
                modifier = Modifier.size(36.dp),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                t("app_name"),
                color = TvSpec.Text,
                fontSize = fs(16f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }

        // 导航项：图标在上 + 文字在下，与手机底栏同序同名
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            // R30：项间距 12→4dp
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RailTab.entries.forEach { tab ->
                val selected = currentTab == tab
                RailNavItem(
                    tab = tab,
                    selected = selected,
                    onClick = { onConfirm(tab) },
                    // 2.59-1（liu 8275897845）：左栏所有栏目统一「焦点移入即切换右侧内容」，「我的」不得例外。
                    // 2.48-1 的 AccountHelp 例外已移除；「我的」现在是普通内容页，覆盖层 pop 后还焦到
                    // 内容区首元素（不是左栏栏位），且 onFocused 绝不 push 覆盖层，因此不会闪回。
                    onFocused = { if (!selected) onTab(tab) },
                    attachRequester = if (selected) railRequester else null,
                    contentRequester = contentRequester,
                    onRailFocusChanged = onRailFocusChanged,
                )
            }
        }
    }
}

@Composable
private fun RailNavItem(
    tab: RailTab,
    selected: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    attachRequester: FocusRequester?,
    contentRequester: FocusRequester,
    onRailFocusChanged: (Boolean) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    // 三级视觉契约：焦点 = 2dp 白环 + 1.04 缩放；非焦点 = 同底色 + 1dp Border；选中 = 6dp 中性圆点
    var mod = Modifier
        .width(96.dp)   // M3：96dp 容纳英/日/韩标签（Recommend / マイページ / 마이페이지）不省略
        .clip(RoundedCornerShape(14.dp))
        .background(TvSpec.Bg)
        .border(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
            shape = RoundedCornerShape(14.dp),
        )
        .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
    // R78：只经 clickableTvRequester 注入唯一 requester（R33：必须位于唯一 focus target 之前）
    mod = mod
        // 所有栏目按 → 都可进内容区，消除切换瞬间的单向死键；仅选中项挂 railRequester 供还焦
        .focusProperties { right = contentRequester.orCancel() }
        .padding(vertical = 4.dp, horizontal = 4.dp)
        .testTag("rail_${tab.name}")
        .semantics {
            focused = focused
            this.selected = selected
        }
        .onFocusChanged {
            val was = focused
            focused = it.isFocused
            onRailFocusChanged(it.isFocused)
            // R44：焦点移动到哪个栏目即切换对应内容，无需再按 OK
            if (it.isFocused && !was) onFocused()
        }
        // 2.49-8：左栏只负责移焦/点击，不写入覆盖层返回锚点，避免账户页返回后焦点环留在「我的」
        .clickableTvRequester(
            rememberAnchor = false,
            requester = attachRequester,
            singleClick = true,
            onClick = onClick,
        )
    Column(
        modifier = mod,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // 选中 6dp 中性圆点叠加在图标右上角，不增加行高（R30 紧凑左栏保持 80dp/项）
        Box(contentAlignment = Alignment.TopEnd) {
            RailGlyph(tab.glyph, if (focused) TvSpec.FocusText else if (selected) TvSpec.Text else TvSpec.Dim)
            Box(
                Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) (if (focused) TvSpec.FocusText else TvSpec.Text) else Color.Transparent),
            )
        }
        Text(
            tab.label(),
            color = if (focused) TvSpec.FocusText else if (selected) TvSpec.Text else TvSpec.Dim,
            fontSize = fs(15f),
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** 极简线性图标（36dp，描边 3dp），避免引入 icons-extended 依赖，风格统一、无版权素材 */
@Composable
private fun RailGlyph(kind: String, color: Color) {
    Canvas(Modifier.size(30.dp)) {
        val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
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
