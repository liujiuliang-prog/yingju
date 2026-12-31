package com.truegrid.pinwei.tvnative

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.VideoItem
import com.truegrid.pinwei.tvnative.data.WorkItem
import com.truegrid.pinwei.tvnative.player.NativePlayer
import com.truegrid.pinwei.tvnative.player.NoPlayerHint
import com.truegrid.pinwei.tvnative.player.PlayerRouter
import com.truegrid.pinwei.tvnative.ui.AccountMenuScreen
import com.truegrid.pinwei.tvnative.ui.AuthFormScreen
import com.truegrid.pinwei.tvnative.ui.FontSize
import com.truegrid.pinwei.tvnative.ui.ThemeMode
import com.truegrid.pinwei.tvnative.ui.UiLang
import com.truegrid.pinwei.tvnative.ui.ChangePasswordScreen
import com.truegrid.pinwei.tvnative.ui.DetailScreen
import com.truegrid.pinwei.tvnative.ui.InfoScreen
import com.truegrid.pinwei.tvnative.ui.InfoKind
import com.truegrid.pinwei.tvnative.ui.MainScaffold
import com.truegrid.pinwei.tvnative.ui.MeScreen
import com.truegrid.pinwei.tvnative.ui.PersonDetailScreen
import com.truegrid.pinwei.tvnative.ui.PinweiTvTheme
import com.truegrid.pinwei.tvnative.ui.RailTab
import com.truegrid.pinwei.tvnative.ui.SearchScreen
import com.truegrid.pinwei.tvnative.ui.TasteQuizScreen
import com.truegrid.pinwei.tvnative.ui.RemoteInputPanel
import com.truegrid.pinwei.tvnative.ui.ScanLoginPanel
import com.truegrid.pinwei.tvnative.ui.LocalTvFocusAnchor
import com.truegrid.pinwei.tvnative.ui.TvFocusAnchorStore
import com.truegrid.pinwei.tvnative.ui.TvInputMode
import com.truegrid.pinwei.tvnative.ui.anchorFocus
import com.truegrid.pinwei.tvnative.ui.clickableTvRequester
import com.truegrid.pinwei.tvnative.ui.isDpadInputKey
import com.truegrid.pinwei.tvnative.ui.translateRemoteKey
import com.truegrid.pinwei.tvnative.ui.tvInputModeArbitrator
import com.truegrid.pinwei.tvnative.ui.UpdateDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    // 与 HomeScreen 内 viewModel() 同为 Activity scope，拿到同一实例
    private val inputVm: MainViewModel by viewModels()

    // 当前是否在根路由（用于鼠标右键防误退）；由 Compose 导航状态回调更新
    @Volatile
    private var atRoot = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 阶段 B：注入 TokenStore 并用本地 token 恢复登录态（异步验票）
        inputVm.init(applicationContext)
        // 规范 3.1：DPAD_MODE 隐藏鼠标光标（API 30+），MOUSE_MODE 恢复；低版本靠清 Hover 态实现
        lifecycleScope.launch {
            inputVm.inputMode.collect { mode ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val type = if (mode == TvInputMode.Dpad) PointerIcon.TYPE_NULL else PointerIcon.TYPE_ARROW
                    window.decorView.pointerIcon = PointerIcon.getSystemIcon(this@MainActivity, type)
                }
            }
        }
        setContent {
            val langCode by inputVm.uiLangCode.collectAsState()
            val fontSizeKey by inputVm.fontSizeKey.collectAsState()
            val themeKey by inputVm.themeModeKey.collectAsState()
            val inputMode by inputVm.inputMode.collectAsState()
            val lang = UiLang.fromCode(langCode) ?: UiLang.detectSystemLang()
            PinweiTvTheme(
                lang = lang,
                fontSize = FontSize.fromKey(fontSizeKey),
                themeMode = ThemeMode.fromKey(themeKey),
                inputMode = inputMode,
            ) {
                PinweiTvApp(
                    inputVm = inputVm,
                    onRootChanged = { atRoot = it },
                    onExit = { finish() },
                )
            }
        }
    }

    /**
     * 规范 3.1 / 3.2：国产 2.4G 飞鼠多走 View 层 ACTION_HOVER_MOVE / ACTION_SCROLL，
     * Compose 的 pointerInput Enter/Exit 未必收到 → 在此做 Deadzone 过滤后切 Pointer 模式。
     * 飞鼠静置 1~3px 微抖不打断遥控器；滚轮是明确指针输入，直接切 Pointer。
     * 只切模式，不消费事件（返回 super），不影响焦点树与点击。
     */
    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
        if (event != null) {
            when (event.action) {
                MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER ->
                    inputVm.reportPointerMove(event.x, event.y)
                MotionEvent.ACTION_SCROLL -> inputVm.setInputMode(TvInputMode.Pointer)
            }
        }
        return super.onGenericMotionEvent(event)
    }

    /**
     * D7/FB-050 + 规范 3.1：鼠标与遥控器统一退出口径——不在 Activity 层吞掉鼠标右键，
     * 两条路径都交给 Compose BackHandler 弹「是否真的退出」确认框（默认「是」）。
     * 全局输入仲裁：任意方向键/OK/返回/标准键盘按下即切 DPAD_MODE，覆盖所有页面，
     * 并清残留 Hover 态与飞鼠位移累计；音量/媒体等系统键不切模式。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 参照 Freshtube：在 Activity 入口统一归一非标遥控器键码，再交给焦点树
        val mapped = translateRemoteKey(event)
        if (mapped.action == KeyEvent.ACTION_DOWN && isDpadInputKey(mapped.keyCode)) {
            inputVm.setInputMode(TvInputMode.Dpad)
        }
        return super.dispatchKeyEvent(mapped)
    }
}

/**
 * 导航状态机（阶段 B 扩展）：
 * - Home：主框架（左边栏 + 内容区）
 * - ScanLogin / AuthForm / Account / ChangePassword：账户覆盖层
 * - Detail / Player：内容覆盖层
 */
private sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data object ScanLogin : Screen
    data object RemoteInput : Screen
    data class AuthForm(val isRegister: Boolean) : Screen
    data object Account : Screen
    data object ChangePassword : Screen
    data class Detail(val item: WorkItem) : Screen
    data class Person(val id: String, val name: String) : Screen
    data class Info(val kind: InfoKind) : Screen
    /** liu 8223950217：TV 端真实口味测试流程 */
    data object TasteQuiz : Screen
    data class Player(val video: VideoItem, val from: WorkItem) : Screen
}

@Composable
private fun PinweiTvApp(
    inputVm: MainViewModel,
    onRootChanged: (Boolean) -> Unit,
    onExit: () -> Unit,
) {
    val focusAnchorStore = remember { TvFocusAnchorStore() }
    CompositionLocalProvider(LocalTvFocusAnchor provides focusAnchorStore) {
        PinweiTvAppContent(
            inputVm = inputVm,
            onRootChanged = onRootChanged,
            onExit = onExit,
            focusAnchorStore = focusAnchorStore,
        )
    }
}

@Composable
private fun PinweiTvAppContent(
    inputVm: MainViewModel,
    onRootChanged: (Boolean) -> Unit,
    onExit: () -> Unit,
    focusAnchorStore: TvFocusAnchorStore,
) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var confirmExit by remember { mutableStateOf(false) }
    var currentTab by remember { mutableStateOf(RailTab.Trend) }   // M8：趋势为默认落点
    val geo by inputVm.geo.collectAsState()
    val isMainland = geo.isMainland
    val routingRules by inputVm.routingRules.collectAsState()
    val auth by inputVm.auth.collectAsState()
    val update by inputVm.update.collectAsState()
    val autoCheck by inputVm.autoCheckUpdate.collectAsState()
    val likedCrew by inputVm.likedCrew.collectAsState()
    val myMarks by inputVm.myMarks.collectAsState()
    // 路由/栏目切换时保存并恢复各页面 rememberSaveable 状态：
    // 从电视剧简介返回趋势/筛选页，类型、模式、题材、排序等条件不复位回电影
    val saveableStateHolder = rememberSaveableStateHolder()

    // R27：进入详情页时按需加载我的标记（仅当已登录且本地为空）
    androidx.compose.runtime.LaunchedEffect(screen, auth.isLoggedIn) {
        if (screen is Screen.Detail && auth.isLoggedIn) inputVm.ensureMarksLoaded()
    }

    // 登录后自动关闭账户覆盖层回首页（M8：趋势为主页，不跳到可能无偏好的推荐页）
    androidx.compose.runtime.LaunchedEffect(auth.isLoggedIn) {
        if (auth.isLoggedIn && (screen is Screen.ScanLogin || screen is Screen.AuthForm)) {
            screen = Screen.Home
            currentTab = RailTab.Trend
        }
    }

    val updateActive = update.info != null && !update.dismissed
    val dialogActive = confirmExit || updateActive

    // 返回键：覆盖层逐层回首页；Home 层弹「是否真的退出」确认框（鼠标与遥控器统一，默认「是」）
    BackHandler(enabled = screen !is Screen.Home && !confirmExit && !updateActive) {
        screen = when (screen) {
            is Screen.Player -> Screen.Detail((screen as Screen.Player).from)
            is Screen.Detail -> Screen.Home
            is Screen.Person -> Screen.Home
            is Screen.Info -> Screen.Home
            is Screen.TasteQuiz -> Screen.Home
            is Screen.ChangePassword -> Screen.Account
            is Screen.Search -> Screen.Home
            is Screen.Account, is Screen.ScanLogin, is Screen.RemoteInput, is Screen.AuthForm -> Screen.Home
            Screen.Home -> Screen.Home
        }
    }
    BackHandler(enabled = screen is Screen.Home && !confirmExit && !updateActive) {
        confirmExit = true
    }
    // 确认框弹出时再按返回键=取消，避免直接闪退
    BackHandler(enabled = confirmExit) {
        confirmExit = false
    }

    // 规范 3.3：打开弹窗时记住触发控件；关闭后按帧重试精准还焦，避免焦点丢失或回到左上角
    LaunchedEffect(dialogActive) {
        if (dialogActive) {
            focusAnchorStore.openDialog()
        } else {
            focusAnchorStore.closeDialog()?.let { anchor ->
                anchorFocus(anchor, attempts = 10, intervalMs = 40L)
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            // 规范 3.1：全局输入仲裁由 Activity 统一驱动，根容器只做 deadzone 过滤兜底，覆盖所有页面
            .tvInputModeArbitrator(
                onDpad = { inputVm.setInputMode(TvInputMode.Dpad) },
                onPointerMove = { x, y -> inputVm.reportPointerMove(x, y) },
                onPointerScroll = { inputVm.setInputMode(TvInputMode.Pointer) },
            )
            // 规范 3.3 焦点锁定：弹窗期间屏蔽底层方向键/确认键（返回键留给 BackHandler 取消弹窗）
            .onPreviewKeyEvent { ev ->
                (dialogActive || focusAnchorStore.dialogOpen) &&
                    ev.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_BACK
            },
    ) {
    val routeStateKey = if (screen is Screen.Home) "home:${currentTab.name}" else screen::class.java.name
    saveableStateHolder.SaveableStateProvider(routeStateKey) {
    when (val s = screen) {
        Screen.Home -> MainScaffold(
            vm = inputVm,
            currentTab = currentTab,
            onTab = { tab ->
                if (tab == RailTab.AccountHelp) {
                    currentTab = RailTab.Trend
                    screen = Screen.Account
                } else currentTab = tab
            },
            onOpenDetail = { screen = Screen.Detail(it) },
            onOpenPerson = { id, name ->
                inputVm.loadPerson(id)
                screen = Screen.Person(id, name)
            },
            onOpenInfo = { kind -> screen = Screen.Info(kind) },
            onOpenRemoteInput = { screen = Screen.RemoteInput },
            onScanLogin = { screen = Screen.ScanLogin },
            onLogin = { screen = Screen.ScanLogin },
            onOpenTasteQuiz = {
                screen = if (auth.isLoggedIn) Screen.TasteQuiz else Screen.ScanLogin
            },
            onPasswordLogin = { screen = Screen.AuthForm(isRegister = false) },
        )

        Screen.Search -> SearchScreen(
            vm = inputVm,
            onOpenDetail = { screen = Screen.Detail(it) },
            onOpenPerson = { id, name ->
                inputVm.loadPerson(id)
                screen = Screen.Person(id, name)
            },
            onRemoteInput = { screen = Screen.RemoteInput },
            auth = auth,
            onScanLogin = { screen = Screen.ScanLogin },
        )

        Screen.ScanLogin -> ScanLoginPanel(
            vm = inputVm,
            onSwitchToPassword = { screen = Screen.AuthForm(isRegister = false) },
            // R38：离开扫码页即停止旧码轮询并清态，避免下次进入残留过期码/旧成功态
            onBack = { inputVm.cancelPairLogin(); screen = Screen.Home },
        )

        Screen.RemoteInput -> RemoteInputPanel(
            vm = inputVm,
            // R49：手机写字板发完词后「去搜索」直达左栏搜索页
            onGoSearch = { screen = Screen.Home; currentTab = RailTab.Search },
            onBack = { screen = Screen.Home },
        )

        is Screen.AuthForm -> AuthFormScreen(
            vm = inputVm,
            isRegister = s.isRegister,
            isMainland = isMainland,
            onBack = { screen = Screen.Home },
        )

        Screen.Account -> {
            // 第二轮规格第四节：双端「我的」固定模板（游客态也可进设置）
            MeScreen(
                vm = inputVm,
                auth = auth,
                onBack = { screen = Screen.Home },
                onChangePassword = { screen = Screen.ChangePassword },
                onOpenInfo = { screen = Screen.Info(it) },
                onScanLogin = { screen = Screen.ScanLogin },
                onPasswordLogin = { screen = Screen.AuthForm(isRegister = false) },
                onOpenTasteQuiz = {
                    screen = if (auth.isLoggedIn) Screen.TasteQuiz else Screen.ScanLogin
                },
            )
        }

        Screen.ChangePassword -> ChangePasswordScreen(
            vm = inputVm,
            onDone = { screen = Screen.Account },
        )

        is Screen.Detail -> DetailScreen(
            item = s.item,
            isMainland = isMainland,
            routingRules = routingRules,
            likedCrew = likedCrew,
            // R27：进入详情即确保我的标记已加载（不覆盖搜索/筛选状态），双胶囊读 marksFull 回显
            mark = myMarks[s.item.itemKey],
            isLoggedIn = auth.isLoggedIn,
            onSubmitMark = { rating, clearRating, watched, cb ->
                inputVm.submitMark(s.item, rating, clearRating, watched, cb)
            },
            onToggleCrewLike = { name, role, cb -> inputVm.toggleCrewLike(name, role, cb) },
            // FB-031：点演职员名字打开人物详情（只有带 person id 的名字才可点开）
            onOpenPerson = { id, name ->
                if (id.isNotBlank()) {
                    inputVm.loadPerson(id)
                    screen = Screen.Person(id, name)
                }
            },
            onBack = { screen = Screen.Home },
            onPlay = { video ->
                val url = PlayerRouter.playableUrl(video)
                if (url != null) {
                    screen = Screen.Player(video, s.item)
                } else {
                    // 002：片花/影评只显式拉 B站系客户端（含规则表下发的 bbll/云电视），
                    // 不弹系统 chooser，避免 ct 全景浏览器/文件浏览器混入。
                    val biliPackages = routingRules.targets
                        .firstOrNull { it.id == "bilibili" }
                        ?.packageCandidates.orEmpty()
                    PlayerRouter.openExternal(
                        context, video,
                        preferBilibili = isMainland,
                        biliPackages = biliPackages,
                    )
                }
            },
        )

        is Screen.Person -> PersonDetailScreen(
            vm = inputVm,
            fallbackName = s.name,
            onOpenWork = { work -> screen = Screen.Detail(work) },
            onBack = { screen = Screen.Home },
        )

        is Screen.Info -> InfoScreen(
            kind = s.kind,
            vm = inputVm,
            auth = auth,
            onBack = { screen = Screen.Home },
            onOpenTasteQuiz = {
                screen = if (auth.isLoggedIn) Screen.TasteQuiz else Screen.ScanLogin
            },
        )

        Screen.TasteQuiz -> TasteQuizScreen(
            vm = inputVm,
            onBack = { screen = Screen.Home },
        )

        is Screen.Player -> {
            val url = PlayerRouter.playableUrl(s.video)
            if (url != null) {
                NativePlayer(url = url)
            } else {
                NoPlayerHint(video = s.video, onBack = { screen = Screen.Detail(s.from) })
            }
        }
    }
    }
    }

    // 全局更新弹窗 / 退出确认框：以覆盖层呈现，底层页面保持组合以支持弹窗关闭后精准还焦
    if (updateActive) {
        confirmExit = false
        onRootChanged(false)   // 更新弹窗期间禁止误退
        UpdateDialog(
            info = update.info!!,
            onDismiss = { inputVm.dismissUpdate() },
        )
    } else if (confirmExit) {
        onRootChanged(false)
        ExitConfirmDialog(
            onConfirm = onExit,
            onCancel = { confirmExit = false },
        )
    } else {
        onRootChanged(screen is Screen.Home)
    }
}

/** D7/FB-050：退出确认弹窗，默认焦点在「是」，再按 OK 才真正退出 */
@Composable
private fun ExitConfirmDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    val yesRequester = remember { FocusRequester() }
    // R33：对话框首帧可能尚未 attach/获焦，按帧重试锚定「是」
    LaunchedEffect(Unit) { com.truegrid.pinwei.tvnative.ui.anchorFocus(yesRequester, attempts = 10) }
    Dialog(onDismissRequest = onCancel) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(com.truegrid.pinwei.tvnative.ui.LocalPalette.current.Panel)
                .border(1.dp, com.truegrid.pinwei.tvnative.ui.LocalPalette.current.Border, RoundedCornerShape(16.dp))
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(com.truegrid.pinwei.tvnative.ui.t("exit_confirm_title"), color = com.truegrid.pinwei.tvnative.ui.LocalPalette.current.Text,
                fontSize = com.truegrid.pinwei.tvnative.ui.fs(26f), fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                ExitConfirmButton(com.truegrid.pinwei.tvnative.ui.t("yes"), primary = true, focusRequester = yesRequester, onClick = onConfirm)
                ExitConfirmButton(com.truegrid.pinwei.tvnative.ui.t("no"), primary = false, onClick = onCancel)
            }
        }
    }
}

@Composable
private fun ExitConfirmButton(
    text: String,
    primary: Boolean,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var mod = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(if (primary) (if (focused) Color(0xFFE8C46A) else Color(0xFFD4AF37)) else Color(0xFF26303F))
        .border(2.dp, if (focused) Color(0xFFF4D98A) else Color.Transparent, RoundedCornerShape(10.dp))
        .scale(if (focused) 1.06f else 1f)
        .padding(horizontal = 36.dp, vertical = 12.dp)
    // R33：requester 必须在 clickable（唯一 focus target）之前
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    mod = mod
        .onFocusChanged { focused = it.isFocused }
        .clickableTvRequester(onClick = onClick)
    Box(mod, contentAlignment = Alignment.Center) {
        val pal = com.truegrid.pinwei.tvnative.ui.LocalPalette.current
        Text(text, color = if (primary) pal.OnAccent else pal.Text, fontSize = com.truegrid.pinwei.tvnative.ui.fs(22f), fontWeight = FontWeight.Bold)
    }
}
