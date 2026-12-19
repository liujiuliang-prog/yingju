package com.truegrid.pinwei;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.util.Locale;

/**
 * 品味 · 安卓单 APK WebView 外壳。
 *
 * 设计口径：
 * - 手机与 TV 同一个 APK；设备类型只决定默认方向与 mode 注入，不决定控制方式。
 * - DPAD / OK / 菜单键透传给网页；Home / 音量是系统键，不拦截。
 * - 返回键分层：全屏视频先退全屏 → 网页浮层 → 页面历史 → 退出。
 * - 遥控器与蓝牙鼠标可同时在线，网页按最后活跃输入事件源切换。
 */
public class MainActivity extends Activity {
    private static final String TAG = "PinweiAPK";
    // 外壳契约（冻结，勿随 Web 改动）：BASE_URL 指向生产域。
    // Web 的 UI/功能/bug 修复通过 Pages 部署即时生效，无需改此常量或重打包 APK。
    // 仅当域名/路径真正迁移时才改这里并重出包。详见 APP外壳契约_v1.md。
    private static final String BASE_URL = "https://truegrid.cc.cd/";

    private WebView web;
    private PinweiChromeClient chrome;
    private FrameLayout root;
    private View customView;
    private android.webkit.WebChromeClient.CustomViewCallback customViewCallback;
    private int originalOrientation;
    private boolean isTv;
    private long lastBackAt = 0L;
    private boolean destroyed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);

        isTv = isTvDevice();
        originalOrientation = isTv
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_USER;
        setRequestedOrientation(originalOrientation);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        configureWebView();
        web.loadUrl(BASE_URL + "?mode=" + (isTv ? "tv" : "mobile"));
    }

    private boolean isTvDevice() {
        PackageManager pm = getPackageManager();
        boolean leanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        boolean television = pm.hasSystemFeature("android.hardware.type.television");
        Log.i(TAG, "device detected: " + (television || leanback ? "tv" : "phone"));
        return television || leanback;
    }

    private void configureWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        // v1.0.4：Web 侧高频迭代（登录态/账号菜单等即时修复），真机 WebView 用默认缓存
        // 会命中旧页面导致"修复已上线但真机仍是老行为"。强制不走缓存，每次启动取线上最新。
        // 本应用是轻量 SPA（单页 <600KB），无缓存的性能代价可忽略。
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        String ua = s.getUserAgentString();
        if (ua == null || ua.isEmpty()) {
            ua = "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36";
        }
        s.setUserAgentString(ua + " PinweiAndroid/1.0 (" + (isTv ? "TV" : "Phone") + ")");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        }

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleExternalUrl(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                return handleExternalUrl(request.getUrl().toString());
            }
        });

        chrome = new PinweiChromeClient();
        web.setWebChromeClient(chrome);
        web.requestFocus();
    }

    // Custom Tabs 协议常量：framework 手写，保持工程零第三方依赖、useAndroidX=false。
    // 新旧两套 key 都带上，兼容只认 support.* 的老浏览器与认 androidx.* 的新浏览器。
    private static final String EXTRA_SESSION_NEW = "androidx.browser.customtabs.extra.SESSION";
    private static final String EXTRA_SESSION_OLD = "android.support.customtabs.extra.SESSION";
    private static final String EXTRA_TOOLBAR_NEW = "androidx.browser.customtabs.extra.TOOLBAR_COLOR";
    private static final String EXTRA_TOOLBAR_OLD = "android.support.customtabs.extra.TOOLBAR_COLOR";

    private boolean handleExternalUrl(String url) {
        if (url == null || url.startsWith("about:") || url.startsWith("data:") || url.startsWith("javascript:")) {
            return false;
        }
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        if (host == null) return false;
        String h = host.toLowerCase(Locale.US);
        // 本站与 API 继续在 WebView 内打开；其它链接走 Custom Tabs。
        if (isHostOrSub(h, "pages.dev") || isHostOrSub(h, "truegrid.cc.cd")) return false;
        openInCustomTab(uri);
        return true;
    }

    /**
     * 外链用 Custom Tabs 打开（v1.0.3）：带 SESSION extra，支持该协议的浏览器会把页面
     * 作为本应用 task 的一部分呈现，系统返回键/工具栏关闭键都直接回到本应用，
     * 不会停在浏览器首页或 YouTube 频道页——这是相对 ACTION_VIEW 的关键改进。
     * 不支持 Custom Tabs 的浏览器会忽略 extra、退回普通 VIEW，行为与旧版一致（不崩）。
     */
    private void openInCustomTab(Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        Bundle session = new Bundle();
        intent.putExtra(EXTRA_SESSION_NEW, session);
        intent.putExtra(EXTRA_SESSION_OLD, session);
        intent.putExtra(EXTRA_TOOLBAR_NEW, 0xFF1A1D24); // 与品味深色主题一致
        intent.putExtra(EXTRA_TOOLBAR_OLD, 0xFF1A1D24);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            // 极端情况：设备无任何处理器。退回普通 VIEW 再试一次，仍失败则仅记录。
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (ActivityNotFoundException ignored) {
                Log.w(TAG, "no external handler for " + uri);
            }
        }
    }

    // 精确域名或其子域，避免 eviltruegrid.cc.cd 之类被 endsWith 误判为站内。
    private static boolean isHostOrSub(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                onBackPressedFromRemote();
            }
            return true;
        }

        // TV 遥控器实际要接管的只有这四类：DPAD、OK、返回、菜单。
        // 其余键（Home / 音量 / 电源）交系统，避免破坏 TV 基本操作。
        if (isAppKey(keyCode) && event.getAction() == KeyEvent.ACTION_DOWN) {
            web.requestFocus();
            return web.dispatchKeyEvent(event);
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean isAppKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_MENU
                || keyCode == KeyEvent.KEYCODE_ESCAPE;
    }

    private void onBackPressedFromRemote() {
        if (customView != null) {
            chrome.onHideCustomView();
            return;
        }
        if (destroyed) return;
        web.evaluateJavascript(
                "(function(){try{return window.__pinweiBack&&window.__pinweiBack()?1:0}catch(e){return 0}})()",
                value -> {
                    if (destroyed) return;
                    if ("1".equals(value)) return; // 网页浮层已关闭
                    runOnUiThread(() -> {
                        if (web.canGoBack()) {
                            web.goBack();
                        } else {
                            exitApp();
                        }
                    });
                });
    }

    private void exitApp() {
        if (isTv) {
            finish();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackAt < 2000) {
            finish();
            return;
        }
        lastBackAt = now;
        Toast.makeText(this, R.string.exit_hint, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (customView != null) chrome.onHideCustomView();
        if (web != null) {
            web.stopLoading();
            web.setWebChromeClient(null);
            web.setWebViewClient(null);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    private class PinweiChromeClient extends WebChromeClient {
        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) {
                callback.onCustomViewHidden();
                return;
            }
            customView = view;
            customViewCallback = callback;
            web.setVisibility(View.GONE);
            root.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }

        @Override
        public void onHideCustomView() {
            if (customView == null) return;
            root.removeView(customView);
            customView = null;
            if (customViewCallback != null) {
                try { customViewCallback.onCustomViewHidden(); } catch (Exception ignored) {}
                customViewCallback = null;
            }
            web.setVisibility(View.VISIBLE);
            setRequestedOrientation(originalOrientation);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }
}
