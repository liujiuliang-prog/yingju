@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.TokenStore
import kotlinx.coroutines.launch

/**
 * 双端「我的」固定模板（R56 定稿：新增「应用简介」置于「使用帮助」之上，共 9 项）：
 * ① 账号管理 → ② 切换账号 → ③ 设置 → ④ 更新与下载 →
 * ⑤ 应用简介 → ⑥ 使用帮助 → ⑦ 反馈/投诉 → ⑧ 打赏我们 → ⑨ 登出
 * 层级最多两级；「应用简介」与「使用帮助」相邻；不含「我的库」、不含重复项。
 *
 * R78–R83 焦点模型（v2.64 定稿，详见 docs/我的页面层级树与焦点模型_R78-R83.md）：
 * - L1 我的菜单（9 项）：移动焦点即切换右侧 L2 内容（栏目导航语义，非设置取值）；
 *   按 OK 或 → 进入 L2 首项；按 ← 或 ↑ 首项回左栏「我的」；按 BACK 由根页规则处理（退出确认）。
 * - L2 栏目内容区：进入落首项；按 ← 行首回「当前栏目对应的一级菜单项」（按进入来源，不按坐标）；
 *   按 BACK 回同一父项（不弹退出确认）；L2 内横向按钮用显式 ←/→ 链，不依赖几何就近。
 * - L3 覆盖层（下载应用/修改密码/扫码登录/口味测试等）：BACK 逐层 pop，并由导航层按进入来源
 *   id 还焦到触发控件；绝不把焦点兜底到左栏首项「趋势」而误切栏目。
 * - 设置类可选项（语言/字号）：焦点移动只改焦点态，按 OK 才确认生效（R79/R80）。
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
    /** 2.62-3：嵌入 Home 内容区——不显示覆盖层返回键，首焦锚到 9 项菜单首项 */
    embeddedInHome: Boolean = false,
    railRequester: FocusRequester? = null,
    contentRequester: FocusRequester? = null,
    /** 2.62-10：覆盖层过渡态按 ← 退出并还焦左栏「我的」 */
    onBackToRail: () -> Unit = {},
    /** R81/R82：上层覆盖层或全局弹窗活跃时为 true，禁用本页 L2→L1 的 BACK 拦截，返回键交还上层 */
    backGuardActive: Boolean = false,
) {
    val langCode by vm.uiLangCode.collectAsState()
    val fontSizeKey by vm.fontSizeKey.collectAsState()
    val themeKey by vm.themeModeKey.collectAsState()
    val savedAccounts by vm.savedAccounts.collectAsState()
    var section by remember { mutableStateOf(MeSection.Account) }
    val scope = rememberCoroutineScope()
    val anchorStore = LocalTvFocusAnchor.current
    val backReq = remember { FocusRequester() }
    // R78：嵌入 Home 时首项直接复用左栏→内容区的 contentRequester（唯一 requester，不再叠加第二个）
    val menuRequesters = remember {
        MeSection.entries.map { item ->
            if (item == MeSection.Account && embeddedInHome && contentRequester != null) contentRequester
            else FocusRequester()
        }
    }
    val subFirst = remember { FocusRequester() }
    var backFocused by remember { mutableStateOf(false) }
    var menuHasFocus by remember { mutableStateOf(false) }
    var contentHasFocus by remember { mutableStateOf(false) }

    fun menuRequesterOf(sec: MeSection): FocusRequester =
        menuRequesters.getOrElse(sec.ordinal) { menuRequesters.first() }

    fun refocus(req: FocusRequester, attempts: Int = 10) {
        scope.launch {
            anchorFocus(
                req,
                isFocused = { anchorStore.focusedRequester === req },
                attempts = attempts,
                intervalMs = 24L,
            )
        }
    }

    fun focusMenuOf(sec: MeSection) = refocus(menuRequesterOf(sec))
    fun focusContentFirst() = refocus(subFirst, attempts = 12)

    // 仅覆盖层（独立 MeScreen 页）锚定返回键；嵌入 Home 时移焦只切内容，聚焦留在左栏/菜单
    LaunchedEffect(embeddedInHome) {
        if (!embeddedInHome) {
            anchorFocus(backReq, isFocused = { backFocused })
        }
    }

    // R81/R82/R83：返回键分级 —— L2 内容区 BACK = 回到进入来源的一级菜单项（父项），不弹退出确认；
    // L1 菜单 BACK 不拦截（交还 Activity：根页才弹退出确认）；上层覆盖层活跃时让路给覆盖层 pop。
    BackHandler(enabled = contentHasFocus && !backGuardActive) {
        focusMenuOf(section)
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
            // L1 一级菜单：固定 9 项与顺序；焦点移动即切换 L2 内容（R41 / 2.62-3）；OK 进入 L2 首项
            Column(
                Modifier
                    .width(320.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .focusGroup()
                    .focusRestorer { menuRequesterOf(section) }
                    .onFocusChanged { menuHasFocus = it.hasFocus }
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
                        onClick = { section = item; focusContentFirst() },
                        onFocused = { if (section != item) section = item },
                        requester = menuRequesters[idx],
                        focusId = "me.menu.${item.name}",
                        upRequester = when {
                            idx == 0 && embeddedInHome -> railRequester.orCancel()
                            idx == 0 -> backReq
                            else -> menuRequesters[idx - 1]
                        },
                        downRequester = if (idx < MeSection.entries.lastIndex) menuRequesters[idx + 1] else FocusRequester.Default,
                        leftRequester = if (embeddedInHome) railRequester.orCancel() else FocusRequester.Cancel,
                        onRight = subFirst,
                    )
                }
            }

            // L2 二级内容区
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
                    .testTag("me_content")
                    // R78：内容区还焦失败时兜底回「当前栏目对应的父级菜单项」，绝不落到相邻项
                    .focusRestorer { menuRequesterOf(section) }
                    .onFocusChanged { contentHasFocus = it.hasFocus },
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // R55/R56：应用简介、使用帮助右侧直接渲染正文，不再重复标题与多余按钮
                if (section != MeSection.AppIntro && section != MeSection.Help) {
                    Text(t(section.key), color = TvSpec.Text, fontSize = fs(28f), fontWeight = FontWeight.Bold)
                }
                val parentMenu = menuRequesterOf(section)
                when (section) {
                    MeSection.Account -> AccountSection(
                        vm, auth, onChangePassword, subFirst, onScanLogin, onPasswordLogin, onOpenTasteQuiz,
                        parentMenu,
                    )
                    MeSection.Switch -> SwitchSection(
                        vm, auth, savedAccounts, onScanLogin, onPasswordLogin, subFirst, parentMenu,
                    )
                    MeSection.Settings -> SettingsSection(
                        vm, langCode, fontSizeKey, themeKey, subFirst, parentMenu, { req -> refocus(req) },
                    )
                    MeSection.Update -> UpdateSection(vm, onOpenInfo, subFirst, parentMenu)
                    MeSection.AppIntro -> AppIntroSection(subFirst, parentMenu)
                    MeSection.Help -> HelpSection(subFirst, parentMenu)
                    MeSection.Feedback -> FeedbackSection(vm, auth, subFirst, parentMenu)
                    MeSection.Donate -> FocusableNotice(t("me_donate_placeholder"), subFirst, parentMenu)
                    MeSection.Logout -> LogoutSection(vm, auth, subFirst, parentMenu)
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
    focusId: String,
    upRequester: FocusRequester,
    downRequester: FocusRequester = FocusRequester.Default,
    leftRequester: FocusRequester = FocusRequester.Cancel,
    onRight: FocusRequester,
) {
    var focused by remember { mutableStateOf(false) }
    val mod = Modifier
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
        .testTag("me_menu_${focusId.removePrefix("me.menu.")}")
        .focusProperties {
            left = leftRequester
            up = upRequester.orCancel()
            down = downRequester
            right = onRight.orCancel()
        }
    Row(
        mod
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .semantics { this.selected = isSelected }
            .clickableTvRequester(requester = requester, focusId = focusId, onClick = onClick)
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
private fun FocusableNotice(text: String, requester: FocusRequester, parentMenu: FocusRequester) {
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
            .focusProperties { left = parentMenu }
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
    parentMenu: FocusRequester,
) {
    var notice by remember { mutableStateOf("") }
    val avatarPlaceholder = t("me_avatar_placeholder")
    // R78：每行显式 ←/→ 链，行首 ← 回父级菜单项（按进入来源，不按坐标）
    val loginRow = remember { List(2) { FocusRequester() } }
    val actionRow = remember { List(3) { FocusRequester() } }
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
        // R35：游客态在「我的」一级页（账号管理）直接给出 D-pad 可聚焦的登录入口
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            TvButton(
                t("me_login_scan"), primary = true, focusRequester = first,
                focusId = "me.action.scan_login",
                focusProps = {
                    left = parentMenu
                    right = loginRow[1]
                },
                onClick = onScanLogin,
            )
            TvButton(
                t("me_login_pwd"), focusRequester = loginRow[1],
                focusId = "me.action.pwd_login",
                focusProps = {
                    left = first
                    right = FocusRequester.Cancel
                },
                onClick = onPasswordLogin,
            )
        }
    }
    val tasteReq = if (auth.isLoggedIn) first else actionRow[0]
    val pwdReq = actionRow[1]
    val avatarReq = actionRow[2]
    val pwdFocusProps: (FocusProperties.() -> Unit)? = if (auth.isLoggedIn) {
        {
            left = tasteReq
            right = avatarReq
        }
    } else null
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // liu 8223950217：账号页「口味测试」可聚焦直达
        TvButton(
            if (auth.user?.calibrated == true) t("taste_retry") else t("taste_start"),
            primary = auth.isLoggedIn,
            focusRequester = tasteReq,
            focusId = "me.action.taste_quiz",
            focusProps = {
                left = parentMenu
                // R80：游客态「修改密码」禁用不可聚焦，横向链跳过它直达「修改头像」
                right = if (auth.isLoggedIn) pwdReq else avatarReq
            },
            onClick = onOpenTasteQuiz,
        )
        TvButton(
            t("me_change_password"),
            enabled = auth.isLoggedIn,
            focusRequester = if (auth.isLoggedIn) pwdReq else null,
            focusId = "me.action.change_pwd",
            focusProps = pwdFocusProps,
            onClick = onChangePassword,
        )
        TvButton(
            t("me_change_avatar"),
            focusRequester = avatarReq,
            focusId = "me.action.change_avatar",
            focusProps = {
                left = if (auth.isLoggedIn) pwdReq else tasteReq
                right = FocusRequester.Cancel
            },
            onClick = { notice = avatarPlaceholder },
        )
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
    parentMenu: FocusRequester,
) {
    val swLang = LocalUiLang.current
    val switchedFmt = t("me_switched_to")
    val currentTag = t("me_current_tag")
    val rowReqs = remember(saved.size) { List(saved.size) { List(2) { FocusRequester() } } }
    val otherRow = remember { List(2) { FocusRequester() } }
    fun accountReqOf(i: Int): FocusRequester = if (i == 0) first else rowReqs[i][0]
    Text(t("me_switch_hint"), color = TvSpec.Dim, fontSize = fs(18f))
    var status by remember { mutableStateOf("") }
    saved.forEachIndexed { idx, acc ->
        val accountReq = accountReqOf(idx)
        val removeReq = rowReqs[idx][1]
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(
                acc.username + (if (auth.user?.username == acc.username) currentTag else ""),
                primary = auth.user?.username == acc.username,
                focusRequester = accountReq,
                focusId = "me.action.switch_$idx",
                focusProps = {
                    left = if (idx == 0) parentMenu else accountReqOf(idx - 1)
                    right = removeReq
                },
                onClick = {
                    vm.switchSavedAccount(acc) { err -> status = err?.let { I18n.localizeMessage(swLang, it) } ?: switchedFmt.replace("%s", acc.username) }
                },
            )
            TvButton(
                t("me_remove_account"), focusRequester = removeReq,
                focusId = "me.action.remove_$idx",
                focusProps = {
                    left = accountReq
                    right = FocusRequester.Cancel
                },
                onClick = { vm.removeSavedAccount(acc) },
            )
        }
    }
    val otherScanReq = if (saved.isEmpty()) first else otherRow[0]
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // 游客态（无留底账户）时把二级页首个焦点锚定在扫码登录，保证 ←→ 焦点链不悬空
        TvButton(
            t("me_login_other_scan"), focusRequester = otherScanReq,
            focusId = "me.action.other_scan",
            focusProps = {
                left = parentMenu
                right = otherRow[1]
            },
            onClick = onScanLogin,
        )
        TvButton(
            t("me_login_other_pwd"), focusRequester = otherRow[1],
            focusId = "me.action.other_pwd",
            focusProps = {
                left = otherScanReq
                right = FocusRequester.Cancel
            },
            onClick = onPasswordLogin,
        )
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
    parentMenu: FocusRequester,
    onRefocus: (FocusRequester) -> Unit,
) {
    val lang = UiLang.fromCode(langCode) ?: UiLang.detectSystemLang()
    Text(t("me_language"), color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
    val langOptions = listOf<Pair<String?, String>>(null to t("follow_system")) + UiLang.entries.map { it.code to it.label }
    val langReq = remember { List(6) { FocusRequester() } }
    val fontReq = remember { List(FontSize.entries.size) { FocusRequester() } }
    fun langReqAt(i: Int): FocusRequester = if (i == 0) first else langReq[i]
    val lastLangRowStart = ((langOptions.size - 1) / 2) * 2
    // R79/R80：设置类可选项「移动焦点只改焦点态，OK 确认才生效」；
    // 固定 2 列 × 3 行矩阵（不随字号/语言换行漂移）：左右按线性序跨行贯通全部 6 项，上下按列到达任意项。
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        langOptions.chunked(2).forEachIndexed { rowIdx, rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowItems.forEachIndexed { colIdx, (code, label) ->
                    val i = rowIdx * 2 + colIdx
                    val req = langReqAt(i)
                    TvButton(
                        label,
                        selected = langCode == code,
                        focusRequester = req,
                        focusId = "me.lang.${code ?: "system"}",
                        modifier = Modifier.testTag("me_lang_$i"),
                        focusProps = {
                            left = if (i > 0) langReqAt(i - 1) else parentMenu
                            right = if (i < langOptions.lastIndex) langReqAt(i + 1) else FocusRequester.Cancel
                            up = if (i >= 2) langReqAt(i - 2) else FocusRequester.Cancel
                            // 末行 ↓ 显式接到字号行对应列，保证「上下两条路径都能到达任意项」（R80）
                            down = if (i + 2 < langOptions.size) langReqAt(i + 2)
                            else fontReq[minOf(colIdx, FontSize.entries.lastIndex)]
                        },
                        onClick = {
                            // R79：焦点经过中间项（如韩文）绝不改值，只有 OK 才确认切换
                            if (langCode != code) {
                                vm.setUiLang(code)
                                vm.loadHome()
                                onRefocus(req)
                            }
                        },
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(t("me_font_size"), color = TvSpec.Text, fontSize = fs(22f), fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FontSize.entries.forEachIndexed { i, f ->
            val req = fontReq[i]
            TvButton(
                I18n.fontSizeLabel(lang, f),
                selected = fontSizeKey == f.key,
                labelSize = fontSizeOptionSp(f).sp,
                focusRequester = req,
                focusId = "me.font.${f.key}",
                modifier = Modifier.testTag("me_font_$i"),
                focusProps = {
                    left = if (i == 0) parentMenu else fontReq[i - 1]
                    right = if (i < FontSize.entries.lastIndex) fontReq[i + 1] else FocusRequester.Cancel
                    // ↑ 显式回语言末行对应列（R80 上下按列可达）；↓ 留给后续内容默认搜索
                    up = langReqAt(minOf(lastLangRowStart + i, langOptions.lastIndex))
                    down = FocusRequester.Default
                },
                // R79：字号同为设置类可选项，移焦只预览焦点态，OK 才写档位
                onClick = {
                    if (fontSizeKey != f.key) {
                        vm.setFontSize(f.key)
                        onRefocus(req)
                    }
                },
            )
        }
    }
    // C5（v2.0 拍板）：浅色仅手机端保留，TV 端恒为暗金深色，不展示主题切换行
}

@Composable
private fun UpdateSection(
    vm: MainViewModel,
    onOpenInfo: (InfoKind) -> Unit,
    first: FocusRequester,
    parentMenu: FocusRequester,
) {
    val update by vm.update.collectAsState()
    val downloadReq = remember { FocusRequester() }
    Text(
        "${t("current_version")}：v${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_NAME} (${com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE})",
        color = TvSpec.Dim, fontSize = fs(18f),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        TvButton(
            t("me_check_update"), primary = true, focusRequester = first,
            focusId = "me.action.check_update",
            focusProps = {
                left = parentMenu
                right = downloadReq
            },
            onClick = { vm.checkUpdate(auto = false) },
        )
        TvButton(
            t("me_download_app"), focusRequester = downloadReq,
            focusId = "me.action.download_app",
            modifier = Modifier.testTag("me_download_app"),
            focusProps = {
                left = first
                right = FocusRequester.Cancel
            },
            onClick = { onOpenInfo(InfoKind.AppDownload) },
        )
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

/** 五语「关于应用」定稿（app-about-i18n.md）：六段逐段卡片，首段标语加粗 */
@Composable
private fun AppIntroSection(first: FocusRequester, parentMenu: FocusRequester) {
    val paragraphs = listOf(
        opt("about_app_lead"),
        opt("about_app_p1"), opt("about_app_p2"), opt("about_app_p3"),
        opt("about_app_p4"), opt("about_app_p5"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        paragraphs.forEachIndexed { idx, body ->
            AboutAppCard(
                body = body,
                isLead = idx == 0,
                first = if (idx == 0) first else null,
                parentMenu = parentMenu,
            )
        }
    }
}

/** 关于应用段落卡：焦点语义与 InfoBlockCard 完全一致（2dp 白环 + 1.04 缩放 + 1dp 中性边框） */
@Composable
private fun AboutAppCard(body: String, isLead: Boolean, first: FocusRequester?, parentMenu: FocusRequester) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Panel)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .focusProperties { left = parentMenu }
            .then(if (first != null) Modifier.focusRequester(first) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Text(
            body,
            color = if (focused) TvSpec.FocusText else TvSpec.Text,
            fontSize = fs(if (isLead) 21f else 18f),
            fontWeight = if (isLead) FontWeight.Bold else FontWeight.Normal,
            lineHeight = 28.sp,
        )
    }
}

/** R55：使用帮助右侧即时渲染正文，不再重复标题与「使用帮助」按钮，也不再多按一次确认 */
@Composable
private fun HelpSection(first: FocusRequester, parentMenu: FocusRequester) {
    val lang = LocalUiLang.current
    val blocks = infoBlocks(lang, InfoKind.HelpFeedback,
        com.truegrid.pinwei.tvnative.BuildConfig.VERSION_NAME,
        com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE)
    InfoBlockList(blocks, first, parentMenu)
}

@Composable
private fun InfoBlockList(blocks: List<Pair<String, String>>, first: FocusRequester, parentMenu: FocusRequester) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        blocks.forEachIndexed { idx, (heading, body) ->
            InfoBlockCard(heading, body, if (idx == 0) first else null, parentMenu)
        }
    }
}

@Composable
private fun InfoBlockCard(heading: String, body: String, first: FocusRequester?, parentMenu: FocusRequester) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Panel)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .focusProperties { left = parentMenu }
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
private fun FeedbackSection(
    vm: MainViewModel,
    auth: AuthState,
    first: FocusRequester,
    parentMenu: FocusRequester,
) {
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
            .focusProperties { left = parentMenu }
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
            .focusProperties { left = parentMenu }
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
        focusProps = { left = parentMenu },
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
private fun LogoutSection(
    vm: MainViewModel,
    auth: AuthState,
    first: FocusRequester,
    parentMenu: FocusRequester,
) {
    var confirm by remember { mutableStateOf(false) }
    Text(t("me_logout_hint"), color = TvSpec.Dim, fontSize = fs(18f))
    if (!auth.isLoggedIn) {
        FocusableNotice(t("login_to_sync"), first, parentMenu)
    } else {
        TvButton(
            if (confirm) t("me_logout_confirm") else t("me_logout"),
            primary = true, focusRequester = first,
            focusId = "me.action.logout",
            focusProps = {
                left = parentMenu
                right = FocusRequester.Cancel
            },
            onClick = {
                if (confirm) { vm.logout(); confirm = false } else confirm = true
            },
        )
    }
}
