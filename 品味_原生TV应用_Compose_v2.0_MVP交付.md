# 品味 · 原生 TV 应用（Compose for TV）v2.0 MVP 交付

> 方向转变：放弃 WebView 套壳（几十 KB），改走原生 Android TV 应用。
> 依据：国产电视 WebView 普遍被阉割，套壳方案反复踩坑且体验先天不足；原生方案才是电视应用正道。
> 日期：2026-12-20

---

## 1. 为什么转向原生

WebView 套壳（v1.0.x）在国产电视/盒子上暴露的问题，根子都在"用手机网页思路做电视应用"：

| 问题 | 根因 | 原生方案如何根治 |
|---|---|---|
| 页面显示不全 / 竖版错乱 | UA 含 Mobile 被误判 + 阉割 WebView | 纯原生 View，无 UA 判定、无 WebView 阉割问题 |
| 焦点混乱、⚙️点不开 | 前端手写空间导航算法，脆弱 | Compose 原生焦点引擎，D-pad 开箱即用 |
| 图片/海报加载异常 | 老内核 lazy/CSS 兼容问题 | Coil 原生加载，无 CSS/lazy 概念 |
| 几十 KB 的"应用" | 只有浏览器控件，无原生能力 | 正经几 MB 应用，含播放器/焦点/图片组件 |

SmartTube（18MB）能稳定显示，正是因为它是原生 Leanback 应用，不依赖 WebView。

---

## 2. 技术选型（已按 Gemini 建议修正）

- **框架**：Jetpack Compose for TV（Google 主推，替代逐步淘汰的 Leanback）
  - 用标准 Compose `LazyColumn`/`LazyRow` + Material3；**不用 tv-material**
  - 原因：tv-material 1.1.0 强制 minSdk 23，会抛弃 Android 5.x 老盒子；焦点态/卡片全部自实现（见 §4.5）
- **播放器**：Media3 / ExoPlayer 1.5.1（HLS/直链）
- **图片**：Coil 2.6.0
- **网络**：OkHttp + org.json 手写解析（零反射、R8 友好）
- **语言/版本**：Kotlin 2.0.20 + Compose Compiler Plugin 2.0.20，**AGP 8.6.1 + compileSdk 35**（新版 AndroidX 库的最低要求），minSdk **21**（覆盖 Android 5.0+ 国产盒子），targetSdk 34
- **包名**：`com.truegrid.pinwei.tvnative`（独立，与 WebView 壳三包共存，可对比安装）

> 修正说明：我曾建议 Leanback（理由是"老盒子兼容"），这是过时的。Compose minSdk 21 已覆盖 Android 8，且纯原生渲染绕开 WebView，兼容性更好。app 模块（WebView 壳）仍用 AGP 8.6.1 + compileSdk 34，不受影响。

---

## 3. MVP 范围（主链路）

本次交付跑通 **首页海报墙 → 详情页 → 播放** 主链路：

### 3.1 首页（多行海报墙）
- 顶部品牌栏（品味 · 懂你的影视指南）
- "为你精选" 行：`/v1/recommend/curated` 24 部
- "近期佳作" 行：`/v1/home/grid` 的 recent 分区
- 每张海报卡：焦点放大 1.08 + 金色发光边框，标题/评分/类型叠加
- 加载态 / 错误态（可重试）/ 空态齐全

### 3.2 详情页
- 海报 + 标题 + 评分 + 类型/年份 + 推荐理由
- 片花/影评列表：`/v1/videos/embed`
- 遥控器 OK 触发播放

### 3.3 播放（务实约束，重要）
**品味的片花/影评全部来自 YouTube**（API 实测 provider 恒为 youtube）。国产电视通常无法访问 YouTube，因此：
- 有直链流（HLS/MP4）时：Media3 原生播放（框架已就位，预留 `resolvePlayableUrl`）
- 当前 YouTube 视频：拉起外部播放器 deep link；无可用播放器时给出明确提示（不白屏）

> 这是内容源约束，不是技术缺陷。若要在国产电视上真正播片花，需要接入国内可达的视频源（如 B 站/自有 CDN），属后续产品决策。

---

## 4. 10-foot UI 规范（已落地）

| 项 | 规范 |
|---|---|
| 安全区 | 左右 48dp、上下 27dp（1920×1080 的 5% overscan 内） |
| 字号 | 正文 ≥ 18sp，标题 ≥ 28sp，卡片标题 16sp |
| 焦点态 | 缩放 1.08 + 3dp 金色边框 + 标题高亮，180ms 动画 |
| 卡片 | 180×260dp，固定尺寸（不用 aspect-ratio，规避老内核坑） |
| 配色 | 石墨底 #0D0F12 + 香槟金 #C6A15C（延续品味品牌） |
| 遥控器 | D-pad 导航 + OK 确认 + 返回键逐层回退 |

---

## 4.5 TV 焦点系统（已按《新架构注意事项》落地）

海报墙最容易翻车的就是焦点，本次已实现四件套：

| 机制 | 实现位置 | 作用 |
|---|---|---|
| **首张锚定** | HomeScreen `LaunchedEffect` 调 `firstPosterRequester.requestFocus()` | 进页面/从详情返回时有焦点，遥控器按键不失效 |
| **行级焦点记忆** | 每行 `Modifier.focusRestorer { firstItemRequester }` + 稳定 key `item.id` | 上下切行再切回，恢复到离开时的海报，不回第 1 张 |
| **边缘防丢失** | `focusProperties { exit/left/right }` | 首行 Up→顶栏、末行 Down→Cancel、左右到头→Cancel，焦点不掉出屏幕 |
| **顶栏衔接** | 顶栏独立 `focusGroup()` + `FocusRequester` | 顶栏与海报墙不抢焦点，路径可预测 |

焦点态另有：缩放 1.08（安全区间 1.06~1.10）+ 3dp 金边 + `semantics.focused` 语义（便于 D-Pad 自动化测试）。

> 尚未做（下一阶段，按注意事项）：图片尺寸分级（T0/T1/T2）、滑动降级（FAST_FLING）、获焦 200ms 防抖升清、Compose UI Test 焦点用例。这些针对 1G-2G 内存盒子的 OOM/掉帧优化，在 MVP 真机验证后按需补。

---

## 5. 后端 API（复用，无需改动）

基址 `https://api.truegrid.cc.cd`：

| 用途 | 端点 |
|---|---|
| 首页精选 | `/v1/recommend/curated?user_id=guest&lang=zh&batch_seed=0&region=all&langTags=all` |
| 首页多行 | `/v1/home/grid?lang=zh` |
| 详情补充 | `/v1/movies/{id}` |
| 片花/影评 | `/v1/videos/embed?id={id}` |

---

## 6. 工程结构

```
android/
├── app/                    # 原 WebView 壳（保留，不动）
├── build.gradle            # 加 Kotlin 2.0.20 + Compose 插件
├── settings.gradle         # 加 :tvnative
└── tvnative/               # ★ 新增：原生 Compose for TV
    ├── build.gradle
    └── src/main/
        ├── AndroidManifest.xml        # LEANBACK_LAUNCHER + 横屏
        ├── java/.../tvnative/
        │   ├── MainActivity.kt         # 导航状态机 + 返回键
        │   ├── data/                   # Models / ApiClient / MainViewModel
        │   ├── ui/                     # Theme / PosterCard / HomeScreen / DetailScreen
        │   └── player/PlayerHost.kt    # Media3 + 播放路由
        └── res/                        # 主题 / 图标 / 字符串
```

CI：`.github/workflows/build-tvnative.yml` 独立出包，产物 `pinwei-tvnative-v2.0.0.apk`（upload-artifact: `pinwei-tvnative-v2`）。

---

## 7. 真机验收清单（liu 配合）

装包：`pinwei-tvnative-v2.0.0.apk`（包名 `com.truegrid.pinwei.tvnative`，与旧包共存）

- [ ] 桌面/电视启动器能看到"品味 TV"图标，打开是**横版**
- [ ] 首页"为你精选"24 部海报**全部显示**（焦点移到卡片上：放大 + 金边）
- [ ] 遥控器上下左右能在卡片间移动，OK 进入详情
- [ ] 详情页显示标题/评分/类型/推荐理由 + 片花列表
- [ ] 返回键：详情→首页，逐层回退，不直接退出
- [ ] 最低配盒子（1GB 内存）滚动是否流畅、有无崩溃
- [ ] 片花播放：有 YouTube 环境的设备验证 deep link；无环境设备看是否给出提示而非白屏

---

## 8. 后续（本次未做，按优先级）

1. **国内可达视频源**：接 B 站/自有 CDN，让片花在国产电视上真正能播（最高优先）
2. 搜索页、我的/账号、扫码登录（原生实现）
3. 离线缓存、观看历史、焦点记忆持久化
4. 启动速度/内存优化（低端盒子专项）
5. 可选：上 Google Play TV（补 Leanback launcher 元数据、隐私政策、Watch Next）
