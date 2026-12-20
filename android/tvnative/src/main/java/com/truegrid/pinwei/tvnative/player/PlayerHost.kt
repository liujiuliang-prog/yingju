package com.truegrid.pinwei.tvnative.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
    // 预留：video.url 若指向 .m3u8/.mp4 可在此返回；当前 API 片源为 YouTube 网页地址或 B站网页 embed，
    // 均非直链（HLS/MP4），Media3 无法直接播，统一走外部 deep link / 浏览器。

    /**
     * 拉起外部播放器。按片源分流（散人 2026-12-21 实测 + TV 专家判断）：
     * - B站（有 bvid）：优先 bilibili:// deep link 拉起 B站客户端（国产盒子可达且体验最好），
     *   失败则浏览器打开 www.bilibili.com 网页；
     * - YouTube/其他：浏览器打开原 url（国产盒子走降级提示）。
     * 注意：B站/YouTube 返回的 embed 是网页 player.html，不是直链，Media3 不能直接播，勿走 NativePlayer。
     */
    fun openExternal(context: Context, video: VideoItem, preferBilibili: Boolean = false) {
        val candidates = buildList {
            if (video.isBilibili && !video.bvid.isNullOrBlank()) {
                add("bilibili://video/${video.bvid}") // B站客户端 deep link（大陆墙内可达）
            }
            video.url?.let { add(it) }                 // 网页地址兜底
            video.embed?.let { add(it) }               // 网页 player 最后兜底
        }
        // preferBilibili（大陆墙内）：详情页已把 B站源排前、首个焦点即命中可达源；
        // 若用户仍手动选到 YouTube 项，给一次大白话提示，说明本机网络可能看不了。
        if (preferBilibili && !video.isBilibili) {
            Toast.makeText(context, "国内网络多看不了 YouTube，建议选带「哔哩哔哩」的片花", Toast.LENGTH_LONG).show()
        }
        if (candidates.isEmpty()) return
        for (url in candidates) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                return
            } catch (e: Exception) {
                // 该 scheme 无应用处理，尝试下一个候选
            }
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

/** 无外部播放器时的提示页（按片源区分文案，大白话） */
@Composable
fun NoPlayerHint(video: VideoItem, onBack: () -> Unit) {
    val hint = if (video.isBilibili) {
        "这片花在哔哩哔哩\n本机没装客户端就用浏览器看\n\n${video.title}"
    } else {
        "这片花来自 YouTube\n本机看不了，请用浏览器或安装播放器\n\n${video.title}"
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Text(hint, color = TvSpec.Text, fontSize = 18.sp)
    }
}
