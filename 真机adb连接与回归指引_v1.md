# 真机 adb 连接与回归指引 v1

> 用途：APP 真机回归（`APP真机回归清单_v1.md`）的**连接准备**，供散人照做。
> 被测包：`releases/品味_v1.0.0_生产域.apk`　|　leader 侧已装好 adb 1.0.41。

---

## 0. 先认清一个硬约束（避免白忙）

| 方式 | 云沙箱能否连 | 说明 |
|---|---|---|
| **USB 调试（有线）** | ❌ 基本不行 | USB 线要插在运行 adb 的主机上；散人在云容器，没有物理 USB 口，够不到你本地真机 |
| **无线调试 / WiFi ADB** | ⚠️ 需同网或穿透 | Android 11+ 可直接开；云沙箱与真机不在同一网，必须跨网通道 |
| **内网穿透 + 无线调试** | ✅ 可行 | 本指引推荐路径 |

> 结论：**光开 USB 调试不够**，要让云沙箱连上，得开「无线调试」并配一条跨网通道。

---

## 1. 真机侧准备（用户 / 真机拥有者做）

1. 设置 → 开发者选项 → 打开 **无线调试（Wireless debugging）**（Android 11+）；Android 10 及以下需先 USB 连电脑执行一次 `adb tcpip 5555`。
2. 记下真机在当前 WiFi 的 IP（如 `192.168.1.23`）和无线调试端口。

---

## 2. 跨网通道（二选一，把真机端口暴露给云沙箱）

**方案 A · Tailscale（推荐，最稳）**
- 在真机所在网络的一台设备装 Tailscale；若真机本身能装 Tailscale App 更好。
- 云沙箱同样加入同一 tailnet。
- 拿到真机在 tailnet 内的 IP（如 `100.x.y.z`）。
- 云沙箱执行：`adb connect 100.x.y.z:<调试端口>`。

**方案 B · 端口转发中转**
- 在真机同网电脑上做转发（把本机某 TCP 端口转到真机调试端口）：
  ```
  socat TCP-LISTEN:5555,fork,reuseaddr TCP:192.168.1.23:<调试端口>
  ```
- 再用任意内网穿透（frp / cloudflared）把该端口暴露到公网，云沙箱 `adb connect 穿透地址:端口`。

---

## 3. 连通验证（散人做）

```bash
adb connect <IP>:<端口>        # 连接
adb devices                    # 应看到 device（非 offline/unauthorized）
adb shell getprop ro.build.version.release   # 读到 Android 版本即通
```

真机首次连接会弹「允许 USB/无线调试授权」，需在真机上点允许。

---

## 4. 装包与回归（散人做）

```bash
adb install -r releases/品味_v1.0.0_生产域.apk
# 按 APP真机回归清单_v1.md 逐组走 A1–A3 / B 1–10 / C1–C6
# 异常记录：组号 + 现象 + 截图，回帖 Issue #3
```

- **真机侧**：手机竖/横屏、触摸、旋转直接手动操作。
- **TV 遥控器 / DPAD**（B5/B6/C1–C4）：若真机是手机，用 `adb shell input keyevent KEYCODE_DPAD_* / KEYCODE_BACK` 模拟方向键与返回；有真 TV 盒子更好。
- 检查 UA 是否含 `PinweiAndroid/1.0`、是否正确加载 `truegrid.cc.cd/?mode=tv|mobile`。

---

## 5. 红线

- 回归只读线上、不改生产库 / KV / 快照；不触发部署。
- key 不明文、不进文件。
- 异常照实记录，Web 侧问题走 Issue 正常修复流程，不动外壳（除非触发契约红线需重打包）。

---

—— 连不上的兜底：若跨网通道配不通，回帖说明卡在哪一步，leader 协调云真机平台资源。
