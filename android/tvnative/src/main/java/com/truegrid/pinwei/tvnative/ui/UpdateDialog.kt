package com.truegrid.pinwei.tvnative.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.truegrid.pinwei.tvnative.data.AppUpdateInfo

/**
 * APP 更新弹窗（全屏模态，覆盖在任意页面之上）。
 * - 强制更新（force 或 current<min）：BackHandler 拦截，只有「去更新」，不可关闭。
 * - 非强制：可「稍后」关闭。
 * - TV 安装引导：优先显示二维码（手机扫码下载最稳），并给「打开下载页」按钮
 *   （TV 若装了浏览器/文件管理器可走 ACTION_VIEW；没有则提示用手机扫码）。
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
    // 规范 3.3 焦点锁定：弹窗主按钮为默认焦点，底层页面不得接收方向键
    val primaryRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { anchorFocus(primaryRequester, attempts = 10) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0F12))
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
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

            // 二维码 + 说明：手机扫码下载最稳，规避 TV 无文件管理器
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

            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
                TvButton(
                    t("download_open_page"),
                    primary = true,
                    focusRequester = primaryRequester,
                    onClick = { openDownload(context, info) },
                )
                if (!info.isForced) {
                    TvButton(t("update_later"), onClick = onDismiss)
                }
            }
            Text(info.downloadUrl, color = TvSpec.Dim, fontSize = fs(14f), textAlign = TextAlign.Center)
        }
    }
}

/** 用系统浏览器打开下载页（TV 有浏览器时可下载安装；无浏览器则用户走二维码） */
private fun openDownload(context: Context, info: AppUpdateInfo) {
    val url = info.downloadUrl.ifBlank { info.apkUrl }
    if (url.isBlank()) return
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        // 无浏览器：静默失败，界面已提供二维码兜底
    }
}
