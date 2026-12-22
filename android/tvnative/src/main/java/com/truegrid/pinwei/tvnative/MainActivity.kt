package com.truegrid.pinwei.tvnative

import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.VideoItem
import com.truegrid.pinwei.tvnative.data.WorkItem
import com.truegrid.pinwei.tvnative.player.NativePlayer
import com.truegrid.pinwei.tvnative.player.NoPlayerHint
import com.truegrid.pinwei.tvnative.player.PlayerRouter
import com.truegrid.pinwei.tvnative.ui.AccountMenuScreen
import com.truegrid.pinwei.tvnative.ui.AuthFormScreen
import com.truegrid.pinwei.tvnative.ui.ChangePasswordScreen
import com.truegrid.pinwei.tvnative.ui.DetailScreen
import com.truegrid.pinwei.tvnative.ui.InfoScreen
import com.truegrid.pinwei.tvnative.ui.InfoKind
import com.truegrid.pinwei.tvnative.ui.MainScaffold
import com.truegrid.pinwei.tvnative.ui.PersonDetailScreen
import com.truegrid.pinwei.tvnative.ui.PinweiTvTheme
import com.truegrid.pinwei.tvnative.ui.RailTab
import com.truegrid.pinwei.tvnative.ui.RemoteInputPanel
import com.truegrid.pinwei.tvnative.ui.ScanLoginPanel
import com.truegrid.pinwei.tvnative.ui.TvInputMode
import com.truegrid.pinwei.tvnative.ui.UpdateDialog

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
        setContent {
            PinweiTvTheme {
                PinweiTvApp(
                    inputVm = inputVm,
                    onRootChanged = { atRoot = it },
                )
            }
        }
    }

    /**
     * 飞鼠 hover 兜底：国产 2.4G 飞鼠多走 View 层 ACTION_HOVER_MOVE / ACTION_SCROLL，
     * Compose 的 pointerInput Enter/Exit 未必收到 → 在此切 Pointer 模式，
     * 保证卡片 hover 高亮归属正确（方案补充点1）。
     * 注：这里只切模式，不消费事件（返回 super），不影响焦点树与点击。
     */
    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
        if (event != null) {
            val isHover = event.action == MotionEvent.ACTION_HOVER_MOVE ||
                event.action == MotionEvent.ACTION_HOVER_ENTER
            val isScroll = event.action == MotionEvent.ACTION_SCROLL
            if (isHover || isScroll) inputVm.setInputMode(TvInputMode.Pointer)
        }
        return super.onGenericMotionEvent(event)
    }

    /**
     * 鼠标右键/侧键防误退：在首页根路由，鼠标来源的 BACK 不直接退出（吞掉并提示），
     * 遥控器返回键不受影响，保证长辈用遥控器仍能正常退出。
     * 同时兼容部分旧盒 KEYCODE_MENU（侧键）映射。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && atRoot) {
            val fromMouse = event.source and InputDevice.SOURCE_MOUSE == InputDevice.SOURCE_MOUSE
            val isBackLike = event.keyCode == KeyEvent.KEYCODE_BACK ||
                event.keyCode == KeyEvent.KEYCODE_MENU
            if (fromMouse && isBackLike) {
                Toast.makeText(this, getString(R.string.exit_hint), Toast.LENGTH_SHORT).show()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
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
    data object ScanLogin : Screen
    data object RemoteInput : Screen
    data class AuthForm(val isRegister: Boolean) : Screen
    data object Account : Screen
    data object ChangePassword : Screen
    data class Detail(val item: WorkItem) : Screen
    data class Person(val id: String, val name: String) : Screen
    data class Info(val kind: InfoKind) : Screen
    data class Player(val video: VideoItem, val from: WorkItem) : Screen
}

@Composable
private fun PinweiTvApp(
    inputVm: MainViewModel,
    onRootChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var currentTab by remember { mutableStateOf(RailTab.Home) }
    val geo by inputVm.geo.collectAsState()
    val isMainland = geo.isMainland
    val routingRules by inputVm.routingRules.collectAsState()
    val auth by inputVm.auth.collectAsState()
    val update by inputVm.update.collectAsState()
    val autoCheck by inputVm.autoCheckUpdate.collectAsState()
    val likedCrew by inputVm.likedCrew.collectAsState()

    // 登录后自动关闭账户覆盖层回首页
    androidx.compose.runtime.LaunchedEffect(auth.isLoggedIn) {
        if (auth.isLoggedIn && (screen is Screen.ScanLogin || screen is Screen.AuthForm)) {
            screen = Screen.Home
            currentTab = RailTab.AccountHelp
        }
    }

    // 同步根路由标记给 Activity（鼠标右键防误退）
    onRootChanged(screen is Screen.Home)

    // 返回键：覆盖层逐层回首页；Home 层交给系统退出
    BackHandler(enabled = screen !is Screen.Home) {
        screen = when (screen) {
            is Screen.Player -> Screen.Detail((screen as Screen.Player).from)
            is Screen.Detail -> Screen.Home
            is Screen.Person -> Screen.Home
            is Screen.Info -> Screen.Home
            is Screen.ChangePassword -> Screen.Account
            is Screen.Account, is Screen.ScanLogin, is Screen.RemoteInput, is Screen.AuthForm -> Screen.Home
            Screen.Home -> Screen.Home
        }
    }

    // 全局更新弹窗：覆盖任意页面。强制更新不可跳过（UpdateDialog 内部拦截返回键）。
    if (update.info != null && !update.dismissed) {
        onRootChanged(false)   // 更新弹窗期间禁止鼠标右键误退
        UpdateDialog(
            info = update.info!!,
            onDismiss = { inputVm.dismissUpdate() },
        )
        return
    }

    when (val s = screen) {
        Screen.Home -> MainScaffold(
            vm = inputVm,
            currentTab = currentTab,
            onTab = { currentTab = it },
            onOpenDetail = { screen = Screen.Detail(it) },
            onOpenPerson = { id, name ->
                inputVm.loadPerson(id)
                screen = Screen.Person(id, name)
            },
            onOpenInfo = { kind -> screen = Screen.Info(kind) },
            onScanLogin = { screen = Screen.ScanLogin },
            onRemoteInput = { screen = Screen.RemoteInput },
            onPasswordLogin = { screen = Screen.AuthForm(isRegister = false) },
            onAccount = { screen = Screen.Account },
        )

        Screen.ScanLogin -> ScanLoginPanel(
            vm = inputVm,
            onSwitchToPassword = { screen = Screen.AuthForm(isRegister = false) },
            onBack = { screen = Screen.Home },
        )

        Screen.RemoteInput -> RemoteInputPanel(
            vm = inputVm,
            onGoSearch = {
                currentTab = RailTab.Search
                screen = Screen.Home
            },
            onBack = { screen = Screen.Home },
        )

        is Screen.AuthForm -> AuthFormScreen(
            vm = inputVm,
            isRegister = s.isRegister,
            isMainland = isMainland,
            onBack = { screen = Screen.Home },
        )

        Screen.Account -> if (auth.user != null) {
            AccountMenuScreen(
                user = auth.user!!,
                vm = inputVm,
                autoCheck = autoCheck,
                onToggleAutoCheck = { inputVm.setAutoCheckUpdate(!autoCheck) },
                onCheckUpdate = { inputVm.checkUpdate(auto = false) },
                onChangePassword = { screen = Screen.ChangePassword },
                onBack = { screen = Screen.Home },
            )
        } else {
            // 未登录却进了账户页：回落首页
            screen = Screen.Home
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
