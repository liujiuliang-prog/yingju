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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.focusProperties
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
    // R44：焦点移入即生效（选项类按钮免按 OK）——R79 起设置类选项不再使用，仅保留导航/筛选场景
    onFocused: (() -> Unit)? = null,
    // 2.59-3：三层状态仅用文字色区分（不改底色/描边）；焦点态始终优先 FocusText
    stateTextColor: androidx.compose.ui.graphics.Color? = null,
    // R78：进入来源语义 id（覆盖层返回按 id 还焦）
    focusId: String? = null,
    // R78/R80：显式焦点链（← 回父级菜单项 / 左右跨行切换），在唯一焦点节点上生效
    focusProps: (androidx.compose.ui.focus.FocusProperties.() -> Unit)? = null,
    // 统一走 clickableTvRequester（首次左键移焦、再次左键确认；Dpad OK 一次确认）
) {
    var focused by remember { mutableStateOf(false) }
    // R44/R57 统一视觉语法：focused 是唯一显著态（细白/深墨描边 + 高亮加粗文字 + 轻微放大）；
    // primary / selected 均为轻量强调（不铺实心高亮、不做粗黄框），杜绝「第二焦点」观感。
    // 2.55：全端按钮/菜单唯一外观——任何状态（默认/主按钮/选中/焦点）同一底色 TvSpec.Card、
    // 同一文字色系（常态 Text / 焦点 FocusText / 禁用 Dim）；焦点只多 2dp 白环 + 1.04 放大，
    // primary/selected 只保留加粗与圆点语义，不再用金底/金字区分
    val bg = TvSpec.Card
    val fg = when {
        !enabled -> TvSpec.Dim
        focused -> TvSpec.FocusText
        stateTextColor != null -> stateTextColor
        else -> TvSpec.Text
    }
    // 2.50-5：焦点环全端统一 2dp 白色 FocusOutline；primary / selected 改用底色 + 文字/圆点，不再描边
    val borderColor = if (focused && enabled) TvSpec.FocusOutline else TvSpec.Border
    var mod = modifier
        .graphicsLayer { val s = if (focused && enabled) 1.04f else 1f; scaleX = s; scaleY = s }
        .clip(RoundedCornerShape(10.dp))
        .background(bg)
        .border(
            width = if (focused && enabled) 2.dp else 1.dp,
            color = borderColor,
            shape = RoundedCornerShape(10.dp),
        )
        .widthIn(max = 480.dp)
        .padding(horizontal = 20.dp, vertical = 12.dp)
    // R33：requester 置于 clickable（唯一 focus target）之前，才能被真正 attach；
    // R78：只保留唯一一个 FocusRequester（经 clickableTvRequester 注入），不再叠加第二个 requester
    if (focusProps != null) mod = mod.focusProperties(focusProps)
    mod = mod
        .semantics { this.selected = selected }
        .onFocusChanged {
            val was = focused
            focused = it.isFocused
            onFocusChanged(it.isFocused)
            if (it.isFocused && !was) onFocused?.invoke()
        }
        .clickableTvRequester(enabled = enabled, requester = focusRequester, focusId = focusId, onClick = onClick)
    Row(mod, verticalAlignment = Alignment.CenterVertically) {
        if (selected) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (focused) TvSpec.FocusText else TvSpec.Text),
            )
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text, color = fg, fontSize = labelSize ?: fs(20f),
            fontWeight = if (focused || selected || primary) FontWeight.Bold else FontWeight.Medium,
            maxLines = 2, softWrap = true, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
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
    val lang = LocalUiLang.current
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
            Text(t("scan_login"), color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold)
            Text(t("scan_login_sub"), color = TvSpec.Dim, fontSize = fs(20f))

            when {
                pair.loading -> CircularProgressIndicator(color = TvSpec.Text)
                pair.error != null -> {
                    Text(I18n.localizeMessage(lang, pair.error!!), color = TvSpec.Danger, fontSize = fs(20f))
                    TvButton(t("retry"), onClick = { vm.refreshPairCode() })
                }
                pair.success -> {
                    Text(t("login_success"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                }
                pair.expired -> {
                    Text(t("qr_expired"), color = TvSpec.Danger, fontSize = fs(20f))
                    TvButton(t("qr_refresh"), onClick = { vm.refreshPairCode() })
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
                                contentDescription = t("qr_desc_login"),
                                modifier = Modifier.size(240.dp),
                                contentScale = ContentScale.Fit,
                            )
                        } else {
                            Text(t("qr_failed"), color = Color.Black, fontSize = fs(20f))
                        }
                    }
                    // 配对码显示口径（用户已定）：测试版保留，正式版隐藏；开关见 BuildConfig.SHOW_PAIR_CODE。
                    if (com.truegrid.pinwei.tvnative.BuildConfig.SHOW_PAIR_CODE) {
                        Text(t("pair_code"), color = TvSpec.Dim, fontSize = fs(18f))
                        Text(
                            pair.code.chunked(3).joinToString(" "),
                            color = TvSpec.Text,
                            fontSize = fs(30f),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(t("browser_qr_hint"), color = TvSpec.Dim, fontSize = fs(18f))
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                TvButton(t("login_with_password"), focusRequester = firstBtn,
                    onFocusChanged = { firstBtnFocused = it }, onClick = onSwitchToPassword)
                TvButton(t("back"), onClick = onBack)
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
    val lang = LocalUiLang.current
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
            Text(t("remote_input_title"), color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
            Text(
                t("remote_input_hint"),
                color = TvSpec.Dim, fontSize = fs(18f),
            )
            when {
                pair.loading -> CircularProgressIndicator(color = TvSpec.Text)
                pair.error != null -> {
                    Text(I18n.localizeMessage(lang, pair.error!!), color = TvSpec.Danger, fontSize = fs(18f))
                    TvButton(t("retry"), onClick = { vm.refreshPairCode() })
                }
                pair.expired -> {
                    Text(t("qr_expired"), color = TvSpec.Danger, fontSize = fs(20f))
                    TvButton(t("qr_refresh"), onClick = { vm.refreshPairCode() })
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
                                contentDescription = t("qr_desc_remote"),
                                modifier = Modifier.size(240.dp),
                                contentScale = ContentScale.Fit,
                            )
                        } else {
                            Text(t("qr_failed"), color = Color.Black, fontSize = fs(18f))
                        }
                    }
                    if (com.truegrid.pinwei.tvnative.BuildConfig.SHOW_PAIR_CODE) {
                        Text(t("pair_code"), color = TvSpec.Dim, fontSize = fs(16f))
                        Text(
                            pair.code.chunked(3).joinToString(" "),
                            color = TvSpec.Text, fontSize = fs(28f), fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        if (pair.statusMsg.isNotBlank()) I18n.localizeMessage(lang, pair.statusMsg) else t("remote_waiting"),
                        color = if (pair.statusMsg.isNotBlank()) TvSpec.Text else TvSpec.Dim,
                        fontSize = fs(18f),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                TvButton(t("go_search"), primary = true, focusRequester = firstBtn,
                    onFocusChanged = { firstBtnFocused = it }, onClick = onGoSearch)
                TvButton(t("back"), onClick = onBack)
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
    val lang = LocalUiLang.current
    val auth by vm.auth.collectAsState()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var password2 by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var secIndex by remember { mutableStateOf(0) }
    var secAnswer by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    val firstField = remember { FocusRequester() }
    var firstFieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        anchorFocus(firstField, isFocused = { firstFieldFocused }, attempts = 16, intervalMs = 40L)
    }

    fun validate(): String? = when {
        username.trim().length !in 2..64 -> I18n.t(lang, "err_username_len")
        password.length !in 6..12 -> I18n.t(lang, "err_password_len")
        !password.all { it.isLetterOrDigit() } -> I18n.t(lang, "err_password_alnum")
        isRegister && password != password2 -> I18n.t(lang, "err_password_mismatch")
        isRegister && email.isNotBlank() && !email.contains("@") -> I18n.t(lang, "err_email_format")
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
                if (isRegister) t("register_account") else t("login_account"),
                color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold,
            )
            Text(t("login_form_hint"), color = TvSpec.Dim, fontSize = fs(18f))
            Spacer(Modifier.height(16.dp))

            Box(
                Modifier
                    .width(760.dp)
                    .heightIn(max = 700.dp)
                    .background(TvSpec.Panel, RoundedCornerShape(16.dp))
                    .padding(24.dp)
            ) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item {
                        TvField(
                            t("field_account"), username, { username = it }, firstField,
                            placeholder = t("field_account_ph"),
                            onFocusChanged = { firstFieldFocused = it },
                        )
                    }
                    item { TvField(t("field_password"), password, { password = it }, placeholder = t("field_password_ph"), password = true) }
                    if (isRegister) {
                        item { TvField(t("field_password2"), password2, { password2 = it }, placeholder = t("field_password2_ph"), password = true) }
                        item { TvField(t("field_email"), email, { email = it }, placeholder = t("field_email_ph"), keyboardType = KeyboardType.Email) }
                        item { SecurityQuestionPicker(secIndex, onChange = { secIndex = it }) }
                        item { TvField(t("field_sec_answer"), secAnswer, { secAnswer = it }, placeholder = t("field_sec_answer_ph")) }
                    }
                    item {
                        val err = localError ?: auth.error
                        if (err != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(I18n.localizeMessage(lang, err), color = TvSpec.Danger, fontSize = fs(18f))
                                // 030：明确告诉用户"改好网络后再按登录即可重试"，且文案已是中文大白话
                                Text(I18n.t(lang, "retry_after_fix").replace("%s", if (isRegister) t("register_and_login") else t("scan_login_short")),
                                    color = TvSpec.Dim, fontSize = fs(14f))
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            TvButton(
                                if (auth.loading) t("please_wait") else if (isRegister) t("register_and_login") else t("scan_login_short"),
                                primary = true, enabled = !auth.loading, onClick = { submit() },
                            )
                            TvButton(t("back"), onClick = onBack)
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
    onFocusChanged: (Boolean) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }   // BUG-005：密码显隐
    Column {
        Text(label, color = if (focused) TvSpec.FocusText else TvSpec.Dim, fontSize = fs(18f))
        var mod = Modifier
            .fillMaxWidth()
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            )
            .background(TvSpec.Card, RoundedCornerShape(10.dp))
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
        if (focusRequester != null) mod = mod.focusRequester(focusRequester)
        TextField(
            value = value,
            onValueChange = onChange,
            modifier = mod,
            singleLine = true,
            placeholder = { Text(placeholder, color = TvSpec.Dim, fontSize = fs(18f)) },
            colors = TextFieldDefaults.colors(
                focusedTextColor = TvSpec.Text,
                unfocusedTextColor = TvSpec.Text,
                cursorColor = TvSpec.Text,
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
                        color = if (focused) TvSpec.FocusText else TvSpec.Text,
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
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester { onChange((index + 1) % SECURITY_QUESTIONS.size) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(t("field_sec_question"), color = TvSpec.Dim, fontSize = fs(16f))
            Text(t("sq_${q.key}").takeIf { it != "sq_${q.key}" } ?: q.label, color = TvSpec.Text, fontSize = fs(20f))
        }
        Text(t("switch_option"), color = TvSpec.Text, fontSize = fs(18f))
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
    onOpenTasteQuiz: () -> Unit,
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
            Text(t("account_manage_title"), color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold)
            // FB-047/FB-006：只显示账号名，不显示内部 id / 会员号
            Text(user.username, color = TvSpec.Text, fontSize = fs(20f))

            Box(Modifier.width(760.dp).background(TvSpec.Panel, RoundedCornerShape(16.dp)).padding(20.dp)) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        AccordionGroup(t("my_profile"), "profile", expanded, { expanded = it }) {
                            InfoRow(t("account"), user.username)
                            InfoRow(t("email"), user.email.ifBlank { t("not_set") })
                        }
                    }
                    item {
                        AccordionGroup(t("prefs"), "prefs", expanded, { expanded = it }) {
                            InfoRow(t("taste_test"), if (user.calibrated) t("completed") else t("not_completed"))
                            TvButton(if (user.calibrated) t("taste_retry") else t("taste_start"), onClick = onOpenTasteQuiz)
                            Spacer(Modifier.height(10.dp))
                            InfoRow(t("auto_check_update"), if (autoCheck) t("on_state") else t("off_state"))
                            TvButton(
                                if (autoCheck) t("disable_auto_update") else t("enable_auto_update"),
                                onClick = onToggleAutoCheck,
                            )
                            Spacer(Modifier.height(8.dp))
                            TvButton(t("check_update_now"), onClick = onCheckUpdate)
                        }
                    }
                    item {
                        AccordionGroup(t("account_security"), "security", expanded, { expanded = it }) {
                            TvButton(t("change_password"), onClick = onChangePassword)
                            Spacer(Modifier.height(8.dp))
                            TvButton(
                                if (confirmLogout) t("confirm_logout_again") else t("logout"),
                                onClick = { if (confirmLogout) vm.logout() else confirmLogout = true },
                            )
                        }
                    }
                }
            }
            TvButton(t("back"), onClick = onBack)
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
            // 2.52-3：展开态不再切第二底色，焦点只留唯一 2dp 白环
            .background(TvSpec.Card)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            )
            .padding(14.dp)
            .onFocusChanged { focused = it.isFocused }
            .clickableTvRequester { onToggle(if (isOpen) "" else key) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
            Text(if (isOpen) t("collapse_label") else t("expand_label"), color = TvSpec.Dim, fontSize = fs(18f))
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
    val lang = LocalUiLang.current
    var oldPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var newPw2 by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val firstField = remember { FocusRequester() }
    var firstFieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        anchorFocus(firstField, isFocused = { firstFieldFocused }, attempts = 16, intervalMs = 40L)
    }

    fun submit() {
        when {
            oldPw.isBlank() || newPw.isBlank() -> { msg = I18n.t(lang, "err_fill_all"); return }
            newPw.length !in 6..12 || !newPw.all { it.isLetterOrDigit() } -> { msg = I18n.t(lang, "err_new_password"); return }
            newPw != newPw2 -> { msg = I18n.t(lang, "err_new_password_mismatch"); return }
        }
        busy = true
        vm.changePassword(oldPw, newPw) { error ->
            busy = false
            if (error == null) { msg = I18n.t(lang, "change_success"); onDone() } else msg = I18n.localizeMessage(lang, error)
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
            Text(t("change_password"), color = TvSpec.Text, fontSize = fs(32f), fontWeight = FontWeight.Bold)
            Box(Modifier.width(680.dp).heightIn(max = 460.dp).verticalScroll(rememberScrollState()).background(TvSpec.Panel, RoundedCornerShape(16.dp)).padding(24.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvField(
                        t("field_old_password"), oldPw, { oldPw = it }, firstField,
                        password = true,
                        onFocusChanged = { firstFieldFocused = it },
                    )
                    TvField(t("field_new_password"), newPw, { newPw = it }, password = true)
                    TvField(t("field_new_password2"), newPw2, { newPw2 = it }, password = true)
                    if (msg.isNotBlank()) Text(msg, color = TvSpec.Text, fontSize = fs(18f))
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        TvButton(if (busy) t("submitting") else t("confirm_change"), primary = true, enabled = !busy, onClick = { submit() })
                        TvButton(t("back"), onClick = onDone)
                    }
                }
            }
        }
    }
}
