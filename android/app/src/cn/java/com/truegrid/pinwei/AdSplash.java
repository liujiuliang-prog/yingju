package com.truegrid.pinwei;

import android.app.Activity;

/**
 * 国内版（cn flavor）广告预留空实现。
 *
 * v1.9：cn 包不接 AdMob（仅 intl 接）；备案完成前不接任何广告联盟。此类刻意保持空实现——
 * 编译期 cn 包内不含任何第三方广告 SDK 引用或初始化代码。
 * 合规红线（v1.6）：APP 内广告仅可走 SDK（国内穿山甲/优量汇/百度等）；
 * 谷歌 AdSense 禁止用于 APP 及内嵌 WebView，cn 包永不加载 AdSense。
 * 备案 + 联盟账号到位后，若国内版启用广告，仅在 src/cn/ 内填充实现，不影响 intl。
 */
final class AdSplash {
    /** 国内版恒不初始化广告，no-op。 */
    static void init(Activity activity) {
        // 预留：备案完成后在此接入穿山甲/优量汇/百度开屏 SDK；不得接入 AdSense。
    }

    /** 国内版无开屏：no-op。 */
    static void onResume(Activity activity) {
        // 预留。
    }

    /** 国内版无插页：直接执行后续动作，不展示广告、不阻塞。 */
    static void showInterstitial(Activity activity, Runnable onDone) {
        if (onDone != null) onDone.run();
    }

    /** 国内版阉割 IAP 去广告：恒 no-op（不接 Google Play Billing）。 */
    static void onIapPurchased(android.webkit.WebView web) {
        // cn 包永不启用 IAP，kept 为对称接口占位，编译期无 Billing 痕迹。
    }
}
