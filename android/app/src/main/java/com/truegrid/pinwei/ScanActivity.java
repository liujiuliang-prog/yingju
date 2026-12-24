package com.truegrid.pinwei;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 品味 · 内置扫码（v1.10）。
 *
 * 用途：手机端扫电视屏幕上显示的配对二维码，拿到 phone-input.html?code=XXXX 链接后
 * 交由 MainActivity 在 WebView 内打开，完成「扫码登录 / 远程输入」二合一流程。
 *
 * 设计约束：
 * - 只用 framework Camera API + zxing core（纯 Java），不引入 AndroidX/AppCompat，
 *   cn/intl 两 flavor 通用、minSdk 21 兼容，工程零第三方 UI 依赖。
 * - 只接受本站配对链接（truegrid.cc.cd / pages.dev 的 phone-input.html?code=），
 *   扫到其它二维码明确提示、绝不明文展示或跳转，避免误扫无关码。
 * - 相机权限运行时申请；无相机/无权限/解码失败都有明确退出，不卡死。
 */
public class ScanActivity extends Activity {
    public static final String TAG = "PinweiScan";
    public static final String EXTRA_URL = "scan_url";
    private static final int REQ_CAMERA = 31;

    private TextureView texture;
    private FrameLayout previewBox;
    private View frame;
    private FrameLayout root;
    private int camDisplayW = 0, camDisplayH = 0;   // 旋转 90° 后的实际显示宽高
    private Camera camera;
    private MultiFormatReader reader;
    private volatile boolean decoded = false;   // 识别成功后置位，防止重复回调
    private boolean cnLang = true;               // 界面语言：默认中文，扫码页文案极简

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        // 跟随 APP 界面语言（zh/hant/en/ja/ko），仅用于本页几句提示。
        String lang = loadUiLang();
        cnLang = !lang.startsWith("en") && !lang.startsWith("ja") && !lang.startsWith("ko");

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // R53：相机预览按传感器原始宽高比等比居中显示，杜绝满屏拉伸成长方形；
        // 取景框与 previewBox 同尺寸，保证框与预览比例一致。
        previewBox = new FrameLayout(this);
        texture = new TextureView(this);
        previewBox.addView(texture, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(previewBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        // 取景框遮罩（四角线）+ 顶部提示 + 底部取消，纯代码构建，无 layout 资源。
        TextView hint = new TextView(this);
        hint.setText(cnLang ? "把电视屏幕上的二维码放进框内" : "Place the TV's QR code inside the frame");
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(24, 48, 24, 12);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.gravity = Gravity.TOP;
        root.addView(hint, hp);

        View frame = new View(this) {
            @Override protected void onDraw(android.graphics.Canvas c) {
                super.onDraw(c);
                int w = getWidth(), h = getHeight();
                int side = Math.min(w, h) * 3 / 5;
                int l = (w - side) / 2, t = (h - side) / 2, r = l + side, b = t + side;
                android.graphics.Paint p = new android.graphics.Paint();
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setColor(0xFFFFD37A);
                p.setStrokeWidth(6);
                int corner = side / 6;
                c.drawLine(l, t, l + corner, t, p); c.drawLine(l, t, l, t + corner, p);
                c.drawLine(r, t, r - corner, t, p); c.drawLine(r, t, r, t + corner, p);
                c.drawLine(l, b, l + corner, b, p); c.drawLine(l, b, l, b - corner, p);
                c.drawLine(r, b, r - corner, b, p); c.drawLine(r, b, r, b - corner, p);
            }
        };
        this.frame = frame;
        previewBox.addView(frame, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView cancel = new TextView(this);
        cancel.setText(cnLang ? "取消" : "Cancel");
        cancel.setTextColor(Color.WHITE);
        cancel.setTextSize(16);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(24, 24, 24, 56);
        cancel.setBackgroundColor(0x99000000);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.gravity = Gravity.BOTTOM;
        cancel.setLayoutParams(cp);
        cancel.setOnClickListener(v -> finish());
        root.addView(cancel);

        setContentView(root);

        reader = new MultiFormatReader();
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        // 只认 QR，减少误识别与解码耗时。
        List<BarcodeFormat> formats = new ArrayList<>();
        formats.add(BarcodeFormat.QR_CODE);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, formats);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        reader.setHints(hints);

        texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                if (hasCameraPermission()) startCamera(st);
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
                    requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { fitPreviewBox(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { stopCamera(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
    }

    private String loadUiLang() {
        try {
            android.content.SharedPreferences p = getSharedPreferences("yj_prefs", MODE_PRIVATE);
            String l = p.getString("ui_lang", "");
            if (l != null && !l.isEmpty()) return l;
        } catch (Exception ignored) {}
        return Locale.getDefault().getLanguage();
    }

    private boolean hasCameraPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        return checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int reqCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(reqCode, permissions, grantResults);
        if (reqCode == REQ_CAMERA) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (texture != null && texture.getSurfaceTexture() != null) startCamera(texture.getSurfaceTexture());
            } else {
                Toast.makeText(this, cnLang ? "需要相机权限才能扫码" : "Camera permission is required", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    private void startCamera(SurfaceTexture st) {
        if (camera != null) return;
        try {
            camera = Camera.open();
            Camera.Parameters params = camera.getParameters();
            // 选一个接近正方、分辨率适中的预览尺寸，兼顾取景与解码速度。
            List<Camera.Size> sizes = params.getSupportedPreviewSizes();
            Camera.Size best = pickPreviewSize(sizes);
            if (best != null) {
                params.setPreviewSize(best.width, best.height);
                // setDisplayOrientation(90) 后，屏幕上的宽高相对于传感器互换
                camDisplayW = best.height;
                camDisplayH = best.width;
                fitPreviewBox();
            }
            params.setPreviewFormat(android.graphics.ImageFormat.NV21);
            List<String> focusModes = params.getSupportedFocusModes();
            if (focusModes != null && focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            else if (focusModes != null && focusModes.contains(Camera.Parameters.FOCUS_MODE_AUTO))
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            camera.setParameters(params);

            // 竖屏：相机旋转 90°。
            camera.setDisplayOrientation(90);

            camera.setPreviewTexture(st);
            camera.setPreviewCallback((data, cam) -> decodeFrame(data, cam));
            camera.startPreview();
        } catch (Exception e) {
            Log.w(TAG, "startCamera failed: " + e.getMessage());
            Toast.makeText(this, cnLang ? "无法打开相机" : "Cannot open camera", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    /** R53：按相机实际显示宽高比在根容器内居中适配，保持原始比例不变形。 */
    private void fitPreviewBox() {
        if (root == null || previewBox == null || camDisplayW <= 0 || camDisplayH <= 0) return;
        int rw = root.getWidth(), rh = root.getHeight();
        if (rw <= 0 || rh <= 0) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            rw = dm.widthPixels; rh = dm.heightPixels;
        }
        float ratio = camDisplayW * 1f / camDisplayH;
        int w, h;
        if (rw * 1f / rh > ratio) {
            h = rh; w = Math.round(rh * ratio);
        } else {
            w = rw; h = Math.round(rw / ratio);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) previewBox.getLayoutParams();
        if (lp != null && lp.width == w && lp.height == h) return;
        previewBox.setLayoutParams(new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
    }

    private Camera.Size pickPreviewSize(List<Camera.Size> sizes) {
        if (sizes == null || sizes.isEmpty()) return null;
        Camera.Size best = null;
        long bestScore = Long.MAX_VALUE;
        for (Camera.Size s : sizes) {
            if (s.width > 1920 || s.height > 1920) continue;
            float ratio = s.width * 1f / s.height;
            // 偏好 4:3 或 16:9，分辨率不要过小（解码需要足够像素）。
            long score = Math.round(Math.abs(ratio - 1.333f) * 1000) + Math.abs(s.height - 720);
            if (s.height >= 480 && score < bestScore) { bestScore = score; best = s; }
        }
        return best != null ? best : sizes.get(0);
    }

    private void decodeFrame(byte[] data, Camera cam) {
        if (decoded) return;
        try {
            Camera.Size size = cam.getParameters().getPreviewSize();
            if (size == null) return;
            PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(
                    data, size.width, size.height, 0, 0, size.width, size.height, false);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(src));
            Result result = reader.decode(bitmap);
            String url = result.getText();
            if (url != null && isPairUrl(url)) {
                decoded = true;
                Intent res = new Intent();
                res.putExtra(EXTRA_URL, url);
                setResult(RESULT_OK, res);
                finish();
            } else if (url != null) {
                // 扫到了但不是本站配对码：只提示、不跳转、不明文展示内容。
                runOnUiThread(() -> Toast.makeText(this,
                        cnLang ? "这不是电视上的配对二维码，请扫电视屏幕上的码" : "Not a pairing QR — scan the code shown on your TV",
                        Toast.LENGTH_SHORT).show());
                decoded = true;
                // 稍作停顿后允许重扫，避免同一帧反复提示。
                texture.postDelayed(() -> decoded = false, 1200);
            }
        } catch (Exception ignored) {
            // 每帧解不出码属正常，继续扫描。
        }
    }

    /** 只接受本站配对链接，杜绝误扫无关二维码引发歧义。 */
    private boolean isPairUrl(String url) {
        try {
            Uri u = Uri.parse(url);
            String host = u.getHost();
            if (host == null) return false;
            String h = host.toLowerCase(Locale.US);
            boolean site = h.equals("truegrid.cc.cd") || h.endsWith(".truegrid.cc.cd") || h.endsWith("pages.dev");
            String path = u.getPath() == null ? "" : u.getPath().toLowerCase(Locale.US);
            String code = u.getQueryParameter("code");
            return site && path.endsWith("phone-input.html") && code != null && !code.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private void stopCamera() {
        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
                camera.release();
            } catch (Exception ignored) {}
            camera = null;
        }
    }

    @Override protected void onPause() { super.onPause(); stopCamera(); }
    @Override protected void onResume() {
        super.onResume();
        if (decoded) return;
        if (texture != null && texture.getSurfaceTexture() != null && hasCameraPermission())
            startCamera(texture.getSurfaceTexture());
    }
    @Override protected void onDestroy() { stopCamera(); if (reader != null) reader.reset(); super.onDestroy(); }
}
