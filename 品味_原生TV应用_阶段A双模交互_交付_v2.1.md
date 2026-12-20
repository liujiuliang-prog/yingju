# 品味 · 原生 TV 应用 阶段 A（双模交互）交付 v2.1

| 项 | 内容 |
|---|---|
| 版本 | **2.1.0-native-dualmode**（versionCode 2） |
| APK | `apk-native/pinwei-tvnative-v2.1.0.apk`（10MB，minSdk 21，横屏，已签名） |
| 包名 | `com.truegrid.pinwei.tvnative`（独立包名，与旧 WebView 壳三包共存，不覆盖） |
| 依据 | 设计书 v2.2 定版 + 散人《海报墙与双模交互方案》 |
| 编译 | `:tvnative:assembleRelease` BUILD SUCCESSFUL，签名 v1/v2 通过 |
| 日期 | 2026-12-21 |

---

## 一、本轮做了什么（阶段 A：纯客户端可控部分）

按设计书 v2.2 定版，把散人方案的四大原则全部落地：

| 方案要求 | 实现 | 文件 |
|---|---|---|
| 单一激活源 + InputMode 仲裁 | 页面级 ViewModel `StateFlow<TvInputMode>` 单一数据源；根节点仲裁器只认方向键/OK 切 Dpad、鼠标移动/滚轮切 Pointer，不拦截按键 | `TvInput.kt`、`MainViewModel.kt`、`HomeScreen.kt` |
| Focus/Hover 语义分离 | 卡片双状态解耦，按 inputMode 决定谁高亮（Dpad→焦点、Pointer→悬停），同一时刻至多一张高亮；hover Exit 120ms 防抖 | `TvInput.kt`、`PosterCard.kt` |
| 200ms 防抖升清 + 图片分档 | 激活满 200ms 才 T1(w500)→T2(w780)；快速滑动降 T0(本地色块，不发网络请求)；TMDB 三档实测可用（38/77/184KB） | `TvInput.kt`、`PosterCard.kt` |
| FAST_FLING 降级 | 每行 LazyRow 监听滚动速度，超阈值进 FAST_FLING，停止后稳定 260ms 才恢复（滞后窗口，防抖动重启） | `TvInput.kt`、`HomeScreen.kt` |
| 缩放热区一致 | 缩放从 `Modifier.scale()` 改为 `graphicsLayer`，热区与视觉边界对齐、不被邻卡裁切；幅度 1.08 | `PosterCard.kt` |
| 点击同步焦点锚点 | 点击进详情前先 `requestFocus()`，返回时焦点落回刚点的节目 | `PosterCard.kt` |
| 飞鼠 hover 兜底 | Activity `onGenericMotionEvent` 监听 ACTION_HOVER_MOVE/SCROLL 切 Pointer，解决国产飞鼠 Compose 收不到 Enter/Exit | `MainActivity.kt` |
| 鼠标右键/侧键防误退 | 首页根路由鼠标来源的 BACK/MENU 吞掉并提示，遥控器返回键不受影响 | `MainActivity.kt`、`strings.xml` |
| 低内存缓存配置 | 应用级 Coil：内存缓存按堆 15%（12–36MB 钳制）、磁盘 200MB LRU | `PinweiTvApp.kt` |
| Manifest 硬件声明 | 补 `android.hardware.mouse required=false`，纯遥控器设备可安装 | `AndroidManifest.xml` |
| 字号自查项 S1 | 卡片标题 16sp→20sp、辅助 12sp→16sp，对齐母规范"卡片标题 20–24sp" | `PosterCard.kt` |

**未做（有意保留，非遗漏）**：背景片花自动起播。实测片花源全部为 YouTube，国产盒子不可达——按设计书判断，架构（单一播放器 + T2 起播闸门）预留，片源层留接口，未来接 B站/自有 CDN 直接替换，当前不投入实际起播，绝不阻塞焦点/浏览。

---

## 二、装包方式

1. 下载 `apk-native/pinwei-tvnative-v2.1.0.apk` 拷到 U 盘或传手机。
2. 电视/盒子上用文件管理器打开安装（允许"未知来源"）。
3. 桌面会出现「品味 TV」图标（横屏启动）。
4. 与旧版三包（phone/tv/tvx5）**包名不同，可共存对比**，不会覆盖。

---

## 三、真机验收清单（请照着点，发现问题直接反馈）

### A. 纯遥控器闭环（拔掉鼠标）
- [ ] 打开 APP，方向键能在海报间上下左右移动，首张有焦点框
- [ ] 向右按到底不跳走、不丢焦；向下切到第二行再切回第一行，焦点落在**离开时那张**而非第一张
- [ ] 第一行按上，焦点回到顶部「品味」栏；最后一行按下，焦点不消失
- [ ] OK 打开详情，返回键回到海报墙，焦点落在刚打开的那张

### B. 双模切换零冲突（重点）
- [ ] 遥控器停在海报 A（A 高亮）→ 晃动鼠标移到海报 B → **A 高亮立即退去，只有 B 高亮**
- [ ] 此时再按遥控器方向键 → 焦点从明确位置平滑移动，不跨屏乱跳
- [ ] 空鼠快速划过一排海报，不会每划过一张就放大/变高清（应无连续高亮闪烁）

### C. 性能与内存（1G/2G 盒子）
- [ ] 连续翻页 2 分钟返回首页，不闪退、不卡死
- [ ] 快速横滑一行时，海报先显示色块占位、停下后才变清晰（降档生效）

### D. 返回键与防误退
- [ ] 详情页/播放器按返回键逐层回退
- [ ] 在首页按鼠标右键/侧键 → 不退出，提示"请用遥控器返回键退出"
- [ ] 遥控器返回键在首页仍能正常退出（按平台规范）

---

## 四、已知边界与待真机确认

1. **飞鼠 hover 兜底效果**：依赖实际飞鼠上报 `ACTION_HOVER_MOVE`，部分奇葩盒子可能只上报触摸坐标，此项需真机确认；若某型号双模高亮仍异常，记录型号，我按型号补兼容。
2. **片花预览**：当前不启用（片源不可达），详情页视频仍是 YouTube 深链/提示。
3. **图片分档**：TMDB `w500`/`w780` 已实测可用；若将来换图片源，需同步改 `posterUrlForTier()`。

---

## 五、改动文件清单

```
android/tvnative/src/main/java/com/truegrid/pinwei/tvnative/
├── PinweiTvApp.kt              (新增) 应用级 Coil 缓存
├── MainActivity.kt             (改) 飞鼠 hover 兜底 + 右键防误退 + 共享 VM
├── ui/TvInput.kt               (新增) InputMode/分档/防抖/降级 核心
├── ui/PosterCard.kt            (改) 双状态解耦 + graphicsLayer + 点击锚定 + 分档
├── ui/HomeScreen.kt            (改) 根节点仲裁 + 行级降级
├── data/MainViewModel.kt       (改) inputMode 单一数据源
└── res/values/strings.xml      (改) 退出提示文案
android/tvnative/src/main/AndroidManifest.xml  (改) Application + mouse 声明
android/tvnative/build.gradle                  (改) 版本 2.1.0
```
