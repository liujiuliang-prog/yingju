package com.truegrid.pinwei;

import android.app.Activity;

/**
 * 国际版（intl flavor）开屏/插页广告入口。
 *
 * v1.9 广告变现：接 AdMob SDK（开屏 App Open + 插页 Interstitial），具体逻辑在 AdMobManager。
 * 总开关 BuildConfig.ADMOB_ENABLED=false 时 AdMobManager 全部 no-op——不初始化、不请求、
 * 不展示，零副作用。账号/AppID/广告单元 ID 到位后改开关与 ID 即上线（见准备清单）。
 *
 * 合规红线（v1.6）：APP 内广告仅可走 AdMob SDK；谷歌政策禁止在 APP 及内嵌 WebView 内使用
 * AdSense（违规判无效流量，可能导致 AdSense 与关联 AdMob 账号永久封禁）。本文件绝不加载
 * AdSense 或任何网页联盟脚本；与网页侧 YJAds（仅公开网页）独立，可分别开关。
 * cn 包不含本文件与 AdMob SDK，反编译无广告 SDK 痕迹。
 */
final class AdSplash {
    /** 冷启动初始化：转给 AdMobManager（总开关关时 no-op）。 */
    static void init(Activity activity) {
        AdMobManager.get().init(activity.getApplicationContext());
    }

    /** 应用切回前台：尝试展示开屏（冷启动不弹，由生命周期钩子保证）。 */
    static void onResume(Activity activity) {
        AdMobManager.get().onResume(activity);
    }

    /** 退出前展示插页：广告关闭/未就绪后执行 onDone（如 finish）。 */
    static void showInterstitial(Activity activity, Runnable onDone) {
        AdMobManager.get().showInterstitial(activity, onDone);
    }

    /** IAP 去广告：购买成功后置本机匿名购买态，之后不再展示广告。 */
    static void onIapPurchased(android.webkit.WebView web) {
        AdMobManager.get().setPro();
        if (web != null) {
            web.evaluateJavascript("YJIAP.onPurchase('true')", null);
        }
    }
}
