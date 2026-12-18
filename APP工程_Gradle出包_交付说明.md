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

## 验证结果（全链路已打通 ✅）
- ✅ Gradle Wrapper 拉起 Gradle 8.7 正常
- ✅ `./gradlew tasks` 配置阶段 **BUILD SUCCESSFUL**（AGP 8.5.2 正常加载）
- ✅ `build-android.yml` YAML 解析通过
- ✅ **GitHub Actions 真实构建成功**（run `49499168477`，commit `b4bf706`，全部 9 步 success），产出已签名 APK

### 构建过程修掉的 4 个真实问题（都在 CI 实机编译中暴露并解决）
1. `setup-android@v3` 更新废弃 `tools` 包失败 → 改用 runner 预装 SDK + 直接调 sdkmanager。
2. Java 编译 `KEYCODE_CONTEXT_MENU` 常量不存在 → 删除（菜单键由 KEYCODE_MENU 覆盖）。
3. runner 无 debug.keystore 致 `validateSigningRelease` 失败 → 改为 CI 用 keytool 生成临时 keystore。
4. Groovy 变量 `keyAlias` 与签名属性同名被解析成方法调用 → 变量加 `cfg` 前缀。

### APK 产物核验
- 位置：`releases/品味_v1.0.0_测试包.apk`（14KB，纯 WebView 壳无资源，体积正常）
- 结构：`classes.dex`（magic `dex\n035`，10KB）+ `AndroidManifest.xml` + `resources.arsc` + v1 签名（CERT.RSA/SF/MANIFEST.MF）
- 构建器：Android Gradle 8.5.2；签名：临时测试密钥（可安装）
- CI Artifact：`pinwei-apk`（id `16859925709`，保留至 2027-03-15）

## 待确认 / 下一步
1. **启动 URL**：`MainActivity.java` 的 `BASE_URL` 目前是测试域 `https://yingju-web.pages.dev/`。正式上架前请确认是否改为 `https://truegrid.cc.cd/`（本轮未擅改，避免影响回归演示）。
2. **正式签名**：如需正式包，在仓库 Secrets 配 `ANDROID_SIGNING_B64`（jks 的 base64）、`ANDROID_SIGNING_PASSWORD`、`ANDROID_SIGNING_ALIAS`、`ANDROID_SIGNING_KEY_PASSWORD`。不配则 CI 自动生成临时测试密钥（当前即此）。
3. **真机回归**：按设计书 §6 的 8+ 组矩阵测（手机竖/横+触摸、TV+DPAD、DPAD+鼠标共存、返回分层、旋转等）。先把 `releases/品味_v1.0.0_测试包.apk` 装到真机走查。
4. **P3 埋点 `input` 字段**（选做）：设计书提到给 `user_event.payload` 加 `input:touch|dpad|pointer`，属后续埋点增强，本轮未动。

## 版本口径
- applicationId `com.truegrid.pinwei`，versionCode 3 / versionName 1.0.2
- minSdk 21 / targetSdk 34 / compileSdk 34 / Java 17
- 手机与 TV 单 APK 共用，靠 `isTvDevice()` 注入 `?mode=tv|mobile`
- BASE_URL 冻结指向生产域 `https://truegrid.cc.cd/`；Web 侧修复走 Pages 部署即时生效，无需重打包

---

## v1.0.1 更新记录（2026-12-17）
> commit `3694396` · CI run `50042926617` 全绿 · 产物 `releases/品味_v1.0.1_生产域.apk`

**改动**（仅原生外壳 `android/**`，Web 未动）：
- 修复全屏视频退出时未回调 `CustomViewCallback.onCustomViewHidden()`、且未保存 callback 的问题——对应真机回归清单 **C3（全屏视频返回）** 契约点。此前 WebView 内核可能仍认为处于全屏态，导致后续视频无法再次进入全屏。本次保存 callback 并在退出时回调（含异常兜底）。
- versionCode 1→2 / versionName 1.0.0→1.0.1，避免真机上新旧包混淆。

**核验**：新包 dex 含 `onCustomViewHidden` / `CustomViewCallback` 符号（确认已编译进包）；14388B，v1 签名完整；CI 构建源即含版本升级的 commit `3694396`。

**包治理**（新包并存，旧包留作回退）：
- `releases/品味_v1.0.1_生产域.apk` ← 本次新包（建议真机装这个走 C3 回归）
- `releases/品味_v1.0.0_生产域.apk` ← 旧包（回退用）


## v1.0.2 更新记录（2026-12-17）
> commit `66c451c` · CI run `50043748540` 全绿 · 产物 `releases/品味_v1.0.2_生产域.apk`（14447B）

**改动**（仅原生外壳，Web 未动）：
- 外链分流域名判定由 `endsWith("truegrid.cc.cd")` 改为「精确匹配或子域」——原写法会把 `eviltruegrid.cc.cd` 之类仿冒域名误判为站内、在 WebView 内打开。新增 `isHostOrSub()` 助手，仅完全相等或 `.domain` 后缀才视为站内。
- versionCode 2→3 / versionName 1.0.1→1.0.2。

**核验**：新包 dex 含 `onCustomViewHidden` / `isHostOrSub` / `PinweiAndroid` 符号，两处修复均已编译进包。

**包治理**（并存，最新优先）：
- `releases/品味_v1.0.2_生产域.apk` ← 本次（全屏回调 + 外链域名两修，建议装）
- `releases/品味_v1.0.1_生产域.apk` ← 上一版
- `releases/品味_v1.0.0_生产域.apk` ← 初版回退

---

## v1.0.3 更新记录（2026-12-18）
> commit `56fec29`（rebase 后）· CI 三条全绿：build-android `50256163401` / deploy-pages `50256163299` / deploy-worker `50256163385` · 产物 `releases/品味_v1.0.3_生产域_CustomTabs.apk`（14729B）

**本轮起因**：真机反馈「跳 YouTube/外链后，返回键能不能回本应用」+「片花影评都是 YouTube，设计书应是中国 IP 走 B站」。PM 在窗口拍板两条口径（见下「口径固化」）。

### 原生改动（MainActivity.java，需重出包）
- **外链改 Custom Tabs**：`handleExternalUrl` 不再用裸 `ACTION_VIEW`，改调 `openInCustomTab()`——用 framework 手写 Custom Tabs 协议（同时带 `androidx.browser.customtabs.extra.SESSION` 与 `android.support.customtabs.extra.SESSION` 新旧两套 key，toolbar 色 `#1A1D24`），**保持零第三方依赖、`useAndroidX=false` 不变**。
  - 效果：支持 Custom Tabs 的浏览器把外链作为本应用 task 的一部分呈现，**系统返回键/工具栏关闭键直接回品味**，不再停在浏览器首页或 YouTube 频道页——这是相对 `ACTION_VIEW` 的确定性改进。
  - 兼容：不支持该协议的浏览器忽略 extra、退回普通 VIEW；无任何 handler 时再套一层 try/catch 兜底（仅记日志，不崩）。
  - 局限：Custom Tabs 是「同一 task 内嵌标签」而非真·应用内 WebView；返回键回到本应用的确定性由浏览器是否实现该协议决定（主流浏览器均支持）。极端老浏览器退化为旧行为。
- versionCode 3→4 / versionName 1.0.2→1.0.3。

### Web + 后端改动（Pages/Worker 即时生效，不需重装 APK）
- 视频源平台口径（v1.63 更正）：初衷全走 YouTube、大陆网络访问不了，故按**用户网络地区**判定——大陆用户优先 B站、海外走 YouTube（含国产剧）；前端 `isMainlandUser()`=`getUserRegion()=='CN'` / `videoSearchLinks()` + embed 加 `cn`，后端 `video_embed(is_cn)`（大陆=B站优先+YouTube兜底）。早期 v1.62 误按作品产地，已更正。详见设计书 §4.5。

**核验**：新包 dex 含 `openInCustomTab` / 新旧两套 `customtabs.extra.SESSION` 符号（确认编译进包）；versionCode 4 / versionName 1.0.3；三条 CI 均 success 且 head_sha=`56fec29`。

**口径固化（PM 2026-12-18 拍板，写入设计书）**：
1. **外链返回键** → Custom Tabs 方案，返回键确定性回本应用（片花/影评播放本就是应用内浮层，不受影响）。
2. **视频源平台**（v1.63 更正）→ 按**用户网络地区**判定：**大陆用户（/v1/geo=CN）优先 B站，海外用户一律 YouTube（含国产剧）**；与作品产地、界面语言均无关。大陆采「B站命中优先 + YouTube 兜底」（B站快照仅 2394 部）。

**包治理**（并存，最新优先）：
- `releases/品味_v1.0.3_生产域_CustomTabs.apk` ← 本次（建议装，验外链返回键）
- `releases/品味_v1.0.2_生产域.apk` ← 上一版（外链域名两修）
- `releases/品味_v1.0.1_生产域.apk` / `v1.0.0_生产域.apk` ← 更早回退
