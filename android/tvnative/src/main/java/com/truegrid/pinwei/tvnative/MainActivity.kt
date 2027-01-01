package com.truegrid.pinwei.tvnative

import android.os.Build
import android.os.Bundle
import android.view.InputDevice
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
import com.truegrid.pinwei.tvnative.ui.homeShouldBlockKeys
import com.truegrid.pinwei.tvnative.ui.isDpadInputKey
import com.truegrid.pinwei.tvnative.ui.isRemoteKeySource
import com.truegrid.pinwei.tvnative.ui.overlayShouldBlockKeys
import com.truegrid.pinwei.tvnative.ui.translateRemoteKey
import com.truegrid.pinwei.tvnative.ui.tvInputModeArbitrator
import com.truegrid.pinwei.tvnative.ui.UpdateDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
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
    /** 鼠标右键 = 系统返回：先收起筛选下拉/关闭弹窗/逐层回退，不直接退出应用 */
    private fun handleMouseSecondaryClick(event: MotionEvent): Boolean {
        // minSdk 21 兼容：用 buttonState（API 14+）判断右键按下，不调用 API 23 的 actionButton
        if (event.action == MotionEvent.ACTION_BUTTON_PRESS &&
            (event.buttonState and MotionEvent.BUTTON_SECONDARY) != 0
        ) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return false
    }

    /** 统一上报指针事件：在 View 层消费前完成 Deadzone 过滤与模式切换 */
    private fun reportActivityPointerEvent(ev: MotionEvent) {
        when (ev.action) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER ->
                inputVm.reportPointerMove(ev.x, ev.y)
            MotionEvent.ACTION_SCROLL, MotionEvent.ACTION_BUTTON_PRESS -> {
                inputVm.setInputMode(TvInputMode.Pointer)
                inputVm.reportPointerMove(ev.x, ev.y)
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // 部分 2.4G 飞鼠 / 有线鼠标走 Touch 路径（SOURCE_MOUSE / SOURCE_TOUCHPAD），
        // 必须在 View 层消费前切 Pointer，否则 Dpad 模式下 TYPE_NULL 隐藏光标且点击不落焦。
        if ((ev.source and (
                InputDevice.SOURCE_MOUSE or
                    InputDevice.SOURCE_MOUSE_RELATIVE or
                    InputDevice.SOURCE_TOUCHPAD
                )) != 0
        ) {
            inputVm.setInputMode(TvInputMode.Pointer)
            when (ev.action) {
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP ->
                    inputVm.reportPointerMove(ev.x, ev.y)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (handleMouseSecondaryClick(ev)) return true
        reportActivityPointerEvent(ev)
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
        if (event != null) {
            if (handleMouseSecondaryClick(event)) return true
            reportActivityPointerEvent(event)
        }
        return super.onGenericMotionEvent(event)
    }

    /**
     * D7/FB-050 + 规范 3.1：鼠标与遥控器统一退出口径——两条路径都交给 Compose BackHandler
     * 弹「是否真的退出」确认框（默认「是」）。
     * 全局输入仲裁：仅遥控器/键盘按下切 DPAD_MODE 并清飞鼠位移累计；
     * 来自鼠标/飞鼠（source 含 SOURCE_MOUSE/TOUCHPAD）的按键一律保持 POINTER_MODE，
     * 避免光标被 TYPE_NULL 隐藏造成「全局鼠标失灵」；音量/媒体等系统键不切模式。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // 参照 Freshtube：在 Activity 入口统一归一非标遥控器键码，再交给焦点树
        val mapped = translateRemoteKey(event)
        if (mapped.action == KeyEvent.ACTION_DOWN && isDpadInputKey(mapped.keyCode)) {
            inputVm.setInputMode(
                if (isRemoteKeySource(mapped.source)) TvInputMode.Dpad else TvInputMode.Pointer,
            )
        }
        return super.dispatchKeyEvent(mapped)
    }
}

/**
 * 导航状态机（阶段 B 扩展）：
 * - Home：主框架（左边栏 + 内容区），常驻组合树，覆盖层返回时不卸载
 * - ScanLogin / AuthForm / Account / ChangePassword：账户覆盖层
 * - Detail / Player / Person / Info / TasteQuiz / Search：内容/功能覆盖层
 *
 * liu 8242315930：从简介/播放器等覆盖层逐层返回时，Home 与子屏状态（tab、榜单/筛选、
 * 列表滚动位置、焦点）必须完整保留，因此改由 [TvNav] 栈管理覆盖层，Home 永不出栈。
 */
/** R78：覆盖层返回锚点 = 进入来源（语义 id + 触发控件 requester） */
internal data class ReturnAnchor(val requester: FocusRequester?, val focusId: String?)

internal sealed interface Screen {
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

/**
 * 导航栈纯逻辑（便于 JVM 单测覆盖「逐层返回 / HOME 常驻 / 状态 key 稳定」）：
 * - 栈底恒为 [Screen.Home]；其余元素为叠加渲染的覆盖层；
 * - BACK 只 pop 顶层，Home 永不卸载；显式「回首页」才 [reset]。
 */
internal object TvNav {
    fun push(stack: List<Screen>, screen: Screen): List<Screen> = stack + screen

    fun pop(stack: List<Screen>): List<Screen> =
        if (stack.size > 1) stack.dropLast(1) else stack

    fun reset(stack: List<Screen>): List<Screen> = listOf(stack.firstOrNull() ?: Screen.Home)

    fun isOverlay(stack: List<Screen>): Boolean = stack.size > 1

    /** 覆盖层 rememberSaveable 的作用域 key：只与层级与路由身份相关，不随 Home 状态变化 */
    fun stateKey(index: Int, screen: Screen): String = when (screen) {
        is Screen.Detail -> "overlay:$index:detail:${screen.item.itemKey}"
        is Screen.Person -> "overlay:$index:person:${screen.id}"
        is Screen.Info -> "overlay:$index:info:${screen.kind.name}"
        is Screen.AuthForm -> "overlay:$index:auth:${screen.isRegister}"
        is Screen.Player -> "overlay:$index:player:${screen.video.videoid}"
        else -> "overlay:$index:${screen::class.java.simpleName}"
    }
}

@Composable
internal fun PinweiTvApp(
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
internal fun PinweiTvAppContent(
    inputVm: MainViewModel,
    onRootChanged: (Boolean) -> Unit,
    onExit: () -> Unit,
    focusAnchorStore: TvFocusAnchorStore,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    // liu 8242315930：Home 常驻 + 覆盖层栈。栈底 Home 永不出栈，返回时子屏 remember 状态与焦点天然保留。
    var navStack by remember { mutableStateOf(listOf<Screen>(Screen.Home)) }
    val screen = navStack.last()
    val overlayActive = TvNav.isOverlay(navStack)
    var confirmExit by remember { mutableStateOf(false) }
    // 2.62-2 / R78：逐层还焦——每 push 一层记录「进入来源」(语义 id + 触发控件 requester)，
    // 每次 pop 按 id 解析目标并在覆盖层卸载前预聚焦，再校验焦点确实落到目标上（不按坐标就近落焦）。
    val returnAnchors = remember { mutableStateListOf<ReturnAnchor?>(null) }
    val pendingReturnAnchor = remember { mutableStateOf<FocusRequester?>(null) }
    var returnToken by remember { mutableIntStateOf(0) }
    // R82：还焦窗口内暂停左栏「移焦即切栏」，杜绝覆盖层卸载时 Compose 把焦点兜底到左栏首项「趋势」
    var restoringFocus by remember { mutableStateOf(false) }
    // currentTab 持久化：进程回收后仍恢复进入前的 tab（与 Trend/Discover 各自的 rememberSaveable 筛选条件配合）
    var currentTab by rememberSaveable { mutableStateOf(RailTab.Trend) }   // M8：趋势为默认落点
    fun push(s: Screen) {
        returnAnchors.add(ReturnAnchor(focusAnchorStore.currentAnchor(), focusAnchorStore.currentAnchorId()))
        navStack = TvNav.push(navStack, s)
    }
    fun pop() {
        if (navStack.size <= 1) return
        val raw = if (returnAnchors.size > 1) returnAnchors.removeAt(returnAnchors.lastIndex) else null
        // R78：记住的是「进入来源」的父级/触发项 id，同一 id 以最新注册 requester 为准
        val target = focusAnchorStore.resolveAnchor(raw?.requester, raw?.focusId)
        // R81/R82：覆盖层仍在树上时先把焦点还给来源控件——否则卸载瞬间 Compose 会把焦点
        // 兜底到根层第一个可聚焦项（左栏「趋势」），触发切栏并把还焦目标带出组合树
        if (target != null) runCatching { target.requestFocus() }
        restoringFocus = true
        navStack = TvNav.pop(navStack)
        pendingReturnAnchor.value = target
        returnToken += 1
    }
    fun resetToHome() {
        navStack = TvNav.reset(navStack)
        while (returnAnchors.size > 1) returnAnchors.removeAt(returnAnchors.lastIndex)
        pendingReturnAnchor.value = null
        restoringFocus = false
        focusAnchorStore.resetDialog()
    }
    // 注意：不能把 pendingReturnAnchor 本身当 LaunchedEffect key 并在 effect 里置空——
    // 写入 key 会重组并取消正在跑的重试协程（R78 还焦偶发失败的老根因之一）。
    LaunchedEffect(returnToken) {
        if (returnToken == 0) return@LaunchedEffect
        val anchor = pendingReturnAnchor.value
        if (anchor != null) {
            var tries = 0
            while (tries < 20 && focusAnchorStore.focusedRequester !== anchor) {
                withFrameNanos { }
                runCatching { anchor.requestFocus() }
                tries++
                delay(32L)
            }
        }
        pendingReturnAnchor.value = null
        restoringFocus = false
    }
    val geo by inputVm.geo.collectAsState()
    val isMainland = geo.isMainland
    val routingRules by inputVm.routingRules.collectAsState()
    val auth by inputVm.auth.collectAsState()
    val update by inputVm.update.collectAsState()
    val autoCheck by inputVm.autoCheckUpdate.collectAsState()
    val likedCrew by inputVm.likedCrew.collectAsState()
    val crewLikeBusy by inputVm.crewLikeBusy.collectAsState()
    val myMarks by inputVm.myMarks.collectAsState()
    // 路由/栏目切换时保存并恢复各页面 rememberSaveable 状态：
    // 从电视剧简介返回趋势/筛选页，类型、模式、题材、排序等条件不复位回电影
    val saveableStateHolder = rememberSaveableStateHolder()

    // R27：进入详情页时按需加载我的标记（仅当已登录且本地为空）
    LaunchedEffect(screen, auth.isLoggedIn) {
        if (screen is Screen.Detail && auth.isLoggedIn) inputVm.ensureMarksLoaded()
    }

    // 登录后自动关闭账户覆盖层回 Home，但不重置 currentTab（liu 8242315930 §4：只有显式回首页才改默认 tab）
    LaunchedEffect(auth.isLoggedIn) {
        if (auth.isLoggedIn && (screen is Screen.ScanLogin || screen is Screen.AuthForm)) {
            resetToHome()
        }
    }

    val updateActive = update.info != null && !update.dismissed
    val dialogActive = confirmExit || updateActive
    // 2.54-17 根因 C：dialogOpen 已状态化，组合期读取可订阅重组，避免 keysBlocked 粘滞吞键
    val keysBlocked = homeShouldBlockKeys(overlayActive, dialogActive, focusAnchorStore.dialogOpen)

    // 返回键：覆盖层逐层 pop（Player→Detail→列表…）；Home 层弹「是否真的退出」确认框
    BackHandler(enabled = navStack.size > 1 && !confirmExit && !updateActive) {
        pop()
    }
    BackHandler(enabled = !overlayActive && !confirmExit && !updateActive) {
        confirmExit = true
    }
    // 确认框弹出时再按返回键=取消；2.62-4：取消后焦点仍留当前一级栏目内容区（不切趋势、不闪退）
    BackHandler(enabled = confirmExit) {
        confirmExit = false
    }

    // 规范 3.3：弹窗打开时记住触发控件；关闭后按帧重试精准还焦，并确保 dialogOpen 可靠复位（2.62-10）
    LaunchedEffect(dialogActive) {
        if (dialogActive) {
            focusAnchorStore.openDialog()
        } else {
            focusAnchorStore.closeDialog()?.let { anchor ->
                anchorFocus(anchor, attempts = 10, intervalMs = 40L)
            }
            focusAnchorStore.resetDialog()
        }
    }

    // 2.62-10：覆盖层进出强制复位 dialogOpen，杜绝粘滞吞方向键；逐层还焦已由 [returnAnchors] 承担
    LaunchedEffect(overlayActive) {
        focusAnchorStore.resetDialog()
        focusAnchorStore.overlayOpen = overlayActive
    }

    Box(
        Modifier
            .fillMaxSize()
            // 规范 3.1：全局输入仲裁由 Activity 统一驱动，根容器只做 deadzone 过滤兜底，覆盖所有页面
            .tvInputModeArbitrator(
                onDpad = { inputVm.setInputMode(TvInputMode.Dpad) },
                onPointerMove = { x, y -> inputVm.reportPointerMove(x, y) },
                onPointerScroll = { inputVm.setInputMode(TvInputMode.Pointer) },
            ),
    ) {
        // ── Home 常驻层：覆盖层进出永不卸载，tab / 榜单 / 筛选 / 滚动位置 / 焦点节点天然保留 ──
        Box(
            Modifier
                .fillMaxSize()
                // 规范 3.3 + liu 8242315930 §2：覆盖层/弹窗期间屏蔽底层方向键/OK（返回键留给 BackHandler）
                .onPreviewKeyEvent { ev ->
                    homeShouldBlockKeys(overlayActive, dialogActive, focusAnchorStore.dialogOpen) &&
                        ev.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_BACK
                },
        ) {
            // 2.49-9：Home 这层不得按 currentTab 重新 key SaveableStateProvider。
            // 之前按 currentTab 包住整个 MainScaffold，切栏时 ReusableContent 反激活/重激活，
            // 焦点被清掉又落回左栏「趋势」，onFocused 立刻把 currentTab 写回 Trend，导致其余栏目全进不去。
            // 各栏目状态改由 MainScaffold 内部仅对内容区保存/恢复，左栏焦点节点保持稳定。
            MainScaffold(
                vm = inputVm,
                currentTab = currentTab,
                // 2.59-1：焦点移入左栏任意项（含「我的」）统一只切右侧内容，绝不 push 覆盖层
                onTab = { tab -> currentTab = tab },
                // 2.62-3：「我的」OK 与移焦一致，仅确认右侧 9 项内容，绝不 push 覆盖层
                onConfirm = { tab -> currentTab = tab },
                onOpenDetail = { push(Screen.Detail(it)) },
                onOpenPerson = { id, name ->
                    inputVm.loadPerson(id)
                    push(Screen.Person(id, name))
                },
                onOpenInfo = { kind -> push(Screen.Info(kind)) },
                onOpenRemoteInput = { push(Screen.RemoteInput) },
                onScanLogin = { push(Screen.ScanLogin) },
                onLogin = { push(Screen.ScanLogin) },
                onOpenTasteQuiz = {
                    push(if (auth.isLoggedIn) Screen.TasteQuiz else Screen.ScanLogin)
                },
                onPasswordLogin = { push(Screen.AuthForm(isRegister = false)) },
                onChangePassword = { push(Screen.ChangePassword) },
                // R81/R82：覆盖层/弹窗/还焦窗口内，左栏兜底焦点不得触发切栏；「我的」L2 BACK 让路给上层
                railSwitchEnabled = !overlayActive && !dialogActive && !restoringFocus,
                backGuardActive = overlayActive || dialogActive,
            )
        }

        // ── 覆盖层：按栈顺序叠加渲染，BACK 逐层 pop，Home 始终在第 0 层 ──
        navStack.drop(1).forEachIndexed { index, s ->
            val isTop = index == navStack.size - 2
            val stateKey = TvNav.stateKey(index, s)
            androidx.compose.runtime.key(stateKey) {
                // 2.54-17 根因 A：删除 1dp 不可见 entryRequester 与一次性盲移 moveFocus(Down)。
                // 改为每个覆盖层页面自身 anchorFocus 到第一个可见可聚焦控件并带 isFocused 校验。
                saveableStateHolder.SaveableStateProvider(stateKey) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(com.truegrid.pinwei.tvnative.ui.TvSpec.Bg)
                            // 2.52-5：顶层层只在全局弹窗/页内弹窗打开时屏蔽方向键/OK；
                            // 不能再把 overlayActive 自身算入，否则顶层覆盖层自己也被吞键。
                            .onPreviewKeyEvent { ev ->
                                overlayShouldBlockKeys(isTop, dialogActive, focusAnchorStore.dialogOpen) &&
                                    ev.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_BACK
                            },
                    ) {
                        OverlayContent(
                            s = s,
                            inputVm = inputVm,
                            context = context,
                            isMainland = isMainland,
                            routingRules = routingRules,
                            auth = auth,
                            likedCrew = likedCrew,
                            myMarks = myMarks,
                            push = { push(it) },
                            pop = { pop() },
                            cancelPairLogin = { inputVm.cancelPairLogin() },
                            goSearch = { currentTab = RailTab.Search; resetToHome() },
                            onBackToMeRail = { currentTab = RailTab.AccountHelp; pop() },
                            accountBackGuard = navStack.size > 2 || dialogActive,
                        )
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
        onRootChanged(!overlayActive)
    }
}

/** 覆盖层内容路由：所有返回走 pop()，所有深入走 push()，逐层返回不越级 */
@Composable
private fun OverlayContent(
    s: Screen,
    inputVm: MainViewModel,
    context: android.content.Context,
    isMainland: Boolean,
    routingRules: com.truegrid.pinwei.tvnative.platform.AppRoutingRules,
    auth: com.truegrid.pinwei.tvnative.data.AuthState,
    likedCrew: Set<String>,
    myMarks: Map<String, com.truegrid.pinwei.tvnative.data.MarkedWork>,
    push: (Screen) -> Unit,
    pop: () -> Unit,
    cancelPairLogin: () -> Unit,
    goSearch: () -> Unit,
    onBackToMeRail: () -> Unit,
    /** R81：独立 Account 覆盖层被更深覆盖层/弹窗盖住时为 true，让其 L2 BACK 拦截让路 */
    accountBackGuard: Boolean = false,
) {
    when (s) {
        Screen.Home -> Unit // Home 常驻在独立分支，永不作为覆盖层
        Screen.Search -> SearchScreen(
            vm = inputVm,
            onOpenDetail = { push(Screen.Detail(it)) },
            onOpenPerson = { id, name ->
                inputVm.loadPerson(id)
                push(Screen.Person(id, name))
            },
            onRemoteInput = { push(Screen.RemoteInput) },
            auth = auth,
            onScanLogin = { push(Screen.ScanLogin) },
        )

        Screen.ScanLogin -> ScanLoginPanel(
            vm = inputVm,
            onSwitchToPassword = { push(Screen.AuthForm(isRegister = false)) },
            // R38：离开扫码页即停止旧码轮询并清态，避免下次进入残留过期码/旧成功态
            onBack = { cancelPairLogin(); pop() },
        )

        Screen.RemoteInput -> RemoteInputPanel(
            vm = inputVm,
            // R49：手机写字板发完词后「去搜索」直达左栏搜索页
            onGoSearch = goSearch,
            onBack = pop,
        )

        is Screen.AuthForm -> AuthFormScreen(
            vm = inputVm,
            isRegister = s.isRegister,
            isMainland = isMainland,
            onBack = pop,
        )

        Screen.Account -> {
            // 第二轮规格第四节：双端「我的」固定模板（游客态也可进设置）
            MeScreen(
                vm = inputVm,
                auth = auth,
                onBack = pop,
                onChangePassword = { push(Screen.ChangePassword) },
                onOpenInfo = { push(Screen.Info(it)) },
                onScanLogin = { push(Screen.ScanLogin) },
                onPasswordLogin = { push(Screen.AuthForm(isRegister = false)) },
                onOpenTasteQuiz = {
                    push(if (auth.isLoggedIn) Screen.TasteQuiz else Screen.ScanLogin)
                },
                // 2.62-10：过渡态 ← 退出并还焦左栏「我的」
                onBackToRail = onBackToMeRail,
                backGuardActive = accountBackGuard,
            )
        }

        Screen.ChangePassword -> ChangePasswordScreen(
            vm = inputVm,
            onDone = pop,
        )

        is Screen.Detail -> DetailScreen(
            item = s.item,
            isMainland = isMainland,
            routingRules = routingRules,
            likedCrew = likedCrew,
            busyCrew = inputVm.crewLikeBusy.collectAsState().value,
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
                    push(Screen.Person(id, name))
                }
            },
            onBack = pop,
            onPlay = { video ->
                val url = PlayerRouter.playableUrl(video)
                if (url != null) {
                    push(Screen.Player(video, s.item))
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
            onOpenWork = { work -> push(Screen.Detail(work)) },
            onBack = pop,
        )

        is Screen.Info -> InfoScreen(
            kind = s.kind,
            vm = inputVm,
            auth = auth,
            onBack = pop,
            onOpenTasteQuiz = {
                push(if (auth.isLoggedIn) Screen.TasteQuiz else Screen.ScanLogin)
            },
        )

        Screen.TasteQuiz -> TasteQuizScreen(
            vm = inputVm,
            onBack = pop,
        )

        is Screen.Player -> {
            val url = PlayerRouter.playableUrl(s.video)
            if (url != null) {
                NativePlayer(url = url)
            } else {
                NoPlayerHint(video = s.video, onBack = pop)
            }
        }
    }
}

/** D7/FB-050：退出确认弹窗，默认焦点在「是」，再按 OK 才真正退出 */
@Composable
private fun ExitConfirmDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    val yesRequester = remember { FocusRequester() }
    val yesFocused = remember { androidx.compose.runtime.mutableStateOf(false) }
    // R33：对话框首帧可能尚未 attach/获焦，按帧重试锚定「是」；带 isFocused 校验不抢用户焦点
    LaunchedEffect(Unit) {
        com.truegrid.pinwei.tvnative.ui.anchorFocus(
            yesRequester,
            isFocused = { yesFocused.value },
            attempts = 12,
            intervalMs = 40L,
        )
    }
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
                ExitConfirmButton(
                    com.truegrid.pinwei.tvnative.ui.t("yes"),
                    primary = true,
                    focusRequester = yesRequester,
                    onFocusChanged = { yesFocused.value = it },
                    onClick = onConfirm,
                )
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
    onFocusChanged: (Boolean) -> Unit = {},
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val pal = com.truegrid.pinwei.tvnative.ui.LocalPalette.current
    // 2.55：全端按钮唯一外观——同底色 Card、不换焦点底、不用金底区分主按钮；焦点只留 2dp 白环 + 1.04 放大
    var mod = Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(pal.Card)
        .border(if (focused) 2.dp else 1.dp, if (focused) pal.FocusOutline else pal.Border, RoundedCornerShape(10.dp))
        .scale(if (focused) 1.04f else 1f)
        .padding(horizontal = 36.dp, vertical = 12.dp)
    // R33：requester 必须在 clickable（唯一 focus target）之前
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    mod = mod
        .onFocusChanged {
            focused = it.isFocused
            onFocusChanged(it.isFocused)
        }
        .clickableTvRequester(onClick = onClick)
    Box(mod, contentAlignment = Alignment.Center) {
        val pal = com.truegrid.pinwei.tvnative.ui.LocalPalette.current
        Text(text, color = if (focused) pal.FocusText else pal.Text, fontSize = com.truegrid.pinwei.tvnative.ui.fs(22f), fontWeight = FontWeight.Bold)
    }
}
