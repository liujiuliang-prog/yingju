# 品味 TV · 跨应用唤起（去哪看）编码交付 v2.4.0

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-21 |
| 依据 | 设计书 v2.9 A10 + PM 附件《品味 APP（国际版）· 跨应用唤起与导流设计书 v2.0》 |
| 拍板 | PM："三处都按附件方案定，进编码" |
| APK | `apk-native/pinwei-tvnative-v2.4.2.apk`（versionCode 7 / versionName 2.4.2-native-share）<br>（v2.4.0 初版 → v2.4.1 补全 TVBox 分支包名 → v2.4.2 动态发现补 SEARCH 双意图） |
| 状态 | 编码完成、编译通过、静态 QA 门禁通过；**真机唤起待 C 组验收** |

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
