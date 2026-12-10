# 《品味》安卓端单 APK 架构与输入适配设计书（v1.0）

| 项目 | 内容 |
| --- | --- |
| 文档版本 | v1.1（文件名沿用 v1.0） |
| 日期 | 2026-12-08 |
| 状态 | 设计基线 · 评审通过（三项拍板已定）· P0 已完成 · 遥控器与蓝牙鼠标共存口径已修正 |
| 目标端 | 安卓手机、安卓 TV / 机顶盒、安卓平板 / 车机（同一 APK） |
| 核心结论 | **一个 APK**；设备类型只决定默认方向；控制方式跟「最后活跃输入事件源」走，不跟设备走；普通 DPAD 遥控器与蓝牙鼠标可以同时连接、共存并随时切换 |
| 配套文档 | 《品味-前端APP设计书-v0.5.md》v0.6.4（UI 基线）、《品味-用户偏好记录与分析机制方案-v1.0.md》（L2 埋点） |

---

## 0. 三条先说清的结论

1. **不做两个 app，做两个 flavor 也不要。** 一个 APK，运行时判断设备类型，注入启动参数即可。拆两个 app 会让推荐、画像、埋点、登录态各维护两套，没有收益。
2. **「模式」「方向」「输入」是三件正交的事**，现在代码把它们塞进了同一个 `mode` 变量，这是手机横屏会错乱的根源。本设计书的第一要务就是拆开它们。
3. **手机横屏 ≠ TV 模式。** 手机横过来只是布局变 landscape，控制仍然是手指触摸；只有输入来源是 DPAD 时才走焦点导航。反之，TV 上接鼠标也该立刻得到光标。控制跟输入走。
4. **遥控器与鼠标不是互斥设备。** 即使没有空鼠或触摸板遥控器，也常见「普通 DPAD 遥控器 + 蓝牙鼠标」同时接在电视/机顶盒上。两者共存；谁最后产生有效事件，谁决定当前 `input` 态。应用不做设备枚举、不做配对检测、不假设「有鼠标就没有遥控器」。

---

## 1. 三维度正交模型（架构基线）

| 维度 | 取值 | 由谁决定 | 何时变化 | 管什么 |
| --- | --- | --- | --- | --- |
| **device**（设备类型） | `phone` / `tv` | 安卓外壳检测后经 URL 注入 `?mode=tv\|mobile` | 终身固定 | 默认方向、默认输入、UI 起手布局 |
| **orient**（屏幕方向） | `portrait` / `landscape` | 实时宽高比 | 旋转即变 | **只决定布局**，不改变控制方式 |
| **input**（输入来源） | `touch` / `dpad` / `pointer` | 最后一次有效输入事件（按键 / 指针 / 触摸）；与设备是否同时在线无关 | 随时切换 | **只决定焦点呈现与操作语义** |

三者互不覆盖、互不推导。任何一个维度变化，只重算自己负责的那一层。

**当前代码的偏差（必须修正）**

- `detectMode()` 用 UA 判断：安卓 TV 的 UA 同样含 `Android`，会被判成 `mobile`。好在 URL 参数 `?mode=` 优先级最高，外壳注入即可兜住——但 Web 上直接访问 TV 浏览器仍会误判，需在文档里说明并加 TV UA 白名单。
- `applyMode()` 把 `mobile`/`tv` 类同时写到 `#app` 和 `body`，`resize` 时重算 `mode`。**旋转屏幕就会重判设备类型**——这是手机横屏 bug 的直接来源。
- `body.pointer-hidden` 在 `mousemove` 3 秒后隐藏光标，这是为「纯 DPAD 无指针」场景设计的；触摸板遥控器需要常驻可见光标。

---

## 2. 控制机制（核心）

### 2.1 语义动作层

三种输入最终都映射到同一组语义动作，业务代码只认语义、不认按键：

| 语义动作 | 含义 | touch 来源 | dpad 来源 | pointer 来源 |
| --- | --- | --- | --- | --- |
| `focus` | 焦点移动到某元素 | 无（按下即高亮） | 方向键 / 空间导航 `moveFocus` | 鼠标悬停 `pointerover` |
| `activate` | 确认 / 打开 | 轻点 `click` | OK 短按（`Enter` keyup） | 鼠标左键 `click` |
| `menu` | 快捷标记 | 长按卡片 | 菜单键 / OK 长按 0.8s / `m` | 左键长按卡片 0.45s / 外接键盘 `m` |
| `back` | 返回 / 关闭浮层 | 页面返回按钮 | `Escape` / `Backspace` / 系统返回键 | 鼠标右键 / 边缘手势 |
| `scroll` | 滚动 | 手指滑动 | 按住方向键连发（已有 `startHold` 70ms） | 滚轮 / 触摸板双指（已有 `wheel` 处理器） |

**已实现的语义**（无需重写）：`moveFocus` 空间导航（几何评分 `main+perp*2.5`）、按住连发与松手吸附 `snapToCenter`、OK 短按开详情 / 长按快捷标记（0.8s 且焦点稳定 ≥0.5s）、菜单键、返回键 `popstate` 关浮层、`wheel` 横滑、`pointerover` 焦点牵引。

**要改的只有一处核心**：把 `kbMode` 这个布尔值升级成 `lastInput` 三态。

### 2.2 输入来源检测与切换

```
state.input = 'touch' | 'dpad' | 'pointer'   // 仅初始按 device 起手：tv→dpad，phone→touch

touchstart                                  → state.input = 'touch'
keydown(方向/OK/菜单/Tab/ContextMenu键)     → state.input = 'dpad'
pointerdown / pointermove(pointerType=mouse|pen) → state.input = 'pointer'
contextmenu(鼠标右键，detail>0)             → state.input = 'pointer' + back
```

判定只看**事件源**，不看设备清单：
- `pointerType === 'mouse'` 包含独立蓝牙鼠标、USB 鼠标、空鼠、触摸板指针；不再要求「必须是触摸板/空鼠遥控器」。
- 普通 DPAD 遥控器与蓝牙鼠标可以同时在线。按遥控器后进入 `dpad`（光标隐藏、焦点环出现）；移动或点击鼠标后立刻回到 `pointer`（光标常驻、悬停细边框）；再按遥控器又回到 `dpad`。`state.lastFocus` 始终保留，切回 `dpad` 后方向键从原位置继续导航。
- `pointerdown` 必须参与判定：蓝牙鼠标可能静止不动直接点击，若只监听 `pointermove` 会漏掉这一次切换。
- 键盘 `ContextMenu` 键（`e.detail===0`）仍走 `menu`，鼠标右键走 `back`，两者不混用。

每次切换同步写 `document.body.dataset.input = state.input`，并清理上一输入态的视觉残留：

| input | body 属性 | 光标 | 焦点环 | 备注 |
| --- | --- | --- | --- | --- |
| `touch` | `data-input="touch"` | 系统默认（触屏无光标） | 不显示放大环，仅按下高亮 | 手机横屏仍属此类 |
| `dpad` | `data-input="dpad"` | **隐藏**（`body[data-input=dpad]{cursor:none}`） | 显示放大环 + 光晕（现有 `.card.focused`） | 遥控器按键后生效，不要求鼠标已断开 |
| `pointer` | `data-input="pointer"` | **常驻可见，放大光标** | 用细边框 `.card.hovered` / `:hover`，不用放大环 | 蓝牙鼠标/空鼠/触摸板共用；切换时清掉 `.focused` 与原生 `:focus` 环 |

**关键修正**：删除 `mousemove` 后 3 秒加 `pointer-hidden` 的逻辑，改为由 `input` 状态控制。只要最后活跃事件是鼠标，光标就常驻可见，绝不超时隐藏。

**焦点环防抖**：`focusin` 在 pointer 态只加 `.hovered`，不触发 `setFocusRing`（放大），并抑制原生 `:focus` 粗环；DPAD 态才走放大 + `focusSettledAt` 计时。这同时保护了"焦点稳定 ≥0.5s 才能快捷标记"的前置条件不被鼠标误触破坏。

### 2.3 遥控器按键处理边界

| 按键 | 谁处理 | app 是否要写代码 | 映射 |
| --- | --- | --- | --- |
| Home | 安卓系统 | 否 | 直接回桌面，不进 WebView |
| 音量 ± | 安卓系统 | 否 | 系统调音量，不进 WebView |
| 返回 | 应用 | 是 | WebView `dispatchKeyEvent` 透传 `KEYCODE_BACK` → `back` |
| DPAD 四向 | 应用 | 是 | `KEYCODE_DPAD_*` → 方向键 → `moveFocus` |
| OK / 中心键 | 应用 | 是 | `KEYCODE_DPAD_CENTER` / `KEYCODE_ENTER` → `activate` |
| 菜单键 | 应用 | 是 | `KEYCODE_MENU` → `menu` |
| 电源 | 系统 | 否 | — |

用户所列「DPAD + Home + 返回 + 音量 + 菜单键」中，真正需要应用接管的只有 4 类：DPAD、OK、返回、菜单。Home 与音量是系统键，外壳不要拦截——拦截会导致系统功能失效且 Google Play TV 审核不通过。

### 2.4 返回键分层

```
浮层打开（详情 / 人物 / 筛选 / 菜单 / 模态）→ back 关闭当前浮层（现有 popstate 机制，history.back）
无浮层 → back 退出 app（双击退出或单次退出，外壳决定）
```

现有 `openDetail` 首次压栈、`closeDetail` 走 `history.back()`、`popstate` 真正关闭、800ms 兜底清理——这套直接复用。外壳层只需保证 `KEYCODE_BACK` 透传到 WebView，而非在系统层消费。注意：WebView 消费返回键后，页面必须真的关闭浮层，否则会出现"按返回没反应"。

### 2.5 指针设备专项要求（蓝牙鼠标 / 空鼠 / 触摸板）

这里说的是一类**事件源**，不是某一种遥控器。普通 DPAD 遥控器 + 蓝牙鼠标同时接入时，也必须满足：

1. 光标常驻可见，不能超时隐藏；建议放大到 1.5×。
2. `pointerdown` 与 `pointermove` 都参与输入态判定；静止后的第一次点击也能切到 `pointer`。
3. 悬停即可高亮目标，且高亮要足够明显（TV 是 10 英尺视距）。
4. 左键 = `activate`；左键长按卡片 0.45s = `menu`；右键 = `back`。键盘 `ContextMenu` 键仍为 `menu`，不与鼠标右键混用。
5. 滚轮 / 双指 = 横向滚动 rail；面板内滚动沿用浏览器原生行为。
6. 光标移出可交互区域时，焦点不应丢失——保留 `state.lastFocus`，切回 `dpad` 后方向键从这里继续。
7. 悬浮态与焦点态视觉分离：pointer 用细边框且抑制原生 `:focus` 粗环，dpad 用放大环；切换时清理上一态残留，避免两套语义打架。

---

## 3. 方向适配（布局层）

### 3.1 方向判定

```
orient = (innerWidth >= innerHeight) ? 'landscape' : 'portrait'
```

`resize` / `orientationchange` 时重算，只写 `body.landscape` / `body.portrait`，**不重算 device、不重算 input**。

### 3.2 各设备 × 方向的布局口径

| device | orient | 布局 | 控制 |
| --- | --- | --- | --- |
| phone | portrait | 现有 `.mobile` 竖屏样式：单列、底部四 tab、详情底部抽屉、海报 84px | touch |
| phone | landscape | 横屏布局：侧边栏收窄 / 顶部栏、双列海报、详情大图 + 信息流、视频全屏横播 | touch（不变） |
| tv | landscape | 现有 `.tv` 样式：左导航 + 内容流、rail 卡 178px、空间导航 | dpad（默认），可切 pointer |
| tv | portrait | 罕见，按 landscape 渲染并提示「建议横屏观看」，不做独立布局 | dpad |

**手机横屏视频全景**：影片是横屏内容，竖屏小窗看片体验差。视频卡点击后进入全屏横屏播放器（`requestFullscreen` + `screen.orientation.lock('landscape')`），退出恢复原方向。此项可与输入适配分开排期。

### 3.3 CSS 组织

- 现有 `.mobile` / `.tv` 类继续负责设备基线布局，不动。
- 新增 `body.landscape` / `body.portrait` 只覆盖方向相关的少数规则（栅格列数、详情图高、播放器尺寸）。
- 新增 `body[data-input]` 只控制焦点呈现与光标，不碰布局。
- 三者各管一层，禁止交叉覆写。

---

## 4. 安卓外壳设计

### 4.1 单 APK 结构

```
app/
├── src/main/java/.../MainActivity.kt      // WebView 容器 + 设备检测 + 按键透传
├── src/main/assets/                        // 可选：离线兜底页
└── src/main/AndroidManifest.xml
```

- 用 `PackageManager.hasSystemFeature(FEATURE_TELEVISION)` 判断 TV；手机、平板、车机均为 phone。
- 启动 URL：`https://<域名>/?mode=tv|mobile`，`mode` 只注入一次，后续由前端维护。
- 权限：仅网络；TV 声明 `LEANBACK` + `TELEVISION` feature（Google Play TV 区要求）。
- 一个 APK 同时上架手机与 TV 分区时，`touchscreen` 设为 `required=false`。

### 4.2 WebView 关键配置

| 项 | 配置 | 原因 |
| --- | --- | --- |
| JavaScript | 开启 | 页面为 SPA |
| DOM Storage | 开启 | localStorage 存 token / anon_id / 标记 |
| 硬件加速 | 开启 | 海报墙滚动流畅 |
| 缩放 | 禁用 | 避免遥控器误触缩放 |
| 内核 | Android System WebView 新版 | 兼容 iframe 播放在线视频 |
| 按键透传 | `dispatchKeyEvent` 见 2.3 | 保证 DPAD / OK / 返回 / 菜单进页面 |

### 4.3 登录态与数据

- 网页与 APK 共用同一 API 与 localStorage 语义；token、anon_id、L1 标记在 WebView 内持久化。
- 已实现「账号管理 → 设备与同步 → 获取激活码」，TV 端登录后与手机共享画像；本版不改。

---

## 5. 与 L2 埋点的衔接

现有七类事件已在网页端全量埋点。输入适配后需补一个字段或事件，用于区分"用户用什么在控制"：

- `user_event` 的 `source` 字段可携带 `input:touch|dpad|pointer`（在 `payload` 内加 `input` 键即可，不改表结构）。
- 用途：分析"TV 用户是否用独立蓝牙鼠标/空鼠/触摸板"、"同一台设备上遥控器与鼠标的切换频率"、"手机横屏看片比例"，为后续遥控器优化提供依据。
- 注意：`rec_exposure` 已有同来源同作品去重，新增 `input` 字段不应破坏去重键。

---

## 6. 落地顺序与验收

| 阶段 | 内容 | 依赖 | 验收 |
| --- | --- | --- | --- |
| P0 | 前端拆三维：`device`/`orient`/`input`；最后活跃事件源三态切换；光标常驻；焦点/悬停残留清理；遥控器+蓝牙鼠标共存 | 无 | 五语切换无回退；旋转屏幕不改变控制方式；pointer 态光标不消失；DPAD→鼠标→DPAD 来回切换正常 |
| P1 | 手机横屏布局 + 视频全屏横播 | P0 | 手机横屏仍为 touch 控制；视频全屏横播、退出恢复 |
| P2 | 安卓外壳工程：设备检测、按键透传、返回分层 | P0 | 真机 DPAD / OK / 菜单 / 返回全部生效；Home / 音量由系统处理 |
| P3 | 指针设备专项（蓝牙鼠标/空鼠/触摸板）+ 埋点 `input` 字段 | P2 | 光标常驻、悬停高亮、左键长按菜单/右键返回正确；事件里能看到 input |

**回归测试矩阵（最少 8 组）**

1. 手机竖屏 + 触摸
2. 手机横屏 + 触摸（重点：仍是 touch 控制）
3. 手机 + 蓝牙鼠标（pointer 态，光标常驻）
4. 手机 + 蓝牙遥控器（dpad 态）
5. TV + DPAD 遥控器
6. TV + DPAD 遥控器 + 蓝牙鼠标**同时在线**：按遥控器进 dpad、移动/点击鼠标进 pointer、再按遥控器回 dpad；鼠标静止后直接点击也能进 pointer
7. TV + 空鼠 / 触摸板遥控器（与第 6 组共用 pointer 逻辑，不单独建分支）
8. 任一设备：浮层打开时按返回 → 关浮层；无浮层时按返回 → 退出 app
9. 鼠标右键 → 关浮层/返回；左键长按卡片 → 快捷标记；键盘 ContextMenu 键 → 快捷标记
10. 旋转 90° 再转回 → device 与 input 不变，只 orient 变

---

## 7. 三项拍板结论（2026-12-08 用户确认，均为常规操作）

1. **指针设备右键 = `back`**（蓝牙鼠标、空鼠、触摸板一律如此）。与浏览器右键习惯一致；`menu` 用 DPAD 菜单键、OK 长按、鼠标左键长按卡片或外接键盘 `m`。
2. **手机双击返回退出，TV 单次返回退出**。防手机误触；浮层打开时一律先关浮层。
3. **点视频卡自动转横屏全屏，退出恢复原方向**。用户已同意，归入 P1 手机横屏布局一起做。

---

## 8. v1.1 修订记录：遥控器 + 蓝牙鼠标共存（2026-12-08 用户澄清）

用户明确指出：不能把「鼠标支持」理解成「必须有空鼠或触摸板遥控器」。现实常见形态是**普通 DPAD 遥控器 + 蓝牙鼠标同时接在电视/机顶盒上**，两套输入并存、随时切换。

本版据此修订：

- 输入检测改为**最后活跃事件源**：`pointerdown` / `pointermove` 的 `pointerType=mouse|pen` 统一归为 `pointer`，不再做设备枚举或形态假设。
- 增加 `pointerdown` 判定，覆盖「蓝牙鼠标静止后直接点击」。
- 切换时清理 `.focused` / `.hovered` 与原生 `:focus` 粗环；`state.lastFocus` 保留，切回 DPAD 后导航不丢位置。
- 鼠标右键统一为 `back`；`menu` 改为 DPAD 菜单键、OK 长按、鼠标左键长按卡片或外接键盘 `m`，避免与右键返回冲突。
- 回归矩阵新增「同一台 TV 上遥控器与蓝牙鼠标来回切换」与「静止后直接点击」两组。
