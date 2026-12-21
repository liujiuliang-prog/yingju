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
import com.truegrid.pinwei.tvnative.ui.DetailScreen
import com.truegrid.pinwei.tvnative.ui.HomeScreen
import com.truegrid.pinwei.tvnative.ui.PinweiTvTheme
import com.truegrid.pinwei.tvnative.ui.TvInputMode

class MainActivity : ComponentActivity() {
    // 与 HomeScreen 内 viewModel() 同为 Activity scope，拿到同一实例
    private val inputVm: MainViewModel by viewModels()

    // 当前是否在根路由（用于鼠标右键防误退）；由 Compose 导航状态回调更新
    @Volatile
    private var atRoot = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

/** 导航状态机：home → detail → player */
private sealed interface Screen {
    data object Home : Screen
    data class Detail(val item: WorkItem) : Screen
    data class Player(val video: VideoItem, val from: WorkItem) : Screen
}

@Composable
private fun PinweiTvApp(
    inputVm: MainViewModel,
    onRootChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val geo by inputVm.geo.collectAsState()
    val isMainland = geo.isMainland
    val routingRules by inputVm.routingRules.collectAsState()

    // 同步根路由标记给 Activity（鼠标右键防误退）
    onRootChanged(screen is Screen.Home)

    // 返回键：单一入口逐层回退（Home 层不拦截，交给系统退出）
    BackHandler(enabled = screen !is Screen.Home) {
        screen = when (screen) {
            is Screen.Player -> Screen.Detail((screen as Screen.Player).from)
            is Screen.Detail -> Screen.Home
            Screen.Home -> Screen.Home
        }
    }

    when (val s = screen) {
        is Screen.Home -> HomeScreen(
            vm = inputVm,
            onOpenDetail = { screen = Screen.Detail(it) },
        )

        is Screen.Detail -> DetailScreen(
            item = s.item,
            isMainland = isMainland,
            routingRules = routingRules,
            onBack = { screen = Screen.Home },
            onPlay = { video ->
                val url = PlayerRouter.playableUrl(video)
                if (url != null) {
                    screen = Screen.Player(video, s.item)
                } else {
                    // 按 IP 归属选源：大陆墙内优先 B站 deep link；海外走 YouTube/浏览器
                    PlayerRouter.openExternal(context, video, preferBilibili = isMainland)
                }
            },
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
