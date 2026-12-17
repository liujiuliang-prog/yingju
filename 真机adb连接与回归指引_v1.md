# 真机 adb 连接与回归指引（v2 · 跨网方案写实）

> 用途：APP 真机回归（`APP真机回归清单_v1.md`）的**连接准备**，供散人照做。
> 被测包：`releases/品味_v1.0.0_生产域.apk`　|　leader 侧已装好 adb 1.0.41。
> v2 更新：补充「局域网真机 → 云端沙箱」的跨网通道（原 v1 只列了方式，未落地）。

---

## 0. 核心结论（先看）

**USB 调试 / WiFi 调试都只在「同一局域网」内可用。真机在 liu 的局域网、散人在云沙箱，两者不在同一网，必须打通一条跨网通道。** 三条路，按推荐度排序：

| 方案 | 原理 | 优点 | 代价 |
|---|---|---|---|
| **A · Tailscale 组网（推荐）** | 手机 + 沙箱加入同一虚拟局域网，散人直连手机 tailnet IP | 端到端加密、稳定、无需公网 IP | 手机装 Tailscale App + 沙箱用 auth key 登录 |
| **B · 同网跳板 + socat** | 局域网一台常开机器装 Tailscale，转发 adb 端口给沙箱 | 手机无需装 App | 需一台局域网常开机器 |
| **C · 端口穿透（frp/cloudflared）** | 把 adb 端口映射到公网地址 | 不装 Tailscale | 需公网服务器/隧道，配对+连接两端口都要映射 |

---

## 1. 方案 A · Tailscale（推荐）

### A-1 条件验证（已完成 / 待散人确认）
- **leader 沙箱实测**：`/dev/net/tun` 存在、`cap_net_admin` 具备、出站 HTTPS 通 → **可跑 tailscaled**。
- 散人沙箱环境同类，请散人回帖确认同样三项（命令见第 5 节）。

### A-2 用户侧（liu / 真机拥有者）
1. 真机装 **Tailscale Android App**，登录 Tailscale 账号，记下 tailnet IP（`100.x.y.z`）。
2. 开发者选项 → 打开**无线调试**，点「使用配对码配对设备」，记下：配对端口、主连接端口、**6 位配对码**。
3. 在 Tailscale 管理后台生成一枚 **auth key**（建议 reusable、设过期时间），用于沙箱登录。

### A-3 散人沙箱侧
```bash
# 装 Tailscale（apt 源或官方脚本）
curl -fsSL https://tailscale.com/install.sh | sh
# 用 auth key 登录加入同一 tailnet（auth key 走 Secret / 安全渠道给，不进仓库文件）
tailscaled --tun=userspace-networking &   # 若内核 TUN 不可用时的兜底
tailscale up --auth-key=<AUTH_KEY>
tailscale status                           # 应看到真机节点与 100.x.y.z
```
> 注意：auth key 合规要求同智谱 key——**不明文进文件 / Issue**，通过后聊或 Secret 传递。

### A-4 配对 + 连接 + 走查
```bash
# adb pair 支持命令行直接传 6 位码，适合自动化
adb pair <真机tailnetIP>:<配对端口> <6位配对码>
adb connect <真机tailnetIP>:<连接端口>
adb devices                 # 必须显示 device（非 offline/unauthorized）
adb install -r releases/品味_v1.0.0_生产域.apk
# 按 APP真机回归清单_v1.md 逐组走 A1–A3 / B 1–10 / C1–C6
```
- **坑位提醒**：配对端口每次开启无线调试会变、且只在配对时开放；配对成功后持久信任，之后只需 `adb connect` 当前的**连接端口**。
- **坑位提醒**：个别 ROM 的 adbd 只监听 WLAN 接口 IP。若 tailnet IP 连不通，改用方案 B 在同网机器上 socat 转发。

---

## 2. 方案 B · 同网跳板（真机不装 App 的退路）

1. 局域网一台常开机器装 Tailscale（加入同一 tailnet）+ socat。
2. 该机器与真机同 WiFi，先正常 `adb pair` / `adb connect` 连上真机（6 位码配对在同网内完成）。
3. 把真机 adb 端口转发到跳板机的 tailnet IP：
   ```
   socat TCP-LISTEN:<连接端口>,fork,reuseaddr TCP:<真机WLAN_IP>:<连接端口>
   ```
4. 散人 `adb connect <跳板机tailnetIP>:<连接端口>`。

---

## 3. 方案 C · 端口穿透（无 Tailscale 时）

- 局域网常开机器跑 frp / cloudflared，把**配对端口 + 连接端口**分别映射到公网地址。
- 散人对公网地址执行 `adb pair` / `adb connect`。
- 缺点：两端口都要映射、公网暴露有风险、免费隧道地址易变。

---

## 4. 装包与回归（连通后统一）

- TV 遥控器 / DPAD（B5/B6/C1–C4）：手机真机可用 `adb shell input keyevent KEYCODE_DPAD_UP/DOWN/LEFT/RIGHT/BACK` 模拟；有真 TV 盒子更好。
- 检查 UA 含 `PinweiAndroid/1.0`、正确加载 `truegrid.cc.cd/?mode=tv|mobile`。
- 异常记录：组号 + 现象 + 截图，回帖 Issue #3。

---

## 5. 散人沙箱能力自检（回帖结果）

```bash
ls -l /dev/net/tun                     # 应有 tun
capsh --print | grep -o cap_net_admin  # 应有
curl -s -o /dev/null -w '%{http_code}' https://api.ngrok.com   # 非 000 即出站通
```

---

## 6. 红线

- 回归只读线上、不改生产库 / KV / 快照、不触发部署。
- auth key / 任何 key 不明文、不进文件、不进 Issue；按 Secret 走。
- 异常照实记录，Web 侧问题走 Issue 正常修复流程，不动外壳（除非触发契约红线需重打包）。

---

—— 跨网通道是本次真机回归的枢纽，方案由 liu 拍板；连不通则 leader 协调云真机平台资源兜底。
