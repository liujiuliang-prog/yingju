package com.truegrid.pinwei;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

/**
 * 国际版（intl flavor）分享直达实现。
 *
 * 仅使用 Stremio 官方公开 deep link 协议（stremio:///search?search=），
 * 对合法开源播放器做带词直达搜索页。不内置 APK、不推荐、不背书、不获利。
 * 用户未安装 Stremio 或调用失败时返回 false，回退到通用 ACTION_SEND 文本分享。
 *
 * 注意：本类只存在于 intl sourceSet，cn 包编译期不含 Stremio 相关代码。
 */
final class ShareDirect {
    static boolean tryDirect(Context ctx, String keyword) {
        if (keyword == null || keyword.trim().isEmpty()) return false;
        try {
            String url = "stremio:///search?search=" + Uri.encode(keyword.trim());
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            // 有处理器才启动，避免抛 ActivityNotFoundException。
            if (ctx.getPackageManager().queryIntentActivities(i, 0).isEmpty()) return false;
            ctx.startActivity(i);
            Toast.makeText(ctx, R.string.share_to_player, Toast.LENGTH_SHORT).show();
            return true;
        } catch (Exception ignored) {
            return false; // 回退到通用分享
        }
    }
}
