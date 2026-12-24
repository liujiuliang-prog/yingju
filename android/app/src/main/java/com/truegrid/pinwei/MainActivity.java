package com.truegrid.pinwei;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 品味 · 安卓 WebView 外壳（v1.0.8 起手机/电视拆成两个独立包）。
 *
 * 设计口径：
 * - 设备类型由构建期 device flavor 注入 BuildConfig.DEVICE_TYPE（phone/tv），
 *   不再运行时猜测——彻底消除国产盒子被误判成手机的问题。
 * - 手机包固定竖屏、电视包固定横屏（Manifest screenOrientation 也按 flavor 固化）；
 *   播放片花/影评全屏时由 WebChromeClient 临时切横屏，退出恢复各包默认方向。
 * - 两包共用同一份 Web 页面，靠 ?mode=tv|mobile 注入决定 UI 布局与扫码/二维码。
 * - DPAD / OK / 菜单键透传给网页；Home / 音量是系统键，不拦截。
 * - 返回键分层：全屏视频先退全屏 → 网页浮层 → 页面历史 → 退出。
 */
public class MainActivity extends Activity {
    private static final String TAG = "PinweiAPK";
    // v1.0.18：内置网页版——界面 HTML 打包进 assets，但用「真实 https 域名 + 请求拦截」
    // 的方式提供，而非 file://。背景：
    //   - v1.0.17 用 file:///android_asset/ 加载，origin=null，Android WebView 下
    //     file:// 跨域 POST(fetch→https://api.truegrid.cc.cd 登录)会挂起→登录卡"处理中"。
    //   - 改用 https://truegrid.cc.cd 作页面 origin（正常 https 环境，登录/跨域全正常），
    //     再用 shouldInterceptRequest 把该域名的 index.html 及静态资源替换为 assets 内置版，
    //     既不依赖线上旧站点、又不破坏 WebView 的 CORS/登录/存储行为。
    // 只内置"界面代码"；电影/评分/简介等"内容数据"仍实时请求 https://api.truegrid.cc.cd。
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
    // v1.9 广告生命周期：标记是否经历过 onPause，用于区分"冷启动"与"切回前台"。
    // 开屏只在切回前台时展示（冷启动不弹，符合官方"加载屏期间不打断"最佳实践）。
    private boolean wasPaused = false;
    // v1.10 扫码：请求码 + 是否支持相机（TV 无相机时隐藏扫码入口）。
    private static final int REQ_SCAN = 42;
    private boolean hasCamera = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);

        // v1.0.8：设备类型来自构建期 flavor（phone/tv），不再运行时猜测。
        // 国产盒子常被误判成手机（无 LEANBACK feature），改由用户按设备选装对应包即可根除。
        isTv = "tv".equals(BuildConfig.DEVICE_TYPE);
        originalOrientation = isTv
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;  // 手机固定竖屏
        setRequestedOrientation(originalOrientation);
        // v1.10：检测相机硬件，供网页端决定是否显示「扫一扫」入口。
        hasCamera = getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
                || android.hardware.Camera.getNumberOfCameras() > 0;

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        // v1.9 广告：开屏/插页初始化钩子（intl 接 AdMob / cn 空实现）。
        // 总开关 ADMOB_ENABLED=false 时两版均 no-op，零副作用；账号/ID 到位后仅改 intl 开关即上线。
        AdSplash.init(this);

        configureWebView();
        // v1.0.18：页面走真实 https 域名（正常 origin），由 shouldInterceptRequest 提供内置网页。
        // 必须带 ?mode= 让网页锁定正确的手机/电视模式，否则按 UA/屏宽误判（手机可能被当 TV）。
        web.loadUrl(BASE_URL + "?mode=" + (isTv ? "tv" : "mobile"));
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
        // v1.0.17 内置网页：允许加载 assets 里的本地 HTML/JS/CSS/SVG。
        s.setAllowFileAccess(true);
        // file:// 页面要 fetch 后台 https://api.truegrid.cc.cd（CORS=*），
        // 必须放行 file→任意来源的跨域，否则界面数据全线加载失败。
        // API 29+ 官方建议改 WebViewAssetLoader，但本工程零第三方依赖、minSdk21，
        // 此开关在 targetSdk34 仍有效，真机可控。
        s.setAllowUniversalAccessFromFileURLs(true);
        // v1.0.19 性能优化：v1.0.4 曾因"怕命中旧页面"设 LOAD_NO_CACHE，但那时界面是线上 SPA；
        // v1.0.17 起界面已内置进 assets（shouldInterceptRequest 本地返回），页面代码随 APK 更新，
        // 不存在"命中旧页面"风险。而 LOAD_NO_CACHE 会强制让带一年强缓存的 TMDB 海报
        // (cache-control: max-age=31919000) 每次都重新走网络，首屏十几张图 2s TTFB 叠加，
        // 这是访问慢的主因之一。改回 LOAD_DEFAULT：静态图命中缓存秒开；API 无 cache-control
        // 仍每次走网络保证数据新鲜；版本检查 checkAppUpdate 带 t=Date.now() 破缓存，更新照常即时生效。
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        String ua = s.getUserAgentString();
        if (ua == null || ua.isEmpty()) {
            ua = "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36";
        }
        // v1.2：拼接 flavor 版本标识（intl=PinweiIntl / cn=空）。网页端 YJAds 据此判定是否
        // 激活广告框架——国际版可激活、国内版永不激活(将来阉割)。开关默认仍全关，属预留。
        s.setUserAgentString(ua + " PinweiAndroid/1.0 (" + (isTv ? "TV" : "Phone") + ")"
                + getString(R.string.edition_tag));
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

            // v1.0.18：把内置网页"注入"到真实 https 域名下，保持正常 origin（登录/跨域/存储
            // 全部按标准 https 行为），同时界面用 assets 里的新版，不依赖线上旧站点。
            // 仅拦截首页与其静态资源；api.truegrid.cc.cd 是另一子域，登录 API 照常走网络。
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return null;
                String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.US);
                if (!host.equals("truegrid.cc.cd") && !host.equals("www.truegrid.cc.cd")) return null;
                String path = uri.getPath() == null ? "/" : uri.getPath();
                String asset = null;
                String mime = "text/html";
                if (path.equals("/") || path.equals("/index.html") || path.equals("/?mode=mobile") || path.equals("/?mode=tv")) {
                    asset = "index.html";
                } else if (path.equals("/phone-input.html") || path.equals("/phone-input")) {
                    // v1.0.29：配对页内置进 APK——扫码后走新版界面（登录码/远程录入码分流），
                    // 不再依赖线上 truegrid.cc.cd 旧页。保持 https origin 让 localStorage 登录态可用。
                    asset = "phone-input.html";
                } else if (path.equals("/qrcode.min.js")) {
                    asset = "qrcode.min.js"; mime = "application/javascript";
                } else if (path.equals("/brand-mark.svg")) {
                    asset = "brand-mark.svg"; mime = "image/svg+xml";
                } else if (path.equals("/favicon.svg")) {
                    asset = "favicon.svg"; mime = "image/svg+xml";
                } else if (path.equals("/version.json")) {
                    asset = "version.json"; mime = "application/json";
                }
                if (asset == null) return null; // 其它路径（apk/配对页/下载/API）走网络
                try {
                    InputStream is = getAssets().open(asset);
                    return new WebResourceResponse(mime, "UTF-8", is);
                } catch (IOException e) {
                    Log.w(TAG, "asset missing: " + asset);
                    return null;
                }
            }
        });

        // v1.0.7：APP 内点「立即下载」拿 APK 时，WebView 自身不处理二进制下载。
        // 交给系统浏览器（ACTION_VIEW）走标准下载/安装流程，避免点了没反应。
        // 只放行本站 apk/ 路径，其它下载请求不干预。
        web.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            if (url == null) return;
            try {
                Uri u = Uri.parse(url);
                String host = u.getHost();
                String path = u.getPath() == null ? "" : u.getPath().toLowerCase(Locale.US);
                String h = host == null ? "" : host.toLowerCase(Locale.US);
                if ((isHostOrSub(h, "truegrid.cc.cd") || isHostOrSub(h, "pages.dev"))
                        && path.startsWith("/apk/") && path.endsWith(".apk")) {
                    Intent dl = new Intent(Intent.ACTION_VIEW, u);
                    dl.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { startActivity(dl); }
                    catch (ActivityNotFoundException e) {
                        Toast.makeText(this, R.string.share_no_app, Toast.LENGTH_SHORT).show();
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "bad download url: " + e.getMessage());
            }
        });

        // v1.0.5：JS 桥接——供简介页「分享到播放器」把搜索关键字交给系统里的
        // TVBox 系播放器（FongMi/影视仓等支持 ACTION_SEARCH 带词直达搜索页）。
        // v1.10：同一桥接对象新增 scanQR()/hasCamera()——扫电视配对二维码。
        web.addJavascriptInterface(new PinweiBridge(), "PinweiBridge");

        chrome = new PinweiChromeClient();
        web.setWebChromeClient(chrome);
        web.requestFocus();
    }

    /**
     * v1.0.5 分享到播放器桥接。
     * 网页侧调用 PinweiBridge.shareSearch(keyword)：
     * 1) 优先发 ACTION_SEARCH（SearchManager.QUERY=keyword）——FongMi/影视仓等
     *    TVBox 系播放器声明了该 intent-filter，收到后带词直达搜索页；
     * 2) 无应用响应时降级为 ACTION_SEND 文本分享（微信/备忘录/浏览器等可接收）；
     * 3) 仍无处理器返回 false，网页侧据此提示手动复制。
     * 返回 boolean 给网页，便于 UI 反馈。所有调用都在 UI 线程执行。
     */
    public class PinweiBridge {
        /**
         * 切换账号：本机留底账户名 + Android Keystore AES/GCM 加密的 session token。
         * 绝不明文存密码；API 23 以下或无安全存储能力时不落盘凭据。
         */
        @android.webkit.JavascriptInterface
        public boolean saveAccountCredential(final String username, final String token) {
            if (username == null || token == null || username.trim().isEmpty() || token.trim().isEmpty()) return false;
            try {
                SharedPreferences sp = getSharedPreferences("pinwei_auth", MODE_PRIVATE);
                JSONArray arr = new JSONArray(sp.getString("saved_accounts_enc", "[]"));
                JSONArray next = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    if (!username.equals(o.optString("username"))) next.put(o);
                }
                next.put(new JSONObject().put("username", username).put("token", token));
                String enc = encryptAccounts(next.toString());
                if (enc == null) return false;
                sp.edit().putString("saved_accounts_enc", enc).apply();
                return true;
            } catch (Exception e) {
                Log.w(TAG, "saveAccountCredential failed", e);
                return false;
            }
        }

        @android.webkit.JavascriptInterface
        public String getAccountCredentials() {
            try {
                SharedPreferences sp = getSharedPreferences("pinwei_auth", MODE_PRIVATE);
                String plain = decryptAccounts(sp.getString("saved_accounts_enc", ""));
                return plain == null ? "[]" : plain;
            } catch (Exception e) {
                return "[]";
            }
        }

        @android.webkit.JavascriptInterface
        public boolean removeAccountCredential(final String username) {
            if (username == null) return false;
            try {
                SharedPreferences sp = getSharedPreferences("pinwei_auth", MODE_PRIVATE);
                String plain = decryptAccounts(sp.getString("saved_accounts_enc", ""));
                if (plain == null) return false;
                JSONArray arr = new JSONArray(plain), next = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    if (!username.equals(o.optString("username"))) next.put(o);
                }
                String enc = encryptAccounts(next.toString());
                if (enc == null) return false;
                sp.edit().putString("saved_accounts_enc", enc).apply();
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        private SecretKey accountKey() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null;
            try {
                KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                SecretKey k = (SecretKey) ks.getKey("pinwei_phone_accounts_v1", null);
                if (k != null) return k;
                KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                kg.init(new KeyGenParameterSpec.Builder("pinwei_phone_accounts_v1",
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build());
                return kg.generateKey();
            } catch (Exception e) {
                return null;
            }
        }

        private String encryptAccounts(String plain) {
            SecretKey k = accountKey();
            if (k == null) return null;
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, k);
                byte[] iv = c.getIV();
                byte[] cipher = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
                byte[] blob = new byte[iv.length + cipher.length];
                System.arraycopy(iv, 0, blob, 0, iv.length);
                System.arraycopy(cipher, 0, blob, iv.length, cipher.length);
                return Base64.encodeToString(blob, Base64.NO_WRAP);
            } catch (Exception e) {
                return null;
            }
        }

        private String decryptAccounts(String enc) {
            SecretKey k = accountKey();
            if (k == null || enc == null || enc.isEmpty()) return null;
            try {
                byte[] blob = Base64.decode(enc, Base64.NO_WRAP);
                if (blob.length <= 12) return null;
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, blob, 0, 12));
                return new String(c.doFinal(blob, 12, blob.length - 12), StandardCharsets.UTF_8);
            } catch (Exception e) {
                return null;
            }
        }

        /** 024：片花/影评搜索页用系统浏览器(Custom Tabs)打开，返回键回本应用。 */
        @android.webkit.JavascriptInterface
        public boolean openUrl(final String url) {
            if (url == null || url.trim().isEmpty()) return false;
            runOnUiThread(() -> {
                try { openInCustomTab(Uri.parse(url.trim())); }
                catch (Exception e) { Log.w(TAG, "openUrl failed: " + url, e); }
            });
            return true;
        }

        @android.webkit.JavascriptInterface
        public boolean shareSearch(final String keyword) {
            if (keyword == null || keyword.trim().isEmpty()) return false;
            final String kw = keyword.trim();
            runOnUiThread(() -> doShareSearch(kw));
            return true;
        }

        private void doShareSearch(String kw) {
            // 0) 国际版专属：合法开源播放器的官方 deep link 带词直达（intl sourceSet 实现）。
            //    cn 包此调用恒返回 false，且编译期不含相关代码（见 src/cn/.../ShareDirect.java）。
            //    未安装或未响应则回退下面逐级降级。
            if (ShareDirect.tryDirect(MainActivity.this, kw)) return;

            // 1) 带词直达搜索页：标准 ACTION_SEARCH，FongMi/影视仓等会响应。
            Intent search = new Intent(Intent.ACTION_SEARCH);
            search.putExtra(SearchManager.QUERY, kw);
            if (startIfResolvable(search)) return;

            // 2) 降级：系统文本分享面板，用户可选任意能收文本的应用。
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, kw);
            send.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.app_name));
            if (hasHandler(send)) {
                send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(Intent.createChooser(send, getString(R.string.share_to_player)));
                    return;
                } catch (ActivityNotFoundException ignored) {
                    // 落到下面的兜底提示。
                }
            }

            // 3) 极端情况无任何处理器：提示用户手动复制（网页侧已有复制按钮兜底）。
            Toast.makeText(MainActivity.this, R.string.share_no_app, Toast.LENGTH_SHORT).show();
        }

        // ============ v1.0.12 去哪看：本机已装应用卡（纯动态发现，真实名/图标）============

        /**
         * 返回本机已装、能响应标准搜索意图的应用 JSON 数组（含真实 label / 图标 data URI / 命中的 action）。
         * 网页据此渲染「去哪看」应用卡；零 scheme、零点名、只查 intent——cn/intl 通用合规。
         * 无应用时返回 "[]"，网页据此隐藏整块，不引导安装。
         */
        @android.webkit.JavascriptInterface
        public String getLaunchTargets() {
            try {
                return LaunchTargets.toJson(LaunchTargets.discover(MainActivity.this));
            } catch (Exception e) {
                Log.w(TAG, "getLaunchTargets failed: " + e.getMessage());
                return "[]";
            }
        }

        /**
         * 用标准搜索意图带词直达目标应用的搜索页（免粘贴）；失败降级复制 + 启动主界面。
         * @param pkg 目标包名（来自 getLaunchTargets，非硬编码）
         * @param keyword 搜索词（片名）
         * @param action 命中的标准搜索意图 action（来自 getLaunchTargets）
         */
        @android.webkit.JavascriptInterface
        public boolean launchTarget(final String pkg, final String keyword, final String action) {
            return launchTargetV2(pkg, keyword, action, null);
        }

        /**
         * v2（v1.0.13）：带词深链优先的智能选路，与 TV 端同源。
         * 深链模板从服务端规则表下发（数据在服务端，客户端源码零 scheme 字符串，守住合规红线），
         * 网页把已装目标对应的 uriTemplates 以 JSON 数组传入；为空时行为与旧 launchTarget 完全一致。
         * 选路：①带词深链({query})直达搜索/详情 → ②标准搜索意图带词直达 → ③复制+打开主界面。
         * @param deeplinksJson 该应用的带词深链模板 JSON 数组（模板来自服务端规则表，含 {query} 占位符）；可 null
         */
        @android.webkit.JavascriptInterface
        public boolean launchTargetV2(final String pkg, final String keyword,
                                      final String action, final String deeplinksJson) {
            if (pkg == null || pkg.trim().isEmpty() || keyword == null || keyword.trim().isEmpty()) return false;
            final String kw = keyword.trim();
            final String dl = (deeplinksJson == null || deeplinksJson.trim().isEmpty()) ? null : deeplinksJson.trim();
            runOnUiThread(() -> launchTargetOnUiV2(pkg, kw, action, dl));
            return true;
        }

        private void launchTargetOnUiV2(String pkg, String kw, String action, String deeplinksJson) {
            // ① 带词深链优先：把 {query} 换成片名，逐个 try（模板来自服务端规则表，非硬编码）
            if (deeplinksJson != null) {
                try {
                    org.json.JSONArray arr = new org.json.JSONArray(deeplinksJson);
                    for (int i = 0; i < arr.length(); i++) {
                        String tpl = arr.optString(i, "");
                        if (tpl.indexOf("{query}") < 0) continue;  // 裸首页 scheme 不参与，交搜索意图兜底
                        String uri = tpl.replace("{query}", Uri.encode(kw));
                        Intent deep = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
                        deep.setPackage(pkg);
                        if (startIfResolvable(deep)) return;
                    }
                } catch (Exception ignored) { /* 模板解析失败 → 走搜索意图 */ }
            }

            // ② 标准搜索意图带词直达（免粘贴的关键路径）
            String useAction = (action != null && !action.trim().isEmpty())
                    ? action
                    : android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH;
            Intent search = new Intent(useAction);
            search.setPackage(pkg);
            search.putExtra(android.app.SearchManager.QUERY, kw);
            if (android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH.equals(useAction)) {
                search.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
            }
            // 不加 NEW_TASK：让目标压入品味 task，返回键回到品味而非桌面（bridge 在 Activity 内执行）。
            if (startIfResolvable(search)) return;

            // 2) 兜底：复制片名 + 启动主界面（纯本地播放器唯一可行路径）
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("title", kw));
            }
            Intent launch = null;
            try {
                launch = getPackageManager().getLaunchIntentForPackage(pkg);
            } catch (Exception ignored) {
            }
            if (launch != null) {
                try {
                    startActivity(launch);
                    String label = pkg;
                    try {
                        label = getPackageManager().getApplicationLabel(
                                getPackageManager().getApplicationInfo(pkg, 0)).toString();
                    } catch (Exception ignored) {
                    }
                    Toast.makeText(MainActivity.this, "已复制《" + kw + "》，打开" + label + "后直接粘贴就能搜",
                            Toast.LENGTH_LONG).show();
                    return;
                } catch (ActivityNotFoundException ignored) {
                }
            }
            Toast.makeText(MainActivity.this, R.string.share_no_app, Toast.LENGTH_SHORT).show();
        }

        /**
         * v1.3 广告落地页专用：网页侧广告位点击时调用 PinweiBridge.openAd(url)。
         * 与正常外链不同——广告落地页走独立浏览器（ACTION_VIEW + NEW_TASK，不带 Custom Tabs 的
         * SESSION extra），用户停留在浏览器完成转化，不被 Custom Tabs 的"同 task 一键返回"拉回 APP。
         * 这是联盟转化追踪的要求（APP-022 点名的外链冲突点）。仅 YJAds 激活时才可能调用；
         * 关闭时网页无广告位、不触发本方法。只接受 http(s)，杜绝 javascript: 等危险 scheme。
         */
        @android.webkit.JavascriptInterface
        public boolean openAd(final String url) {
            if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return false;
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(intent);
                } catch (ActivityNotFoundException e) {
                    Log.w(TAG, "no browser handler for ad: " + url);
                }
            });
            return true;
        }

        /**
         * v1.10 扫码入口：网页端「扫一扫」点击时调用，启动内置扫码 Activity。
         * 返回 boolean 供网页判断是否有相机能力——无相机（TV）返回 false，网页据此隐藏入口。
         * 所有调用在 UI 线程执行。
         */
        @android.webkit.JavascriptInterface
        public boolean scanQR() {
            if (isTv || !hasCamera) return false;
            runOnUiThread(() -> {
                try {
                    Intent scan = new Intent(MainActivity.this, ScanActivity.class);
                    startActivityForResult(scan, REQ_SCAN);
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(MainActivity.this, R.string.scan_unavailable, Toast.LENGTH_SHORT).show();
                }
            });
            return true;
        }

        /** 网页端据此决定是否在手机端显示「扫一扫」入口。 */
        @android.webkit.JavascriptInterface
        public boolean hasCamera() {
            return !isTv && hasCamera;
        }

        // ============ APP 版本更新（v1.0.11）============

        /** 网页端读取本机版本信息，返回 JSON：{code, name, platform} */
        @android.webkit.JavascriptInterface
        public String getAppVersion() {
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("code", BuildConfig.VERSION_CODE);
                o.put("name", BuildConfig.VERSION_NAME);
                o.put("platform", isTv ? "tvx5" : "phone");
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        /** 自动检查更新开关（存本地 SharedPreferences，默认开） */
        @android.webkit.JavascriptInterface
        public boolean getAutoUpdate() {
            return getPrefs().getBoolean("auto_update", true);
        }

        @android.webkit.JavascriptInterface
        public void setAutoUpdate(boolean enabled) {
            getPrefs().edit().putBoolean("auto_update", enabled).apply();
        }

        /**
         * 用系统 DownloadManager 下载 APK 到公共 Download 目录。
         * 下载完成后系统通知栏会出现安装入口（各 Android 版本通用，无需 FileProvider/ROOT）。
         * 只放行本站 apk/ 目录下的 .apk，杜绝被网页注入下载恶意包。
         */
        @android.webkit.JavascriptInterface
        public boolean downloadApk(String rawUrl) {
            if (rawUrl == null) return false;
            try {
                Uri u = Uri.parse(rawUrl);
                String h = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.US);
                String p = u.getPath() == null ? "" : u.getPath().toLowerCase(Locale.US);
                if (!(isHostOrSub(h, "truegrid.cc.cd") || isHostOrSub(h, "pages.dev")
                        || isHostOrSub(h, "workbuddy.host"))) return false;
                if (!p.startsWith("/apk/") || !p.endsWith(".apk")) return false;
                String name = "pinwei-" + System.currentTimeMillis() + ".apk";
                DownloadManager.Request req = new DownloadManager.Request(u);
                req.setTitle(getString(R.string.app_name) + " 更新");
                req.setDescription("下载完成后点击通知安装");
                req.setMimeType("application/vnd.android.package-archive");
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) {
                    dm.enqueue(req);
                    return true;
                }
            } catch (Exception e) {
                Log.w(TAG, "downloadApk failed: " + e.getMessage());
            }
            return false;
        }

        private SharedPreferences getPrefs() {
            return getSharedPreferences("pinwei_app", Context.MODE_PRIVATE);
        }

        private boolean startIfResolvable(Intent intent) {
            if (!hasHandler(intent)) return false;
            try {
                // 在 Activity 内启动，不加 NEW_TASK：目标压入品味 task，返回键回到品味而非桌面。
                // 注意：若目标应用自身声明 singleTask/singleInstance，返回行为由目标应用决定，属系统边界。
                startActivity(intent);
                return true;
            } catch (ActivityNotFoundException e) {
                return false;
            }
        }

        // 是否存在除本应用之外的处理器（Android 11+ 包可见性由 Manifest <queries> 保证）。
        private boolean hasHandler(Intent intent) {
            PackageManager pm = getPackageManager();
            List<ResolveInfo> targets = pm.queryIntentActivities(intent, 0);
            if (targets == null || targets.isEmpty()) return false;
            for (ResolveInfo info : targets) {
                if (info != null && info.activityInfo != null
                        && getPackageName().equals(info.activityInfo.packageName)) continue;
                return true;
            }
            return false;
        }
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
            // v1.9 广告：退出前尝试插页（总开关关/未就绪/购买态时直接 finish，零延迟）。
            AdSplash.showInterstitial(this, this::finish);
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackAt < 2000) {
            AdSplash.showInterstitial(this, this::finish);
            return;
        }
        lastBackAt = now;
        Toast.makeText(this, R.string.exit_hint, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (web != null) web.onPause();
        // v1.9 广告：记录"曾切到后台"，供切回前台时判断可否展示开屏。
        wasPaused = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        // v1.9 广告：仅"切回前台"尝试开屏；冷启动首次 onResume 时 wasPaused=false，不弹。
        // 开屏是否真正展示由 AdMobManager 判定（总开关/购买态/广告就绪/有效期）。
        if (wasPaused) {
            wasPaused = false;
            AdSplash.onResume(this);
        }
    }

    /**
     * v1.10：接收扫码结果。ScanActivity 只回传本站配对链接（truegrid.cc.cd/phone-input.html?code=），
     * 这里再次校验 host，确认站内后在 WebView 内打开，走手机登录/远程输入流程。
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SCAN || resultCode != RESULT_OK || data == null || web == null) return;
        String url = data.getStringExtra(ScanActivity.EXTRA_URL);
        if (url == null) return;
        try {
            Uri u = Uri.parse(url);
            String host = u.getHost();
            if (host == null) return;
            String h = host.toLowerCase(Locale.US);
            // 双层白名单：站内在 WebView 打开；绝不把扫码结果交给外部浏览器。
            if (isHostOrSub(h, "truegrid.cc.cd") || isHostOrSub(h, "pages.dev")) {
                web.loadUrl(url);
            }
        } catch (Exception e) {
            Log.w(TAG, "bad scan result: " + e.getMessage());
        }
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
