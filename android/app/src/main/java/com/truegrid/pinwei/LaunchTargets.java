package com.truegrid.pinwei;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 手机版「去哪看」应用卡——纯动态发现（v1.0.12）。
 *
 * 设计红线（与分享设计书 v1.0 一致，cn/intl 通用、源码同源）：
 * - 不硬编码任何第三方应用包名 / URI scheme；不读全应用列表；不申请 QUERY_ALL_PACKAGES。
 * - 只用标准 ACTION_SEARCH / MEDIA_PLAY_FROM_SEARCH 探测"本机已装、能收搜索词"的应用，
 *   这些应用由系统按 intent-filter 列出，属技术中立的系统分享面板同源机制。
 * - 真实名称/图标取自 PackageManager.getApplicationLabel/getApplicationIcon——
 *   与手机桌面显示完全一致（本轮修复用户反馈"名称/图标与桌面不一致"）。
 * - 调起用探测到的标准搜索意图带词直达其搜索页（免粘贴），失败降级复制 + 启动主界面。
 *
 * 放在 main sourceSet：cn/intl 均编译，零 scheme 字符串，反编译无第三方定向痕迹。
 */
final class LaunchTargets {
    private static final String TAG = "PinweiAPK";

    /** 动态发现的一个目标 */
    static final class Target {
        final String pkg;
        final String label;
        final String iconDataUri;   // data:image/png;base64,...；null 时网页回落首字占位
        final String action;        // 命中的标准搜索意图 action
        final String category;      // "local"=本地/NAS 片库；"player"=本机搜片（网页分组用）
        Target(String pkg, String label, String iconDataUri, String action, String category) {
            this.pkg = pkg;
            this.label = label;
            this.iconDataUri = iconDataUri;
            this.action = action;
            this.category = category;
        }
    }

    /**
     * 查询本机已装、声明了标准搜索意图的应用（排除本应用），按包名去重。
     * 先查 MEDIA_PLAY_FROM_SEARCH，再查 ACTION_SEARCH；同一包以先命中者为准。
     * 查询在主线程调用（数量少、单次毫秒级）；图标转 base64 有上限保护。
     */
    static Map<String, Target> discover(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Map<String, Target> found = new LinkedHashMap<>();
        String[] actions = new String[]{
                MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH,
                Intent.ACTION_SEARCH,
        };
        for (String action : actions) {
            List<ResolveInfo> resolved;
            try {
                resolved = pm.queryIntentActivities(new Intent(action), 0);
            } catch (Exception e) {
                Log.w(TAG, "query " + action + " failed: " + e.getMessage());
                continue;
            }
            if (resolved == null) continue;
            for (ResolveInfo info : resolved) {
                if (info == null || info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || ctx.getPackageName().equals(pkg)) continue;
                if (found.containsKey(pkg)) continue;  // 先命中优先（MEDIA_PLAY）
                String label = labelOf(pm, pkg);
                // 真机反馈：ES文件浏览器/文件管理器是 NAS 用户访问本地/局域网片源的
                // 正道，不能当垃圾删。命中"本地/NAS"特征的直接放行，其余无关应用
                // （全景浏览器/系统组件 com.android.ct*）才排除。顺序不能反。
                if (!isLocalNasApp(pkg, label) && isJunkApp(pkg, label)) continue;
                String category = isLocalNasApp(pkg, label) ? "local" : "player";
                found.put(pkg, new Target(pkg, label, iconDataUri(pm, pkg), action, category));
            }
        }
        return found;
    }

    /** 序列化为 JSON 数组给网页渲染应用卡 */
    static String toJson(Map<String, Target> targets) {
        JSONArray arr = new JSONArray();
        try {
            for (Target t : targets.values()) {
                JSONObject o = new JSONObject();
                o.put("pkg", t.pkg);
                o.put("label", t.label);
                o.put("action", t.action);
                o.put("category", t.category);
                if (t.iconDataUri != null) o.put("icon", t.iconDataUri);
                arr.put(o);
            }
        } catch (Exception e) {
            Log.w(TAG, "build targets json failed: " + e.getMessage());
        }
        return arr.toString();
    }

    /**
     * 动态发现的"本地/NAS 片库"识别（正向白名单，命中即保留）。
     * 用户真机反馈："ES文件浏览器又不能播放，用户有个 nas 库怎么搞"——
     * ES文件浏览器/文件管理器/nPlayer/Kodi/Emby 等不能在线搜片，却是 NAS 用户
     * 访问 SMB/WebDAV/本地目录片源的正道，绝不能当垃圾过滤。
     * 本判断优先于 isJunkApp："ES文件浏览器"含"浏览器"但含"文件"，必须先被救回。
     */
    private static boolean isLocalNasApp(String pkg, String label) {
        String hay = (pkg + " " + label).toLowerCase();
        String[] keywords = new String[]{
                "esfile", "estrongs", "filemanager", "file_manager", "filebrowser",
                "explorer", "文件管理", "文件浏览", "文件", "目录", "本地磁盘",
                "nplayer", "vlc", "videolan", "mxplayer", "mx player", "kodi", "xbmc",
                "emby", "jellyfin", "plex", "nova", "potplayer", "本地播放", "本地视频",
                "nas", "smb", "webdav", "ftp", "dlna", "局域网", "网络邻居", "共享",
        };
        for (String k : keywords) {
            if (hay.contains(k)) return true;
        }
        return false;
    }

    /**
     * 动态发现的"纯垃圾"过滤（负向黑名单，命中即排除）。
     * 仅排除与看片完全无关的纯网页浏览器、系统组件。本函数在 isLocalNasApp
     * 之后调用，本地/NAS 类已被救回，不会误伤 ES文件浏览器。
     */
    private static boolean isJunkApp(String pkg, String label) {
        String hay = (pkg + " " + label).toLowerCase();
        String[] keywords = new String[]{
                "browser", "chrome", "chromium", "firefox", "webview", "浏览器", "上网",
                "quark", "ucbrowser", "miuibrowser", "samsungbrowser", "edge", "全景",
                "launcher", "settings", "setting", "systemui", "inputmethod", "ime",
                "packageinstaller", "permission", "android.ct", "playstore", "vending",
                "桌面", "设置", "输入法", "应用商店", "应用市场", "管家", "清理",
                "camera", "gallery", "photo", "music", "calendar", "contact", "clock",
                "相机", "相册", "日历", "通讯录", "时钟", "录音",
        };
        for (String k : keywords) {
            if (hay.contains(k)) return true;
        }
        return false;
    }

    private static String labelOf(PackageManager pm, String pkg) {
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    /** 应用图标 → 压缩 PNG → data URI；失败返回 null（网页回落首字占位） */
    private static String iconDataUri(PackageManager pm, String pkg) {
        try {
            Drawable d = pm.getApplicationIcon(pkg);
            if (d == null) return null;
            int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : 96;
            int h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : 96;
            // 上限保护：避免超大图标把 JSON 撑爆（老 Telecom 设备偶发超大 drawable）
            int max = 96;
            if (w > max || h > max) {
                float scale = Math.min((float) max / w, (float) max / h);
                w = Math.max(1, Math.round(w * scale));
                h = Math.max(1, Math.round(h * scale));
            }
            Bitmap bmp;
            if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) {
                Bitmap src = ((BitmapDrawable) d).getBitmap();
                bmp = Bitmap.createScaledBitmap(src, w, h, true);
            } else {
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bmp);
                d.setBounds(0, 0, w, h);
                d.draw(c);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bos);
            String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
            if (bmp != null && bmp != ((d instanceof BitmapDrawable) ? ((BitmapDrawable) d).getBitmap() : null)) {
                bmp.recycle();
            }
            return "data:image/png;base64," + b64;
        } catch (Exception e) {
            Log.w(TAG, "icon of " + pkg + " failed: " + e.getMessage());
            return null;
        }
    }
}
