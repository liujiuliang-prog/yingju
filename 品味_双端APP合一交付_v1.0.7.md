# 品味 · 双端 APP 合一交付 v1.0.7（2026-12-20）

> PM 定案："就这样定了，把两个 APP 做完就算搞定；也可以合并成一个 APP，根据安装平台确定哪个版本，免得下载两个 APP 麻烦。"
> 结论：**手机端与电视端本来就是同一个 APK**——启动靠 `FEATURE_LEANBACK` 自动判定，装到手机进竖屏、装到电视进横屏+遥控器。本轮把这条链路的最后一环补齐：**官网下载入口接上真包并部署上线**，从此官网点一下就能装到"一个包、两端通用"的 APP。

---

## 0. 一句话

两个 APP 合为一个：同一个安装包，手机装进竖屏版、电视装进横屏遥控器版，官网 `truegrid.cc.cd` 的「App 下载」现在能直接下到这个包（v1.0.7），不用再下载两个 APP。

---

## 1. 为什么能合一（架构口径，冻结）

| 维度 | 说明 |
|---|---|
| 安装包 | 手机 / 电视共用同一个 APK（`com.truegrid.pinwei`），不存在"电视包""手机包"之分 |
| 设备识别 | 启动 `isTvDevice()` 读 `FEATURE_LEANBACK` / `type.television`，自动决定方向与 `?mode=tv\|mobile` |
| 控制方式 | 手机触摸 / 电视遥控器，网页按最后活跃输入事件源自动切换；DPAD/OK/菜单透传，Home/音量交系统 |
| 扫码入口 | 有相机且非 TV 才显示"扫一扫"；TV 无相机自动隐藏，改由手机扫 TV 二维码完成"一码通" |
| 更新方式 | 页面功能（首页/详情/账号/密保找回等）走 Pages 部署即时生效；只有原生外壳改动才需换新包 |

> 之所以能"一个包两端用"，是因为应用本体就是套在 WebView 里的网页，原生层只负责"设备判定 + 按键/返回/全屏/外链/扫码"这些外壳能力，这些能力对手机和电视是同一套代码。

---

## 2. 本轮做了什么（v1.0.7）

| # | 改动 | 位置 | 性质 |
|---|---|---|---|
| 1 | 版本号 `versionCode 7→8` / `versionName 1.0.6→1.0.7` | `android/app/build.gradle` | 原生，需重出包 |
| 2 | 官网下载弹窗 Android 版从"即将开放"改为**真实下载按钮**，指向 `/apk/pinwei-v1.0.7.apk`；文案强调"一个包、手机电视通用、自动识别设备" | `yingju-demo/static/index.html` | Web，Pages 即时生效 |
| 3 | 新增五语下载文案字典 `DL_TEXT`（zh/hant/en/ja/ko），不污染主 I18N | 同上 | Web |
| 4 | "我的"页版本号显示 `1.0.3 → 1.0.7` | 同上 | Web |
| 5 | APP 内点下载 APK 时，交给系统浏览器下载安装（避免 WebView 点了没反应） | `MainActivity.java` 的 `DownloadListener` | 原生，需重出包 |
| 6 | 真包放入官网静态目录 `static/apk/pinwei-v1.0.7.apk` 并部署上线 | `yingju-demo/static/apk/` | 部署 |

**校验**：内联 JS 语法 `node --check` 通过；五语文案字段完整、APK 路径正确。

---

## 3. 构建与部署

| 项 | 值 |
|---|---|
| 触发 commit | `794087a`（main） |
| 出包流水线 | `.github/workflows/build-android.yml`（android/** 改动自动触发） |
| 部署流水线 | `.github/workflows/deploy-pages.yml`（static/** 改动自动触发） |
| 交付包 | `releases/pinwei-v1.0.7-cn.apk`（cn 国内版：无 AdMob SDK、包小、适合手机+电视+国内网络） |
| 官网下载源 | 手机版 `https://truegrid.cc.cd/apk/pinwei-v1.0.7-phone.apk`；电视版 `https://truegrid.cc.cd/apk/pinwei-v1.0.7-tv.apk`（通用链接 `pinwei-v1.0.7.apk` 保留兼容） |
| 签名 | CI 临时测试密钥（可安装，非上架正式签名；正式签名见 §5） |

> 两个下载链接指向**同一个 APK**（MD5 完全一致），只是文件名不同，目的是提醒用户"这不止能装在手机上，电视也能装"。装到手机自动进竖屏版、装到电视自动进横屏遥控器版。

> 仓库为私有，GitHub artifact / release 链接对外不可用，所以真包必须放进 Cloudflare Pages 的公开静态目录 `static/apk/`，随官网一起部署——这是官网能直接下载的必要条件。

---

## 4. 验收清单（装包后逐项打勾）

### A. 官网下载闭环
| # | 用例 | 预期 |
|---|---|---|
| A1 | 浏览器打开 `truegrid.cc.cd` → 顶栏「App 下载」/「我的 → 下载应用」 | 弹窗显示两行：**手机版 / 电视版**，各带"立即下载"，不再是"即将开放" |
| A2 | 点手机版「立即下载」 | 下载 `pinwei-v1.0.7-phone.apk`，可正常安装 |
| A3 | 点电视版「立即下载」 | 下载 `pinwei-v1.0.7-tv.apk`，与手机版 MD5 一致（同一包） |
| A4 | 五语切换（简/繁/英/日/韩） | 手机版/电视版名称、说明、下载按钮随语言正确变化 |

### B. 手机端（同一个包装手机）
| # | 用例 | 预期 |
|---|---|---|
| B1 | 安装打开 | 竖屏首页，触摸可用，出真实推荐数据 |
| B2 | 账号/密保找回 | 注册可设密保问题，忘记密码走密保三步找回 |
| B3 | 扫一扫 | 用户面板有"扫一扫"，可扫 TV 配对码 |
| B4 | APP 内点下载 | 若在 APP 内点官网下载链接，交给系统浏览器下载，不落空 |

### C. 电视端（同一个包装电视，复用既有 A–E 清单）
| # | 用例 | 预期 |
|---|---|---|
| C1 | 安装打开 | 自动进 TV 横版，遥控器接管，无扫码入口 |
| C2 | 一码通 | TV 出码 → 手机扫码 → 登录同步 + 远程输入二合一 |
| C3 | 返回/全屏/外链 | 按既有《电视端APP_交付与测试要点_v1》A–E 组验收 |

---

## 5. 待确认 / 下一步

1. **正式签名**：当前是 CI 临时测试密钥（真机回归足够）。上架前在仓库 Secrets 配 `ANDROID_SIGNING_B64`（jks base64）、`ANDROID_SIGNING_PASSWORD`、`ANDROID_SIGNING_ALIAS`、`ANDROID_SIGNING_KEY_PASSWORD`，CI 自动改用正式密钥。
2. **上架渠道**：官网直链下载已可用；上架 Google Play / 国内应用商店属后续分发动作，需正式签名 + 商店素材。
3. **真机矩阵**：按 §4 清单在手机与电视各跑一遍，异常按「Web 问题→#3、原生问题→#4/本窗口」反馈，附机型 + Android 版本 + 复现步骤。

---

## 5.1 关于"国内是不是必须版本 APK 才能安装"（PM 2026-12-20 问）

**先纠正一个常见误解**：不存在"必须是某个版本/正式版 APK 才能安装"的政策门槛。国内安卓机装第三方 APK，系统层面看的是下面这几条**技术规则**，与"版本名称好不好听""是不是正式版"无关：

| 规则 | 说明 | 我们的状态 |
|---|---|---|
| 签名一致 | 覆盖安装时，新包签名证书必须与已装旧包**完全一致（字节级）**，否则报"应用未安装 / 签名冲突" | ⚠️ **有问题**：CI 无正式密钥时每次临时生成 keystore，v1.0.6 与 v1.0.7 签名指纹不同（已实测），老用户直接覆盖会失败 |
| versionCode 递增 | 系统只认 integer 的 `versionCode`，新包必须 **> 已装版本** 才算升级；`versionName`（如 1.0.7）只是给人看的，不参与判定 | ✅ 已递增 7→8 |
| minSdk 兼容 | APK 的 `minSdk` 不得高于设备安卓版本 | ✅ minSdk 21（安卓 5.0+），覆盖绝大多数手机/电视盒子 |
| 未知来源放行 | 国产 ROM（MIUI/EMUI/ColorOS 等）默认拦截"安装未知应用"，需在弹窗里点允许；"纯净模式"可能静默拦截未上架包 | ℹ️ 用户侧一次性开关，官网直链安装时按提示放行即可 |
| 应用商店上架版本要求 | 上架应用商店（华为/小米等）才要求 versionCode 不低于在架版本、签名一致 | ℹ️ 官网直链下载不走商店，暂不受此约束；将来上架时按 §5 配正式签名 |

**结论与建议**：
- 用户**全新安装**（手机/电视首次装）完全没问题——签名、版本都不冲突，装的就是官网这份包。
- **老用户覆盖安装**要注意：如果之前装过 v1.0.6 或更早的测试包，因签名不同，直接覆盖会失败，需**先卸载旧包再装新版**（本地数据如标记会丢失，密保账号在云端不受影响）。
- **根治办法**：配一次正式签名 Secrets（见 §5.2），此后所有版本签名固定，覆盖安装顺畅——这也是上架的前提。**PM 已定：覆盖升级功能必须有，正式签名要做。**

---

## 5.2 正式签名 Secrets 配置指引（给散人，照做即可）

目标：让 CI 用**固定正式 keystore** 签名，从此覆盖升级顺畅（老用户直接装新版不再失败），也是上架前提。CI 逻辑见 `.github/workflows/build-android.yml`：检测到 `ANDROID_SIGNING_B64` 就用正式密钥，否则临时生成测试密钥。

**第一步：生成正式 keystore（一次性，本地执行，务必永久保存这个文件）**

```bash
keytool -genkeypair -v -keystore pinwei-release.jks \
  -alias pinwei -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass '你的密码' -keypass '你的密码' \
  -dname "CN=TrueGrid Pinwei, OU=Pinwei, O=TrueGrid, L=, ST=, C=CN"
base64 -w 0 pinwei-release.jks > pinwei-signing.b64
```

> ⚠️ `pinwei-release.jks` 是升级凭据，**丢了就永远无法给老用户覆盖升级**（只能换包名当成新 App）。请离线备份（密码本 + 网盘各一份）。

**第二步：在仓库 Settings → Secrets and variables → Actions 新建 4 个 Repository secrets**

| Secret 名 | 值 | 说明 |
|---|---|---|
| `ANDROID_SIGNING_B64` | `pinwei-signing.b64` 全文 | jks 的 base64 字符串（单行） |
| `ANDROID_SIGNING_PASSWORD` | 你的 keystore 密码 | storepass |
| `ANDROID_SIGNING_ALIAS` | `pinwei` | 第一步的 alias |
| `ANDROID_SIGNING_KEY_PASSWORD` | 你的 key 密码 | 若与 storepass 相同可留空，CI 自动回退到 `ANDROID_SIGNING_PASSWORD` |

**第三步：验证**

手动触发一次 `build-android.yml`（workflow_dispatch），看构建摘要显示「签名：正式 keystore」即成功。之后所有新包签名固定，覆盖升级可用。

**注意**：配正式签名后，新包签名与**此前所有临时测试包**都不同——所以 v1.0.7 及更早的测试包用户，首次升级到正式签名版仍需先卸载旧包一次；从正式签名版往后就都能直接覆盖了。因此**越早配，受影响的存量用户越少**。

---

## 5.3 电视端兼容性注意点：CPU 架构 / 系统版本 / WebView（PM 2026-12-20 提）

### 5.3.1 老电视 arm7（32 位）能不能用？——能用，但看系统版本

PM 问："旧电视机有 arm7 的版本，也能用是吧"。核实结论：

- **CPU 架构 arm7 不是障碍**：cn 包是**纯 Java 字节码，0 个 native `.so`**（已拆包核实），zxing 也用纯 Java core 3.5.3——不挑 CPU 架构，`armeabi-v7a`（32 位 arm7）、`arm64-v8a`（64 位）、x86 电视盒子都能跑。
- **真正的门槛是安卓系统版本**：cn 版 `minSdk 21` = **Android 5.0**。旧电视只要系统是 **Android 5.0 及以上**，哪怕是 arm7 也能装能用；若系统是 **Android 4.4 或更低**则装不上（报"应用未安装 / 解析包错误"）——这与 arm7 无关，是系统版本太低。
- **要用 cn 版**（电视下载链接 `pinwei-v1.0.7-tv.apk` 就是 cn 包）：别用 intl 版——intl 版 `minSdk 24`（Android 7.0）且带 AdMob SDK，老电视更装不了。
- 装得上之后若显示异常，再按下面 5.3.2 查 WebView 版本。

### 5.3.2 WebView 版本

PM 提醒：电视端可能要**锁定/内置新版 WebView 内核**才能正常显示。现状与建议：

- 当前 APP 用的是**系统 WebView**（`MainActivity.configureWebView()` 只设 JS/DOM/UA/缓存，未指定内核版本）。电视盒子的系统 WebView 碎片化严重：有的厂商 WebView 很旧（缺新 CSS/JS 特性，页面错版），有的较新但与 TV 渲染差异大。
- **真机验收时重点记录**：TV 型号 + Android 版本 + **系统 WebView 版本**（设置→应用→Android System WebView，或 `adb shell dumpsys package com.google.android.webview | grep versionName`）。若页面错版/空白/字体异常，优先怀疑 WebView 版本。
- **若确认是 WebView 版本问题**，三条路（按成本排序）：① 引导用户在电视应用商店更新 WebView；② APP 内置 X5 内核并强制走它（改动较大，需引 SDK，可能触发多 flavor 依赖冲突，另议）；③ 网页侧对 TV 做 CSS 降级兼容。
- 这一项**依赖真机结果**，暂不改代码；作为电视端验收的必查项写在此，异常反馈到 Issue #4 时请附 WebView 版本号。

---

## 6. 一句话总结 + 你的待办

**一句话总结**：两个 APP 已合为一个 v1.0.7 安装包，官网给出手机版 / 电视版两个下载链接（同一包、两个文件名，提醒用户 TV 也能装）；覆盖升级功能必须有，因此要配正式签名固定 keystore（§5.2）；电视端真机测须留意系统 WebView 版本（§5.3）。

**你的待办**：
1. 打开 `truegrid.cc.cd` 点「App 下载」，确认有"手机版 / 电视版"两个入口且都能下载安装；
2. 把 `pinwei-v1.0.7-phone.apk` 装手机、`pinwei-v1.0.7-tv.apk` 装电视，按 §4 的 B / C 组各跑一遍；**老电视先确认系统 ≥ Android 5.0（arm7 CPU 本身不挑，见 §5.3.1），再记录系统 WebView 版本，错版/空白优先怀疑它（§5.3.2）**；
3. **让散人按 §5.2 配 4 个正式签名 Secrets**——这是覆盖升级的硬前提，越早配受影响的存量用户越少。配后手动触发一次 CI 验证摘要显示「正式 keystore」。
