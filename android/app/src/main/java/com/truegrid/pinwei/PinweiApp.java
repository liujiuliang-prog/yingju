package com.truegrid.pinwei;

import android.app.Application;
import android.content.Context;

/**
 * 全局 Application：持有应用级 Context，供 AdMob 等需要脱离 Activity 的场景使用
 * （如 IAP 购买态读取、广告 SDK 初始化）。仅持有 applicationContext，不泄漏 Activity。
 * 位于 main sourceSet，cn/intl 共用；cn 包无 AdMobManager，此类仅提供 Context。
 */
public class PinweiApp extends Application {
    private static Context appContext;

    @Override
    public void onCreate() {
        super.onCreate();
        appContext = getApplicationContext();
    }

    public static Context context() {
        return appContext;
    }
}
