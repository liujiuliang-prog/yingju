package com.truegrid.pinwei.tvnative.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import android.view.ViewGroup
import androidx.compose.ui.viewinterop.AndroidView
import com.truegrid.pinwei.tvnative.data.VideoItem
import com.truegrid.pinwei.tvnative.ui.TvSpec

/**
 * 播放器策略（TV老炮务实版）：
 * 1. 若视频有可直链地址（HLS/MP4）→ Media3/ExoPlayer 原生播放（可控正道）
 * 2. 若是 YouTube 视频 → 优先拉起系统 YouTube TV 应用（deep link）；
 *    国产盒子无 YouTube 时给出明确提示，不白屏
 *
 * Media3 已就位，后续若接入自有直链源，改 resolvePlayableUrl 即可。
 */
object PlayerRouter {
    /** 判断是否有 Media3 可直接播放的流地址 */
    fun playableUrl(video: VideoItem): String? = null
    // 预留：video.url 若指向 .m3u8/.mp4 可在此返回；当前 API 均为 YouTube 网页地址，返回 null。

    /** 拉起外部播放器（YouTube / 浏览器） */
    fun openExternal(context: Context, video: VideoItem) {
        val url = video.url ?: return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            // 无应用可处理：交给浏览器
            val browser = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(browser)
        }
    }
}

/**
 * Media3 原生播放视图（供直链视频使用）。
 * 遥控器：OK 播放/暂停，左右快进快退由 PlayerView 默认控件处理。
 */
@OptIn(UnstableApi::class)
@Composable
fun NativePlayer(url: String) {
    val context = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    AndroidView(
        factory = {
            PlayerView(it).apply {
                this.player = player
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                useController = true
            }
        },
        modifier = Modifier.fillMaxSize().background(Color.Black),
    )
}

/** 无外部播放器时的提示页 */
@Composable
fun NoPlayerHint(video: VideoItem, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Text(
            "该片花来自 YouTube，本机无可用播放器\n请用浏览器或安装 YouTube 观看\n\n${video.title}",
            color = TvSpec.Text,
            fontSize = 18.sp,
        )
    }
}
