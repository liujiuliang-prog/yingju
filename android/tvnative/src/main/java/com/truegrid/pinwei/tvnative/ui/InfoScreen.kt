@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel

/** 账户与帮助栏目下的静态信息页类型（设计书 A30：帮助与账户并列，不设独立配置项） */
enum class InfoKind {
    TasteTest, AppDownload, HelpFeedback, About,
    Language, Feedback, Sponsor, AccountManage,
}

/**
 * 通用信息页：偏好测试 / 应用下载 / 帮助与反馈 / 关于我们。
 * 内容取自设计书 §12 与 A30，不编造功能；可键盘/遥控器滚动阅读。
 */
@Composable
fun InfoScreen(kind: InfoKind, vm: MainViewModel, auth: AuthState, onBack: () -> Unit) {
    // T11：反馈和投诉改为带输入栏的页面，提交时自动附带用户名
    if (kind == InfoKind.Feedback) {
        FeedbackInputScreen(vm = vm, auth = auth, onBack = onBack)
        return
    }
    val (title, blocks) = when (kind) {
        InfoKind.TasteTest -> "偏好测试" to listOf(
            "口味测试" to "品味会根据你的标记和口味持续学习，越用越懂你。完整测试流程将在后续版本开放。",
            "现在就能做" to "在发现页挑几部作品，进入详情点「喜欢 / 一般般 / 不喜欢 / 已观看」，推荐会立即跟着更新。",
            "登录同步" to "登录后，你的标记与口味档案会跨设备同步。",
        )
        InfoKind.AppDownload -> "应用下载" to listOf(
            "手机端" to "到官网 truegrid.cc.cd 下载手机版，竖屏使用，支持扫码登录。",
            "电视端" to "到官网下载 TV 版（横屏 + 遥控器），国产老电视可选 X5 内核版。",
            "更新" to "在「账户与帮助」点「应用升级」检查新版本；自动检查更新可在账户设置里开关。",
        )
        InfoKind.HelpFeedback -> "帮助与反馈" to listOf(
            "主界面" to "左侧六个栏目：主页 / 趋势 / 发现 / 搜索 / 库 / 账户与帮助。方向键移动焦点，OK 确认，返回键回到上一层。",
            "看内容" to "主页是多行海报墙；发现页可按类型、年代、地区、语言、题材筛选；搜索支持片名与人名。",
            "进详情" to "点海报进入作品详情，看简介、演职员、题材，并标记喜欢 / 一般般 / 不喜欢 / 已观看；片花影评与「去哪看」在详情内。",
            "登录" to "游客态在左下角扫码登录（手机版扫一扫）或用账号密码登录；登录后标记跨设备同步。",
            "反馈" to "遇到问题可在手机端「我提交的反馈」留言，或到官网反馈入口提交。",
        )
        InfoKind.About -> "关于我们" to listOf(
            "品味" to "一份克制的观影口味档案：记录你喜欢的电影、剧集与影人，越用越懂你的偏好。",
            "数据同步" to "网站与 App 数据共享，同一账号跨设备同步。",
            "无广告" to "品味没有广告打扰，靠捐赠与少量收入维持运营。",
            "支持我们" to "如喜欢品味，可通过官网的支持入口赞助，或反馈建议帮助我们做得更好。",
            "版本" to "当前版本 v${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_NAME}（${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE}）。",
        )
        InfoKind.Language -> "界面语言" to listOf(
            "当前语言" to "品味提供 简体中文 / 繁體中文 / English / 日本語 / 한국어 五种界面语言。",
            "切换方式" to "首次进入默认跟随系统语言；点击左下角账户名称进「我的」设置，可随时强制切换语言、字号与背景色，选择后自动记住。",
            "内容语言" to "作品简介、演职员与片花/影评搜索关键词均按你选择的界面语言返回，缺失时回退其它语言。",
        )
        InfoKind.Sponsor -> "赞助品味" to listOf(
            "支持者账号" to "支持者账号与专属二维码即将开放，敬请期待。",
            "核心免费" to "品味的核心功能将始终免费，不设 VIP 门槛。",
            "其它支持" to "反馈建议、分享给朋友、到官网支持入口打赏，都是对品味的支持。",
        )
        InfoKind.AccountManage -> "账号管理" to listOf(
            "登录 / 注册" to "在左下角用手机号扫码或账号密码登录，登录后标记跨设备同步。",
            "账号设置" to "修改密码、数据与隐私、设备与同步、偏好测试，均在手机端「我的 → 设置」中管理。",
            "切换账号" to "在「账户与帮助」点当前用户名，可退出并切换账号。",
        )
        // 上面已提前 return 到 FeedbackInputScreen，此分支仅满足 when 穷举检查。
        InfoKind.Feedback -> "反馈和投诉" to emptyList()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        Column(Modifier.fillMaxSize().focusGroup()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton("返回", onClick = onBack)
                Spacer(Modifier.width(20.dp))
                Text(title, color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(20.dp))
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(blocks.size) { i ->
                    val (h, body) = blocks[i]
                    InfoBlock(h, body)
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun InfoBlock(heading: String, body: String) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(TvSpec.Panel)
            .border(1.dp, if (focused) TvSpec.Accent else TvSpec.Border, RoundedCornerShape(12.dp))
            .graphicsLayer { val s = if (focused) 1.01f else 1f; scaleX = s; scaleY = s }
            .focusable(true)
            .onFocusChanged { focused = it.isFocused }
            .padding(18.dp),
    ) {
        Text(heading, color = TvSpec.AccentLight, fontSize = fs(21f), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(body, color = TvSpec.Text, fontSize = fs(18f), lineHeight = 28.sp)
    }
}

/**
 * T11「反馈和投诉」输入页：用户填写内容，提交时自动附带当前登录用户 id，
 * 走与手机端同源的 POST /v1/feedback/submit。
 */
@Composable
private fun FeedbackInputScreen(vm: MainViewModel, auth: AuthState, onBack: () -> Unit) {
    var content by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val username = auth.user?.username ?: "游客"
    val sentLabel = opt("feedback_sent")

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        Column(Modifier.fillMaxSize().focusGroup(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton(t("back"), onClick = onBack)
                Spacer(Modifier.width(20.dp))
                Text(t("my_feedback"), color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
            }
            Text(opt("feedback_hint"), color = TvSpec.Dim, fontSize = fs(18f))
            Text("${t("account")}：$username", color = TvSpec.AccentLight, fontSize = fs(20f))
            TextField(
                value = content,
                onValueChange = { content = it; status = null },
                label = { Text(opt("feedback_title")) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = TvSpec.Card,
                    unfocusedContainerColor = TvSpec.Card,
                    focusedTextColor = TvSpec.Text,
                    unfocusedTextColor = TvSpec.Text,
                    focusedIndicatorColor = TvSpec.Accent,
                    cursorColor = TvSpec.Accent,
                ),
            )
            TvButton(
                opt("feedback_submit"),
                primary = true,
                enabled = content.isNotBlank() && !sending,
                onClick = {
                    sending = true
                    vm.submitFeedback(content) { err ->
                        sending = false
                        status = err ?: sentLabel
                        if (err == null) content = ""
                    }
                },
            )
            if (status != null) {
                Text(status!!, color = TvSpec.AccentLight, fontSize = fs(18f))
            }
        }
    }
}
