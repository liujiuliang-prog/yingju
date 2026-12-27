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
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.VideoItem
import com.truegrid.pinwei.tvnative.ui.I18n
import com.truegrid.pinwei.tvnative.ui.TvSpec
import com.truegrid.pinwei.tvnative.ui.UiLang
import com.truegrid.pinwei.tvnative.ui.t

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
    fun openExternal(
        context: Context,
        video: VideoItem,
        preferBilibili: Boolean = false,
        biliPackages: List<String> = emptyList(),
    ) {
        fun start(url: String, pkg: String? = null): Boolean {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            if (!pkg.isNullOrBlank()) intent.setPackage(pkg)
            // 让目标压入品味所在 task：看完按返回键回到品味，而非掉到桌面。绝不加 NEW_TASK。
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                true
            } catch (e: Exception) {
                false
            }
        }

        // 002：B站片花——先对规则表下发的 B站系客户端（含官方/bbll/云电视）显式 setPackage，
        // 避免弹系统 chooser 把 ct 全景浏览器/文件浏览器列进来。第三方客户端多数不认
        // bilibili://video scheme，会 startActivity 失败，逐个 try 后落网页兜底。
        if (video.isBilibili && !video.bvid.isNullOrBlank()) {
            for (pkg in biliPackages) {
                if (start("bilibili://video/${video.bvid}", pkg)) return
            }
            // 无规则表包时，用隐式 bilibili scheme（系统只匹配声明该 scheme 的 B站客户端，不含 ct）
            if (biliPackages.isEmpty() && start("bilibili://video/${video.bvid}")) return
        }

        // preferBilibili（大陆墙内）：若用户手动选到 YouTube 项，给一次大白话提示。
        if (preferBilibili && !video.isBilibili) {
            Toast.makeText(context, I18n.t(UiLang.fromApi(ApiClient.uiLang), "player_yt_blocked"), Toast.LENGTH_LONG).show()
        }

        // 网页兜底（B站无 bvid / 客户端都失败 / YouTube 源）：开原 url 或 embed。
        video.url?.let { if (start(it)) return }
        video.embed?.let { if (start(it)) return }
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
        t("player_bili_hint") + video.title
    } else {
        t("player_yt_hint") + video.title
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Text(hint, color = TvSpec.Text, fontSize = 18.sp)
    }
}
