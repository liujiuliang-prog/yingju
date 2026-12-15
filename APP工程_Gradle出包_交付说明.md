# 品味 · 安卓 APK 工程交付说明（2026-12-15）

## 一句话
把散装 WebView 外壳源码升级为**标准 Gradle 工程 + GitHub Actions 出包**，补齐交付说明里"下一轮 APK 工程"的 P2 缺口。Java 外壳逻辑（设备检测/DPAD 透传/返回分层/全屏视频/外链分流）本就完整，本轮未改其逻辑，只做工程化。

## 做了什么

### 1. 源文件迁入标准 Android 目录（git mv，保留历史）
| 原路径 | 新路径 |
|---|---|
| `android/AndroidManifest.xml` | `android/app/src/main/AndroidManifest.xml` |
| `android/src/.../MainActivity.java` | `android/app/src/main/java/com/truegrid/pinwei/MainActivity.java` |
| `android/res/values/*.xml` | `android/app/src/main/res/values/*.xml` |

### 2. 新增 Gradle 工程文件
- `settings.gradle` / `build.gradle`（AGP 8.5.2） / `app/build.gradle`
- `gradle.properties`（JVM 参数、useAndroidX=false）、`app/proguard-rules.pro`
- Gradle Wrapper（`gradlew` / `gradlew.bat` / `gradle-wrapper.jar` / `gradle-wrapper.properties`，锁定 **Gradle 8.7**）
- `android/.gitignore`（忽略 `.gradle/`、`build/`、`local.properties`、`*.jks` 等，已验证生效）

### 3. 新增 CI 出包 `build-android.yml`
- 触发：`android/**` 改动或手动 `workflow_dispatch`
- 流程：checkout → JDK17 → setup-android → 装 platform android-34/build-tools → （可选注入正式 keystore）→ `./gradlew assembleRelease` → 上传 APK artifact（保留 90 天）→ 构建摘要
- 签名：未配 `ANDROID_SIGNING_B64` 时自动用 debug 签名出**可安装的测试包**；配了则用正式 keystore。

## 验证结果
- ✅ Gradle Wrapper 拉起 Gradle 8.7 正常
- ✅ `./gradlew tasks` 配置阶段 **BUILD SUCCESSFUL**（AGP 8.5.2 正常加载、Android tasks 齐全 → build.gradle/settings.gradle/目录结构正确）
- ✅ `build-android.yml` YAML 解析通过
- ⏳ 真实 `assembleRelease` 未在本机完成：**沙箱无 Android SDK**（报 `SDK location not found`），故出包交给 GitHub Actions，与既定口径一致

## 待确认 / 下一步
1. **启动 URL**：`MainActivity.java` 的 `BASE_URL` 目前是测试域 `https://yingju-web.pages.dev/`。正式上架前请确认是否改为 `https://truegrid.cc.cd/`（本轮未擅改，避免影响回归演示）。
2. **正式签名**：如需正式包，在仓库 Secrets 配 `ANDROID_SIGNING_B64`（jks 的 base64）、`ANDROID_SIGNING_PASSWORD`、`ANDROID_SIGNING_ALIAS`、`ANDROID_SIGNING_KEY_PASSWORD`。不配也能出 debug 签名测试包。
3. **触发出包**：本次 push 改动 `android/**` 会自动触发 `build-android.yml`；也可在 Actions 手动触发。出包后到 Artifacts 下载 `pinwei-apk`。
4. **真机回归**：按设计书 §6 的 8+ 组矩阵测（手机竖/横+触摸、TV+DPAD、DPAD+鼠标共存、返回分层、旋转等）。
5. **P3 埋点 `input` 字段**（选做）：设计书提到给 `user_event.payload` 加 `input:touch|dpad|pointer`，属后续埋点增强，本轮未动。

## 版本口径
- applicationId `com.truegrid.pinwei`，versionCode 1 / versionName 1.0.0
- minSdk 21 / targetSdk 34 / compileSdk 34 / Java 17
- 手机与 TV 单 APK 共用，靠 `isTvDevice()` 注入 `?mode=tv|mobile`
