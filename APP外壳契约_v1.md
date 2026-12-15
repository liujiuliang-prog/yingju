# 品味 · 安卓外壳契约 v1（冻结）

> **目的**：APP 是 WebView 外壳，Web 内容全部从线上加载。只要本契约冻结，Web 端的 UI/功能/bug 修复通过 Pages 部署即可即时生效，**无需改外壳、无需重打包 APK**，因此 Web 与 APP 可以并行推进、互不返工。
>
> **红线**：Web 端若非改本契约不可（改域名、改桥接函数名/语义、改按键约定），必须提前知会，双方同步后再动——否则才需要重打包 APK。
>
> 冻结日期：2026-12-15　|　对应源码：`android/app/src/main/java/com/truegrid/pinwei/MainActivity.java`

---

## 契约一 · URL

| 项 | 值（冻结） | 位置 |
|---|---|---|
| BASE_URL | `https://truegrid.cc.cd/` | `MainActivity.BASE_URL` |
| 入口 query | `?mode=tv`（TV）/ `?mode=mobile`（手机） | `web.loadUrl(BASE_URL + "?mode=" + ...)` |
| 站内白名单 | `*.pages.dev`、`truegrid.cc.cd` 在 WebView 内打开 | `handleExternalUrl()` |
| 站外链接 | 交系统浏览器（`ACTION_VIEW`） | `handleExternalUrl()` |

**Web 端可做**：改页面内容、路由、视觉、功能——都在同一域下，外壳无需动。
**契约红线**：换主域名 / 改变入口 query 名或取值 / 本站新增一个不同域的跳转目标（要加白名单）→ 需同步改外壳并重出包。

---

## 契约二 · JS 桥接点

| 桥 | 方向 | 语义（冻结） | 两端位置 |
|---|---|---|---|
| `window.__pinweiBack()` | Web ← 外壳调用 | 返回 `true`=Web 已关闭浮层，外壳**不再**回退历史；`false`=无浮层可关，外壳走 `canGoBack()→goBack()`，否则双击退出/结束 | 外壳 `onBackPressedFromRemote()`；Web `index.html` 约 8274 行 |
| UA 标识 | 外壳 → Web | 外壳在 UA 追加 `PinweiAndroid/1.0 (TV\|Phone)`，Web 可据此识别宿主 | 外壳 `configureWebView()` |
| `?mode` | 外壳 → Web | Web 已用 `URLSearchParams('mode')` 识别（与 UA/TV 白名单同优先级，见 index.html v1.20） | 两端均已实现 |

**核对结论（2026-12-15）**：`__pinweiBack` 两端语义已对齐——Web 关浮层返回 `true`、无浮层返回 `false`；外壳拿到 `"1"` 即不回退。返回分层链路完整。

**契约红线**：重命名 `__pinweiBack`、改变返回值语义、移除 mode 识别 → 需同步改外壳。

---

## 契约三 · 输入映射

| 按键 | 外壳行为 | 备注 |
|---|---|---|
| BACK | 拦截：全屏视频→退全屏 → 调 `__pinweiBack` → Web 历史回退 → 双击退出(手机)/finish(TV) | 4 层，见下 |
| DPAD_UP / DOWN / LEFT / RIGHT | 透传给 WebView（`dispatchKeyEvent`） | TV 焦点导航 |
| ENTER / DPAD_CENTER | 透传 | OK 键 |
| MENU / ESCAPE | 透传给 WebView | 部分盒子菜单键上报 |
| Home / 音量 / 电源 | **不拦截**，交系统 | 保证 TV 基本操作 |

**返回分层顺序**（冻结）：① 全屏 customView → `onHideCustomView`；② Web 浮层 → `window.__pinweiBack()` 返回 true 即止；③ `web.canGoBack()` → `goBack()`；④ 到根 → 手机 2 秒内双击退出 / TV 直接 finish。

**Web 端可做**：用标准 DOM focus + `keydown` 接收方向键/OK，布局随焦点变化。
**契约红线**：Web 若改用自定义按键协议（非标准 keydown）、或要求外壳接管新的系统键 → 需同步改外壳。

---

## 附 · 设备与方向

- 设备判定：`FEATURE_LEANBACK` 或 `android.hardware.type.television` → TV，否则手机。
- 默认方向：TV 锁横屏；手机跟随系统（含旋转）。
- 全屏视频：WebChromeClient `onShowCustomView/onHideCustomView` 处理，全屏时锁传感器横屏 + 常亮。

---

## 变更记录

| 日期 | 变更 | 触发重打包 |
|---|---|---|
| 2026-12-15 | BASE_URL 测试域 → 生产域 `truegrid.cc.cd`；契约初版冻结 | 是（本次） |
