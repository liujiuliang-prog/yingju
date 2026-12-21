## 〇-6、v2.6.0 / v1.0.11：三端 APP 版本更新 + 服务端强制升级（PM 需求）

> 2026-12-21 PM 需求："手机/tvAPP 加上版本更新功能；账户管理里可设为自动更新；服务器增加 APP 版本验证，将来可能需要强制用户升级。"

| 项 | 内容 |
|---|---|
| APK | `apk-native/pinwei-tvnative-v2.6.0.apk`（code 11 / 2.6.0-native-update）、`pinwei-v1.0.11-phone.apk`（code 13）、`pinwei-v1.0.11-tvx5.apk`（code 13） |
| 校验 | 三包编译通过、v1+v2 签名、minSdk 21；TV dex 含 appVersion/checkUpdate/UpdateDialog/AppUpdateInfo；手机 dex 含 getAppVersion/downloadApk/setAutoUpdate |
| 线上 | 下载站同链接更新，三包 HTTP 200、MIME 正确；页面版本标签 v2.6.0/v1.0.11 |
| 状态 | 编码完成；**后端接口与网页改动需部署 Worker/Pages 才生效**（见下"部署依赖"） |

**服务端（yingju-demo/cloud/src/worker_entry.py）**
1. `GET /v1/app/version?platform=phone|tv|tvx5&v=<versionCode>`：返回 `latest_code/latest_version/need_update/force/min_code/apk_url/download_url/qr_url/notes/updated`。force 或 `current<min_code` 即强制。版本配置存 KV `app:versions`，代码内 `APP_VERSIONS_DEFAULT` 兜底。
2. `POST /v1/ops/app-version`（OPS_KEY 保护）：运营热更新版本号/强制开关/最低版本，**无需改代码重部署**。支持单平台补丁 `{"platform":"tv","force":true,"min_code":12}` 或整体 `{"apps":{...}}`。
3. 本地模拟测试通过：版本比对、阈值判定、分平台隔离、OPS 写入均正确；`py_compile` 语法 OK。

**TV 原生版（v2.6.0）**
- ApiClient.appVersion()：后端优先、失败降级内置兜底表（后端未部署也能用）；MainViewModel 启动时错峰 1.5s 自动检查（6h 节流、已忽略版本不重复弹）。
- 账号管理→偏好设置：新增「自动检查更新」开关（持久化）+「立即检查更新」。
- 全局 UpdateDialog：覆盖任意页面；强制更新 BackHandler 拦截不可跳过；显示版本号/更新说明/二维码（手机扫码下载最稳，规避 TV 无文件管理器）+「打开下载页」。
- 非强制可「稍后」，记录忽略版本。

**手机版 / WebView（v1.0.11）**
- PinweiBridge 新增 `getAppVersion()/getAutoUpdate()/setAutoUpdate()/downloadApk()`；下载走系统 DownloadManager（通知栏点击安装，各版本通用），白名单仅放行本站/分享域 `/apk/*.apk`。
- Web 版 `openAppUpdate()` 重写：后端 `/v1/app/version` 优先、version.json 降级；本机版本从 bridge 动态读取；强制升级拦截遮罩点击与返回键；「我的」页加「检查更新/自动更新」入口；App 启动错峰 2s 自动检查。
- `build/index.src.html` 改动已用 `build/build_es5.js` 生成 ES5 部署版 `yingju-demo/static/index.html`（箭头函数 0、业务 async 0）。

**部署依赖（关键 / 需散人处理）**
- 后端新接口 `GET /v1/app/version`、`POST /v1/ops/app-version` 需重新部署 Worker（deploy-worker.yml）才在线上生效。
- Web 版改动需重新部署 Pages（deploy-pages.yml）才生效——手机壳加载线上 `truegrid.cc.cd/`，**不部署则手机端看不到新版更新 UI**。
- version.json 本地已更新为 schema 2，同样需部署 Pages 才覆盖线上旧 1.0.9。
- 本机无 CF token、gh 未登录，无法代为触发部署；已同步 issue 请散人处理。
- 部署前 TV/手机端均走客户端内置兜底版本表，功能不空转，但强制升级需后端上线后才可远程触发。

**运营用法（强制升级示例）**
```
curl -X POST "https://api.truegrid.cc.cd/v1/ops/app-version?key=<OPS_KEY>" \
  -H 'Content-Type: application/json' \
  -d '{"platform":"tv","force":true,"min_code":12,"latest_code":13,"latest_version":"2.7.0","notes":"重大更新"}'
```

---

## 〇-5、v2.5.0 阶段 B：左边栏 + 账户登录（PM 真机反馈后新增）

> 2026-12-21 PM 反馈："侧边栏、登录注册都没有，只显示为你精选和近期佳作"。经核对：阶段 A 本就只做海报墙/焦点/唤起；设计书 A2 的顶部导航条属阶段 A 漏做，账户分级菜单（Part B）原列阶段 B 延后。PM 连拍：① 做左边栏；② 游客态左边栏常驻二维码供手机扫码；③ 已登录手机扫码授权为主路径，但电视端也支持键鼠+系统输入法注册/登录保独立性。同意直接编码。

| 项 | 内容 |
|---|---|
| APK | `apk-native/pinwei-tvnative-v2.5.0.apk`（versionCode 10 / versionName 2.5.0-native-account） |
| 依据 | 设计书 v2.9 新增 B10 章（TV 端落地） |
| 校验 | 编译通过、v1+v2 签名、minSdk 21、品牌图标/banner 保留、zxing 库打入、关键代码入 dex；后端配对链路 curl 实测通（pair/create→poll 空队列→手机 push 授权归一） |
| 状态 | 编码完成；**真机待验收**：扫码登录闭环、键鼠注册/登录、软键盘遮挡、左边栏焦点互通 |

**本版新增能力**
1. **左边栏骨架**：竖排导航（首页/榜单/搜索/我的）+ 底部账户区，替换原 TopBar；独立 focusGroup + focusRestorer。榜单/搜索/我的本期为轻量占位（非登录闭环阻塞项）。
2. **扫码登录（主路径）**：游客态账户区「扫码登录」→ 现场生成配对码（zxing core 3.5.3 出 QR）→ 手机扫 `truegrid.cc.cd/phone-input.html?code=` → 已登录手机 `pair/push` 授权 → 电视 `pair/poll` 轮询拿 token → 存本地。10 分钟有效、过期可刷新、成功/登出停轮询。
3. **键鼠注册/登录（独立性保底）**：账号密码登录 + 注册（确认密码/邮箱/密保问答，密保 key 白名单 pet/city/school/food/dream），表单约束照搬后端（账号 2-64 位、密码 6-12 位字母数字）；密码遮蔽；焦点指示。
4. **已登录态账户分级菜单**：我的资料/偏好设置/账号安全三组手风琴；修改密码（参数已核对 change_password）；登出二次确认；`POST /v1/auth/logout` + 清本地。
5. **登录态持久化**：TokenStore（SharedPreferences）存 token+user+guestId；启动 `GET /v1/auth/session?token=` 验票恢复，失效回落游客。两条登录路径统一落库不分叉。

**已知边界 / 后续项**
- 密保找回（security-question→verify→reset-login 三步依赖邮箱+dev_code）**本期不暴露入口**，避免半成品；改密已可用。
- marks/口味档案真实同步、五语补齐、榜单/搜索/我的完整页列后续版本。
- 左边栏与海报墙的左右焦点硬衔接暂用系统默认焦点导航（同一焦点树），真机验证后再按需加 FocusRequester 显式衔接。
- 签名仍为测试密钥（androiddebugkey），正式上架前换发布密钥。

---

# 品味 TV · 跨应用唤起（去哪看）编码交付 v2.4.0

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-21 |
| 依据 | 设计书 v2.9 A10 + PM 附件《品味 APP（国际版）· 跨应用唤起与导流设计书 v2.0》 |
| 拍板 | PM："三处都按附件方案定，进编码" |
| APK | `apk-native/pinwei-tvnative-v2.4.2.apk`（versionCode 7 / versionName 2.4.2-native-share）<br>（v2.4.0 初版 → v2.4.1 补全 TVBox 分支包名 → v2.4.2 动态发现补 SEARCH 双意图） |
| 状态 | 编码完成、编译通过、静态 QA 门禁通过；**真机唤起待 C 组验收** |

## 〇-4、v2.4.4 修复：首页「正在加载精选…」无限转圈（PM 真机反馈）

PM 电视端安装后反馈：首页卡在「正在加载精选…」无限转圈。

| 项 | 内容 |
|---|---|
| 现象 | 首页永久显示 LoadingState，海报墙不出。后端 `/v1/recommend/curated` 实测 HTTP 200 / 1.5s，接口正常。 |
| 根因 | `HomeState` 默认 `loading=true`，但 `loadHome()` 全项目**只在加载失败后的「重试」按钮里被调用**，首次进入从未触发 → 状态永远停在 loading。（`HomeScreen.kt` 初始无 `LaunchedEffect` 调用） |
| 修复 | ① `HomeScreen.kt`：加 `LaunchedEffect(Unit) { vm.loadHome() }`，首次进入/从详情返回时触发加载；② `MainViewModel.loadHome()`：加 `withTimeout(30s)` 看门狗（国产电视 DNS 解析可卡超过 OkHttp connectTimeout），超时落错误态+重试，杜绝任何形式的无限转圈。 |
| 出包 | `apk-native/pinwei-tvnative-v2.4.4.apk`（versionCode **9** / 2.4.4-native-brand），`assembleRelease` ✅、v1+v2 签名 OK、dex 中 `loadHome` 引用 ×12 确认编入、品牌图标/banner 保留。 |
| 部署 | 已同步 `download-site/apk/` 与 `yingju-demo/static/apk/`，下载页 TV 按钮换 v2.4.4 并加修复说明；分享链接重新发布，HTTP 200 校验通过。 |
| 覆盖 | 同包名 `com.truegrid.pinwei.tvnative`、versionCode 9 > 8，直接覆盖安装即可。 |

## 〇-3、v2.4.3 / v1.0.10 增补：封装「品味」品牌图标（PM 要求）

PM："封装 apk，今后请把品味 logo 封装进去，安装包就直观了。" 此前 TV 原生包用通用播放三角 drawable、手机/X5 WebView 壳用系统默认图标，安装后在桌面无法辨识。本次统一封装品牌图标：

| 项 | 内容 |
|---|---|
| 图标资源 | `android/gen_brand_icons.py`（可复跑）：源自 `品味主标识.svg` / `favicon.svg`，生成方形 launcher icon（mdpi→xxxhdpi 五档）、圆形 round 图标、adaptive 前景（API26+ 深色底 `@color/ic_launcher_background` + 透明品字前景）、TV banner（320×180，品字+「品味·懂你的影视指南」）。两模块 `tvnative` 与 `app` 各 19 个资源文件。 |
| Manifest | 两模块 application 节点 `android:icon=@mipmap/ic_launcher`、`android:roundIcon`、`android:banner=@drawable/banner`，替换原 `@drawable/app_icon` / `@android:drawable/sym_def_app_icon`。 |
| 出包 | TV 原生 `apk-native/pinwei-tvnative-v2.4.3.apk`（versionCode **8** / 2.4.3-native-brand）；手机 `pinwei-v1.0.10-phone.apk`（VC **12** / 1.0.10）；X5 `pinwei-v1.0.10-tvx5.apk`。三包 `assembleRelease` ✅、v1+v2 签名 verify OK、aapt 确认 `banner='res/OA.png'`（320×180 品牌横幅）+ adaptive icon。 |
| 下载站 | 图标版三包已同步到 `download-site/apk/` 与 `yingju-demo/static/apk/`，下载页版本标签更新；分享链接 `https://a639bb56bb096deb2.app.workbuddy.host/?sharecode=JWF5LA4TWZ` 已重新发布、三包 HTTP 200 校验通过。 |
| 注意 | 版本升级但包名不变，可直接覆盖安装同包名旧版；`com.truegrid.pinwei.tvnative` 与 WebView 各包仍共存。手机/X5 由 1.0.9→1.0.10 仅为图标变更，前端逻辑未动。 |

## 〇-2、v2.4.2 增补：动态发现补 ACTION_SEARCH 双意图（PM 建议版）

PM 再提供《分享到播放器应用设计书建议版》。逐条核对：绝大部分（白名单全量覆盖 / 三策略 / 单机闭环 / `QUERY_ALL_PACKAGES` 零申请 / TV 自绘面板禁 `createChooser` / 复制片名兜底 / IMDb 直达 / 云端规则表 / 大白话文案）**已在 v2.4.1 落地**。唯一真增量与处置：

| 增量 | 技术依据 | 处置 |
|---|---|---|
| 第二层动态发现补 `ACTION_SEARCH` | 原实现只查 `MEDIA_PLAY_FROM_SEARCH`，会漏掉"只声明 `ACTION_SEARCH` 不声明 MEDIA_PLAY"的国产播放器/TVBox 派生壳；`ACTION_SEARCH` 是 Android TV 标准应用内搜索意图（searchable.xml + QUERY） | ① Manifest `<queries>` 并列声明两个 intent；② 探测器双查、按包名去重（MEDIA_PLAY 优先）；③ 命中意图记入 `InstalledAppAction.discoveredVia`；④ 仅命中 SEARCH 的壳改用 `Intent(ACTION_SEARCH)` + QUERY 调起，失败仍降级剪贴板 |
| 机制澄清：无运行时应用列表授权 | `QUERY_ALL_PACKAGES` 非运行时权限，不能 `requestPermissions` 弹窗；写入 Manifest 即触发 Google Play 拒审 | 已符合——源码/APK 零 `QUERY_ALL_PACKAGES`、无自建假授权弹窗 |

- 变更文件：`AndroidManifest.xml`、`platform/AppRouting.kt`、`platform/AppLaunchRouter.kt`、`build.gradle`、设计书 v2.9（版本表 + A10.4）。
- 校验：assembleRelease ✅；v1+v2 签名 verify OK；双意图进清单；versionCode 7；零 `QUERY_ALL_PACKAGES`；源码零 `createChooser(` 调用。
- 待真机验：仅声明 `ACTION_SEARCH` 的壳能否被动态发现并带片名调起（决定这层实际命中率）。

## 〇、v2.4.1 增补：TVBox 系主要分支补全（PM 追问）

PM 追问"是否包含 TVBox 主要分支（FongMi / 影视仓 / OK影视等）"。核对结论与处置：

| 分支 | 真实包名 | 覆盖状态 |
|---|---|---|
| FongMi影视 / OK影视 | `com.fongmi.android.tv`（同一包，OK 是 FongMi 系改版） | ✅ 已含，本版拆成独立条目「OK影视」准确命名 |
| TVBox 原版 | `com.github.tvbox.osc` | ✅ |
| TVBox takagen99 系 | `com.github.tvbox.osc.tk` | ✅ |
| TVBox 其它分支 | `com.github.tvbox.osc.bh` / `.jun` | ✅ 本版补全 `.jun` |
| 影视仓 | `com.huawei.himovceie`（**伪装成华为应用名**）+ `com.ysc.video` | ✅ 本版补全（此前遗漏） |

**三层覆盖机制（说清长尾边界）**：
1. **包名白名单**（最可靠）：上表主要分支全部内置 + Manifest `<queries>` 声明——这是当前覆盖 TVBox 系的主力。
2. **动态发现**（兜底，有边界）：`MEDIA_PLAY_FROM_SEARCH` intent 查询未知壳包名。但核对 TVBoxOSC 源码，其搜索用自己的 `SearchActivity`，**无证据表明声明了该 intent** → 对 TVBox 系命中率**待真机验证**，不承诺。
3. **服务端规则表热更新**（追长尾）：`/v1/app_routing_rules` 下发新包名候选，不改包即可覆盖新冒出的派生版。

> ⚠️ 影视仓用伪装包名 `com.huawei.himovceie`（实测源清单核对），写入白名单较敏感，真机核对后再定稿；TVBox 派生版成百上千且随时变化，**任何静态清单都追不全**，长尾靠动态发现（待验）+ 服务端热更新。

## 一、三处拍板如何落地

| 拍板项 | 落地方式 |
|---|---|
| cn/intl 隔离 | tvnative 是**独立包名国际版包** `com.truegrid.pinwei.tvnative`，与 WebView 壳 cn flavor（app 模块）无关，故内置全量白名单（含 Kodi/Stremio/TVBox）无 cn 冲突问题。 |
| 联盟导流 `tag=` | 做成 `{affiliate}` 占位参数，默认空串（不追踪）；仅服务端规则表下发才启用，符合"导流费与去向脱钩、不带个人标识"。 |
| Stremio IMDb URI | 按附件格式 `stremio:///detail/movie/{imdb_id}` / `.../series/{imdb_id}` 写入，并保留 `stremio:///search?search={query}` 兜底；**候选逐个 try，真机哪条通用哪条**。当前数据无 imdb_id 字段时自动走 query 搜索。 |

## 二、核心实现（新增/修改文件）

**新增**
- `platform/AppRouting.kt`：`LaunchStrategy`（DEEP_LINK_URI / MEDIA_PLAY_SEARCH / CLIPBOARD_AND_LAUNCH）、`TargetCategory`（LEGAL/PLAYER）、`AppTargetConfig`、`InstalledAppAction`、`LaunchResult`、`AppRoutingRules`、`DefaultAppRules`（内置全量规则表，约 26 个目标）。
- `platform/AppLaunchRouter.kt`：`getInstalledTargets`（仅本机已装 + 动态发现 TVBox 派生壳 + 分区/priority 排序）、`launchTarget`（三策略 + 显式 `setPackage` + 异常无感降级到剪贴板）。

**修改**
- `data/ApiClient.kt`：新增 `appRoutingRules()`（可选服务端覆盖，失败回落内置默认，不阻塞）。
- `data/MainViewModel.kt`：`routingRules: StateFlow<AppRoutingRules>`，启动并行加载。
- `ui/DetailScreen.kt`：详情页新增双分区「去哪看」面板（本机已装正版 / 本机已装播放器），仅渲染已装、空态整块隐藏、焦点放大+金边+抬升、平台首字占位（不复制品牌 Logo）。
- `MainActivity.kt`：传 `routingRules` 给 DetailScreen。
- `AndroidManifest.xml`：新增 `<queries>` 白名单（约 30 个包名 + MEDIA_PLAY_FROM_SEARCH intent）。
- `build.gradle`：versionCode 4→5，versionName 2.3.0→2.4.0-native-share。

## 三、编译与 QA 门禁（静态自查）

| 项 | 结果 |
|---|---|
| `./gradlew :tvnative:assembleRelease` | ✅ BUILD SUCCESSFUL |
| 签名 | ✅ v1 + v2（v3 未启用，与既有包一致） |
| 版本 | ✅ versionCode 5 / versionName 2.4.0-native-share；minSdk 21 / targetSdk 34 |
| A10-4 禁 createChooser | ✅ 源码零调用（仅注释提及），主路径显式 setPackage（3 处） |
| A10-5 零 QUERY_ALL_PACKAGES | ✅ APK 反编译权限检查为 0；源码仅注释提及 |
| 三策略齐全 | ✅ DEEP_LINK_URI / MEDIA_PLAY_SEARCH / CLIPBOARD_AND_LAUNCH 均在路由中实现 |
| 仅展示已装 | ✅ DetailScreen 调 `getInstalledTargets` 过滤，未装整块隐藏 |
| 空态克制 | ✅ 两区皆空仅一行"本机暂未检测到可用的视频应用" |
| 焦点锚定 | ✅ 平台卡 focus 态放大 1.08 + 金边；返回键沿用外层逐层回退 |

## 四、待真机验证（C 组，未验前不承诺"按词直达"）

1. **干净测试机只装 Netflix + Stremio** → 详情页只显示这两个，无未装项、无下载引导。
2. Stremio 按 IMDb ID 直达选源页（或 query 搜索页）——两种 URI 格式真机验哪一种生效。
3. TVBox 带片名进内置搜索页；Kodi 无插件时复制片名 + 大白话提示 + 打开主界面。
4. 从外部应用切回，详情页焦点锚定不重置回首页顶部。
5. 飞鼠 hover 下平台卡高亮归属正确（Dpad/Pointer 双模）。
6. 服务端 `/v1/app_routing_rules`（可选覆盖）部署后，规则表能拉取并覆盖内置默认。

## 五、说明

- 后端 `/v1/app_routing_rules` 当前返回 404（未部署），客户端回落内置默认表，**不阻塞**；散人部署后即生效。
- 数据模型暂无 `imdb_id` 字段，Stremio 当前走 query 搜索兜底；后端详情补 imdb_id 后自动升级为直达。
- 平台图标用首字占位，**未复制任何品牌 Logo/素材**（附件合规要求）。
