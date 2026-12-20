package com.truegrid.pinwei.tvnative

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.truegrid.pinwei.tvnative.data.VideoItem
import com.truegrid.pinwei.tvnative.data.WorkItem
import com.truegrid.pinwei.tvnative.player.NativePlayer
import com.truegrid.pinwei.tvnative.player.NoPlayerHint
import com.truegrid.pinwei.tvnative.player.PlayerRouter
import com.truegrid.pinwei.tvnative.ui.DetailScreen
import com.truegrid.pinwei.tvnative.ui.HomeScreen
import com.truegrid.pinwei.tvnative.ui.PinweiTvTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PinweiTvTheme {
                PinweiTvApp()
            }
        }
    }
}

/** 导航状态机：home → detail → player */
private sealed interface Screen {
    data object Home : Screen
    data class Detail(val item: WorkItem) : Screen
    data class Player(val video: VideoItem, val from: WorkItem) : Screen
}

@Composable
private fun PinweiTvApp() {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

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
            onOpenDetail = { screen = Screen.Detail(it) },
        )

        is Screen.Detail -> DetailScreen(
            item = s.item,
            onBack = { screen = Screen.Home },
            onPlay = { video ->
                val url = PlayerRouter.playableUrl(video)
                if (url != null) {
                    screen = Screen.Player(video, s.item)
                } else {
                    // YouTube 视频：拉起外部播放器
                    PlayerRouter.openExternal(context, video)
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
