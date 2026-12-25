@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthResult
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.SECURITY_QUESTIONS
import com.truegrid.pinwei.tvnative.data.UserProfile
import kotlinx.coroutines.delay

// ============================================================
// 通用焦点按钮（10-foot：缩放+金边，风格与 DetailScreen 一致）
// ============================================================
@Composable
internal fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onFocusChanged: (Boolean) -> Unit = {},
    // R40：允许指定固定字号（如字号档位预览），默认走全局 fs(20f)
    labelSize: androidx.compose.ui.unit.TextUnit? = null,
    // R44：选项类按钮（字号/主题等）的选中态，降权为小圆点 + 淡色文字
    selected: Boolean = false,
    // R44：焦点移入即生效（选项类按钮免按 OK）
    onFocused: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    // R44/R57 统一视觉语法：focused 是唯一显著态（细白/深墨描边 + 高亮加粗文字 + 轻微放大）；
    // primary / selected 均为轻量强调（不铺实心高亮、不做粗黄框），杜绝「第二焦点」观感。
    val bg = when {
        !enabled -> TvSpec.Card
        focused -> TvSpec.FocusBg
        primary -> TvSpec.Accent.copy(alpha = 0.12f)
        else -> TvSpec.Card
    }
    val fg = when {
        !enabled -> TvSpec.Dim
        focused -> TvSpec.FocusText
        primary || selected -> TvSpec.AccentLight
        else -> TvSpec.Text
    }
    val borderColor = when {
        focused && enabled -> TvSpec.FocusOutline
        primary && enabled -> TvSpec.Accent
        selected -> TvSpec.Accent
        else -> TvSpec.Border
    }
    var mod = modifier
        .graphicsLayer { val s = if (focused && enabled) 1.04f else 1f; scaleX = s; scaleY = s }
        .clip(RoundedCornerShape(10.dp))
        .background(bg)
        .border(
            width = if (focused && enabled) 2.dp else 1.dp,
            color = borderColor,
            shape = RoundedCornerShape(10.dp),
        )
        .padding(horizontal = 20.dp, vertical = 12.dp)
    // R33：requester 置于 clickable（唯一 focus target）之前，才能被真正 attach
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    mod = mod
        .semantics { this.selected = selected }
        .onFocusChanged {
            val was = focused
            focused = it.isFocused
            onFocusChanged(it.isFocused)
            if (it.isFocused && !was) onFocused?.invoke()
        }
        .clickableTvRequester(enabled = enabled, onClick = onClick)
    Row(mod, verticalAlignment = Alignment.CenterVertically) {
        if (selected) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(TvSpec.Accent),
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(text, color = fg, fontSize = labelSize ?: fs(20f), fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium)
    }
}

// ============================================================
// 扫码登录面板（游客态左边栏账户区展开）
// ============================================================
@Composable
fun ScanLoginPanel(
    vm: MainViewModel,
    onSwitchToPassword: () -> Unit,
    onBack: () -> Unit,
) {
    val pair by vm.pair.collectAsState()
    val firstBtn = remember { FocusRequester() }
    var firstBtnFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { anchorFocus(firstBtn, isFocused = { firstBtnFocused }) }
    val qrBitmap = remember(pair.code) {
        if (pair.code.isNotBlank()) {
            // R25：登录码显式带 type=login，手机页即使拿不到 /v1/pair/info 也能进入确认登录页。
            val url = "https://truegrid.cc.cd/phone-input.html?code=${pair.code}&type=login"
            QrHelper.encode(url, 360)
        } else null
    }

    LaunchedEffect(Unit) {
        if (pair.code.isBlank() && !pair.loading) vm.startPairLogin()
    }

    Box(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical)
                .focusGroup(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("扫码登录", color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold)
            Text("用手机扫下方二维码，账号即同步到电视", color = TvSpec.Dim, fontSize = fs(20f))

            when {
                pair.loading -> CircularProgressIndicator(color = TvSpec.Accent)
                pair.error != null -> {
                    Text(pair.error!!, color = Color(0xFFE88B8B), fontSize = fs(20f))
                    TvButton("重试", onClick = { vm.refreshPairCode() })
                }
                pair.success -> {
                    Text("登录成功", color = TvSpec.AccentLight, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                }
                pair.expired -> {
                    Text("二维码已过期", color = Color(0xFFE88B8B), fontSize = fs(20f))
                    TvButton("重新获取二维码", onClick = { vm.refreshPairCode() })
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .background(Color.White, RoundedCornerShape(16.dp))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (qrBitmap != null) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "登录二维码",
                                modifier = Modifier.size(240.dp),
                                contentScale = ContentScale.Fit,
                            )
                        } else {
                            Text("二维码生成失败", color = Color.Black, fontSize = fs(20f))
                        }
                    }
                    // 配对码显示口径（用户已定）：测试版保留，正式版隐藏；开关见 BuildConfig.SHOW_PAIR_CODE。
                    if (com.truegrid.pinwei.tvnative.BuildConfig.SHOW_PAIR_CODE) {
                        Text("配对码", color = TvSpec.Dim, fontSize = fs(18f))
                        Text(
                            pair.code.chunked(3).joinToString(" "),
                            color = TvSpec.AccentLight,
                            fontSize = fs(30f),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text("手机未装 App？也可用浏览器扫码登录", color = TvSpec.Dim, fontSize = fs(18f))
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                TvButton("用账号密码登录", focusRequester = firstBtn,
                    onFocusChanged = { firstBtnFocused = it }, onClick = onSwitchToPassword)
                TvButton("返回", onClick = onBack)
            }
        }
    }
}

// ============================================================
// 远程录入面板（已登录态）：TV 出码带 owner_id，手机同账号扫码后遥控搜片
// ============================================================
@Composable
fun RemoteInputPanel(
    vm: MainViewModel,
    onGoSearch: () -> Unit,
    onBack: () -> Unit,
) {
    val pair by vm.pair.collectAsState()
    val auth by vm.auth.collectAsState()
    val firstBtn = remember { FocusRequester() }
    var firstBtnFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { anchorFocus(firstBtn, isFocused = { firstBtnFocused }) }
    // v2.16.0：把 TV 当前账号 user_id 编进二维码 owner 参数，手机扫码后本地即可做同账号校验，
    // 不依赖后端新接口（CI 部署不可用时也能工作）；后端 pair 会话同时绑定 owner_id 作双保险。
    val qrBitmap = remember(pair.code, auth.user?.userId) {
        if (pair.code.isNotBlank()) {
            val owner = auth.user?.userId?.let { java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
            val url = "https://truegrid.cc.cd/phone-input.html?code=${pair.code}&owner=$owner&type=input"
            QrHelper.encode(url, 360)
        } else null
    }
    LaunchedEffect(Unit) {
        if (pair.code.isBlank() && !pair.loading) vm.startRemoteInput()
    }
    Box(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical)
                .focusGroup(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("扫码用手机写字板输入", color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
            Text(
                "用手机版品味扫一扫，扫下方二维码；在手机上写好片名点「发送」，文字会回填到电视搜索栏，再按 🔎 搜索。",
                color = TvSpec.Dim, fontSize = fs(18f),
            )
            when {
                pair.loading -> CircularProgressIndicator(color = TvSpec.Accent)
                pair.error != null -> {
                    Text(pair.error!!, color = Color(0xFFE88B8B), fontSize = fs(18f))
                    TvButton("重试", onClick = { vm.refreshPairCode() })
                }
                pair.expired -> {
                    Text("二维码已过期", color = Color(0xFFE88B8B), fontSize = fs(20f))
                    TvButton("重新获取二维码", onClick = { vm.refreshPairCode() })
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .background(Color.White, RoundedCornerShape(16.dp))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (qrBitmap != null) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "远程录入二维码",
                                modifier = Modifier.size(240.dp),
                                contentScale = ContentScale.Fit,
                            )
                        } else {
                            Text("二维码生成失败", color = Color.Black, fontSize = fs(18f))
                        }
                    }
                    if (com.truegrid.pinwei.tvnative.BuildConfig.SHOW_PAIR_CODE) {
                        Text("配对码", color = TvSpec.Dim, fontSize = fs(16f))
                        Text(
                            pair.code.chunked(3).joinToString(" "),
                            color = TvSpec.AccentLight, fontSize = fs(28f), fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        if (pair.statusMsg.isNotBlank()) pair.statusMsg else "等待手机连接…（10 分钟内有效）",
                        color = if (pair.statusMsg.isNotBlank()) TvSpec.AccentLight else TvSpec.Dim,
                        fontSize = fs(18f),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                TvButton("去搜索", primary = true, focusRequester = firstBtn,
                    onFocusChanged = { firstBtnFocused = it }, onClick = onGoSearch)
                TvButton("返回", onClick = onBack)
            }
        }
    }
}

// ============================================================
// 账号密码登录 / 注册表单（键鼠 + 系统输入法）
// ============================================================
@Composable
fun AuthFormScreen(
    vm: MainViewModel,
    isRegister: Boolean,
    isMainland: Boolean,
    onBack: () -> Unit,
) {
    val auth by vm.auth.collectAsState()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var password2 by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var secIndex by remember { mutableStateOf(0) }
    var secAnswer by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    val firstField = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(120); runCatching { firstField.requestFocus() } }

    fun validate(): String? = when {
        username.trim().length !in 2..64 -> "账号需 2-64 位"
        password.length !in 6..12 -> "密码需 6-12 位"
        !password.all { it.isLetterOrDigit() } -> "密码仅限字母和数字"
        isRegister && password != password2 -> "两次密码不一致"
        isRegister && email.isNotBlank() && !email.contains("@") -> "邮箱格式不正确"
        else -> null
    }

    fun submit() {
        val err = validate()
        if (err != null) { localError = err; return }
        localError = null
        if (isRegister) {
            val q = SECURITY_QUESTIONS[secIndex]
            vm.register(
                username = username.trim(),
                password = password,
                password2 = password2,
                email = email.trim(),
                securityKey = if (secAnswer.isNotBlank()) q.key else "",
                securityAnswer = secAnswer.trim(),
            )
        } else {
            vm.login(username.trim(), password)
        }
    }

    Box(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical)
                .focusGroup(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (isRegister) "注册账号" else "账号登录",
                color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold,
            )
            Text("方向键移动焦点，或直接键盘输入；密码 6-12 位字母数字", color = TvSpec.Dim, fontSize = fs(18f))
            Spacer(Modifier.height(16.dp))

            Box(
                Modifier
                    .width(760.dp)
                    .heightIn(max = 700.dp)
                    .background(TvSpec.Panel, RoundedCornerShape(16.dp))
                    .padding(24.dp)
            ) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item { TvField("账号", username, { username = it }, firstField, placeholder = "用户名或邮箱") }
                    item { TvField("密码", password, { password = it }, placeholder = "6-12 位字母数字", password = true) }
                    if (isRegister) {
                        item { TvField("确认密码", password2, { password2 = it }, placeholder = "再输一次密码", password = true) }
                        item { TvField("邮箱（选填）", email, { email = it }, placeholder = "用于找回密码", keyboardType = KeyboardType.Email) }
                        item { SecurityQuestionPicker(secIndex) { secIndex = it } }
                        item { TvField("密保答案（选填）", secAnswer, { secAnswer = it }, placeholder = "与上方问题配套") }
                    }
                    item {
                        val err = localError ?: auth.error
                        if (err != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(err, color = Color(0xFFE88B8B), fontSize = fs(18f))
                                // 030：明确告诉用户"改好网络后再按登录即可重试"，且文案已是中文大白话
                                Text("改好后再按一次「${if (isRegister) "注册并登录" else "登录"}」即可重试",
                                    color = TvSpec.Dim, fontSize = fs(14f))
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            TvButton(
                                if (auth.loading) "请稍候…" else if (isRegister) "注册并登录" else "登录",
                                primary = true, enabled = !auth.loading, onClick = { submit() },
                            )
                            TvButton("返回", onClick = onBack)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    focusRequester: FocusRequester? = null,
    placeholder: String = "",
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    var focused by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }   // BUG-005：密码显隐
    Column {
        Text(label, color = if (focused) TvSpec.AccentLight else TvSpec.Dim, fontSize = fs(18f))
        var mod = Modifier
            .fillMaxWidth()
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.Accent else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            )
            .background(Color(0xFF0D0F12), RoundedCornerShape(10.dp))
        if (focusRequester != null) mod = mod.focusRequester(focusRequester)
        TextField(
            value = value,
            onValueChange = onChange,
            modifier = mod,
            singleLine = true,
            placeholder = { Text(placeholder, color = Color(0xFF5A6472), fontSize = fs(18f)) },
            colors = TextFieldDefaults.colors(
                focusedTextColor = TvSpec.Text,
                unfocusedTextColor = TvSpec.Text,
                cursorColor = TvSpec.Accent,
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            visualTransformation = if (password && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
            // v2.14.0（图标统一）：通用眼睛——杏仁形轮廓 + 圆瞳孔；隐藏态加斜杠。
            // 与手机端 Material visibility/visibility_off 同形态（用户 018「最通用图标」口径）。
            // 语义：图标反映当前状态（隐藏=带斜杠眼，可见=睁眼），点击切换。
            trailingIcon = if (password) {
                {
                    PasswordEye(
                        revealed = reveal,
                        color = TvSpec.AccentLight,
                        modifier = Modifier
                            .clickableTvRequester { reveal = !reveal }
                            .padding(horizontal = 8.dp),
                    )
                }
            } else null,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (password) KeyboardType.Password else keyboardType,
                imeAction = ImeAction.Next,
            ),
            textStyle = TextStyle(fontSize = fs(20f)),
        )
    }
}

/**
 * v2.14.0（图标统一）：通用密码显隐眼睛，纯 Canvas 绘制零依赖。
 * - 可见态：杏仁形轮廓 + 实心圆瞳孔（睁眼，一眼即懂"当前可见"）。
 * - 隐藏态：同轮廓 + 左上到右下斜杠（业界通用 visibility_off 形态）。
 * 语义与手机端 Material visibility/visibility_off 一致（用户 018「最通用图标」口径）。
 */
@Composable
private fun PasswordEye(revealed: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        val strokeW = 2f
        // 杏仁形眼睛轮廓：左右尖角 + 上下两条弧
        val outline = Path().apply {
            moveTo(0f, h / 2f)
            quadraticBezierTo(w / 2f, -h * 0.12f, w, h / 2f)
            quadraticBezierTo(w / 2f, h * 1.12f, 0f, h / 2f)
            close()
        }
        drawPath(outline, color, style = Stroke(width = strokeW))
        // 瞳孔
        val pupilR = h * 0.16f
        drawCircle(color = color, radius = pupilR, center = androidx.compose.ui.geometry.Offset(w / 2f, h / 2f))
        // 隐藏态：斜杠
        if (!revealed) {
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(w * 0.12f, h * 0.88f),
                end = androidx.compose.ui.geometry.Offset(w * 0.88f, h * 0.12f),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun SecurityQuestionPicker(index: Int, onChange: (Int) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val q = SECURITY_QUESTIONS[index]
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0D0F12))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.Accent else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester { onChange((index + 1) % SECURITY_QUESTIONS.size) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text("密保问题（选填）", color = TvSpec.Dim, fontSize = fs(16f))
            Text(q.label, color = TvSpec.Text, fontSize = fs(20f))
        }
        Text("切换 ▸", color = TvSpec.Accent, fontSize = fs(18f))
    }
}

// ============================================================
// 已登录态：账户分级菜单（B3 三组手风琴）
// ============================================================
@Composable
fun AccountMenuScreen(
    user: UserProfile,
    vm: MainViewModel,
    autoCheck: Boolean,
    onToggleAutoCheck: () -> Unit,
    onCheckUpdate: () -> Unit,
    onChangePassword: () -> Unit,
    onBack: () -> Unit,
) {
    var expanded by remember { mutableStateOf<String?>("profile") }
    var confirmLogout by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical)
                .focusGroup(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("账号管理", color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold)
            // FB-047/FB-006：只显示账号名，不显示内部 id / 会员号
            Text(user.username, color = TvSpec.AccentLight, fontSize = fs(20f))

            Box(Modifier.width(760.dp).background(TvSpec.Panel, RoundedCornerShape(16.dp)).padding(20.dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        AccordionGroup("我的资料", "profile", expanded, { expanded = it }) {
                            InfoRow("账号", user.username)
                            InfoRow("邮箱", user.email.ifBlank { "未设置" })
                        }
                    }
                    item {
                        AccordionGroup("偏好设置", "prefs", expanded, { expanded = it }) {
                            InfoRow("口味测试", if (user.calibrated) "已完成" else "未完成")
                            Text("（口味测试入口后续版本开放）", color = TvSpec.Dim, fontSize = fs(16f))
                            Spacer(Modifier.height(10.dp))
                            InfoRow("自动检查更新", if (autoCheck) "已开启" else "已关闭")
                            TvButton(
                                if (autoCheck) "关闭自动检查更新" else "开启自动检查更新",
                                onClick = onToggleAutoCheck,
                            )
                            Spacer(Modifier.height(8.dp))
                            TvButton("立即检查更新", onClick = onCheckUpdate)
                        }
                    }
                    item {
                        AccordionGroup("账号安全", "security", expanded, { expanded = it }) {
                            TvButton("修改密码", onClick = onChangePassword)
                            Spacer(Modifier.height(8.dp))
                            TvButton(
                                if (confirmLogout) "确认退出？再按一次" else "退出登录",
                                onClick = { if (confirmLogout) vm.logout() else confirmLogout = true },
                            )
                        }
                    }
                }
            }
            TvButton("返回", onClick = onBack)
        }
    }
}

@Composable
private fun AccordionGroup(
    title: String,
    key: String,
    expanded: String?,
    onToggle: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val isOpen = expanded == key
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.Accent else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            )
            .padding(14.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester { onToggle(if (isOpen) "" else key) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, color = if (focused) TvSpec.AccentLight else TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
            Text(if (isOpen) "收起 ▴" else "展开 ▾", color = TvSpec.Dim, fontSize = fs(18f))
        }
        if (isOpen) {
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = TvSpec.Dim, fontSize = fs(18f))
        Text(value, color = TvSpec.Text, fontSize = fs(18f))
    }
}

// ============================================================
// 修改密码弹窗
// ============================================================
@Composable
fun ChangePasswordScreen(
    vm: MainViewModel,
    onDone: () -> Unit,
) {
    var oldPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var newPw2 by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val firstField = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(120); runCatching { firstField.requestFocus() } }

    fun submit() {
        when {
            oldPw.isBlank() || newPw.isBlank() -> { msg = "请填写完整"; return }
            newPw.length !in 6..12 || !newPw.all { it.isLetterOrDigit() } -> { msg = "新密码需 6-12 位字母数字"; return }
            newPw != newPw2 -> { msg = "两次新密码不一致"; return }
        }
        busy = true
        vm.changePassword(oldPw, newPw) { error ->
            busy = false
            if (error == null) { msg = "修改成功"; onDone() } else msg = error
        }
    }

    Box(Modifier.fillMaxSize().background(TvSpec.Bg)) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical)
                .focusGroup(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("修改密码", color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold)
            Box(Modifier.width(680.dp).background(TvSpec.Panel, RoundedCornerShape(16.dp)).padding(24.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvField("当前密码", oldPw, { oldPw = it }, firstField, password = true)
                    TvField("新密码", newPw, { newPw = it }, password = true)
                    TvField("确认新密码", newPw2, { newPw2 = it }, password = true)
                    if (msg.isNotBlank()) Text(msg, color = TvSpec.AccentLight, fontSize = fs(18f))
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        TvButton(if (busy) "提交中…" else "确认修改", primary = true, enabled = !busy, onClick = { submit() })
                        TvButton("返回", onClick = onDone)
                    }
                }
            }
        }
    }
}
