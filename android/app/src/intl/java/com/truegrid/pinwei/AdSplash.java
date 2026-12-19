package com.truegrid.pinwei;

import android.app.Activity;

/**
 * 国际版（intl flavor）开屏广告预留实现。
 *
 * v1.2 广告变现决策：先做国际版。当前为预留空实现——默认不初始化、不请求、不展示，
 * 零副作用。联盟账号（AdMob 等）与广告位 ID 到位后，仅在 src/intl/ 内填充：
 *   1) build.gradle intl flavor 增加对应广告 SDK 依赖；
 *   2) 在此 init() 内按 AppID/广告位 ID 初始化并在合适的时机展示开屏；
 *   3) 与前端 YJAds（网页原生位）独立，二者可分别开关。
 * cn 包不含本文件，反编译无广告 SDK 痕迹。
 */
final class AdSplash {
    /** 国际版开屏广告预留入口；当前 no-op，接入联盟后再启用。 */
    static void init(Activity activity) {
        // TODO(v1.2 接入时)：AdMob 开屏初始化 + 加载 + 展示，配合 Activity 生命周期。
    }

    /**
     * v1.4 IAP 去广告预留（Google Play Billing，国际版专属）。
     * 接入时：在 MainActivity 拿到购买成功回调后，调用本方法；本方法再通过 WebView 的
     * evaluateJavascript("YJIAP.onPurchase('true')", null) 通知前端关闭广告框架。
     * 前端 YJIAP.onPurchase 已就绪（默认全关、仅 intl 生效、无 Billing 依赖）。
     * 这里预留空实现，账号/商品 ID 到位后再填充，保持零副作用。
     */
    static void onIapPurchased(android.webkit.WebView web) {
        if (web == null) return;
        // TODO(v1.4 接入时)：web.evaluateJavascript("YJIAP.onPurchase('true')", null);
    }
}
