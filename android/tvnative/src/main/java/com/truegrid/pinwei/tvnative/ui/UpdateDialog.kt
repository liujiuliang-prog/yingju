package com.truegrid.pinwei.tvnative.ui

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.truegrid.pinwei.tvnative.data.AppUpdateInfo
import java.io.File

/**
 * APP 更新弹窗（全屏模态，覆盖在任意页面之上）。
 * - 强制更新（force 或 current<min）：BackHandler 拦截，只有「去更新」，不可关闭。
 * - 非强制：可「稍后」关闭。
 * - TV 安装引导：优先「本机直接下载安装」（DownloadManager + FileProvider 拉起系统安装器），
 *   并保留二维码与「打开下载页」兜底（部分 TV 系统禁止未知来源安装时走手机扫码）。
 */
@Composable
fun UpdateDialog(
    info: AppUpdateInfo,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    // 强制更新拦截返回键：遥控器/鼠标都退不出去，只能去更新
    BackHandler(enabled = info.isForced) { /* 强制更新：吞掉返回 */ }

    // 二维码内容：优先 qr_url，其次 download_url，再次 apk_url
    val qrText = info.qrUrl.ifBlank { info.downloadUrl.ifBlank { info.apkUrl } }
    val qrBitmap = remember(qrText) { QrHelper.encode(qrText, 320) }
    val apkName = remember(info.apkUrl) {
        val raw = info.apkUrl.substringBefore('?').substringAfterLast('/')
        (if (raw.endsWith(".apk", ignoreCase = true)) raw else "pinwei-tv-update.apk")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
    }
    // 规范 3.3 焦点锁定：弹窗主按钮为默认焦点，底层页面不得接收方向键
    val primaryRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { anchorFocus(primaryRequester, attempts = 10) }
    // 在 Composable 作用域解析文案，再以纯字符串传给广播与下载辅助函数
    val msgStarted = t("download_started")
    val msgNoBrowser = t("download_no_browser")
    val msgNoPermission = t("download_no_permission")
    val msgFailed = t("update_check_failed")

    val downloadId = remember { mutableStateOf(-1L) }
    DisposableEffect(Unit, apkName, msgFailed, msgNoPermission) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (id < 0 || id != downloadId.value) return
                val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
                val downloaded = dm.getUriForDownloadedFile(id)
                if (downloaded == null) {
                    Toast.makeText(ctx, msgFailed, Toast.LENGTH_LONG).show()
                    return
                }
                try {
                    val file = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        apkName,
                    )
                    val shared = if (file.exists()) {
                        FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                    } else downloaded
                    val install = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(shared, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    ctx.startActivity(install)
                } catch (e: Exception) {
                    Toast.makeText(ctx, msgNoPermission, Toast.LENGTH_LONG).show()
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
        onDispose { context.unregisterReceiver(receiver) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0F12))
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                if (info.isForced) t("update_forced_title") else t("update_found_new"),
                color = TvSpec.AccentLight, fontSize = fs(34f), fontWeight = FontWeight.Bold,
            )
            Text(String.format(java.util.Locale.ROOT, t("update_current_latest"), info.currentCode, info.latestVersion, info.latestCode), color = TvSpec.Dim, fontSize = fs(20f))
            if (info.notes.isNotBlank()) {
                Text(info.notes, color = TvSpec.Text, fontSize = fs(20f), textAlign = TextAlign.Center)
            }

            Spacer(Modifier.height(4.dp))
            if (info.isForced) {
                Text(t("update_forced_hint"), color = Color(0xFFE6A15C), fontSize = fs(18f))
            }

            // 二维码 + 说明：无浏览器/禁止未知来源安装时，手机扫码下载最稳
            if (qrBitmap != null) {
                Image(
                    bitmap = qrBitmap,
                    contentDescription = t("download_qr_desc"),
                    modifier = Modifier
                        .height(220.dp)
                        .width(220.dp)
                        .background(Color.White, RoundedCornerShape(8.dp))
                        .padding(6.dp),
                    contentScale = ContentScale.Fit,
                )
                Text(t("download_scan_hint"), color = TvSpec.Dim, fontSize = fs(18f))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvButton(
                    t("download_direct"),
                    primary = true,
                    focusRequester = primaryRequester,
                    onClick = {
                        startDirectDownload(
                            context, info, apkName, msgStarted, msgNoBrowser, msgNoPermission,
                        ) { id -> downloadId.value = id }
                    },
                )
                TvButton(
                    t("download_open_page"),
                    onClick = { openDownload(context, info, msgNoBrowser) },
                )
                if (!info.isForced) {
                    TvButton(t("update_later"), onClick = onDismiss)
                }
            }
            Text(info.downloadUrl, color = TvSpec.Dim, fontSize = fs(14f), textAlign = TextAlign.Center)
        }
    }
}

/** TV 本机直接下载 APK 并拉起系统安装器；权限不足时引导开启未知来源或改走二维码 */
private fun startDirectDownload(
    context: Context,
    info: AppUpdateInfo,
    apkName: String,
    msgStarted: String,
    msgNoBrowser: String,
    msgNoPermission: String,
    onEnqueued: (Long) -> Unit,
) {
    val url = info.apkUrl
    if (url.isBlank()) {
        Toast.makeText(context, msgNoBrowser, Toast.LENGTH_LONG).show()
        return
    }
    if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, msgNoPermission, Toast.LENGTH_LONG).show()
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            // 部分 TV 无此设置页：用户可按提示用手机扫码下载
        }
        return
    }
    val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
    if (dm == null) {
        Toast.makeText(context, msgNoBrowser, Toast.LENGTH_LONG).show()
        return
    }
    val req = DownloadManager.Request(Uri.parse(url)).apply {
        setTitle("品味 TV ${info.latestVersion}")
        setDescription(msgStarted)
        setMimeType("application/vnd.android.package-archive")
        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, apkName)
        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
    }
    try {
        onEnqueued(dm.enqueue(req))
        Toast.makeText(context, msgStarted, Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        Toast.makeText(context, msgNoBrowser, Toast.LENGTH_LONG).show()
    }
}

/** 用系统浏览器打开下载页（TV 有浏览器时可下载安装；无浏览器则用户走二维码） */
private fun openDownload(context: Context, info: AppUpdateInfo, msgNoBrowser: String) {
    val url = info.downloadUrl.ifBlank { info.apkUrl }
    if (url.isBlank()) return
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, msgNoBrowser, Toast.LENGTH_LONG).show()
    }
}
