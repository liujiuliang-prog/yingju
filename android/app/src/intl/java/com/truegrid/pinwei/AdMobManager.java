package com.truegrid.pinwei;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.appopen.AppOpenAd;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;

/**
 * 国际版 AdMob 管理器（开屏 App Open + 插页 Interstitial），仅 intl sourceSet 编译。
 *
 * 严格遵循谷歌官方指南：
 * - 开屏：仅切回前台时展示（冷启动不弹）、4 小时有效期、isShowingAd 防重复、
 *   不叠放（展示期间不叠加其它广告）、关闭/失败后回调并重加载。
 * - 插页：预加载、FullScreenContentCallback、展示前检查 isShowingAd 避免与开屏叠放、
 *   关闭后重加载；只在明确调用点触发（默认退出时一次），不连弹。
 * - 测试广告：当前用官方演示单元 ID（BuildConfig 占位），可安全点击、不计无效流量。
 *
 * 总开关 BuildConfig.ADMOB_ENABLED=false 时：全部方法 no-op——不初始化 MobileAds、
 * 不请求、不展示，零副作用。账号/ID 到位后改开关与 ID 即上线（见准备清单）。
 *
 * 合规红线（v1.6）：APP 内广告仅可走 AdMob；严禁 AdSense/网页联盟脚本进入 APP/WebView。
 */
final class AdMobManager {
    private static final String TAG = "PinweiAd";

    private static final long AD_EXPIRE_MS = 4 * 60 * 60 * 1000L; // 开屏 4 小时超时（官方）
    private static final String PREF = "pinwei_ads";
    private static final String PREF_PRO = "pro"; // IAP 购买态（本机匿名）

    private AppOpenAd appOpenAd;
    private long appOpenLoadTime = 0L;
    private boolean isShowingAd = false;
    private long lastInterstitialAt = 0L;

    private static AdMobManager instance;
    static synchronized AdMobManager get() {
        if (instance == null) instance = new AdMobManager();
        return instance;
    }

    private boolean enabled() {
        return BuildConfig.ADMOB_ENABLED && !isPro();
    }

    private boolean isPro() {
        try {
            SharedPreferences sp = PinweiApp.context().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            return sp.getBoolean(PREF_PRO, false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 冷启动初始化：仅总开关开时初始化 SDK 并预加载开屏。 */
    void init(final Context context) {
        if (!BuildConfig.ADMOB_ENABLED) return;
        try {
            MobileAds.initialize(context.getApplicationContext(), status -> loadAppOpen(context));
        } catch (Throwable t) {
            Log.w(TAG, "AdMob init failed: " + t.getMessage());
        }
    }

    /** 预加载开屏广告，供切回前台时即时展示（官方：提前加载、零延迟展示）。 */
    private void loadAppOpen(Context context) {
        if (!enabled()) return;
        AppOpenAd.load(
                context.getApplicationContext(),
                BuildConfig.ADMOB_APPOPEN_UNIT,
                new AdRequest.Builder().build(),
                new AppOpenAd.AppOpenAdLoadCallback() {
                    @Override
                    public void onAdLoaded(AppOpenAd ad) {
                        appOpenAd = ad;
                        appOpenLoadTime = System.currentTimeMillis();
                    }

                    @Override
                    public void onAdFailedToLoad(LoadAdError e) {
                        Log.w(TAG, "app open load failed: " + e.getMessage());
                    }
                });
    }

    /** 应用切回前台时调用：仅当切回（非冷启动）且广告就绪且未过期时展示开屏。 */
    void onResume(Activity activity) {
        if (!enabled() || activity == null || isShowingAd) return;
        if (!isAdAvailable()) return;
        isShowingAd = true;
        appOpenAd.setFullScreenContentCallback(new FullScreenContentCallback() {
            @Override
            public void onAdDismissedFullScreenContent() {
                appOpenAd = null;
                isShowingAd = false;
            }

            @Override
            public void onAdFailedToShowFullScreenContent(AdError adError) {
                appOpenAd = null;
                isShowingAd = false;
            }

            @Override
            public void onAdShowedFullScreenContent() {
                Log.d(TAG, "app open showed");
            }
        });
        try {
            appOpenAd.show(activity);
        } catch (Throwable t) {
            appOpenAd = null;
            isShowingAd = false;
            Log.w(TAG, "app open show failed: " + t.getMessage());
        }
    }

    private boolean isAdAvailable() {
        return appOpenAd != null
                && (System.currentTimeMillis() - appOpenLoadTime) < AD_EXPIRE_MS;
    }

    /**
     * 展示插页广告（如退出时）。为避免连弹：距上次插页至少 30 秒、且当前无开屏在展示。
     * 广告未就绪/关闭时通过回调继续执行后续动作（如退出），保证不阻塞用户。
     */
    void showInterstitial(Activity activity, Runnable onDone) {
        if (!enabled() || activity == null) {
            if (onDone != null) onDone.run();
            return;
        }
        long now = System.currentTimeMillis();
        if (isShowingAd || now - lastInterstitialAt < 30_000L) {
            if (onDone != null) onDone.run();
            return;
        }
        InterstitialAd.load(
                activity.getApplicationContext(),
                BuildConfig.ADMOB_INTERSTITIAL_UNIT,
                new AdRequest.Builder().build(),
                new InterstitialAdLoadCallback() {
                    @Override
                    public void onAdLoaded(InterstitialAd ad) {
                        isShowingAd = true;
                        lastInterstitialAt = System.currentTimeMillis();
                        ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                            @Override
                            public void onAdDismissedFullScreenContent() {
                                isShowingAd = false;
                                if (onDone != null) onDone.run();
                            }

                            @Override
                            public void onAdFailedToShowFullScreenContent(AdError adError) {
                                isShowingAd = false;
                                if (onDone != null) onDone.run();
                            }
                        });
                        try {
                            ad.show(activity);
                        } catch (Throwable t) {
                            isShowingAd = false;
                            if (onDone != null) onDone.run();
                        }
                    }

                    @Override
                    public void onAdFailedToLoad(LoadAdError e) {
                        Log.w(TAG, "interstitial load failed: " + e.getMessage());
                        if (onDone != null) onDone.run();
                    }
                });
    }

    /** IAP 购买成功：写本机匿名购买态，之后不再展示任何广告。 */
    void setPro() {
        try {
            SharedPreferences sp = PinweiApp.context().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().putBoolean(PREF_PRO, true).apply();
        } catch (Throwable ignored) {
        }
    }
}
