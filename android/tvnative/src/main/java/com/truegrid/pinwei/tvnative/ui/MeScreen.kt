@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.TokenStore

/**
 * 双端「我的」固定模板（R56 定稿：新增「应用简介」置于「使用帮助」之上，共 9 项）：
 * ① 账号管理 → ② 切换账号 → ③ 设置 → ④ 更新与下载 →
 * ⑤ 应用简介 → ⑥ 使用帮助 → ⑦ 反馈/投诉 → ⑧ 打赏我们 → ⑨ 登出
 * 层级最多两级；「应用简介」与「使用帮助」相邻；不含「我的库」、不含重复项。
 */
enum class MeSection(val key: String) {
    Account("me_account_manage"),
    Switch("me_switch_account"),
    Settings("me_settings"),
    Update("me_update_download"),
    AppIntro("me_app_intro"),
    Help("me_help"),
    Feedback("me_feedback"),
    Donate("me_donate"),
    Logout("me_logout"),
}

/**
 * R40：字号三档选项自身的预览字号（基准 20sp × 档位倍率）。
 * 直接以 sp 传入按钮，不套全局 LocalFontScale，保证「标准 < 大 < 特大」稳定呈现。
 */
internal fun fontSizeOptionSp(f: FontSize): Float = 20f * f.scale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeScreen(
    vm: MainViewModel,
    auth: AuthState,
    onBack: () -> Unit,
    onChangePassword: () -> Unit,
    onOpenInfo: (InfoKind) -> Unit,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    /** liu 8223950217：账号页口味测试入口 */
    onOpenTasteQuiz: () -> Unit = {},
    /** 2.62-3：嵌入 Home 左栏「我的」内容区——不显示覆盖层返回键，首焦锚到 9 项菜单首项 */
    embeddedInHome: Boolean = false,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
    /** 2.62-10：覆盖层过渡态按 ← 退出并还焦左栏「我的」 */
    onBackToRail: () -> Unit = {},
) {
    val langCode by vm.uiLangCode.collectAsState()
    val fontSizeKey by vm.fontSizeKey.collectAsState()
    val themeKey by vm.themeModeKey.collectAsState()
    val savedAccounts by vm.savedAccounts.collectAsState()
    var section by remember { mutableStateOf(MeSection.Account) }
    val backReq = remember { FocusRequester() }
    val menuRequesters = remember { MeSection.entries.map { FocusRequester() } }
    val subFirst = remember { FocusRequester() }
    var backFocused by remember { mutableStateOf(false) }
    var firstMenuFocused by remember { mutableStateOf(false) }
    // R33/R39 + 2.62-3/10：仅覆盖层态锚定返回键；嵌入 Home 时移焦只切内容、聚焦留在左栏，
    // 由左栏 OK 或 → 显式进入 9 项内容（不再自动抢焦，避免 rail_AccountHelp 失焦跳回趋势）
    LaunchedEffect(embeddedInHome) {
        if (!embeddedInHome) {
            anchorFocus(backReq, isFocused = { backFocused })
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        // 顶部轻量账号锚点（仅展示，不可聚焦，避免出现无焦点环的隐形焦点站）
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 18.dp)) {
            if (!embeddedInHome) {
                TvButton(
                    t("back"),
                    onClick = onBack,
                    focusRequester = backReq,
                    onFocusChanged = { backFocused = it },
                    modifier = Modifier.focusProperties { down = menuRequesters.first().orCancel() },
                )
                Spacer(Modifier.width(20.dp))
            }
            // R41：装饰头像改为中性底色 + 细边，不再用强调色实心黄块，避免被误认成焦点
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(TvSpec.Panel)
                    .border(1.dp, TvSpec.Border, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("☺", color = TvSpec.Text, fontSize = fs(24f))
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(t("me_title"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
                Text(
                    if (auth.isLoggedIn && auth.user != null) auth.user!!.username else t("guest"),
                    color = TvSpec.Text, fontSize = fs(18f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            // 一级菜单：固定 9 项与顺序；焦点移动即切换二级内容（R41 / 2.62-3）
            Column(
                Modifier
                    .width(320.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .focusGroup()
                    .focusRestorer { menuRequesters.first() }
                    // 2.62-10：覆盖层过渡态按 ← 等价退出并还焦左栏「我的」（嵌入态由 focusProperties.left 直连左栏）
                    .onPreviewKeyEvent { ev ->
                        if (!embeddedInHome &&
                            ev.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT &&
                            ev.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN
                        ) {
                            onBackToRail()
                            true
                        } else false
                    },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MeSection.entries.forEachIndexed { idx, item ->
                    MeMenuButton(
                        label = t(item.key),
                        isSelected = section == item,
                        onClick = { section = item },
                        onFocused = { if (section != item) section = item },
                        requester = menuRequesters[idx],
                        attachContentRequester = if (idx == 0 && embeddedInHome) contentRequester else null,
                        upRequester = when {
                            idx == 0 && embeddedInHome -> railRequester.orCancel()
                            idx == 0 -> backReq
                            else -> menuRequesters[idx - 1]
                        },
                        leftRequester = if (embeddedInHome) railRequester.orCancel() else FocusRequester.Cancel,
                        onRight = subFirst,
                    )
                }
            }

            // 二级内容区
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(TvSpec.Panel)
                    .border(1.dp, TvSpec.Border, RoundedCornerShape(16.dp))
                    .padding(28.dp)
                    .verticalScroll(rememberScrollState())
                    .focusGroup()
                    .focusRestorer { subFirst },
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // R55/R56：应用简介、使用帮助右侧直接渲染正文，不再重复标题与多余按钮
                if (section != MeSection.AppIntro && section != MeSection.Help) {
                    Text(t(section.key), color = TvSpec.Text, fontSize = fs(28f), fontWeight = FontWeight.Bold)
                }
                when (section) {
                    MeSection.Account -> AccountSection(vm, auth, onChangePassword, subFirst, onScanLogin, onPasswordLogin, onOpenTasteQuiz)
                    MeSection.Switch -> SwitchSection(vm, auth, savedAccounts, onScanLogin, onPasswordLogin, subFirst)
                    MeSection.Settings -> SettingsSection(vm, langCode, fontSizeKey, themeKey, subFirst)
                    MeSection.Update -> UpdateSection(vm, onOpenInfo, subFirst)
                    MeSection.AppIntro -> AppIntroSection(subFirst)
                    MeSection.Help -> HelpSection(subFirst)
                    MeSection.Feedback -> FeedbackSection(vm, auth, subFirst)
                    MeSection.Donate -> FocusableNotice(t("me_donate_placeholder"), subFirst)
                    MeSection.Logout -> LogoutSection(vm, auth, subFirst)
                }
            }
        }
    }
}

/**
 * R39/R41：一级菜单项视觉语义拆分：
 * - 选中态（当前所在栏目）：中性白竖条 + 亮字加粗，不做整块底、不用金色；
 * - 焦点态（遥控器当前所在）：统一白色 2dp 焦点环 + 轻微放大，全屏只此一处「焦点环」。
 */
@Composable
private fun MeMenuButton(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    requester: FocusRequester,
    attachContentRequester: FocusRequester? = null,
    upRequester: FocusRequester,
    leftRequester: FocusRequester = FocusRequester.Cancel,
    onRight: FocusRequester,
) {
    var focused by remember { mutableStateOf(false) }
    var mod = Modifier
        .fillMaxWidth()
        .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
        .clip(RoundedCornerShape(10.dp))
        .background(TvSpec.Card)
        // 2.50-5 / 2.52-3：focused 独享 2dp 白色焦点环；selected 仅左侧竖条 + 文字色，不描边不换底
        .border(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) TvSpec.FocusOutline else TvSpec.Border,
            shape = RoundedCornerShape(10.dp),
        )
        .focusRequester(requester)
        .then(if (attachContentRequester != null) Modifier.focusRequester(attachContentRequester) else Modifier)
        .focusProperties {
            left = leftRequester
            up = upRequester.orCancel()
            right = onRight.orCancel()
        }
    Row(
        mod
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .semantics { this.selected = isSelected }
            .clickableTvRequester(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(4.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (isSelected) TvSpec.Text else Color.Transparent),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(21f),
            fontWeight = if (isSelected || focused) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

/** 无动作信息块（打赏占位 / 游客登出提示）：可聚焦阅读并承接二级区锚点，确保每栏都有焦点落点 */
@Composable
private fun FocusableNotice(text: String, requester: FocusRequester) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Card)
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) TvSpec.FocusOutline else TvSpec.Border,
                RoundedCornerShape(10.dp),
            )
            .focusRequester(requester)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(text, color = if (focused) TvSpec.FocusText else TvSpec.Dim, fontSize = fs(18f),
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun AccountSection(
    vm: MainViewModel,
    auth: AuthState,
    onChangePassword: () -> Unit,
    first: FocusRequester,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    onOpenTasteQuiz: () -> Unit,
) {
    var notice by remember { mutableStateOf("") }
    val avatarPlaceholder = t("me_avatar_placeholder")
    Text(t("me_account_hint"), color = TvSpec.Dim, fontSize = fs(18f))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(TvSpec.Border), contentAlignment = Alignment.Center) {
            Text("☺", color = TvSpec.Text, fontSize = fs(32f))
        }
        Spacer(Modifier.width(16.dp))
        Column {
            Text(if (auth.isLoggedIn) auth.user?.username.orEmpty() else t("guest"), color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
            Text(
                if (auth.isLoggedIn) "ID：${auth.user?.userId.orEmpty()}" else t("login_to_sync"),
                color = TvSpec.Dim, fontSize = fs(16f),
            )
        }
    }
    if (!auth.isLoggedIn) {
        // R35：游客态在「我的」一级页（账号管理）直接给出 D-pad 可聚焦的登录入口，
        // 不再只能绕道「切换账号」二级菜单；栏目/导航口径不变（仍 5 栏、我的 8 项）。
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            TvButton(t("me_login_scan"), primary = true, focusRequester = first, onClick = onScanLogin)
            TvButton(t("me_login_pwd"), onClick = onPasswordLogin)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // liu 8223950217：账号页「口味测试」可聚焦直达，不再显示「入口后续版本开放」
        TvButton(
            if (auth.user?.calibrated == true) t("taste_retry") else t("taste_start"),
            primary = auth.isLoggedIn,
            focusRequester = if (auth.isLoggedIn) first else null,
            onClick = onOpenTasteQuiz,
        )
        TvButton(t("me_change_password"), enabled = auth.isLoggedIn, onClick = onChangePassword)
        TvButton(t("me_change_avatar"), onClick = { notice = avatarPlaceholder })
    }
    if (notice.isNotBlank()) Text(notice, color = TvSpec.Text, fontSize = fs(18f))
}

@Composable
private fun SwitchSection(
    vm: MainViewModel,
    auth: AuthState,
    saved: List<TokenStore.SavedAccount>,
    onScanLogin: () -> Unit,
    onPasswordLogin: () -> Unit,
    first: FocusRequester,
) {
    val swLang = LocalUiLang.current
    val switchedFmt = t("me_switched_to")
    val currentTag = t("me_current_tag")
    Text(t("me_switch_hint"), color = TvSpec.Dim, fontSize = fs(18f))
    var status by remember { mutableStateOf("") }
    saved.forEachIndexed { idx, acc ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(
                acc.username + (if (auth.user?.username == acc.username) currentTag else ""),
                primary = auth.user?.username == acc.username,
                focusRequester = if (idx == 0) first else null,
                onClick = {
                    vm.switchSavedAccount(acc) { err -> status = err?.let { I18n.localizeMessage(swLang, it) } ?: switchedFmt.replace("%s", acc.username) }
                },
            )
            TvButton(t("me_remove_account"), onClick = { vm.removeSavedAccount(acc) })
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // 游客态（无留底账户）时把二级页首个焦点锚定在扫码登录，保证 ←→ 焦点链不悬空
        TvButton(t("me_login_other_scan"), focusRequester = if (saved.isEmpty()) first else null, onClick = onScanLogin)
        TvButton(t("me_login_other_pwd"), onClick = onPasswordLogin)
    }
    if (status.isNotBlank()) Text(status, color = TvSpec.Text, fontSize = fs(18f))
}

@Composable
private fun SettingsSection(
    vm: MainViewModel,
    langCode: String?,
    fontSizeKey: String,
    themeKey: String,
    first: FocusRequester,
) {
    val lang = UiLang.fromCode(langCode) ?: UiLang.detectSystemLang()
    Text(t("me_language"), color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
    val langOptions = listOf<Pair<String?, String>>(null to t("follow_system")) + UiLang.entries.map { it.code to it.label }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        langOptions.forEachIndexed { idx, (code, label) ->
            // R44/R58 统一「移动焦点即确认」：语言选项亦移入即生效，不再保留 OK 例外；
            // 五语选项按固定位置排列，语言重建后焦点仍留在原位置。
            TvButton(label, selected = langCode == code,
                focusRequester = if (idx == 0) first else null,
                onClick = { vm.setUiLang(code); vm.loadHome() },
                onFocused = { if (langCode != code) { vm.setUiLang(code); vm.loadHome() } })
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(t("me_font_size"), color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FontSize.entries.forEach { f ->
            // R40：选项文字按各自档位倍率固定渲染（20sp × scale），不套全局字号，直观展示 标准 < 大 < 特大
            TvButton(
                I18n.fontSizeLabel(lang, f),
                selected = fontSizeKey == f.key,
                labelSize = fontSizeOptionSp(f).sp,
                onClick = { vm.setFontSize(f.key) },
                // R44：字号档位焦点移入即生效预览，无需 OK
                onFocused = { if (fontSizeKey != f.key) vm.setFontSize(f.key) },
            )
        }
    }
    // C5（v2.0 拍板）：浅色仅手机端保留，TV 端恒为暗金深色，不展示主题切换行（同时减少空白、符合 R67）
}

@Composable
private fun UpdateSection(vm: MainViewModel, onOpenInfo: (InfoKind) -> Unit, first: FocusRequester) {
    val update by vm.update.collectAsState()
    Text(
        "${t("current_version")}：v${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_NAME} (${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE})",
        color = TvSpec.Dim, fontSize = fs(18f),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        TvButton(t("me_check_update"), primary = true, focusRequester = first,
            onClick = { vm.checkUpdate(auto = false) })
        TvButton(t("me_download_app"), onClick = { onOpenInfo(InfoKind.AppDownload) })
    }
    // R42：检查更新必须有可见结果（检查中 / 已是最新 / 发现新版本 / 失败原因），不再静默
    val status: String? = when {
        update.checking -> t("update_checking")
        update.error != null -> "${t("update_check_failed")}：${update.error}"
        update.info != null -> {
            val v = update.info!!.latestVersion.ifBlank { update.info!!.latestCode.toString() }
            "${t("update_found_new")} v$v"
        }
        update.checkedOnce && update.upToDate -> t("update_already_latest")
        else -> null
    }
    if (status != null) {
        Text(
            status,
            color = if (update.error != null) TvSpec.Danger else TvSpec.Text,
            fontSize = fs(19f),
        )
    }
}

/** R56：应用简介——介绍产品定位、多源烂片口径、双端同源与遥控器交互 */
@Composable
private fun AppIntroSection(first: FocusRequester) {
    val blocks = listOf(
        opt("app_intro_title") to opt("app_intro_p1"),
        t("me_title") to opt("app_intro_p2"),
        t("tab_search") to opt("app_intro_p3"),
    )
    InfoBlockList(blocks, first)
}

/** R55：使用帮助右侧即时渲染正文，不再重复标题与「使用帮助」按钮，也不再多按一次确认 */
@Composable
private fun HelpSection(first: FocusRequester) {
    val lang = LocalUiLang.current
    val blocks = infoBlocks(lang, InfoKind.HelpFeedback,
        com.truegrid.pinwei.tvnative.BuildConfig.VERSION_NAME,
        com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE)
    InfoBlockList(blocks, first)
}

@Composable
private fun InfoBlockList(blocks: List<Pair<String, String>>, first: FocusRequester) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        blocks.forEachIndexed { idx, (heading, body) ->
            InfoBlockCard(heading, body, if (idx == 0) first else null)
        }
    }
}

@Composable
private fun InfoBlockCard(heading: String, body: String, first: FocusRequester?) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Panel)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .then(if (first != null) Modifier.focusRequester(first) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(heading, color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(20f), fontWeight = FontWeight.Bold)
        Text(body, color = TvSpec.Text, fontSize = fs(17f))
    }
}

@Composable
private fun FeedbackSection(vm: MainViewModel, auth: AuthState, first: FocusRequester) {
    var content by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var contentFocused by remember { mutableStateOf(false) }
    var contactFocused by remember { mutableStateOf(false) }
    val username = auth.user?.username ?: t("guest")
    val sentLabel = opt("feedback_sent")
    Text("${t("me_feedback_auto_user")}：$username", color = TvSpec.Text, fontSize = fs(18f))
    TextField(
        value = content, onValueChange = { content = it; status = "" },
        label = { Text(t("me_feedback_content")) },
        // 二级区首焦点落在内容输入框（提交按钮在内容为空时禁用，不能作为焦点锚点）
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 160.dp)
            .focusRequester(first)
            .onFocusChanged { contentFocused = it.isFocused }
            // 2.50-5：全端唯一 2dp FocusOutline 焦点环，不用金色下划线
            .border(
                width = if (contentFocused) 2.dp else 1.dp,
                color = if (contentFocused) TvSpec.FocusOutline else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            ),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = TvSpec.Card, unfocusedContainerColor = TvSpec.Card,
            focusedTextColor = TvSpec.Text, unfocusedTextColor = TvSpec.Text,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            cursorColor = TvSpec.Text,
        ),
    )
    TextField(
        value = contact, onValueChange = { contact = it; status = "" },
        label = { Text(t("me_feedback_contact")) },
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { contactFocused = it.isFocused }
            .border(
                width = if (contactFocused) 2.dp else 1.dp,
                color = if (contactFocused) TvSpec.FocusOutline else TvSpec.Border,
                shape = RoundedCornerShape(10.dp),
            ),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = TvSpec.Card, unfocusedContainerColor = TvSpec.Card,
            focusedTextColor = TvSpec.Text, unfocusedTextColor = TvSpec.Text,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            cursorColor = TvSpec.Text,
        ),
    )
    TvButton(t("feedback_submit"), primary = true,
        enabled = content.isNotBlank() && !sending,
        onClick = {
            sending = true
            vm.submitFeedback(content, contact) { err ->
                sending = false
                status = err ?: sentLabel
                if (err == null) { content = ""; contact = "" }
            }
        })
    if (status.isNotBlank()) Text(status, color = TvSpec.Text, fontSize = fs(18f))
}

@Composable
private fun LogoutSection(vm: MainViewModel, auth: AuthState, first: FocusRequester) {
    var confirm by remember { mutableStateOf(false) }
    Text(t("me_logout_hint"), color = TvSpec.Dim, fontSize = fs(18f))
    if (!auth.isLoggedIn) {
        FocusableNotice(t("login_to_sync"), first)
    } else {
        TvButton(
            if (confirm) t("me_logout_confirm") else t("me_logout"),
            primary = true, focusRequester = first,
            onClick = {
                if (confirm) { vm.logout(); confirm = false } else confirm = true
            },
        )
    }
}
