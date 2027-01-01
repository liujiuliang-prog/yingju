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
import android.util.Log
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
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "PinweiTvUpdate"

/** 本次下载任务：DownloadManager 任务 id 与最终 APK 文件一一绑定，完成后按真实路径拉起安装确认 */
private data class PendingInstall(val id: Long, val file: File)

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
    val primaryFocused = remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(Unit) {
        anchorFocus(primaryRequester, isFocused = { primaryFocused.value }, attempts = 12, intervalMs = 40L)
    }
    // 在 Composable 作用域解析文案，再以纯字符串传给广播与下载辅助函数
    val msgStarted = t("download_started")
    val msgNoBrowser = t("download_no_browser")
    val msgNoApk = t("download_no_apk")
    val msgFailed = t("download_failed")
    val msgNoInstaller = t("download_no_installer")
    val msgNoPermission = t("download_no_permission")

    val pending = remember { mutableStateOf<PendingInstall?>(null) }
    val downloadScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    DisposableEffect(Unit) { onDispose { downloadScope.cancel() } }
    DisposableEffect(Unit, apkName, msgFailed, msgNoInstaller, msgNoPermission) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                val p = pending.value ?: return
                if (id < 0 || id != p.id) return
                val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
                val downloaded = dm.getUriForDownloadedFile(id)
                // 下载服务返回空且目标文件不存在时，才是真下载失败；不再误报「没有可用浏览器」
                if (downloaded == null && !(p.file.exists() && p.file.length() > 0L)) {
                    Log.w(TAG, "download complete without apk: id=$id")
                    Toast.makeText(ctx, msgFailed, Toast.LENGTH_LONG).show()
                    return
                }
                launchInstall(ctx, p.file, msgNoPermission, msgNoInstaller)
            }
        }
        context.registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
        onDispose { context.unregisterReceiver(receiver) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                if (info.isForced) t("update_forced_title") else t("update_found_new"),
                color = TvSpec.Text, fontSize = fs(34f), fontWeight = FontWeight.Bold,
            )
            Text(String.format(java.util.Locale.ROOT, t("update_current_latest"), info.currentCode, info.latestVersion, info.latestCode), color = TvSpec.Dim, fontSize = fs(20f))
            if (info.notes.isNotBlank()) {
                Text(info.notes, color = TvSpec.Text, fontSize = fs(20f), textAlign = TextAlign.Center)
            }

            Spacer(Modifier.height(4.dp))
            if (info.isForced) {
                Text(t("update_forced_hint"), color = TvSpec.Text, fontSize = fs(18f))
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
                    onFocusChanged = { primaryFocused.value = it },
                    onClick = {
                        startDirectDownload(
                            context, info, apkName, msgStarted, msgNoApk, msgNoPermission,
                            msgFailed, msgNoInstaller, downloadScope,
                        ) { p -> pending.value = p }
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

/**
 * TV 本机直接下载升级包 → 完成后拉起系统安装确认。
 * 与浏览器无关：只走 DownloadManager（公共目录优先，失败降级私有目录），
 * 再失败用应用内直连下载兜底；每一步失败都给真实原因，不再误报「没有可用浏览器」。
 */
private fun startDirectDownload(
    context: Context,
    info: AppUpdateInfo,
    apkName: String,
    msgStarted: String,
    msgNoApk: String,
    msgNoPermission: String,
    msgFailed: String,
    msgNoInstaller: String,
    scope: CoroutineScope,
    onPending: (PendingInstall) -> Unit,
) {
    val url = info.apkUrl
    if (url.isBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) {
        Toast.makeText(context, msgNoApk, Toast.LENGTH_LONG).show()
        return
    }
    if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, msgNoPermission, Toast.LENGTH_LONG).show()
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return
    }
    val publicFile = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), apkName,
    )
    val privateDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.cacheDir
    val privateFile = File(privateDir, apkName)

    val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
    if (dm != null) {
        val req = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle("品味 TV ${info.latestVersion}")
            setDescription(msgStarted)
            setMimeType("application/vnd.android.package-archive")
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        }
        val attempts = listOf<Pair<File, () -> Unit>>(
            publicFile to {
                if (publicFile.exists()) publicFile.delete()
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, apkName)
            },
            privateFile to {
                if (privateFile.exists()) privateFile.delete()
                req.setDestinationUri(Uri.fromFile(privateFile))
            },
        )
        for ((idx, attempt) in attempts.withIndex()) {
            try {
                attempt.second()
                onPending(PendingInstall(dm.enqueue(req), attempt.first))
                Toast.makeText(context, msgStarted, Toast.LENGTH_LONG).show()
                return
            } catch (e: Exception) {
                Log.w(TAG, "DownloadManager enqueue path[$idx] failed: ${e.javaClass.simpleName} ${e.message}", e)
            }
        }
    } else {
        Log.w(TAG, "DownloadManager unavailable on this TV ROM")
    }
    // DownloadManager 不可用或公共/私有目录都入队失败 → 应用内直连下载到私有目录
    Toast.makeText(context, msgStarted, Toast.LENGTH_LONG).show()
    scope.launch {
        val ok = withContext(Dispatchers.IO) { downloadApkDirect(url, privateFile) }
        if (ok) launchInstall(context, privateFile, msgNoPermission, msgNoInstaller)
        else Toast.makeText(context, msgFailed, Toast.LENGTH_LONG).show()
    }
}

/** 下载完成后拉起系统安装确认；无安装程序或权限不足时给明确原因 */
private fun launchInstall(
    context: Context,
    file: File,
    msgNoPermission: String,
    msgNoInstaller: String,
) {
    if (!file.exists() || file.length() <= 0L) {
        Toast.makeText(context, msgNoInstaller, Toast.LENGTH_LONG).show()
        return
    }
    if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, msgNoPermission, Toast.LENGTH_LONG).show()
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return
    }
    val uri = try {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    } catch (e: Exception) {
        Log.w(TAG, "FileProvider uri failed: ${e.javaClass.simpleName}", e)
        Toast.makeText(context, msgNoInstaller, Toast.LENGTH_LONG).show()
        return
    }
    val install = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (install.resolveActivity(context.packageManager) == null) {
        Toast.makeText(context, msgNoInstaller, Toast.LENGTH_LONG).show()
        return
    }
    runCatching { context.startActivity(install) }.onFailure {
        Log.w(TAG, "start installer failed: ${it.javaClass.simpleName}", it)
        Toast.makeText(context, msgNoInstaller, Toast.LENGTH_LONG).show()
    }
}

/** DownloadManager 彻底不可用时的直连下载：先写 .part，成功后原子改名，避免半包被安装 */
private fun downloadApkDirect(url: String, target: File): Boolean {
    val tmp = File(target.parentFile, target.name + ".part")
    var conn: HttpURLConnection? = null
    return try {
        if (tmp.exists()) tmp.delete()
        conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            requestMethod = "GET"
        }
        if (conn.responseCode != HttpURLConnection.HTTP_OK) return false
        conn.inputStream.use { input -> tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) } }
        if (tmp.length() <= 0L) return false
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    } catch (e: Exception) {
        Log.w(TAG, "direct apk download failed: ${e.javaClass.simpleName} ${e.message}", e)
        false
    } finally {
        conn?.disconnect()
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
