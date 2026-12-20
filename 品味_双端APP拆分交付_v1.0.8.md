# 品味 · 手机/电视双包拆分交付 v1.0.8（2026-12-20）

## 0. 一句话

**推翻 v1.0.7 的"单 APK 自动识别设备"，改为手机/电视两个独立包，按设备选装；方向在构建期固化，彻底根除国产盒子被误判成手机的顽疾。**

## 1. 为什么要拆（PM 2026-12-20 拍板）

v1.0.7 用 `isTvDevice()` 运行时判断（LEANBACK feature / 无触摸+无电话 / 系统属性兜底），但国产盒子/智能电视型号杂、feature 上报不一，仍会误判——表现是电视装了包却进竖屏手机版、扫码/二维码错乱。

根因是"让程序猜设备类型"。PM 决断：**不猜了，让用户按设备选包**：

| 设备 | 装哪个包 | 方向 | 交互 |
|---|---|---|---|
| 手机 | 手机版 `...phone` | 固定竖屏 | 触摸 + 扫一扫（相机权限）；播放片花/影评时全屏转横屏 |
| 电视/机顶盒 | 电视版 `...tv` | 固定横屏 | 遥控器 + 出二维码（手机扫码登录），不需要摄像头 |

方向写死在各自 APK 里，不再运行时判断，误判问题从根上消失。

## 2. 关于 arm7 / arm8 / universal（PM 曾提，结论：无需分包）

PM 担心"做两版会不会破坏老电视 arm7 兼容，要不要 arm7/arm8 各做一个再合成 universal"。核查结论：**不需要**，原因：

- 本 App 是 WebView 外壳，唯一第三方库是 ZXing core（**纯 Java**）；工程内**没有任何 `.so` 原生库**，也没有 `abiFilters`/`ndk`/`splits` 配置。
- Android 仅在 APK 含 `lib/<abi>/` 目录时按 CPU 挑 native 库；没有该目录，系统**完全不看架构**，arm7、arm8、x86 都能装。
- 老电视真正的坎是 Android 版本（`minSdk 21`，覆盖 5.0+）与系统 WebView 过旧（已用 ES5 降级 + aspect-ratio 兜底解决），**与 CPU 位宽无关**。

所以现有单包（及拆分后的两个包）本身就是全 CPU 架构通用的 "universal"，再合成一遍是白做功，还会引入签名/版本管理负担。PM 已确认跳过。

## 3. 四个变体与包名（重要：包名变了）

`edition`（cn/intl）× `device`（phone/tv）共 4 个变体：

| 变体 | 包名 | 方向 | 版本 | 用途 |
|---|---|---|---|---|
| cnPhone | `com.truegrid.pinwei.phone` | 竖屏 | 1.0.8 (vc 10) | **官网手机版** |
| cnTv | `com.truegrid.pinwei.tv` | 横屏 | 1.0.8 (vc 10) | **官网电视版** |
| intlPhone | `com.truegrid.pinwei.intl.phone` | 竖屏 | 1.0.8-intl (vc 10) | 国际手机版（+AdMob/Stremio） |
| intlTv | `com.truegrid.pinwei.intl.tv` | 横屏 | 1.0.8-intl (vc 10) | 国际电视版 |

> ⚠️ **覆盖升级代价（PM 已知悉并选择"不同包名"）**：旧线上包是 `com.truegrid.pinwei`，与新版两个包名都不同，**无法覆盖升级**。老用户点下载会装成新包、与旧包共存（两个图标）。**必须手动卸载旧包再装新版**。官网下载弹窗与 Issue #4 均已写明此提示。

## 4. 技术改动清单

### 4.1 Gradle（`android/app/build.gradle`）
- `flavorDimensions 'edition', 'device'`；新增 `phone`/`tv` 两个 device flavor。
- `applicationIdSuffix`：phone→`.phone`、tv→`.tv`；`BuildConfig.DEVICE_TYPE` 注入 `"phone"`/`"tv"`。
- `manifestPlaceholders.screenOrientation`：defaultConfig 默认 `portrait`，tv flavor 覆盖 `landscape`。
- `versionCode 9→10`、`versionName 1.0.7→1.0.8`。

### 4.2 Manifest（`src/main/AndroidManifest.xml`）
- MainActivity `android:screenOrientation="${screenOrientation}"`，按 flavor 固化方向。
- 保留 LEANBACK 启动器与相机权限声明（两包共用一份 Manifest）：
  - 手机桌面不认 LEANBACK category，故手机包不会出现在 TV 桌面；
  - 相机权限 `required=false`，TV 无相机也能装；TV 包前端 `hasCamera()` 返回 false，不显示扫一扫。
- `uses-feature` 全部 `required=false`，保证任一包都能装到任一类设备（装错可换包，不会被应用商店/系统拦截）。

### 4.3 MainActivity（`src/main/java/.../MainActivity.java`）
- **删除** `isTvDevice()` / `sysProp()` 运行时判断（误判源头）。
- `isTv = "tv".equals(BuildConfig.DEVICE_TYPE)`（构建期常量）。
- `originalOrientation`：tv=`LANDSCAPE`、phone=`PORTRAIT`。
- 全屏播放：`onShowCustomView` 切 `SENSOR_LANDSCAPE`、`onHideCustomView` 恢复 `originalOrientation`——手机"竖屏浏览、全屏横屏看片花"成立。
- 继续注入 `?mode=tv|mobile` 给 Web 页面，前端据此切布局/扫码/二维码（前端零改动）。

### 4.4 前端（`build/index.src.html` → 重新生成 `static/index.html`）
- 下载链接 → `/apk/pinwei-v1.0.8-phone.apk`、`/apk/pinwei-v1.0.8-tv.apk`。
- `APP_VERSION` → `1.0.8`；下载字典（五语）改为"两个独立包、按设备选装 + 先卸载旧版"。
- 关于我们版本号 → 1.0.8。
- 经 `build_es5.js` 重新生成部署版，保留 Chrome 58 降级与 aspect-ratio 兜底。

### 4.5 CI（`.github/workflows/build-android.yml`）
- 构建 4 变体：`assembleCnPhoneRelease assembleCnTvRelease assembleIntlPhoneRelease assembleIntlTvRelease`。
- 重命名并上传 4 个 artifact：`pinwei-v1.0.8-phone.apk` / `-tv.apk` / `-intl-phone.apk` / `-intl-tv.apk`。

### 4.6 官网（`static/version.json` + `static/landing.html`）
- version.json：version 1.0.8 / versionCode 10 / phoneApk、tvApk 指向 v1.0.8 包。
- landing.html：下载区文案区分手机/电视、补"先卸载旧版"提示。

## 5. 部署衔接（出包后必做）

1. push 本轮改动 → GitHub Actions 自动构建 4 个包（或手动 `workflow_dispatch`）。
2. 从 CI artifact 下载 **cnPhone / cnTv** 两个包，重命名为 `pinwei-v1.0.8-phone.apk`、`pinwei-v1.0.8-tv.apk`，放入 `yingju-demo/static/apk/`。
3. 删除旧包 `pinwei-v1.0.7*.apk`（避免残留误导）。
4. 再次提交 → `deploy-pages.yml` 部署 `yingju-demo/static/` 到官网。
5. 核对 `version.json` 的两个下载链接均可访问、返回正确大小。

## 6. 验收清单

- [ ] 手机装 `...phone`：进竖屏；播放片花/影评全屏转横屏、退出回竖屏；⚙️ 有"扫一扫"（相机授权后可用）。
- [ ] 电视装 `...tv`：进横屏；遥控器方向与 OK 可用；⚙️ 有"扫码登录"，显示二维码；手机扫码可登录。
- [ ] 国产盒子（无 LEANBACK feature）装 `...tv`：进横屏，不再误判成手机版。
- [ ] arm7 老电视装 `...tv`：能安装、能显示海报（WebView 过旧时用 ES5 降级版页面）。
- [ ] 老用户装新版前先卸载旧包；卸载后新包装上、无重复图标。
- [ ] 官网两下载链接可访问、APP 内"检查更新"能识别 1.0.8。

## 7. 一句话总结

> 不再让 App 猜设备，改由用户按设备选包：手机竖屏、电视横屏，方向构建期写死，误判根除。代价是包名变更、老用户需卸载旧包——此取舍由 PM 明确选择。
